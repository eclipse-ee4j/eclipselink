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

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import jakarta.persistence.Cacheable;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToMany;
import jakarta.persistence.PersistenceConfiguration;
import jakarta.persistence.PersistenceUnitTransactionType;
import jakarta.persistence.Table;

import org.eclipse.persistence.config.EntityManagerProperties;
import org.eclipse.persistence.config.ExclusiveConnectionMode;
import org.eclipse.persistence.config.PersistenceUnitProperties;
import org.eclipse.persistence.descriptors.partitioning.ReplicationPartitioningPolicy;
import org.eclipse.persistence.exceptions.DatabaseException;
import org.eclipse.persistence.internal.databaseaccess.Accessor;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.jpa.PersistenceProvider;
import org.eclipse.persistence.sessions.DatabaseLogin;
import org.eclipse.persistence.sessions.JNDIConnector;
import org.eclipse.persistence.sessions.SessionEvent;
import org.eclipse.persistence.sessions.SessionEventAdapter;
import org.eclipse.persistence.sessions.UnitOfWork;
import org.eclipse.persistence.sessions.server.ClientSession;
import org.eclipse.persistence.sessions.server.ConnectionPolicy;
import org.eclipse.persistence.sessions.server.ConnectionPool;
import org.eclipse.persistence.sessions.server.ExternalConnectionPool;
import org.eclipse.persistence.sessions.server.ServerSession;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/** A connection must not stay in use if a client session can't acquire it completely, or if a release listener fails. */
public class TestFailedConnectionAcquisition {
    private String url;
    private String otherUrl;
    private Connection database;
    private Connection otherDatabase;
    private EntityManagerFactory emf;
    private ServerSession server;

    @Before
    public void createUnit() throws Exception {
        url = "jdbc:h2:mem:failed-connection-" + UUID.randomUUID();
        otherUrl = "jdbc:h2:mem:failed-connection-" + UUID.randomUUID();
        database = createDatabase(url);
        otherDatabase = createDatabase(otherUrl);
        emf = new PersistenceConfiguration("failed-connection-" + UUID.randomUUID())
                .provider(PersistenceProvider.class.getName())
                .transactionType(PersistenceUnitTransactionType.RESOURCE_LOCAL)
                .managedClass(Country.class)
                .managedClass(City.class)
                .property(PersistenceUnitProperties.JDBC_DRIVER, "org.h2.Driver")
                .property(PersistenceUnitProperties.JDBC_URL, url)
                .property(PersistenceUnitProperties.JDBC_USER, "sa")
                .property(PersistenceUnitProperties.JDBC_PASSWORD, "")
                .property(PersistenceUnitProperties.CONNECTION_POOL + PersistenceUnitProperties.CONNECTION_POOL_INITIAL, "1")
                .property(PersistenceUnitProperties.CONNECTION_POOL + PersistenceUnitProperties.CONNECTION_POOL_MIN, "1")
                .property(PersistenceUnitProperties.CONNECTION_POOL + PersistenceUnitProperties.CONNECTION_POOL_MAX, "1")
                .property(PersistenceUnitProperties.WEAVING, "false")
                .property(PersistenceUnitProperties.LOGGING_LEVEL, "OFF")
                .createEntityManagerFactory();
        server = emf.unwrap(ServerSession.class);
    }

    @After
    public void closeUnit() throws Exception {
        try (Connection first = database; Connection second = otherDatabase; EntityManagerFactory unit = emf) {
            // Only close.
        }
    }

    @Test(timeout = 10000)
    public void failedLookupOfEagerConnection() {
        Map<String, Object> properties = exclusive(false);
        properties.put(EntityManagerProperties.NON_JTA_DATASOURCE, "jdbc/not-bound");
        assertThrows(RuntimeException.class, () -> find(properties));
        assertNothingInUse();
    }

    @Test(timeout = 10000)
    public void failedLookupOfLazyConnection() {
        Map<String, Object> properties = exclusive(true);
        properties.put(EntityManagerProperties.NON_JTA_DATASOURCE, "jdbc/not-bound");
        assertThrows(RuntimeException.class, () -> find(properties));
        assertNothingInUse();
    }

