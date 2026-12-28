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
package org.eclipse.persistence.jpa.test.ddl;

import java.io.StringReader;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Persistence;
import jakarta.persistence.PersistenceUnitTransactionType;
import jakarta.persistence.Table;

import org.eclipse.persistence.config.PersistenceUnitProperties;
import org.eclipse.persistence.internal.jpa.EntityManagerFactoryImpl;
import org.eclipse.persistence.internal.jpa.deployment.SEPersistenceUnitInfo;
import org.eclipse.persistence.jpa.PersistenceProvider;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/** Additional tests for repeated refresh and a change to the load script. */
public class TestRefreshOwnership {
    private static final String ACTION = PersistenceUnitProperties.SCHEMA_GENERATION_DATABASE_ACTION;
    private static final String LOAD_SCRIPT = PersistenceUnitProperties.SCHEMA_GENERATION_SQL_LOAD_SCRIPT_SOURCE;
    private static final String DELETE = "DELETE FROM REFRESH_OWNERSHIP";
    private static final String DELETE_99 = DELETE + " WHERE ID=99";

    private final String name = "refresh-ownership-probe-" + UUID.randomUUID();
    private final String url = "jdbc:h2:mem:" + name;
    private final SEPersistenceUnitInfo unit = new SEPersistenceUnitInfo();
    private Connection connection;

    @Before
    public void createUnit() throws SQLException {
        connection = DriverManager.getConnection(url, "sa", "");
        unit.setPersistenceUnitName(name);
        unit.setPersistenceProviderClassName(PersistenceProvider.class.getName());
        unit.setTransactionType(PersistenceUnitTransactionType.RESOURCE_LOCAL);
        unit.setClassLoader(Row.class.getClassLoader());
        unit.setNewTempClassLoader(Row.class.getClassLoader());
        unit.setPersistenceUnitRootUrl(Row.class.getProtectionDomain().getCodeSource().getLocation());
        unit.setManagedClassNames(List.of(Row.class.getName()));
        unit.setExcludeUnlistedClasses(true);
        Properties properties = new Properties();
        properties.putAll(Map.of(
                PersistenceUnitProperties.SESSION_NAME, name,
                PersistenceUnitProperties.JDBC_DRIVER, "org.h2.Driver",
                PersistenceUnitProperties.JDBC_URL, url,
                PersistenceUnitProperties.JDBC_USER, "sa",
                PersistenceUnitProperties.JDBC_PASSWORD, "",
                PersistenceUnitProperties.WEAVING, "false"));
        unit.setProperties(properties);
    }

    @After
    public void closeConnection() throws SQLException {
        connection.close();
    }

    private EntityManagerFactoryImpl factory(Map<String, Object> overrides) {
        var properties = new HashMap<>(overrides);
        properties.put(PersistenceUnitProperties.DEPLOY_ON_STARTUP, "false");
        properties.put(PersistenceUnitProperties.ECLIPSELINK_SE_PUINFO, unit);
        return (EntityManagerFactoryImpl) Persistence.createEntityManagerFactory(name, properties);
    }

    private static final Map<String, Object> CREATE = Map.of(ACTION, "create");
    private static final Map<String, Object> DROP_CREATE = Map.of(ACTION, "drop-and-create");

    private static Map<String, Object> overrideLoad(String script) {
        return Map.of(PersistenceUnitProperties.METADATA_SOURCE, new org.eclipse.persistence.jpa.metadata.MetadataSourceAdapter() {
            @Override
            public Map<String, Object> getPropertyOverrides(Map<String, Object> properties, ClassLoader loader,
                    org.eclipse.persistence.logging.SessionLog log) {
                return new HashMap<>(Map.of(LOAD_SCRIPT, new StringReader(script)));
            }
        });
    }

    private void assertRows(int count) throws SQLException {
        try (Statement sql = connection.createStatement(); var rows = sql.executeQuery("SELECT COUNT(*) FROM REFRESH_OWNERSHIP")) {
            assertTrue(rows.next());
            assertEquals("committed rows", count, rows.getInt(1));
        }
    }

    @Test
    public void directRefresh() throws Exception {
        dormantLoad(false);
    }

    @Test
    public void repeatedRefresh() throws Exception {
        dormantLoad(true);
    }

    private void dormantLoad(boolean changeVersion) throws Exception {
        try (var a = factory(Map.of(ACTION, "none", LOAD_SCRIPT, new StringReader(DELETE)));
             var b = factory(Map.of()); var sql = connection.createStatement()) {
            sql.execute("CREATE TABLE REFRESH_OWNERSHIP (ID INTEGER PRIMARY KEY)");
            a.createEntityManager().close();
            b.createEntityManager().close();
            sql.executeUpdate("INSERT INTO REFRESH_OWNERSHIP VALUES (1)");
            if (changeVersion) {
                a.refreshMetadata(null);
                b.createEntityManager().close();
            }
            assertRows(1);
            b.refreshMetadata(CREATE);
            b.createEntityManager().close();
            assertRows(1);
        }
    }

    @Test
    public void retainsCreate() throws Exception {
        try (var a = factory(Map.of()); var b = factory(CREATE);
             var sql = connection.createStatement()) {
            a.createEntityManager().close();
            b.createEntityManager().close();
            assertRows(0);
            a.refreshMetadata(DROP_CREATE);
            a.createEntityManager().close();
            b.createEntityManager().close();
            assertRows(0);
            sql.execute("DROP TABLE REFRESH_OWNERSHIP");
            a.refreshMetadata(null);
            b.createEntityManager().close();
            assertRows(0);
        }
    }

    @Test
    public void truncateUsesNewLoadScript() throws Exception {
        try (var a = factory(DROP_CREATE)) {
            a.createEntityManager().close();
            a.refreshMetadata(overrideLoad("INSERT INTO REFRESH_OWNERSHIP (ID) VALUES (1)"));
            a.createEntityManager().close();
            assertRows(1);
            a.getSchemaManager().truncate();
            assertRows(1);
        }
    }

    @Test
    public void populateUsesNewLoadScript() throws Exception {
        try (var a = factory(Map.of(ACTION, "drop-and-create", LOAD_SCRIPT, new StringReader(DELETE)));
             var sql = connection.createStatement()) {
            a.createEntityManager().close();
            a.refreshMetadata(overrideLoad(DELETE_99));
            a.createEntityManager().close();
            sql.executeUpdate("INSERT INTO REFRESH_OWNERSHIP VALUES (1), (99)");
            assertRows(2);
            a.getSchemaManager().populate();
            assertRows(1);
            assertRowPresent(sql);
        }
    }

    private static void assertRowPresent(Statement sql) throws SQLException {
        try (var result = sql.executeQuery("SELECT COUNT(*) FROM REFRESH_OWNERSHIP WHERE ID=1")) {
            assertTrue(result.next());
            assertEquals("committed row", 1, result.getInt(1));
        }
    }

    @Entity(name = "RefreshOwnershipProbe")
    @Table(name = "REFRESH_OWNERSHIP")
    public static class Row {
        @Id
        public int id;
    }
}
