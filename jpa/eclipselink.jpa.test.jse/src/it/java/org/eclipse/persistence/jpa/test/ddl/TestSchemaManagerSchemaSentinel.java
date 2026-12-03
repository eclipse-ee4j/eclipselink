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
import org.eclipse.persistence.jpa.JpaEntityManagerFactory;
import org.eclipse.persistence.jpa.test.ddl.model.SchemaCreateDropRecord;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.jpa.test.framework.PUPropertiesProvider;
import org.eclipse.persistence.sessions.SessionCustomizer;
import org.junit.After;
import org.junit.Assert;
import org.junit.Assume;
import org.junit.Test;
import org.junit.runner.RunWith;

/**
 * A table the persistence unit does not map, with a row, in the same schema as the unit's tables must survive
 * {@link jakarta.persistence.SchemaManager#drop(boolean) drop(false)} and {@code drop(true)}; {@code drop(true)}
 * keeps a schema that still holds it. On MySQL and MariaDB, where dropping a schema drops a whole database,
 * this is the difference between dropping the unit's tables and dropping someone else's data.
 * (eclipse-ee4j/eclipselink#3076)
 * <p>
 * The schema is unique to the run; the test fails fast if it already exists and removes only what it created.
 */
@RunWith(EmfRunner.class)
public class TestSchemaManagerSchemaSentinel implements PUPropertiesProvider {
    private static final String SCHEMA = "SM3076K_"
            + UUID.randomUUID().toString().replace("-", "").substring(0, 8).toUpperCase(Locale.ROOT);
    private static final String TABLE = "SM_SCHEMA_RECORD";
    private static final String UNRELATED = "SM_UNRELATED";

    @Emf(name = "SchemaSentinel", classes = {SchemaCreateDropRecord.class}, createTables = DDLGen.NONE)
    private EntityManagerFactory emf;

    private boolean ownsSchema;

    @Override
    public Map<String, Object> getAdditionalPersistenceProperties(String puName) {
        SessionCustomizer qualify = session -> session.getDescriptor(SchemaCreateDropRecord.class).setTableQualifier(SCHEMA);
        return Map.<String, Object>of(PersistenceUnitProperties.SESSION_CUSTOMIZER, qualify);
    }

    @After
    public void cleanUp() {
        if (!ownsSchema) {
            return;
        }
        for (String table : new String[] {TABLE, UNRELATED}) {
            if (tableExists(table)) {
                execute("DROP TABLE " + SCHEMA + "." + table);
            }
        }
        if (schemaExists()) {
            execute(platform().getDropDatabaseSchemaString(SCHEMA));
        }
    }

    @Test
    public void dropKeepsUnrelatedTableAndItsSchema() {
        Assume.assumeFalse("Oracle schemas are users and are not created by CREATE SCHEMA", platform().isOracle());
        Assert.assertFalse("Schema " + SCHEMA + " already exists; refusing to touch it", schemaExists());
        ownsSchema = true;

        emf.getSchemaManager().create(true);
        Assert.assertTrue(tableExists(TABLE));
        execute("CREATE TABLE " + SCHEMA + "." + UNRELATED + " (ID INTEGER NOT NULL PRIMARY KEY, NOTE VARCHAR(20))",
                "INSERT INTO " + SCHEMA + "." + UNRELATED + " (ID, NOTE) VALUES (1, 'unrelated')");

        emf.getSchemaManager().drop(false);
        Assert.assertFalse("drop(false) must drop the unit's table", tableExists(TABLE));
        assertUnrelated("drop(false)");

        emf.getSchemaManager().create(false);
        Assert.assertTrue(tableExists(TABLE));
        emf.getSchemaManager().drop(true);
        Assert.assertFalse("drop(true) must drop the unit's table", tableExists(TABLE));
        assertUnrelated("drop(true)");
        Assert.assertTrue("drop(true) must keep a schema that still holds other tables", schemaExists());
    }

    private void assertUnrelated(String operation) {
        Assert.assertTrue(operation + " must not drop the unrelated table", tableExists(UNRELATED));
        Assert.assertEquals(operation + " must not touch the unrelated row", 1L, (long) metadata(md -> {
            try (Statement statement = md.getConnection().createStatement();
                 ResultSet rows = statement.executeQuery(
                         "SELECT COUNT(*) FROM " + SCHEMA + "." + UNRELATED + " WHERE NOTE = 'unrelated'")) {
                rows.next();
                return rows.getLong(1);
            }
        }));
    }

    private DatabasePlatform platform() {
        return ((JpaEntityManagerFactory) emf).getDatabaseSession().getPlatform();
    }

    // MySQL and MariaDB treat a schema as a database, which JDBC reports as a catalog.
    private boolean schemasAreCatalogs() {
        return platform().isMySQL() || platform().isMariaDB();
    }

    private static String stored(DatabaseMetaData md, String name) throws SQLException {
        if (md.storesLowerCaseIdentifiers()) {
            return name.toLowerCase(Locale.ROOT);
        }
        return md.storesUpperCaseIdentifiers() ? name.toUpperCase(Locale.ROOT) : name;
    }

    private boolean schemaExists() {
        boolean catalogs = schemasAreCatalogs();
        return metadata(md -> {
            if (catalogs) {
                try (ResultSet names = md.getCatalogs()) {
                    while (names.next()) {
                        if (SCHEMA.equalsIgnoreCase(names.getString(1))) {
                            return true;
                        }
                    }
                    return false;
                }
            }
            try (ResultSet schemas = md.getSchemas(null, stored(md, SCHEMA))) {
                return schemas.next();
            }
        });
    }

    private boolean tableExists(String table) {
        boolean catalogs = schemasAreCatalogs();
        return metadata(md -> {
            String owner = stored(md, SCHEMA);
            try (ResultSet tables = catalogs
                    ? md.getTables(owner, null, stored(md, table), null)
                    : md.getTables(null, owner, stored(md, table), null)) {
                return tables.next();
            }
        });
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
