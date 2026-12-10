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
import org.eclipse.persistence.internal.databaseaccess.DatabasePlatform;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.jpa.JpaEntityManagerFactory;
import org.eclipse.persistence.jpa.test.ddl.model.generator.DefaultsGeneratorRecord;
import org.eclipse.persistence.jpa.test.ddl.model.generator.GeneratorSchema;
import org.eclipse.persistence.jpa.test.ddl.model.generator.OwnedGeneratorRecord;
import org.eclipse.persistence.jpa.test.ddl.model.generator.SharedGeneratorRecord;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.sequencing.DefaultSequence;
import org.eclipse.persistence.sequencing.Sequence;
import org.eclipse.persistence.sequencing.TableSequence;
import org.eclipse.persistence.tools.schemaframework.SchemaManager;
import org.junit.After;
import org.junit.Assert;
import org.junit.Assume;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

/**
 * A table generator that names a schema but not a table keeps its counter in that schema's default sequence
 * table, which other applications may share. {@link jakarta.persistence.SchemaManager#drop(boolean) drop(true)}
 * removes only this unit's counter from it, as {@code drop(false)} does; a generator table the unit declares
 * itself is dropped. (eclipse-ee4j/eclipselink#3076)
 * <p>
 * The shared default table case and the declared table case were reported by Robert Patrick in the
 * review of eclipse-ee4j/eclipselink#3089.
 * <p>
 * The schema must not exist before a test. Each test creates it, as another application would have,
 * and removes it with everything in it afterwards.
 */
@RunWith(EmfRunner.class)
public class TestSchemaManagerGeneratorTable {
    private static final String SCHEMA = GeneratorSchema.NAME;
    private static final String OTHER_COUNTER = "SM_BILLING";
    private static final String UNRELATED = "SM_UNRELATED";

    @Emf(name = "GeneratorShared", classes = {SharedGeneratorRecord.class}, createTables = DDLGen.NONE)
    private EntityManagerFactory shared;

    @Emf(name = "GeneratorOwned", classes = {OwnedGeneratorRecord.class}, createTables = DDLGen.NONE)
    private EntityManagerFactory owned;

    @Emf(name = "GeneratorDefaults", classes = {DefaultsGeneratorRecord.class}, createTables = DDLGen.NONE,
            mappingFiles = {"META-INF/generator-schema-defaults.xml"})
    private EntityManagerFactory defaults;

    private boolean ownsSchema;

    @Before
    public void checkSchema() {
        Assert.assertNotNull("The factories must be injected", shared);
        Assume.assumeFalse("Oracle schemas are users and are not created by CREATE SCHEMA", platform().isOracle());
        Assert.assertFalse("Schema " + SCHEMA + " already exists; refusing to touch it", schemaExists());
        ownsSchema = true;
        // The schema is shared with other applications, so it exists before this unit's tables are created.
        execute((schemaIsADatabase() ? "CREATE DATABASE " : "CREATE SCHEMA ") + SCHEMA);
    }

    @After
    public void cleanUp() {
        if (!ownsSchema) {
            return;
        }
        for (EntityManagerFactory emf : List.of(shared, owned, defaults)) {
            try {
                emf.getSchemaManager().drop(true);
            } catch (RuntimeException ignored) {
                // Removed below if it is still there.
            }
        }
        List<String> tables = new ArrayList<>(List.of(UNRELATED, "SM_OWNED_SEQ", "SM_DEFAULTS_GEN_RECORD"));
        tables.add(platform().getDefaultSequenceTableName());
        for (String table : tables) {
            if (tableExists(table)) {
                execute("DROP TABLE " + SCHEMA + "." + table);
            }
        }
        if (schemaExists()) {
            if (schemaIsADatabase()) {
                execute("DROP DATABASE " + SCHEMA);
            } else if (platform().isDB2() || platform().isDerby()) {
                execute("DROP SCHEMA " + SCHEMA + " RESTRICT");
            } else {
                execute("DROP SCHEMA " + SCHEMA);
            }
        }
        Assert.assertFalse("The test must leave no schema " + SCHEMA, schemaExists());
    }

