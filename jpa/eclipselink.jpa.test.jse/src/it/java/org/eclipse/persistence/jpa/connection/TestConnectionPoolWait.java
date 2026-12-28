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
import java.util.Map;
import java.util.UUID;

import jakarta.persistence.Entity;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PersistenceConfiguration;
import jakarta.persistence.PersistenceException;
import jakarta.persistence.PersistenceUnitTransactionType;
import jakarta.persistence.Table;
import jakarta.persistence.TableGenerator;

import org.eclipse.persistence.config.PersistenceUnitProperties;
import org.eclipse.persistence.exceptions.ConcurrencyException;
import org.eclipse.persistence.exceptions.ValidationException;
import org.eclipse.persistence.internal.databaseaccess.Accessor;
import org.eclipse.persistence.internal.sessions.DatabaseSessionImpl;
import org.eclipse.persistence.jpa.PersistenceProvider;
import org.eclipse.persistence.sessions.server.ConnectionPool;
import org.eclipse.persistence.sessions.server.ServerSession;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.function.ThrowingRunnable;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/** The {@code wait} property of the connection pools: an exception ends the wait for a connection. */
public class TestConnectionPoolWait {
    private String url;
    private Connection database;
    private EntityManagerFactory emf;

    @Before
    public void createDatabase() throws Exception {
        url = "jdbc:h2:mem:pool-wait-" + UUID.randomUUID();
        database = DriverManager.getConnection(url, "sa", "");
        try (var statement = database.createStatement()) {
            statement.execute("create table WAIT_COUNTRY (ID integer primary key, NAME varchar(255))");
            statement.execute("insert into WAIT_COUNTRY values (1, 'country')");
            statement.execute("create table WAIT_SEQUENCE (SEQ_NAME varchar(50) primary key, SEQ_COUNT integer)");
            statement.execute("insert into WAIT_SEQUENCE values ('COUNTRY', 100)");
        }
    }

    @After
    public void closeUnit() throws Exception {
        try {
            if (emf != null) {
                emf.close();
            }
        } finally {
            database.close();
        }
    }

    @Test(timeout = 20000)
    public void defaultPool() {
        ConnectionPool pool = createUnit(PersistenceUnitProperties.CONNECTION_POOL).getDefaultConnectionPool();
        try (EntityManager em = emf.createEntityManager()) {
            Accessor used = pool.acquireConnection();
            assertTimeout("default", () -> em.find(Country.class, 1));
            assertTimeout("default", () -> em.createQuery("select c from WaitCountry c").getResultList());
            pool.releaseConnection(used);
            assertEquals("country", em.find(Country.class, 1).getName());
        }
        assertAllReleased(pool);
    }

    @Test(timeout = 20000)
    public void transaction() {
        ConnectionPool pool = createUnit(PersistenceUnitProperties.CONNECTION_POOL).getDefaultConnectionPool();
        try (EntityManager em = emf.createEntityManager()) {
            Country country = em.find(Country.class, 1);
            em.getTransaction().begin();
            country.setName("lost");
            Accessor used = pool.acquireConnection();
            assertTimeout("default", () -> em.getTransaction().commit());
            assertFalse(em.getTransaction().isActive());
            pool.releaseConnection(used);
        }
        assertAllReleased(pool);
        try (EntityManager em = emf.createEntityManager()) {
            em.getTransaction().begin();
            Country country = em.find(Country.class, 1);
            assertEquals("country", country.getName());
            country.setName("changed");
            em.getTransaction().commit();
        }
        assertAllReleased(pool);
    }

    @Test(timeout = 20000)
    public void readPool() {
        ConnectionPool pool = createUnit(PersistenceUnitProperties.CONNECTION_POOL_READ).getReadConnectionPool();
        try (EntityManager em = emf.createEntityManager()) {
            Accessor used = pool.acquireConnection();
            assertTimeout("read", () -> em.find(Country.class, 1));
            pool.releaseConnection(used);
            assertNotNull(em.find(Country.class, 1));
        }
        assertAllReleased(pool);
    }

    @Test(timeout = 20000)
    public void sequencePool() {
        ServerSession session = createUnit(PersistenceUnitProperties.CONNECTION_POOL_SEQUENCE);
        ConnectionPool pool = ((DatabaseSessionImpl) session).getSequencingControl().getConnectionPool();
        try (EntityManager em = emf.createEntityManager()) {
            Accessor used = pool.acquireConnection();
            assertTimeout("sequence", () -> em.persist(new Country()));
            pool.releaseConnection(used);
            // Sequencing holds no lock after the timeout.
            em.persist(new Country());
        }
        assertAllReleased(pool);
    }

