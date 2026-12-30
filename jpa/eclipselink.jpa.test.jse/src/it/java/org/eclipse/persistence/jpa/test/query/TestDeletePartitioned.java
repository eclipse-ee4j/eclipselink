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
package org.eclipse.persistence.jpa.test.query;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.PersistenceConfiguration;
import jakarta.persistence.Table;

import org.eclipse.persistence.descriptors.partitioning.HashPartitioningPolicy;
import org.eclipse.persistence.descriptors.partitioning.PartitioningPolicy;
import org.eclipse.persistence.descriptors.partitioning.PinnedPartitioningPolicy;
import org.eclipse.persistence.descriptors.partitioning.ReplicationPartitioningPolicy;
import org.eclipse.persistence.descriptors.partitioning.RoundRobinPartitioningPolicy;
import org.eclipse.persistence.descriptors.partitioning.UnionPartitioningPolicy;
import org.eclipse.persistence.queries.DataReadQuery;
import org.eclipse.persistence.queries.DeleteAllQuery;
import org.eclipse.persistence.queries.SQLCall;
import org.eclipse.persistence.sessions.server.ClientSession;
import org.eclipse.persistence.sessions.SessionEvent;
import org.eclipse.persistence.sessions.SessionEventAdapter;
import org.eclipse.persistence.sessions.server.ConnectionPolicy;
import org.eclipse.persistence.sessions.server.ConnectionPool;
import org.eclipse.persistence.sessions.server.ServerSession;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;
import org.junit.runners.Parameterized.Parameters;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/**
 * DELETE statements with a condition on a collection table, executed on two databases. Each database has its own rows:
 * the keys of one must not be used on the other one, and the condition must be right on both.
 */
@RunWith(Parameterized.class)
public class TestDeletePartitioned {
    private static final List<String> POOLS = List.of("default", "second");

    @Entity(name = "PartitionedProduct")
    @Table(name = "PARTITIONED_PRODUCT")
    public static class PartitionedProduct {
        @Id
        int id;
        @Column(name = "CODE")
        String code;
        @ElementCollection
        @CollectionTable(name = "PARTITIONED_LABEL", joinColumns = @JoinColumn(name = "PRODUCT_CODE", referencedColumnName = "CODE"))
        @Column(name = "LABEL")
        Set<String> labels = new HashSet<>();
        /** The same column again. If the rows of one table are deleted, the other ones must be deleted by code. */
        @ElementCollection
        @CollectionTable(name = "PARTITIONED_TAG", joinColumns = @JoinColumn(name = "PRODUCT_CODE", referencedColumnName = "CODE"))
        @Column(name = "TAG")
        Set<String> tags = new HashSet<>();
    }

    private final String collection;
    private final List<Connection> databases = new ArrayList<>();
    private EntityManagerFactory emf;
    private ServerSession server;

    public TestDeletePartitioned(String collection) {
        this.collection = collection;
    }

    /** The condition of the DELETE is on this collection. */
    @Parameters(name = "{0}")
    public static List<String> collections() {
        return List.of("labels", "tags");
    }

    @Before
    public void setUp() throws SQLException {
        List<String> urls = new ArrayList<>();
        for (String pool : POOLS) {
            String url = "jdbc:h2:mem:delete-partitioned-" + pool + UUID.randomUUID();
            urls.add(url);
            databases.add(DriverManager.getConnection(url, "sa", ""));
            execute(databases.size() - 1, "CREATE TABLE PARTITIONED_PRODUCT (ID INTEGER PRIMARY KEY, CODE VARCHAR(20) UNIQUE)");
            for (String table : List.of("LABEL", "TAG")) {
                execute(databases.size() - 1, "CREATE TABLE PARTITIONED_" + table + " (PRODUCT_CODE VARCHAR(20) REFERENCES PARTITIONED_PRODUCT (CODE), " + table + " VARCHAR(20))");
            }
        }
        emf = new PersistenceConfiguration("delete-partitioned").managedClass(PartitionedProduct.class)
                .property("jakarta.persistence.jdbc.driver", "org.h2.Driver")
                .property("jakarta.persistence.jdbc.url", urls.get(0))
                .property("jakarta.persistence.jdbc.user", "sa")
                .property("jakarta.persistence.jdbc.password", "")
                .property("eclipselink.connection-pool.second.url", urls.get(1))
                .property("eclipselink.connection-pool.second.user", "sa")
                .property("eclipselink.connection-pool.second.password", "")
                .property("eclipselink.cache.shared.default", "false")
                .createEntityManagerFactory();
        server = emf.unwrap(ServerSession.class);
    }

