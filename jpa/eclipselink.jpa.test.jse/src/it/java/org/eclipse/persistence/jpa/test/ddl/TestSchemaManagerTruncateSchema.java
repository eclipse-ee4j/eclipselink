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

// Contributors:
//     12/26/2026: Doug Clarke
//       - #3103: drop the schemas a run leaves behind on every database, also after a failure
//         (with Claude Code (Anthropic) AI assistance)
// Generated with the assistance of Claude Code (Anthropic)
package org.eclipse.persistence.jpa.test.ddl;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import java.io.StringWriter;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.eclipse.persistence.config.PersistenceUnitProperties;
import org.eclipse.persistence.internal.databaseaccess.DatabasePlatform;
import org.eclipse.persistence.internal.helper.DatabaseTable;
import org.eclipse.persistence.jpa.JpaEntityManagerFactory;
import org.eclipse.persistence.jpa.test.ddl.model.DelimitedSchemaRecord;
import org.eclipse.persistence.jpa.test.ddl.model.NamedSequencedRecord;
import org.eclipse.persistence.jpa.test.ddl.model.PlainSchemaRecord;
import org.eclipse.persistence.jpa.test.ddl.model.ReservedWordRecord;
import org.eclipse.persistence.jpa.test.ddl.model.SequenceTableRecord;
import org.eclipse.persistence.jpa.test.ddl.model.SequencedRecord;
import org.eclipse.persistence.jpa.test.ddl.model.UnaryCounterRecord;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.jpa.test.framework.PUPropertiesProvider;
import org.eclipse.persistence.sequencing.TableSequence;
import org.eclipse.persistence.sequencing.UnaryTableSequence;
import org.eclipse.persistence.sessions.SessionCustomizer;
import org.eclipse.persistence.tools.schemaframework.TableDefinition;
import org.junit.After;
import org.junit.Assert;
import org.junit.Assume;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

/**
 * {@link jakarta.persistence.SchemaManager#truncate()} must empty the mapped tables by their schema-qualified,
 * and where mapped so, delimited names. It must neither fail nor empty a table of the same name in the
 * connection's default schema. (eclipse-ee4j/eclipselink#3103)
 * <p>
 * One persistence unit maps a table to an undelimited schema, the other maps a delimited table to a delimited,
 * mixed-case schema. Both schemas are unique to the run. A "decoy" table with the same unqualified name is
 * created in the default schema where a test needs it; the test refuses to run if one already exists, and
 * removes only what it created. Oracle is skipped because its schemas are users and are not created by
 * CREATE SCHEMA. On MySQL and MariaDB the table existence check does not find a schema-qualified or delimited table, so
 * truncate() leaves it alone (eclipse-ee4j/eclipselink#3104); there the tests only check that no other table is
 * emptied.
 * <p>
 * The three schemas are dropped after each test with everything in them, whatever the test got to (see
 * {@link #dropRunSchemas()}).
 */
@RunWith(EmfRunner.class)
public class TestSchemaManagerTruncateSchema implements PUPropertiesProvider {
    private static final String SUFFIX = UUID.randomUUID().toString().replace("-", "").substring(0, 6).toLowerCase(Locale.ROOT);
    private static final String PLAIN_SCHEMA = "TS3103P_" + SUFFIX;
    // Mixed case: the delimited name differs from both upper and lower case folding.
    private static final String DELIMITED_SCHEMA = "Ts3103d_" + SUFFIX;
    private static final String SEQUENCE_SCHEMA = "TS3103S_" + SUFFIX;
    private static final String PLAIN_TABLE = "SM_PLAIN";
    private static final String DELIMITED_TABLE = "SM_MARK";
    private static final String REFERRING_TABLE = "SM_REFERRING";
    private static final String SEQUENCE_TABLE = "SM_TSEQ";
    private static final long MAPPED_ID = 3103L;
    private static final long DECOY_ID = 3104L;

    @Emf(name = "TruncatePlainSchema", classes = {PlainSchemaRecord.class}, createTables = DDLGen.NONE)
    private EntityManagerFactory plain;

