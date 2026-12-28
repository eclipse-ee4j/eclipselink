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
package org.eclipse.persistence.jpa.test.basic;

import java.io.StringWriter;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;

import javax.sql.DataSource;

import jakarta.persistence.Entity;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Id;
import jakarta.persistence.PersistenceUnitTransactionType;
import jakarta.persistence.Table;

import org.eclipse.persistence.config.EntityManagerProperties;
import org.eclipse.persistence.config.ExclusiveConnectionMode;
import org.eclipse.persistence.config.PersistenceUnitProperties;
import org.eclipse.persistence.internal.jpa.EntityManagerImpl;
import org.eclipse.persistence.internal.jpa.deployment.SEPersistenceUnitInfo;
import org.eclipse.persistence.jpa.PersistenceProvider;
import org.eclipse.persistence.logging.DefaultSessionLog;
import org.eclipse.persistence.logging.SessionLog;
import org.eclipse.persistence.sessions.DatabaseLogin;
import org.eclipse.persistence.sessions.DefaultConnector;
import org.eclipse.persistence.sessions.server.ClientSession;
import org.eclipse.persistence.sessions.server.ServerSession;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/** Data sources passed to an entity manager of a RESOURCE_LOCAL persistence unit, which must ignore a JTA data source. */
public class TestEntityManagerDataSource {
    private static final String IGNORED = "ignores jta data source";

    private final String name = "em-data-source-" + UUID.randomUUID();
    private final DataSource dataSource = dataSource(name);
    private final DataSource otherDataSource = dataSource(name + "-other");
    private final StringWriter log = new StringWriter();

    private Connection database;
    private Connection otherDatabase;
    private EntityManagerFactory emf;

    @Before
    public void createDatabases() throws SQLException {
        database = createDatabase(dataSource, "default");
        otherDatabase = createDatabase(otherDataSource, "other");
    }

