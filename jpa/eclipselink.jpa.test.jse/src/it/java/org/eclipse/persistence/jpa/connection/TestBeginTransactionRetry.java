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
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;

import org.eclipse.persistence.descriptors.partitioning.PartitioningPolicy;
import org.eclipse.persistence.exceptions.DatabaseException;
import org.eclipse.persistence.internal.databaseaccess.Accessor;
import org.eclipse.persistence.internal.sessions.AbstractRecord;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.platform.database.H2Platform;
import org.eclipse.persistence.queries.DataModifyQuery;
import org.eclipse.persistence.queries.DatabaseQuery;
import org.eclipse.persistence.sessions.Connector;
import org.eclipse.persistence.sessions.DatabaseLogin;
import org.eclipse.persistence.sessions.Project;
import org.eclipse.persistence.sessions.Session;
import org.eclipse.persistence.sessions.server.ClientSession;
import org.eclipse.persistence.sessions.server.ConnectionPolicy;
import org.eclipse.persistence.sessions.server.ConnectionPool;
import org.eclipse.persistence.sessions.server.ServerSession;
import org.eclipse.persistence.tools.profiler.PerformanceMonitor;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/** An eager client session with connections of two pools starts its next transaction after connections have died. */
public class TestBeginTransactionRetry {
    private static final List<String> POOLS = List.of(ServerSession.DEFAULT_POOL, "second");

    private final Map<String, TestConnector> connectors = new HashMap<>();
    private Connection database;
    private ServerSession server;
    private ClientSession client;

    @Before
    public void createSessions() throws Exception {
        String url = "jdbc:h2:mem:begin-retry-" + UUID.randomUUID();
        database = DriverManager.getConnection(url, "sa", "");
        try (var statement = database.createStatement()) {
            statement.execute("create table BEGIN_RETRY (POOL varchar(20))");
        }
        server = (ServerSession) new Project(login(POOLS.get(0), url)).createServerSession(1, 1);
        server.addConnectionPool(POOLS.get(1), login(POOLS.get(1), url), 1, 1);
        server.dontLogMessages();
        server.login();

        ConnectionPolicy policy = new ConnectionPolicy(POOLS.get(0));
        policy.setIsLazy(false);
        client = server.acquireClientSession(policy);
        // An eager client session keeps the connections of both pools after the transaction.
        writeToBothPools();
        assertEquals(2, client.getWriteConnections().size());
    }

    @After
    public void closeSessions() throws Exception {
        try {
            server.logout();
        } finally {
            database.close();
        }
    }

    @Test(timeout = 10000)
    public void connectionsOfBothPoolsAreDead() throws Exception {
        for (String pool : POOLS) {
            client.getWriteConnections().get(pool).getConnection().close();
        }
        writeToBothPools();
        assertEquals(4, rows());
        assertNothingInUseAfterRelease();
    }

    @Test(timeout = 10000)
    public void connectionOfOnePoolIsDead() throws Exception {
        int rows = 2;
        for (String pool : POOLS) {
            client.getWriteConnections().get(pool).getConnection().close();
            writeToBothPools();
            rows += 2;
            assertEquals(rows, rows());
        }
        assertNothingInUseAfterRelease();
    }

    /** The transaction isn't started on the connection of the other pool. */
    @Test(timeout = 10000)
    public void databaseOfFirstPoolIsDown() throws Exception {
        String first = client.getWriteConnections().keySet().iterator().next();
        client.getWriteConnections().get(first).getConnection().close();
        beginFails(first);
    }

    /** The connection of the other pool is replaced first, its transaction must not stay open. */
    @Test(timeout = 10000)
    public void databaseOfLastPoolIsDown() throws Exception {
        for (String pool : POOLS) {
            client.getWriteConnections().get(pool).getConnection().close();
        }
        // The last one in the order of the begin.
        beginFails(List.copyOf(client.getWriteConnections().keySet()).get(1));
    }

    /** The connection of the other pool is healthy, its transaction must not stay open either. */
    @Test(timeout = 10000)
    public void onlyLastPoolIsDead() throws Exception {
        String last = List.copyOf(client.getWriteConnections().keySet()).get(1);
        client.getWriteConnections().get(last).getConnection().close();
        beginFails(last);
    }

