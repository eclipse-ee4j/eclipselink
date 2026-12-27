/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation. All rights reserved.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License v. 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0,
 * or the Eclipse Distribution License v. 1.0 which is available at
 * http://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: EPL-2.0 OR BSD-3-Clause
 */
package org.eclipse.persistence.jpa.connection;

import java.io.PrintWriter;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import org.eclipse.persistence.descriptors.partitioning.PartitioningPolicy;
import org.eclipse.persistence.descriptors.partitioning.ReplicationPartitioningPolicy;
import org.eclipse.persistence.descriptors.partitioning.UnionPartitioningPolicy;
import org.eclipse.persistence.exceptions.DatabaseException;
import org.eclipse.persistence.exceptions.QueryException;
import org.eclipse.persistence.internal.databaseaccess.Accessor;
import org.eclipse.persistence.internal.databaseaccess.ConnectionCustomizer;
import org.eclipse.persistence.internal.sessions.AbstractRecord;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.platform.database.H2Platform;
import org.eclipse.persistence.queries.DataModifyQuery;
import org.eclipse.persistence.queries.DataReadQuery;
import org.eclipse.persistence.queries.DatabaseQuery;
import org.eclipse.persistence.queries.SQLCall;
import org.eclipse.persistence.sessions.Connector;
import org.eclipse.persistence.sessions.DatabaseLogin;
import org.eclipse.persistence.sessions.Project;
import org.eclipse.persistence.sessions.Session;
import org.eclipse.persistence.sessions.SessionEvent;
import org.eclipse.persistence.sessions.SessionEventAdapter;
import org.eclipse.persistence.sessions.server.ClientSession;
import org.eclipse.persistence.sessions.server.ConnectionPolicy;
import org.eclipse.persistence.sessions.server.ConnectionPool;
import org.eclipse.persistence.sessions.server.ExternalConnectionPool;
import org.eclipse.persistence.sessions.server.ServerSession;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/** After a failure, a connection must not hand the state of one client session over to the next one. */
public class TestConnectionStateAfterFailure {
    private static final String INSERT = "insert into STATE_ROW values (1)";

    private final List<TestConnection> connections = new ArrayList<>();
    private final List<String> events = new ArrayList<>();
    private final IllegalStateException failure = new IllegalStateException("test listener");
    private String url;
    private Connection database;
    private ServerSession server;
    private Consumer<SessionEvent> onAcquire = event -> { };
    private Consumer<SessionEvent> onRelease = event -> { };
    private Consumer<SessionEvent> onConnect = event -> { };
    private Consumer<SessionEvent> onReleaseClient = event -> { };
    private boolean failClose;
    private boolean failClear;
    private boolean failCustomize;
    private boolean activeAfterFailedClear;
    private boolean newConnectionsAreDead;
    private boolean customize;

    @Before
    public void login() throws SQLException {
        url = "jdbc:h2:mem:connection-state-" + UUID.randomUUID();
        database = DriverManager.getConnection(url, "sa", "");
        try (var statement = database.createStatement()) {
            statement.execute("create table STATE_ROW (ID integer)");
            statement.execute("create schema TENANT_A");
        }
        DatabaseLogin login = new DatabaseLogin(new CustomizingPlatform());
        login.setConnector(new TestConnector());
        login.setQueryRetryAttemptCount(2);
        login.setDelayBetweenConnectionAttempts(1);
        server = (ServerSession) new Project(login).createServerSession(1, 1);
        server.dontLogMessages();
        server.addConnectionPool("second", login, 1, 1);
        server.getEventManager().addListener(new SessionEventAdapter() {
            @Override
            public void postConnect(SessionEvent event) {
                onConnect.accept(event);
            }

            @Override
            public void preReleaseClientSession(SessionEvent event) {
                onReleaseClient.accept(event);
            }

            @Override
            public void postAcquireConnection(SessionEvent event) {
                if (event.getSession().isClientSession()) {
                    onAcquire.accept(event);
                }
            }

            @Override
            public void preReleaseConnection(SessionEvent event) {
                if (event.getSession().isClientSession()) {
                    onRelease.accept(event);
                }
            }
        });
        server.login();
    }

    @After
    public void logout() throws SQLException {
        failClose = false;
        failClear = false;
        try (Connection toClose = database) {
            server.logout();
        }
    }

    /** The accessor doesn't know a transaction that was started by a listener. */
    @Test(timeout = 10000)
    public void transactionOfFailedAcquireListener() {
        onAcquire = event -> {
            openTransaction(event);
            throw failure;
        };
        onRelease = event -> assertEquals("already rolled back", "0", query(accessor(event), "select count(*) from STATE_ROW"));
        ClientSession client = server.acquireClientSession();
        client.beginTransaction();
        assertSame(failure, assertThrows(IllegalStateException.class,
                () -> client.executeNonSelectingSQL("delete from STATE_ROW")));
        assertEquals(0, failure.getSuppressed().length);
        client.rollbackTransaction();
        client.release();
        assertNextClientIsClean();
    }

