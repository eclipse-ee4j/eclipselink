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
import jakarta.persistence.Persistence;
import jakarta.persistence.PersistenceException;
import jakarta.persistence.SchemaManager;
import jakarta.persistence.SchemaValidationException;
import java.io.File;
import java.net.MalformedURLException;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import org.eclipse.persistence.config.PersistenceUnitProperties;
import org.eclipse.persistence.internal.databaseaccess.DatabasePlatform;
import org.eclipse.persistence.internal.jpa.deployment.SEPersistenceUnitInfo;
import org.eclipse.persistence.jpa.JpaEntityManagerFactory;
import org.eclipse.persistence.jpa.test.ddl.model.mapping.MapOwner;
import org.eclipse.persistence.jpa.test.ddl.model.mapping.MapOwnerSub;
import org.eclipse.persistence.jpa.test.ddl.model.mapping.MapPart;
import org.eclipse.persistence.jpa.test.ddl.model.mapping.MapRef;
import org.eclipse.persistence.jpa.test.ddl.model.mapping.MapSchemas;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.junit.After;
import org.junit.Assert;
import org.junit.Assume;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

/**
 * {@link SchemaManager} create/drop/validate over a model spread across two schemas: TABLE, SEQUENCE
 * and IDENTITY generation, a secondary table, JOINED inheritance, a collection table, a join table, a unique
 * constraint, an index and a foreign key from one schema to the other. Also checks that deployment with
 * {@code create} and {@code create-database-schemas} produces the same tables as {@code create(true)}.
 * (eclipse-ee4j/eclipselink#3076)
 * <p>
 * Each test fails fast if either schema already exists and drops them only when it created them.
 */
@RunWith(EmfRunner.class)
public class TestSchemaManagerMappingCoverage {

    @Emf(name = "MappingCoverage", classes = {MapOwner.class, MapOwnerSub.class, MapPart.class, MapRef.class},
            createTables = DDLGen.NONE)
    private EntityManagerFactory emf;

    private boolean ownsSchemas;

    @Before
    public void checkSchemas() {
        Assert.assertNotNull("The factory must be injected", emf);
        Assume.assumeFalse("Oracle schemas are users and are not created by CREATE SCHEMA", platform().isOracle());
        for (String schema : MapSchemas.TABLES.keySet()) {
            Assert.assertFalse("Schema " + schema + " already exists; refusing to touch it", schemaExists(schema));
        }
        ownsSchemas = true;
    }

    @After
    public void cleanUp() {
        if (ownsSchemas) {
            emf.getSchemaManager().drop(true);
            dropDatabasesLeftByDropTrue();
        }
    }

    @Test
    public void createValidateAndDropAcrossSchemas() {
        SchemaManager schemaManager = emf.getSchemaManager();

        schemaManager.create(true);
        assertTables(true);
        // Validation does not find schema-qualified tables on MySQL and MariaDB, where a schema is a catalog.
        if (!schemasAreCatalogs()) {
            validate(schemaManager);
        }
        assertGraph(persistGraph("ONE"));

        schemaManager.drop(false);
        // drop(false) keeps sequence tables, which other persistence units may share; drop(true) drops them
        // with their schema.
        assertTables(false, "SM_MAP_SEQ");
        for (String schema : MapSchemas.TABLES.keySet()) {
            Assert.assertTrue("drop(false) must leave schema " + schema, schemaExists(schema));
        }
        Assert.assertThrows("validate() must fail once the tables are dropped", SchemaValidationException.class,
                schemaManager::validate);

        schemaManager.create(false);
        assertTables(true);
        assertGraph(persistGraph("TWO"));

        schemaManager.drop(true);
        for (String schema : MapSchemas.TABLES.keySet()) {
            if (schemasAreCatalogs()) {
                Assert.assertTrue("drop(true) must not drop MySQL or MariaDB database " + schema, schemaExists(schema));
            } else {
                Assert.assertFalse("drop(true) must drop schema " + schema, schemaExists(schema));
            }
        }
    }