    @After
    public void tearDown() throws SQLException {
        try {
            emf.close();
        } finally {
            for (Connection database : databases) {
                database.close();
            }
        }
    }

    /** The product of the second database has the same code, but doesn't match. */
    @Test
    public void onlyFirstDatabaseMatches() throws SQLException {
        for (PartitioningPolicy policy : List.of(union(), hash(), new ReplicationPartitioningPolicy(POOLS))) {
            for (boolean onServer : List.of(true, false)) {
                insert(0, 1, "a", "wanted");
                insert(1, 2, "a", "other");
                assertEquals(1, delete(policy, onServer));
                assertRows(0, 0, 0);
                assertRows(1, 1, 1);
                clear();
            }
        }
    }

    @Test
    public void onlySecondDatabaseMatches() throws SQLException {
        for (PartitioningPolicy policy : List.of(union(), hash(), new ReplicationPartitioningPolicy(POOLS), new PinnedPartitioningPolicy("second"))) {
            for (boolean onServer : List.of(true, false)) {
                insert(0, 1, "a", "other");
                insert(1, 2, "a", "wanted");
                assertEquals(1, delete(policy, onServer));
                assertRows(0, 1, 1);
                assertRows(1, 0, 0);
                clear();
            }
        }
    }

    @Test
    public void bothDatabasesMatch() throws SQLException {
        RoundRobinPartitioningPolicy roundRobin = new RoundRobinPartitioningPolicy(POOLS);
        roundRobin.setReplicateWrites(true);
        for (PartitioningPolicy policy : List.of(union(), hash(), new ReplicationPartitioningPolicy(POOLS), roundRobin)) {
            for (boolean onServer : List.of(true, false)) {
                for (int database = 0; database < 2; database++) {
                    insert(database, 1, "a", "wanted");
                    insert(database, 2, "b", "wanted");
                    insert(database, 3, "c", "other");
                }
                assertEquals(2, delete(policy, onServer));
                assertRows(0, 1, 1);
                assertRows(1, 1, 1);
                clear();
            }
        }
    }

    /** All statements must be executed on the same one of the databases. */
    @Test
    public void roundRobin() throws SQLException {
        for (boolean onServer : List.of(true, false)) {
            for (int database = 0; database < 2; database++) {
                insert(database, 1, "a", "wanted");
            }
            assertEquals(1, delete(new RoundRobinPartitioningPolicy(POOLS), onServer));
            assertEquals(1, count(0, "PRODUCT") + count(1, "PRODUCT"));
            assertEquals(count(0, "PRODUCT"), count(0, "LABEL"));
            assertEquals(count(1, "PRODUCT"), count(1, "LABEL"));
            clear();
        }
    }

    /** An exclusive client session has a single connection, but the server session uses all databases. */
    @Test
    public void exclusiveConnections() throws SQLException {
        server.getDefaultConnectionPolicy().setExclusiveMode(ConnectionPolicy.ExclusiveMode.Always);
        for (int database = 0; database < 2; database++) {
            insert(database, 1, "a", "wanted");
            insert(database, 2, "b", "other");
        }
        assertEquals(1, delete(union(), true));
        assertRows(0, 1, 1);
        assertRows(1, 1, 1);
    }

