/*
 * Copyright (c) 2027 Contributors to the Eclipse Foundation. All rights reserved.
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

import java.io.StringWriter;
import java.lang.ref.WeakReference;
import java.nio.file.Files;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.ArrayList;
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
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/** Keep committed rows across metadata refreshes of a shared persistence unit. */
public class TestRefreshOutput {
    private static final String ACTION = PersistenceUnitProperties.SCHEMA_GENERATION_DATABASE_ACTION;

    private final String name = "refresh-output-review-" + UUID.randomUUID();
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

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private static final String LOAD = PersistenceUnitProperties.SCHEMA_GENERATION_SQL_LOAD_SCRIPT_SOURCE;

    private String script(String file, String statement) throws Exception {
        var path = folder.newFile(file).toPath();
        Files.writeString(path, statement + "\n");
        return path.toUri().toString();
    }

    private void prepare(EntityManagerFactoryImpl a, EntityManagerFactoryImpl b) throws Exception {
        try (var sql = connection.createStatement()) {
            sql.executeUpdate("CREATE TABLE REFRESH_SOURCE_ROW (ID INTEGER PRIMARY KEY)");
            a.createEntityManager().close();
            b.createEntityManager().close();
            assertEquals(2, sql.executeUpdate("INSERT INTO REFRESH_SOURCE_ROW VALUES (1), (99)"));
        }
    }

    private void assertOnlyRowOne() throws Exception {
        try (var sql = connection.createStatement();
             var rows = sql.executeQuery("SELECT ID FROM REFRESH_SOURCE_ROW ORDER BY ID")) {
            var ids = new java.util.ArrayList<Integer>();
            while (rows.next()) {
                ids.add(rows.getInt(1));
            }
            assertEquals(List.of(1), ids);
        }
    }

    private static final String P_CREATE = PersistenceUnitProperties.SCHEMA_GENERATION_CREATE_SCRIPT_SOURCE;
    private static final String DDL = PersistenceUnitProperties.DDL_GENERATION;
    private static final String MODE = PersistenceUnitProperties.DDL_GENERATION_MODE;
    private static final String OUT = PersistenceUnitProperties.CREATE_JDBC_DDL_FILE;
    private static final String EXPORT = PersistenceUnitProperties.SCHEMA_GENERATION_SCRIPTS_ACTION;
    private static final String TARGET = PersistenceUnitProperties.SCHEMA_GENERATION_SCRIPTS_CREATE_TARGET;
    private static final String DROP_TARGET = PersistenceUnitProperties.SCHEMA_GENERATION_SCRIPTS_DROP_TARGET;

    @Test
    public void differentCreateScriptsAndCommonLoad() throws Exception {
        pairedScripts(false);
    }

    @Test
    public void secondFactoryAlone() throws Exception {
        pairedScripts(true);
    }

    private void pairedScripts(boolean alone) throws Exception {
        try (var sql = connection.createStatement()) {
            sql.executeUpdate("CREATE TABLE RETAINED_IDS (ID INTEGER PRIMARY KEY)");
            sql.executeUpdate("CREATE TABLE REFRESH_SOURCE_ROW (ID INTEGER PRIMARY KEY)");
            String load = script("cleanup.sql",
                    "DELETE FROM REFRESH_SOURCE_ROW WHERE ID NOT IN (SELECT ID FROM RETAINED_IDS)");
            String first = script("first.sql",
                    "INSERT INTO RETAINED_IDS SELECT ID FROM REFRESH_SOURCE_ROW WHERE ID = 1");
            String second = script("second.sql",
                    "INSERT INTO RETAINED_IDS SELECT ID FROM REFRESH_SOURCE_ROW WHERE ID < 10");
            try (var a = alone ? null : factory(Map.of(ACTION, "create", P_CREATE, first, LOAD, load));
                 var b = factory(Map.of(ACTION, "none", P_CREATE, second, LOAD, load))) {
                if (a != null) {
                    a.createEntityManager().close();
                }
                b.createEntityManager().close();
                assertEquals(2, sql.executeUpdate("INSERT INTO REFRESH_SOURCE_ROW VALUES (1), (99)"));
                b.refreshMetadata(Map.of(ACTION, "create"));
                b.createEntityManager().close();
                if (alone) {
                    assertOnlyRowOne();
                } else {
                    try (var result = sql.executeQuery("SELECT COUNT(*) FROM REFRESH_SOURCE_ROW WHERE ID = 1")) {
                        assertTrue(result.next());
                        assertEquals("Committed ID 1 was deleted", 1, result.getInt(1));
                    }
                }
            }
        }
    }

