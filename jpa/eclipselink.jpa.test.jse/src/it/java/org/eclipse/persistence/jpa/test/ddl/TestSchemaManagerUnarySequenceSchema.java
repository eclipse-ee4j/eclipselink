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
import jakarta.persistence.SchemaManager;
import java.sql.Connection;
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
import org.eclipse.persistence.jpa.JpaEntityManagerFactory;
import org.eclipse.persistence.jpa.test.ddl.model.SequencedRecord;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.jpa.test.framework.PUPropertiesProvider;
import org.eclipse.persistence.sequencing.UnaryTableSequence;
import org.eclipse.persistence.sessions.SessionCustomizer;
import org.junit.After;
import org.junit.Assert;
import org.junit.Assume;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

/**
 * Every {@link SchemaManager} operation must use the table of a {@link UnaryTableSequence} in the schema of the
 * sequence, and leave a table of the same name in the connection's default schema alone.
 * (eclipse-ee4j/eclipselink#3103)
 */
@RunWith(EmfRunner.class)
public class TestSchemaManagerUnarySequenceSchema implements PUPropertiesProvider {
    private static final String SCHEMA = "TS3103U_"
            + UUID.randomUUID().toString().replace("-", "").substring(0, 6).toLowerCase(Locale.ROOT);
    private static final String TABLE = "SM_UNARY_SCHEMA_SEQ";
    private static final String COUNTER_TABLE = SCHEMA + "." + TABLE;
    private static final String COUNTER = "SEQ_COUNT";
    private static final long UNRELATED = 777L;

    @Emf(name = "UnarySchemaNamed", classes = SequencedRecord.class, createTables = DDLGen.NONE)
    private EntityManagerFactory named;

    @Emf(name = "UnarySchemaDefault", classes = SequencedRecord.class, createTables = DDLGen.NONE)
    private EntityManagerFactory asDefault;

    // The sequence refers to the default sequence, which is a unary sequence of another name.
    @Emf(name = "UnarySchemaReference", classes = SequencedRecord.class, createTables = DDLGen.NONE)
    private EntityManagerFactory reference;

    // The schema comes from the login's default table qualifier, not from the sequence.
    @Emf(name = "UnarySchemaDefaultQualifier", classes = SequencedRecord.class, createTables = DDLGen.NONE)
    private EntityManagerFactory defaultQualifier;

    // The schema is part of the sequence name.
    @Emf(name = "UnarySchemaInline", classes = SequencedRecord.class, createTables = DDLGen.NONE)
    private EntityManagerFactory inline;

    // As above, and nothing else is in the schema.
    @Emf(name = "UnarySchemaInlineOnly", classes = SequencedRecord.class, createTables = DDLGen.NONE)
    private EntityManagerFactory inlineOnly;

    private EntityManagerFactory used;

    @Override
    public Map<String, Object> getAdditionalPersistenceProperties(String puName) {
        SessionCustomizer customizer = session -> {
            var login = session.getLogin();
            var descriptor = session.getDescriptor(SequencedRecord.class);
            descriptor.setSequenceNumberName(TABLE);
            if ("UnarySchemaDefaultQualifier".equals(puName)) {
                login.setTableQualifier(SCHEMA);
                login.addSequence(new UnaryTableSequence(TABLE, 1, COUNTER));
                return;
            }
            if (!"UnarySchemaInlineOnly".equals(puName)) {
                descriptor.setTableQualifier(SCHEMA);
            }
            if (puName.startsWith("UnarySchemaInline")) {
                descriptor.setSequenceNumberName(COUNTER_TABLE);
                login.addSequence(new UnaryTableSequence(COUNTER_TABLE, 1, COUNTER));
                return;
            }
            String name = "UnarySchemaReference".equals(puName) ? "SM_UNARY_OTHER" : TABLE;
            UnaryTableSequence sequence = new UnaryTableSequence(name, 1, COUNTER);
            sequence.setQualifier(SCHEMA);
            if ("UnarySchemaNamed".equals(puName)) {
                login.addSequence(sequence);
            } else {
                login.setDefaultSequence(sequence);
            }
        };
        return Map.of(PersistenceUnitProperties.SESSION_CUSTOMIZER, customizer,
                "eclipselink.cache.shared.default", "false");
    }

    @Before
    public void checkPlatform() {
        Assume.assumeFalse("Oracle schemas are users and are not created by CREATE SCHEMA", platform(named).isOracle());
        Assert.assertFalse("A table " + TABLE + " exists in the default schema; refusing to run", exists(named, TABLE));
    }

    @After
    public void cleanUp() {
        if (used == null) {
            return;
        }
        execute(used, "DROP TABLE " + TABLE);
        if (platform(used).isMySQL() || platform(used).isMariaDB()) {
            execute(used, "DROP DATABASE IF EXISTS " + SCHEMA);
            return;
        }
        // drop() empties the counter table but keeps it, and with it the schema. The entity table is left after a failure.
        for (String table : List.of(COUNTER_TABLE, SCHEMA + ".SM_TSEQ_USER", "SM_TSEQ_USER")) {
            if (exists(used, table)) {
                execute(used, "DROP TABLE " + table);
            }
        }
        execute(used, "DROP SCHEMA " + SCHEMA + (platform(used).isSQLServer() ? "" : " RESTRICT"));
    }

