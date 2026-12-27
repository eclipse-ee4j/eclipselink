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
// Generated with the assistance of Claude Code (Anthropic)
package org.eclipse.persistence.jpa.test.ddl;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.eclipse.persistence.config.PersistenceUnitProperties;
import org.eclipse.persistence.internal.databaseaccess.DatabasePlatform;
import org.eclipse.persistence.internal.helper.DatabaseTable;
import org.eclipse.persistence.jpa.JpaEntityManagerFactory;
import org.eclipse.persistence.jpa.test.ddl.model.DelimitedSchemaRecord;
import org.eclipse.persistence.jpa.test.ddl.model.ReservedWordRecord;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.jpa.test.framework.PUPropertiesProvider;
import org.eclipse.persistence.sessions.SessionCustomizer;
import org.junit.After;
import org.junit.Assert;
import org.junit.Assume;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

/**
 * {@link jakarta.persistence.SchemaManager} DDL must target the delimited (case-sensitive) schema that runtime SQL
 * uses, never the schema its undelimited spelling folds to. An unrelated table, with a row, in the folded schema
 * must survive create and drop with either flag value. A second entity uses reserved words, delimited, as its
 * table and column names. (eclipse-ee4j/eclipselink#3076)
 * <p>
 * Runs where unquoted identifiers are folded (H2, PostgreSQL, Derby, Db2), so the two spellings name different
 * schemas. Both schema names are unique to the run, each test fails fast if either already exists, and only what
 * the test created is removed.
 */
@RunWith(EmfRunner.class)
public class TestSchemaManagerDelimitedSchema implements PUPropertiesProvider {
    private static final String SUFFIX = UUID.randomUUID().toString().replace("-", "").substring(0, 6).toLowerCase(Locale.ROOT);
    // Mixed case: the delimited name differs from both upper and lower case folding.
    private static final String SCHEMA = "Mx3076_" + SUFFIX;
    private static final String TABLE = "SM_MARK";
    // A reserved word, mapped with delimiters.
    private static final String RESERVED_TABLE = "ORDER";

    @Emf(name = "DelimitedSchema", classes = {DelimitedSchemaRecord.class, ReservedWordRecord.class},
            createTables = DDLGen.NONE)
    private EntityManagerFactory emf;

    private boolean ownsSentinel;
    private boolean ownsSchema;

    @Override
    public Map<String, Object> getAdditionalPersistenceProperties(String puName) {
        SessionCustomizer delimit = session -> {
            for (Class<?> entity : new Class<?>[] {DelimitedSchemaRecord.class, ReservedWordRecord.class}) {
                for (DatabaseTable table : session.getDescriptor(entity).getTables()) {
                    table.setTableQualifier(SCHEMA);
                    table.setUseDelimiters(true);
                }
            }
        };
        return Map.<String, Object>of(PersistenceUnitProperties.SESSION_CUSTOMIZER, delimit);
    }

    @Before
    public void createSentinel() {
        Assert.assertNotNull("The factory must be injected", emf);
        DatabasePlatform platform = ((JpaEntityManagerFactory) emf).getDatabaseSession().getPlatform();
        Assume.assumeFalse("Oracle schemas are users and are not created by CREATE SCHEMA", platform.isOracle());
        Assume.assumeTrue("Unquoted identifiers must be folded so the two spellings name different schemas",
                metadata(md -> md.storesUpperCaseIdentifiers() || md.storesLowerCaseIdentifiers()));
        Assert.assertFalse("Schema " + SCHEMA + " (folded) already exists; refusing to touch it", schemaExists(false));
        Assert.assertFalse("Schema \"" + SCHEMA + "\" already exists; refusing to touch it", schemaExists(true));

        // The unrelated sentinel: the folded schema, the same table name, and a row.
        ownsSentinel = true;
        execute("CREATE SCHEMA " + SCHEMA,
                "CREATE TABLE " + SCHEMA + "." + quote(TABLE) + " (RECORD_ID INTEGER NOT NULL PRIMARY KEY, RECORD_VALUE VARCHAR(20))",
                "INSERT INTO " + SCHEMA + "." + quote(TABLE) + " VALUES (1, 'sentinel')");
        assertSentinel();
    }

    @After
    public void cleanUp() {
        if (ownsSchema) {
            for (String table : new String[] {TABLE, RESERVED_TABLE}) {
                if (tableExists(true, table)) {
                    execute("DROP TABLE " + quote(SCHEMA) + "." + quote(table));
                }
            }
            if (schemaExists(true)) {
                execute(platform().getDropDatabaseSchemaString(quote(SCHEMA)));
            }
        }
        if (ownsSentinel) {
            if (tableExists(false)) {
                execute("DROP TABLE " + SCHEMA + "." + quote(TABLE));
            }
            if (schemaExists(false)) {
                execute(platform().getDropDatabaseSchemaString(SCHEMA));
            }
        }
    }

