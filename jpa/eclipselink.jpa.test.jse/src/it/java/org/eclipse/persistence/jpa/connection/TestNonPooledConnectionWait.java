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
import jakarta.persistence.Id;
import jakarta.persistence.PersistenceConfiguration;
import jakarta.persistence.PersistenceException;
import jakarta.persistence.PersistenceUnitTransactionType;
import jakarta.persistence.RollbackException;
import jakarta.persistence.Table;

import org.eclipse.persistence.config.EntityManagerProperties;
import org.eclipse.persistence.config.ExclusiveConnectionMode;
import org.eclipse.persistence.config.PersistenceUnitProperties;
import org.eclipse.persistence.exceptions.ConcurrencyException;
import org.eclipse.persistence.jpa.PersistenceProvider;
import org.eclipse.persistence.sessions.server.ServerSession;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.function.ThrowingRunnable;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/** Entity managers with their own user get an exception if no connection outside the pools becomes available in time. */
public class TestNonPooledConnectionWait {
    private Connection database;
    private EntityManagerFactory emf;
    private ServerSession session;

    @Before
    public void createUnit() throws Exception {
        String url = "jdbc:h2:mem:non-pooled-wait-" + UUID.randomUUID();
        database = DriverManager.getConnection(url, "sa", "");
        try (var statement = database.createStatement()) {
            statement.execute("create table NON_POOLED_COUNTRY (ID integer primary key, NAME varchar(255))");
            statement.execute("insert into NON_POOLED_COUNTRY values (1, 'country')");
            statement.execute("create user OTHER password 'other' admin");
        }
        emf = new PersistenceConfiguration("non-pooled-wait-" + UUID.randomUUID())
                .provider(PersistenceProvider.class.getName())
                .transactionType(PersistenceUnitTransactionType.RESOURCE_LOCAL)
                .managedClass(Country.class)
                .property(PersistenceUnitProperties.JDBC_DRIVER, "org.h2.Driver")
                .property(PersistenceUnitProperties.JDBC_URL, url)
                .property(PersistenceUnitProperties.JDBC_USER, "sa")
                .property(PersistenceUnitProperties.JDBC_PASSWORD, "")
                .property(PersistenceUnitProperties.CACHE_SHARED_DEFAULT, "false")
                .property(PersistenceUnitProperties.WEAVING, "false")
                .property(PersistenceUnitProperties.LOGGING_LEVEL, "OFF")
                .createEntityManagerFactory();
        session = emf.unwrap(ServerSession.class);
        session.setMaxNumberOfNonPooledConnections(1);
        session.setNonPooledConnectionWaitTimeout(300);
    }

    @After
    public void closeUnit() throws Exception {
        try (Connection connection = database; EntityManagerFactory unit = emf) {
            // Only close.
        }
    }

    @Test(timeout = 20000)
    public void find() {
        EntityManager holder = holdConnection();
        try (EntityManager em = createEntityManager()) {
            ConcurrencyException timeout = assertThrows(ConcurrencyException.class, () -> em.find(Country.class, 1));
            assertEquals(ConcurrencyException.WAIT_TIMEOUT_NON_POOLED_CONNECTION, timeout.getErrorCode());
            holder.close();
            assertEquals("country", em.find(Country.class, 1).getName());
        }
        assertAllReleased();
    }

    @Test(timeout = 20000)
    public void flush() {
        EntityManager holder = holdConnection();
        try (EntityManager em = createEntityManager()) {
            em.getTransaction().begin();
            em.persist(new Country(2, "lost"));
            assertTimeout(PersistenceException.class, em::flush);
            assertTrue(em.getTransaction().getRollbackOnly());
            em.getTransaction().rollback();
            holder.close();
            persist(em);
        }
        assertAllReleased();
    }

    @Test(timeout = 20000)
    public void commit() {
        EntityManager holder = holdConnection();
        try (EntityManager em = createEntityManager()) {
            em.getTransaction().begin();
            em.persist(new Country(2, "lost"));
            assertTimeout(RollbackException.class, () -> em.getTransaction().commit());
            assertFalse(em.getTransaction().isActive());
            holder.close();
            persist(em);
        }
        assertAllReleased();
    }

    private static void persist(EntityManager em) {
        em.getTransaction().begin();
        em.persist(new Country(3, "stored"));
        em.getTransaction().commit();
        em.clear();
        assertEquals("stored", em.find(Country.class, 3).getName());
    }

    private static void assertTimeout(Class<? extends PersistenceException> expected, ThrowingRunnable operation) {
        PersistenceException failure = assertThrows(expected, operation);
        assertTrue("unexpected cause " + failure.getCause(), failure.getCause() instanceof ConcurrencyException);
        assertEquals(ConcurrencyException.WAIT_TIMEOUT_NON_POOLED_CONNECTION,
                ((ConcurrencyException) failure.getCause()).getErrorCode());
    }

    private void assertAllReleased() {
        assertEquals("connections in use", 0, session.getNumberOfNonPooledConnectionsUsed());
    }

    /** The entity manager keeps its connection until it is closed. */
    private EntityManager holdConnection() {
        EntityManager em = createEntityManager();
        assertEquals("country", em.find(Country.class, 1).getName());
        assertEquals("connections in use", 1, session.getNumberOfNonPooledConnectionsUsed());
        return em;
    }

    private EntityManager createEntityManager() {
        return emf.createEntityManager(Map.of(
                EntityManagerProperties.JDBC_USER, "OTHER",
                EntityManagerProperties.JDBC_PASSWORD, "other",
                EntityManagerProperties.EXCLUSIVE_CONNECTION_MODE, ExclusiveConnectionMode.Always));
    }

    @Entity(name = "NonPooledCountry")
    @Table(name = "NON_POOLED_COUNTRY")
    public static class Country {
        @Id
        private int id;
        private String name;

        public Country() {
        }

        Country(int id, String name) {
            this.id = id;
            this.name = name;
        }

        public String getName() {
            return name;
        }
    }
}