    /** A session whose connection isn't from a pool uses all its connections, also for a query without a policy. */
    @Test
    public void connectionOfEarlierQuery() throws SQLException {
        boolean usedBoth = false;
        for (ConnectionPolicy.ExclusiveMode mode : ConnectionPolicy.ExclusiveMode.values()) {
            for (String first : POOLS) {
                // The other products have no labels, so no constraint protects them.
                insert(0, 1, "a", "wanted");
                execute(0, "INSERT INTO PARTITIONED_PRODUCT VALUES (2, 'b')");
                execute(1, "INSERT INTO PARTITIONED_PRODUCT VALUES (1, 'a')");
                insert(1, 2, "b", "wanted");
                ConnectionPolicy policy = new ConnectionPolicy(server.getLogin());
                policy.setExclusiveMode(mode);
                ClientSession client = server.acquireClientSession(policy);
                try {
                    client.beginTransaction();
                    if (first.equals("default")) {
                        client.executeNonSelectingCall(new SQLCall("DELETE FROM PARTITIONED_TAG WHERE TAG = 'none'"));
                    }
                    DataReadQuery read = new DataReadQuery("SELECT ID FROM PARTITIONED_PRODUCT");
                    read.setPartitioningPolicy(new PinnedPartitioningPolicy("second"));
                    client.executeQuery(read);
                    // An exclusive session keeps its first connection.
                    boolean isSecondUsed = client.getWriteConnections().containsKey("second");
                    boolean isFirstUsed = client.getWriteConnections().size() > (isSecondUsed ? 1 : 0);
                    usedBoth |= isFirstUsed && isSecondUsed;
                    DeleteAllQuery query = new DeleteAllQuery(PartitionedProduct.class);
                    query.setSelectionCriteria(query.getExpressionBuilder().anyOf(collection).equal("wanted"));
                    assertEquals(1, client.executeQuery(query));
                    client.commitTransaction();
                    assertEquals(isFirstUsed ? List.of(2) : List.of(1, 2), ids(0));
                    assertEquals(isSecondUsed ? List.of(1) : List.of(1, 2), ids(1));
                } finally {
                    client.release();
                }
                clear();
            }
        }
        assertTrue(usedBoth);
    }

    /** The connection of a session that isn't lazy comes from the default pool, but the policy selects another one. */
    @Test
    public void connectionsNotLazy() throws SQLException {
        server.getDefaultConnectionPolicy().setIsLazy(false);
        List<String> pools = List.of("second");
        for (ConnectionPolicy.ExclusiveMode mode : List.of(ConnectionPolicy.ExclusiveMode.Transactional, ConnectionPolicy.ExclusiveMode.Always)) {
            server.getDefaultConnectionPolicy().setExclusiveMode(mode);
            for (PartitioningPolicy policy : List.of(new RoundRobinPartitioningPolicy(pools), new ReplicationPartitioningPolicy(pools), new PinnedPartitioningPolicy("second"))) {
                for (int database = 0; database < 2; database++) {
                    insert(database, 1, "a", "wanted");
                }
                assertEquals(1, delete(policy, true));
                assertRows(0, 1, 1);
                assertRows(1, 0, 0);
                clear();
            }
        }
        assertFalse(server.getDefaultConnectionPolicy().isLazy());
    }

    /** A listener reads before the policy of the delete selects a connection. */
    @Test
    public void listenerReadsFromOtherPool() throws SQLException {
        for (boolean onBegin : List.of(true, false)) {
            // The delete runs in a client session, whose connection the listener acquires first.
            String readPool = onBegin ? "default" : "second";
            SessionEventAdapter listener = new SessionEventAdapter() {
                private boolean isReading;

                @Override
                public void postBeginTransaction(SessionEvent event) {
                    if (onBegin) {
                        read(event);
                    }
                }

                @Override
                public void postAcquireConnection(SessionEvent event) {
                    if (!onBegin) {
                        read(event);
                    }
                }

                private void read(SessionEvent event) {
                    if (!isReading && event.getSession().isClientSession()) {
                        isReading = true;
                        try {
                            DataReadQuery query = new DataReadQuery("SELECT ID FROM PARTITIONED_PRODUCT");
                            query.setPartitioningPolicy(new PinnedPartitioningPolicy(readPool));
                            event.getSession().executeQuery(query);
                        } finally {
                            isReading = false;
                        }
                    }
                }
            };
            insert(0, 1, "a", "wanted");
            insert(1, 1, "a", "wanted");
            server.getEventManager().addListener(listener);
            try {
                // The policy lists the pool that the listener doesn't read from, or there is none: the default pool.
                assertEquals(1, delete(onBegin ? new RoundRobinPartitioningPolicy(List.of("second")) : null, true));
            } finally {
                server.getEventManager().removeListener(listener);
            }
            int deleted = onBegin ? 1 : 0;
            assertRows(deleted, 0, 0);
            assertRows(1 - deleted, 1, 1);
            clear();
        }
    }