    @Test(timeout = 10000)
    public void failedCallbackOfEagerPooledConnection() {
        failingAcquisition(IllegalStateException::new, () ->
                assertThrows(IllegalStateException.class, () -> find(exclusive(false))));
        assertNothingInUse();
        assertEquals("country", find(exclusive(false)));
    }

    @Test(timeout = 10000)
    public void failedCallbackOfEagerPooledConnectionOfAgent() {
        // Entity agents take the mode from the persistence unit.
        server.getDefaultConnectionPolicy().setIsLazy(false);
        server.getDefaultConnectionPolicy().setExclusiveMode(
                ConnectionPolicy.ExclusiveMode.Always);
        failingAcquisition(IllegalStateException::new, () ->
                assertThrows(IllegalStateException.class, () -> emf.createEntityAgent().close()));
        assertNothingInUse();
    }

    @Test(timeout = 10000)
    public void failedCallbackOfEagerSeparateConnection() throws Exception {
        failingAcquisition(IllegalStateException::new, () ->
                assertThrows(IllegalStateException.class, () -> find(separate(false))));
        assertNothingInUse();
        assertEquals(1, connectionsOf(otherDatabase));
        assertEquals("country", find(separate(false)));
    }

    /** The connection is counted once, although a database exception may also come from the login. */
    @Test(timeout = 10000)
    public void databaseExceptionInCallbackOfSeparateConnection() throws Exception {
        for (boolean lazy : new boolean[] {false, true}) {
            failingAcquisition(TestFailedConnectionAcquisition::databaseException, () ->
                    assertThrows(RuntimeException.class, () -> find(separate(lazy))));
            assertNothingInUse();
            assertEquals(1, connectionsOf(otherDatabase));
        }
    }

    @Test(timeout = 10000)
    public void failedConnectCallbackOfSeparateConnection() throws Exception {
        withListener(new SessionEventAdapter() {
            @Override
            public void postConnect(SessionEvent event) {
                throw new IllegalStateException("test callback");
            }
        }, () -> assertThrows(IllegalStateException.class, () -> find(separate(false))));
        assertNothingInUse();
        assertEquals(1, connectionsOf(otherDatabase));
    }

    /** For example if the listeners use a dead connection. */
    @Test(timeout = 10000)
    public void failedCallbacksOnAcquisitionAndRelease() throws Exception {
        for (boolean pooled : new boolean[] {true, false}) {
            for (boolean lazy : new boolean[] {false, true}) {
                IllegalStateException failure = new IllegalStateException("test callback");
                withListener(new SessionEventAdapter() {
                    @Override
                    public void postAcquireExclusiveConnection(SessionEvent event) {
                        throw failure;
                    }

                    @Override
                    public void preReleaseExclusiveConnection(SessionEvent event) {
                        throw failure;
                    }
                }, () -> assertSame(failure, assertThrows(IllegalStateException.class,
                        () -> find(pooled ? exclusive(lazy) : separate(lazy)))));
                assertNothingInUse();
                assertEquals(1, connectionsOf(otherDatabase));
                assertEquals("country", find(pooled ? exclusive(lazy) : separate(lazy)));
            }
        }
    }

    /** A lazy relationship of a closed entity manager acquires a connection that nobody releases later. */
    @Test(timeout = 10000)
    public void failedCallbackAfterEntityManagerIsClosed() {
        Country country;
        try (EntityManager em = emf.createEntityManager(exclusive(true))) {
            country = em.find(Country.class, 1);
        }
        assertNothingInUse();
        failingAcquisition(IllegalStateException::new, () ->
                assertThrows(IllegalStateException.class, () -> country.cities.size()));
        assertNothingInUse();
        assertEquals(1, country.cities.size());
        assertNothingInUse();
    }

