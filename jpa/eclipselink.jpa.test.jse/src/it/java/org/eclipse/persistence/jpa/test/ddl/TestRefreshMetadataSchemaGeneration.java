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

import java.io.IOException;
import java.io.Reader;
import java.io.StringReader;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.stream.Stream;

import jakarta.persistence.Entity;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Id;
import jakarta.persistence.NamedQuery;
import jakarta.persistence.Persistence;
import jakarta.persistence.PersistenceException;
import jakarta.persistence.PersistenceUnitTransactionType;
import jakarta.persistence.SchemaValidationException;
import jakarta.persistence.Table;

import org.eclipse.persistence.config.PersistenceUnitProperties;
import org.eclipse.persistence.internal.jpa.EntityManagerFactoryDelegate;
import org.eclipse.persistence.internal.jpa.EntityManagerFactoryImpl;
import org.eclipse.persistence.internal.jpa.deployment.SEPersistenceUnitInfo;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.jpa.PersistenceProvider;
import org.eclipse.persistence.jpa.exceptions.EntityManagerSetupException;
import org.eclipse.persistence.jpa.metadata.MetadataSourceAdapter;
import org.eclipse.persistence.logging.SessionLog;
import org.eclipse.persistence.sessions.Session;
import org.eclipse.persistence.sessions.SessionCustomizer;
import org.eclipse.persistence.sessions.SessionEvent;
import org.eclipse.persistence.sessions.SessionEventAdapter;
import org.eclipse.persistence.sessions.coordination.RemoteCommandManager;
import org.eclipse.persistence.tools.tuning.StandardTuner;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/**
 * A version of a persistence unit that a refresh replaced before its first use must not touch the schema any more. The
 * newer version may have stored data already, see issue 3311.
 */
public class TestRefreshMetadataSchemaGeneration {

    private static final Map<String, Object> DROP_AND_CREATE = Map.of(PersistenceUnitProperties.SCHEMA_GENERATION_DATABASE_ACTION,
            PersistenceUnitProperties.SCHEMA_GENERATION_DROP_AND_CREATE_ACTION);

    private static final Map<String, Object> CREATE = Map.of(PersistenceUnitProperties.SCHEMA_GENERATION_DATABASE_ACTION,
            PersistenceUnitProperties.SCHEMA_GENERATION_CREATE_ACTION);

    private static final Map<String, Object> DROP = Map.of(PersistenceUnitProperties.SCHEMA_GENERATION_DATABASE_ACTION,
            PersistenceUnitProperties.SCHEMA_GENERATION_DROP_ACTION);

    private static final Map<String, Object> CREATE_SCRIPT = Map.of(
            PersistenceUnitProperties.SCHEMA_GENERATION_DATABASE_ACTION, PersistenceUnitProperties.SCHEMA_GENERATION_CREATE_ACTION,
            PersistenceUnitProperties.SCHEMA_GENERATION_CREATE_SOURCE, PersistenceUnitProperties.SCHEMA_GENERATION_SCRIPT_SOURCE,
            PersistenceUnitProperties.SCHEMA_GENERATION_CREATE_SCRIPT_SOURCE, new RepeatableScript("CREATE TABLE REFRESHED_ROW (ID INTEGER PRIMARY KEY)"));

    /** Everything that creates the tables in the database. */
    private static final List<Map<String, Object>> CREATING_PROPERTIES = List.of(
            DROP_AND_CREATE,
            CREATE,
            Map.of(PersistenceUnitProperties.SCHEMA_GENERATION_DATABASE_ACTION, PersistenceUnitProperties.CREATE_OR_EXTEND),
            Map.of(PersistenceUnitProperties.DDL_GENERATION, PersistenceUnitProperties.DROP_AND_CREATE),
            Map.of(PersistenceUnitProperties.DDL_GENERATION, PersistenceUnitProperties.CREATE_ONLY),
            Map.of(PersistenceUnitProperties.DDL_GENERATION, PersistenceUnitProperties.CREATE_OR_EXTEND),
            CREATE_SCRIPT);

    private static final Reader HARMLESS_SCRIPT = new RepeatableScript("DELETE FROM REFRESHED_ROW WHERE ID = 99");

    private static final Map<String, Object> DELETING_LOAD_SCRIPT = Map.of(
            PersistenceUnitProperties.SCHEMA_GENERATION_DATABASE_ACTION, PersistenceUnitProperties.SCHEMA_GENERATION_CREATE_ACTION,
            PersistenceUnitProperties.SCHEMA_GENERATION_SQL_LOAD_SCRIPT_SOURCE, new RepeatableScript("DELETE FROM REFRESHED_ROW"));

    private static final Map<String, Object> DELETING_CREATE_SCRIPT = Map.of(
            PersistenceUnitProperties.SCHEMA_GENERATION_DATABASE_ACTION, PersistenceUnitProperties.SCHEMA_GENERATION_CREATE_ACTION,
            PersistenceUnitProperties.SCHEMA_GENERATION_CREATE_SCRIPT_SOURCE, new RepeatableScript("DELETE FROM REFRESHED_ROW"));

    /** The source leaves the script unused. */
    private static final Map<String, Object> CREATE_WITH_UNUSED_SCRIPT = Map.of(
            PersistenceUnitProperties.SCHEMA_GENERATION_DATABASE_ACTION, PersistenceUnitProperties.SCHEMA_GENERATION_CREATE_ACTION,
            PersistenceUnitProperties.SCHEMA_GENERATION_CREATE_SOURCE, PersistenceUnitProperties.SCHEMA_GENERATION_METADATA_SOURCE,
            PersistenceUnitProperties.SCHEMA_GENERATION_CREATE_SCRIPT_SOURCE, HARMLESS_SCRIPT);

