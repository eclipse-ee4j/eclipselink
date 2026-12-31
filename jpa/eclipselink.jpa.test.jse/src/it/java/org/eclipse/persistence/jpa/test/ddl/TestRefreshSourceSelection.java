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

import java.nio.file.Files;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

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
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/** Keep committed rows across metadata refreshes of a shared persistence unit. */
public class TestRefreshSourceSelection {
    private static final String ACTION = PersistenceUnitProperties.SCHEMA_GENERATION_DATABASE_ACTION;

    private final String name = "refresh-source-selection-" + UUID.randomUUID();
    private final String url = "jdbc:h2:mem:" + name;
    private final PausingUnitInfo unit = new PausingUnitInfo();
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

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private static Map<String, Object> source(Map<String, Object> overrides) {
        return Map.of(PersistenceUnitProperties.METADATA_SOURCE, new org.eclipse.persistence.jpa.metadata.MetadataSourceAdapter() {
            @Override
            public Map<String, Object> getPropertyOverrides(Map<String, Object> properties, ClassLoader loader,
                    org.eclipse.persistence.logging.SessionLog log) {
                return overrides;
            }
        });
    }

    private static final String SOURCE = PersistenceUnitProperties.METADATA_SOURCE;
    private static final String FILE = PersistenceUnitProperties.METADATA_SOURCE_PROPERTIES_FILE;
    private static final String DROP = PersistenceUnitProperties.SCHEMA_GENERATION_DROP_SCRIPT_SOURCE;
    private static final String LOAD = PersistenceUnitProperties.SCHEMA_GENERATION_SQL_LOAD_SCRIPT_SOURCE;

    private String script(String file, String statement) throws Exception {
        var path = folder.newFile(file).toPath();
        Files.writeString(path, statement + "\n");
        return path.toUri().toString();
    }

    private String selectiveDrop() throws Exception {
        return script("drop.sql", "DELETE FROM REFRESH_SOURCE_ROW WHERE ID = 99");
    }

    private java.net.URLClassLoader xmlResources(String overrides) throws Exception {
        Files.writeString(folder.newFile("model.xml").toPath(),
                "<entity-mappings xmlns=\"http://www.eclipse.org/eclipselink/xsds/persistence/orm\" version=\"2.5\"/>");
        Files.writeString(folder.newFile("a.properties").toPath(), overrides + "\n");
        Files.writeString(folder.newFile("b.properties").toPath(), ACTION + "=create\n");
        var loader = new java.net.URLClassLoader(new java.net.URL[]{folder.getRoot().toURI().toURL()}, Row.class.getClassLoader());
        unit.setClassLoader(loader);
        unit.setNewTempClassLoader(loader);
        unit.getProperties().put(PersistenceUnitProperties.METADATA_SOURCE_XML_FILE, "model.xml");
        return loader;
    }

    private void prepare(EntityManagerFactoryImpl a, EntityManagerFactoryImpl b) throws Exception {
        try (var sql = connection.createStatement()) {
            sql.executeUpdate("CREATE TABLE REFRESH_SOURCE_ROW (ID INTEGER PRIMARY KEY)");
            a.createEntityManager().close();
            b.createEntityManager().close();
            assertEquals(2, sql.executeUpdate("INSERT INTO REFRESH_SOURCE_ROW VALUES (1), (99)"));
        }
    }

    private void assertRowOneSurvives() throws Exception {
        try (var sql = connection.createStatement();
             var rows = sql.executeQuery("SELECT ID FROM REFRESH_SOURCE_ROW ORDER BY ID")) {
            var ids = new java.util.ArrayList<Integer>();
            while (rows.next()) {
                ids.add(rows.getInt(1));
            }
            assertTrue("Expected ID 1 to survive, found " + ids, ids.contains(1));
        }
    }

    @Test
    public void xmlFilesAreDistinctWhenSiblingDeploysFirst() throws Exception {
        xmlFiles(true);
    }

    @Test
    public void xmlFilesAreDistinctWhenOwnerDeploysFirst() throws Exception {
        xmlFiles(false);
    }

    private void xmlFiles(boolean siblingFirst) throws Exception {
        try (var resources = xmlResources(ACTION + "=drop-and-create");
             var a = factory(Map.of(ACTION, "drop-and-create", DROP, selectiveDrop(), FILE, "a.properties"));
             var b = factory(Map.of(SOURCE, "XML", FILE, "b.properties"))) {
            prepare(a, b);
            a.refreshMetadata(Map.of(SOURCE, "XML"));
            (siblingFirst ? b : a).createEntityManager().close();
            assertRowOneSurvives();
            (siblingFirst ? a : b).createEntityManager().close();
            assertRowOneSurvives();
        }
    }

