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
import org.eclipse.persistence.internal.databaseaccess.DatabasePlatform;
import org.eclipse.persistence.config.PersistenceUnitProperties;
import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.jpa.JpaEntityManagerFactory;
import org.eclipse.persistence.jpa.test.ddl.model.CreateDropRecord;
import org.eclipse.persistence.jpa.test.ddl.model.SchemaCreateDropRecord;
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
 * {@link jakarta.persistence.SchemaManager#create(boolean)} and {@link jakarta.persistence.SchemaManager#drop(boolean)}
 * always create or drop the persistence unit's tables; the flag only controls whether database schemas are
 * created or dropped as well. (eclipse-ee4j/eclipselink#3076)
 * <p>
 * The named-schema tests use a schema whose name is unique to this run, so they can never touch an existing
 * schema (on MySQL and MariaDB a schema is a whole database). Each one fails fast if that schema already exists,
 * and drops it afterwards only if the test created it.
 */
@RunWith(EmfRunner.class)
public class TestSchemaManagerCreateDrop implements PUPropertiesProvider {
    private static final String TABLE = "SM_CREATE_DROP_RECORD";
    private static final String SCHEMA = "SM3076_"
            + UUID.randomUUID().toString().replace("-", "").substring(0, 8).toUpperCase(Locale.ROOT);
    private static final String SCHEMA_TABLE = "SM_SCHEMA_RECORD";

    @Emf(name = "CreateDropDefaultSchema", classes = {CreateDropRecord.class}, createTables = DDLGen.NONE)
    private EntityManagerFactory plain;

    @Emf(name = "CreateDropNamedSchema", classes = {SchemaCreateDropRecord.class}, createTables = DDLGen.NONE)
    private EntityManagerFactory named;

    // Set by useNamedSchema() once a test has checked that the run-unique schema does not exist yet.
    private boolean ownsSchema;

    // The run-unique schema is set on the descriptor, so the entity mapping names no fixed schema.
    @Override
    public Map<String, Object> getAdditionalPersistenceProperties(String puName) {
        if (!"CreateDropNamedSchema".equals(puName)) {
            return null;
        }
        SessionCustomizer qualify = session -> {
            ClassDescriptor descriptor = session.getDescriptor(SchemaCreateDropRecord.class);
            descriptor.setTableQualifier(SCHEMA);
        };
        return Map.<String, Object>of(PersistenceUnitProperties.SESSION_CUSTOMIZER, qualify);
    }

    // Only this PU's own test table in the default schema is dropped here; the named schema is not touched.
    @Before
    public void startClean() {
        Assert.assertNotNull("The factory must be injected", plain);
        Assert.assertNotNull("The factory must be injected", named);
        plain.getSchemaManager().drop(false);
        Assert.assertFalse(tableExists(plain, null, TABLE));
    }

    @After
    public void cleanUp() {
        plain.getSchemaManager().drop(false);
        if (ownsSchema) {
            named.getSchemaManager().drop(true);
            // drop(true) never drops a MySQL or MariaDB database; remove the one this test created.
            if (schemasAreCatalogs(named) && schemaExists(named, SCHEMA)) {
                dropDatabase(named, SCHEMA);
            }
        }
    }

    @Test
    public void createFalseCreatesTables() {
        plain.getSchemaManager().create(false);
        Assert.assertTrue("create(false) must create the tables", tableExists(plain, null, TABLE));
        persist(plain, new CreateDropRecord(1L, "created"));
    }

    @Test
    public void dropFalseDropsTables() {
        plain.getSchemaManager().create(false);
        Assert.assertTrue(tableExists(plain, null, TABLE));
        plain.getSchemaManager().drop(false);
        Assert.assertFalse("drop(false) must drop the tables", tableExists(plain, null, TABLE));
    }

    @Test
    public void createTrueCreatesTablesWithoutSchema() {
        plain.getSchemaManager().create(true);
        Assert.assertTrue("create(true) must create the tables", tableExists(plain, null, TABLE));
        plain.getSchemaManager().drop(true);
        Assert.assertFalse("drop(true) must drop the tables", tableExists(plain, null, TABLE));
    }

    @Test
    public void createTrueCreatesSchemaAndDropTrueDropsIt() {
        useNamedSchema();
        named.getSchemaManager().create(true);
        Assert.assertTrue("create(true) must create the schema", schemaExists(named, SCHEMA));
        Assert.assertTrue("create(true) must create the tables", tableExists(named, SCHEMA, SCHEMA_TABLE));
        persist(named, new SchemaCreateDropRecord(1L, "created"));

        named.getSchemaManager().drop(true);
        Assert.assertFalse("drop(true) must drop the tables", tableExists(named, SCHEMA, SCHEMA_TABLE));
        assertDropTrueDroppedSchema("drop(true)");
    }

    @Test
    public void dropFalseLeavesSchema() {
        useNamedSchema();
        named.getSchemaManager().create(true);
        Assert.assertTrue(schemaExists(named, SCHEMA));

        named.getSchemaManager().drop(false);
        Assert.assertFalse("drop(false) must drop the tables", tableExists(named, SCHEMA, SCHEMA_TABLE));
        Assert.assertTrue("drop(false) must leave the schema", schemaExists(named, SCHEMA));
    }

    @Test
    public void createFalseUsesExistingSchema() {
        useNamedSchema();
        named.getSchemaManager().create(true);
        named.getSchemaManager().drop(false);
        Assert.assertTrue(schemaExists(named, SCHEMA));

        named.getSchemaManager().create(false);
        Assert.assertTrue("create(false) must create the tables in the existing schema",
                tableExists(named, SCHEMA, SCHEMA_TABLE));
        persist(named, new SchemaCreateDropRecord(2L, "existing schema"));
    }

    // create(true) only attempts to create schemas: a schema that already exists must not stop
    // the tables in it from being created.
    @Test
    public void createTrueUsesExistingSchema() {
        useNamedSchema();
        named.getSchemaManager().create(true);
        named.getSchemaManager().drop(false);
        Assert.assertTrue(schemaExists(named, SCHEMA));

        named.getSchemaManager().create(true);
        Assert.assertTrue("create(true) must create the tables in an existing schema",
                tableExists(named, SCHEMA, SCHEMA_TABLE));
        persist(named, new SchemaCreateDropRecord(3L, "existing schema, create(true)"));
    }

    @Test
    public void repeatedCreateAndDropWithSchemas() {
        useNamedSchema();
        for (int i = 0; i < 2; i++) {
            named.getSchemaManager().create(true);
            Assert.assertTrue("Pass " + i + ": create(true) must create the tables",
                    tableExists(named, SCHEMA, SCHEMA_TABLE));
            named.getSchemaManager().drop(true);
            assertDropTrueDroppedSchema("Pass " + i + ": drop(true)");
        }
    }

    // drop(true) drops the schema, except on MySQL and MariaDB, where the schema is a whole database that
    // may hold objects the unit does not map, and is never dropped.
    private void assertDropTrueDroppedSchema(String operation) {
        if (schemasAreCatalogs(named)) {
            Assert.assertTrue(operation + " must not drop a MySQL or MariaDB database", schemaExists(named, SCHEMA));
        } else {
            Assert.assertFalse(operation + " must drop the schema", schemaExists(named, SCHEMA));
        }
    }

    private static void dropDatabase(EntityManagerFactory factory, String database) {
        try (EntityManager em = factory.createEntityManager()) {
            em.getTransaction().begin();
            try (Statement statement = em.unwrap(Connection.class).createStatement()) {
                statement.execute("DROP DATABASE " + database);
            } catch (SQLException failure) {
                throw new IllegalStateException("Cannot drop test database " + database, failure);
            } finally {
                em.getTransaction().rollback();
            }
        }
    }

    // On Oracle a schema is a database user, which CREATE SCHEMA does not create, so schema DDL
    // is not checked there. Elsewhere the test refuses to run against a schema it did not create.
    private void useNamedSchema() {
        Assume.assumeFalse("Oracle schemas are users and are not created by CREATE SCHEMA", platform(named).isOracle());
        Assert.assertFalse("Schema " + SCHEMA + " already exists; refusing to create or drop it", schemaExists(named, SCHEMA));
        ownsSchema = true;
    }

    private static DatabasePlatform platform(EntityManagerFactory factory) {
        return ((JpaEntityManagerFactory) factory).getDatabaseSession().getPlatform();
    }

    // MySQL and MariaDB treat a schema as a database, which JDBC reports as a catalog.
    private static boolean schemasAreCatalogs(EntityManagerFactory factory) {
        return platform(factory).isMySQL() || platform(factory).isMariaDB();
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

    private static boolean tableExists(EntityManagerFactory factory, String schema, String table) {
        boolean catalogs = schemasAreCatalogs(factory);
        return metadata(factory, md -> {
            String owner = name(md, schema);
            try (ResultSet tables = catalogs
                    ? md.getTables(owner, null, name(md, table), null)
                    : md.getTables(null, owner, name(md, table), null)) {
                return tables.next();
            }
        });
    }

    private static boolean schemaExists(EntityManagerFactory factory, String schema) {
        boolean catalogs = schemasAreCatalogs(factory);
        return metadata(factory, md -> {
            if (catalogs) {
                try (ResultSet names = md.getCatalogs()) {
                    while (names.next()) {
                        if (schema.equalsIgnoreCase(names.getString(1))) {
                            return true;
                        }
                    }
                    return false;
                }
            }
            try (ResultSet schemas = md.getSchemas(null, name(md, schema))) {
                return schemas.next();
            }
        });
    }

    private static String name(DatabaseMetaData md, String name) throws SQLException {
        if (name == null) {
            return null;
        }
        if (md.storesLowerCaseIdentifiers()) {
            return name.toLowerCase(Locale.ROOT);
        }
        return md.storesUpperCaseIdentifiers() ? name.toUpperCase(Locale.ROOT) : name;
    }

    private interface MetadataCheck {
        boolean check(DatabaseMetaData md) throws SQLException;
    }

    private static boolean metadata(EntityManagerFactory factory, MetadataCheck check) {
        try (EntityManager em = factory.createEntityManager()) {
            em.getTransaction().begin();
            try {
                return check.check(em.unwrap(Connection.class).getMetaData());
            } catch (SQLException failure) {
                throw new IllegalStateException("Cannot read database metadata", failure);
            } finally {
                em.getTransaction().rollback();
            }
        }
    }
}
