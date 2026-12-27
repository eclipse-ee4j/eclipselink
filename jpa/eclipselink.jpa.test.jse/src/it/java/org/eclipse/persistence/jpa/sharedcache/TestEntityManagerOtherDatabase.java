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
package org.eclipse.persistence.jpa.sharedcache;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import jakarta.persistence.Entity;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToMany;
import jakarta.persistence.PersistenceConfiguration;
import jakarta.persistence.PersistenceUnitTransactionType;
import jakarta.persistence.SharedCacheMode;
import jakarta.persistence.Table;

import org.eclipse.persistence.annotations.Cache;
import org.eclipse.persistence.annotations.CacheIsolationType;
import org.eclipse.persistence.config.EntityManagerProperties;
import org.eclipse.persistence.config.ExclusiveConnectionMode;
import org.eclipse.persistence.config.PersistenceUnitProperties;
import org.eclipse.persistence.internal.jpa.EntityManagerImpl;
import org.eclipse.persistence.jpa.PersistenceProvider;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.assertEquals;

/**
 * An entity manager whose JDBC URL leads to another database with the same ids, with the settings that are documented
 * for this case: no shared cache in the persistence unit and an exclusive connection for all reads.
 */
public class TestEntityManagerOtherDatabase {
    private final String name = "other-database-" + UUID.randomUUID();
    private final String url = "jdbc:h2:mem:" + name;
    private final String otherUrl = url + "-other";

    private Connection database;
    private Connection otherDatabase;
    private EntityManagerFactory emf;

    @Before
    public void createUnit() throws Exception {
        database = createDatabase(url, "default");
        otherDatabase = createDatabase(otherUrl, "other");
        emf = new PersistenceConfiguration(name)
                .provider(PersistenceProvider.class.getName())
                .transactionType(PersistenceUnitTransactionType.RESOURCE_LOCAL)
                .managedClass(City.class)
                .managedClass(Street.class)
                .property(PersistenceUnitProperties.JDBC_DRIVER, "org.h2.Driver")
                .property(PersistenceUnitProperties.JDBC_URL, url)
                .property(PersistenceUnitProperties.JDBC_USER, "sa")
                .property(PersistenceUnitProperties.JDBC_PASSWORD, "")
                .property(PersistenceUnitProperties.SHARED_CACHE_MODE, SharedCacheMode.NONE.name())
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
            otherDatabase.close();
        }
    }

    @Test
    public void eachEntityManagerReadsItsDatabase() {
        assertCity("other", otherDatabaseProperties());
        assertCity("default", Map.of());
        assertCity("other", otherDatabaseProperties());
    }

    @Test
    public void defaultDatabaseAfterUrlRemoved() {
        try (EntityManager em = emf.createEntityManager(otherDatabaseProperties())) {
            assertCity("other", em);
            em.clear();
            em.unwrap(EntityManagerImpl.class).setProperties(Map.of());
            assertCity("default", em);
        }
    }

    @Test
    public void updateInOtherDatabase() {
        try (EntityManager em = emf.createEntityManager(otherDatabaseProperties())) {
            em.getTransaction().begin();
            em.find(City.class, 2).rename("changed");
            em.getTransaction().commit();
        }
        assertCity("default", Map.of());
        try (EntityManager em = emf.createEntityManager(otherDatabaseProperties())) {
            assertEquals("changed", em.find(City.class, 2).name);
        }
    }

    private void assertCity(String expected, Map<String, Object> properties) {
        try (EntityManager em = emf.createEntityManager(properties)) {
            assertCity(expected, em);
        }
    }

    private static void assertCity(String expected, EntityManager em) {
        City city = em.createQuery("select c from OtherDatabaseCity c", City.class).getSingleResult();
        assertEquals(expected, city.name);
        assertEquals(expected, city.streets.get(0).name);
    }

    private Map<String, Object> otherDatabaseProperties() {
        return Map.of(EntityManagerProperties.JDBC_URL, otherUrl,
                EntityManagerProperties.EXCLUSIVE_CONNECTION_MODE, ExclusiveConnectionMode.Always);
    }

    private static Connection createDatabase(String url, String value) throws SQLException {
        Connection connection = DriverManager.getConnection(url, "sa", "");
        try (var statement = connection.createStatement()) {
            statement.execute("create table OD_CITY (ID integer primary key, NAME varchar(255))");
            statement.execute("create table OD_STREET (ID integer primary key, NAME varchar(255), CITY_ID integer)");
            statement.execute("insert into OD_CITY values (2, '" + value + "')");
            statement.execute("insert into OD_STREET values (1, '" + value + "', 2)");
        }
        return connection;
    }

    @Entity(name = "OtherDatabaseCity")
    @Table(name = "OD_CITY")
    @Cache(isolation = CacheIsolationType.SHARED)
    public static class City {
        @Id
        public int id;
        public String name;
        /** A collection is lazy without weaving, too. */
        @OneToMany
        @JoinColumn(name = "CITY_ID")
        public List<Street> streets;

        void rename(String newName) {
            name = newName;
        }
    }

    @Entity(name = "OtherDatabaseStreet")
    @Table(name = "OD_STREET")
    public static class Street {
        @Id
        public int id;
        public String name;
    }
}