    /** The session of the user acquires its first connection for the delete, and the listener adds another one. */
    @Test
    public void listenerOfClientSessionReadsFromOtherPool() throws SQLException {
        execute(0, "INSERT INTO PARTITIONED_PRODUCT VALUES (1, 'a')");
        execute(1, "INSERT INTO PARTITIONED_PRODUCT VALUES (2, 'b')");
        ClientSession client = server.acquireClientSession("default");
        try {
            client.beginTransaction();
            client.getEventManager().addListener(new SessionEventAdapter() {
                boolean first = true;
                @Override
                public void postAcquireConnection(SessionEvent event) {
                    if (first) {
                        first = false;
                        DataReadQuery read = new DataReadQuery("SELECT ID FROM PARTITIONED_PRODUCT");
                        read.setPartitioningPolicy(new PinnedPartitioningPolicy("second"));
                        event.getSession().executeQuery(read);
                    }
                }
            });
            DeleteAllQuery query = new DeleteAllQuery(PartitionedProduct.class);
            query.setSelectionCriteria(query.getExpressionBuilder().isEmpty(collection));
            client.executeQuery(query);
            client.commitTransaction();
            assertTrue(ids(0).isEmpty());
            assertEquals(List.of(2), ids(1));
        } finally {
            client.release();
        }
    }

    /** The delete must not commit the transaction of the server session, whose connection is in the pool. */
    @Test
    public void transactionOfServerSession() throws SQLException {
        for (PartitioningPolicy policy : List.of(union(), hash(), new ReplicationPartitioningPolicy(POOLS))) {
            insert(0, 1, "a", "other");
            insert(1, 2, "a", "wanted");
            server.beginTransaction();
            server.executeNonSelectingCall(new SQLCall("INSERT INTO PARTITIONED_PRODUCT VALUES (3, 'c')"));
            assertEquals(1, delete(policy, true));
            server.rollbackTransaction();
            assertRows(0, 1, 1);
            assertRows(1, 0, 0);
            clear();
        }
    }

    /** The rows of both databases are deleted if they have different numbers of them. */
    @Test
    public void rowCount() throws SQLException {
        for (boolean onServer : List.of(true, false)) {
            insert(0, 1, "a", "wanted");
            insert(0, 2, "b", "wanted");
            insert(1, 1, "a", "wanted");
            // The last count, as for a single statement on several databases.
            assertEquals(1, delete(union(), onServer));
            assertRows(0, 0, 0);
            assertRows(1, 0, 0);
            clear();
        }
    }

    /** If the delete fails on the second database, nothing is deleted from the first one. */
    @Test
    public void failureOnSecondDatabase() throws SQLException {
        execute(1, "CREATE TABLE BLOCKER (CODE VARCHAR(20) REFERENCES PARTITIONED_PRODUCT (CODE))");
        for (boolean onServer : List.of(true, false)) {
            for (int database = 0; database < 2; database++) {
                insert(database, 1, "a", "wanted");
            }
            execute(1, "INSERT INTO BLOCKER VALUES ('a')");
            assertThrows(RuntimeException.class, () -> delete(union(), onServer));
            assertRows(0, 1, 1);
            assertRows(1, 1, 1);
            execute(1, "DELETE FROM BLOCKER");
            clear();
        }
    }

    private int delete(PartitioningPolicy policy, boolean onServer) {
        server.getDescriptor(PartitionedProduct.class).setPartitioningPolicy(policy);
        int rowCount;
        if (onServer) {
            DeleteAllQuery query = new DeleteAllQuery(PartitionedProduct.class);
            query.setSelectionCriteria(query.getExpressionBuilder().anyOf(collection).equal("wanted"));
            rowCount = (Integer) server.executeQuery(query);
        } else {
            rowCount = emf.callInTransaction(em ->
                    em.createQuery("DELETE FROM PartitionedProduct p WHERE 'wanted' MEMBER OF p." + collection).executeUpdate());
        }
        for (String name : POOLS) {
            ConnectionPool pool = server.getConnectionPool(name);
            assertEquals("connections in use of " + name, pool.getTotalNumberOfConnections(), pool.getConnectionsAvailable().size());
        }
        return rowCount;
    }

