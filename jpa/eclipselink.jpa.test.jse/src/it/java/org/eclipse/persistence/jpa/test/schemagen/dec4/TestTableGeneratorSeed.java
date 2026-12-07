/*
 * Copyright (c) 2026 Oracle and/or its affiliates. All rights reserved.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License v. 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0,
 * or the Eclipse Distribution License v. 1.0 which is available at
 * http://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: EPL-2.0 OR BSD-3-Clause
 */

package org.eclipse.persistence.jpa.test.schemagen.dec4;

import java.io.StringWriter;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;

import jakarta.persistence.Entity;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PersistenceConfiguration;
import jakarta.persistence.PersistenceUnitTransactionType;
import jakarta.persistence.SchemaManagementAction;
import jakarta.persistence.Table;
import jakarta.persistence.TableGenerator;
import jakarta.persistence.ValidationMode;

import org.eclipse.persistence.config.PersistenceUnitProperties;
import org.eclipse.persistence.jpa.JpaEntityManagerFactory;
import org.eclipse.persistence.sequencing.TableSequence;
import org.eclipse.persistence.sessions.SessionCustomizer;
import org.eclipse.persistence.tools.schemaframework.SchemaManager;
import org.eclipse.persistence.tools.schemaframework.TableDefinition;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class TestTableGeneratorSeed {
    private static final String COUNTERS = "TG4_COUNTERS";
    private static final String MIXED_COUNTERS = "TG4_MIX_COUNTERS";
    private static final String UPGRADE_COUNTER = "Tg4_Upgrade_Counter";
    private static final String XML = "META-INF/table-generator-seeds.xml";

    @Test
    public void positiveSeedSurvivesReopenAndResetsAfterDrop() {
        var definition = configuration("generator-schema", Positive.class);
        definition.schemaManagementDatabaseAction(SchemaManagementAction.DROP).exportSchema();
        try (var inspector = configuration("generator-inspector", Positive.class).createEntityManagerFactory()) {
            var schema = new SchemaManager(inspector.unwrap(JpaEntityManagerFactory.class).getServerSession());
            var counters = new TableDefinition();
            counters.setName(COUNTERS);
            for (int generation = 0; generation < 2; generation++) {
                assertFalse(schema.checkTableExists(counters));
                definition.schemaManagementDatabaseAction(SchemaManagementAction.CREATE).exportSchema();
                assertTrue(schema.checkTableExists(counters));
                try (var factory = configuration("generator-allocate", Positive.class).createEntityManagerFactory()) {
                    assertEquals(2L, counter(factory, "TG4_P"));
                    assertEquals(List.of(3L, 4L), persist(factory, new Positive(), new Positive()));
                }
                try (var reopened = configuration("generator-reopen", Positive.class).createEntityManagerFactory()) {
                    new SchemaManager(reopened.unwrap(JpaEntityManagerFactory.class).getServerSession()).createSequences();
                    assertEquals(4L, counter(reopened, "TG4_P"));
                    assertEquals(List.of(5L), persist(reopened, new Positive()));
                }
                definition.schemaManagementDatabaseAction(SchemaManagementAction.DROP).exportSchema();
                assertFalse(schema.checkTableExists(counters));
            }
        } finally {
            definition.schemaManagementDatabaseAction(SchemaManagementAction.DROP).exportSchema();
        }
    }

    @Test
    public void xmlSeedsAndPooledAllocations() {
        var definition = configuration("generator-xml", XmlPositive.class, XmlDefault.class).mappingFile(XML);
        try (var factory = definition.schemaManagementDatabaseAction(SchemaManagementAction.DROP_AND_CREATE)
                .createEntityManagerFactory()) {
            assertEquals(2L, counter(factory, "TG4_XML"));
            assertEquals(0L, counter(factory, "TG4_DEFAULT"));
            assertEquals(List.of(3L, 4L, 5L, 6L), persist(factory,
                    new XmlPositive(), new XmlPositive(), new XmlPositive(), new XmlPositive()));
            assertEquals(8L, counter(factory, "TG4_XML"));
            assertEquals(List.of(1L), persist(factory, new XmlDefault()));
        } finally {
            definition.schemaManagementDatabaseAction(SchemaManagementAction.DROP).exportSchema();
        }
    }

    @Test
    public void intBoundarySeedsGenerateLongIdentifiers() {
        var definition = configuration("generator-boundaries", Maximum.class, Minimum.class);
        try (var factory = definition.schemaManagementDatabaseAction(SchemaManagementAction.DROP_AND_CREATE)
                .createEntityManagerFactory()) {
            assertEquals((long) Integer.MAX_VALUE, counter(factory, "TG4_MAX"));
            assertEquals(List.of(2147483648L, 2147483649L), persist(factory, new Maximum(), new Maximum()));
            assertEquals((long) Integer.MIN_VALUE, counter(factory, "TG4_MIN"));
            assertEquals(List.of(-2147483647L, -2147483646L), persist(factory, new Minimum(), new Minimum()));
            var changedSeed = configuration("generator-new-seed", Minimum.class)
                    .property(PersistenceUnitProperties.SESSION_CUSTOMIZER, (SessionCustomizer) session ->
                            ((TableSequence) session.getPlatform().getSequence("TG4_MIN")).setInitialCounterValue(0));
            try (var reopened = changedSeed.createEntityManagerFactory()) {
                assertEquals(List.of(-2147483645L), persist(reopened, new Minimum()));
            }
        } finally {
            definition.schemaManagementDatabaseAction(SchemaManagementAction.DROP).exportSchema();
        }
    }

    @Test
    public void extendingOrReplacingOneGeneratorPreservesOtherCounters() {
        var definition = configuration("generator-replace", Positive.class);
        try (var factory = definition.schemaManagementDatabaseAction(SchemaManagementAction.DROP_AND_CREATE)
                .createEntityManagerFactory()) {
            factory.runInTransaction(em -> em.createNativeQuery(
                    "INSERT INTO " + COUNTERS + " (GEN_KEY, GEN_VALUE) VALUES ('OTHER_GENERATOR', 73)").executeUpdate());
            assertEquals(List.of(3L), persist(factory, new Positive()));
            var schema = new SchemaManager(factory.unwrap(JpaEntityManagerFactory.class).getServerSession());
            schema.extendDefaultTables(true);
            assertEquals(3L, counter(factory, "TG4_P"));
            assertEquals(73L, counter(factory, "OTHER_GENERATOR"));
            // Replace the mapped sequence row, retaining its existing physical table.
            schema.replaceDefaultTables(true, false, true);
            assertEquals(2L, counter(factory, "TG4_P"));
            assertEquals(73L, counter(factory, "OTHER_GENERATOR"));
        } finally {
            definition.schemaManagementDatabaseAction(SchemaManagementAction.DROP).exportSchema();
        }
    }

    @Test
    public void scriptsSeedEachGeneratorAndDropEachMappedTableOnce() {
        var definition = configuration("generator-script", Positive.class, XmlDefault.class, Qualified.class)
                .mappingFile(XML).property(PersistenceUnitProperties.SESSION_CUSTOMIZER, (SessionCustomizer) session -> {
                    session.getPlatform().getSequence("TG4_P").setQualifier("TG4_FIRST");
                    session.getPlatform().getSequence("TG4_DEFAULT").setQualifier("TG4_FIRST");
                });
        var create = new StringWriter();
        var drop = new StringWriter();
        scripts(definition, create, drop);
        String creation = create.toString().toUpperCase(Locale.ROOT);
        assertTrue(creation, creation.contains("('TG4_P', 2)"));
        assertTrue(creation, creation.contains("('TG4_DEFAULT', 0)"));
        String deletion = drop.toString().toUpperCase(Locale.ROOT);
        assertEquals(deletion, 1L, deletion.lines().filter(line -> line.contains("DROP TABLE TG4_FIRST." + COUNTERS)).count());
        assertEquals(deletion, 1L, deletion.lines().filter(line -> line.contains("DROP TABLE TG4_SCHEMA." + COUNTERS)).count());
    }

    @Test
    public void implicitAndNativeSequenceTablesRetainRowLevelDrop() {
        var definition = configuration("generator-shared-script", Positive.class, ImplicitTable.class);
        definition.property(PersistenceUnitProperties.SESSION_CUSTOMIZER, (SessionCustomizer) session -> {
            // A native TableSequence initial value is the first identifier it assigns.
            var sequence = new TableSequence("TG4_P", 1, 10);
            sequence.setTableName("TG4_SHARED");
            session.getPlatform().addSequence(sequence);
        });
        var create = new StringWriter();
        var drop = new StringWriter();
        scripts(definition, create, drop);
        String creation = create.toString().toUpperCase(Locale.ROOT);
        assertTrue(creation, creation.contains("('TG4_P', 9)"));
        assertTrue(creation, creation.contains("('TG4_GLOBAL', 0)"));
        String deletion = drop.toString().toUpperCase(Locale.ROOT);
        assertTrue(deletion, deletion.lines().anyMatch(line -> line.contains("DELETE FROM TG4_SHARED") && line.contains("'TG4_P'")));
        assertTrue(deletion, deletion.lines().anyMatch(line -> line.contains("DELETE FROM ") && line.contains("'TG4_GLOBAL'")));
        assertFalse(deletion, deletion.contains("DROP TABLE TG4_SHARED"));
    }

    @Test
    public void scriptsRecreateExplicitImplicitAndNativeGeneratorsInSameTable() {
        var create = new StringWriter();
        var drop = new StringWriter();
        scripts(mixedGenerators(MIXED_COUNTERS), create, drop);
        String deletion = drop.toString().toUpperCase(Locale.ROOT);
        assertEquals(deletion, 1L, deletion.lines().filter(line -> line.contains("DROP TABLE " + MIXED_COUNTERS)).count());
        assertFalse(deletion, deletion.contains("DELETE FROM " + MIXED_COUNTERS));

        var definition = mixedGenerators(MIXED_COUNTERS);
        definition.schemaManagementDatabaseAction(SchemaManagementAction.DROP).exportSchema();
        try {
            for (int cycle = 0; cycle < 2; cycle++) {
                try (var factory = mixedGenerators(MIXED_COUNTERS).createEntityManagerFactory()) {
                    executeScript(factory, create);
                    assertEquals(List.of(3L, 4L), persist(factory, new ExplicitRow(), new ExplicitRow()));
                    assertEquals(List.of(5L, 6L), persist(factory, new ImplicitRow(), new ImplicitRow()));
                    assertEquals(List.of(10L, 11L), persist(factory, new NativeRow(), new NativeRow()));
                    executeScript(factory, drop);
                    var table = new TableDefinition();
                    table.setName(MIXED_COUNTERS);
                    assertFalse(new SchemaManager(factory.unwrap(JpaEntityManagerFactory.class).getServerSession()).checkTableExists(table));
                }
            }
        } finally {
            definition.exportSchema();
        }
    }

    @Test
    public void standaloneDropHandlesAlternateTableSpellings() {
        try (var observer = configuration("generator-drop-inspector", ExplicitRow.class).createEntityManagerFactory()) {
            var session = observer.unwrap(JpaEntityManagerFactory.class).getServerSession();
            var platform = session.getPlatform();
            var schema = new SchemaManager(session);
            String delimited = platform.getStartDelimiter() + "Tg4_Mix_Counters" + platform.getEndDelimiter();
            for (String nativeTable : List.of(MIXED_COUNTERS.toLowerCase(Locale.ROOT), delimited)) {
                var definition = mixedGenerators(nativeTable);
                definition.schemaManagementDatabaseAction(SchemaManagementAction.CREATE).exportSchema();
                // Let the database decide whether these spellings refer to the same table.
                boolean shared = countRow(observer, nativeTable, "TG4_MIX_E") == 1;
                try {
                    assertEquals(1L, countRow(observer, nativeTable, "TG4_MIX_N"));
                    observer.runInTransaction(em -> {
                        em.createNativeQuery("DELETE FROM " + nativeTable + " WHERE SEQ_NAME = 'TG4_OTHER'").executeUpdate();
                        em.createNativeQuery("INSERT INTO " + nativeTable
                                + " (SEQ_NAME, SEQ_COUNT) VALUES ('TG4_OTHER', 73)").executeUpdate();
                    });
                    var drop = new StringWriter();
                    mixedGenerators(nativeTable).schemaManagementScriptsAction(SchemaManagementAction.DROP)
                            .property(PersistenceUnitProperties.SCHEMA_GENERATION_SCRIPTS_DROP_TARGET, drop).exportSchema();
                    executeScript(observer, drop);
                    if (!shared) {
                        assertEquals(0L, countRow(observer, nativeTable, "TG4_MIX_N"));
                        assertEquals(1L, countRow(observer, nativeTable, "TG4_OTHER"));
                    }
                } finally {
                    definition.schemaManagementDatabaseAction(SchemaManagementAction.DROP).exportSchema();
                    if (!shared) {
                        schema.dropTable(nativeTable);
                    }
                    var table = new TableDefinition();
                    table.setName(MIXED_COUNTERS);
                    if (schema.checkTableExists(table)) {
                        schema.dropTable(MIXED_COUNTERS);
                    }
                }
            }
        }
    }

    private static long countRow(EntityManagerFactory factory, String table, String key) {
        try (var em = factory.createEntityManager()) {
            return ((Number) em.createNativeQuery("SELECT COUNT(*) FROM " + table + " WHERE SEQ_NAME = ?")
                    .setParameter(1, key).getSingleResult()).longValue();
        }
    }

    @Test
    public void standaloneDropPreservesAmbiguousExplicitTables() throws SQLException {
        try (var factory = configuration("generator-alias-inspector", ExplicitRow.class).createEntityManagerFactory()) {
            var session = factory.unwrap(JpaEntityManagerFactory.class).getServerSession();
            var platform = session.getPlatform();
            var schema = new SchemaManager(session);
            List<String> aliases = new ArrayList<>();
            aliases.add(MIXED_COUNTERS.toLowerCase(Locale.ROOT));
            try (var em = factory.createEntityManager()) {
                em.getTransaction().begin();
                try {
                    Connection connection = em.unwrap(Connection.class);
                    String canonical = connection.getMetaData().storesLowerCaseIdentifiers() ? aliases.getFirst() : MIXED_COUNTERS;
                    aliases.add(platform.getStartDelimiter() + canonical + platform.getEndDelimiter());
                    String currentSchema = connection.getSchema();
                    if (currentSchema != null && !currentSchema.isBlank()) {
                        aliases.add(currentSchema + "." + MIXED_COUNTERS);
                    }
                } finally {
                    em.getTransaction().rollback();
                }
            }
            for (String alias : aliases) {
                var definition = configuration("generator-explicit-alias", ExplicitRow.class, LowercaseRow.class)
                        .property(PersistenceUnitProperties.SESSION_CUSTOMIZER, (SessionCustomizer) s ->
                                ((TableSequence) s.getPlatform().getSequence("TG4_MIX_L")).setTableName(alias));
                verifyExplicitAliasDrop(factory, schema, definition, alias);
            }
        }
    }

    private static void verifyExplicitAliasDrop(EntityManagerFactory factory, SchemaManager schema,
                                                PersistenceConfiguration definition, String alias) {
        definition.schemaManagementDatabaseAction(SchemaManagementAction.CREATE).exportSchema();
        try {
            assertEquals(1L, countRow(factory, MIXED_COUNTERS, "TG4_MIX_E"));
            assertEquals(1L, countRow(factory, alias, "TG4_MIX_L"));
            var drop = new StringWriter();
            definition.schemaManagementDatabaseAction(SchemaManagementAction.NONE)
                    .schemaManagementScriptsAction(SchemaManagementAction.DROP)
                    .property(PersistenceUnitProperties.SCHEMA_GENERATION_SCRIPTS_DROP_TARGET, drop).exportSchema();
            executeScript(factory, drop);
            assertEquals(0L, countRow(factory, MIXED_COUNTERS, "TG4_MIX_E"));
            assertEquals(0L, countRow(factory, alias, "TG4_MIX_L"));
            // With namespace generation enabled, inspect the DROP script without executing it.
            var namespaceDrop = new StringWriter();
            definition.property(PersistenceUnitProperties.SCHEMA_GENERATION_CREATE_DATABASE_SCHEMAS, "true")
                    .property(PersistenceUnitProperties.SCHEMA_GENERATION_SCRIPTS_DROP_TARGET, namespaceDrop).exportSchema();
            assertTrue(namespaceDrop.toString(), namespaceDrop.toString().contains("DELETE FROM " + alias));
        } finally {
            definition.properties().remove(PersistenceUnitProperties.SCHEMA_GENERATION_CREATE_DATABASE_SCHEMAS);
            definition.schemaManagementScriptsAction(SchemaManagementAction.NONE)
                    .schemaManagementDatabaseAction(SchemaManagementAction.DROP).exportSchema();
            var table = new TableDefinition();
            for (String name : List.of(MIXED_COUNTERS, alias)) {
                table.setName(name);
                if (schema.checkTableExists(table)) {
                    schema.dropTable(name);
                }
            }
        }
    }

    @Test
    public void scriptsKeepDelimitedGeneratorNamesDistinct() {
        try (var factory = configuration("generator-quoted-inspector", ExplicitRow.class).createEntityManagerFactory()) {
            var platform = factory.unwrap(JpaEntityManagerFactory.class).getServerSession().getPlatform();
            var definition = configuration("generator-quoted", ExplicitRow.class, LowercaseRow.class)
                    .property(PersistenceUnitProperties.SESSION_CUSTOMIZER, (SessionCustomizer) session -> {
                        var explicit = (TableSequence) session.getPlatform().getSequence("TG4_MIX_E");
                        var lower = (TableSequence) session.getPlatform().getSequence("TG4_MIX_L");
                        explicit.setTableName(platform.getStartDelimiter() + "Tg4_Mix_Counters" + platform.getEndDelimiter());
                        lower.setTableName(platform.getStartDelimiter() + "TG4_MiX_Counters" + platform.getEndDelimiter());
                    });
            var create = new StringWriter();
            var drop = new StringWriter();
            scripts(definition, create, drop);
            for (String identifier : List.of("Tg4_Mix_Counters", "TG4_MiX_Counters")) {
                String name = platform.getStartDelimiter() + identifier + platform.getEndDelimiter();
                assertTrue(create.toString(), create.toString().contains("CREATE TABLE " + name));
                boolean dropTable = platform.isPostgreSQL() || platform.isDerby() || platform.isDB2() || platform.isOracle();
                assertTrue(drop.toString(), drop.toString().contains((dropTable ? "DROP TABLE " : "DELETE FROM ") + name));
            }
        }
    }

    @Test
    public void quotedGeneratorMappingReopensExistingMasterCounter() throws SQLException {
        var definition = configuration("generator-upgrade", UpgradeRow.class);
        // Master stored this mapping under the unquoted table name and started at ID 2.
        var legacy = configuration("generator-legacy-layout", UpgradeRow.class)
                .property(PersistenceUnitProperties.SESSION_CUSTOMIZER, (SessionCustomizer) session -> {
                    var sequence = new TableSequence("TG4_UPGRADE", 1, 2);
                    sequence.setTableName(UPGRADE_COUNTER);
                    session.getPlatform().addSequence(sequence);
                });
        try {
            try (var factory = legacy.schemaManagementDatabaseAction(SchemaManagementAction.DROP_AND_CREATE)
                    .createEntityManagerFactory()) {
                assertEquals(List.of(2L, 3L), persist(factory, new UpgradeRow(), new UpgradeRow()));
            }
            long expected = 4;
            for (var action : List.of(SchemaManagementAction.NONE, SchemaManagementAction.CREATE)) {
                try (var factory = definition.schemaManagementDatabaseAction(action).createEntityManagerFactory();
                     var em = factory.createEntityManager()) {
                    assertEquals(List.of(expected), persist(factory, new UpgradeRow()));
                    assertEquals(expected, ((Number) em.createNativeQuery("SELECT SEQ_COUNT FROM " + UPGRADE_COUNTER
                            + " WHERE SEQ_NAME = 'TG4_UPGRADE'").getSingleResult()).longValue());
                    assertEquals(expected - 1, ((Number) em.createNativeQuery("SELECT COUNT(*) FROM TG4_UPGRADE_ROW")
                            .getSingleResult()).longValue());
                    // A new, separately quoted table would introduce a second independent counter.
                    em.getTransaction().begin();
                    try {
                        Connection connection = em.unwrap(Connection.class);
                        var tables = new HashSet<String>();
                        for (String spelling : List.of(UPGRADE_COUNTER, UPGRADE_COUNTER.toLowerCase(Locale.ROOT),
                                UPGRADE_COUNTER.toUpperCase(Locale.ROOT))) {
                            try (var result = connection.getMetaData().getTables(connection.getCatalog(), connection.getSchema(),
                                    spelling, null)) {
                                while (result.next()) {
                                    String name = result.getString("TABLE_NAME");
                                    if (name.equalsIgnoreCase(UPGRADE_COUNTER)) {
                                        tables.add(name);
                                    }
                                }
                            }
                        }
                        assertEquals(tables.toString(), 1, tables.size());
                    } finally {
                        em.getTransaction().rollback();
                    }
                    expected++;
                }
            }
        } finally {
            definition.schemaManagementDatabaseAction(SchemaManagementAction.DROP).exportSchema();
        }
    }

    private static PersistenceConfiguration mixedGenerators(String nativeTable) {
        return configuration("generator-mixed", ExplicitRow.class, ImplicitRow.class, NativeRow.class)
                .property(PersistenceUnitProperties.SESSION_CUSTOMIZER, (SessionCustomizer) session -> {
                    // Route the implicit generator to an isolated fixture table instead of the global default.
                    var implicit = (TableSequence) session.getPlatform().getSequence("TG4_MIX_I");
                    implicit.setTableName(MIXED_COUNTERS);
                    var nativeSequence = new TableSequence("TG4_MIX_N", 1, 10);
                    nativeSequence.setTableName(nativeTable);
                    session.getPlatform().addSequence(nativeSequence);
                });
    }

    private static void executeScript(EntityManagerFactory factory, StringWriter script) {
        // The provider emits one JDBC statement per line with script terminators disabled.
        factory.runInTransaction(em -> script.toString().lines().filter(line -> !line.isBlank())
                .forEach(line -> em.createNativeQuery(line).executeUpdate()));
    }

    private static PersistenceConfiguration configuration(String name, Class<?>... classes) {
        var definition = new PersistenceConfiguration(name)
                .transactionType(PersistenceUnitTransactionType.RESOURCE_LOCAL)
                .validationMode(ValidationMode.NONE)
                .schemaManagementDatabaseAction(SchemaManagementAction.NONE)
                .property(PersistenceUnitProperties.WEAVING, "false");
        for (var type : classes) {
            definition.managedClass(type);
        }
        return definition;
    }

    private static void scripts(PersistenceConfiguration definition, StringWriter create, StringWriter drop) {
        definition.schemaManagementScriptsAction(SchemaManagementAction.DROP_AND_CREATE)
                .property(PersistenceUnitProperties.SCHEMA_GENERATION_SCRIPTS_CREATE_TARGET, create)
                .property(PersistenceUnitProperties.SCHEMA_GENERATION_SCRIPTS_DROP_TARGET, drop)
                .exportSchema();
    }

    private static List<Long> persist(EntityManagerFactory factory, Object... entities) {
        factory.runInTransaction(em -> {
            for (Object entity : entities) {
                em.persist(entity);
            }
        });
        return Arrays.stream(entities).map(entity -> (Long) factory.getPersistenceUnitUtil().getIdentifier(entity)).toList();
    }

    private static long counter(EntityManagerFactory factory, String key) {
        try (var em = factory.createEntityManager()) {
            return ((Number) em.createNativeQuery("SELECT GEN_VALUE FROM " + COUNTERS + " WHERE GEN_KEY = ?")
                    .setParameter(1, key).getSingleResult()).longValue();
        }
    }

    @Entity @Table(name = "TG4_POSITIVE")
    public static class Positive {
        @Id @GeneratedValue(strategy = GenerationType.TABLE, generator = "positive")
        @TableGenerator(name = "positive", table = COUNTERS, pkColumnName = "GEN_KEY", valueColumnName = "GEN_VALUE",
                pkColumnValue = "TG4_P", initialValue = 2, allocationSize = 1)
        private Long id;
    }

    @Entity @Table(name = "TG4_MAXIMUM")
    public static class Maximum {
        @Id @GeneratedValue(strategy = GenerationType.TABLE, generator = "maximum")
        @TableGenerator(name = "maximum", table = COUNTERS, pkColumnName = "GEN_KEY", valueColumnName = "GEN_VALUE",
                pkColumnValue = "TG4_MAX", initialValue = Integer.MAX_VALUE, allocationSize = 2)
        private Long id;
    }

    @Entity @Table(name = "TG4_MINIMUM")
    public static class Minimum {
        @Id @GeneratedValue(strategy = GenerationType.TABLE, generator = "minimum")
        @TableGenerator(name = "minimum", table = COUNTERS, pkColumnName = "GEN_KEY", valueColumnName = "GEN_VALUE",
                pkColumnValue = "TG4_MIN", initialValue = Integer.MIN_VALUE, allocationSize = 2)
        private Long id;
    }

    @Entity @Table(name = "TG4_XML_ENTITY")
    public static class XmlPositive {
        @Id @GeneratedValue(strategy = GenerationType.TABLE, generator = "xmlPositive")
        private Long id;
    }

    @Entity @Table(name = "TG4_DEFAULT_ENTITY")
    public static class XmlDefault {
        @Id @GeneratedValue(strategy = GenerationType.TABLE, generator = "xmlDefault")
        private Long id;
    }

    @Entity @Table(name = "TG4_QUALIFIED_ENTITY")
    public static class Qualified {
        @Id @GeneratedValue(strategy = GenerationType.TABLE, generator = "qualified")
        @TableGenerator(name = "qualified", table = COUNTERS, schema = "TG4_SCHEMA", pkColumnValue = "TG4_QUAL")
        private Long id;
    }

    @Entity @Table(name = "TG4_IMPLICIT_ENTITY")
    public static class ImplicitTable {
        @Id @GeneratedValue(strategy = GenerationType.TABLE, generator = "implicit")
        @TableGenerator(name = "implicit", pkColumnValue = "TG4_GLOBAL")
        private Long id;
    }

    @Entity @Table(name = "TG4_MIX_EXPLICIT")
    public static class ExplicitRow {
        @Id @GeneratedValue(strategy = GenerationType.TABLE, generator = "mixedExplicit")
        @TableGenerator(name = "mixedExplicit", table = MIXED_COUNTERS, pkColumnValue = "TG4_MIX_E", initialValue = 2, allocationSize = 1)
        private Long id;
    }

    @Entity @Table(name = "TG4_MIX_IMPLICIT")
    public static class ImplicitRow {
        @Id @GeneratedValue(strategy = GenerationType.TABLE, generator = "mixedImplicit")
        @TableGenerator(name = "mixedImplicit", pkColumnValue = "TG4_MIX_I", initialValue = 4, allocationSize = 1)
        private Long id;
    }

    @Entity @Table(name = "TG4_MIX_NATIVE")
    public static class NativeRow {
        @Id @GeneratedValue(strategy = GenerationType.TABLE, generator = "mixedNative")
        @TableGenerator(name = "mixedNative", pkColumnValue = "TG4_MIX_N")
        private Long id;
    }

    @Entity @Table(name = "TG4_MIX_LOWERCASE")
    public static class LowercaseRow {
        @Id @GeneratedValue(strategy = GenerationType.TABLE, generator = "mixedLowercase")
        @TableGenerator(name = "mixedLowercase", table = "tg4_mix_counters", pkColumnValue = "TG4_MIX_L")
        private Long id;
    }

    @Entity @Table(name = "TG4_UPGRADE_ROW")
    public static class UpgradeRow {
        @Id @GeneratedValue(strategy = GenerationType.TABLE, generator = "legacyMixed")
        @TableGenerator(name = "legacyMixed", table = "\"" + UPGRADE_COUNTER + "\"", pkColumnValue = "TG4_UPGRADE",
                initialValue = 2, allocationSize = 1)
        private Long id;
    }
}