    /** The accessor of the server session is in the pool too, so a client may have a transaction on it. */
    @Test(timeout = 10000)
    public void failedBeginOfServerKeepsTransactionOfClient() throws Exception {
        assertSame(server.getAccessor(), client.getWriteConnections().get(ServerSession.DEFAULT_POOL));
        client.beginTransaction();
        insertIntoBothPools();

        RuntimeException failure = new RuntimeException("begin fails");
        server.setProfiler(new PerformanceMonitor() {
            @Override
            public void startOperationProfile(String operationName) {
                if (operationName.equals(Transaction)) {
                    throw failure;
                }
            }
        });
        assertSame(failure, assertThrows(RuntimeException.class, server::beginTransaction));
        server.setProfiler(null);

        assertTrue(server.getAccessor().isInTransaction());
        client.commitTransaction();
        assertEquals(4, rows());
        server.rollbackTransaction();
        assertNothingInUseAfterRelease();
    }

    private void beginFails(String deadPool) throws Exception {
        connectors.get(deadPool).isDown = true;
        assertThrows(DatabaseException.class, client::beginTransaction);
        for (Accessor accessor : client.getWriteConnections().values()) {
            assertFalse(accessor.isInTransaction());
        }
        client.rollbackTransaction();
        assertNothingInUseAfterRelease();
    }

    private void assertNothingInUseAfterRelease() throws SQLException {
        client.release();
        for (String name : POOLS) {
            ConnectionPool pool = server.getConnectionPool(name);
            assertEquals(name, pool.getTotalNumberOfConnections(), pool.getConnectionsAvailable().size());
            int open = 0;
            for (Connection connection : connectors.get(name).connections) {
                if (!connection.isClosed()) {
                    open++;
                    assertTrue(name, connection.getAutoCommit());
                }
            }
            assertEquals(name, pool.getTotalNumberOfConnections(), open);
        }
    }

    private void writeToBothPools() {
        client.beginTransaction();
        insertIntoBothPools();
        client.commitTransaction();
    }

    private void insertIntoBothPools() {
        for (String pool : POOLS) {
            DataModifyQuery query = new DataModifyQuery("insert into BEGIN_RETRY values ('" + pool + "')");
            query.setPartitioningPolicy(new SinglePoolPolicy(pool));
            client.executeQuery(query);
        }
    }

    private int rows() throws SQLException {
        try (var statement = database.createStatement();
                var result = statement.executeQuery("select count(*) from BEGIN_RETRY")) {
            result.next();
            return result.getInt(1);
        }
    }

    private DatabaseLogin login(String pool, String url) {
        TestConnector connector = new TestConnector(url);
        connectors.put(pool, connector);
        DatabaseLogin login = new DatabaseLogin(new H2Platform());
        login.setConnector(connector);
        login.setDelayBetweenConnectionAttempts(1);
        return login;
    }

    private static class SinglePoolPolicy extends PartitioningPolicy {
        private final String pool;

        SinglePoolPolicy(String pool) {
            this.pool = pool;
        }

        @Override
        public List<Accessor> getConnectionsForQuery(AbstractSession session, DatabaseQuery query, AbstractRecord arguments) {
            return List.of(getAccessor(pool, session, query, false));
        }
    }

    private static class TestConnector implements Connector {
        private final String url;
        private final List<Connection> connections = new ArrayList<>();
        private boolean isDown;

        TestConnector(String url) {
            this.url = url;
        }

        @Override
        public Connection connect(Properties properties, Session session) {
            try {
                if (isDown) {
                    throw new SQLException("The database is down", "08001");
                }
                Connection connection = DriverManager.getConnection(url, "sa", "");
                connections.add(connection);
                return connection;
            } catch (SQLException exception) {
                throw DatabaseException.sqlException(exception);
            }
        }

        @Override
        public Object clone() {
            return this;
        }

        @Override
        public String getConnectionDetails() {
            return url;
        }

        @Override
        public void toString(PrintWriter writer) {
            writer.print(url);
        }
    }
}