    @Test
    public void eclipseLinkWriter() throws Exception {
        var path = folder.newFile("ddl.sql").toPath();
        try (var writer = Files.newBufferedWriter(path);
             var a = factory(Map.of(ACTION, "drop-and-create"));
             var b = factory(Map.of(DDL, PersistenceUnitProperties.CREATE_ONLY,
                     MODE, PersistenceUnitProperties.DDL_SQL_SCRIPT_GENERATION, OUT, writer))) {
            prepare(a, b);
            assertTrue(Files.readString(path).contains("CREATE TABLE"));
            a.refreshMetadata(null);
            b.createEntityManager().close();
        }
    }

    @Test
    public void eclipseLinkFile() throws Exception {
        checkFile(PersistenceUnitProperties.DDL_SQL_SCRIPT_GENERATION);
    }

    @Test
    public void eclipseLinkBoth() throws Exception {
        checkFile(PersistenceUnitProperties.DDL_BOTH_GENERATION);
    }

    private void checkFile(String mode) throws Exception {
        var path = folder.newFile("ddl.sql").toPath();
        try (var a = factory(Map.of(ACTION, "drop-and-create"));
             var b = factory(Map.of(DDL, PersistenceUnitProperties.CREATE_ONLY, MODE, mode, OUT, "ddl.sql",
                     PersistenceUnitProperties.APP_LOCATION, folder.getRoot().getAbsolutePath()))) {
            prepare(a, b);
            String generated = Files.readString(path);
            assertTrue(generated.contains("CREATE TABLE"));
            Files.writeString(path, generated + "-- reviewed\n");
            a.refreshMetadata(null);
            b.createEntityManager().close();
            assertEquals(generated + "-- reviewed\n", Files.readString(path));
        }
    }

    @Test
    public void freshCreateTarget() throws Exception {
        var writer = new java.io.StringWriter();
        try (var a = factory(Map.of(ACTION, "drop-and-create", DROP_TARGET, new java.io.StringWriter()));
             var b = factory(Map.of())) {
            prepare(a, b);
            b.refreshMetadata(Map.of(EXPORT, "create", TARGET, writer));
            b.createEntityManager().close();
            assertTrue("Missing requested create script: " + writer, writer.toString().contains("CREATE TABLE"));
        }
    }

    @Test
    public void freshDropTarget() throws Exception {
        var writer = new java.io.StringWriter();
        try (var a = factory(Map.of(ACTION, "drop-and-create", TARGET, new java.io.StringWriter()));
             var b = factory(Map.of())) {
            prepare(a, b);
            b.refreshMetadata(Map.of(EXPORT, "drop", DROP_TARGET, writer));
            b.createEntityManager().close();
            assertTrue("Missing requested drop script: " + writer, writer.toString().contains("DROP TABLE"));
        }
    }

    private List<WeakReference<StringWriter>> export(EntityManagerFactoryImpl factory, Map<String, Object> action, String... targets) {
        var properties = new HashMap<>(action);
        var writers = new ArrayList<WeakReference<StringWriter>>();
        for (String target : targets) {
            var writer = new StringWriter();
            properties.put(target, writer);
            writers.add(new WeakReference<>(writer));
        }
        factory.refreshMetadata(properties);
        factory.createEntityManager().close();
        for (String target : targets) {
            assertTrue("Nothing written to " + target, properties.get(target).toString().contains(" TABLE "));
        }
        return writers;
    }