    /** A partitioning policy hands the connection over without the server session. */
    @Test(timeout = 10000)
    public void failedAcquireListenerWithPartitioning() {
        onAcquire = event -> {
            openTransaction(event);
            execute(connection(event), "set schema TENANT_A");
            throw failure;
        };
        ClientSession client = server.acquireClientSession();
        client.beginTransaction();
        assertThrows(IllegalStateException.class, () -> executeIn(client, "second", "delete from STATE_ROW"));
        client.rollbackTransaction();
        client.release();
        assertNextClientIsClean();
    }

    @Test(timeout = 10000)
    public void transactionOfFailedReleaseListener() {
        onRelease = event -> {
            openTransaction(event);
            throw failure;
        };
        ClientSession client = server.acquireClientSession();
        client.beginTransaction();
        client.executeNonSelectingSQL("delete from STATE_ROW");
        assertThrows(IllegalStateException.class, client::commitTransaction);
        client.release();
        assertNextClientIsClean();
    }

    @Test(timeout = 10000)
    public void schemaOfFailedEagerAcquireListener() {
        onAcquire = event -> {
            execute(connection(event), "set schema TENANT_A");
            throw failure;
        };
        assertThrows(IllegalStateException.class, () -> server.acquireClientSession(eager()));
        assertNextClientIsClean();
    }

    /** The release listeners were not called for the new connection. */
    @Test(timeout = 10000)
    public void schemaOfConnectionReplacedDuringRelease() {
        ClientSession client = server.acquireClientSession(exclusive());
        client.executeSQL("select ID from STATE_ROW");
        onAcquire = event -> execute(connection(event), "set schema TENANT_A");
        onRelease = event -> ((AbstractSession) event.getSession()).executeSQL("select 1");
        connections.get(0).dead = true;
        client.getWriteConnection().setIsValid(false);
        client.release();
        assertNextClientIsClean();
    }

    /** The next attempt starts after a DatabaseException of a listener, the transaction is already open then. */
    @Test(timeout = 10000)
    public void transactionOfRetryWithFailedListener() {
        AtomicInteger attempts = new AtomicInteger();
        onAcquire = event -> {
            if (!connections.get(0).equals(connectionOf(event))) {
                attempts.incrementAndGet();
                assertEquals("rows of the attempt before", "0", query(accessor(event), "select count(*) from STATE_ROW"));
                execute(connection(event), INSERT);
                throw DatabaseException.sqlException(new SQLException("test listener"));
            }
        };
        connections.get(0).dead = true;
        ClientSession client = server.acquireClientSession();
        client.beginTransaction();
        assertThrows(DatabaseException.class, () -> client.executeNonSelectingSQL("delete from STATE_ROW"));
        client.rollbackTransaction();
        client.release();
        assertEquals(2, attempts.get());
        assertNextClientIsClean();
    }

    /** A listener that executes SQL fails on the dead connection, that must not prevent the retry. */
    @Test(timeout = 10000)
    public void retryWithReleaseListenerThatUsesDeadConnection() {
        for (boolean useSession : new boolean[] {false, true}) {
            connections.forEach(connection -> connection.dead = true);
            onRelease = event -> {
                if (useSession) {
                    ((AbstractSession) event.getSession()).executeSQL("select 1");
                } else {
                    try (var statement = connection(event).createStatement()) {
                        statement.execute("select 1");
                    } catch (SQLException e) {
                        throw DatabaseException.sqlException(e);
                    }
                }
            };
            ClientSession client = server.acquireClientSession();
            client.beginTransaction();
            client.executeNonSelectingSQL("delete from STATE_ROW");
            client.commitTransaction();
            client.release();
            assertNextClientIsClean();
        }
    }

    @Test(timeout = 10000)
    public void retryWithFailedReleaseListener() {
        connections.get(0).dead = true;
        onRelease = event -> {
            throw failure;
        };
        ClientSession client = server.acquireClientSession();
        client.beginTransaction();
        assertSame(failure, assertThrows(IllegalStateException.class,
                () -> client.executeNonSelectingSQL("delete from STATE_ROW")));
        client.rollbackTransaction();
        client.release();
        assertNextClientIsClean();
    }