    private static final Map<String, Object> NO_SCHEMA_GENERATION = Map.of(
            PersistenceUnitProperties.SCHEMA_GENERATION_DATABASE_ACTION, PersistenceUnitProperties.SCHEMA_GENERATION_NONE_ACTION,
            PersistenceUnitProperties.SCHEMA_GENERATION_SCRIPTS_ACTION, PersistenceUnitProperties.SCHEMA_GENERATION_NONE_ACTION,
            PersistenceUnitProperties.DDL_GENERATION, PersistenceUnitProperties.NONE);

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private final String name = "refresh-metadata-" + UUID.randomUUID();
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
        TestTuner.reset();
        connection.close();
    }

    @Test
    public void oldVersionIsUsedAfterTheNewOne() throws SQLException {
        try (EntityManagerFactoryImpl factory = createLazyFactory(DROP_AND_CREATE)) {
            EntityManagerFactoryDelegate old = factory.unwrap();
            factory.refreshMetadata(null);
            insertRow(factory);
            assertRefused(old);
            assertFalse(old.getSetupImpl().getSession().isConnected());
            assertEquals(1, countRows());
        }
    }

    @Test
    public void oldVersionIsUsedBeforeTheNewOne() throws SQLException {
        try (EntityManagerFactoryImpl factory = createLazyFactory(DROP_AND_CREATE)) {
            EntityManagerFactoryDelegate old = factory.unwrap();
            factory.refreshMetadata(null);
            assertRefused(old);
            assertFalse(old.getSetupImpl().getSession().isConnected());
            insertRow(factory);
            assertEquals(1, countRows());
        }
    }

    @Test
    public void oldVersionWithoutSchemaGenerationWorks() throws SQLException {
        execute("CREATE TABLE REFRESHED_ROW (ID INTEGER PRIMARY KEY)");
        try (EntityManagerFactoryImpl factory = createLazyFactory(Map.of(PersistenceUnitProperties.SCHEMA_GENERATION_DATABASE_ACTION,
                PersistenceUnitProperties.SCHEMA_GENERATION_NONE_ACTION))) {
            EntityManagerFactoryDelegate old = factory.unwrap();
            factory.refreshMetadata(null);
            insertRow(old);
            try (EntityManager em = factory.createEntityManager()) {
                assertEquals(1, em.find(Row.class, 1).id);
            }
        }
    }

    @Test
    public void oldVersionIsUsedByASecondFactory() throws SQLException {
        for (Map<String, Object> properties : CREATING_PROPERTIES) {
            if (properties != CREATE_SCRIPT) {
                execute("DROP TABLE IF EXISTS REFRESHED_ROW");
                secondFactoryKeepsCommittedRow(properties);
            }
        }
    }

    @Test
    public void oldVersionWithACreateScriptFileIsUsedByASecondFactory() throws Exception {
        Path script = folder.newFile("create.sql").toPath();
        Files.writeString(script, "CREATE TABLE REFRESHED_ROW (ID INTEGER PRIMARY KEY)");
        Map<String, Object> properties = new HashMap<>(CREATE_SCRIPT);
        properties.put(PersistenceUnitProperties.SCHEMA_GENERATION_CREATE_SCRIPT_SOURCE, script.toUri().toString());
        secondFactoryKeepsCommittedRow(properties);
    }

    @Test
    public void oldVersionWithThePropertiesOfTheUnitIsUsedByASecondFactory() throws SQLException {
        unit.getProperties().putAll(DROP_AND_CREATE);
        secondFactoryKeepsCommittedRow(Map.of());
    }

    @Test
    public void oldVersionWithABooleanPropertyIsUsedByASecondFactory() throws SQLException {
        Map<String, Object> properties = new HashMap<>(DROP_AND_CREATE);
        properties.put(PersistenceUnitProperties.SCHEMA_GENERATION_CREATE_DATABASE_SCHEMAS, Boolean.FALSE);
        secondFactoryKeepsCommittedRow(properties);
    }

    private void secondFactoryKeepsCommittedRow(Map<String, Object> properties) throws SQLException {
        try (EntityManagerFactoryImpl factory = createLazyFactory(properties);
                EntityManagerFactoryImpl second = createLazyFactory(properties)) {
            factory.createEntityManager().close();
            assertSame(factory.unwrap().getSetupImpl(), second.unwrap().getSetupImpl());
            factory.refreshMetadata(null);
            insertRow(factory);
            // This is the first use of the second factory, and it does not switch to the new version.
            second.runInTransaction(em -> em.persist(new Row(2)));
            assertEquals(2, countRows());
        }
    }

    @Test
    public void refreshingFactoryIsClosedBeforeTheSecondOneIsUsed() throws SQLException {
        try (EntityManagerFactoryImpl second = createLazyFactory(CREATE);
                EntityManagerFactoryImpl third = createLazyFactory(CREATE)) {
            refreshInsertAndClose();
            insertRow(second);
            assertEquals(2, countRows());
            // Both use the same new version.
            third.createEntityManager().close();
            assertSame(second.unwrap().getSetupImpl(), third.unwrap().getSetupImpl());
        }
    }

    @Test
    public void refreshingFactoryIsClosedBeforeTheSecondOneIsRefused() throws SQLException {
        try (EntityManagerFactoryImpl second = createLazyFactory(CREATE)) {
            refreshInsertAndClose();
            assertThrows(PersistenceException.class, second::getMetamodel);
            assertRefused(second.unwrap());
            insertRow(second);
            assertEquals(2, countRows());
            second.getMetamodel();
        }
    }

    @Test
    public void refreshingFactoryIsClosedBeforeTheSecondOneIsRefreshed() throws SQLException {
        try (EntityManagerFactoryImpl second = createLazyFactory(CREATE)) {
            refreshInsertAndClose();
            second.refreshMetadata(null);
            insertRow(second);
            assertEquals(2, countRows());
        }
    }

    @Test
    public void refreshingFactoryIsClosedWhileTheSecondOneIsInUse() throws SQLException {
        try (EntityManagerFactoryImpl second = createLazyFactory(CREATE)) {
            second.createEntityManager().close();
            EntityManagerFactoryDelegate old = second.unwrap();
            refreshInsertAndClose();
            insertRow(second);
            assertSame(old, second.unwrap());
            assertEquals(2, countRows());
        }
    }

    @Test
    public void factoryInUseKeepsItsRowsIfAnotherOneIsRefused() throws SQLException {
        try (EntityManagerFactoryImpl second = createLazyFactory(Map.of());
                EntityManagerFactoryImpl refused = createLazyFactory(CREATE)) {
            refreshInsertAndClose();
            // This has the settings of the closed factory now, and must not drop its tables.
            insertRow(second);
            EntityManagerFactoryDelegate old = second.unwrap();
            refused.createEntityManager().close();
            second.createEntityManager().close();
            assertSame(old, second.unwrap());
            assertEquals(2, countRows());
            // A refresh still replaces the old version.
            refused.refreshMetadata(NO_SCHEMA_GENERATION);
            second.createEntityManager().close();
            assertSame(refused.unwrap().getSetupImpl(), second.unwrap().getSetupImpl());
        }
    }

    @Test
    public void factoryInUseKeepsItsRowsIfTheRefreshingOneIsClosed() throws SQLException {
        try (EntityManagerFactoryImpl factory = createLazyFactory(DROP_AND_CREATE);
                EntityManagerFactoryImpl refused = createLazyFactory(CREATE)) {
            insertRow(factory);
            try (EntityManagerFactoryImpl second = createLazyFactory(Map.of())) {
                second.refreshMetadata(null);
            }
            refused.createEntityManager().close();
            factory.createEntityManager().close();
            assertEquals(1, countRows());
        }
    }

    /** The current version is gone afterwards, only the old one is left. */
    private void refreshInsertAndClose() {
        try (EntityManagerFactoryImpl factory = createLazyFactory(DROP_AND_CREATE)) {
            factory.createEntityManager().close();
            factory.refreshMetadata(NO_SCHEMA_GENERATION);
            factory.runInTransaction(em -> em.persist(new Row(2)));
        }
    }

    @Test
    public void onlyTheSecondFactoryGeneratesTheSchema() throws SQLException {
        onlyTheSecondFactoryGeneratesTheSchema(Map.of());
    }

    @Test
    public void onlyTheSecondFactoryGeneratesTheSchemaInTheDatabase() throws SQLException {
        // These write the script or nothing at all, but create no tables.
        onlyTheSecondFactoryGeneratesTheSchema(Map.of(
                PersistenceUnitProperties.SCHEMA_GENERATION_SCRIPTS_ACTION, PersistenceUnitProperties.SCHEMA_GENERATION_CREATE_ACTION,
                PersistenceUnitProperties.SCHEMA_GENERATION_SCRIPTS_CREATE_TARGET, new StringWriter()));
        onlyTheSecondFactoryGeneratesTheSchema(Map.of(
                PersistenceUnitProperties.DDL_GENERATION, PersistenceUnitProperties.CREATE_ONLY,
                PersistenceUnitProperties.DDL_GENERATION_MODE, PersistenceUnitProperties.NONE));
    }

    @Test
    public void onlyTheSecondFactoryCreatesTheTables() throws SQLException {
        // These change the database or are not valid, but create no tables.
        for (String action : List.of(PersistenceUnitProperties.SCHEMA_GENERATION_DROP_ACTION,
                PersistenceUnitProperties.SCHEMA_GENERATION_POPULATE_ACTION, "unknown")) {
            onlyTheSecondFactoryGeneratesTheSchema(Map.of(PersistenceUnitProperties.SCHEMA_GENERATION_DATABASE_ACTION, action));
        }
        for (String action : List.of(PersistenceUnitProperties.DROP_ONLY, "unknown")) {
            onlyTheSecondFactoryGeneratesTheSchema(Map.of(PersistenceUnitProperties.DDL_GENERATION, action));
        }
        onlyTheSecondFactoryGeneratesTheSchema(Map.of(PersistenceUnitProperties.SCHEMA_GENERATION_SQL_LOAD_SCRIPT_SOURCE,
                new RepeatableScript("CREATE SEQUENCE IF NOT EXISTS OTHER_SEQUENCE")));
    }

    private void onlyTheSecondFactoryGeneratesTheSchema(Map<String, Object> firstProperties) throws SQLException {
        for (Map<String, Object> secondProperties : CREATING_PROPERTIES) {
            execute("DROP TABLE IF EXISTS REFRESHED_ROW");
            try (EntityManagerFactoryImpl factory = createLazyFactory(firstProperties);
                    EntityManagerFactoryImpl second = createLazyFactory(secondProperties)) {
                factory.createEntityManager().close();
                factory.refreshMetadata(NO_SCHEMA_GENERATION);
                // The old version never created the tables, so the second factory must not start without them.
                assertRefused(second.unwrap());
                // This switches to the new version.
                insertRow(second);
                assertEquals(1, countRows());
            }
        }
    }

    @Test
    public void anotherFactoryDropsTheTablesOfTheOldVersion() throws SQLException {
        anotherFactoryDropsTheTablesOfTheOldVersion(() -> createFactory(DROP).close());
    }

    @Test
    public void anotherFactoryFailsAfterDroppingTheTablesOfTheOldVersion() throws SQLException {
        Map<String, Object> properties = new HashMap<>(DROP);
        // The target is missing.
        properties.put(PersistenceUnitProperties.SCHEMA_GENERATION_SCRIPTS_ACTION, PersistenceUnitProperties.SCHEMA_GENERATION_CREATE_ACTION);
        anotherFactoryDropsTheTablesOfTheOldVersion(() -> assertThrows(PersistenceException.class, () -> createFactory(properties)));
    }

    private void anotherFactoryDropsTheTablesOfTheOldVersion(Runnable drop) throws SQLException {
        try (EntityManagerFactoryImpl factory = createLazyFactory(DROP_AND_CREATE);
                EntityManagerFactoryImpl second = createLazyFactory(DROP_AND_CREATE)) {
            factory.createEntityManager().close();
            drop.run();
            factory.refreshMetadata(NO_SCHEMA_GENERATION);
            assertRefused(second.unwrap());
            insertRow(second);
            assertEquals(1, countRows());
        }
    }

    @Test
    public void onlyTheSecondFactoryRunsALoadScript() throws SQLException {
        execute("CREATE TABLE REFRESHED_ROW (ID INTEGER PRIMARY KEY)");
        try (EntityManagerFactoryImpl factory = createLazyFactory(Map.of());
                EntityManagerFactoryImpl second = createLazyFactory(Map.of(PersistenceUnitProperties.SCHEMA_GENERATION_SQL_LOAD_SCRIPT_SOURCE,
                        new RepeatableScript("INSERT INTO REFRESHED_ROW (ID) VALUES (2)")))) {
            factory.createEntityManager().close();
            factory.refreshMetadata(null);
            // The second factory must not start without its data.
            assertRefused(second.unwrap());
            insertRow(second);
            assertEquals(2, countRows());
        }
    }

    @Test
    public void onlyTheSecondFactoryWritesTheScript() {
        execute("CREATE TABLE REFRESHED_ROW (ID INTEGER PRIMARY KEY)");
        StringWriter script = new StringWriter();
        try (EntityManagerFactoryImpl factory = createLazyFactory(Map.of());
                EntityManagerFactoryImpl second = createLazyFactory(Map.of(
                        PersistenceUnitProperties.SCHEMA_GENERATION_SCRIPTS_ACTION, PersistenceUnitProperties.SCHEMA_GENERATION_CREATE_ACTION,
                        PersistenceUnitProperties.SCHEMA_GENERATION_SCRIPTS_CREATE_TARGET, script))) {
            factory.createEntityManager().close();
            factory.refreshMetadata(null);
            assertRefused(second.unwrap());
            second.createEntityManager().close();
            assertTrue(script.toString(), script.toString().contains("REFRESHED_ROW"));
        }
    }

    @Test
    public void secondFactoryWritesTheScriptToTheSameWriter() {
        StringWriter script = new StringWriter();
        Map<String, Object> properties = Map.of(
                PersistenceUnitProperties.SCHEMA_GENERATION_SCRIPTS_ACTION, PersistenceUnitProperties.SCHEMA_GENERATION_CREATE_ACTION,
                PersistenceUnitProperties.SCHEMA_GENERATION_SCRIPTS_CREATE_TARGET, script);
        try (EntityManagerFactoryImpl factory = createLazyFactory(properties);
                EntityManagerFactoryImpl second = createLazyFactory(properties)) {
            factory.createEntityManager().close();
            factory.refreshMetadata(NO_SCHEMA_GENERATION);
            int length = script.getBuffer().length();
            assertRefused(second.unwrap());
            second.createEntityManager().close();
            assertTrue(script.toString(), script.toString().substring(length).contains("REFRESHED_ROW"));
        }
    }

    @Test
    public void secondFactoryWritesTheScriptToAnotherFile() throws IOException {
        Path first = folder.getRoot().toPath().resolve("first.sql");
        Path other = folder.getRoot().toPath().resolve("other.sql");
        try (EntityManagerFactoryImpl factory = createLazyFactory(Map.of(
                        PersistenceUnitProperties.SCHEMA_GENERATION_SCRIPTS_ACTION, PersistenceUnitProperties.SCHEMA_GENERATION_CREATE_ACTION,
                        PersistenceUnitProperties.SCHEMA_GENERATION_SCRIPTS_CREATE_TARGET, first.toString()));
                EntityManagerFactoryImpl second = createLazyFactory(Map.of(
                        PersistenceUnitProperties.SCHEMA_GENERATION_SCRIPTS_ACTION, PersistenceUnitProperties.SCHEMA_GENERATION_CREATE_ACTION,
                        PersistenceUnitProperties.SCHEMA_GENERATION_SCRIPTS_CREATE_TARGET, other.toString()))) {
            factory.createEntityManager().close();
            factory.refreshMetadata(NO_SCHEMA_GENERATION);
            assertRefused(second.unwrap());
            second.createEntityManager().close();
            assertTrue(Files.readString(other).contains("REFRESHED_ROW"));
        }
    }

    @Test
    public void onlyTheSecondFactoryValidatesTheColumnTypes() {
        execute("CREATE TABLE REFRESHED_ROW (ID VARCHAR(10) PRIMARY KEY)");
        try (EntityManagerFactoryImpl factory = createLazyFactory(Map.of(
                        PersistenceUnitProperties.SCHEMA_GENERATION_DATABASE_ACTION, PersistenceUnitProperties.SCHEMA_GENERATION_VERIFY_ACTION));
                EntityManagerFactoryImpl second = createLazyFactory(Map.of(
                        PersistenceUnitProperties.SCHEMA_GENERATION_DATABASE_ACTION, PersistenceUnitProperties.SCHEMA_GENERATION_VERIFY_ACTION,
                        PersistenceUnitProperties.SCHEMA_VALIDATION_MODE, PersistenceUnitProperties.SCHEMA_VALIDATION_MODE_FULL))) {
            factory.createEntityManager().close();
            factory.refreshMetadata(NO_SCHEMA_GENERATION);
            assertRefused(second.unwrap());
            Throwable failure = assertThrows(PersistenceException.class, second::createEntityManager);
            assertTrue(failure.toString(), failure.getCause() instanceof SchemaValidationException);
        }
    }

    @Test
    public void secondFactoryValidatesTheSchemaAndWritesTheScript() {
        try (EntityManagerFactoryImpl factory = createLazyFactory(Map.of());
                EntityManagerFactoryImpl second = createLazyFactory(Map.of(
                        PersistenceUnitProperties.SCHEMA_GENERATION_DATABASE_ACTION, PersistenceUnitProperties.SCHEMA_GENERATION_VALIDATE_ACTION,
                        PersistenceUnitProperties.SCHEMA_GENERATION_SCRIPTS_ACTION, PersistenceUnitProperties.SCHEMA_GENERATION_CREATE_ACTION,
                        PersistenceUnitProperties.SCHEMA_GENERATION_SCRIPTS_CREATE_TARGET, new StringWriter()))) {
            factory.createEntityManager().close();
            factory.refreshMetadata(null);
            // The table is missing, so it must not start without a validation.
            assertRefused(second.unwrap());
            Throwable failure = assertThrows(PersistenceException.class, second::createEntityManager);
            assertTrue(failure.toString(), failure.getCause() instanceof SchemaValidationException);
        }
    }

    @Test
    public void onlyTheSecondFactoryPopulatesTheTables() throws SQLException {
        for (String action : List.of(PersistenceUnitProperties.SCHEMA_GENERATION_POPULATE_ACTION, PersistenceUnitProperties.SCHEMA_GENERATION_VERIFY_ACTION)) {
            execute("DROP TABLE IF EXISTS REFRESHED_ROW");
            execute("CREATE TABLE REFRESHED_ROW (ID INTEGER PRIMARY KEY)");
            try (EntityManagerFactoryImpl factory = createLazyFactory(Map.of(PersistenceUnitProperties.SCHEMA_GENERATION_DATABASE_ACTION, action));
                    EntityManagerFactoryImpl second = createLazyFactory(Map.of(
                            PersistenceUnitProperties.SCHEMA_GENERATION_DATABASE_ACTION, PersistenceUnitProperties.SCHEMA_GENERATION_POPULATE_ACTION,
                            PersistenceUnitProperties.SCHEMA_GENERATION_SQL_LOAD_SCRIPT_SOURCE,
                            new RepeatableScript("INSERT INTO REFRESHED_ROW (ID) VALUES (2)")))) {
                factory.createEntityManager().close();
                factory.refreshMetadata(NO_SCHEMA_GENERATION);
                assertRefused(second.unwrap());
                insertRow(second);
                assertEquals(2, countRows());
            }
        }
    }

    @Test
    public void onlyTheSecondFactoryCreatesTheTablesWithAScript() throws SQLException {
        System.setProperty(PersistenceUnitProperties.JAVASE_DB_INTERACTION, "false");
        try (EntityManagerFactoryImpl factory = createLazyFactory(Map.of(
                        PersistenceUnitProperties.SCHEMA_GENERATION_DATABASE_ACTION, PersistenceUnitProperties.SCHEMA_GENERATION_CREATE_ACTION));
                EntityManagerFactoryImpl second = createLazyFactory(CREATE_SCRIPT)) {
            // This creates no tables from the metadata.
            factory.createEntityManager().close();
            factory.refreshMetadata(NO_SCHEMA_GENERATION);
            assertRefused(second.unwrap());
            insertRow(second);
            assertEquals(1, countRows());
        } finally {
            System.clearProperty(PersistenceUnitProperties.JAVASE_DB_INTERACTION);
        }
    }

    @Test
    public void secondFactoryValidatesTheSchemaOfTheOldVersion() {
        try (EntityManagerFactoryImpl factory = createLazyFactory(Map.of());
                EntityManagerFactoryImpl second = createLazyFactory(Map.of(PersistenceUnitProperties.SCHEMA_GENERATION_DATABASE_ACTION,
                        PersistenceUnitProperties.SCHEMA_GENERATION_VALIDATE_ACTION))) {
            factory.createEntityManager().close();
            factory.refreshMetadata(null);
            // The table is missing.
            Throwable failure = assertThrows(PersistenceException.class, second::getMetamodel);
            assertTrue(failure.toString(), failure.getCause() instanceof SchemaValidationException);
        }
    }

    @Test
    public void secondFactoryConnectsTheOldVersionAfterAFailedLogin() throws SQLException {
        execute("CREATE TABLE REFRESHED_ROW (ID INTEGER PRIMARY KEY)");
        try (EntityManagerFactoryImpl factory = createLazyFactory(Map.of(PersistenceUnitProperties.JDBC_PASSWORD, "wrong"));
                EntityManagerFactoryImpl second = createLazyFactory(DROP_AND_CREATE)) {
            EntityManagerFactoryDelegate old = factory.unwrap();
            assertSame(old.getSetupImpl(), second.unwrap().getSetupImpl());
            factory.refreshMetadata(Map.of(PersistenceUnitProperties.JDBC_PASSWORD, ""));
            insertRow(factory);
            assertThrows(PersistenceException.class, old::getDatabaseSession);
            assertRefused(second.unwrap());
            assertEquals(1, countRows());
        }
    }

    @Test
    public void oldCompositeUnitDoesNotGenerateTheSchemaOfItsMember() throws Exception {
        Map<String, Object> memberProperties = createCompositeUnit();
        execute("CREATE TABLE REFRESHED_ROW (ID INTEGER PRIMARY KEY)");
        try (EntityManagerFactoryImpl factory = createLazyFactory(compositeProperties(memberProperties, DROP_AND_CREATE))) {
            EntityManagerFactoryDelegate old = factory.unwrap();
            factory.refreshMetadata(null);
            insertRow(factory);
            assertRefused(old);
            assertEquals(1, countRows());
        }
    }

    @Test
    public void onlyTheSecondCompositeUnitCreatesTheTablesOfItsMember() throws Exception {
        Map<String, Object> memberProperties = createCompositeUnit();
        try (EntityManagerFactoryImpl factory = createLazyFactory(compositeProperties(memberProperties, DROP));
                EntityManagerFactoryImpl second = createLazyFactory(compositeProperties(memberProperties, DROP_AND_CREATE))) {
            factory.createEntityManager().close();
            factory.refreshMetadata(compositeProperties(memberProperties, NO_SCHEMA_GENERATION));
            assertRefused(second.unwrap());
        }
    }

    @Test
    public void refreshingCompositeUnitIsClosedBeforeTheSecondOneIsUsed() throws Exception {
        Map<String, Object> memberProperties = createCompositeUnit();
        try (EntityManagerFactoryImpl second = createLazyFactory(compositeProperties(memberProperties, CREATE))) {
            try (EntityManagerFactoryImpl factory = createLazyFactory(compositeProperties(memberProperties, DROP_AND_CREATE))) {
                factory.createEntityManager().close();
                factory.refreshMetadata(null);
            }
            assertRefused(second.unwrap());
            second.createEntityManager().close();
        }
    }

    @Test
    public void factoryInUseDoesNotInheritTheSchemaGeneration() throws SQLException {
        for (Map<String, Object> firstProperties : List.of(DROP_AND_CREATE, DROP,
                Map.<String, Object>of(PersistenceUnitProperties.DDL_GENERATION, PersistenceUnitProperties.DROP_AND_CREATE),
                Map.<String, Object>of(PersistenceUnitProperties.DDL_GENERATION, PersistenceUnitProperties.DROP_ONLY))) {
            for (Map<String, Object> secondProperties : List.of(Map.<String, Object>of(), NO_SCHEMA_GENERATION, CREATE)) {
                rowSurvivesTheRefresh(firstProperties, secondProperties, false);
                rowSurvivesTheRefresh(firstProperties, secondProperties, true);
            }
        }
    }

    @Test
    public void factoryInUseDoesNotInheritAScript() throws SQLException {
        Object script = DELETING_CREATE_SCRIPT.get(PersistenceUnitProperties.SCHEMA_GENERATION_CREATE_SCRIPT_SOURCE);
        for (Map<String, Object> firstProperties : List.of(DELETING_LOAD_SCRIPT, DELETING_CREATE_SCRIPT,
                // A load script does not need an action.
                Map.<String, Object>of(PersistenceUnitProperties.SCHEMA_GENERATION_SQL_LOAD_SCRIPT_SOURCE, script),
                Map.<String, Object>of(PersistenceUnitProperties.SCHEMA_GENERATION_DATABASE_ACTION, PersistenceUnitProperties.SCHEMA_GENERATION_POPULATE_ACTION,
                        PersistenceUnitProperties.SCHEMA_GENERATION_SQL_LOAD_SCRIPT_SOURCE, script),
                Map.<String, Object>of(PersistenceUnitProperties.SCHEMA_GENERATION_DATABASE_ACTION, PersistenceUnitProperties.CREATE_OR_EXTEND,
                        PersistenceUnitProperties.SCHEMA_GENERATION_CREATE_SOURCE, PersistenceUnitProperties.SCHEMA_GENERATION_METADATA_THEN_SCRIPT_SOURCE,
                        PersistenceUnitProperties.SCHEMA_GENERATION_CREATE_SCRIPT_SOURCE, script),
                Map.<String, Object>of(PersistenceUnitProperties.SCHEMA_GENERATION_DATABASE_ACTION, PersistenceUnitProperties.SCHEMA_GENERATION_CREATE_ACTION,
                        PersistenceUnitProperties.SCHEMA_GENERATION_CREATE_SOURCE, PersistenceUnitProperties.SCHEMA_GENERATION_SCRIPT_THEN_METADATA_SOURCE,
                        PersistenceUnitProperties.SCHEMA_GENERATION_CREATE_SCRIPT_SOURCE, script),
                // Without a drop script nothing drops the tables, but the create script still runs.
                Map.<String, Object>of(PersistenceUnitProperties.SCHEMA_GENERATION_DATABASE_ACTION, PersistenceUnitProperties.SCHEMA_GENERATION_DROP_AND_CREATE_ACTION,
                        PersistenceUnitProperties.SCHEMA_GENERATION_DROP_SOURCE, PersistenceUnitProperties.SCHEMA_GENERATION_SCRIPT_SOURCE,
                        PersistenceUnitProperties.SCHEMA_GENERATION_CREATE_SCRIPT_SOURCE, script),
                Map.<String, Object>of(PersistenceUnitProperties.SCHEMA_GENERATION_DATABASE_ACTION, PersistenceUnitProperties.SCHEMA_GENERATION_DROP_ACTION,
                        PersistenceUnitProperties.SCHEMA_GENERATION_DROP_SCRIPT_SOURCE, script))) {
            for (Map<String, Object> secondProperties : List.of(Map.<String, Object>of(), CREATE,
                    // The others have a script that never runs.
                    CREATE_WITH_UNUSED_SCRIPT,
                    Map.<String, Object>of(PersistenceUnitProperties.SCHEMA_GENERATION_DATABASE_ACTION, PersistenceUnitProperties.SCHEMA_GENERATION_NONE_ACTION,
                            PersistenceUnitProperties.SCHEMA_GENERATION_SCRIPTS_ACTION, PersistenceUnitProperties.SCHEMA_GENERATION_CREATE_ACTION,
                            PersistenceUnitProperties.SCHEMA_GENERATION_SCRIPTS_CREATE_TARGET, new StringWriter(),
                            PersistenceUnitProperties.SCHEMA_GENERATION_SQL_LOAD_SCRIPT_SOURCE, HARMLESS_SCRIPT),
                    Map.<String, Object>of(PersistenceUnitProperties.DDL_GENERATION, PersistenceUnitProperties.CREATE_ONLY,
                            PersistenceUnitProperties.SCHEMA_GENERATION_SQL_LOAD_SCRIPT_SOURCE, HARMLESS_SCRIPT),
                    Map.<String, Object>of(PersistenceUnitProperties.SCHEMA_GENERATION_DATABASE_ACTION, PersistenceUnitProperties.SCHEMA_GENERATION_NONE_ACTION,
                            PersistenceUnitProperties.SCHEMA_GENERATION_SQL_LOAD_SCRIPT_SOURCE, HARMLESS_SCRIPT))) {
                rowSurvivesTheRefresh(firstProperties, secondProperties, false);
            }
        }
    }

    /** The schema generation of the second factory or its unit could delete the row. */
    @Test
    public void factoryInUseInheritsAScriptInsteadOfDeletingRows() throws SQLException {
        Map<String, Object> firstProperties = Map.of(
                PersistenceUnitProperties.SCHEMA_GENERATION_DATABASE_ACTION, PersistenceUnitProperties.SCHEMA_GENERATION_CREATE_ACTION,
                PersistenceUnitProperties.SCHEMA_GENERATION_SQL_LOAD_SCRIPT_SOURCE, HARMLESS_SCRIPT);
        rowSurvivesTheRefresh(firstProperties, DROP_AND_CREATE, false);
        rowSurvivesTheRefresh(firstProperties, DELETING_LOAD_SCRIPT, false);
        unit.getProperties().putAll(DROP_AND_CREATE);
        rowSurvivesTheRefresh(firstProperties, Map.of(), false);
    }

    /** The inherited properties do not touch the database, so nothing runs again. */
    @Test
    public void factoryInUseDoesNotRepeatItsOwnScript() throws SQLException {
        rowSurvivesTheRefresh(NO_SCHEMA_GENERATION, DELETING_LOAD_SCRIPT, false);
        rowSurvivesTheRefresh(Map.of(PersistenceUnitProperties.DDL_GENERATION, PersistenceUnitProperties.DROP_AND_CREATE,
                PersistenceUnitProperties.DDL_GENERATION_MODE, PersistenceUnitProperties.NONE), DELETING_LOAD_SCRIPT, false);
    }

    /** The inherited properties would not touch the database, those of the second factory or its unit would drop the tables. */
    @Test
    public void factoryInUseInheritsASchemaGenerationWithoutOutput() throws SQLException {
        Map<String, Object> firstProperties = Map.of(PersistenceUnitProperties.DDL_GENERATION, PersistenceUnitProperties.DROP_AND_CREATE,
                PersistenceUnitProperties.DDL_GENERATION_MODE, PersistenceUnitProperties.NONE);
        rowSurvivesTheRefresh(firstProperties, DROP_AND_CREATE, false);
        unit.getProperties().putAll(DROP_AND_CREATE);
        rowSurvivesTheRefresh(firstProperties, Map.of(), false);
    }

    /** The system property turns the drop-and-create off, but not a script. */
    @Test
    public void factoryInUseInheritsASchemaGenerationWithoutDatabaseInteraction() throws SQLException {
        System.setProperty(PersistenceUnitProperties.JAVASE_DB_INTERACTION, "false");
        try {
            for (Map<String, Object> properties : List.of(DROP_AND_CREATE,
                    Map.<String, Object>of(PersistenceUnitProperties.DDL_GENERATION, PersistenceUnitProperties.DROP_AND_CREATE))) {
                rowSurvivesTheRefresh(properties, DELETING_LOAD_SCRIPT, false);
                rowSurvivesTheRefresh(DELETING_LOAD_SCRIPT, properties, false);
            }
        } finally {
            System.clearProperty(PersistenceUnitProperties.JAVASE_DB_INTERACTION);
        }
    }

    /** The row needs the table of the metadata, and the script creates another table than the metadata. */
    @Test
    public void metadataAndScriptAreUsedInTheGivenOrder() throws SQLException {
        createFactory(createProperties(PersistenceUnitProperties.SCHEMA_GENERATION_METADATA_THEN_SCRIPT_SOURCE,
                "INSERT INTO REFRESHED_ROW (ID) VALUES (1)")).close();
        assertEquals(1, countRows());
        execute("DROP TABLE REFRESHED_ROW");
        createFactory(createProperties(PersistenceUnitProperties.SCHEMA_GENERATION_SCRIPT_THEN_METADATA_SOURCE,
                "CREATE TABLE REFRESHED_ROW (ID INTEGER PRIMARY KEY, SCRIPT_ONLY INTEGER)")).close();
        execute("SELECT SCRIPT_ONLY FROM REFRESHED_ROW");
    }

    private static Map<String, Object> createProperties(String source, String script) {
        return Map.of(PersistenceUnitProperties.SCHEMA_GENERATION_DATABASE_ACTION, PersistenceUnitProperties.SCHEMA_GENERATION_CREATE_ACTION,
                PersistenceUnitProperties.SCHEMA_GENERATION_CREATE_SOURCE, source,
                PersistenceUnitProperties.SCHEMA_GENERATION_CREATE_SCRIPT_SOURCE, new StringReader(script));
    }

    /** The mappings can have new tables after a refresh. */
    @Test
    public void factoryInUseCreatesMissingTablesForAnotherOne() throws SQLException {
        for (Map<String, Object> firstProperties : List.of(CREATE,
                Map.<String, Object>of(PersistenceUnitProperties.SCHEMA_GENERATION_DATABASE_ACTION, PersistenceUnitProperties.CREATE_OR_EXTEND),
                Map.<String, Object>of(PersistenceUnitProperties.DDL_GENERATION, PersistenceUnitProperties.CREATE_ONLY),
                Map.<String, Object>of(PersistenceUnitProperties.DDL_GENERATION, PersistenceUnitProperties.CREATE_OR_EXTEND),
                CREATE_WITH_UNUSED_SCRIPT,
                // There is no script to drop the tables.
                Map.<String, Object>of(PersistenceUnitProperties.SCHEMA_GENERATION_DATABASE_ACTION, PersistenceUnitProperties.SCHEMA_GENERATION_DROP_AND_CREATE_ACTION,
                        PersistenceUnitProperties.SCHEMA_GENERATION_DROP_SOURCE, PersistenceUnitProperties.SCHEMA_GENERATION_SCRIPT_SOURCE))) {
            missingTableIsCreated(firstProperties, Map.of());
        }
    }

    /** The second factory does not inherit the schema generation, but has its own. */
    @Test
    public void factoryInUseKeepsItsOwnSchemaGeneration() throws SQLException {
        missingTableIsCreated(DROP_AND_CREATE, CREATE);
        missingTableIsCreated(DROP, DROP_AND_CREATE);
        missingTableIsCreated(Map.of(PersistenceUnitProperties.DDL_GENERATION, PersistenceUnitProperties.DROP_ONLY), DROP_AND_CREATE);
    }

    private void missingTableIsCreated(Map<String, Object> firstProperties, Map<String, Object> secondProperties) throws SQLException {
        try (EntityManagerFactoryImpl factory = createLazyFactory(firstProperties);
                EntityManagerFactoryImpl second = createLazyFactory(secondProperties)) {
            factory.createEntityManager().close();
            second.createEntityManager().close();
            execute("DROP TABLE REFRESHED_ROW");
            factory.refreshMetadata(null);
            insertRow(second);
            assertEquals(1, countRows());
        }
        execute("DROP TABLE REFRESHED_ROW");
    }

    /** The second factory deploys the version in between without the schema generation of the first one. */
    @Test
    public void factoryKeepsItsSchemaGenerationInTheNextRefresh() throws SQLException {
        for (Map<String, Object> properties : List.of(CREATE, DROP_AND_CREATE, DELETING_LOAD_SCRIPT)) {
            try (EntityManagerFactoryImpl factory = createLazyFactory(properties);
                    EntityManagerFactoryImpl second = createLazyFactory(Map.of())) {
                insertRow(factory);
                second.createEntityManager().close();
                factory.refreshMetadata(null);
                second.createEntityManager().close();
                factory.createEntityManager().close();
                execute("DROP TABLE REFRESHED_ROW");
                factory.refreshMetadata(null);
                insertRow(factory);
                assertEquals(1, countRows());
            }
            execute("DROP TABLE REFRESHED_ROW");
        }
    }

    /** The properties of the refresh replace those of the first factory, which would drop the tables. */
    @Test
    public void schemaGenerationOfTheRefreshAppliesToTheNextOne() throws SQLException {
        try (EntityManagerFactoryImpl factory = createLazyFactory(DROP_AND_CREATE);
                EntityManagerFactoryImpl second = createLazyFactory(Map.of())) {
            insertRow(factory);
            second.createEntityManager().close();
            second.refreshMetadata(CREATE);
            second.createEntityManager().close();
            factory.createEntityManager().close();
            execute("DELETE FROM REFRESHED_ROW");
            insertRow(second);
            factory.refreshMetadata(null);
            factory.createEntityManager().close();
            assertEquals(1, countRows());
        }
    }

    private void rowSurvivesTheRefresh(Map<String, Object> firstProperties, Map<String, Object> secondProperties, boolean refreshSecond) throws SQLException {
        try (EntityManagerFactoryImpl factory = createLazyFactory(firstProperties);
                EntityManagerFactoryImpl second = createLazyFactory(secondProperties)) {
            factory.createEntityManager().close();
            second.createEntityManager().close();
            // Not all of the given properties create the table.
            execute("CREATE TABLE IF NOT EXISTS REFRESHED_ROW (ID INTEGER PRIMARY KEY)");
            insertRow(factory);
            EntityManagerFactoryDelegate old = second.unwrap();
            (refreshSecond ? second : factory).refreshMetadata(null);
            try (EntityManager em = second.createEntityManager()) {
                assertNotNull(firstProperties + ", " + secondProperties, em.find(Row.class, 1));
            }
            assertNotSame(old, second.unwrap());
            assertEquals(firstProperties + ", " + secondProperties, 1, countRows());
        }
        execute("DROP TABLE REFRESHED_ROW");
    }

    /** The session has none, so the second factory does not repeat the schema generation of the persistence unit. */
    @Test
    public void factoryInUseDoesNotRepeatTheSchemaGenerationOfTheUnit() throws SQLException {
        unit.getProperties().putAll(DROP_AND_CREATE);
        try (EntityManagerFactoryImpl factory = createLazyFactory(NO_SCHEMA_GENERATION);
                EntityManagerFactoryImpl second = createLazyFactory(Map.of())) {
            factory.createEntityManager().close();
            second.createEntityManager().close();
            insertRow(factory);
            factory.refreshMetadata(null);
            second.createEntityManager().close();
            assertEquals(1, countRows());
        }
    }

    /** Only the first factory knows the right database. */
    @Test
    public void factoryInUseInheritsTheOtherProperties() throws SQLException {
        Map<String, Object> firstProperties = new HashMap<>(DROP_AND_CREATE);
        firstProperties.put(PersistenceUnitProperties.JDBC_URL, url);
        unit.getProperties().put(PersistenceUnitProperties.JDBC_URL, "jdbc:h2:mem:other-" + name);
        rowSurvivesTheRefresh(firstProperties, Map.of(), false);
    }

    @Test
    public void refreshCanAddASchemaGeneration() throws SQLException {
        try (EntityManagerFactoryImpl factory = createLazyFactory(CREATE);
                EntityManagerFactoryImpl second = createLazyFactory(Map.of())) {
            insertRow(factory);
            second.createEntityManager().close();
            second.refreshMetadata(DROP_AND_CREATE);
            second.createEntityManager().close();
            assertEquals(0, countRows());
        }
    }

    /** The second factory has no schema generation that asks for the check, but the session has. */
    @Test
    public void refreshOfAFactoryInUseChecksTheNewVersion() throws SQLException {
        for (Map<String, Object> firstProperties : List.of(DROP_AND_CREATE, DELETING_LOAD_SCRIPT)) {
            for (Map<String, Object> secondProperties : List.of(Map.<String, Object>of(), NO_SCHEMA_GENERATION)) {
                // Schema generation deploys the new version only without the property for a lazy factory.
                try (EntityManagerFactoryImpl factory = createFactory(firstProperties);
                        EntityManagerFactoryImpl second = createFactory(secondProperties)) {
                    second.createEntityManager().close();
                    insertRow(factory);
                    refreshToABrokenVersionIsRefused(second, null);
                    refreshToABrokenVersionIsRefused(second, Map.of(PersistenceUnitProperties.SCHEMA_GENERATION_CREATE_SOURCE,
                            PersistenceUnitProperties.SCHEMA_GENERATION_METADATA_SOURCE));
                    // The next versions are deployed without the schema generation of the first factory, this one by its first use.
                    factory.unwrap().getSetupImpl().triggerMetadataRefresh(null);
                    refreshToABrokenVersionIsRefused(useNewVersion(second), null);
                    second.refreshMetadata(null);
                    refreshToABrokenVersionIsRefused(second, null);
                    factory.createEntityManager().close();
                    second.createEntityManager().close();
                }
                execute("DROP TABLE REFRESHED_ROW");
            }
        }
    }

    /** A load script alone does not ask for the check, but the schema generation of the second factory does. */
    @Test
    public void refreshWithItsOwnSchemaGenerationChecksTheNewVersion() throws SQLException {
        execute("CREATE TABLE REFRESHED_ROW (ID INTEGER PRIMARY KEY)");
        try (EntityManagerFactoryImpl factory = createFactory(Map.of(PersistenceUnitProperties.SCHEMA_GENERATION_SQL_LOAD_SCRIPT_SOURCE,
                DELETING_LOAD_SCRIPT.get(PersistenceUnitProperties.SCHEMA_GENERATION_SQL_LOAD_SCRIPT_SOURCE)))) {
            factory.createEntityManager().close();
            try (EntityManagerFactoryImpl second = createFactory(CREATE)) {
                second.createEntityManager().close();
                insertRow(factory);
                refreshToABrokenVersionIsRefused(second, null);
            }
        }
    }

    /** Without an action, the properties of a refresh do not change that the inherited ones ask for the check. */
    @Test
    public void nextRefreshAfterOneWithPropertiesChecksTheNewVersion() throws SQLException {
        try (EntityManagerFactoryImpl factory = createFactory(DROP_AND_CREATE);
                EntityManagerFactoryImpl second = createFactory(Map.of())) {
            second.createEntityManager().close();
            insertRow(factory);
            second.refreshMetadata(Map.of(PersistenceUnitProperties.SCHEMA_GENERATION_CREATE_SOURCE,
                    PersistenceUnitProperties.SCHEMA_GENERATION_METADATA_SOURCE));
            refreshToABrokenVersionIsRefused(second, null);
        }
    }

    /** The second factory deploys the new version without the load script of the first one. */
    @Test
    public void schemaManagerRunsTheLoadScriptAfterARefresh() throws SQLException {
        Map<String, Object> firstProperties = Map.of(
                PersistenceUnitProperties.SCHEMA_GENERATION_DATABASE_ACTION, PersistenceUnitProperties.SCHEMA_GENERATION_CREATE_ACTION,
                PersistenceUnitProperties.SCHEMA_GENERATION_SQL_LOAD_SCRIPT_SOURCE, new RepeatableScript("INSERT INTO REFRESHED_ROW (ID) VALUES (1)"));
        try (EntityManagerFactoryImpl factory = createFactory(firstProperties);
                EntityManagerFactoryImpl second = createFactory(Map.of())) {
            second.createEntityManager().close();
            second.refreshMetadata(null);
            second.createEntityManager().close();
            factory.createEntityManager().close();
            factory.getSchemaManager().truncate();
            assertEquals(1, countRows());
        }
    }

    /** The action given to the refresh replaces only the action of the first factory, not its load script. */
    @Test
    public void schemaManagerRunsTheLoadScriptAfterARefreshWithAnAction() throws SQLException {
        Map<String, Object> firstProperties = Map.of(
                PersistenceUnitProperties.SCHEMA_GENERATION_DATABASE_ACTION, PersistenceUnitProperties.SCHEMA_GENERATION_CREATE_ACTION,
                PersistenceUnitProperties.SCHEMA_GENERATION_SQL_LOAD_SCRIPT_SOURCE, new RepeatableScript("INSERT INTO REFRESHED_ROW (ID) VALUES (1)"));
        try (EntityManagerFactoryImpl factory = createFactory(firstProperties);
                EntityManagerFactoryImpl second = createFactory(Map.of())) {
            second.createEntityManager().close();
            second.refreshMetadata(CREATE);
            second.createEntityManager().close();
            factory.createEntityManager().close();
            factory.getSchemaManager().truncate();
            assertEquals(1, countRows());
            execute("DELETE FROM REFRESHED_ROW");
            factory.getSchemaManager().populate();
            assertEquals(1, countRows());
        }
    }

    /** The load script of the metadata source replaces the one that the factory was created with. */
    @Test
    public void schemaManagerRunsTheLoadScriptOfTheMetadataSource() throws SQLException {
        String loadScript = PersistenceUnitProperties.SCHEMA_GENERATION_SQL_LOAD_SCRIPT_SOURCE;
        Map<String, Object> properties = new HashMap<>(DROP_AND_CREATE);
        properties.put(loadScript, DELETING_LOAD_SCRIPT.get(loadScript));
        try (EntityManagerFactoryImpl factory = createFactory(properties)) {
            factory.refreshMetadata(metadataSource(Map.of(loadScript, HARMLESS_SCRIPT)));
            insertRow(factory);
            factory.getSchemaManager().populate();
            assertEquals(1, countRows());
            factory.refreshMetadata(metadataSource(Map.of(loadScript, new RepeatableScript("INSERT INTO REFRESHED_ROW (ID) VALUES (1)"))));
            factory.getSchemaManager().truncate();
            assertEquals(1, countRows());
        }
    }

    /** The next refresh replaces the metadata source, but not the drop script that it had returned. */
    @Test
    public void factoryKeepsTheSchemaGenerationOfItsMetadataSource() throws SQLException {
        try (EntityManagerFactoryImpl factory = createLazyFactory(DROP_AND_CREATE)) {
            factory.createEntityManager().close();
            factory.refreshMetadata(metadataSource(Map.of(PersistenceUnitProperties.SCHEMA_GENERATION_DROP_SCRIPT_SOURCE, HARMLESS_SCRIPT)));
            insertRow(factory);
            factory.refreshMetadata(metadataSource(Map.of()));
            factory.createEntityManager().close();
            assertEquals(1, countRows());
        }
    }

    /** Only the first factory gave the metadata source to its refresh. */
    @Test
    public void factoryInUseDoesNotKeepTheSchemaGenerationOfAnInheritedMetadataSource() throws SQLException {
        try (EntityManagerFactoryImpl factory = createLazyFactory(Map.of());
                EntityManagerFactoryImpl second = createLazyFactory(Map.of())) {
            factory.createEntityManager().close();
            second.createEntityManager().close();
            factory.refreshMetadata(metadataSource(DROP_AND_CREATE));
            factory.createEntityManager().close();
            useNewVersion(second);
            insertRow(factory);
            factory.refreshMetadata(metadataSource(Map.of()));
            second.createEntityManager().close();
            assertEquals(1, countRows());
        }
    }

    /** EclipseLink never asks the metadata source of the second factory, so this one does not know its drop script. */
    @Test
    public void factoryWithAnUnusedMetadataSourceInheritsTheDropScript() throws Exception {
        Map<String, Object> script = Map.of(PersistenceUnitProperties.SCHEMA_GENERATION_DROP_SCRIPT_SOURCE, harmlessScriptFile());
        Map<String, Object> firstProperties = new HashMap<>(DROP_AND_CREATE);
        firstProperties.putAll(script);
        Map<String, Object> secondProperties = new HashMap<>(DROP_AND_CREATE);
        secondProperties.putAll(metadataSource(script));
        for (boolean refreshSecond : new boolean[] {false, true}) {
            execute("CREATE TABLE REFRESHED_ROW (ID INTEGER PRIMARY KEY)");
            try (EntityManagerFactoryImpl factory = createLazyFactory(firstProperties);
                    EntityManagerFactoryImpl second = createLazyFactory(secondProperties)) {
                factory.createEntityManager().close();
                second.createEntityManager().close();
                insertRow(factory);
                (refreshSecond ? second : factory).refreshMetadata(null);
                second.createEntityManager().close();
                assertEquals(1, countRows());
            }
            execute("DROP TABLE REFRESHED_ROW");
        }
    }

    /** The metadata source of the first factory returns only the action or only a load script. The second factory uses neither. */
    @Test
    public void factoryInUseDoesNotDeleteRowsForTheMetadataSourceOfAnotherOne() throws Exception {
        Map<String, Object> source = metadataSource(DROP_AND_CREATE);
        Map<String, Object> sourceAndScript = new HashMap<>(source);
        sourceAndScript.put(PersistenceUnitProperties.SCHEMA_GENERATION_DROP_SCRIPT_SOURCE, harmlessScriptFile());
        Path loadScript = folder.newFile("load.sql").toPath();
        Files.writeString(loadScript, "DELETE FROM REFRESHED_ROW");
        Map<String, Object> loadScriptFromSource = new HashMap<>(DROP_AND_CREATE);
        loadScriptFromSource.putAll(metadataSource(Map.of(PersistenceUnitProperties.SCHEMA_GENERATION_SQL_LOAD_SCRIPT_SOURCE,
                loadScript.toUri().toString())));
        for (Map<String, Object> firstProperties : List.of(source, sourceAndScript, loadScriptFromSource)) {
            for (boolean refreshSecond : new boolean[] {false, true}) {
                execute("CREATE TABLE REFRESHED_ROW (ID INTEGER PRIMARY KEY)");
                try (EntityManagerFactoryImpl factory = createLazyFactory(firstProperties);
                        EntityManagerFactoryImpl second = createLazyFactory(Map.of())) {
                    factory.createEntityManager().close();
                    second.createEntityManager().close();
                    insertRow(factory);
                    (refreshSecond ? second : factory).refreshMetadata(null);
                    second.createEntityManager().close();
                    assertEquals(1, countRows());
                }
                execute("DROP TABLE REFRESHED_ROW");
            }
        }
    }

    /** The second factory does not inherit drop-and-create, but uses its own source, and the one of the first factory if it only creates. */
    @Test
    public void factoryInUseCreatesAMissingTableForAMetadataSource() throws SQLException {
        for (boolean refreshSecond : new boolean[] {false, true}) {
            try (EntityManagerFactoryImpl factory = createLazyFactory(DROP_AND_CREATE);
                    EntityManagerFactoryImpl second = createLazyFactory(Map.of())) {
                factory.createEntityManager().close();
                second.createEntityManager().close();
                execute("DROP TABLE REFRESHED_ROW");
                if (refreshSecond) {
                    second.refreshMetadata(metadataSource(DROP_AND_CREATE));
                } else {
                    factory.refreshMetadata(metadataSource(CREATE));
                }
                insertRow(second);
                assertEquals(1, countRows());
            }
            execute("DROP TABLE REFRESHED_ROW");
        }
    }

    /**
     * Two factories use and refresh the unit in all orders. The factory that uses the last version first must keep at
     * least the rows that it keeps if it is alone in the unit.
     */
    @Test
    public void factoryKeepsTheSameRowsAsAlone() throws Exception {
        // Each version searches this folder, so it is much faster without the test classes.
        unit.setPersistenceUnitRootUrl(folder.getRoot().toURI().toURL());
        Map<String, Object> dropScript = Map.of(PersistenceUnitProperties.SCHEMA_GENERATION_DROP_SCRIPT_SOURCE, harmlessScriptFile());
        Map<String, Object> dropAndCreateWithScript = new HashMap<>(DROP_AND_CREATE);
        dropAndCreateWithScript.putAll(dropScript);
        Map<String, Object> dropAndCreateWithSource = new HashMap<>(DROP_AND_CREATE);
        dropAndCreateWithSource.putAll(metadataSource(dropScript));
        Map<String, Map<String, Object>> properties = Map.of("no", Map.of(), "create", CREATE, "drop", DROP_AND_CREATE,
                "dropScript", dropAndCreateWithScript, "dropSource", dropAndCreateWithSource);
        Map<String, Map<String, Object>> refreshes = Map.of("no", Map.of(), "drop", DROP_AND_CREATE,
                "emptySource", metadataSource(Map.of()), "dropSource", metadataSource(dropScript));
        Map<String, Integer> rowsAlone = new HashMap<>();
        for (String a : List.of("no", "create", "drop", "dropSource")) {
            for (String b : List.of("no", "create", "drop", "dropScript")) {
                for (String firstRefresh : List.of("a:no", "a:drop", "a:dropSource", "b:no", "b:drop", "b:dropSource")) {
                    for (String uses : List.of("", "a", "b", "a b", "b a")) {
                        for (String secondRefresh : List.of("a:no", "a:emptySource", "b:no", "b:emptySource")) {
                            String secondFactory = secondRefresh.substring(0, 1);
                            if (!firstRefresh.startsWith(secondFactory) && !uses.contains(secondFactory)) {
                                // The factory would refresh a replaced version.
                                continue;
                            }
                            for (String last : List.of("a", "b")) {
                                List<String> steps = Stream.of("a", "b", firstRefresh, uses, secondRefresh, last)
                                        .flatMap(step -> Stream.of(step.split(" "))).filter(step -> !step.isEmpty()).toList();
                                Map<String, String> factories = Map.of("a", a, "b", b);
                                List<String> stepsAlone = stepsOfOneFactory(steps, last);
                                String keyAlone = factories.get(last) + stepsAlone.toString().replace(last, "x");
                                Integer alone = rowsAlone.get(keyAlone);
                                if (alone == null) {
                                    alone = countRowsAfter(stepsAlone, Map.of(last, properties.get(factories.get(last))), refreshes);
                                    rowsAlone.put(keyAlone, alone);
                                }
                                int rows = countRowsAfter(steps, Map.of("a", properties.get(a), "b", properties.get(b)), refreshes);
                                assertTrue(factories + " " + steps + ": " + rows + " rows, alone " + alone, rows >= alone);
                            }
                        }
                    }
                }
            }
        }
    }

    /** Unlike a reader, all versions can read the file. */
    private String harmlessScriptFile() throws IOException {
        Path script = folder.newFile("drop.sql").toPath();
        Files.writeString(script, "DELETE FROM REFRESHED_ROW WHERE ID = 99");
        return script.toUri().toString();
    }

    /** A refresh of the other factory becomes one without properties when this factory uses the unit again. */
    private static List<String> stepsOfOneFactory(List<String> steps, String factory) {
        List<String> ownSteps = new ArrayList<>();
        boolean refreshedByOther = false;
        for (String step : steps) {
            if (!step.startsWith(factory)) {
                refreshedByOther |= step.contains(":");
            } else {
                if (refreshedByOther && !step.contains(":")) {
                    ownSteps.add(factory + ":no");
                }
                refreshedByOther = false;
                ownSteps.add(step);
            }
        }
        return ownSteps;
    }

    /** A step is a use such as "a", or a refresh such as "a:drop". Return the rows after the last one, before it are two. */
    private int countRowsAfter(List<String> steps, Map<String, Map<String, Object>> properties, Map<String, Map<String, Object>> refreshes) throws SQLException {
        execute("CREATE TABLE REFRESHED_ROW (ID INTEGER PRIMARY KEY)");
        Map<String, EntityManagerFactoryImpl> factories = new TreeMap<>();
        for (String factory : new TreeSet<>(properties.keySet())) {
            factories.put(factory, createLazyFactory(properties.get(factory)));
        }
        try {
            for (String step : steps.subList(0, steps.size() - 1)) {
                EntityManagerFactoryImpl factory = factories.get(step.substring(0, 1));
                if (step.contains(":")) {
                    factory.refreshMetadata(refreshes.get(step.substring(2)));
                } else {
                    factory.createEntityManager().close();
                }
            }
            execute("DELETE FROM REFRESHED_ROW");
            execute("INSERT INTO REFRESHED_ROW (ID) VALUES (1), (99)");
            factories.get(steps.get(steps.size() - 1)).createEntityManager().close();
            return countRows();
        } finally {
            factories.values().forEach(EntityManagerFactoryImpl::close);
            execute("DROP TABLE REFRESHED_ROW");
        }
    }

    /** The metadata source or the refresh supplies the drop script only as a default, which the map itself does not contain. */
    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    public void factoryKeepsTheDefaultsOfItsProperties() throws Exception {
        Properties defaults = new Properties();
        defaults.setProperty(PersistenceUnitProperties.SCHEMA_GENERATION_DROP_SCRIPT_SOURCE, harmlessScriptFile());
        Properties properties = new Properties(defaults);
        properties.putAll(DROP_AND_CREATE);
        Map<String, Object> dropScript = (Map) properties;
        for (Map<String, Object> refreshProperties : List.of(metadataSource(dropScript), dropScript)) {
            try (EntityManagerFactoryImpl factory = createLazyFactory(DROP_AND_CREATE);
                    EntityManagerFactoryImpl second = createLazyFactory(Map.of())) {
                factory.createEntityManager().close();
                second.createEntityManager().close();
                factory.refreshMetadata(refreshProperties);
                second.createEntityManager().close();
                insertRow(factory);
                factory.refreshMetadata(null);
                factory.createEntityManager().close();
                assertEquals(1, countRows());
            }
            execute("DROP TABLE REFRESHED_ROW");
        }
    }

    private static Map<String, Object> metadataSource(Map<String, Object> overrides) {
        return Map.of(PersistenceUnitProperties.METADATA_SOURCE, new MetadataSourceAdapter() {
            @Override
            public Map<String, Object> getPropertyOverrides(Map<String, Object> properties, ClassLoader classLoader, SessionLog log) {
                return overrides;
            }
        });
    }

    /** The second factory has inherited an unused script. The action given to its refresh must not run it. */
    @Test
    public void refreshWithAnActionDoesNotRunAnInheritedScript() throws SQLException {
        Map<String, Object> firstProperties = new HashMap<>(DELETING_LOAD_SCRIPT);
        firstProperties.putAll(NO_SCHEMA_GENERATION);
        firstProperties.remove(PersistenceUnitProperties.DDL_GENERATION);
        for (boolean skipVersion : new boolean[] {false, true}) {
            execute("CREATE TABLE REFRESHED_ROW (ID INTEGER PRIMARY KEY)");
            try (EntityManagerFactoryImpl factory = createLazyFactory(firstProperties);
                    EntityManagerFactoryImpl second = createLazyFactory(Map.of())) {
                insertRow(factory);
                second.createEntityManager().close();
                factory.refreshMetadata(null);
                useNewVersion(second);
                if (skipVersion) {
                    second.refreshMetadata(null);
                }
                second.refreshMetadata(CREATE);
                second.createEntityManager().close();
                assertEquals(1, countRows());
            }
            execute("DROP TABLE REFRESHED_ROW");
        }
    }

    /** The second factory uses a version without schema generation in between. */
    @Test
    public void factoryKeepsItsOwnSchemaGenerationAfterInheritingNone() throws SQLException {
        try (EntityManagerFactoryImpl factory = createLazyFactory(Map.of());
                EntityManagerFactoryImpl second = createLazyFactory(CREATE)) {
            factory.createEntityManager().close();
            second.createEntityManager().close();
            second.refreshMetadata(null);
            try (EntityManagerFactoryImpl third = createLazyFactory(DROP_AND_CREATE)) {
                third.createEntityManager().close();
                second.createEntityManager().close();
                execute("DROP TABLE REFRESHED_ROW");
                second.refreshMetadata(null);
                insertRow(second);
                assertEquals(1, countRows());
            }
        }
    }

    /** The properties of a refresh stay those of the factory, also after it has used a version without schema generation. */
    @Test
    public void factoryKeepsTheSchemaGenerationOfARefreshAfterInheritingNone() throws SQLException {
        try (EntityManagerFactoryImpl factory = createLazyFactory(Map.of());
                EntityManagerFactoryImpl second = createLazyFactory(Map.of())) {
            factory.createEntityManager().close();
            second.createEntityManager().close();
            second.refreshMetadata(CREATE);
            second.createEntityManager().close();
            useNewVersion(factory).refreshMetadata(NO_SCHEMA_GENERATION);
            factory.createEntityManager().close();
            useNewVersion(second).refreshMetadata(null);
            try (EntityManagerFactoryImpl third = createLazyFactory(DROP_AND_CREATE)) {
                third.createEntityManager().close();
                second.createEntityManager().close();
                execute("DROP TABLE REFRESHED_ROW");
                second.refreshMetadata(null);
                insertRow(second);
                assertEquals(1, countRows());
            }
        }
    }

    /** The version of the second factory is refused, and the next one is closed, so it creates one itself. */
    @Test
    public void factoryKeepsItsOwnSchemaGenerationAfterARefusal() throws SQLException {
        Map<String, Object> firstProperties = Map.of(
                PersistenceUnitProperties.SCHEMA_GENERATION_DATABASE_ACTION, PersistenceUnitProperties.SCHEMA_GENERATION_CREATE_ACTION,
                PersistenceUnitProperties.SCHEMA_GENERATION_CREATE_SOURCE, PersistenceUnitProperties.SCHEMA_GENERATION_METADATA_SOURCE,
                PersistenceUnitProperties.SCHEMA_GENERATION_CREATE_SCRIPT_SOURCE, new RepeatableScript("DELETE FROM REFRESHED_ROW"));
        try (EntityManagerFactoryImpl factory = createLazyFactory(firstProperties);
                EntityManagerFactoryImpl second = createLazyFactory(Map.of())) {
            factory.createEntityManager().close();
            second.createEntityManager().close();
            second.refreshMetadata(null);
            EntityManagerFactoryDelegate old = second.unwrap();
            try (EntityManagerFactoryImpl third = createLazyFactory(Map.of())) {
                third.refreshMetadata(null);
                third.createEntityManager().close();
            }
            insertRow(second);
            assertNotSame(old, second.unwrap());
            second.refreshMetadata(Map.of(PersistenceUnitProperties.SCHEMA_GENERATION_CREATE_SOURCE,
                    PersistenceUnitProperties.SCHEMA_GENERATION_SCRIPT_SOURCE));
            second.createEntityManager().close();
            assertEquals(1, countRows());
        }
    }

    /** With this action, the inherited schema generation keeps the rows, so the second factory does not need its own one. */
    @Test
    public void refreshWithAnActionDoesNotRepeatTheOwnSchemaGeneration() throws SQLException {
        for (Map<String, Object> secondProperties : List.of(DELETING_LOAD_SCRIPT,
                Map.<String, Object>of(PersistenceUnitProperties.DDL_GENERATION, PersistenceUnitProperties.DROP_AND_CREATE))) {
            try (EntityManagerFactoryImpl factory = createFactory(DROP_AND_CREATE);
                    EntityManagerFactoryImpl second = createFactory(secondProperties)) {
                second.createEntityManager().close();
                insertRow(factory);
                second.refreshMetadata(CREATE);
                second.createEntityManager().close();
                assertEquals(1, countRows());
            }
            execute("DROP TABLE REFRESHED_ROW");
        }
    }

    /** A refresh without schema generation does not deploy the new version. */
    @Test
    public void refreshWithoutAnActionIsNotDeployedAtOnce() {
        try (EntityManagerFactoryImpl factory = createFactory(DROP_AND_CREATE);
                EntityManagerFactoryImpl second = createFactory(Map.of())) {
            second.createEntityManager().close();
            second.refreshMetadata(null);
            assertTrue(second.unwrap().getSetupImpl().isDeployed());
            second.refreshMetadata(NO_SCHEMA_GENERATION);
            assertFalse(second.unwrap().getSetupImpl().isDeployed());
        }
    }

    private static EntityManagerFactoryImpl useNewVersion(EntityManagerFactoryImpl factory) {
        EntityManagerFactoryDelegate old = factory.unwrap();
        factory.createEntityManager().close();
        assertNotSame(old, factory.unwrap());
        return factory;
    }

    private void refreshToABrokenVersionIsRefused(EntityManagerFactoryImpl factory, Map<String, Object> properties) throws SQLException {
        EntityManagerFactoryDelegate old = factory.unwrap();
        unit.setManagedClassNames(List.of(Row.class.getName(), BrokenRow.class.getName()));
        try {
            assertThrows(PersistenceException.class, () -> factory.refreshMetadata(properties));
        } finally {
            unit.setManagedClassNames(List.of(Row.class.getName()));
        }
        assertSame(old, factory.unwrap());
        try (EntityManager em = factory.createEntityManager()) {
            assertNotNull(em.find(Row.class, 1));
        }
    }

    @Test
    public void refreshOfAFactoryInUseIsSentToOtherServers() {
        AtomicInteger sentCommands = new AtomicInteger();
        SessionCustomizer customizer = session -> ((AbstractSession) session).setCommandManager(new RemoteCommandManager((AbstractSession) session) {
            @Override
            public void propagateCommand(Object command) {
                sentCommands.incrementAndGet();
            }

            @Override
            public void initialize() {
                // There is no other server.
            }

            @Override
            public void shutdown() {
                // It has no connections.
            }
        });
        Map<String, Object> firstProperties = new HashMap<>(DROP_AND_CREATE);
        firstProperties.put(PersistenceUnitProperties.SESSION_CUSTOMIZER, customizer);
        try (EntityManagerFactoryImpl factory = createFactory(firstProperties);
                EntityManagerFactoryImpl second = createFactory(Map.of())) {
            factory.createEntityManager().close();
            second.createEntityManager().close();
            second.refreshMetadata(null);
            assertEquals(1, sentCommands.get());
        }
    }

    private Map<String, Object> compositeProperties(Map<String, Object> memberProperties, Map<String, Object> schemaProperties) {
        Map<String, Object> properties = new HashMap<>(memberProperties);
        properties.putAll(schemaProperties);
        return Map.of(PersistenceUnitProperties.COMPOSITE_UNIT_PROPERTIES, Map.of(name + "-member", properties));
    }

    /** Turns the unit into a composite one with a single member, and returns the properties of that member. */
    private Map<String, Object> createCompositeUnit() throws IOException {
        Path members = folder.newFile("members.jar").toPath();
        try (JarOutputStream jar = new JarOutputStream(Files.newOutputStream(members))) {
            jar.putNextEntry(new JarEntry("META-INF/persistence.xml"));
            jar.write("""
                    <persistence xmlns="https://jakarta.ee/xml/ns/persistence"
                            xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
                            xsi:schemaLocation="https://jakarta.ee/xml/ns/persistence https://jakarta.ee/xml/ns/persistence/persistence_4_0.xsd"
                            version="4.0">
                        <persistence-unit name="%s-member" transaction-type="RESOURCE_LOCAL">
                            <provider>%s</provider>
                            <class>%s</class>
                            <exclude-unlisted-classes>true</exclude-unlisted-classes>
                            <validation-mode>NONE</validation-mode>
                            <properties>
                                <property name="eclipselink.composite-unit.member" value="true"/>
                            </properties>
                        </persistence-unit>
                    </persistence>
                    """.formatted(name, PersistenceProvider.class.getName(), Row.class.getName()).getBytes(StandardCharsets.UTF_8));
        }
        unit.setManagedClassNames(List.of());
        unit.setJarFileUrls(List.of(members.toUri().toURL()));
        unit.getProperties().put(PersistenceUnitProperties.COMPOSITE_UNIT, "true");
        Map<String, Object> memberProperties = new HashMap<>();
        for (String property : List.of(PersistenceUnitProperties.JDBC_DRIVER, PersistenceUnitProperties.JDBC_URL,
                PersistenceUnitProperties.JDBC_USER, PersistenceUnitProperties.JDBC_PASSWORD)) {
            memberProperties.put(property, unit.getProperties().remove(property));
        }
        return memberProperties;
    }

    @Test
    public void oldVersionCanValidateTheSchema() {
        execute("CREATE TABLE REFRESHED_ROW (ID INTEGER PRIMARY KEY)");
        try (EntityManagerFactoryImpl factory = createLazyFactory(Map.of(PersistenceUnitProperties.SCHEMA_GENERATION_DATABASE_ACTION,
                PersistenceUnitProperties.SCHEMA_GENERATION_VALIDATE_ACTION))) {
            EntityManagerFactoryDelegate old = factory.unwrap();
            factory.refreshMetadata(null);
            old.createEntityManager().close();
            old.close();
        }
    }

    @Test
    public void oldVersionDoesNotRunALoadScriptWhileTheNewOneIsDeployed() throws SQLException {
        // A load script runs without a database action, too.
        try (EntityManagerFactoryImpl factory = createLazyFactory(Map.of(
                PersistenceUnitProperties.SCHEMA_GENERATION_SQL_LOAD_SCRIPT_SOURCE, new RepeatableScript("DELETE FROM REFRESHED_ROW")))) {
            execute("CREATE TABLE REFRESHED_ROW (ID INTEGER PRIMARY KEY)");
            EntityManagerFactoryDelegate old = factory.unwrap();
            TestTuner.afterSchemaGeneration = () -> {
                execute("INSERT INTO REFRESHED_ROW VALUES (1)");
                assertRefused(old);
            };
            refresh(factory, Map.of());
            assertEquals(1, countRows());
        }
    }

    @Test
    public void oldVersionDoesNotWriteScripts() throws IOException {
        Path create = folder.getRoot().toPath().resolve("create.sql");
        Path drop = folder.getRoot().toPath().resolve("drop.sql");
        try (EntityManagerFactoryImpl factory = createLazyFactory(Map.of(
                PersistenceUnitProperties.DDL_GENERATION, PersistenceUnitProperties.DROP_AND_CREATE,
                PersistenceUnitProperties.DDL_GENERATION_MODE, PersistenceUnitProperties.DDL_SQL_SCRIPT_GENERATION,
                PersistenceUnitProperties.APP_LOCATION, folder.getRoot().getPath(),
                PersistenceUnitProperties.CREATE_JDBC_DDL_FILE, "create.sql",
                PersistenceUnitProperties.DROP_JDBC_DDL_FILE, "drop.sql"))) {
            EntityManagerFactoryDelegate old = factory.unwrap();
            factory.refreshMetadata(null);
            factory.getDatabaseSession();
            Files.delete(create);
            Files.delete(drop);
            assertRefused(old);
            assertFalse(Files.exists(create));
            assertFalse(Files.exists(drop));
        }
    }

    @Test
    public void metadataExpiresWhileTheOldVersionIsDeployed() throws Exception {
        try (EntityManagerFactoryImpl factory = createLazyFactory(Map.of(
                PersistenceUnitProperties.TUNING, TestTuner.class.getName(),
                PersistenceUnitProperties.SCHEMA_GENERATION_DATABASE_ACTION, PersistenceUnitProperties.SCHEMA_GENERATION_CREATE_ACTION))) {
            EntityManagerFactoryDelegate old = factory.unwrap();
            TestTuner.afterSchemaGeneration = () -> {
                TestTuner.reset();
                factory.refreshMetadata(null);
                CompletableFuture<?> firstUse = CompletableFuture.runAsync(() -> insertRow(factory));
                // The old version must not hold a lock that the new one needs.
                factory.getMetamodel();
                firstUse.orTimeout(30, TimeUnit.SECONDS).join();
            };
            CompletableFuture.runAsync(old::getDatabaseSession).get(60, TimeUnit.SECONDS);
            assertEquals(1, countRows());
            old.close();
        }
    }

    // The timeout also covers the close of the factory, which could wait for the same locks.
    @Test(timeout = 60_000)
    public void newVersionIsUsedWhileTheOldOneGeneratesTheSchema() throws Exception {
        AtomicReference<Runnable> duringDrop = new AtomicReference<>();
        SessionCustomizer customizer = session -> session.getEventManager().addListener(new SessionEventAdapter() {
            @Override
            public void preExecuteCall(SessionEvent event) {
                if (event.getCall().toString().contains("DROP TABLE REFRESHED_ROW")) {
                    Runnable action = duringDrop.getAndSet(null);
                    if (action != null) {
                        action.run();
                    }
                }
            }
        });
        Map<String, Object> properties = new HashMap<>(DROP_AND_CREATE);
        properties.put(PersistenceUnitProperties.SESSION_CUSTOMIZER, customizer);
        try (EntityManagerFactoryImpl factory = createLazyFactory(properties)) {
            EntityManagerFactoryDelegate old = factory.unwrap();
            AtomicReference<FutureTask<?>> firstUse = new AtomicReference<>();
            duringDrop.set(() -> {
                factory.refreshMetadata(Map.of(PersistenceUnitProperties.DEPLOY_ON_STARTUP, "false",
                        PersistenceUnitProperties.SCHEMA_GENERATION_DATABASE_ACTION, PersistenceUnitProperties.SCHEMA_GENERATION_NONE_ACTION));
                firstUse.set(new FutureTask<>(factory::getMetamodel));
                Thread thread = new Thread(firstUse.get());
                thread.setDaemon(true);
                thread.start();
                // Wait until the other thread is done or needs a lock of this one.
                while (thread.isAlive() && thread.getState() != Thread.State.BLOCKED) {
                    Thread.onSpinWait();
                }
                factory.getMetamodel();
            });
            CompletableFuture.runAsync(old::getDatabaseSession).get(30, TimeUnit.SECONDS);
            firstUse.get().get(30, TimeUnit.SECONDS);
            old.close();
        }
    }

    @Test
    public void existingSiblingCommitsBeforeTheRefreshFails() throws SQLException {
        try (EntityManagerFactoryImpl sibling = createLazyFactory(DROP_AND_CREATE)) {
            committedRowSurvivesFailedRefresh(() -> insertRow(sibling));
        }
    }

    @Test
    public void newSiblingCommitsAndClosesBeforeTheRefreshFails() throws SQLException {
        committedRowSurvivesFailedRefresh(() -> {
            try (EntityManagerFactoryImpl sibling = createLazyFactory(DROP_AND_CREATE)) {
                insertRow(sibling);
            }
        });
    }

    private void committedRowSurvivesFailedRefresh(Runnable insert) throws SQLException {
        try (EntityManagerFactoryImpl factory = createLazyFactory(DROP_AND_CREATE)) {
            failRefresh(factory, insert);
            assertRefused(factory.unwrap());
            assertEquals(1, countRows());
        }
    }

    @Test
    public void schemaIsCreatedAfterAFailedRefresh() throws SQLException {
        try (EntityManagerFactoryImpl factory = createLazyFactory(Map.of())) {
            factory.createEntityManager().close();
            // The new version is deployed, but its factory can't be used.
            assertThrows(IllegalArgumentException.class, () -> factory.refreshMetadata(Map.of(
                    PersistenceUnitProperties.DEPLOY_ON_STARTUP, "true",
                    PersistenceUnitProperties.PERSISTENCE_CONTEXT_FLUSH_MODE, "invalid")));
            createFactory(Map.of(
                    PersistenceUnitProperties.SCHEMA_GENERATION_DATABASE_ACTION, PersistenceUnitProperties.SCHEMA_GENERATION_CREATE_ACTION,
            PersistenceUnitProperties.SCHEMA_GENERATION_CREATE_SOURCE, PersistenceUnitProperties.SCHEMA_GENERATION_SCRIPT_SOURCE,
            PersistenceUnitProperties.SCHEMA_GENERATION_CREATE_SCRIPT_SOURCE, new RepeatableScript("CREATE TABLE REFRESHED_ROW (ID INTEGER PRIMARY KEY)"))).close();
            insertRow(factory);
            assertEquals(1, countRows());
        }
    }

    @Test
    public void unusedFactoryAllowsSchemaGenerationAfterAFailedRefresh() throws SQLException {
        try (EntityManagerFactoryImpl factory = createLazyFactory(Map.of())) {
            failRefresh(factory, () -> { });
            factory.createEntityManager().close();
            createFactory(DROP_AND_CREATE).close();
            insertRow(factory);
            assertEquals(1, countRows());
        }
    }

    @Test
    public void schemaIsDroppedAfterAFailedRefresh() throws SQLException {
        execute("CREATE TABLE REFRESHED_ROW (ID INTEGER PRIMARY KEY)");
        try (EntityManagerFactoryImpl factory = createLazyFactory(Map.of())) {
            factory.createEntityManager().close();
            AtomicReference<EntityManagerFactoryImpl> sibling = new AtomicReference<>();
            failRefresh(factory, () -> sibling.set(createLazyFactory(Map.of())));
            sibling.get().close();
            createFactory(Map.of(PersistenceUnitProperties.SCHEMA_GENERATION_DATABASE_ACTION,
                    PersistenceUnitProperties.SCHEMA_GENERATION_DROP_ACTION)).close();
            assertThrows(SQLException.class, this::countRows);
        }
    }

    private static void assertRefused(EntityManagerFactoryDelegate old) {
        Throwable failure = assertThrows(PersistenceException.class, old::getDatabaseSession);
        while (failure.getCause() != null) {
            failure = failure.getCause();
        }
        assertTrue(failure.toString(), failure instanceof EntityManagerSetupException);
        assertEquals(EntityManagerSetupException.ATTEMPTED_REDEPLOY_WITHOUT_CLOSE, ((EntityManagerSetupException) failure).getErrorCode());
    }

    /** Fails the refresh after the given action, which runs in another thread while the new version is deployed. */
    private static void failRefresh(EntityManagerFactoryImpl factory, Runnable beforeFailure) {
        EntityManagerFactoryDelegate old = factory.unwrap();
        TestTuner.afterSchemaGeneration = () -> {
            // The tuner belongs to the refreshed factory only.
            TestTuner.reset();
            CompletableFuture.runAsync(beforeFailure).orTimeout(30, TimeUnit.SECONDS).join();
            throw new IllegalStateException("expected");
        };
        Throwable failure = assertThrows(PersistenceException.class, () -> refresh(factory, Map.of()));
        while (failure.getCause() != null) {
            failure = failure.getCause();
        }
        assertEquals("expected", failure.getMessage());
        assertSame(old, factory.unwrap());
    }

    private static void refresh(EntityManagerFactoryImpl factory, Map<String, Object> properties) {
        Map<String, Object> refreshProperties = new HashMap<>(properties);
        refreshProperties.put(PersistenceUnitProperties.DEPLOY_ON_STARTUP, "true");
        refreshProperties.put(PersistenceUnitProperties.TUNING, TestTuner.class.getName());
        factory.refreshMetadata(refreshProperties);
    }

    private static void insertRow(EntityManagerFactory factory) {
        // Unlike runInTransaction, this switches an open factory to the new version.
        try (EntityManager em = factory.createEntityManager()) {
            em.getTransaction().begin();
            em.persist(new Row(1));
            em.getTransaction().commit();
        }
    }

    private int countRows() throws SQLException {
        try (Statement statement = connection.createStatement();
                ResultSet rows = statement.executeQuery("SELECT COUNT(*) FROM REFRESHED_ROW")) {
            assertTrue(rows.next());
            return rows.getInt(1);
        }
    }

    private void execute(String sql) {
        try (Statement statement = connection.createStatement()) {
            statement.execute(sql);
        } catch (SQLException exception) {
            throw new IllegalStateException(exception);
        }
    }

    /** Schema generation deploys a factory at once, unless this is set. */
    private EntityManagerFactoryImpl createLazyFactory(Map<String, Object> properties) {
        Map<String, Object> lazyProperties = new HashMap<>(properties);
        lazyProperties.put(PersistenceUnitProperties.DEPLOY_ON_STARTUP, "false");
        return createFactory(lazyProperties);
    }

    private EntityManagerFactoryImpl createFactory(Map<String, Object> properties) {
        Map<String, Object> factoryProperties = new HashMap<>(properties);
        factoryProperties.put(PersistenceUnitProperties.ECLIPSELINK_SE_PUINFO, unit);
        return (EntityManagerFactoryImpl) Persistence.createEntityManagerFactory(name, factoryProperties);
    }

    /** Gets called after the schema generation, before the version can be used. */
    public static class TestTuner extends StandardTuner {
        private static volatile Runnable afterSchemaGeneration = () -> { };

        private static void reset() {
            afterSchemaGeneration = () -> { };
        }

        @Override
        public void tunePostDeploy(Session session) {
            afterSchemaGeneration.run();
        }
    }

    /** All versions share the reader, so every thread gets the whole script. */
    private static final class RepeatableScript extends Reader {
        private final ThreadLocal<Reader> script;

        private RepeatableScript(String script) {
            this.script = ThreadLocal.withInitial(() -> new StringReader(script));
        }

        @Override
        public int read(char[] buffer, int offset, int length) throws IOException {
            return script.get().read(buffer, offset, length);
        }

        @Override
        public void close() {
            // Other threads may still read it.
        }
    }

    /** The query of this entity does not compile. */
    @Entity(name = "BrokenRow")
    @NamedQuery(name = "BrokenRow.missing", query = "SELECT r.missing FROM BrokenRow r")
    public static class BrokenRow {
        @Id
        private int id;
    }

    @Entity(name = "RefreshedRow")
    @Table(name = "REFRESHED_ROW")
    public static class Row {
        @Id
        private int id;

        public Row() {
        }

        private Row(int id) {
            this.id = id;
        }
    }
}