    @Test(timeout = 10000)
    public void lazyRelationAfterFailedClose() {
        EntityManager em = emf.createEntityManager(exclusive(true));
        Country country = em.find(Country.class, 1);
        withListener(new SessionEventAdapter() {
            @Override
            public void preReleaseExclusiveConnection(SessionEvent event) {
                throw new IllegalStateException("test callback");
            }
        }, () -> assertThrows(IllegalStateException.class, em::close));
        assertFalse(em.isOpen());
        assertNothingInUse();
        assertEquals(1, country.cities.size());
        assertNothingInUse();
    }

    /** The transaction of the new connection is started before the callback, it must not stay open in the pool. */
    @Test(timeout = 10000)
    public void failedCallbackAfterRetriedBegin() throws Exception {
        pooledAccessor().getConnection().close();
        AtomicInteger acquired = new AtomicInteger();
        withListener(new SessionEventAdapter() {
            @Override
            public void postAcquireConnection(SessionEvent event) {
                // The first call is for the closed connection.
                if (event.getSession().isClientSession() && acquired.incrementAndGet() == 2) {
                    throw new IllegalStateException("test callback");
                }
            }
        }, () -> {
            ClientSession client = server.acquireClientSession();
            client.beginTransaction();
            assertThrows(IllegalStateException.class,
                    () -> client.executeNonSelectingSQL("update FAILED_COUNTRY set NAME = 'changed'"));
            client.rollbackTransaction();
            client.release();
        });
        assertEquals(2, acquired.get());
        assertNothingInUse();
        assertEquals("country", find(Map.of()));
        assertFalse(pooledAccessor().isInTransaction());
        assertTrue(pooledAccessor().getConnection().getAutoCommit());
    }

    /** An error must not make the client session release the connection a second time. */
    @Test(timeout = 10000)
    public void errorInReleaseCallback() throws Exception {
        for (boolean pooled : new boolean[] {true, false}) {
            AtomicInteger released = new AtomicInteger();
            withListener(new SessionEventAdapter() {
                @Override
                public void preReleaseConnection(SessionEvent event) {
                    if (event.getSession().isClientSession() && released.incrementAndGet() == 1) {
                        throw new AssertionError("test callback");
                    }
                }
            }, () -> {
                Map<String, Object> properties = pooled ? Map.of() : Map.of(EntityManagerProperties.JDBC_URL, otherUrl);
                try (EntityManager em = emf.createEntityManager(properties)) {
                    em.getTransaction().begin();
                    City city = new City();
                    city.id = 2;
                    em.persist(city);
                    assertThrows(AssertionError.class, () -> em.getTransaction().commit());
                }
            });
            assertEquals(1, released.get());
            assertNothingInUse();
            assertEquals(1, connectionsOf(otherDatabase));
        }
    }

    /** The query of the callback replaces the closed connection by a new one. */
    @Test(timeout = 10000)
    public void releaseCallbackReplacesConnection() throws Exception {
        for (boolean pooled : new boolean[] {true, false}) {
            withListener(queryBeforeRelease(), () -> {
                try (EntityManager em = emf.createEntityManager(pooled ? exclusive(true) : separate(true))) {
                    em.find(Country.class, 1);
                    ClientSession client = (ClientSession) em.unwrap(UnitOfWork.class).getParent();
                    client.getWriteConnection().getConnection().close();
                } catch (SQLException e) {
                    throw new AssertionError(e);
                }
            });
            assertNothingInUse();
            assertEquals(1, connectionsOf(otherDatabase));
        }
    }

    /** A connection of a data source calls the listeners while it is closed. */
    @Test(timeout = 10000)
    public void failedCallbacksWithDataSource() throws Exception {
        for (boolean lazy : new boolean[] {true, false}) {
            failingAcquisition(IllegalStateException::new, () ->
                    assertThrows(IllegalStateException.class, () -> find(dataSource(lazy))));
            assertNothingInUse();
            assertEquals(1, connectionsOf(otherDatabase));

            withListener(new SessionEventAdapter() {
                @Override
                public void preReleaseExclusiveConnection(SessionEvent event) {
                    throw new IllegalStateException("test callback");
                }
            }, () -> assertThrows(IllegalStateException.class, () -> find(dataSource(lazy))));
            assertNothingInUse();
            assertEquals(1, connectionsOf(otherDatabase));
        }
    }