    @Emf(name = "TruncateDelimitedSchema", classes = {DelimitedSchemaRecord.class}, createTables = DDLGen.NONE)
    private EntityManagerFactory delimited;

    // The schema comes from the login's default table qualifier, not from the mapping.
    @Emf(name = "TruncateDefaultQualifier", classes = {PlainSchemaRecord.class}, createTables = DDLGen.NONE)
    private EntityManagerFactory defaultQualifier;

    // A delimited reserved word as table name, in the default schema.
    @Emf(name = "TruncateReservedWord", classes = {ReservedWordRecord.class}, createTables = DDLGen.NONE)
    private EntityManagerFactory reservedWord;

    // The default sequence table is in the schema, and an entity maps that same table.
    @Emf(name = "TruncateMappedSequenceTable", classes = {SequencedRecord.class, SequenceTableRecord.class},
            createTables = DDLGen.NONE)
    private EntityManagerFactory mappedSequence;

    // The default sequence table is in one schema, and an entity maps a table of that name in another.
    @Emf(name = "TruncateSequenceNamesake", classes = {SequencedRecord.class, SequenceTableRecord.class},
            createTables = DDLGen.NONE)
    private EntityManagerFactory sequenceNamesake;

    // As TruncateMappedSequenceTable, but the default sequence spells the schema in lower case. Unquoted, it is the same schema.
    @Emf(name = "TruncateSequenceLowerSchema", classes = {SequencedRecord.class, SequenceTableRecord.class},
            createTables = DDLGen.NONE)
    private EntityManagerFactory lowerSchemaSequence;

    // As TruncateMappedSequenceTable, but the default sequence spells the table in lower case.
    @Emf(name = "TruncateSequenceLowerTable", classes = {SequencedRecord.class, SequenceTableRecord.class},
            createTables = DDLGen.NONE)
    private EntityManagerFactory lowerTableSequence;

    // A named table generator, not the default sequence, uses the mapped table in the same schema.
    @Emf(name = "TruncateMappedGeneratorTable", classes = {NamedSequencedRecord.class, SequenceTableRecord.class},
            createTables = DDLGen.NONE)
    private EntityManagerFactory mappedGenerator;

    // A named table generator uses a table of the mapped table's name in another schema.
    @Emf(name = "TruncateGeneratorNamesake", classes = {NamedSequencedRecord.class, SequenceTableRecord.class},
            createTables = DDLGen.NONE)
    private EntityManagerFactory generatorNamesake;

    // The schema is part of the name of a unary sequence: registered by name, the default, a reference to the default.
    @Emf(name = "TruncateInlineUnaryNamed", classes = {SequencedRecord.class, UnaryCounterRecord.class},
            createTables = DDLGen.NONE)
    private EntityManagerFactory inlineUnaryNamed;

    @Emf(name = "TruncateInlineUnaryDefault", classes = {SequencedRecord.class, UnaryCounterRecord.class},
            createTables = DDLGen.NONE)
    private EntityManagerFactory inlineUnaryDefault;

    @Emf(name = "TruncateInlineUnaryReference", classes = {SequencedRecord.class, UnaryCounterRecord.class},
            createTables = DDLGen.NONE)
    private EntityManagerFactory inlineUnaryReference;

    // The schema is part of the table name of a table sequence.
    @Emf(name = "TruncateInlineTable", classes = {SequencedRecord.class, SequenceTableRecord.class},
            createTables = DDLGen.NONE)
    private EntityManagerFactory inlineTable;

    private final List<Runnable> cleanUp = new ArrayList<>();

