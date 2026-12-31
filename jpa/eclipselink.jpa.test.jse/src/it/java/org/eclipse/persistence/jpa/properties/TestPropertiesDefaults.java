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
package org.eclipse.persistence.jpa.properties;

import java.sql.Connection;
import java.sql.DriverManager;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;

import jakarta.persistence.CacheRetrieveMode;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityAgent;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.FlushModeType;
import jakarta.persistence.Id;
import jakarta.persistence.LockModeType;
import jakarta.persistence.PersistenceConfiguration;
import jakarta.persistence.PersistenceUnitTransactionType;
import jakarta.persistence.Table;

import org.eclipse.persistence.config.EntityManagerProperties;
import org.eclipse.persistence.config.PersistenceUnitProperties;
import org.eclipse.persistence.config.QueryHints;
import org.eclipse.persistence.internal.jpa.EntityManagerImpl;
import org.eclipse.persistence.internal.jpa.deployment.SEPersistenceUnitInfo;
import org.eclipse.persistence.jpa.JpaEntityManager;
import org.eclipse.persistence.jpa.PersistenceProvider;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;

/**
 * Entity managers, entity agents and their operations use the defaults of {@link Properties}, which are not entries of
 * the map.
 */
public class TestPropertiesDefaults {
    private String url;
    private Connection database;
    private EntityManagerFactory emf;