    @Test
    public void truncateAcrossSchemas() {
        // MySQL and MariaDB take schema-qualified tables for missing (eclipse-ee4j/eclipselink#3104).
        Assume.assumeFalse("truncate() skips schema-qualified tables", schemasAreCatalogs());
        SchemaManager schemaManager = emf.getSchemaManager();
        schemaManager.create(true);
        assertGraph(persistGraph("ONE"));

        schemaManager.truncate();

        MapSchemas.TABLES.forEach((schema, tables) -> tables.forEach(table ->
                Assert.assertEquals("Rows in " + schema + "." + table,
                        table.equals("SM_MAP_SEQ") ? 1 : 0, rows(schema + "." + table))));
        // The foreign keys that truncate() drops are back, including the one from one schema to the other.
        Assert.assertThrows("The foreign key to SM_MAP_REF must be enforced", PersistenceException.class, () ->
                emf.runInTransaction(em -> em.createNativeQuery("INSERT INTO " + MapSchemas.A
                        + ".SM_MAP_OWNER (ID, CODE, REF_ID) VALUES (900, 'FK', 900)").executeUpdate()));
        assertGraph(persistGraph("ONE"));
    }

    private long rows(String table) {
        try (EntityManager em = emf.createEntityManager()) {
            return ((Number) em.createNativeQuery("SELECT COUNT(*) FROM " + table).getSingleResult()).longValue();
        }
    }

    @Test
    public void deploymentCreateMatchesCreateTrue() {
        emf.getSchemaManager().create(true);
        Map<String, Set<String>> created = tables();
        emf.getSchemaManager().drop(true);
        dropDatabasesLeftByDropTrue();
        for (String schema : MapSchemas.TABLES.keySet()) {
            Assert.assertFalse(schemaExists(schema));
        }

        // Created here, after the schema check: the factory runs the generation as it is created.
        try (EntityManagerFactory deployed = deployWithSchemaGeneration()) {
            Assert.assertEquals("Deployment must create the same tables as create(true)", created, tables());
            try (EntityManager em = deployed.createEntityManager()) {
                Assert.assertEquals(0L, (long) em.createQuery("SELECT COUNT(o) FROM MapOwner o", Long.class).getSingleResult());
            }
        }
    }

    // The same model and connection as emf, with database action "create" and create-database-schemas.
    private EntityManagerFactory deployWithSchemaGeneration() {
        Properties properties = new Properties();
        emf.getProperties().forEach((name, value) -> {
            if (value instanceof String && !name.startsWith("jakarta.persistence.schema-generation")
                    && !name.startsWith("eclipselink.ddl-generation")) {
                properties.put(name, value);
            }
        });
        properties.put(PersistenceUnitProperties.SCHEMA_GENERATION_DATABASE_ACTION,
                PersistenceUnitProperties.SCHEMA_GENERATION_CREATE_ACTION);
        properties.put(PersistenceUnitProperties.SCHEMA_GENERATION_CREATE_DATABASE_SCHEMAS, "true");

        SEPersistenceUnitInfo unit = new SEPersistenceUnitInfo();
        unit.setClassLoader(Thread.currentThread().getContextClassLoader());
        unit.setPersistenceUnitName("MappingCoverageDeployed");
        unit.setManagedClassNames(List.of(MapOwner.class.getName(), MapOwnerSub.class.getName(),
                MapPart.class.getName(), MapRef.class.getName()));
        try {
            unit.setPersistenceUnitRootUrl(new File(".").toURI().toURL());
        } catch (MalformedURLException failure) {
            throw new IllegalStateException(failure);
        }
        unit.setProperties(properties);

        Properties bootstrap = new Properties();
        bootstrap.put(PersistenceUnitProperties.ECLIPSELINK_SE_PUINFO, unit);
        EntityManagerFactory deployed = Persistence.createEntityManagerFactory(unit.getPersistenceUnitName(), bootstrap);
        // Deploy now, if creating the factory did not.
        deployed.createEntityManager().close();
        return deployed;
    }