    private static PartitioningPolicy union() {
        UnionPartitioningPolicy policy = new UnionPartitioningPolicy(true);
        policy.setConnectionPools(POOLS);
        return policy;
    }

    /** The query has no value for the field, so it is executed on all databases. */
    private static PartitioningPolicy hash() {
        HashPartitioningPolicy policy = new HashPartitioningPolicy("ID", true);
        policy.setConnectionPools(POOLS);
        return policy;
    }

    private void insert(int database, int id, String code, String label) throws SQLException {
        execute(database, "INSERT INTO PARTITIONED_PRODUCT VALUES (" + id + ", '" + code + "')");
        execute(database, "INSERT INTO PARTITIONED_LABEL VALUES ('" + code + "', '" + label + "')");
        execute(database, "INSERT INTO PARTITIONED_TAG VALUES ('" + code + "', '" + label + "')");
    }

    private void clear() throws SQLException {
        for (int database = 0; database < 2; database++) {
            execute(database, "DELETE FROM PARTITIONED_LABEL");
            execute(database, "DELETE FROM PARTITIONED_TAG");
            execute(database, "DELETE FROM PARTITIONED_PRODUCT");
        }
    }

    private void execute(int database, String sql) throws SQLException {
        try (var statement = databases.get(database).createStatement()) {
            statement.execute(sql);
        }
    }

    private void assertRows(int database, int products, int labels) throws SQLException {
        assertEquals("products in database " + database, products, count(database, "PRODUCT"));
        assertEquals("labels in database " + database, labels, count(database, "LABEL"));
        assertEquals("tags in database " + database, labels, count(database, "TAG"));
    }

    private List<Integer> ids(int database) throws SQLException {
        List<Integer> ids = new ArrayList<>();
        try (var statement = databases.get(database).createStatement(); var rows = statement.executeQuery("SELECT ID FROM PARTITIONED_PRODUCT ORDER BY ID")) {
            while (rows.next()) {
                ids.add(rows.getInt(1));
            }
        }
        return ids;
    }

    private int count(int database, String table) throws SQLException {
        try (var statement = databases.get(database).createStatement(); var rows = statement.executeQuery("SELECT COUNT(*) FROM PARTITIONED_" + table)) {
            rows.next();
            return rows.getInt(1);
        }
    }

    @Test
    public void unpooledAfterBegin() throws SQLException {
        unpooledListener(true);
    }

    @Test
    public void unpooledAfterAcquire() throws SQLException {
        unpooledListener(false);
    }

    private void unpooledListener(boolean begin) throws SQLException {
        server.setDefaultConnectionPolicy(new ConnectionPolicy(server.getLogin()));
        execute(0, "INSERT INTO PARTITIONED_PRODUCT VALUES (1, 'a')");
        execute(1, "INSERT INTO PARTITIONED_PRODUCT VALUES (2, 'b')");
        SessionEventAdapter listener = new SessionEventAdapter() {
            boolean first = true;

            @Override
            public void postBeginTransaction(SessionEvent event) {
                if (begin) {
                    read(event);
                }
            }

            @Override
            public void postAcquireConnection(SessionEvent event) {
                if (!begin) {
                    read(event);
                }
            }

            private void read(SessionEvent event) {
                if (first && event.getSession().isClientSession()) {
                    first = false;
                    DataReadQuery read = new DataReadQuery("SELECT ID FROM PARTITIONED_PRODUCT");
                    read.setPartitioningPolicy(new PinnedPartitioningPolicy("second"));
                    event.getSession().executeQuery(read);
                }
            }
        };
        server.getEventManager().addListener(listener);
        try {
            DeleteAllQuery query = new DeleteAllQuery(PartitionedProduct.class);
            query.setSelectionCriteria(query.getExpressionBuilder().isEmpty(collection));
            Object changed = server.executeQuery(query);
            assertEquals("first=" + ids(0) + ", second=" + ids(1) + ", changed=" + changed, List.of(2), ids(1));
            assertTrue(ids(0).isEmpty());
            assertEquals(1, changed);
        } finally {
            server.getEventManager().removeListener(listener);
        }
    }
}