    @Test(timeout = 10000)
    public void beginFailsInEveryRetry() {
        for (ConnectionPolicy policy : List.of(new ConnectionPolicy("default"), eager())) {
            ClientSession client = server.acquireClientSession(policy);
            connections.forEach(connection -> connection.dead = true);
            newConnectionsAreDead = true;
            assertThrows(DatabaseException.class, () -> {
                client.beginTransaction();
                client.executeNonSelectingSQL("delete from STATE_ROW");
            });
            newConnectionsAreDead = false;
            if (client.isInTransaction()) {
                client.rollbackTransaction();
            }
            client.release();
            assertNextClientIsClean();
        }
    }

    /** The connection comes from the second pool, but the client session keeps it under the name of the first one. */
    @Test(timeout = 10000)
    public void retryAfterFailover() {
        ConnectionPool failed = new ConnectionPool("failed", server.getLogin(), 1, 1, server) {
            {
                isDead = true;
                timeOfDeath = System.currentTimeMillis();
            }
        };
        failed.addFailoverConnectionPool("second");
        server.getConnectionPools().put("failed", failed);
        connections.forEach(connection -> connection.dead = true);
        ClientSession client = server.acquireClientSession("failed");
        client.beginTransaction();
        client.executeNonSelectingSQL("delete from STATE_ROW");
        client.executeNonSelectingSQL("delete from STATE_ROW");
        assertEquals(Set.of("failed"), client.getWriteConnections().keySet());
        client.commitTransaction();
        client.release();
        assertNextClientIsClean();
    }

    /** The listeners of one connection may use the other connections of the client session. */
    @Test(timeout = 10000)
    public void releaseListenerUsesOtherConnection() {
        for (String poolName : List.of("default", "second")) {
            onRelease = event -> {
                if (accessor(event).getPool().getName().equals(poolName)) {
                    ((AbstractSession) event.getSession()).executeSQL("select 1");
                }
            };
            ClientSession client = server.acquireClientSession();
            client.beginTransaction();
            client.executeNonSelectingSQL("delete from STATE_ROW where ID = 0");
            executeIn(client, "second", "delete from STATE_ROW where ID = 0");
            client.commitTransaction();
            client.release();
            assertNextClientIsClean();
        }
    }

    /** The client session has no connection of the default pool yet, and the listener acquires one. */
    @Test(timeout = 10000)
    public void releaseListenerAcquiresDefaultConnection() {
        onAcquire = event -> execute(connection(event), "set schema TENANT_A");
        onRelease = event -> {
            if (accessor(event).getPool().getName().equals("second")) {
                ((AbstractSession) event.getSession()).executeSQL("select 1");
            }
            execute(connection(event), "set schema PUBLIC");
        };
        ClientSession client = server.acquireClientSession();
        client.beginTransaction();
        executeIn(client, "second", "delete from PUBLIC.STATE_ROW");
        client.commitTransaction();
        client.release();
        assertNextClientIsClean();
    }

    /** Another client session may use the connection as soon as it is in the pool. */
    @Test(timeout = 10000)
    public void customizationIsClearedBeforeConnectionIsAvailable() {
        customize = true;
        ClientSession client = server.acquireClientSession();
        client.beginTransaction();
        client.executeNonSelectingSQL("delete from STATE_ROW");
        client.commitTransaction();
        client.release();
        assertEquals(List.of("customize", "clear in use"), events);
    }

    @Test(timeout = 10000)
    public void failedClearOfCustomization() {
        customize = true;
        failClear = true;
        ClientSession client = server.acquireClientSession();
        client.beginTransaction();
        client.executeNonSelectingSQL("delete from STATE_ROW");
        assertThrows(IllegalStateException.class, client::commitTransaction);
        client.release();
        customize = false;
        failClear = false;
        assertTrue(connections.get(0).closed);
        assertNextClientIsClean();
    }

    /** The exception of the listener is reported, and everything is cleaned up while the connection is open. */
    @Test(timeout = 10000)
    public void failuresWhileExternalConnectionIsClosed() {
        addExternalPool("external");
        customize = true;
        ConnectionPolicy policy = new ConnectionPolicy("external");
        policy.setExclusiveMode(ConnectionPolicy.ExclusiveMode.Always);
        for (boolean clearFails : new boolean[] {false, true}) {
            events.clear();
            ClientSession client = server.acquireClientSession(policy);
            client.executeSQL("select ID from STATE_ROW");
            onRelease = event -> {
                throw failure;
            };
            failClose = true;
            failClear = clearFails;
            assertSame(failure, assertThrows(IllegalStateException.class, client::release));
            assertEquals(List.of("customize", "clear in use", "close"), events);
            assertEquals(clearFails ? 2 : 1, failure.getSuppressed().length - (clearFails ? 1 : 0));
            onRelease = event -> { };
        }
    }

