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
import org.eclipse.persistence.jpa.metadata.MetadataSourceAdapter;
import org.eclipse.persistence.logging.SessionLog;
import org.eclipse.persistence.sessions.SessionCustomizer;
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
        return Map.of(PersistenceUnitProperties.METADATA_SOURCE, new MetadataSourceAdapter() {
            @Override
            public Map<String, Object> getPropertyOverrides(Map<String, Object> properties, ClassLoader loader,
                    SessionLog log) {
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
    public void selectiveDropSuppliedOnRefreshDoesNotEnableAnotherLoadScript() throws Exception {
        try (var a = factory(Map.of(ACTION, "drop-and-create"));
             var b = factory(Map.of(ACTION, "create", LOAD, script("load.sql", "DELETE FROM REFRESH_SOURCE_ROW")))) {
            prepare(a, b);
            a.refreshMetadata(source(Map.of(ACTION, "drop-and-create", DROP, selectiveDrop())));
            b.createEntityManager().close();
            assertRowOneSurvives();
        }
    }

    @Test
    public void dropOnlyOverrideDisablesSharedLoadScript() throws Exception {
        String load = script("load.sql", "DELETE FROM REFRESH_SOURCE_ROW");
        try (var a = factory(Map.of(ACTION, "drop-and-create", DROP, selectiveDrop(), LOAD, load));
             var b = factory(Map.of(ACTION, "create", LOAD, load))) {
            prepare(a, b);
            a.refreshMetadata(source(Map.of(ACTION, "drop")));
            b.createEntityManager().close();
            assertRowOneSurvives();
        }
    }

    @Test
    public void dropOnlyXmlOverrideDisablesSharedLoadScript() throws Exception {
        checkDropOnlyXml(null);
    }

    @Test
    public void sameXmlSourceKeepsTheSelectiveDrop() throws Exception {
        checkDropOnlyXml("XML");
    }

    @Test
    public void sameXmlSourceWithDifferentCaseKeepsTheSelectiveDrop() throws Exception {
        checkDropOnlyXml("xml");
    }

    private void checkDropOnlyXml(String kind) throws Exception {
        String load = script("load.sql", "DELETE FROM REFRESH_SOURCE_ROW");
        var sibling = new HashMap<String, Object>(Map.of(ACTION, "create", LOAD, load));
        if (kind != null) {
            sibling.put(SOURCE, kind);
            sibling.put(FILE, "a.properties");
        }
        try (var resources = xmlResources(ACTION + "=drop");
             var a = factory(Map.of(ACTION, "drop-and-create", DROP, selectiveDrop(), LOAD, load, FILE, "a.properties"));
             var b = factory(sibling)) {
            prepare(a, b);
            a.refreshMetadata(Map.of(SOURCE, "XML"));
            b.createEntityManager().close();
            assertRowOneSurvives();
        }
    }

    @Test
    public void sourceDoesNotSeeAnUnrelatedDormantDropScript() throws Exception {
        String unused = script("unused.sql", "DELETE FROM REFRESH_SOURCE_ROW");
        String load = script("noop.sql", "DELETE FROM REFRESH_SOURCE_ROW WHERE ID = 0");
        try (var a = factory(Map.of(ACTION, "drop-and-create"));
             var b = factory(Map.of(ACTION, "create", DROP, unused, LOAD, load))) {
            prepare(a, b);
            a.refreshMetadata(Map.of(SOURCE, new MetadataSourceAdapter() {
                @Override
                public Map<String, Object> getPropertyOverrides(Map<String, Object> properties, ClassLoader loader,
                        SessionLog log) {
                    return Map.of(ACTION, properties.containsKey(DROP) ? "drop" : "none");
                }
            }));
            b.createEntityManager().close();
            assertRowOneSurvives();
        }
    }

    @Test
    public void sourceReadsTheActionBeforeApplyingItsDefault() throws Exception {
        try (var a = factory(Map.of(ACTION, "create", LOAD, selectiveDrop()));
             var b = factory(Map.of())) {
            prepare(a, b);
            b.refreshMetadata(Map.of(SOURCE, new MetadataSourceAdapter() {
                @Override
                public Map<String, Object> getPropertyOverrides(Map<String, Object> properties, ClassLoader loader,
                        SessionLog log) {
                    return Map.of(ACTION, properties.getOrDefault(ACTION, "drop-and-create"));
                }
            }));
            b.createEntityManager().close();
            assertRowOneSurvives();
        }
    }

    @Test
    public void inheritedSchemaConnectionDoesNotMoveDropToUnitDatabase() throws Exception {
        checkSchemaConnection(Map.of(ACTION, "drop-and-create"));
    }

    @Test
    public void inheritedSchemaConnectionDoesNotMoveLoadToUnitDatabase() throws Exception {
        checkSchemaConnection(Map.of(ACTION, "create", LOAD, script("load.sql", "DELETE FROM REFRESH_SOURCE_ROW")));
    }

    private void checkSchemaConnection(Map<String, Object> sibling) throws Exception {
        checkSchemaConnection(Map.of(ACTION, "drop-and-create"), sibling);
    }

    private void checkSchemaConnection(Map<String, Object> properties, Map<String, Object> sibling) throws Exception {
        var ownProperties = new HashMap<>(properties);
        try (var scratch = DriverManager.getConnection(url + "-scratch", "sa", "")) {
            ownProperties.put(PersistenceUnitProperties.SCHEMA_GENERATION_CONNECTION, scratch);
            checkRefresh(ownProperties, sibling);
        }
    }

    private void checkRefresh(Map<String, Object> properties, Map<String, Object> sibling) throws Exception {
        try (var a = factory(properties);
             var b = factory(sibling)) {
            prepare(a, b);
            a.refreshMetadata(null);
            b.createEntityManager().close();
            assertRowOneSurvives();
        }
    }

    @Test
    public void populateUsesTheLoadScriptReplacedByTheSessionCustomizer() throws Exception {
        checkCustomizedLoad(Map.of(ACTION, "drop-and-create", LOAD, script("delete.sql", "DELETE FROM REFRESH_SOURCE_ROW")));
    }

    @Test
    public void populateUsesTheLoadScriptAddedByTheSessionCustomizer() throws Exception {
        checkCustomizedLoad(Map.of(ACTION, "drop-and-create"));
    }

    private void checkCustomizedLoad(Map<String, Object> properties) throws Exception {
        String safe = selectiveDrop();
        try (var a = factory(properties); var sql = connection.createStatement()) {
            a.createEntityManager().close();
            a.refreshMetadata(Map.of(PersistenceUnitProperties.SESSION_CUSTOMIZER,
                    (SessionCustomizer) session -> session.setProperty(LOAD, safe)));
            a.createEntityManager().close();
            assertEquals(safe, a.getProperties().get(LOAD));
            assertEquals(2, sql.executeUpdate("INSERT INTO REFRESH_SOURCE_ROW VALUES (1), (99)"));
            a.getSchemaManager().populate();
            assertRowOneSurvives();
            try (var rows = sql.executeQuery("SELECT COUNT(*) FROM REFRESH_SOURCE_ROW")) {
                assertTrue(rows.next());
                assertEquals(1, rows.getInt(1));
            }
        }
    }

    @Test
    public void truncateUsesTheLoadScriptSetByTheSessionCustomizer() throws Exception {
        String seed = script("seed.sql", "INSERT INTO REFRESH_SOURCE_ROW VALUES (1)");
        try (var a = factory(Map.of(ACTION, "drop-and-create"))) {
            a.createEntityManager().close();
            a.refreshMetadata(Map.of(PersistenceUnitProperties.SESSION_CUSTOMIZER,
                    (SessionCustomizer) session -> session.setProperty(LOAD, seed)));
            a.createEntityManager().close();
            assertEquals(seed, a.getProperties().get(LOAD));
            a.getSchemaManager().truncate();
            assertRowOneSurvives();
        }
    }

    /** The drop of the first factory runs in the unit database, that of the second one has a connection of its own. */
    @Test
    public void inheritedDropDoesNotMoveToTheOwnConnection() throws Exception {
        try (var scratch = DriverManager.getConnection(url + "-scratch", "sa", ""); var sql = scratch.createStatement();
             var a = factory(Map.of(ACTION, "drop-and-create"));
             var b = factory(Map.of(ACTION, "drop-and-create", PersistenceUnitProperties.SCHEMA_GENERATION_CONNECTION, scratch))) {
            prepare(a, b);
            sql.executeUpdate("INSERT INTO REFRESH_SOURCE_ROW VALUES (1)");
            a.refreshMetadata(null);
            b.createEntityManager().close();
            try (var rows = sql.executeQuery("SELECT ID FROM REFRESH_SOURCE_ROW")) {
                assertTrue(rows.next());
            }
        }
    }

    /** Both factories have a connection, and that of the second one leads to the unit database. */
    @Test
    public void inheritedDropDoesNotMoveToTheOwnConnectionOfTheUnitDatabase() throws Exception {
        checkSchemaConnection(Map.of(ACTION, "drop-and-create", PersistenceUnitProperties.SCHEMA_GENERATION_CONNECTION, connection));
    }

    /** The new script runs with the inherited connection, not in the unit database. */
    @Test
    public void scriptGivenToTheRefreshUsesTheInheritedConnection() throws Exception {
        try (var scratch = DriverManager.getConnection(url + "-scratch", "sa", "");
             var a = factory(Map.of(ACTION, "drop-and-create", PersistenceUnitProperties.SCHEMA_GENERATION_CONNECTION, scratch));
             var b = factory(Map.of(ACTION, "create"))) {
            prepare(a, b);
            b.refreshMetadata(Map.of(LOAD, script("load.sql", "DELETE FROM REFRESH_SOURCE_ROW")));
            b.createEntityManager().close();
            assertRowOneSurvives();
        }
    }

    /** Without a drop, the second factory would use its load script because it executes fewer scripts. */
    @Test
    public void inheritedScriptsDoNotMoveToTheUnitDatabase() throws Exception {
        String load = script("load.sql", "DELETE FROM REFRESH_SOURCE_ROW");
        String create = script("create.sql", "CREATE TABLE IF NOT EXISTS REFRESH_SOURCE_ROW (ID INTEGER PRIMARY KEY)");
        checkSchemaConnection(Map.of(ACTION, "create", PersistenceUnitProperties.SCHEMA_GENERATION_CREATE_SCRIPT_SOURCE, create, LOAD, load),
                Map.of(LOAD, load));
    }

    /** Both drop the tables, but only the inherited load script inserts the row again. */
    @Test
    public void inheritedLoadScriptRunsAgainIfBothFactoriesDropTheTables() throws Exception {
        String seed = script("seed.sql", "INSERT INTO REFRESH_SOURCE_ROW VALUES (1)");
        try (var a = factory(Map.of(ACTION, "drop-and-create", LOAD, seed));
             var b = factory(Map.of(ACTION, "drop-and-create"))) {
            a.createEntityManager().close();
            b.createEntityManager().close();
            a.refreshMetadata(null);
            b.createEntityManager().close();
            assertRowOneSurvives();
        }
    }

    /** The second factory has already run the drop script, and does not run the load script that inserts the row again. */
    @Test
    public void commonDropScriptDoesNotRunAgainWithoutTheInheritedLoadScript() throws Exception {
        String drop = script("drop.sql", "DELETE FROM REFRESH_SOURCE_ROW");
        String seed = script("seed.sql", "INSERT INTO REFRESH_SOURCE_ROW VALUES (1)");
        try (var a = factory(Map.of(ACTION, "drop-and-create", DROP, drop, LOAD, seed));
             var b = factory(Map.of(ACTION, "drop", DROP, drop));
             var sql = connection.createStatement()) {
            sql.executeUpdate("CREATE TABLE REFRESH_SOURCE_ROW (ID INTEGER PRIMARY KEY)");
            a.createEntityManager().close();
            b.createEntityManager().close();
            for (int i = 0; i < 2; i++) {
                a.refreshMetadata(null);
                a.createEntityManager().close();
                b.createEntityManager().close();
                assertRowOneSurvives();
            }
        }
    }

    /** The new action would run the load script of the second factory, but the inherited one is another. */
    @Test
    public void actionGivenToTheRefreshDoesNotRunAnotherLoadScript() throws Exception {
        try (var a = factory(Map.of(ACTION, "drop-and-create", LOAD, script("noop.sql", "DELETE FROM REFRESH_SOURCE_ROW WHERE ID = 0")));
             var b = factory(Map.of(ACTION, "none", LOAD, script("load.sql", "DELETE FROM REFRESH_SOURCE_ROW")))) {
            prepare(a, b);
            b.refreshMetadata(Map.of(ACTION, "create"));
            b.createEntityManager().close();
            assertRowOneSurvives();
        }
    }

    /** A script that a refresh gives to the factory runs, even if the factory has run it before. */
    @Test
    public void scriptGivenToTheRefreshRunsAgain() throws Exception {
        String seed = script("seed.sql", "MERGE INTO REFRESH_SOURCE_ROW VALUES (1)");
        try (var a = factory(Map.of(ACTION, "drop-and-create"));
             var b = factory(Map.of(ACTION, "create", LOAD, seed))) {
            a.createEntityManager().close();
            b.createEntityManager().close();
            a.refreshMetadata(null);
            a.createEntityManager().close();
            b.createEntityManager().close();
            b.refreshMetadata(Map.of(LOAD, seed));
            b.createEntityManager().close();
            assertRowOneSurvives();
        }
    }

    /** The table has no entity, so the inherited drop does not touch it, but the own load script of the second factory does. */
    @Test
    public void ownLoadScriptDoesNotRunAgainInsteadOfTheInheritedDrop() throws Exception {
        try (var sql = connection.createStatement()) {
            sql.executeUpdate("CREATE TABLE REFRESH_AUDIT (ID INTEGER PRIMARY KEY)");
            try (var a = factory(Map.of(ACTION, "drop-and-create"));
                 var b = factory(Map.of(ACTION, "create", LOAD, script("audit.sql", "DELETE FROM REFRESH_AUDIT")))) {
                prepare(a, b);
                sql.executeUpdate("INSERT INTO REFRESH_AUDIT VALUES (1)");
                a.refreshMetadata(null);
                b.createEntityManager().close();
                assertRowOneSurvives();
                try (var rows = sql.executeQuery("SELECT ID FROM REFRESH_AUDIT")) {
                    assertTrue(rows.next());
                }
            }
        }
    }

    /** The first use has closed the writer. */
    @Test
    public void ownDdlScriptIsNotWrittenAgainInsteadOfTheInheritedDrop() throws Exception {
        try (var writer = Files.newBufferedWriter(folder.newFile("create-ddl.sql").toPath());
             var a = factory(Map.of(ACTION, "drop-and-create"));
             var b = factory(Map.of(PersistenceUnitProperties.SCHEMA_GENERATION_SCRIPTS_ACTION, "create",
                     PersistenceUnitProperties.SCHEMA_GENERATION_SCRIPTS_CREATE_TARGET, writer))) {
            prepare(a, b);
            a.refreshMetadata(null);
            b.createEntityManager().close();
            assertRowOneSurvives();
        }
    }

    /** The second factory has not moved to another version, so the source of the first one counts for it as before. */
    @Test
    public void newFactoryUsesTheLoadScriptOfTheSourceOfAnotherOne() throws Exception {
        try (var a = factory(source(Map.of(LOAD, script("seed.sql", "INSERT INTO REFRESH_SOURCE_ROW VALUES (1)"))));
             var b = factory(Map.of(ACTION, "create"))) {
            b.createEntityManager().close();
            assertRowOneSurvives();
        }
    }

    /** What a customizer sets counts for the next version, as if the factory had asked for it. */
    @Test
    public void loadScriptSetByTheSessionCustomizerRunsInTheNextVersion() throws Exception {
        String seed = script("seed.sql", "INSERT INTO REFRESH_SOURCE_ROW VALUES (1)");
        try (var a = factory(Map.of(ACTION, "create"))) {
            a.createEntityManager().close();
            a.refreshMetadata(Map.of(PersistenceUnitProperties.SESSION_CUSTOMIZER, (SessionCustomizer) session -> session.setProperty(LOAD, seed)));
            a.createEntityManager().close();
            a.refreshMetadata(null);
            a.createEntityManager().close();
            assertRowOneSurvives();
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
        var source = new MetadataSourceAdapter() {
            @Override
            public Map<String, Object> getPropertyOverrides(Map<String, Object> properties, ClassLoader loader,
                    SessionLog log) {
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