    /**
     * The reviewer's first case: drop(true) must not drop the shared default sequence table.
     */
    @Test
    public void dropTrueKeepsOtherCountersInASharedDefaultGeneratorTable() {
        TableSequence sequence = createWithOtherCounter(shared, new SharedGeneratorRecord("one"));

        shared.getSchemaManager().drop(true);

        assertOtherCounterKept(sequence, "SM_ORDERS");
    }

    @Test
    public void dropFalseKeepsOtherCountersInASharedDefaultGeneratorTable() {
        TableSequence sequence = createWithOtherCounter(shared, new SharedGeneratorRecord("one"));

        shared.getSchemaManager().drop(false);

        assertOtherCounterKept(sequence, "SM_ORDERS");
    }

    /**
     * A schema taken from the persistence unit defaults, with no generator declared, is not a declared table either.
     */
    @Test
    public void dropTrueKeepsOtherCountersInADefaultGeneratorTableInTheUnitsDefaultSchema() {
        TableSequence sequence = createWithOtherCounter(defaults, new DefaultsGeneratorRecord("one"));

        defaults.getSchemaManager().drop(true);

        assertOtherCounterKept(sequence, sequence(defaults).getName());
        Assert.assertFalse("drop(true) must drop the entity table", tableExists("SM_DEFAULTS_GEN_RECORD"));
    }

    /**
     * After drop(true) kept the shared table, create(true) seeds this unit's counter again next to the other one.
     */
    @Test
    public void createTrueAfterDropTrueReseedsTheCounterInTheSharedTable() {
        TableSequence sequence = createWithOtherCounter(shared, new SharedGeneratorRecord("one"));
        shared.getSchemaManager().drop(true);

        shared.getSchemaManager().create(true);
        persist(shared, new SharedGeneratorRecord("two"));

        Assert.assertEquals(712L, counter(sequence, OTHER_COUNTER).longValue());
        Assert.assertNotNull("create(true) must seed the unit's counter again", counter(sequence, "SM_ORDERS"));
    }

    /**
     * A drop script must not drop the shared default sequence table either.
     */
    @Test
    public void dropScriptDoesNotDropASharedDefaultGeneratorTable() {
        TableSequence sequence = sequence(shared);
        SchemaManager manager = new SchemaManager(((JpaEntityManagerFactory) shared).getDatabaseSession());
        manager.setCreateDatabaseSchemas(true);
        StringWriter script = new StringWriter();
        manager.outputDDLToWriter(script);
        manager.dropDefaultTables();

        String drop = script.toString().toUpperCase(Locale.ROOT).replace("\"", "").replace("`", "");
        String table = (SCHEMA + "." + platform().getDefaultSequenceTableName()).toUpperCase(Locale.ROOT);
        Assert.assertFalse("The drop script must not drop " + table + ":\n" + script,
                drop.matches("(?s).*DROP TABLE (IF EXISTS )?" + java.util.regex.Pattern.quote(table) + "\\b.*"));
        Assert.assertTrue("The drop script must remove the unit's counter:\n" + script,
                drop.contains("DELETE FROM") && drop.contains("'SM_ORDERS'"));
        Assert.assertNotNull(sequence);
    }

    /**
     * The reviewer's second case: a generator table the unit declares is its own and drop(true) drops it.
     */
    @Test
    public void dropTrueDropsADeclaredGeneratorTable() {
        owned.getSchemaManager().create(true);
        persist(owned, new OwnedGeneratorRecord("one"));
        Assert.assertTrue(tableExists("SM_OWNED_SEQ"));

        owned.getSchemaManager().drop(true);

        Assert.assertFalse("drop(true) must drop the declared generator table", tableExists("SM_OWNED_SEQ"));
    }

    // Creates the unit's tables, persists one entity, then adds another application's counter to the
    // same sequence table and an unrelated table to the schema.
    private TableSequence createWithOtherCounter(EntityManagerFactory emf, Object entity) {
        emf.getSchemaManager().create(true);
        persist(emf, entity);
        TableSequence sequence = sequence(emf);
        Assert.assertEquals("The generator must use a table in " + SCHEMA, SCHEMA.toUpperCase(Locale.ROOT),
                sequence.getQualifier().toUpperCase(Locale.ROOT));
        execute("INSERT INTO " + sequence.getQualifiedTableName() + " (" + sequence.getNameFieldName() + ", "
                + sequence.getCounterFieldName() + ") VALUES ('" + OTHER_COUNTER + "', 712)");
        execute("CREATE TABLE " + SCHEMA + "." + UNRELATED + " (ID INTEGER NOT NULL)");
        return sequence;
    }