    /** The customizer fails again while the pool closes the connection. */
    @Test(timeout = 10000)
    public void waitingThreadGetsSlotAfterFailedClear() throws Exception {
        customize = true;
        failClear = true;
        activeAfterFailedClear = true;
        ClientSession client = server.acquireClientSession();
        client.beginTransaction();
        client.executeNonSelectingSQL("delete from STATE_ROW");
        customize = false;
        ConnectionPool pool = server.getDefaultConnectionPool();
        AtomicReference<Accessor> acquired = new AtomicReference<>();
        Thread waiting = new Thread(() -> acquired.set(pool.acquireConnection()));
        waiting.setDaemon(true);
        waiting.start();
        while (waiting.getState() != Thread.State.WAITING && waiting.getState() != Thread.State.TIMED_WAITING) {
            Thread.sleep(1);
        }
        assertThrows(IllegalStateException.class, client::commitTransaction);
        waiting.join(5000);
        assertFalse("still waiting", waiting.isAlive());
        pool.releaseConnection(acquired.get());
        client.release();
        assertNextClientIsClean();
    }

    /** The exception is the same one if the customizer fails again while the connection is closed. */
    @Test(timeout = 10000)
    public void failedCustomizationOfSeparateConnection() {
        customize = true;
        failCustomize = true;
        failClear = true;
        ConnectionPolicy policy = new ConnectionPolicy((DatabaseLogin) server.getLogin().clone());
        policy.setIsLazy(false);
        assertSame(failure, assertThrows(IllegalStateException.class, () -> server.acquireClientSession(policy)));
        assertEquals(0, server.getNumberOfNonPooledConnectionsUsed());
        customize = false;
        assertNextClientIsClean();
    }

    /** Closing an external connection calls the listeners, the other connections must still belong to the client session. */
    @Test(timeout = 10000)
    public void externalConnectionIsClosedFirst() {
        addExternalPool("external");
        ConnectionPool internal = server.getDefaultConnectionPool();
        for (String poolName : List.of("default", "external")) {
            ConnectionPolicy policy = new ConnectionPolicy(poolName);
            policy.setIsLazy(false);
            ClientSession client = server.acquireClientSession(policy);
            client.beginTransaction();
            executeIn(client, poolName.equals("default") ? "external" : "default", "delete from STATE_ROW");
            client.commitTransaction();
            AtomicInteger released = new AtomicInteger();
            onRelease = event -> {
                released.incrementAndGet();
                assertEquals(0, internal.getConnectionsAvailable().size());
            };
            client.release();
            assertEquals(2, released.get());
            assertNextClientIsClean();
        }
    }

    /** The connection doesn't belong to the client session yet, or it is a new one of a pool. */
    @Test(timeout = 10000)
    public void transactionOfFailedConnectListener() {
        ConnectionPolicy eager = new ConnectionPolicy((DatabaseLogin) server.getLogin().clone());
        eager.setIsLazy(false);
        ConnectionPolicy lazy = new ConnectionPolicy((DatabaseLogin) server.getLogin().clone());
        lazy.setIsLazy(true);
        ConnectionPool empty = new ConnectionPool("empty", server.getLogin(), 0, 1, server);
        empty.startUp();
        server.getConnectionPools().put("empty", empty);
        for (ConnectionPolicy policy : List.of(eager, lazy, new ConnectionPolicy("empty"))) {
            onConnect = event -> {
                openTransaction(event);
                throw failure;
            };
            assertSame(failure, assertThrows(IllegalStateException.class, () -> {
                ClientSession client = server.acquireClientSession(policy);
                client.beginTransaction();
                client.executeNonSelectingSQL("delete from STATE_ROW");
            }));
            onConnect = event -> { };
            assertEquals(0, failure.getSuppressed().length);
            assertEquals(0, server.getNumberOfNonPooledConnectionsUsed());
            assertTrue(connections.get(connections.size() - 1).closed);
            assertNextClientIsClean();
        }
    }

    /** Only the transaction manager may end its transaction, also with an EclipseLink pool. */
    @Test(timeout = 10000)
    public void externalTransactionIsNotRolledBack() {
        for (boolean externalPooling : new boolean[] {false, true}) {
            DatabaseLogin login = (DatabaseLogin) server.getLogin().clone();
            login.useExternalTransactionController();
            ConnectionPool pool;
            if (externalPooling) {
                login.useExternalConnectionPooling();
                pool = new ExternalConnectionPool("managed", login, server);
            } else {
                pool = new ConnectionPool("managed", login, 1, 1, server);
            }
            pool.startUp();
            server.getConnectionPools().put("managed", pool);
            onAcquire = event -> {
                try {
                    connection(event).setAutoCommit(false);
                } catch (SQLException e) {
                    throw new AssertionError(e);
                }
                throw failure;
            };
            ClientSession client = server.acquireClientSession("managed");
            client.beginTransaction();
            assertThrows(IllegalStateException.class, () -> client.executeNonSelectingSQL("delete from STATE_ROW"));
            client.rollbackTransaction();
            client.release();
            assertFalse(events.contains("rollback"));
            assertTrue(connections.get(connections.size() - 1).closed);
            assertEquals(0, pool.getTotalNumberOfConnections());
        }
    }