    @Override
    public Map<String, Object> getAdditionalPersistenceProperties(String puName) {
        SessionCustomizer qualify = switch (puName) {
            case "TruncatePlainSchema" -> session -> session.getDescriptor(PlainSchemaRecord.class).setTableQualifier(PLAIN_SCHEMA);
            case "TruncateDelimitedSchema" -> session -> {
                for (DatabaseTable table : session.getDescriptor(DelimitedSchemaRecord.class).getTables()) {
                    table.setTableQualifier(DELIMITED_SCHEMA);
                    table.setUseDelimiters(true);
                }
            };
            case "TruncateDefaultQualifier" -> session -> session.getLogin().setTableQualifier(PLAIN_SCHEMA);
            case "TruncateMappedSequenceTable" -> session -> {
                TableSequence sequence = new TableSequence("SM_TSEQ_GEN", 1, SEQUENCE_TABLE);
                sequence.setQualifier(PLAIN_SCHEMA);
                session.getLogin().setDefaultSequence(sequence);
                session.getDescriptor(SequencedRecord.class).setTableQualifier(PLAIN_SCHEMA);
                session.getDescriptor(SequenceTableRecord.class).setTableQualifier(PLAIN_SCHEMA);
            };
            case "TruncateSequenceNamesake" -> session -> {
                TableSequence sequence = new TableSequence("SM_TSEQ_GEN", 1, SEQUENCE_TABLE);
                sequence.setQualifier(SEQUENCE_SCHEMA);
                session.getLogin().setDefaultSequence(sequence);
                session.getDescriptor(SequencedRecord.class).setTableQualifier(PLAIN_SCHEMA);
                session.getDescriptor(SequenceTableRecord.class).setTableQualifier(PLAIN_SCHEMA);
            };
            case "TruncateSequenceLowerSchema" -> session -> {
                TableSequence sequence = new TableSequence("SM_TSEQ_GEN", 1, SEQUENCE_TABLE);
                sequence.setQualifier(PLAIN_SCHEMA.toLowerCase(Locale.ROOT));
                session.getLogin().setDefaultSequence(sequence);
                session.getDescriptor(SequencedRecord.class).setTableQualifier(PLAIN_SCHEMA);
                session.getDescriptor(SequenceTableRecord.class).setTableQualifier(PLAIN_SCHEMA);
            };
            case "TruncateSequenceLowerTable" -> session -> {
                TableSequence sequence = new TableSequence("SM_TSEQ_GEN", 1, SEQUENCE_TABLE.toLowerCase(Locale.ROOT));
                sequence.setQualifier(PLAIN_SCHEMA);
                session.getLogin().setDefaultSequence(sequence);
                session.getDescriptor(SequencedRecord.class).setTableQualifier(PLAIN_SCHEMA);
                session.getDescriptor(SequenceTableRecord.class).setTableQualifier(PLAIN_SCHEMA);
            };
            case "TruncateInlineUnaryNamed", "TruncateInlineUnaryDefault", "TruncateInlineUnaryReference" -> session -> {
                String name = PLAIN_SCHEMA + "." + UnaryCounterRecord.TABLE;
                if (puName.endsWith("Named")) {
                    session.getLogin().addSequence(new UnaryTableSequence(name, 1, UnaryCounterRecord.COUNTER));
                } else {
                    session.getLogin().setDefaultSequence(new UnaryTableSequence(
                            puName.endsWith("Reference") ? "SM_UNARY_OTHER" : name, 1, UnaryCounterRecord.COUNTER));
                }
                session.getDescriptor(SequencedRecord.class).setSequenceNumberName(name);
                session.getDescriptor(SequencedRecord.class).setTableQualifier(PLAIN_SCHEMA);
                session.getDescriptor(UnaryCounterRecord.class).setTableQualifier(PLAIN_SCHEMA);
            };
            case "TruncateInlineTable" -> session -> {
                session.getLogin().setDefaultSequence(
                        new TableSequence("SM_TSEQ_GEN", 1, PLAIN_SCHEMA + "." + SEQUENCE_TABLE));
                session.getDescriptor(SequencedRecord.class).setTableQualifier(PLAIN_SCHEMA);
                session.getDescriptor(SequenceTableRecord.class).setTableQualifier(PLAIN_SCHEMA);
            };
            case "TruncateMappedGeneratorTable", "TruncateGeneratorNamesake" -> session -> {
                ((TableSequence) session.getLogin().getSequence(NamedSequencedRecord.GENERATOR))
                        .setQualifier("TruncateMappedGeneratorTable".equals(puName) ? PLAIN_SCHEMA : SEQUENCE_SCHEMA);
                session.getDescriptor(NamedSequencedRecord.class).setTableQualifier(PLAIN_SCHEMA);
                session.getDescriptor(SequenceTableRecord.class).setTableQualifier(PLAIN_SCHEMA);
            };
            default -> session -> { };
        };
        return Map.<String, Object>of(PersistenceUnitProperties.SESSION_CUSTOMIZER, qualify,
                "eclipselink.cache.shared.default", "false");
    }