    @Test
    public void dormantLoadScriptInFirstXmlFileDoesNotRunForSecondFactory() throws Exception {
        String load = script("load.sql", "DELETE FROM REFRESH_SOURCE_ROW");
        try (var resources = xmlResources(LOAD + "=" + load);
             var a = factory(Map.of(ACTION, "drop", DROP, selectiveDrop(), SOURCE, "XML", FILE, "a.properties"));
             var b = factory(Map.of(SOURCE, "XML"))) {
            prepare(a, b);
            a.refreshMetadata(null);
            b.createEntityManager().close();
            assertRowOneSurvives();
        }
    }

    @Test
    public void secondFactoryDoesNotReplayLoadInsteadOfFirstDropScript() throws Exception {
        try (var a = factory(Map.of(ACTION, "drop-and-create", DROP, selectiveDrop()));
             var b = factory(Map.of(ACTION, "create", LOAD, script("load.sql", "DELETE FROM REFRESH_SOURCE_ROW")))) {
            prepare(a, b);
            a.refreshMetadata(null);
            b.createEntityManager().close();
            assertRowOneSurvives();
        }
    }

    @Test
    public void disabledLoadWhenOwnerDeploysFirst() throws Exception {
        disabledLoad(false);
    }

    @Test
    public void disabledLoadWhenSiblingDeploysFirst() throws Exception {
        disabledLoad(true);
    }

    private void disabledLoad(boolean siblingFirst) throws Exception {
        try (var a = factory(Map.of(ACTION, "drop-and-create", DROP, selectiveDrop()));
             var b = factory(Map.of(ACTION, "create", LOAD, script("load.sql", "DELETE FROM REFRESH_SOURCE_ROW")))) {
            prepare(a, b);
            b.refreshMetadata(source(Map.of(ACTION, "none")));
            (siblingFirst ? a : b).createEntityManager().close();
            assertRowOneSurvives();
            (siblingFirst ? b : a).createEntityManager().close();
            assertRowOneSurvives();
        }
    }

    @Test
    public void xmlFileIsTheOneThatTheDeployingFactoryReads() throws Exception {
        String load = script("load.sql", "DELETE FROM REFRESH_SOURCE_ROW");
        try (var resources = xmlResources(LOAD + "=" + load);
             // Created first, so it selects the source, but the other factory deploys that version with its own file.
             var b = factory(Map.of(SOURCE, "XML"));
             var a = factory(Map.of(ACTION, "drop", DROP, selectiveDrop(), SOURCE, "XML", FILE, "a.properties"))) {
            prepare(a, b);
            b.refreshMetadata(Map.of(ACTION, "create"));
            b.createEntityManager().close();
            assertRowOneSurvives();
            b.refreshMetadata(null);
            b.createEntityManager().close();
            assertRowOneSurvives();
        }
    }

    @Test
    public void refreshWithAnXmlFileChangesTheOwnSchemaGeneration() throws Exception {
        try (var resources = xmlResources(DROP + "=" + selectiveDrop());
             var a = factory(Map.of(ACTION, "none", LOAD, script("load.sql", "DELETE FROM REFRESH_SOURCE_ROW")));
             var b = factory(Map.of(ACTION, "drop-and-create"))) {
            prepare(a, b);
            b.refreshMetadata(Map.of(ACTION, "drop-and-create"));
            b.refreshMetadata(Map.of(SOURCE, "XML", FILE, "a.properties"));
            b.createEntityManager().close();
            assertRowOneSurvives();
            b.refreshMetadata(null);
            b.createEntityManager().close();
            assertRowOneSurvives();
        }
    }

    @Test
    public void secondFactoryDoesNotRunTheLoadScriptAfterTheSameDropScript() throws Exception {
        String drop = selectiveDrop();
        try (var a = factory(Map.of(ACTION, "drop-and-create", DROP, drop, LOAD, script("load.sql", "DELETE FROM REFRESH_SOURCE_ROW")));
             var b = factory(Map.of(ACTION, "drop-and-create", DROP, drop))) {
            prepare(a, b);
            a.refreshMetadata(null);
            b.createEntityManager().close();
            assertRowOneSurvives();
        }
    }