    /** A listener can use all connections of the client session, so none of them may be used again if it fails. */
    @Test(timeout = 10000)
    public void failedListenerChangesOtherConnection() {
        addExternalPool("external");
        for (String failing : List.of("default", "second", "external")) {
            for (RuntimeException exception : List.of(failure, DatabaseException.sqlException(new SQLException("test")))) {
                ClientSession client = server.acquireClientSession(eager());
                client.beginTransaction();
                for (String poolName : List.of("default", "second", "external")) {
                    executeIn(client, poolName, "delete from STATE_ROW");
                }
                onRelease = event -> {
                    if (accessor(event).getPool().getName().equals(failing)) {
                        client.getWriteConnections().forEach((name, accessor) -> {
                            if (!name.equals("external")) {
                                execute((Connection) accessor.getDatasourceConnection(), "set schema TENANT_A");
                            }
                        });
                        throw exception;
                    }
                };
                try {
                    client.commitTransaction();
                    client.release();
                } catch (RuntimeException e) {
                    if (client.isInTransaction()) {
                        client.rollbackTransaction();
                    }
                    client.release();
                }
                assertNextClientIsClean();
            }
        }
    }

    /** The slot is freed when the listener's query removes the dead connection, and must not be freed again. */
    @Test(timeout = 10000)
    public void deadSeparateConnectionWithFailedClose() {
        ConnectionPolicy policy = new ConnectionPolicy((DatabaseLogin) server.getLogin().clone());
        policy.setExclusiveMode(ConnectionPolicy.ExclusiveMode.Always);
        ClientSession client = server.acquireClientSession(policy);
        client.executeNonSelectingSQL("delete from STATE_ROW");
        assertEquals(1, server.getNumberOfNonPooledConnectionsUsed());
        connections.get(connections.size() - 1).dead = true;
        failClose = true;
        onRelease = event -> ((AbstractSession) event.getSession()).executeSQL("select ID from STATE_ROW");
        assertThrows(DatabaseException.class, client::release);
        failClose = false;
        assertEquals(0, server.getNumberOfNonPooledConnectionsUsed());
        assertNextClientIsClean();
    }

    /** The first write marks the pool as dead and fails over to one that gets the write anyway. The next ones skip it. */
    @Test(timeout = 10000)
    public void replicatedWriteWithDeadPool() throws SQLException {
        for (List<String> pools : List.of(List.of("primary", "second"), List.of("second", "primary"))) {
            ConnectionPool primary = addExternalPool("primary");
            primary.addFailoverConnectionPool(pools.get(0).equals("primary") ? "second" : "external");
            addExternalPool("external");
            ((TestConnector) ((DatabaseLogin) primary.getLogin()).getConnector()).dead = true;
            ReplicationPartitioningPolicy replication = new ReplicationPartitioningPolicy(pools);
            for (int i = 1; i <= 2; i++) {
                ClientSession client = server.acquireClientSession("second");
                client.beginTransaction();
                DataModifyQuery query = new DataModifyQuery(INSERT);
                query.setPartitioningPolicy(replication);
                client.executeQuery(query);
                client.commitTransaction();
                client.release();
                assertTrue(primary.isDead());
                try (var statement = database.createStatement()) {
                    // The failover pool "external" isn't one of the policy, so it gets the write of the dead pool.
                    assertEquals(i == 1 && pools.get(0).equals("second") ? 2 : 1, statement.executeUpdate("delete from STATE_ROW"));
                }
            }
            Accessor direct = primary.acquireConnection();
            assertEquals(pools.get(0).equals("primary") ? "second" : "external", direct.getPool().getName());
            direct.getPool().releaseConnection(direct);
            assertNextClientIsClean();
        }
    }