    @Before
    public void checkPlatform() {
        Assert.assertNotNull("The factory must be injected", plain);
        Assert.assertNotNull("The factory must be injected", delimited);
        Assume.assumeFalse("Oracle schemas are users and are not created by CREATE SCHEMA", platform(plain).isOracle());
    }

    @After
    public void cleanUp() {
        // Last created, first removed. One failure must not keep the rest from being removed.
        RuntimeException failure = null;
        for (int i = cleanUp.size() - 1; i >= 0; i--) {
            try {
                cleanUp.get(i).run();
            } catch (RuntimeException e) {
                failure = e;
            }
        }
        // Last, once nothing else refers to them.
        try {
            dropRunSchemas();
        } catch (RuntimeException e) {
            failure = e;
        }
        if (failure != null) {
            throw failure;
        }
    }

    // drop(true) keeps a schema that still holds a table: the default sequence's table in SEQUENCE_SCHEMA, which
    // drop() only empties, or what a failed test left. MySQL and MariaDB never drop a database. The schema names
    // are unique to the run, so everything in them is this test's own. Matched without regard to case: the
    // database may fold an unquoted name, and the three names differ in more than case.
    private void dropRunSchemas() {
        if (plain == null) {
            return; // Not injected: checkPlatform() fails, and nothing was created.
        }
        boolean catalogs = schemasAreCatalogs(plain);
        List<String> schemas = jdbc(plain, connection -> {
            List<String> found = new ArrayList<>();
            DatabaseMetaData metaData = connection.getMetaData();
            try (ResultSet rows = catalogs ? metaData.getCatalogs() : metaData.getSchemas()) {
                while (rows.next()) {
                    String name = rows.getString(1);
                    for (String schema : List.of(PLAIN_SCHEMA, DELIMITED_SCHEMA, SEQUENCE_SCHEMA)) {
                        if (name != null && name.trim().equalsIgnoreCase(schema)) {
                            found.add(name.trim());
                        }
                    }
                }
            }
            return found;
        });
        for (String schema : schemas) {
            if (catalogs) {
                execute(plain, "DROP DATABASE " + quote(plain, schema));
                continue;
            }
            dropTables(schema);
            execute(plain, "DROP SCHEMA " + quote(plain, schema) + (platform(plain).isSQLServer() ? "" : " RESTRICT"));
        }
    }

    // Drops every table in the schema. A table that another one still refers to is retried after it.
    private void dropTables(String schema) {
        List<String> tables = jdbc(plain, connection -> {
            List<String> found = new ArrayList<>();
            // The schema is a pattern, in which '_' matches any character: keep only exact matches.
            // Tables only: PostgreSQL lists indexes and sequences too. H2 calls a table a BASE TABLE.
            try (ResultSet rows = connection.getMetaData().getTables(null, schema, "%", null)) {
                while (rows.next()) {
                    String type = rows.getString("TABLE_TYPE");
                    if (schema.equals(rows.getString("TABLE_SCHEM").trim())
                            && ("TABLE".equals(type) || "BASE TABLE".equals(type))) {
                        found.add(quote(plain, schema) + "." + quote(plain, rows.getString("TABLE_NAME").trim()));
                    }
                }
            }
            return found;
        });
        while (!tables.isEmpty()) {
            List<String> left = new ArrayList<>();
            RuntimeException failure = null;
            for (String table : tables) {
                try {
                    execute(plain, "DROP TABLE " + table);
                } catch (RuntimeException e) {
                    left.add(table);
                    failure = e;
                }
            }
            if (left.size() == tables.size()) {
                throw failure;
            }
            tables = left;
        }
    }