    private void assertEarlierWritersAreReleased(Map<String, Object> action, String... targets) throws Exception {
        try (var a = factory(Map.of())) {
            a.createEntityManager().close();
            var writers = new ArrayList<WeakReference<StringWriter>>();
            for (int i = 0; i < 5; i++) {
                writers.addAll(export(a, action, targets));
            }
            // The factory still uses the writers of the last refresh.
            export(a, action, targets);
            for (int i = 0; i < 100 && writers.stream().anyMatch(writer -> writer.get() != null); i++) {
                System.gc();
                Thread.sleep(50);
            }
            assertEquals("Writers still in memory", 0, writers.stream().filter(writer -> writer.get() != null).count());
        }
    }

    @Test
    public void earlierCreateWritersAreReleased() throws Exception {
        assertEarlierWritersAreReleased(Map.of(EXPORT, "create"), TARGET);
    }

    @Test
    public void earlierDropAndCreateWritersAreReleased() throws Exception {
        assertEarlierWritersAreReleased(Map.of(EXPORT, "drop-and-create"), TARGET, DROP_TARGET);
    }

    @Test
    public void earlierEclipseLinkWritersAreReleased() throws Exception {
        assertEarlierWritersAreReleased(Map.of(DDL, PersistenceUnitProperties.CREATE_ONLY,
                MODE, PersistenceUnitProperties.DDL_SQL_SCRIPT_GENERATION), OUT);
    }

    public static class SeedTuner extends org.eclipse.persistence.tools.tuning.StandardTuner {
        @Override
        @SuppressWarnings({"rawtypes", "unchecked"})
        public void tunePreDeploy(Map properties) {
            properties.put(LOAD, new java.io.StringReader("INSERT INTO REFRESH_SOURCE_ROW VALUES (1)\n"));
        }
    }

    @Test
    public void newTunerOnSingleFactory() throws Exception {
        try (var a = factory(Map.of(ACTION, "create"))) {
            a.createEntityManager().close();
            a.refreshMetadata(Map.of(PersistenceUnitProperties.TUNING, SeedTuner.class.getName()));
            a.createEntityManager().close();
            assertOnlyRowOne();
        }
    }

    public static class ScratchTuner extends org.eclipse.persistence.tools.tuning.StandardTuner {
        @Override
        @SuppressWarnings({"rawtypes", "unchecked"})
        public void tunePreDeploy(Map properties) {
            properties.put(PersistenceUnitProperties.SCHEMA_GENERATION_CONNECTION, properties.get("review.connection"));
            properties.put(LOAD, new java.io.StringReader("MERGE INTO REFRESH_SOURCE_ROW VALUES (1)\n"));
        }
    }

    private int tableCount(Connection db) throws SQLException {
        try (var statement = db.createStatement(); var rows = statement.executeQuery(
                "SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_NAME='REFRESH_SOURCE_ROW'")) {
            assertTrue(rows.next());
            return rows.getInt(1);
        }
    }

    @Test
    public void tunerKeepsSchemaCreationOnScratchDatabase() throws Exception {
        try (var scratch = DriverManager.getConnection(url + "-scratch", "sa", "");
             var a = factory(Map.of(ACTION, "create", "review.connection", scratch,
                     PersistenceUnitProperties.TUNING, ScratchTuner.class.getName()))) {
            a.createEntityManager().close();
            assertEquals(1, tableCount(scratch));
            assertEquals(0, tableCount(connection));
            a.refreshMetadata(null);
            a.createEntityManager().close();
            assertEquals(1, tableCount(scratch));
            assertEquals("Table created in unit database", 0, tableCount(connection));
        }
    }

    @Entity(name = "RefreshOutputReviewRow")
    @Table(name = "REFRESH_SOURCE_ROW")
    public static class Row {
        @Id
        public int id;
    }
}