    /** Both pools fail over to a third one that doesn't belong to the policy. */
    @Test(timeout = 10000)
    public void replicatedWritesWithAllPoolsDead() throws SQLException {
        addExternalPool("third");
        for (String poolName : List.of("first", "other")) {
            ConnectionPool pool = addExternalPool(poolName);
            pool.addFailoverConnectionPool("third");
            ((TestConnector) ((DatabaseLogin) pool.getLogin()).getConnector()).dead = true;
        }
        for (boolean dead : new boolean[] {false, true}) {
            assertEquals(dead, server.getConnectionPool("first").isDead());
            ClientSession client = server.acquireClientSession();
            client.beginTransaction();
            for (int i = 0; i < 2; i++) {
                DataModifyQuery query = new DataModifyQuery(INSERT);
                query.setPartitioningPolicy(new ReplicationPartitioningPolicy("first", "other"));
                client.executeQuery(query);
                assertFalse("written to the default pool", client.getWriteConnections().containsKey("default"));
            }
            client.commitTransaction();
            client.release();
            try (var statement = database.createStatement()) {
                assertEquals(2, statement.executeUpdate("delete from STATE_ROW"));
            }
            assertNextClientIsClean();
        }
        server.getConnectionPool("first").getFailoverConnectionPools().clear();
        ClientSession client = server.acquireClientSession();
        client.beginTransaction();
        DataModifyQuery query = new DataModifyQuery(INSERT);
        query.setPartitioningPolicy(new ReplicationPartitioningPolicy("first", "other"));
        assertThrows(QueryException.class, () -> client.executeQuery(query));
        client.rollbackTransaction();
        client.release();
        assertNextClientIsClean();
    }

    /** An exclusive session uses its first connection for all pools, it must execute the query only once. */
    @Test(timeout = 10000)
    public void unionPolicyWithExclusiveSession() {
        execute(((Connection) server.getDefaultConnectionPool().getConnectionsAvailable().get(0).getDatasourceConnection()), INSERT);
        for (ConnectionPolicy policy : List.of(new ConnectionPolicy("default"), exclusive())) {
            ClientSession client = server.acquireClientSession(policy);
            for (int i = 0; i < 2; i++) {
                DataReadQuery query = new DataReadQuery(new SQLCall("select ID from STATE_ROW"));
                query.setPartitioningPolicy(new UnionPartitioningPolicy("default", "second"));
                assertEquals(client.isExclusiveIsolatedClientSession() ? 1 : 2, ((List<?>) client.executeQuery(query)).size());
            }
            client.release();
        }
        execute(((Connection) server.getDefaultConnectionPool().getConnectionsAvailable().get(0).getDatasourceConnection()), "delete from STATE_ROW");
        assertNextClientIsClean();
    }

    /** A lazy relation can be loaded after the release, its connection must not be kept. */
    @Test(timeout = 10000)
    public void queryAfterFailedRelease() {
        for (boolean beforeConnection : new boolean[] {false, true}) {
            ClientSession client = server.acquireClientSession(exclusive());
            client.executeNonSelectingSQL("delete from STATE_ROW");
            if (beforeConnection) {
                onReleaseClient = event -> {
                    throw failure;
                };
            } else {
                onRelease = event -> {
                    throw failure;
                };
            }
            assertThrows(IllegalStateException.class, client::release);
            onReleaseClient = event -> { };
            onRelease = event -> { };
            assertFalse(client.isActive());
            client.executeNonSelectingSQL("delete from STATE_ROW");
            assertNextClientIsClean();
        }
    }

    /** This listener doesn't get a connection, it may have used all of them. */
    @Test(timeout = 10000)
    public void failedReleaseListenerOfClientSession() {
        for (ConnectionPolicy policy : List.of(exclusive(), eager())) {
            for (Throwable thrown : List.of(failure, new AssertionError("test listener"))) {
                ClientSession client = server.acquireClientSession(policy);
                client.beginTransaction();
                client.executeNonSelectingSQL("delete from STATE_ROW");
                executeIn(client, "second", "delete from STATE_ROW");
                client.commitTransaction();
                onReleaseClient = event -> {
                    openTransaction(client.getWriteConnection());
                    for (Accessor accessor : client.getWriteConnections().values()) {
                        execute((Connection) accessor.getDatasourceConnection(), "set schema TENANT_A");
                    }
                    throwUnchecked(thrown);
                };
                assertSame(thrown, assertThrows(Throwable.class, client::release));
                onReleaseClient = event -> { };
                assertNextClientIsClean();
            }
        }
    }