    @Test
    public void truncateEmptiesQualifiedTableAndSparesDefaultSchemaTable() {
        createDecoy(plain, PLAIN_TABLE);
        createPlain();

        plain.getSchemaManager().truncate();

        Assert.assertEquals("truncate() must not touch " + PLAIN_TABLE + " in the default schema",
                1, count(plain, PLAIN_TABLE));
        assertEmptied(plain, PLAIN_SCHEMA + "." + PLAIN_TABLE);
    }

    @Test
    public void truncateEmptiesQualifiedTableWithoutDefaultSchemaTable() {
        Assert.assertFalse("A table " + PLAIN_TABLE + " exists in the default schema; refusing to run",
                exists(plain, PLAIN_TABLE));
        createPlain();

        plain.getSchemaManager().truncate();

        assertEmptied(plain, PLAIN_SCHEMA + "." + PLAIN_TABLE);
    }

    @Test
    public void truncateEmptiesDelimitedTableAndSparesDefaultSchemaTable() {
        createDecoy(delimited, DELIMITED_TABLE);
        createDelimited();

        delimited.getSchemaManager().truncate();

        Assert.assertEquals("truncate() must not touch " + DELIMITED_TABLE + " in the default schema",
                1, count(delimited, DELIMITED_TABLE));
        assertEmptied(delimited, delimitedName());
    }

    @Test
    public void truncateEmptiesDelimitedTableWithoutDefaultSchemaTable() {
        Assert.assertFalse("A table " + DELIMITED_TABLE + " exists in the default schema; refusing to run",
                exists(delimited, DELIMITED_TABLE));
        createDelimited();

        delimited.getSchemaManager().truncate();

        assertEmptied(delimited, delimitedName());
    }

    @Test
    public void truncateUsesDefaultTableQualifier() {
        createDecoy(defaultQualifier, PLAIN_TABLE);
        createSchema(defaultQualifier);
        persist(defaultQualifier, new PlainSchemaRecord(MAPPED_ID, "mapped"));
        Assert.assertEquals(1, count(defaultQualifier, PLAIN_SCHEMA + "." + PLAIN_TABLE));

        defaultQualifier.getSchemaManager().truncate();

        Assert.assertEquals("truncate() must not touch " + PLAIN_TABLE + " in the default schema",
                1, count(defaultQualifier, PLAIN_TABLE));
        assertEmptied(defaultQualifier, PLAIN_SCHEMA + "." + PLAIN_TABLE);
    }

    @Test
    public void truncateFallsBackToDeleteOnQualifiedTable() {
        // A table that the persistence unit does not map refers to the mapped one, so most databases refuse
        // TRUNCATE and truncate() falls back to DELETE.
        createDecoy(plain, PLAIN_TABLE);
        createPlain();
        createReferringTable(PLAIN_SCHEMA + "." + PLAIN_TABLE);

        plain.getSchemaManager().truncate();

        Assert.assertEquals("truncate() must not touch " + PLAIN_TABLE + " in the default schema",
                1, count(plain, PLAIN_TABLE));
        assertEmptied(plain, PLAIN_SCHEMA + "." + PLAIN_TABLE);
    }

    @Test
    public void truncateFallsBackToDeleteOnDelimitedTable() {
        createDecoy(delimited, DELIMITED_TABLE);
        createDelimited();
        createReferringTable(delimitedName());

        delimited.getSchemaManager().truncate();

        Assert.assertEquals("truncate() must not touch " + DELIMITED_TABLE + " in the default schema",
                1, count(delimited, DELIMITED_TABLE));
        assertEmptied(delimited, delimitedName());
    }

    @Test
    public void truncateEmptiesReservedWordTable() {
        String table = quote(reservedWord, "ORDER");
        Assert.assertFalse("A table " + table + " exists; refusing to touch it", exists(reservedWord, table));
        cleanUp.add(() -> reservedWord.getSchemaManager().drop(false));
        reservedWord.getSchemaManager().create(false);
        persist(reservedWord, new ReservedWordRecord(MAPPED_ID, "mapped"));
        Assert.assertEquals(1, count(reservedWord, table));

        reservedWord.getSchemaManager().truncate();

        assertEmptied(reservedWord, table);
    }

