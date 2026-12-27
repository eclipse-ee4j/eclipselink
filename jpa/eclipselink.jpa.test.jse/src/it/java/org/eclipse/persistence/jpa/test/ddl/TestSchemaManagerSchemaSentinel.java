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
import java.io.File;
import java.io.StringWriter;
import java.net.MalformedURLException;
import java.sql.Statement;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import jakarta.persistence.Persistence;
import org.eclipse.persistence.config.PersistenceUnitProperties;
import org.eclipse.persistence.internal.databaseaccess.DatabasePlatform;
import org.eclipse.persistence.internal.jpa.deployment.SEPersistenceUnitInfo;
import org.eclipse.persistence.jpa.JpaEntityManagerFactory;
import org.eclipse.persistence.jpa.test.ddl.model.SchemaCreateDropRecord;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.jpa.test.framework.PUPropertiesProvider;
import org.eclipse.persistence.sessions.DatabaseLogin;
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

    // The factory the helpers work on: the unit's own, or one on a database with different settings.
    private EntityManagerFactory target;

    private EntityManagerFactory factory() {
        return target != null ? target : emf;
    }

    @Override
    public Map<String, Object> getAdditionalPersistenceProperties(String puName) {
        return Map.<String, Object>of(PersistenceUnitProperties.SESSION_CUSTOMIZER, qualifier());
    }

    private static SessionCustomizer qualifier() {
        return session -> session.getDescriptor(SchemaCreateDropRecord.class).setTableQualifier(SCHEMA);
    }

    @After
    public void cleanUp() {
        if (target != null) {
            // A private in-memory database: closing its factory discards it.
            target.close();
            target = null;
            return;
        }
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
        assertDropKeepsUnrelatedTableAndItsSchema(emf);
    }

    // H2 run with DROP_RESTRICT=FALSE drops everything in a schema on a plain DROP SCHEMA. The same scenario,
    // on a private in-memory H2 database with that setting, must still keep the unrelated table and its row.
    @Test
    public void dropKeepsUnrelatedTableAndItsSchemaWhenH2DropsCascade() {
        Assume.assumeTrue("DROP_RESTRICT is an H2 setting", platform().isH2());
        target = createFactory("SchemaSentinelCascade", Map.of(PersistenceUnitProperties.JDBC_URL,
                "jdbc:h2:mem:" + SCHEMA.toLowerCase(Locale.ROOT) + ";DROP_RESTRICT=FALSE"));
        Assert.assertEquals("Setup: the database must drop with CASCADE by default", 1L,
                count("SELECT COUNT(*) FROM INFORMATION_SCHEMA.SETTINGS WHERE SETTING_NAME = 'DROP_RESTRICT'"
                        + " AND SETTING_VALUE = 'FALSE'"));
        Assert.assertFalse("Schema " + SCHEMA + " already exists; refusing to touch it", schemaExists());
        assertDropKeepsUnrelatedTableAndItsSchema(target);
    }

    // A drop script for H2 must refuse a schema that still holds objects, whatever the database's settings.
    @Test
    public void dropScriptRestrictsTheSchemaDropOnH2() {
        Assume.assumeTrue("DROP_RESTRICT is an H2 setting", platform().isH2());
        String script = generateDropScript();
        String upper = script.toUpperCase(Locale.ROOT);
        Assert.assertTrue("The drop script must drop the schema: " + script, upper.contains("DROP SCHEMA " + SCHEMA));
        Assert.assertTrue("The drop script must drop the schema with RESTRICT: " + script,
                upper.contains("DROP SCHEMA " + SCHEMA + " RESTRICT"));
    }

    private void assertDropKeepsUnrelatedTableAndItsSchema(EntityManagerFactory unit) {
        unit.getSchemaManager().create(true);
        Assert.assertTrue(tableExists(TABLE));
        execute("CREATE TABLE " + SCHEMA + "." + UNRELATED + " (ID INTEGER NOT NULL PRIMARY KEY, NOTE VARCHAR(20))",
                "INSERT INTO " + SCHEMA + "." + UNRELATED + " (ID, NOTE) VALUES (1, 'unrelated')");

        unit.getSchemaManager().drop(false);
        Assert.assertFalse("drop(false) must drop the unit's table", tableExists(TABLE));
        assertUnrelated("drop(false)");

        unit.getSchemaManager().create(false);
        Assert.assertTrue(tableExists(TABLE));
        unit.getSchemaManager().drop(true);
        Assert.assertFalse("drop(true) must drop the unit's table", tableExists(TABLE));
        assertUnrelated("drop(true)");
        Assert.assertTrue("drop(true) must keep a schema that still holds other tables", schemaExists());
    }

    // On MySQL and MariaDB, DROP SCHEMA drops the database with its stored routines and events, which
    // information_schema.TABLES does not list. drop(true) must keep a database that still holds them.
    @Test
    public void dropTrueKeepsDatabaseWithRoutinesAndEvents() {
        Assume.assumeTrue("A schema is a database only on MySQL and MariaDB", schemasAreCatalogs());
        Assert.assertFalse("Schema " + SCHEMA + " already exists; refusing to touch it", schemaExists());
        ownsSchema = true;

        emf.getSchemaManager().create(true);
        Assert.assertTrue(tableExists(TABLE));
        execute("CREATE PROCEDURE " + SCHEMA + ".SM_UNRELATED_PROC() SELECT 1",
                "CREATE EVENT " + SCHEMA + ".SM_UNRELATED_EVENT ON SCHEDULE EVERY 1 DAY DO SELECT 1");

        emf.getSchemaManager().drop(true);
        Assert.assertFalse("drop(true) must drop the unit's table", tableExists(TABLE));
        Assert.assertTrue("drop(true) must keep a database that still holds a routine or an event", schemaExists());
        Assert.assertEquals("The unrelated procedure must survive", 1L,
                count("SELECT COUNT(*) FROM information_schema.ROUTINES WHERE ROUTINE_SCHEMA = '" + SCHEMA + "'"));
        Assert.assertEquals("The unrelated event must survive", 1L,
                count("SELECT COUNT(*) FROM information_schema.EVENTS WHERE EVENT_SCHEMA = '" + SCHEMA + "'"));
    }

    // information_schema shows an account only the routines and events it has privileges on. An account that may
    // drop the database but not see what else it holds must not drop it with drop(true).
    @Test
    public void dropTrueByAnotherAccountKeepsDatabaseWithRoutinesAndEvents() {
        Assume.assumeTrue("A schema is a database only on MySQL and MariaDB", schemasAreCatalogs());
        Assert.assertFalse("Schema " + SCHEMA + " already exists; refusing to touch it", schemaExists());
        ownsSchema = true;
        emf.getSchemaManager().create(true);
        execute("CREATE PROCEDURE " + SCHEMA + ".SM_UNRELATED_PROC() SELECT 1",
                "CREATE EVENT " + SCHEMA + ".SM_UNRELATED_EVENT ON SCHEDULE EVERY 1 DAY DO SELECT 1");

        String account = SCHEMA.toLowerCase(Locale.ROOT);
        String password = "Pw_" + UUID.randomUUID().toString().replace("-", "");
        try {
            execute("CREATE USER '" + account + "'@'%' IDENTIFIED BY '" + password + "'");
        } catch (IllegalStateException failure) {
            Assume.assumeNoException("The test account cannot create another account", failure);
        }
        try {
            execute("GRANT SELECT, CREATE, DROP ON " + SCHEMA + ".* TO '" + account + "'@'%'");
            String url = ((DatabaseLogin) ((JpaEntityManagerFactory) emf).getServerSession().getDatasourceLogin())
                    .getURL().replaceFirst("^(jdbc:[a-z]+://[^/]+/)[^?;]*", "$1" + SCHEMA);
            try (EntityManagerFactory other = createFactory("SchemaSentinelOtherAccount", Map.of(
                    PersistenceUnitProperties.JDBC_URL, url,
                    PersistenceUnitProperties.JDBC_USER, account,
                    PersistenceUnitProperties.JDBC_PASSWORD, password))) {
                other.getSchemaManager().drop(true);
            }
        } finally {
            execute("DROP USER '" + account + "'@'%'");
        }

        Assert.assertFalse("drop(true) must drop the unit's table", tableExists(TABLE));
        Assert.assertTrue("drop(true) must not drop the database", schemaExists());
        Assert.assertEquals("The unrelated procedure must survive", 1L,
                count("SELECT COUNT(*) FROM information_schema.ROUTINES WHERE ROUTINE_SCHEMA = '" + SCHEMA + "'"));
        Assert.assertEquals("The unrelated event must survive", 1L,
                count("SELECT COUNT(*) FROM information_schema.EVENTS WHERE EVENT_SCHEMA = '" + SCHEMA + "'"));
    }

    // A database whose name holds a backtick, written doubled inside the backticks in the mapping. drop(true)
    // must not drop it with an unrelated table and its row.
    @Test
    public void dropTrueKeepsDatabaseWithABacktickInItsName() {
        Assume.assumeTrue("A schema is a database only on MySQL and MariaDB", schemasAreCatalogs());
        String database = "SM3076K`" + SCHEMA.substring(SCHEMA.indexOf('_'));
        String quoted = "`" + database.replace("`", "``") + "`";
        String literal = "'" + database + "'";
        Assert.assertEquals("Database " + database + " already exists; refusing to touch it", 0L,
                count("SELECT COUNT(*) FROM information_schema.SCHEMATA WHERE SCHEMA_NAME = " + literal));
        SessionCustomizer customizer = session -> session.getDescriptor(SchemaCreateDropRecord.class).setTableQualifier(quoted);
        try (EntityManagerFactory unit = createFactory("SchemaSentinelBacktick",
                Map.of(PersistenceUnitProperties.SESSION_CUSTOMIZER, customizer))) {
            try {
                unit.getSchemaManager().create(true);
                Assert.assertEquals("Setup: create(true) must create the unit's table", 1L, count(
                        "SELECT COUNT(*) FROM information_schema.TABLES WHERE TABLE_SCHEMA = " + literal
                                + " AND TABLE_NAME = '" + TABLE + "'"));
                execute("CREATE TABLE " + quoted + "." + UNRELATED + " (ID INTEGER NOT NULL PRIMARY KEY, NOTE VARCHAR(20))",
                        "INSERT INTO " + quoted + "." + UNRELATED + " (ID, NOTE) VALUES (1, 'unrelated')");

                unit.getSchemaManager().drop(true);

                Assert.assertEquals("drop(true) must drop the unit's table", 0L, count(
                        "SELECT COUNT(*) FROM information_schema.TABLES WHERE TABLE_SCHEMA = " + literal
                                + " AND TABLE_NAME = '" + TABLE + "'"));
                Assert.assertEquals("drop(true) must not drop the database", 1L,
                        count("SELECT COUNT(*) FROM information_schema.SCHEMATA WHERE SCHEMA_NAME = " + literal));
                Assert.assertEquals("The unrelated row must survive", 1L,
                        count("SELECT COUNT(*) FROM " + quoted + "." + UNRELATED + " WHERE NOTE = 'unrelated'"));
            } finally {
                execute("DROP DATABASE IF EXISTS " + quoted);
            }
        }
    }

    // A drop script cannot check the database when it runs, so on MySQL and MariaDB it must never drop the
    // database. Running the generated statements must leave an unrelated table and its row.
    @Test
    public void dropScriptNeverDropsTheDatabase() {
        Assume.assumeTrue("A schema is a database only on MySQL and MariaDB", schemasAreCatalogs());
        Assert.assertFalse("Schema " + SCHEMA + " already exists; refusing to touch it", schemaExists());
        ownsSchema = true;

        emf.getSchemaManager().create(true);
        execute("CREATE TABLE " + SCHEMA + "." + UNRELATED + " (ID INTEGER NOT NULL PRIMARY KEY, NOTE VARCHAR(20))",
                "INSERT INTO " + SCHEMA + "." + UNRELATED + " (ID, NOTE) VALUES (1, 'unrelated')");

        String script = generateDropScript();
        String upper = script.toUpperCase(Locale.ROOT);
        Assert.assertTrue("The drop script must drop the unit's table: " + script, upper.contains("DROP TABLE"));
        Assert.assertFalse("The drop script must not drop the database: " + script,
                upper.contains("DROP SCHEMA") || upper.contains("DROP DATABASE"));

        for (String line : script.split("\\R")) {
            String statement = line.strip();
            if (statement.endsWith(";")) {
                statement = statement.substring(0, statement.length() - 1).strip();
            }
            if (!statement.isEmpty()) {
                execute(statement);
            }
        }
        Assert.assertFalse("The drop script must drop the unit's table", tableExists(TABLE));
        assertUnrelated("The drop script");
        Assert.assertTrue("The drop script must keep the database", schemaExists());
    }

    // The drop script for this unit, generated with create-database-schemas, as an application would.
    private String generateDropScript() {
        StringWriter script = new StringWriter();
        Map<String, Object> bootstrap = new HashMap<>();
        bootstrap.put(PersistenceUnitProperties.SCHEMA_GENERATION_DATABASE_ACTION, PersistenceUnitProperties.SCHEMA_GENERATION_NONE_ACTION);
        bootstrap.put(PersistenceUnitProperties.SCHEMA_GENERATION_SCRIPTS_ACTION, PersistenceUnitProperties.SCHEMA_GENERATION_DROP_ACTION);
        bootstrap.put(PersistenceUnitProperties.SCHEMA_GENERATION_SCRIPTS_DROP_TARGET, script);
        bootstrap.put(PersistenceUnitProperties.SCHEMA_GENERATION_CREATE_DATABASE_SCHEMAS, "true");
        EntityManagerFactory generator = createFactory("SchemaSentinelScript", bootstrap);
        try {
            // Deploy now, if creating the factory did not.
            generator.createEntityManager().close();
        } finally {
            generator.close();
        }
        return script.toString();
    }

    // A factory for this unit with the unit's own settings, overridden by the given properties.
    private EntityManagerFactory createFactory(String name, Map<String, Object> overrides) {
        Properties properties = new Properties();
        emf.getProperties().forEach((key, value) -> {
            if (value instanceof String && !key.startsWith("jakarta.persistence.schema-generation")
                    && !key.startsWith("eclipselink.ddl-generation")) {
                properties.put(key, value);
            }
        });
        overrides.forEach((key, value) -> {
            if (value instanceof String) {
                properties.put(key, value);
            }
        });
        SEPersistenceUnitInfo unit = new SEPersistenceUnitInfo();
        unit.setClassLoader(Thread.currentThread().getContextClassLoader());
        unit.setPersistenceUnitName(name);
        unit.setManagedClassNames(List.of(SchemaCreateDropRecord.class.getName()));
        try {
            unit.setPersistenceUnitRootUrl(new File(".").toURI().toURL());
        } catch (MalformedURLException failure) {
            throw new IllegalStateException(failure);
        }
        unit.setProperties(properties);

        Map<String, Object> bootstrap = new HashMap<>(overrides);
        bootstrap.put(PersistenceUnitProperties.ECLIPSELINK_SE_PUINFO, unit);
        bootstrap.putIfAbsent(PersistenceUnitProperties.SESSION_CUSTOMIZER, qualifier());
        return Persistence.createEntityManagerFactory(name, bootstrap);
    }

    private long count(String sql) {
        return metadata(md -> {
            try (Statement statement = md.getConnection().createStatement();
                 ResultSet rows = statement.executeQuery(sql)) {
                rows.next();
                return rows.getLong(1);
            }
        });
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
        return ((JpaEntityManagerFactory) factory()).getDatabaseSession().getPlatform();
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
        try (EntityManager em = factory().createEntityManager()) {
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
        try (EntityManager em = factory().createEntityManager()) {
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