    /** For example to clear settings of the connection, so the query must use the same connection. */
    @Test(timeout = 10000)
    public void releaseCallbackUsesConnectionOfDataSource() throws Exception {
        AtomicInteger acquired = new AtomicInteger();
        withListener(new SessionEventAdapter() {
            @Override
            public void postAcquireExclusiveConnection(SessionEvent event) {
                acquired.incrementAndGet();
            }
        }, () -> withListener(queryBeforeRelease(), () -> find(dataSource(true))));
        assertEquals(1, acquired.get());
        assertNothingInUse();
        assertEquals(1, connectionsOf(otherDatabase));
    }

    /** The entity manager has its own connection and those of the partitions. */
    @Test(timeout = 10000)
    public void separateConnectionWithPartitioning() throws Exception {
        ConnectionPool second = replicateCities();
        try (EntityManager em = emf.createEntityManager(Map.of(EntityManagerProperties.JDBC_URL, otherUrl))) {
            em.getTransaction().begin();
            em.createNativeQuery("update FAILED_COUNTRY set NAME = 'changed'").executeUpdate();
            // Both pools use the same database, so don't touch a row.
            em.createQuery("delete from FailedConnectionCity c where c.id = 99").executeUpdate();
            em.getTransaction().commit();
        }
        assertNothingInUse();
        assertEquals(1, second.getConnectionsAvailable().size());
        assertEquals(1, connectionsOf(otherDatabase));
    }

    @Test(timeout = 10000)
    public void invalidPooledConnectionBesidesSeparateConnection() {
        ConnectionPool second = replicateCities();
        try (EntityManager em = emf.createEntityManager(Map.of(EntityManagerProperties.JDBC_URL, otherUrl))) {
            em.getTransaction().begin();
            em.createNativeQuery("update FAILED_COUNTRY set NAME = 'changed'").executeUpdate();
            em.createQuery("delete from FailedConnectionCity c where c.id = 99").executeUpdate();
            ClientSession client = (ClientSession) em.unwrap(UnitOfWork.class).getParent();
            client.getWriteConnections().get("second").setIsValid(false);
            server.releaseInvalidClientSession(client);
            assertEquals(0, second.getTotalNumberOfConnections());
            assertEquals("the separate connection is still used", 1, server.getNumberOfNonPooledConnectionsUsed());
            em.getTransaction().rollback();
        }
        assertNothingInUse();
    }

    /** The rollback after the failed commit must not use the closed connection, that would make the pool look dead. */
    @Test(timeout = 10000)
    public void failedReleaseCallbackKeepsDataSourcePoolAlive() {
        DatabaseLogin login = (DatabaseLogin) server.getLogin().clone();
        login.setConnector(new JNDIConnector(dataSource()));
        login.useExternalConnectionPooling();
        ConnectionPool external = new ExternalConnectionPool("external", login, server);
        external.addFailoverConnectionPool("default");
        external.startUp();
        server.getConnectionPools().put("external", external);
        withListener(new SessionEventAdapter() {
            @Override
            public void preReleaseConnection(SessionEvent event) {
                if (event.getSession().isClientSession()) {
                    throw new IllegalStateException("test callback");
                }
            }
        }, () -> {
            for (int i = 0; i < 3; i++) {
                try (EntityManager em = emf.createEntityManager(
                        Map.of(EntityManagerProperties.CONNECTION_POLICY, new ConnectionPolicy("external")))) {
                    em.getTransaction().begin();
                    em.createNativeQuery("update FAILED_COUNTRY set NAME = 'changed'").executeUpdate();
                    assertThrows(RuntimeException.class, () -> em.getTransaction().commit());
                }
                assertFalse(external.isDead());
            }
        });
    }