    /** Closing the connection must neither commit the work of the listener nor hide its exception. */
    @Test(timeout = 10000)
    public void failedReleaseListenerOfClientSessionWithSeparateConnection() {
        addExternalPool("external");
        ConnectionPolicy external = exclusive();
        external.setPoolName("external");
        ConnectionPolicy nonPooled = new ConnectionPolicy(server.getLogin());
        nonPooled.setExclusiveMode(ConnectionPolicy.ExclusiveMode.Always);
        for (ConnectionPolicy policy : List.of(external, nonPooled)) {
            ClientSession client = server.acquireClientSession(policy);
            client.executeSQL("select ID from STATE_ROW");
            onReleaseClient = event -> {
                openTransaction(client.getWriteConnection());
                throw failure;
            };
            onRelease = event -> {
                throw new IllegalStateException("test release");
            };
            assertSame(failure, assertThrows(IllegalStateException.class, client::release));
            assertEquals("test release", failure.getSuppressed()[0].getMessage());
            assertTrue(connections.get(connections.size() - 1).closed);
            onReleaseClient = event -> { };
            assertNextClientIsClean();
        }
    }

    /** The listener of one connection acquires another one, whose listener may even acquire the first one again. */
    @Test(timeout = 10000)
    public void releaseListenerAcquiresExternalConnection() {
        addExternalPool("external");
        addExternalPool("external2");
        for (boolean both : new boolean[] {false, true}) {
            ClientSession client = server.acquireClientSession("external");
            client.beginTransaction();
            executeIn(client, "second", "delete from STATE_ROW");
            onRelease = event -> {
                switch (accessor(event).getPool().getName()) {
                case "second" -> client.executeNonSelectingSQL("delete from STATE_ROW");
                case "external" -> executeIn(client, "external2", "delete from STATE_ROW");
                case "external2" -> {
                    if (both) {
                        client.executeNonSelectingSQL("delete from STATE_ROW");
                    }
                }
                }
            };
            client.commitTransaction();
            client.release();
            assertFalse(client.hasWriteConnection());
            assertEquals("open connections", 0, openConnections());
            assertNextClientIsClean();
        }
    }

    /** The end of the listener's query must not close the connection again and call the listener again. */
    @Test(timeout = 10000)
    public void releaseListenerUsesExternalConnection() {
        addExternalPool("external");
        AtomicInteger released = new AtomicInteger();
        ClientSession client = server.acquireClientSession("external");
        client.beginTransaction();
        client.executeNonSelectingSQL("delete from STATE_ROW");
        onRelease = event -> {
            released.incrementAndGet();
            ((AbstractSession) event.getSession()).executeSQL("select ID from STATE_ROW");
            ((AbstractSession) event.getSession()).executeSQL("select ID from STATE_ROW");
        };
        client.commitTransaction();
        client.release();
        assertEquals(1, released.get());
        assertEquals("open connections", 0, openConnections());
        assertNextClientIsClean();
    }

    private long openConnections() {
        return connections.stream().filter(connection -> !connection.closed && !connection.initial
                && server.getConnectionPools().values().stream().flatMap(pool -> pool.getConnectionsAvailable().stream())
                        .noneMatch(accessor -> accessor.getDatasourceConnection() == connection.proxy)).count();
    }

    private ConnectionPool addExternalPool(String name) {
        DatabaseLogin login = (DatabaseLogin) server.getLogin().clone();
        login.setConnector(new TestConnector());
        login.useExternalConnectionPooling();
        ConnectionPool external = new ExternalConnectionPool(name, login, server);
        external.startUp();
        // An external pool never uses its first connection.
        connections.get(connections.size() - 1).initial = true;
        server.getConnectionPools().put(name, external);
        return external;
    }

    private void assertNextClientIsClean() {
        onAcquire = event -> { };
        onRelease = event -> { };
        for (String poolName : List.of("default", "second")) {
            ConnectionPool pool = server.getConnectionPool(poolName);
            assertEquals(poolName, 0, pool.getTotalNumberOfConnections() - pool.getConnectionsAvailable().size());
            ClientSession next = server.acquireClientSession(poolName);
            next.beginTransaction();
            next.executeNonSelectingSQL("delete from PUBLIC.STATE_ROW where ID = 0");
            assertEquals("PUBLIC", query(next.getAccessor(), "select SCHEMA()"));
            next.commitTransaction();
            next.release();
            for (Accessor accessor : pool.getConnectionsAvailable()) {
                assertFalse(accessor.isInTransaction());
                assertEquals("PUBLIC", query(accessor, "select SCHEMA()"));
            }
        }
        try (var statement = database.createStatement(); var rows = statement.executeQuery("select count(*) from STATE_ROW")) {
            rows.next();
            assertEquals("rows of the failed client", 0, rows.getInt(1));
        } catch (SQLException e) {
            throw new AssertionError(e);
        }
    }

    private static String query(Accessor accessor, String sql) {
        try (var statement = ((Connection) accessor.getDatasourceConnection()).createStatement(); var rows = statement.executeQuery(sql)) {
            rows.next();
            return rows.getString(1);
        } catch (SQLException e) {
            throw new AssertionError(e);
        }
    }

