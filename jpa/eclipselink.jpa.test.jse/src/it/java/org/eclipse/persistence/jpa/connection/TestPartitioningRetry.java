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
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.List;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;

import org.eclipse.persistence.descriptors.partitioning.HashPartitioningPolicy;
import org.eclipse.persistence.descriptors.partitioning.PartitioningPolicy;
import org.eclipse.persistence.descriptors.partitioning.PinnedPartitioningPolicy;
import org.eclipse.persistence.descriptors.partitioning.RangePartition;
import org.eclipse.persistence.descriptors.partitioning.RangePartitioningPolicy;
import org.eclipse.persistence.descriptors.partitioning.ReplicationPartitioningPolicy;
import org.eclipse.persistence.descriptors.partitioning.RoundRobinPartitioningPolicy;
import org.eclipse.persistence.descriptors.partitioning.UnionPartitioningPolicy;
import org.eclipse.persistence.descriptors.partitioning.ValuePartitioningPolicy;
import org.eclipse.persistence.exceptions.DatabaseException;
import org.eclipse.persistence.platform.database.H2Platform;
import org.eclipse.persistence.queries.DataModifyQuery;
import org.eclipse.persistence.sessions.Connector;
import org.eclipse.persistence.sessions.DatabaseLogin;
import org.eclipse.persistence.sessions.Project;
import org.eclipse.persistence.sessions.Session;
import org.eclipse.persistence.sessions.server.ClientSession;
import org.eclipse.persistence.sessions.server.ConnectionPolicy;
import org.eclipse.persistence.sessions.server.ConnectionPool;
import org.eclipse.persistence.sessions.server.ServerSession;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;

/**
 * If the connections of the pools are dead, the begin of the transaction is tried again with a new connection.
 * The query of a partitioning policy must be executed on the new connection, or fail if there is none.
 */
public class TestPartitioningRetry {
    private static final List<String> POOLS = List.of("default", "second");

    private String url;
    private Connection database;
    private ServerSession server;
    private boolean newConnectionsDie = true;
    private volatile boolean dead;

    @Before
    public void login() throws SQLException {
        url = "jdbc:h2:mem:partitioning-retry-" + UUID.randomUUID();
        database = DriverManager.getConnection(url, "sa", "");
        try (var statement = database.createStatement()) {
            statement.execute("create table RETRY_ROW (ID integer)");
        }
        DatabaseLogin login = new DatabaseLogin(new H2Platform());
        login.setConnector(new TestConnector());
        login.setQueryRetryAttemptCount(2);
        login.setDelayBetweenConnectionAttempts(1);
        server = (ServerSession) new Project(login).createServerSession(1, 1);
        server.dontLogMessages();
        server.addConnectionPool("second", login, 1, 1);
        server.login();
        newConnectionsDie = false;
    }

    @After
    public void logout() throws SQLException {
        try (Connection toClose = database) {
            server.logout();
        }
    }

    @Test(timeout = 10000)
    public void roundRobin() throws SQLException {
        assertExecutedOnNewConnection(new RoundRobinPartitioningPolicy(POOLS), false, 1);
    }

    @Test(timeout = 10000)
    public void roundRobinExclusive() throws SQLException {
        assertExecutedOnNewConnection(new RoundRobinPartitioningPolicy(POOLS), true, 1);
    }

    @Test(timeout = 10000)
    public void roundRobinWithReplicatedWrites() throws SQLException {
        RoundRobinPartitioningPolicy policy = new RoundRobinPartitioningPolicy(POOLS);
        policy.setReplicateWrites(true);
        assertExecutedOnNewConnection(policy, false, 2);
    }

    @Test(timeout = 10000)
    public void replication() throws SQLException {
        assertExecutedOnNewConnection(new ReplicationPartitioningPolicy(POOLS), false, 2);
    }

    @Test(timeout = 10000)
    public void union() throws SQLException {
        UnionPartitioningPolicy policy = new UnionPartitioningPolicy(true);
        policy.setConnectionPools(POOLS);
        assertExecutedOnNewConnection(policy, false, 2);
    }

    @Test(timeout = 10000)
    public void pinned() throws SQLException {
        assertExecutedOnNewConnection(new PinnedPartitioningPolicy("second"), false, 1);
    }

