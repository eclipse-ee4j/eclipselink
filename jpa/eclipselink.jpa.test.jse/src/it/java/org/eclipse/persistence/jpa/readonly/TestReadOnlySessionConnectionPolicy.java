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
package org.eclipse.persistence.jpa.readonly;

import java.sql.Connection;
import java.sql.DriverManager;
import java.util.Map;
import java.util.UUID;

import jakarta.persistence.Entity;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Id;
import jakarta.persistence.LockModeType;
import jakarta.persistence.NamedQuery;
import jakarta.persistence.PersistenceConfiguration;
import jakarta.persistence.PersistenceUnitTransactionType;
import jakarta.persistence.QueryHint;
import jakarta.persistence.Table;

import org.eclipse.persistence.annotations.ReadOnly;
import org.eclipse.persistence.config.EntityManagerProperties;
import org.eclipse.persistence.config.ExclusiveConnectionMode;
import org.eclipse.persistence.config.HintValues;
import org.eclipse.persistence.config.PersistenceUnitProperties;
import org.eclipse.persistence.config.QueryHints;
import org.eclipse.persistence.internal.jpa.EntityManagerImpl;
import org.eclipse.persistence.jpa.PersistenceProvider;
import org.eclipse.persistence.sessions.DatabaseLogin;
import org.eclipse.persistence.sessions.server.ClientSession;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** Read-only access through an entity manager whose own properties change its connection policy, with a pool of one connection. */
public class TestReadOnlySessionConnectionPolicy {
    private static final Map<String, Object> EXCLUSIVE =
            Map.of(EntityManagerProperties.EXCLUSIVE_CONNECTION_MODE, ExclusiveConnectionMode.Always);

    private Connection database;
    private EntityManagerFactory emf;

    @Before
    public void createUnit() throws Exception {
        String name = "read-only-policy-" + UUID.randomUUID();
        String url = "jdbc:h2:mem:" + name;
        database = DriverManager.getConnection(url, "sa", "");
        try (var statement = database.createStatement()) {
            statement.execute("create table RO_CP_COUNTRY (ID integer primary key, NAME varchar(255))");
            statement.execute("insert into RO_CP_COUNTRY values (1, 'country')");
        }
        emf = new PersistenceConfiguration(name)
                .provider(PersistenceProvider.class.getName())
                .transactionType(PersistenceUnitTransactionType.RESOURCE_LOCAL)
                .managedClass(Country.class)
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

    @Test
    public void readOnlySessionUsesConnectionProperty() {
        try (EntityManager em = emf.createEntityManager(EXCLUSIVE)) {
            assertExclusive(em);
        }
    }

    @Test
    public void readOnlySessionUsesConnectionPropertySetLater() {
        try (EntityManager em = emf.createEntityManager()) {
            em.setProperty(EntityManagerProperties.EXCLUSIVE_CONNECTION_MODE, ExclusiveConnectionMode.Always);
            assertExclusive(em);
        }
    }

    @Test
    public void readOnlyQueryWithConnectionProperty() {
        try (EntityManager em = emf.createEntityManager(EXCLUSIVE)) {
            // The hint is part of the named query, because setHint itself starts a persistence context.
            assertEquals("country", em.createNamedQuery("ReadOnlyPolicyCountry.all", Country.class).getSingleResult().name);
            assertFalse(em.unwrap(EntityManagerImpl.class).hasActivePersistenceContext());
        }
    }

    @Test
    public void findReadOnlyEntityWithConnectionProperty() {
        try (EntityManager em = emf.createEntityManager(EXCLUSIVE)) {
            // Without explicit find properties, find starts a persistence context here.
            assertEquals("country", em.find(Country.class, 1, LockModeType.NONE, Map.of()).name);
            assertFalse(em.unwrap(EntityManagerImpl.class).hasActivePersistenceContext());
        }
    }

    @Test(timeout = 10000)
    public void persistenceContextAfterReadOnlyQueryWithConnectionProperty() {
        try (EntityManager em = emf.createEntityManager(EXCLUSIVE)) {
            em.createNamedQuery("ReadOnlyPolicyCountry.all", Country.class).getSingleResult();
            assertEquals("country", em.createQuery("select c.name from ReadOnlyPolicyCountry c", String.class).getSingleResult());
        }
    }

    @Test
    public void readOnlySessionAfterConnectionPropertyChanged() {
        try (EntityManager em = emf.createEntityManager()) {
            em.unwrap(EntityManagerImpl.class).getReadOnlySession();
            em.setProperty(EntityManagerProperties.EXCLUSIVE_CONNECTION_MODE, ExclusiveConnectionMode.Always);
            assertExclusive(em);
            em.unwrap(EntityManagerImpl.class).setProperties(Map.of());
            ClientSession session = (ClientSession) em.unwrap(EntityManagerImpl.class).getReadOnlySession();
            assertFalse(session.getConnectionPolicy().isExclusiveAlways());
        }
    }

    @Test
    public void readOnlySessionAfterOlderConnectionPropertyChanged() {
        try (EntityManager em = emf.createEntityManager()) {
            String url = connectionString(em);
            String otherUrl = "jdbc:h2:mem:read-only-policy-other";
            em.unwrap(EntityManagerImpl.class).setProperties(Map.of("eclipselink.jdbc.url", otherUrl));
            assertEquals(otherUrl, connectionString(em));
            em.unwrap(EntityManagerImpl.class).setProperties(Map.of());
            assertEquals(url, connectionString(em));
        }
    }

    private static String connectionString(EntityManager em) {
        ClientSession session = (ClientSession) em.unwrap(EntityManagerImpl.class).getReadOnlySession();
        return ((DatabaseLogin) session.getConnectionPolicy().getLogin()).getConnectionString();
    }

    private static void assertExclusive(EntityManager em) {
        ClientSession session = (ClientSession) em.unwrap(EntityManagerImpl.class).getReadOnlySession();
        assertTrue(session.getConnectionPolicy().isExclusiveAlways());
        assertFalse(em.unwrap(EntityManagerImpl.class).hasActivePersistenceContext());
    }

    @Entity(name = "ReadOnlyPolicyCountry")
    @NamedQuery(name = "ReadOnlyPolicyCountry.all", query = "select c from ReadOnlyPolicyCountry c",
            hints = @QueryHint(name = QueryHints.READ_ONLY, value = HintValues.TRUE))
    @Table(name = "RO_CP_COUNTRY")
    @ReadOnly
    public static class Country {
        @Id
        public int id;
        public String name;
    }
}