    private void assertOtherCounterKept(TableSequence sequence, String ownCounter) {
        Assert.assertTrue("The shared sequence table " + sequence.getQualifiedTableName() + " must survive",
                tableExists(sequence.getTableName()));
        Assert.assertEquals("Another application's counter must survive", 712L,
                counter(sequence, OTHER_COUNTER).longValue());
        Assert.assertNull("The unit's own counter must be removed", counter(sequence, ownCounter));
        Assert.assertTrue("An unrelated table in the schema must survive", tableExists(UNRELATED));
    }

    private static TableSequence sequence(EntityManagerFactory emf) {
        AbstractSession session = session(emf);
        Class<?> type = session.getDescriptors().keySet().iterator().next();
        Sequence sequence = session.getDescriptor(type).getSequence();
        if (sequence instanceof DefaultSequence defaultSequence) {
            sequence = defaultSequence.getDefaultSequence();
        }
        return (TableSequence) sequence;
    }

    private Number counter(TableSequence sequence, String name) {
        return query("SELECT " + sequence.getCounterFieldName() + " FROM " + sequence.getQualifiedTableName()
                + " WHERE " + sequence.getNameFieldName() + " = '" + name + "'");
    }

    private static AbstractSession session(EntityManagerFactory emf) {
        return (AbstractSession) ((JpaEntityManagerFactory) emf).getDatabaseSession();
    }

    // On MySQL and MariaDB a schema is a database.
    private boolean schemaIsADatabase() {
        return platform().isMySQL() || platform().isMariaDB();
    }

    private DatabasePlatform platform() {
        return session(shared).getPlatform();
    }

    private static void persist(EntityManagerFactory emf, Object entity) {
        try (EntityManager em = emf.createEntityManager()) {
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

    private interface Work<T> {
        T run(Connection connection) throws SQLException;
    }

    private <T> T withConnection(Work<T> work) {
        try (EntityManager em = shared.createEntityManager()) {
            em.getTransaction().begin();
            try {
                T result = work.run(em.unwrap(Connection.class));
                em.getTransaction().commit();
                return result;
            } catch (SQLException failure) {
                throw new IllegalStateException(failure.getMessage(), failure);
            } finally {
                if (em.getTransaction().isActive()) {
                    em.getTransaction().rollback();
                }
            }
        }
    }

    private void execute(String sql) {
        withConnection(connection -> {
            try (Statement statement = connection.createStatement()) {
                statement.execute(sql);
            }
            return null;
        });
    }

    private Number query(String sql) {
        return withConnection(connection -> {
            try (Statement statement = connection.createStatement(); ResultSet rows = statement.executeQuery(sql)) {
                return rows.next() ? (Number) rows.getObject(1) : null;
            }
        });
    }

    private String identifier(DatabaseMetaData md, String name) throws SQLException {
        if (md.storesLowerCaseIdentifiers()) {
            return name.toLowerCase(Locale.ROOT);
        }
        return md.storesUpperCaseIdentifiers() ? name.toUpperCase(Locale.ROOT) : name;
    }

    private boolean schemaExists() {
        return withConnection(connection -> {
            DatabaseMetaData md = connection.getMetaData();
            String name = identifier(md, SCHEMA);
            if (schemaIsADatabase()) {
                try (ResultSet catalogs = md.getCatalogs()) {
                    while (catalogs.next()) {
                        if (catalogs.getString(1).equalsIgnoreCase(name)) {
                            return true;
                        }
                    }
                    return false;
                }
            }
            try (ResultSet schemas = md.getSchemas(null, name)) {
                return schemas.next();
            }
        });
    }

    private boolean tableExists(String table) {
        return withConnection(connection -> {
            DatabaseMetaData md = connection.getMetaData();
            String schema = identifier(md, SCHEMA);
            String name = identifier(md, table);
            try (ResultSet tables = schemaIsADatabase() ? md.getTables(schema, null, name, null)
                    : md.getTables(null, schema, name, null)) {
                return tables.next();
            }
        });
    }
}