    @Test(timeout = 10000)
    public void hash() throws SQLException {
        HashPartitioningPolicy policy = new HashPartitioningPolicy("ID");
        policy.setConnectionPools(POOLS);
        assertExecutedOnNewConnection(policy, false, 1);
    }

    @Test(timeout = 10000)
    public void range() throws SQLException {
        RangePartitioningPolicy policy = new RangePartitioningPolicy("ID");
        policy.addPartition(new RangePartition("second", 0, 9));
        assertExecutedOnNewConnection(policy, false, 1);
    }

    @Test(timeout = 10000)
    public void value() throws SQLException {
        ValuePartitioningPolicy policy = new ValuePartitioningPolicy("ID");
        policy.addPartition(1, "second");
        assertExecutedOnNewConnection(policy, false, 1);
    }

    @Test(timeout = 10000)
    public void ignoredFailure() {
        assertNotConnected(null);
    }

    @Test(timeout = 10000)
    public void ignoredFailureRoundRobin() {
        assertNotConnected(new RoundRobinPartitioningPolicy(POOLS));
    }

    @Test(timeout = 10000)
    public void ignoredFailureReplication() {
        assertNotConnected(new ReplicationPartitioningPolicy(POOLS));
    }

    @Test(timeout = 10000)
    public void ignoredFailurePinned() {
        assertNotConnected(new PinnedPartitioningPolicy("second"));
    }

    /** The new connections are dead too, and the exception handler ignores that. The insert must not be lost silently. */
    private void assertNotConnected(PartitioningPolicy policy) {
        server.setExceptionHandler(exception -> {
            if (exception instanceof DatabaseException failure && failure.isCommunicationFailure()) {
                return null;
            }
            throw exception;
        });
        ClientSession client = server.acquireClientSession();
        newConnectionsDie = true;
        dead = true;
        client.beginTransaction();
        DataModifyQuery insert = new DataModifyQuery("insert into RETRY_ROW values (1)");
        insert.setPartitioningPolicy(policy);
        DatabaseException exception = assertThrows(DatabaseException.class, () -> client.executeQuery(insert));
        assertEquals(DatabaseException.DATABASE_ACCESSOR_NOT_CONNECTED, exception.getErrorCode());
        client.rollbackTransaction();
        client.release();
    }

    /** Insert two rows in one transaction, both must be written by the new connections. */
    private void assertExecutedOnNewConnection(PartitioningPolicy policy, boolean exclusive, int copies) throws SQLException {
        ConnectionPolicy connectionPolicy = new ConnectionPolicy("default");
        if (exclusive) {
            connectionPolicy.setExclusiveMode(ConnectionPolicy.ExclusiveMode.Always);
        }
        ClientSession client = server.acquireClientSession(connectionPolicy);
        dead = true;
        client.beginTransaction();
        for (int i = 0; i < 2; i++) {
            DataModifyQuery insert = new DataModifyQuery("insert into RETRY_ROW values (#ID)");
            insert.addArgument("ID", Integer.class);
            insert.setPartitioningPolicy(policy);
            client.executeQuery(insert, List.of(1));
        }
        client.commitTransaction();
        client.release();
        try (var statement = database.createStatement(); var rows = statement.executeQuery("select count(*) from RETRY_ROW")) {
            rows.next();
            assertEquals(2 * copies, rows.getInt(1));
        }
        for (String name : POOLS) {
            ConnectionPool pool = server.getConnectionPool(name);
            assertEquals("connections in use of " + name, 0,
                    pool.getTotalNumberOfConnections() - pool.getConnectionsAvailable().size());
        }
    }

    /** The connections that are opened by the login can die, the later ones can't. */
    private class TestConnector implements Connector {
        @Override
        public Connection connect(Properties properties, Session session) {
            Connection connection;
            try {
                connection = DriverManager.getConnection(url, "sa", "");
            } catch (SQLException exception) {
                throw DatabaseException.sqlException(exception);
            }
            if (!newConnectionsDie) {
                return connection;
            }
            Set<String> allowed = Set.of("close", "isClosed");
            return (Connection) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] {Connection.class},
                    (proxy, method, arguments) -> {
                        if (dead && !allowed.contains(method.getName())) {
                            throw new SQLException("connection is dead", "08006");
                        }
                        try {
                            return method.invoke(connection, arguments);
                        } catch (InvocationTargetException exception) {
                            throw exception.getCause();
                        }
                    });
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
