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
import java.io.StringWriter;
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

/** Two factories share a session. Only one has an active database script. */
public class TestRefreshMetadataScriptSelection {
    private static final String ACTION = PersistenceUnitProperties.SCHEMA_GENERATION_DATABASE_ACTION;
    private static final String CREATE_SOURCE = PersistenceUnitProperties.SCHEMA_GENERATION_CREATE_SOURCE;
    private static final String CREATE_SCRIPT = PersistenceUnitProperties.SCHEMA_GENERATION_CREATE_SCRIPT_SOURCE;
    private static final String LOAD_SCRIPT = PersistenceUnitProperties.SCHEMA_GENERATION_SQL_LOAD_SCRIPT_SOURCE;
    private static final String DELETE = "DELETE FROM REFRESH_PROBE";
    private static final String DORMANT = DELETE + " WHERE ID=99";

    private final String name = "refresh-script-probe-" + UUID.randomUUID();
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

    private static Map<String, Object> metadataOnly() {
        return Map.of(ACTION, "create", CREATE_SOURCE, "metadata", CREATE_SCRIPT, new StringReader(DORMANT));
    }

    @Test
    public void metadataOnlyStillCreatesMissingTable() throws Exception {
        try (var first = factory(metadataOnly()); var second = factory(Map.of());
             Statement sql = connection.createStatement()) {
            first.createEntityManager().close();
            second.createEntityManager().close();
            // As in missingTableIsCreated(), simulate a table the next version needs.
            sql.execute("DROP TABLE REFRESH_PROBE");
            first.refreshMetadata(null);
            second.createEntityManager().close();
            try (var tables = connection.getMetaData().getTables(null, "PUBLIC", "REFRESH_PROBE", null)) {
                assertTrue("metadata-only create must still recreate the table", tables.next());
            }
        }
    }

    @Test
    public void metadataOnlyDoesNotReplayAnotherFactorysLoadScript() throws Exception {
        preserveRow(Map.of(ACTION, "create", LOAD_SCRIPT, new StringReader(DELETE)), metadataOnly());
    }

    @Test
    public void scriptOutputWithDatabaseDisabledDoesNotReplayLoadScript() throws Exception {
        preserveRow(Map.of(ACTION, "create", LOAD_SCRIPT, new StringReader(DELETE)),
                Map.of(ACTION, "none", PersistenceUnitProperties.SCHEMA_GENERATION_SCRIPTS_ACTION, "create",
                        PersistenceUnitProperties.SCHEMA_GENERATION_SCRIPTS_CREATE_TARGET, new StringWriter(),
                        LOAD_SCRIPT, new StringReader(DORMANT)));
    }

    @Test
    public void activeCreateScriptStillProtected() throws Exception {
        preserveRow(Map.of(ACTION, "create", CREATE_SOURCE, "metadata-then-script",
                CREATE_SCRIPT, new StringReader(DELETE)), Map.of());
    }

    @Test
    public void loadScriptWithoutDatabaseActionStillProtected() throws Exception {
        preserveRow(Map.of(LOAD_SCRIPT, new StringReader(DELETE)), Map.of());
    }

    private void preserveRow(Map<String, Object> firstProperties, Map<String, Object> secondProperties) throws Exception {
        try (Statement sql = connection.createStatement();
             var first = factory(firstProperties);
             var second = factory(secondProperties)) {
            sql.execute("CREATE TABLE REFRESH_PROBE (ID INTEGER PRIMARY KEY)");
            first.createEntityManager().close();
            second.createEntityManager().close();
            sql.executeUpdate("INSERT INTO REFRESH_PROBE VALUES (1)");
            first.refreshMetadata(null);
            assertRowPresent(sql);
            second.createEntityManager().close();
            assertRowPresent(sql);
        }
    }

    private static void assertRowPresent(Statement sql) throws SQLException {
        try (var result = sql.executeQuery("SELECT COUNT(*) FROM REFRESH_PROBE WHERE ID=1")) {
            assertTrue(result.next());
            assertEquals("committed row", 1, result.getInt(1));
        }
    }

    @Entity(name = "RefreshScriptProbe")
    @Table(name = "REFRESH_PROBE")
    public static class Row {
        @Id
        public int id;
    }
}