    @Test
    public void createFalseAndDropFalseUseTheDelimitedSchema() {
        ownsSchema = true;
        execute("CREATE SCHEMA " + quote(SCHEMA));

        emf.getSchemaManager().create(false);
        Assert.assertTrue("create(false) must create the table in the delimited schema", tableExists(true));
        Assert.assertTrue("create(false) must create the reserved-word table", tableExists(true, RESERVED_TABLE));
        persist(new DelimitedSchemaRecord(10L, "mapped"));
        persist(new ReservedWordRecord(11L, "reserved"));
        assertSentinel();

        emf.getSchemaManager().drop(false);
        Assert.assertFalse("drop(false) must drop the table in the delimited schema", tableExists(true));
        Assert.assertFalse("drop(false) must drop the reserved-word table", tableExists(true, RESERVED_TABLE));
        Assert.assertTrue("drop(false) must leave the delimited schema", schemaExists(true));
        assertSentinel();
    }

    @Test
    public void createTrueAndDropTrueUseTheDelimitedSchema() {
        ownsSchema = true;
        emf.getSchemaManager().create(true);
        Assert.assertTrue("create(true) must create the delimited schema", schemaExists(true));
        Assert.assertTrue("create(true) must create the table in the delimited schema", tableExists(true));
        Assert.assertTrue("create(true) must create the reserved-word table", tableExists(true, RESERVED_TABLE));
        persist(new DelimitedSchemaRecord(20L, "mapped"));
        persist(new ReservedWordRecord(21L, "reserved"));
        assertSentinel();

        emf.getSchemaManager().drop(true);
        Assert.assertFalse("drop(true) must drop the table in the delimited schema", tableExists(true));
        Assert.assertFalse("drop(true) must drop the delimited schema", schemaExists(true));
        assertSentinel();
    }

    // The sentinel table and its row must be untouched.
    private void assertSentinel() {
        Assert.assertTrue("The unrelated schema " + SCHEMA + " must survive", schemaExists(false));
        Assert.assertTrue("The unrelated table " + SCHEMA + "." + TABLE + " must survive", tableExists(false));
        Assert.assertEquals("The unrelated row must survive", 1L, metadata(md -> {
            try (Statement statement = md.getConnection().createStatement();
                 ResultSet rows = statement.executeQuery("SELECT COUNT(*) FROM " + SCHEMA + "." + quote(TABLE)
                         + " WHERE RECORD_VALUE = 'sentinel'")) {
                rows.next();
                return rows.getLong(1);
            }
        }).longValue());
    }

    private DatabasePlatform platform() {
        return ((JpaEntityManagerFactory) emf).getDatabaseSession().getPlatform();
    }

    private String quote(String name) {
        return platform().getStartDelimiter() + name + platform().getEndDelimiter();
    }

    // The schema name as the database stores it: exactly as written when delimited, else folded.
    private static String stored(DatabaseMetaData md, String name, boolean delimited) throws SQLException {
        if (delimited) {
            return name;
        }
        return md.storesLowerCaseIdentifiers() ? name.toLowerCase(Locale.ROOT) : name.toUpperCase(Locale.ROOT);
    }

    private boolean schemaExists(boolean delimited) {
        return metadata(md -> {
            try (ResultSet schemas = md.getSchemas(null, stored(md, SCHEMA, delimited))) {
                return schemas.next();
            }
        });
    }

    private boolean tableExists(boolean delimited) {
        return tableExists(delimited, TABLE);
    }

    private boolean tableExists(boolean delimited, String table) {
        return metadata(md -> {
            try (ResultSet tables = md.getTables(null, stored(md, SCHEMA, delimited), table, null)) {
                return tables.next();
            }
        });
    }

    private void persist(Object entity) {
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

    private void execute(String... statements) {
        try (EntityManager em = emf.createEntityManager()) {
            em.getTransaction().begin();
            try (Statement statement = em.unwrap(Connection.class).createStatement()) {
                for (String sql : statements) {
                    statement.execute(sql);
                }
                em.getTransaction().commit();
            } catch (SQLException failure) {
                throw new IllegalStateException("Cannot run test DDL", failure);
            } finally {
                if (em.getTransaction().isActive()) {
                    em.getTransaction().rollback();
                }
            }
        }
    }

    private interface MetadataQuery<T> {
        T query(DatabaseMetaData md) throws SQLException;
    }

    private <T> T metadata(MetadataQuery<T> query) {
        try (EntityManager em = emf.createEntityManager()) {
            em.getTransaction().begin();
            try {
                return query.query(em.unwrap(Connection.class).getMetaData());
            } catch (SQLException failure) {
                throw new IllegalStateException("Cannot read database metadata", failure);
            } finally {
                em.getTransaction().rollback();
            }
        }
    }
}