    private ConnectionPool replicateCities() {
        ConnectionPool second = new ConnectionPool("second", server.getLogin(), 1, 1, server);
        second.startUp();
        server.getConnectionPools().put("second", second);
        server.getDescriptor(City.class).setPartitioningPolicy(new ReplicationPartitioningPolicy("default", "second"));
        return second;
    }

    private Accessor pooledAccessor() {
        return server.getDefaultConnectionPool().getConnectionsAvailable().get(0);
    }

    private static SessionEventAdapter queryBeforeRelease() {
        return new SessionEventAdapter() {
            @Override
            public void preReleaseExclusiveConnection(SessionEvent event) {
                ((AbstractSession) event.getSession()).executeSQL("select 1");
            }
        };
    }

    private Map<String, Object> dataSource(boolean lazy) {
        Map<String, Object> properties = exclusive(lazy);
        properties.put(EntityManagerProperties.NON_JTA_DATASOURCE, dataSource());
        return properties;
    }

    private JdbcDataSource dataSource() {
        JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL(otherUrl);
        dataSource.setUser("sa");
        dataSource.setPassword("");
        return dataSource;
    }

    private String find(Map<String, Object> properties) {
        try (EntityManager em = emf.createEntityManager(properties)) {
            return em.find(Country.class, 1).name;
        }
    }

    private static Map<String, Object> exclusive(boolean lazy) {
        Map<String, Object> properties = new HashMap<>();
        properties.put(EntityManagerProperties.EXCLUSIVE_CONNECTION_MODE, ExclusiveConnectionMode.Always);
        properties.put(EntityManagerProperties.EXCLUSIVE_CONNECTION_IS_LAZY, String.valueOf(lazy));
        return properties;
    }

    private Map<String, Object> separate(boolean lazy) {
        Map<String, Object> properties = exclusive(lazy);
        properties.put(EntityManagerProperties.JDBC_URL, otherUrl);
        return properties;
    }

    private void failingAcquisition(Supplier<RuntimeException> failure, Runnable action) {
        withListener(new SessionEventAdapter() {
            @Override
            public void postAcquireExclusiveConnection(SessionEvent event) {
                throw failure.get();
            }
        }, action);
    }

    private void withListener(SessionEventAdapter listener, Runnable action) {
        server.getEventManager().addListener(listener);
        try {
            action.run();
        } finally {
            server.getEventManager().removeListener(listener);
        }
    }

    private void assertNothingInUse() {
        ConnectionPool pool = server.getDefaultConnectionPool();
        assertEquals("pooled", 0, pool.getTotalNumberOfConnections() - pool.getConnectionsAvailable().size());
        assertEquals("not pooled", 0, server.getNumberOfNonPooledConnectionsUsed());
    }

    private static DatabaseException databaseException() {
        return DatabaseException.sqlException(new SQLException("test callback"));
    }

    private static int connectionsOf(Connection connection) throws SQLException {
        try (var statement = connection.createStatement();
             var result = statement.executeQuery("select count(*) from information_schema.sessions")) {
            result.next();
            return result.getInt(1);
        }
    }

    private static Connection createDatabase(String url) throws SQLException {
        Connection connection = DriverManager.getConnection(url, "sa", "");
        try (var statement = connection.createStatement()) {
            statement.execute("create table FAILED_COUNTRY (ID integer primary key, NAME varchar(255))");
            statement.execute("create table FAILED_CITY (ID integer primary key, COUNTRY_ID integer)");
            statement.execute("insert into FAILED_COUNTRY values (1, 'country')");
            statement.execute("insert into FAILED_CITY values (1, 1)");
        }
        return connection;
    }

    @Entity(name = "FailedConnectionCountry")
    @Cacheable(false)
    @Table(name = "FAILED_COUNTRY")
    public static class Country {
        @Id
        public int id;
        public String name;
        @OneToMany
        @JoinColumn(name = "COUNTRY_ID")
        public List<City> cities;
    }

    @Entity(name = "FailedConnectionCity")
    @Cacheable(false)
    @Table(name = "FAILED_CITY")
    public static class City {
        @Id
        public int id;
    }
}