    @Test(timeout = 20000)
    public void flush() {
        ConnectionPool pool = createUnit(PersistenceUnitProperties.CONNECTION_POOL).getDefaultConnectionPool();
        try (EntityManager em = emf.createEntityManager()) {
            Country country = em.find(Country.class, 1);
            em.getTransaction().begin();
            country.setName("lost");
            Accessor used = pool.acquireConnection();
            PersistenceException failure = assertThrows(PersistenceException.class, em::flush);
            assertTrue("unexpected cause " + failure.getCause(), failure.getCause() instanceof ConcurrencyException);
            assertTrue(em.getTransaction().getRollbackOnly());
            pool.releaseConnection(used);
            em.getTransaction().rollback();
        }
        assertAllReleased(pool);
    }

    /** A negative value is reported when the unit is deployed, not when the pool is exhausted. */
    @Test(timeout = 20000)
    public void negativeWait() {
        assertNegativeWaitRejected(PersistenceUnitProperties.CONNECTION_POOL + PersistenceUnitProperties.CONNECTION_POOL_WAIT);
    }

    @Test(timeout = 20000)
    @SuppressWarnings("deprecation")
    public void negativeWaitOfOldProperty() {
        assertNegativeWaitRejected(PersistenceUnitProperties.JDBC_CONNECTIONS_WAIT);
    }

    private void assertNegativeWaitRejected(String property) {
        Throwable failure = assertThrows(PersistenceException.class,
                () -> createUnit(PersistenceUnitProperties.CONNECTION_POOL, Map.of(property, "-1")));
        while (failure.getCause() != null && !(failure instanceof ValidationException)) {
            failure = failure.getCause();
        }
        assertTrue("unexpected exception " + failure, failure instanceof ValidationException);
        assertEquals(ValidationException.INVALID_VALUE_FOR_PROPERTY, ((ValidationException) failure).getErrorCode());
        assertTrue(failure.getMessage(), failure.getMessage().contains("-1"));
    }

    private static void assertTimeout(String poolName, ThrowingRunnable operation) {
        Throwable failure = assertThrows(RuntimeException.class, operation);
        while (failure.getCause() != null && !(failure instanceof ConcurrencyException)) {
            failure = failure.getCause();
        }
        if (!(failure instanceof ConcurrencyException timeout)) {
            throw new AssertionError("unexpected exception", failure);
        }
        assertEquals(ConcurrencyException.WAIT_TIMEOUT_CONNECTION_POOL, timeout.getErrorCode());
        assertTrue(timeout.getMessage(), timeout.getMessage().contains('"' + poolName + '"'));
    }

    private static void assertAllReleased(ConnectionPool pool) {
        assertEquals("connections in use", 0, pool.getTotalNumberOfConnections() - pool.getConnectionsAvailable().size());
    }

    /** Create a unit with one connection in the pool and a wait of 300 ms. */
    private ServerSession createUnit(String poolPrefix) {
        return createUnit(poolPrefix, Map.of());
    }

    private ServerSession createUnit(String poolPrefix, Map<String, String> properties) {
        PersistenceConfiguration configuration = new PersistenceConfiguration("pool-wait-" + UUID.randomUUID())
                .provider(PersistenceProvider.class.getName())
                .transactionType(PersistenceUnitTransactionType.RESOURCE_LOCAL)
                .managedClass(Country.class)
                .property(PersistenceUnitProperties.JDBC_DRIVER, "org.h2.Driver")
                .property(PersistenceUnitProperties.JDBC_URL, url)
                .property(PersistenceUnitProperties.JDBC_USER, "sa")
                .property(PersistenceUnitProperties.JDBC_PASSWORD, "")
                .property(poolPrefix + PersistenceUnitProperties.CONNECTION_POOL_INITIAL, "1")
                .property(poolPrefix + PersistenceUnitProperties.CONNECTION_POOL_MIN, "1")
                .property(poolPrefix + PersistenceUnitProperties.CONNECTION_POOL_MAX, "1")
                .property(poolPrefix + PersistenceUnitProperties.CONNECTION_POOL_WAIT, "300")
                .property(PersistenceUnitProperties.JDBC_SEQUENCE_CONNECTION_POOL, "true")
                .property(PersistenceUnitProperties.CACHE_SHARED_DEFAULT, "false")
                .property(PersistenceUnitProperties.WEAVING, "false")
                .property(PersistenceUnitProperties.LOGGING_LEVEL, "OFF");
        properties.forEach(configuration::property);
        emf = configuration.createEntityManagerFactory();
        return emf.unwrap(ServerSession.class);
    }

    @Entity(name = "WaitCountry")
    @Table(name = "WAIT_COUNTRY")
    public static class Country {
        @Id
        @GeneratedValue(strategy = GenerationType.TABLE, generator = "WAIT_SEQUENCE")
        @TableGenerator(name = "WAIT_SEQUENCE", table = "WAIT_SEQUENCE", pkColumnName = "SEQ_NAME",
                valueColumnName = "SEQ_COUNT", pkColumnValue = "COUNTRY")
        private int id;
        private String name;

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }
    }
}