    @Test
    public void truncateKeepsMappedSequenceTable() {
        createSchema(mappedSequence);
        persist(mappedSequence, new SequencedRecord());
        String sequenceTable = PLAIN_SCHEMA + "." + SEQUENCE_TABLE;
        long rows = count(mappedSequence, sequenceTable);
        Assert.assertTrue("The sequence must have its row", rows > 0);

        mappedSequence.getSchemaManager().truncate();

        Assert.assertEquals("truncate() must keep the counters in " + sequenceTable, rows, count(mappedSequence, sequenceTable));
        assertEmptied(mappedSequence, PLAIN_SCHEMA + ".SM_TSEQ_USER");
        persist(mappedSequence, new SequencedRecord());
    }

    @Test
    public void truncateEmptiesNamesakeOfSequenceTable() {
        createDecoy(sequenceNamesake, SEQUENCE_TABLE);
        createSchema(sequenceNamesake);
        persist(sequenceNamesake, new SequencedRecord());
        persist(sequenceNamesake, new SequenceTableRecord("mapped", 1L));
        String sequenceTable = SEQUENCE_SCHEMA + "." + SEQUENCE_TABLE;
        String table = PLAIN_SCHEMA + "." + SEQUENCE_TABLE;
        long counters = count(sequenceNamesake, sequenceTable);
        Assert.assertTrue("The sequence must have its row", counters > 0);
        Assert.assertEquals(1, count(sequenceNamesake, table));

        sequenceNamesake.getSchemaManager().truncate();

        Assert.assertEquals("truncate() must not touch " + SEQUENCE_TABLE + " in the default schema",
                1, count(sequenceNamesake, SEQUENCE_TABLE));
        Assert.assertEquals("truncate() must keep the counters in " + sequenceTable,
                counters, count(sequenceNamesake, sequenceTable));
        assertEmptied(sequenceNamesake, table);
        persist(sequenceNamesake, new SequencedRecord());
    }

    // The default sequence names the mapped table with another spelling of the unquoted schema.
    @Test
    public void truncateKeepsMappedSequenceTableSpelledInLowerCaseSchema() {
        assertKeepsCounters(lowerSchemaSequence, PLAIN_SCHEMA.toLowerCase(Locale.ROOT) + "." + SEQUENCE_TABLE,
                new SequencedRecord(), "SM_TSEQ_USER");
    }

    // The default sequence names the mapped table with another spelling of the unquoted table name.
    @Test
    public void truncateKeepsMappedSequenceTableSpelledInLowerCase() {
        assertKeepsCounters(lowerTableSequence, PLAIN_SCHEMA + "." + SEQUENCE_TABLE.toLowerCase(Locale.ROOT),
                new SequencedRecord(), "SM_TSEQ_USER");
    }

    // A named @TableGenerator, not only the default sequence, keeps the counters in its table.
    @Test
    public void truncateKeepsMappedGeneratorTable() {
        assertKeepsCounters(mappedGenerator, PLAIN_SCHEMA + "." + SEQUENCE_TABLE,
                new NamedSequencedRecord(), "SM_TSEQ_NAMED_USER");
    }

    @Test
    public void truncateKeepsUnarySequenceNamedWithSchema() {
        assertKeepsCounters(inlineUnaryNamed, PLAIN_SCHEMA + "." + UnaryCounterRecord.TABLE, new SequencedRecord(), "SM_TSEQ_USER");
    }

    @Test
    public void truncateKeepsUnaryDefaultSequenceNamedWithSchema() {
        assertKeepsCounters(inlineUnaryDefault, PLAIN_SCHEMA + "." + UnaryCounterRecord.TABLE, new SequencedRecord(), "SM_TSEQ_USER");
    }

    @Test
    public void truncateKeepsReferenceToUnaryDefaultNamedWithSchema() {
        assertKeepsCounters(inlineUnaryReference, PLAIN_SCHEMA + "." + UnaryCounterRecord.TABLE, new SequencedRecord(), "SM_TSEQ_USER");
    }

    @Test
    public void truncateKeepsTableSequenceNamedWithSchema() {
        assertKeepsCounters(inlineTable, PLAIN_SCHEMA + "." + SEQUENCE_TABLE, new SequencedRecord(), "SM_TSEQ_USER");
    }