    @After
    public void close() throws SQLException {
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
    public void jtaDataSourceIsIgnored() throws SQLException {
        createUnitWithUrl();
        assertJtaDataSourceIsIgnored(otherDataSource);
    }

    @Test
    public void jtaDataSourceNameIsIgnored() throws SQLException {
        createUnitWithUrl();
        assertJtaDataSourceIsIgnored("jdbc/unknown");
    }

    @Test
    public void jtaDataSourceIsIgnoredInUnitWithDataSource() throws SQLException {
        createUnitWithDataSource();
        assertJtaDataSourceIsIgnored(otherDataSource);
    }

    @Test
    public void jtaDataSourceSetLaterIsIgnored() {
        createUnitWithUrl();
        try (EntityManager em = emf.createEntityManager(exclusive(Map.of()))) {
            em.setProperty(EntityManagerProperties.JTA_DATASOURCE, otherDataSource);
            assertEquals("default", itemName(em));
        }
        assertTrue(log.toString(), log.toString().contains(IGNORED));
    }

    /** Other connection properties still apply when the data source is ignored. */
    @Test
    public void userIsUsedWithIgnoredJtaDataSource() throws SQLException {
        try (var statement = database.createStatement()) {
            statement.execute("create user OTHER_USER password 'secret' admin");
        }
        createUnitWithUrl();
        try (EntityManager em = emf.createEntityManager(exclusive(Map.of(EntityManagerProperties.JTA_DATASOURCE, otherDataSource,
                EntityManagerProperties.JDBC_USER, "OTHER_USER", EntityManagerProperties.JDBC_PASSWORD, "secret")))) {
            assertEquals("default", itemName(em));
            assertEquals("OTHER_USER", em.createNativeQuery("select current_user").getSingleResult());
            ClientSession session = (ClientSession) em.unwrap(EntityManagerImpl.class).getActivePersistenceContext(null).getParent();
            assertTrue(((DatabaseLogin) session.getConnectionPolicy().getLogin()).getConnector() instanceof DefaultConnector);
        }
    }

    @Test
    public void nonJtaDataSourceIsUsed() {
        createUnitWithUrl();
        try (EntityManager em = emf.createEntityManager(exclusive(Map.of(EntityManagerProperties.NON_JTA_DATASOURCE, otherDataSource)))) {
            assertEquals("other", itemName(em));
        }
        assertFalse(log.toString(), log.toString().contains(IGNORED));
    }

    /** The same user may have another password at another data source. */
    @Test
    public void passwordIsUsedWithNonJtaDataSource() throws SQLException {
        try (var statement = otherDatabase.createStatement()) {
            statement.execute("alter user SA set password 'other'");
        }
        Map<String, Object> properties = exclusive(Map.of(EntityManagerProperties.NON_JTA_DATASOURCE, otherDataSource,
                EntityManagerProperties.JDBC_USER, "sa", EntityManagerProperties.JDBC_PASSWORD, "other"));
        createUnitWithUrl();
        try (EntityManager em = emf.createEntityManager(properties)) {
            assertEquals("other", itemName(em));
        }
        emf.close();
        createUnitWithDataSource();
        try (EntityManager em = emf.createEntityManager(properties)) {
            assertEquals("other", itemName(em));
        }
    }

    @Test
    public void nonJtaDataSourceIsUsedWithIgnoredJtaDataSource() {
        createUnitWithUrl();
        try (EntityManager em = emf.createEntityManager(exclusive(Map.of(EntityManagerProperties.NON_JTA_DATASOURCE, otherDataSource,
                EntityManagerProperties.JTA_DATASOURCE, "jdbc/unknown")))) {
            assertEquals("other", itemName(em));
        }
        assertTrue(log.toString(), log.toString().contains(IGNORED));
    }

    /** The documented conflict of a data source with a URL does not depend on the type of the data source. */
    @Test
    public void jtaDataSourceConflictsWithUrl() {
        createUnitWithUrl();
        try (EntityManager em = emf.createEntityManager(Map.of(EntityManagerProperties.JTA_DATASOURCE, otherDataSource,
                EntityManagerProperties.JDBC_URL, url(name)))) {
            EntityManagerImpl implementation = em.unwrap(EntityManagerImpl.class);
            assertThrows(IllegalArgumentException.class, () -> implementation.getActivePersistenceContext(null));
        }
    }

    private void assertJtaDataSourceIsIgnored(Object jtaDataSource) throws SQLException {
        Map<String, Object> properties = Map.of(EntityManagerProperties.JTA_DATASOURCE, jtaDataSource);
        try (EntityManager em = emf.createEntityManager(exclusive(properties))) {
            assertEquals("default", itemName(em));
        }
        assertTrue(log.toString(), log.toString().contains(IGNORED));
        try (EntityManager em = emf.createEntityManager(properties)) {
            em.getTransaction().begin();
            em.find(Item.class, 1).rename("changed");
            em.getTransaction().commit();
        }
        assertEquals("changed", itemName(database));
        assertEquals("other", itemName(otherDatabase));
    }

    /** All reads use the connection of the entity manager, not the connection pool of the persistence unit. */
    private static Map<String, Object> exclusive(Map<String, Object> properties) {
        Map<String, Object> result = new HashMap<>(properties);
        result.put(EntityManagerProperties.EXCLUSIVE_CONNECTION_MODE, ExclusiveConnectionMode.Always);
        return result;
    }

    private static String itemName(EntityManager em) {
        return em.createQuery("select i.name from DataSourceItem i", String.class).getSingleResult();
    }

    private static String itemName(Connection connection) throws SQLException {
        try (var statement = connection.createStatement(); var rows = statement.executeQuery("select NAME from EM_DS_ITEM")) {
            rows.next();
            return rows.getString(1);
        }
    }

    private void createUnitWithUrl() {
        createUnit(null, Map.of(PersistenceUnitProperties.JDBC_DRIVER, "org.h2.Driver", PersistenceUnitProperties.JDBC_URL, url(name)));
    }

    private void createUnitWithDataSource() {
        createUnit(dataSource, Map.of());
    }

    private void createUnit(DataSource nonJtaDataSource, Map<String, String> connection) {
        SEPersistenceUnitInfo info = new SEPersistenceUnitInfo();
        info.setPersistenceUnitName(name);
        info.setPersistenceProviderClassName(PersistenceProvider.class.getName());
        info.setPersistenceXMLSchemaVersion("4.0");
        info.setTransactionType(PersistenceUnitTransactionType.RESOURCE_LOCAL);
        info.setClassLoader(Item.class.getClassLoader());
        info.setNewTempClassLoader(Item.class.getClassLoader());
        info.setPersistenceUnitRootUrl(Item.class.getProtectionDomain().getCodeSource().getLocation());
        info.setManagedClassNames(List.of(Item.class.getName()));
        info.setExcludeUnlistedClasses(true);
        info.setNonJtaDataSource(nonJtaDataSource);
        Properties properties = new Properties();
        properties.putAll(connection);
        properties.setProperty(PersistenceUnitProperties.JDBC_USER, "sa");
        properties.setProperty(PersistenceUnitProperties.JDBC_PASSWORD, "");
        properties.setProperty(PersistenceUnitProperties.WEAVING, "false");
        properties.setProperty(PersistenceUnitProperties.LOGGING_LEVEL, "OFF");
        info.setProperties(properties);
        emf = new PersistenceProvider().createContainerEntityManagerFactory(info, Map.of());
        DefaultSessionLog sessionLog = new DefaultSessionLog(log);
        sessionLog.setLevel(SessionLog.WARNING);
        emf.unwrap(ServerSession.class).setSessionLog(sessionLog);
    }

    private static String url(String name) {
        return "jdbc:h2:mem:" + name;
    }

    private static DataSource dataSource(String name) {
        JdbcDataSource result = new JdbcDataSource();
        result.setURL(url(name));
        result.setUser("sa");
        result.setPassword("");
        return result;
    }

    private static Connection createDatabase(DataSource dataSource, String value) throws SQLException {
        Connection connection = dataSource.getConnection();
        try (var statement = connection.createStatement()) {
            statement.execute("create table EM_DS_ITEM (ID integer primary key, NAME varchar(255))");
            statement.execute("insert into EM_DS_ITEM values (1, '" + value + "')");
        }
        return connection;
    }

    @Entity(name = "DataSourceItem")
    @Table(name = "EM_DS_ITEM")
    public static class Item {
        @Id
        public int id;
        public String name;

        void rename(String newName) {
            name = newName;
        }
    }
}
