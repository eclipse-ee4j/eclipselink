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
import java.sql.Savepoint;
import java.sql.Statement;
import java.util.Locale;
import java.util.UUID;
import org.eclipse.persistence.descriptors.RelationalDescriptor;
import org.eclipse.persistence.internal.databaseaccess.DatabaseAccessor;
import org.eclipse.persistence.internal.databaseaccess.DatabasePlatform;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.jpa.JpaEntityManagerFactory;
import org.eclipse.persistence.jpa.test.ddl.model.CreateDropRecord;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.sessions.DatabaseLogin;
import org.eclipse.persistence.sessions.DatabaseSession;
import org.eclipse.persistence.sessions.Project;
import org.eclipse.persistence.sessions.server.ServerSession;
import org.eclipse.persistence.tools.schemaframework.SchemaManager;
import org.eclipse.persistence.tools.schemaframework.TableCreator;
import org.junit.After;
import org.junit.Assert;
import org.junit.Assume;
import org.junit.Test;
import org.junit.runner.RunWith;

/**
 * Creating or dropping database schemas inside a caller's open transaction must not lose the caller's earlier
 * work: when the schema already exists on create, or still holds other tables on drop. On PostgreSQL a failed
 * statement aborts the whole transaction, so the platform must not issue a CREATE SCHEMA that fails, and a
 * refused DROP SCHEMA must be rolled back to a savepoint. (eclipse-ee4j/eclipselink#3076)
 * <p>
 * The schema is unique to the run; the test fails fast if it already exists and removes only what it created.
 */
@RunWith(EmfRunner.class)
public class TestSchemaManagerCallerTransaction {
    private static final String SCHEMA = "SM3076T_"
            + UUID.randomUUID().toString().replace("-", "").substring(0, 8).toUpperCase(Locale.ROOT);
    private static final String WORK_TABLE = "SM_CALLER_WORK";
    private static final String TABLE = "SM_CALLER_RECORD";
    private static final String UNRELATED = "SM_CALLER_UNRELATED";

    // Supplies the connection settings; its own tables are never created.
    @Emf(name = "CallerTransaction", classes = {CreateDropRecord.class}, createTables = DDLGen.NONE)
    private EntityManagerFactory emf;

    private boolean ownsSchema;

    @After
    public void cleanUp() {
        if (!ownsSchema) {
            return;
        }
        for (String table : new String[] {TABLE, WORK_TABLE, UNRELATED}) {
            if (tableExists(table)) {
                execute("DROP TABLE " + SCHEMA + "." + table);
            }
        }
        if (schemaExists()) {
            execute(platform().getDropDatabaseSchemaString(SCHEMA));
        }
    }

    @Test
    public void createTrueKeepsCallerWorkWhenSchemaExists() {
        Assume.assumeFalse("Oracle schemas are users and are not created by CREATE SCHEMA", platform().isOracle());
        Assert.assertFalse("Schema " + SCHEMA + " already exists; refusing to touch it", schemaExists());
        ownsSchema = true;
        execute("CREATE SCHEMA " + SCHEMA,
                "CREATE TABLE " + SCHEMA + "." + WORK_TABLE + " (ID INTEGER NOT NULL PRIMARY KEY)");

        DatabaseSession session = callerSession();
        boolean checkExistence = TableCreator.CHECK_EXISTENCE;
        try {
            // Skip the table-exists probe so the only DDL in the transaction is the schema manager's own.
            TableCreator.CHECK_EXISTENCE = false;
            session.beginTransaction();
            session.executeNonSelectingSQL("INSERT INTO " + SCHEMA + "." + WORK_TABLE + " (ID) VALUES (1)");

            SchemaManager manager = new SchemaManager(session);
            manager.setCreateDatabaseSchemas(true);
            manager.createDefaultTables(true);

            session.commitTransaction();
        } finally {
            TableCreator.CHECK_EXISTENCE = checkExistence;
            if (session.isInTransaction()) {
                session.rollbackTransaction();
            }
            session.logout();
        }

        Assert.assertTrue("The schema manager must create the table in the existing schema", tableExists(TABLE));
        Assert.assertEquals("The caller's earlier insert must survive", 1L, countRows(WORK_TABLE));
    }