    private static void validate(SchemaManager schemaManager) {
        try {
            schemaManager.validate();
        } catch (SchemaValidationException failure) {
            StringBuilder message = new StringBuilder("validate() must pass after create(true):");
            for (Exception each : failure.getFailures()) {
                message.append("\n  ").append(each.getMessage());
            }
            throw new AssertionError(message.toString(), failure);
        }
    }

    private long persistGraph(String code) {
        try (EntityManager em = emf.createEntityManager()) {
            em.getTransaction().begin();
            MapRef ref = new MapRef();
            ref.label = "ref " + code;
            MapPart left = new MapPart();
            left.label = "left";
            MapPart right = new MapPart();
            right.label = "right";
            MapOwnerSub owner = new MapOwnerSub();
            owner.code = code;
            owner.name = "owner " + code;
            owner.note = "note " + code;
            owner.level = 2;
            owner.tags.add("red");
            owner.tags.add("blue");
            owner.parts.add(left);
            owner.parts.add(right);
            owner.ref = ref;
            em.persist(ref);
            em.persist(left);
            em.persist(right);
            em.persist(owner);
            em.getTransaction().commit();
            return owner.id;
        }
    }

    private void assertGraph(long id) {
        try (EntityManager em = emf.createEntityManager()) {
            MapOwner owner = em.find(MapOwner.class, id);
            Assert.assertNotNull("The owner must be readable", owner);
            Assert.assertTrue(owner instanceof MapOwnerSub);
            Assert.assertEquals(2, ((MapOwnerSub) owner).level);
            Assert.assertEquals("note " + owner.code, owner.note);
            Assert.assertEquals(Set.of("red", "blue"), owner.tags);
            Assert.assertEquals(2, owner.parts.size());
            Assert.assertEquals("ref " + owner.code, owner.ref.label);
        }
    }

    private void assertTables(boolean exist, String... except) {
        Map<String, Set<String>> actual = tables();
        for (Map.Entry<String, List<String>> schema : MapSchemas.TABLES.entrySet()) {
            for (String table : schema.getValue()) {
                if (List.of(except).contains(table)) {
                    continue;
                }
                Assert.assertEquals(schema.getKey() + "." + table + (exist ? " must exist" : " must not exist"),
                        exist, actual.get(schema.getKey()).contains(table));
            }
        }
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

    private boolean schemaExists(String schema) {
        boolean catalogs = schemasAreCatalogs();
        return metadata(md -> {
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
            try (ResultSet schemas = md.getSchemas(null, stored(md, schema))) {
                return schemas.next();
            }
        });
    }

    // The tables in each of the model's schemas, upper-cased.
    private Map<String, Set<String>> tables() {
        boolean catalogs = schemasAreCatalogs();
        return metadata(md -> {
            Map<String, Set<String>> tables = new TreeMap<>();
            for (String schema : MapSchemas.TABLES.keySet()) {
                Set<String> names = new TreeSet<>();
                String owner = stored(md, schema);
                try (ResultSet rows = catalogs
                        ? md.getTables(owner, null, "%", new String[] {"TABLE"})
                        : md.getTables(null, owner, "%", new String[] {"TABLE"})) {
                    while (rows.next()) {
                        names.add(rows.getString("TABLE_NAME").toUpperCase(Locale.ROOT));
                    }
                }
                tables.put(schema, names);
            }
            return tables;
        });
    }

    // drop(true) never drops a MySQL or MariaDB database; remove the ones this test created.
    private void dropDatabasesLeftByDropTrue() {
        if (!schemasAreCatalogs()) {
            return;
        }
        for (String schema : MapSchemas.TABLES.keySet()) {
            if (schemaExists(schema)) {
                try (EntityManager em = emf.createEntityManager()) {
                    em.getTransaction().begin();
                    try (Statement statement = em.unwrap(Connection.class).createStatement()) {
                        statement.execute("DROP DATABASE " + schema);
                    } catch (SQLException failure) {
                        throw new IllegalStateException("Cannot drop test database " + schema, failure);
                    } finally {
                        em.getTransaction().rollback();
                    }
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