    private static void executeIn(ClientSession client, String poolName, String sql) {
        DataModifyQuery query = new DataModifyQuery(sql);
        query.setPartitioningPolicy(new PartitioningPolicy() {
            @Override
            public List<Accessor> getConnectionsForQuery(AbstractSession session, DatabaseQuery query, AbstractRecord arguments) {
                return List.of(getAccessor(poolName, session, query, false));
            }
        });
        client.executeQuery(query);
    }

    private static ConnectionPolicy exclusive() {
        ConnectionPolicy policy = new ConnectionPolicy("default");
        policy.setExclusiveMode(ConnectionPolicy.ExclusiveMode.Always);
        return policy;
    }

    private static ConnectionPolicy eager() {
        ConnectionPolicy policy = new ConnectionPolicy("default");
        policy.setIsLazy(false);
        return policy;
    }

    private static TestConnection connectionOf(SessionEvent event) {
        return (TestConnection) Proxy.getInvocationHandler(connection(event));
    }

    private static Accessor accessor(SessionEvent event) {
        return (Accessor) event.getResult();
    }

    private static Connection connection(SessionEvent event) {
        return (Connection) accessor(event).getDatasourceConnection();
    }

    private static void openTransaction(SessionEvent event) {
        openTransaction(accessor(event));
    }

    private static void openTransaction(Accessor accessor) {
        Connection connection = (Connection) accessor.getDatasourceConnection();
        try {
            connection.setAutoCommit(false);
        } catch (SQLException e) {
            throw new AssertionError(e);
        }
        execute(connection, INSERT);
    }

    private static void throwUnchecked(Throwable failure) {
        if (failure instanceof Error error) {
            throw error;
        }
        throw (RuntimeException) failure;
    }

    private static void execute(Connection connection, String sql) {
        try (var statement = connection.createStatement()) {
            statement.execute(sql);
        } catch (SQLException e) {
            throw new AssertionError(e);
        }
    }

    private class CustomizingPlatform extends H2Platform {
        @Override
        public ConnectionCustomizer createConnectionCustomizer(Accessor accessor, AbstractSession session) {
            return customize && session.isClientSession() ? new TestCustomizer(accessor, session) : null;
        }
    }

    private class TestCustomizer extends ConnectionCustomizer {
        private boolean active;

        TestCustomizer(Accessor accessor, Session session) {
            super(accessor, session);
        }

        @Override
        public void customize() {
            active = true;
            events.add("customize");
            if (failCustomize) {
                throw failure;
            }
        }

        @Override
        public boolean isActive() {
            return active;
        }

        @Override
        public void clear() {
            active = failClear && activeAfterFailedClear;
            Accessor accessor = getAccessor();
            events.add(accessor.getPool() != null && accessor.getPool().getConnectionsAvailable().contains(accessor) ? "clear too late" : "clear in use");
            if (failClear) {
                throw failCustomize ? failure : new IllegalStateException("test clear");
            }
        }
    }

    /** Commits when it is closed, as Oracle does. */
    private class TestConnection implements InvocationHandler {
        private final Connection connection = DriverManager.getConnection(url, "sa", "");
        private final Connection proxy = (Connection) Proxy.newProxyInstance(
                getClass().getClassLoader(), new Class<?>[] {Connection.class}, this);
        private boolean dead;
        private boolean closed;
        private boolean initial;

        TestConnection() throws SQLException {
        }

        @Override
        public Object invoke(Object self, Method method, Object[] arguments) throws Throwable {
            if (method.getName().equals("close")) {
                close();
                return null;
            }
            if (dead && !method.getName().equals("isClosed")) {
                throw new SQLException("dead connection", "08006");
            }
            if (method.getName().equals("rollback")) {
                events.add("rollback");
            }
            try {
                return method.invoke(connection, arguments);
            } catch (InvocationTargetException e) {
                throw e.getCause();
            }
        }

        private void close() throws SQLException {
            if (!closed) {
                closed = true;
                events.add("close");
                if (!connection.getAutoCommit()) {
                    connection.commit();
                }
                connection.close();
                if (failClose) {
                    throw new SQLException("test close");
                }
            }
        }
    }

    private class TestConnector implements Connector {
        private boolean dead;

        @Override
        public Object clone() {
            return this;
        }

        @Override
        public Connection connect(Properties properties, Session session) {
            try {
                TestConnection connection = new TestConnection();
                connection.dead = dead || newConnectionsAreDead;
                connections.add(connection);
                return connection.proxy;
            } catch (SQLException e) {
                throw DatabaseException.sqlException(e);
            }
        }

        @Override
        public void toString(PrintWriter writer) {
        }

        @Override
        public String getConnectionDetails() {
            return url;
        }
    }
}