    // As above, but with the table-exists check that create(true) runs by default. The check queries the missing
    // table, and must not take the caller's transaction with it (on PostgreSQL it aborted the transaction).
    @Test
    public void createTrueWithExistenceCheckKeepsCallerWorkWhenTableIsMissing() {
        Assume.assumeFalse("Oracle schemas are users and are not created by CREATE SCHEMA", platform().isOracle());
        Assume.assumeTrue("The existence check is on by default", TableCreator.CHECK_EXISTENCE);
        Assert.assertFalse("Schema " + SCHEMA + " already exists; refusing to touch it", schemaExists());
        ownsSchema = true;
        execute("CREATE SCHEMA " + SCHEMA,
                "CREATE TABLE " + SCHEMA + "." + WORK_TABLE + " (ID INTEGER NOT NULL PRIMARY KEY)");

        DatabaseSession session = callerSession();
        try {
            session.beginTransaction();
            session.executeNonSelectingSQL("INSERT INTO " + SCHEMA + "." + WORK_TABLE + " (ID) VALUES (1)");

            SchemaManager manager = new SchemaManager(session);
            manager.setCreateDatabaseSchemas(true);
            manager.createDefaultTables(true);

            session.commitTransaction();
        } finally {
            if (session.isInTransaction()) {
                session.rollbackTransaction();
            }
            session.logout();
        }

        Assert.assertTrue("The schema manager must create the table in the existing schema", tableExists(TABLE));
        Assert.assertEquals("The caller's earlier insert must survive", 1L, countRows(WORK_TABLE));
    }

    // drop(true) of a mapped table that is not there: the table-exists check fails, and the schema still holds
    // another table. Neither may take the caller's transaction with it.
    @Test
    public void dropTrueKeepsCallerWorkWhenMappedTableIsMissing() {
        Assume.assumeFalse("Oracle schemas are users and are not dropped by DROP SCHEMA", platform().isOracle());
        Assert.assertFalse("Schema " + SCHEMA + " already exists; refusing to touch it", schemaExists());
        ownsSchema = true;
        execute("CREATE SCHEMA " + SCHEMA,
                "CREATE TABLE " + SCHEMA + "." + WORK_TABLE + " (ID INTEGER NOT NULL PRIMARY KEY)");

        DatabaseSession session = callerSession();
        try {
            session.beginTransaction();
            session.executeNonSelectingSQL("INSERT INTO " + SCHEMA + "." + WORK_TABLE + " (ID) VALUES (1)");

            SchemaManager manager = new SchemaManager(session);
            manager.setCreateDatabaseSchemas(true);
            manager.dropDefaultTables();

            session.commitTransaction();
        } finally {
            if (session.isInTransaction()) {
                session.rollbackTransaction();
            }
            session.logout();
        }

        Assert.assertEquals("The caller's earlier insert must survive", 1L, countRows(WORK_TABLE));
        Assert.assertTrue("A schema that still holds another table must be kept", schemaExists());
    }

    // A native session, mapping one table in the run-unique schema, whose transaction the test owns.
    // drop(true) on a schema that still holds a table the unit does not map: the database refuses DROP SCHEMA
    // (MySQL and MariaDB are not asked), and on PostgreSQL that refusal must not abort the caller's transaction.
    @Test
    public void dropTrueKeepsCallerWorkWhenSchemaHoldsOtherTables() {
        Assume.assumeFalse("Oracle schemas are users and are not dropped by DROP SCHEMA", platform().isOracle());
        Assert.assertFalse("Schema " + SCHEMA + " already exists; refusing to touch it", schemaExists());
        ownsSchema = true;
        execute("CREATE SCHEMA " + SCHEMA,
                "CREATE TABLE " + SCHEMA + "." + WORK_TABLE + " (ID INTEGER NOT NULL PRIMARY KEY)",
                "CREATE TABLE " + SCHEMA + "." + UNRELATED + " (ID INTEGER NOT NULL PRIMARY KEY)",
                "INSERT INTO " + SCHEMA + "." + UNRELATED + " (ID) VALUES (7)");

        DatabaseSession session = callerSession();
        try {
            new SchemaManager(session).createDefaultTables(true);
            Assert.assertTrue("Setup: the mapped table must exist", tableExists(TABLE));

            session.beginTransaction();
            session.executeNonSelectingSQL("INSERT INTO " + SCHEMA + "." + WORK_TABLE + " (ID) VALUES (1)");

            SchemaManager manager = new SchemaManager(session);
            manager.setCreateDatabaseSchemas(true);
            manager.dropDefaultTables();

            session.commitTransaction();
        } finally {
            if (session.isInTransaction()) {
                session.rollbackTransaction();
            }
            session.logout();
        }

        Assert.assertEquals("The caller's earlier insert must survive", 1L, countRows(WORK_TABLE));
        Assert.assertFalse("drop(true) must drop the mapped table", tableExists(TABLE));
        Assert.assertEquals("The unrelated table and its row must survive", 1L, countRows(UNRELATED));
        Assert.assertTrue("A schema that still holds other tables must be kept", schemaExists());
    }