    @Test
    public void secondFactoryDoesNotRunTheLoadScriptOfASourceAfterItsOwnDropScript() throws Exception {
        try (var a = factory(Map.of(ACTION, "drop-and-create"));
             var b = factory(Map.of(ACTION, "drop-and-create", DROP, selectiveDrop()))) {
            prepare(a, b);
            a.refreshMetadata(source(Map.of(LOAD, script("load.sql", "DELETE FROM REFRESH_SOURCE_ROW"))));
            b.createEntityManager().close();
            assertRowOneSurvives();
        }
    }

    @Test
    public void secondFactoryDoesNotReplaceTwoScriptsWithAnotherOne() throws Exception {
        try (var a = factory(Map.of(ACTION, "drop-and-create", DROP, selectiveDrop(),
                     LOAD, script("first-load.sql", "DELETE FROM REFRESH_SOURCE_ROW WHERE ID = 99")));
             var b = factory(Map.of(ACTION, "create", LOAD, script("load.sql", "DELETE FROM REFRESH_SOURCE_ROW")))) {
            prepare(a, b);
            a.refreshMetadata(null);
            b.createEntityManager().close();
            assertRowOneSurvives();
        }
    }

    @Test
    public void sourceOfAnotherFactoryDoesNotRunAnUnusedDropScript() throws Exception {
        String load = script("load.sql", "DELETE FROM REFRESH_SOURCE_ROW WHERE ID = 0");
        try (var a = factory(Map.of(ACTION, "drop-and-create", DROP, selectiveDrop(), LOAD, load));
             var b = factory(Map.of(ACTION, "create", DROP, script("unused.sql", "DELETE FROM REFRESH_SOURCE_ROW"), LOAD, load))) {
            prepare(a, b);
            a.refreshMetadata(source(Map.of(ACTION, "drop")));
            b.createEntityManager().close();
            assertRowOneSurvives();
        }
    }

    @Test
    public void sourceThatReadsAPropertyOfTheFactoryDoesNotDropTheRowsOfAnotherOne() throws Exception {
        var source = new org.eclipse.persistence.jpa.metadata.MetadataSourceAdapter() {
            @Override
            public Map<String, Object> getPropertyOverrides(Map<String, Object> properties, ClassLoader loader,
                    org.eclipse.persistence.logging.SessionLog log) {
                return Map.of(ACTION, properties.get("test.action"));
            }
        };
        try (var a = factory(Map.of(ACTION, "drop-and-create", DROP, selectiveDrop(), "test.action", "drop-and-create"));
             var b = factory(Map.of(SOURCE, source, "test.action", "create"))) {
            prepare(a, b);
            a.refreshMetadata(Map.of(SOURCE, source));
            b.createEntityManager().close();
            assertRowOneSurvives();
        }
    }

    @Test
    public void propertiesFileOfAnotherFactoryDoesNotHideTheOwnSource() throws Exception {
        String drop = script("drop.sql", "DELETE FROM REFRESH_SOURCE_ROW WHERE ID = 0");
        var own = new HashMap<>(source(Map.of(ACTION, "drop-and-create", DROP, drop)));
        own.put(ACTION, "validate");
        try (var resources = xmlResources(ACTION + "=drop-and-create");
             var a = factory(own);
             var b = factory(Map.of(FILE, "b.properties"))) {
            prepare(b, a);
            a.refreshMetadata(Map.of(SOURCE, "XML", FILE, "a.properties"));
            a.createEntityManager().close();
            assertRowOneSurvives();
        }
    }

    @Test
    public void refreshDuringTheFirstUseInAnotherThread() throws Exception {
        try (var executor = Executors.newSingleThreadExecutor(); var a = factory(Map.of(ACTION, "create"))) {
            var paused = new CountDownLatch(1);
            var refreshed = new CountDownLatch(1);
            unit.beforeGetProperties = () -> {
                paused.countDown();
                try {
                    refreshed.await(30, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            };
            var use = executor.submit(() -> a.createEntityManager().close());
            try {
                assertTrue(paused.await(30, TimeUnit.SECONDS));
                a.refreshMetadata(null);
            } finally {
                refreshed.countDown();
            }
            use.get(30, TimeUnit.SECONDS);
            a.createEntityManager().close();
        }
    }

    /** Can pause the next thread that reads the properties of the unit. */
    private static class PausingUnitInfo extends SEPersistenceUnitInfo {
        private volatile Runnable beforeGetProperties;

        @Override
        public Properties getProperties() {
            Runnable action = beforeGetProperties;
            if (action != null) {
                beforeGetProperties = null;
                action.run();
            }
            return super.getProperties();
        }
    }

    @Entity(name = "RefreshSourceSelectionProbe")
    @Table(name = "REFRESH_SOURCE_ROW")
    public static class Row {
        @Id
        public int id;
    }
}