    // A named generator's table in another schema does not keep truncate() from emptying the mapped namesake.
    @Test
    public void truncateEmptiesNamesakeOfGeneratorTable() {
        createSchema(generatorNamesake);
        persist(generatorNamesake, new NamedSequencedRecord());
        persist(generatorNamesake, new SequenceTableRecord("mapped", 1L));
        String generatorTable = SEQUENCE_SCHEMA + "." + SEQUENCE_TABLE;
        String table = PLAIN_SCHEMA + "." + SEQUENCE_TABLE;
        long counters = count(generatorNamesake, generatorTable);
        Assert.assertTrue("The generator must have its row", counters > 0);
        Assert.assertEquals(1, count(generatorNamesake, table));

        generatorNamesake.getSchemaManager().truncate();

        Assert.assertEquals("truncate() must keep the counters in " + generatorTable,
                counters, count(generatorNamesake, generatorTable));
        assertEmptied(generatorNamesake, table);
        assertEmptied(generatorNamesake, PLAIN_SCHEMA + ".SM_TSEQ_NAMED_USER");
        persist(generatorNamesake, new NamedSequencedRecord());
    }

    // The generator's counters survive truncate(), the entity table is emptied, and the next id can be generated.
    private void assertKeepsCounters(EntityManagerFactory factory, String sequenceTable, Object entity, String entityTable) {
        createSchema(factory);
        persist(factory, entity);
        long rows = count(factory, sequenceTable);
        long counter = sum(factory, sequenceTable);
        Assert.assertTrue("The sequence must have its row", rows > 0);

        factory.getSchemaManager().truncate();

        Assert.assertEquals("truncate() must keep the counters in " + sequenceTable, rows, count(factory, sequenceTable));
        Assert.assertEquals("truncate() must keep the counter value in " + sequenceTable, counter, sum(factory, sequenceTable));
        assertEmptied(factory, PLAIN_SCHEMA + "." + entityTable);
        try {
            persist(factory, entity.getClass().getConstructor().newInstance());
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static long sum(EntityManagerFactory factory, String table) {
        return jdbc(factory, connection -> {
            try (Statement statement = connection.createStatement();
                 ResultSet rows = statement.executeQuery("SELECT SUM(SEQ_COUNT) FROM " + table)) {
                Assert.assertTrue(rows.next());
                return rows.getLong(1);
            }
        });
    }

    private void createPlain() {
        createSchema(plain);
        persist(plain, new PlainSchemaRecord(MAPPED_ID, "mapped"));
        Assert.assertEquals(1, count(plain, PLAIN_SCHEMA + "." + PLAIN_TABLE));
    }

    private void createDelimited() {
        createSchema(delimited);
        persist(delimited, new DelimitedSchemaRecord(MAPPED_ID, "mapped"));
        Assert.assertEquals(1, count(delimited, delimitedName()));
    }

    // Creates the mapped tables and their schema, whose name is unique to the run. dropRunSchemas() drops
    // what drop(true) keeps.
    private void createSchema(EntityManagerFactory factory) {
        cleanUp.add(() -> factory.getSchemaManager().drop(true));
        factory.getSchemaManager().create(true);
    }

    private void createReferringTable(String referred) {
        Assert.assertFalse("A table " + REFERRING_TABLE + " exists; refusing to touch it", exists(plain, REFERRING_TABLE));
        // Generated like the referred column: SQL Server requires the same length and scale.
        TableDefinition referring = new TableDefinition();
        referring.setName(REFERRING_TABLE);
        referring.addField("REF_ID", Long.class);
        String create = referring.buildCreationWriter(
                ((JpaEntityManagerFactory) plain).getDatabaseSession(), new StringWriter()).toString();
        execute(plain, create);
        cleanUp.add(() -> execute(plain, "DROP TABLE " + REFERRING_TABLE));
        execute(plain, "ALTER TABLE " + REFERRING_TABLE + " ADD CONSTRAINT SM_REFERRING_FK FOREIGN KEY (REF_ID) REFERENCES "
                + referred + " (RECORD_ID)");
    }

    private static boolean schemasAreCatalogs(EntityManagerFactory factory) {
        return platform(factory).isMySQL() || platform(factory).isMariaDB();
    }

    private static void assertEmptied(EntityManagerFactory factory, String table) {
        if (schemasAreCatalogs(factory)) {
            return; // eclipse-ee4j/eclipselink#3104: a qualified or delimited table is taken for missing
        }
        Assert.assertEquals("truncate() must empty " + table, 0, count(factory, table));
    }

    // A table with the mapped table's unqualified name, in the connection's default schema.
    private void createDecoy(EntityManagerFactory factory, String table) {
        Assert.assertFalse("A table " + table + " exists in the default schema; refusing to touch it",
                exists(factory, table));
        DatabasePlatform platform = platform(factory);
        String id = platform.getDatabaseType(Long.class).name();
        String value = platform.getDatabaseType(String.class).name() + "(20)";
        execute(factory,
                "CREATE TABLE " + table + " (RECORD_ID " + id + " NOT NULL, RECORD_VALUE " + value + ", PRIMARY KEY (RECORD_ID))");
        cleanUp.add(() -> execute(factory, "DROP TABLE " + table));
        execute(factory,
                "INSERT INTO " + table + " (RECORD_ID, RECORD_VALUE) VALUES (" + DECOY_ID + ", 'decoy')");
        Assert.assertEquals(1, count(factory, table));
    }

    private String delimitedName() {
        return quote(delimited, DELIMITED_SCHEMA) + "." + quote(delimited, DELIMITED_TABLE);
    }

    private static DatabasePlatform platform(EntityManagerFactory factory) {
        return ((JpaEntityManagerFactory) factory).getDatabaseSession().getPlatform();
    }

    private static String quote(EntityManagerFactory factory, String name) {
        return platform(factory).getStartDelimiter() + name + platform(factory).getEndDelimiter();
    }

    private static void persist(EntityManagerFactory factory, Object entity) {
        try (EntityManager em = factory.createEntityManager()) {
            try {
                em.getTransaction().begin();
                em.persist(entity);
                em.getTransaction().commit();
            } finally {
                if (em.getTransaction().isActive()) {
                    em.getTransaction().rollback();
                }
            }
        }
    }

    private static long count(EntityManagerFactory factory, String table) {
        return jdbc(factory, connection -> {
            try (Statement statement = connection.createStatement();
                 ResultSet rows = statement.executeQuery("SELECT COUNT(*) FROM " + table)) {
                Assert.assertTrue(rows.next());
                return rows.getLong(1);
            }
        });
    }

    private static boolean exists(EntityManagerFactory factory, String table) {
        return jdbc(factory, connection -> {
            // A failed probe can abort the transaction (PostgreSQL); jdbc() always rolls it back.
            try (Statement statement = connection.createStatement();
                 ResultSet ignored = statement.executeQuery("SELECT COUNT(*) FROM " + table)) {
                return true;
            } catch (SQLException missing) {
                return false;
            }
        });
    }

    private static void execute(EntityManagerFactory factory, String... statements) {
        try (EntityManager em = factory.createEntityManager()) {
            em.getTransaction().begin();
            try (Statement statement = em.unwrap(Connection.class).createStatement()) {
                for (String sql : statements) {
                    statement.execute(sql);
                }
                em.getTransaction().commit();
            } catch (SQLException failure) {
                throw new IllegalStateException("Cannot run test SQL", failure);
            } finally {
                if (em.getTransaction().isActive()) {
                    em.getTransaction().rollback();
                }
            }
        }
    }

    private interface JdbcWork<T> {
        T run(Connection connection) throws SQLException;
    }

    private static <T> T jdbc(EntityManagerFactory factory, JdbcWork<T> work) {
        try (EntityManager em = factory.createEntityManager()) {
            em.getTransaction().begin();
            try {
                return work.run(em.unwrap(Connection.class));
            } catch (SQLException failure) {
                throw new IllegalStateException("Cannot run test query", failure);
            } finally {
                em.getTransaction().rollback();
            }
        }
    }
}