    // The caller rolls back to its own savepoint after drop(true) was refused, which must undo both its insert and
    // the table drop. The schema manager's internal savepoint must be gone by then: on PostgreSQL a savepoint
    // name resolves to the newest savepoint that has it, so a caller savepoint with the same name as the internal
    // one must still be the one rolled back to.
    @Test
    public void dropTrueRefusedLeavesCallerSavepointsIntact() throws SQLException {
        Assume.assumeFalse("Oracle schemas are users and are not dropped by DROP SCHEMA", platform().isOracle());
        Assume.assumeFalse("DDL commits the transaction on H2, MySQL and MariaDB",
                platform().isH2() || schemasAreCatalogs());
        Assert.assertFalse("Schema " + SCHEMA + " already exists; refusing to touch it", schemaExists());
        ownsSchema = true;
        execute("CREATE SCHEMA " + SCHEMA,
                "CREATE TABLE " + SCHEMA + "." + WORK_TABLE + " (ID INTEGER NOT NULL PRIMARY KEY)",
                "CREATE TABLE " + SCHEMA + "." + UNRELATED + " (ID INTEGER NOT NULL PRIMARY KEY)",
                "INSERT INTO " + SCHEMA + "." + UNRELATED + " (ID) VALUES (7)");

        for (String name : new String[] {"eclipselink_schema_manager", "caller_savepoint"}) {
            DatabaseSession session = callerSession();
            try {
                new SchemaManager(session).createDefaultTables(true);
                Assert.assertTrue("Setup: the mapped table must exist", tableExists(TABLE));

                session.beginTransaction();
                Connection connection = ((DatabaseAccessor) ((AbstractSession) session).getAccessor()).getConnection();
                Savepoint callerSavepoint = connection.setSavepoint(name);
                session.executeNonSelectingSQL("INSERT INTO " + SCHEMA + "." + WORK_TABLE + " (ID) VALUES (1)");

                SchemaManager manager = new SchemaManager(session);
                manager.setCreateDatabaseSchemas(true);
                manager.dropDefaultTables();

                connection.rollback(callerSavepoint);
                session.commitTransaction();
            } finally {
                if (session.isInTransaction()) {
                    session.rollbackTransaction();
                }
                session.logout();
            }

            Assert.assertEquals("Rolling back to caller savepoint " + name + " must undo the caller's insert",
                    0L, countRows(WORK_TABLE));
            Assert.assertTrue("Rolling back to caller savepoint " + name + " must restore the mapped table",
                    tableExists(TABLE));
            Assert.assertEquals("The unrelated table and its row must survive", 1L, countRows(UNRELATED));
        }
    }