    @Test
    public void namedSequence() {
        assertUsesOwnSchema(named, List.of(UNRELATED));
    }

    @Test
    public void namedSequenceBesideEmptyTable() {
        assertUsesOwnSchema(named, List.of());
    }

    @Test
    public void defaultSequence() {
        assertUsesOwnSchema(asDefault, List.of(UNRELATED));
    }

    @Test
    public void referenceToDefaultSequence() {
        assertUsesOwnSchema(reference, List.of(UNRELATED));
    }

    @Test
    public void sequenceInDefaultQualifier() {
        assertUsesOwnSchema(defaultQualifier, List.of(UNRELATED));
    }

    @Test
    public void sequenceNamedWithSchema() {
        assertUsesOwnSchema(inline, List.of(UNRELATED));
    }

    // create(true) must create the schema that only the sequence name mentions.
    @Test
    public void onlySequenceNamedWithSchema() {
        assertUsesOwnSchema(inlineOnly, List.of(UNRELATED));
    }

    private void assertUsesOwnSchema(EntityManagerFactory factory, List<Long> unrelated) {
        execute(factory, "CREATE TABLE " + TABLE + " (" + COUNTER + " INTEGER NOT NULL)");
        used = factory;
        for (Long value : unrelated) {
            execute(factory, "INSERT INTO " + TABLE + " (" + COUNTER + ") VALUES (" + value + ")");
        }
        SchemaManager schemaManager = factory.getSchemaManager();

        schemaManager.create(true);
        assertCounters("create(true)", factory, unrelated, List.of(0L));
        Assert.assertEquals(1L, persist(factory));
        assertCounters("persist", factory, unrelated, List.of(1L));

        schemaManager.create(false);
        assertCounters("create(false) with an existing counter", factory, unrelated, List.of(1L));

        schemaManager.truncate();
        assertCounters("truncate()", factory, unrelated, List.of(1L));
        Assert.assertEquals(2L, persist(factory));

        schemaManager.drop(false);
        assertCounters("drop(false)", factory, unrelated, List.of());

        schemaManager.create(false);
        assertCounters("create(false) after drop(false)", factory, unrelated, List.of(0L));
        Assert.assertEquals(1L, persist(factory));

        // As drop-and-create-tables does: drops and creates the table itself
        new org.eclipse.persistence.tools.schemaframework.SchemaManager(
                ((JpaEntityManagerFactory) factory).getDatabaseSession()).replaceSequences();
        assertCounters("replaceSequences()", factory, unrelated, List.of(0L));

        schemaManager.drop(true);
        assertCounters("drop(true)", factory, unrelated, List.of());
    }

    private static void assertCounters(String operation, EntityManagerFactory factory, List<Long> unrelated, List<Long> own) {
        Assert.assertEquals(operation + " must not touch " + TABLE + " in the default schema",
                unrelated, counters(factory, TABLE));
        Assert.assertEquals("Counter after " + operation, own, counters(factory, COUNTER_TABLE));
    }

    private static DatabasePlatform platform(EntityManagerFactory factory) {
        return ((JpaEntityManagerFactory) factory).getDatabaseSession().getPlatform();
    }

    private static long persist(EntityManagerFactory factory) {
        SequencedRecord entity = new SequencedRecord();
        factory.runInTransaction(em -> em.persist(entity));
        return entity.id;
    }

    // The values in the table, or null if there is no such table, which no expected list equals.
    private static List<Long> counters(EntityManagerFactory factory, String table) {
        try (EntityManager em = factory.createEntityManager()) {
            em.getTransaction().begin();
            // A failed query can abort the transaction (PostgreSQL), so it is always rolled back.
            try (Statement statement = em.unwrap(Connection.class).createStatement();
                 ResultSet rows = statement.executeQuery("SELECT " + COUNTER + " FROM " + table)) {
                List<Long> values = new ArrayList<>();
                while (rows.next()) {
                    values.add(rows.getLong(1));
                }
                return values;
            } catch (SQLException missing) {
                return null;
            } finally {
                em.getTransaction().rollback();
            }
        }
    }

    private static boolean exists(EntityManagerFactory factory, String table) {
        try (EntityManager em = factory.createEntityManager()) {
            em.getTransaction().begin();
            try (Statement statement = em.unwrap(Connection.class).createStatement();
                 ResultSet ignored = statement.executeQuery("SELECT * FROM " + table)) {
                return true;
            } catch (SQLException missing) {
                return false;
            } finally {
                em.getTransaction().rollback();
            }
        }
    }

    private static void execute(EntityManagerFactory factory, String sql) {
        factory.runInTransaction(em -> {
            try (Statement statement = em.unwrap(Connection.class).createStatement()) {
                statement.execute(sql);
            } catch (SQLException failure) {
                throw new IllegalStateException("Cannot run " + sql, failure);
            }
        });
    }
}