    @Before
    public void createUnit() throws Exception {
        url = "jdbc:h2:mem:properties-defaults-" + UUID.randomUUID();
        database = DriverManager.getConnection(url, "sa", "");
        execute("create table PROPERTIES_DEFAULTS (ID integer primary key, NAME varchar(255))");
        execute("insert into PROPERTIES_DEFAULTS values (1, 'old')");
        emf = new PersistenceConfiguration("properties-defaults-" + UUID.randomUUID())
                .provider(PersistenceProvider.class.getName())
                .transactionType(PersistenceUnitTransactionType.RESOURCE_LOCAL)
                .managedClass(Value.class)
                .property(PersistenceUnitProperties.JDBC_DRIVER, "org.h2.Driver")
                .property(PersistenceUnitProperties.JDBC_URL, url)
                .property(PersistenceUnitProperties.JDBC_USER, "sa")
                .property(PersistenceUnitProperties.JDBC_PASSWORD, "")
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
    public void createEntityManager() {
        try (EntityManager em = emf.createEntityManager(
                withDefault(EntityManagerProperties.PERSISTENCE_CONTEXT_FLUSH_MODE, "COMMIT"))) {
            assertEquals(FlushModeType.COMMIT, em.getFlushMode());
        }
    }

    @Test
    public void setPropertiesOfEntityManager() {
        try (EntityManager em = emf.createEntityManager()) {
            ((EntityManagerImpl) em.unwrap(JpaEntityManager.class)).setProperties(
                    withDefault(EntityManagerProperties.PERSISTENCE_CONTEXT_FLUSH_MODE, "COMMIT"));
            assertEquals(FlushModeType.COMMIT, em.getFlushMode());
        }
    }

    @Test
    public void createEntityAgent() {
        try (EntityAgent agent = emf.createEntityAgent(withDefault(QueryHints.CACHE_RETRIEVE_MODE, "BYPASS"))) {
            assertEquals(CacheRetrieveMode.BYPASS, agent.getCacheRetrieveMode());
        }
    }

    @Test
    public void find() throws Exception {
        try (EntityManager em = emf.createEntityManager()) {
            assertEquals("old", em.find(Value.class, 1).name);
            execute("update PROPERTIES_DEFAULTS set NAME = 'new'");
            assertEquals("new", em.find(Value.class, 1, hints(QueryHints.REFRESH, "true")).name);
        }
    }

    @Test
    public void findWithLock() throws Exception {
        try (EntityManager em = emf.createEntityManager()) {
            assertEquals("old", em.find(Value.class, 1).name);
            execute("update PROPERTIES_DEFAULTS set NAME = 'new'");
            assertEquals("new", em.find(Value.class, 1, LockModeType.NONE, hints(QueryHints.REFRESH, "true")).name);
        }
    }

    /** An invalid value shows that the hint reaches the query. */
    @Test
    public void refresh() {
        try (EntityManager em = emf.createEntityManager()) {
            Value value = em.find(Value.class, 1);
            assertThrows(IllegalArgumentException.class,
                    () -> em.refresh(value, hints(QueryHints.CACHE_USAGE, "invalid")));
        }
    }

    @Test
    public void lock() {
        try (EntityManager em = emf.createEntityManager()) {
            em.getTransaction().begin();
            Value value = em.find(Value.class, 1);
            assertThrows(IllegalArgumentException.class, () -> em.lock(value, LockModeType.PESSIMISTIC_WRITE,
                    hints(QueryHints.CACHE_USAGE, "invalid")));
            em.getTransaction().rollback();
        }
    }

    /** Defaults with the old names must not replace the database that is given with the current names. */
    @Test
    public void currentNamesOverrideDefaultsWithOldNames() {
        Properties map = new Properties(otherDatabase());
        map.putAll(databaseProperties());
        assertDatabase(map, new Properties());
        assertDatabase(new Properties(), map);
        assertDatabase(databaseProperties(), new Properties(otherDatabase()));
        assertDatabase(databaseProperties(), otherDatabase());
    }

    private void assertDatabase(Properties map, Properties unitProperties) {
        String name = "properties-defaults-" + UUID.randomUUID();
        SEPersistenceUnitInfo info = new SEPersistenceUnitInfo();
        info.setPersistenceUnitName(name);
        info.setPersistenceProviderClassName(PersistenceProvider.class.getName());
        info.setClassLoader(Value.class.getClassLoader());
        info.setNewTempClassLoader(Value.class.getClassLoader());
        info.setPersistenceUnitRootUrl(Value.class.getProtectionDomain().getCodeSource().getLocation());
        info.setManagedClassNames(List.of(Value.class.getName()));
        info.setProperties(unitProperties);
        map.put(PersistenceUnitProperties.ECLIPSELINK_SE_PUINFO, info);
        map.setProperty(PersistenceUnitProperties.WEAVING, "false");
        map.setProperty(PersistenceUnitProperties.LOGGING_LEVEL, "OFF");
        try (EntityManagerFactory factory = new PersistenceProvider().createEntityManagerFactory(name, map);
                EntityManager em = factory.createEntityManager()) {
            assertEquals("old", em.find(Value.class, 1).name);
        }
    }

    private Properties databaseProperties() {
        Properties properties = new Properties();
        properties.setProperty(PersistenceUnitProperties.JDBC_DRIVER, "org.h2.Driver");
        properties.setProperty(PersistenceUnitProperties.JDBC_URL, url);
        properties.setProperty(PersistenceUnitProperties.JDBC_USER, "sa");
        properties.setProperty(PersistenceUnitProperties.JDBC_PASSWORD, "");
        return properties;
    }

    private static Properties otherDatabase() {
        Properties properties = new Properties();
        properties.setProperty("eclipselink.jdbc.url", "jdbc:h2:mem:properties-defaults-other");
        properties.setProperty("eclipselink.jdbc.user", "other");
        properties.setProperty("eclipselink.jdbc.password", "other");
        return properties;
    }

    private static Properties withDefault(String name, String value) {
        Properties defaults = new Properties();
        defaults.setProperty(name, value);
        return new Properties(defaults);
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static Map<String, Object> hints(String name, String value) {
        return (Map) withDefault(name, value);
    }

    private void execute(String sql) throws Exception {
        try (var statement = database.createStatement()) {
            statement.execute(sql);
        }
    }

    @Entity(name = "PropertiesDefaultsValue")
    @Table(name = "PROPERTIES_DEFAULTS")
    public static class Value {
        @Id
        public int id;
        public String name;
    }
}