    // A delimited schema name that holds the platform's end delimiter, written doubled inside the delimiters
    // ([a]]b] on SQL Server, "a""b" elsewhere), both as a raw qualifier and as one parsed into delimiters, as JPA
    // mappings are. Where the schema manager checks a schema is empty before dropping it (SQL Server), the check
    // must find the schema by its real name: otherwise it reads the schema as empty, issues DROP SCHEMA, and SQL
    // Server's refusal rolls back the caller's transaction. Once the schema is empty, drop(true) drops it.
    @Test
    public void dropTrueKeepsCallerWorkWhenSchemaNameHoldsADelimiter() {
        Assume.assumeFalse("Oracle schemas are users and are not dropped by DROP SCHEMA", platform().isOracle());
        Assume.assumeFalse("drop(true) never drops a MySQL or MariaDB database", schemasAreCatalogs());
        for (boolean parsed : new boolean[] {false, true}) {
            String start = platform().getStartDelimiter();
            String end = platform().getEndDelimiter();
            String name = "Sm3076" + end + (parsed ? "P" : "R") + SCHEMA.substring(SCHEMA.indexOf('_'));
            String schema = start + name.replace(end, end + end) + end;
            // A qualifier parsed into delimiters makes the whole table name delimited.
            String mapped = parsed ? start + TABLE + end : TABLE;
            Assert.assertFalse("Schema " + name + " already exists; refusing to touch it", exactSchemaExists(name));
            try {
                execute("CREATE SCHEMA " + schema,
                        "CREATE TABLE " + schema + "." + WORK_TABLE + " (ID INTEGER NOT NULL PRIMARY KEY)",
                        "CREATE TABLE " + schema + "." + UNRELATED + " (ID INTEGER NOT NULL PRIMARY KEY)",
                        "INSERT INTO " + schema + "." + UNRELATED + " (ID) VALUES (7)");
                DatabaseSession session = callerSession(schema + "." + TABLE);
                if (parsed) {
                    session.getDescriptor(CreateDropRecord.class).getTables().get(0).setTableQualifier(schema, start, end);
                }
                try {
                    new SchemaManager(session).createDefaultTables(true);
                    Assert.assertTrue("Setup: the mapped table must exist", exactTableExists(name, TABLE));

                    session.beginTransaction();
                    session.executeNonSelectingSQL("INSERT INTO " + schema + "." + WORK_TABLE + " (ID) VALUES (1)");
                    SchemaManager manager = new SchemaManager(session);
                    manager.setCreateDatabaseSchemas(true);
                    manager.dropDefaultTables();
                    session.commitTransaction();

                    Assert.assertEquals("The caller's earlier insert must survive", 1L,
                            count("SELECT COUNT(*) FROM " + schema + "." + WORK_TABLE));
                    Assert.assertFalse("drop(true) must drop the mapped table", exactTableExists(name, TABLE));
                    Assert.assertEquals("The unrelated table and its row must survive", 1L,
                            count("SELECT COUNT(*) FROM " + schema + "." + UNRELATED));
                    Assert.assertTrue("A schema that still holds other tables must be kept", exactSchemaExists(name));

                    execute("DROP TABLE " + schema + "." + WORK_TABLE, "DROP TABLE " + schema + "." + UNRELATED);
                    new SchemaManager(session).createDefaultTables(true);
                    SchemaManager emptying = new SchemaManager(session);
                    emptying.setCreateDatabaseSchemas(true);
                    emptying.dropDefaultTables();
                    Assert.assertFalse("drop(true) must drop the schema once it is empty", exactSchemaExists(name));
                } finally {
                    if (session.isInTransaction()) {
                        session.rollbackTransaction();
                    }
                    session.logout();
                }
            } finally {
                if (exactTableExists(name, TABLE)) {
                    execute("DROP TABLE " + schema + "." + mapped);
                }
                for (String table : new String[] {WORK_TABLE, UNRELATED}) {
                    if (exactTableExists(name, table)) {
                        execute("DROP TABLE " + schema + "." + table);
                    }
                }
                if (exactSchemaExists(name)) {
                    execute(platform().getDropDatabaseSchemaString(schema));
                }
            }
        }
    }

    private boolean exactSchemaExists(String name) {
        return metadata(md -> {
            try (ResultSet schemas = md.getSchemas()) {
                while (schemas.next()) {
                    if (name.equals(schemas.getString("TABLE_SCHEM"))) {
                        return true;
                    }
                }
                return false;
            }
        });
    }

    // The table, as the database stores an undelimited name or exactly as written.
    private boolean exactTableExists(String schemaName, String table) {
        return metadata(md -> {
            for (String stored : new String[] {stored(md, table), table}) {
                try (ResultSet tables = md.getTables(null, null, stored, null)) {
                    while (tables.next()) {
                        if (schemaName.equals(tables.getString("TABLE_SCHEM"))) {
                            return true;
                        }
                    }
                }
            }
            return false;
        });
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

    private DatabaseSession callerSession() {
        return callerSession(SCHEMA + "." + TABLE);
    }

    private DatabaseSession callerSession(String table) {
        ServerSession server = ((JpaEntityManagerFactory) emf).getServerSession();
        RelationalDescriptor descriptor = new RelationalDescriptor();
        descriptor.setJavaClass(CreateDropRecord.class);
        descriptor.setTableName(table);
        descriptor.addPrimaryKeyFieldName("RECORD_ID");
        descriptor.addDirectMapping("id", "RECORD_ID");
        descriptor.addDirectMapping("value", "RECORD_VALUE");

        Project project = new Project((DatabaseLogin) server.getDatasourceLogin().clone());
        project.addDescriptor(descriptor);
        DatabaseSession session = project.createDatabaseSession();
        session.setSessionLog(server.getSessionLog());
        session.login();
        return session;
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

    private long countRows(String table) {
        return metadata(md -> {
            try (Statement statement = md.getConnection().createStatement();
                 ResultSet rows = statement.executeQuery("SELECT COUNT(*) FROM " + SCHEMA + "." + table)) {
                rows.next();
                return rows.getLong(1);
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
