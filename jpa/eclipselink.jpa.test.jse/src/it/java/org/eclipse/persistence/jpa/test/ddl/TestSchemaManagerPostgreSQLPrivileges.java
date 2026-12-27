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

import jakarta.persistence.EntityManagerFactory;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Locale;
import java.util.UUID;
import org.eclipse.persistence.descriptors.RelationalDescriptor;
import org.eclipse.persistence.internal.databaseaccess.DatabaseAccessor;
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
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

/**
 * create(true) on PostgreSQL for an account that owns an existing schema but may not create schemas in the
 * database. CREATE SCHEMA IF NOT EXISTS needs that database privilege even when the schema exists, and a failed
 * statement aborts the caller's transaction, whose commit then silently rolls back the caller's earlier work.
 * The account is a role without the database CREATE privilege, which the caller's connection switches to;
 * every result is read back from an independent connection after the caller commits. (eclipse-ee4j/eclipselink#3076)
 */
@RunWith(EmfRunner.class)
public class TestSchemaManagerPostgreSQLPrivileges {
    private static final String TABLE = "SM_PRIV_RECORD";

    // Supplies the connection settings; its own tables are never created.
    @Emf(name = "PostgreSQLPrivileges", classes = {CreateDropRecord.class}, createTables = DDLGen.NONE)
    private EntityManagerFactory emf;

    private final String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 10);
    // Undelimited and mixed case: PostgreSQL stores it in lower case.
    private final String schema = "Sm3076Pg_" + suffix;
    private final String role = "sm3076_role_" + suffix;
    private final String marker = "public.sm3076_marker_" + suffix;

    private DatabaseSession admin;
    private DatabaseSession caller;
    private boolean ownsRole;

    @Before
    public void openSessions() throws SQLException {
        Assume.assumeTrue("PostgreSQL only", server().getPlatform().isPostgreSQL());
        admin = session(schema + "." + TABLE);
        Assume.assumeTrue("The test account must be able to create roles",
                query(admin, "SELECT rolsuper OR rolcreaterole FROM pg_catalog.pg_roles WHERE rolname = current_user"));
        execute(admin, "CREATE ROLE " + role + " NOLOGIN");
        ownsRole = true;
        execute(admin, "GRANT " + role + " TO CURRENT_USER",
                "CREATE TABLE " + marker + " (ID INTEGER NOT NULL PRIMARY KEY)",
                "GRANT INSERT ON " + marker + " TO " + role);
        Assume.assumeFalse("The role must not be able to create schemas in this database",
                query(admin, "SELECT pg_catalog.has_database_privilege('" + role + "', pg_catalog.current_database(), 'CREATE')"));
    }

    @After
    public void cleanUp() throws SQLException {
        try {
            if (caller != null) {
                if (caller.isInTransaction()) {
                    caller.rollbackTransaction();
                }
                caller.logout();
            }
        } finally {
            if (admin != null) {
                try {
                    execute(admin, "DROP SCHEMA IF EXISTS " + schema + " CASCADE",
                            "DROP SCHEMA IF EXISTS \"" + schema + "\" CASCADE",
                            "DROP TABLE IF EXISTS " + marker);
                    if (ownsRole) {
                        execute(admin, "DROP OWNED BY " + role, "DROP ROLE " + role);
                    }
                } finally {
                    admin.logout();
                }
            }
        }
    }

    // The issue as reported: the role owns the schema and works in its own transaction.
    @Test
    public void createTrueInCallerTransactionKeepsCallerWorkWhenRoleOwnsSchema() throws SQLException {
        execute(admin, "CREATE SCHEMA " + schema + " AUTHORIZATION " + role);
        for (boolean checkExistence : new boolean[] {true, false}) {
            createInCallerTransaction(schema + "." + TABLE, checkExistence, checkExistence ? 1 : 2);
            Assert.assertTrue("create(true) must create the mapped table, checkExistence=" + checkExistence,
                    tableExists(schema.toLowerCase(Locale.ROOT)));
            execute(admin, "DROP TABLE " + schema + "." + TABLE);
        }
    }

    // A delimited schema name keeps its case, and must be looked up as written.
    @Test
    public void createTrueInCallerTransactionKeepsCallerWorkForDelimitedSchema() throws SQLException {
        String delimited = "\"" + schema + "\"";
        execute(admin, "CREATE SCHEMA " + delimited + " AUTHORIZATION " + role);
        createInCallerTransaction(delimited + "." + TABLE, true, 1);
        Assert.assertTrue("create(true) must create the mapped table in the delimited schema", tableExists(schema));
    }

    // Autocommit: no caller transaction to protect, and no failed CREATE SCHEMA either.
    @Test
    public void createTrueInAutocommitUsesExistingSchemaOwnedByRole() throws SQLException {
        execute(admin, "CREATE SCHEMA " + schema + " AUTHORIZATION " + role);
        caller = session(schema + "." + TABLE);
        execute(caller, "SET ROLE " + role);
        try {
            manager(caller).createDefaultTables(true);
        } finally {
            execute(caller, "RESET ROLE");
        }
        Assert.assertTrue("create(true) must create the mapped table", tableExists(schema.toLowerCase(Locale.ROOT)));
    }

    // The schema exists but the role may not use it. Creating it again cannot help, and creating the table must
    // fail. Whatever create(true) reports, the caller's earlier work must not be lost silently.
    @Test
    public void createTrueForUnusableExistingSchemaNeverLosesCallerWorkSilently() throws SQLException {
        execute(admin, "CREATE SCHEMA " + schema);
        caller = session(schema + "." + TABLE);
        RuntimeException failure = null;
        caller.beginTransaction();
        execute(caller, "SET LOCAL ROLE " + role, "INSERT INTO " + marker + " (ID) VALUES (1)");
        try {
            manager(caller).createDefaultTables(true);
        } catch (RuntimeException reported) {
            failure = reported;
        }
        boolean aborted = !query(caller, "SELECT 1 = 1", true);
        caller.commitTransaction();
        Assert.assertFalse("The mapped table cannot be created without privileges on the schema",
                tableExists(schema.toLowerCase(Locale.ROOT)));
        if (failure == null) {
            Assert.assertFalse("create(true) reported nothing but left the caller's transaction aborted", aborted);
            Assert.assertEquals("The caller's earlier insert must survive", 1L, count(marker));
        }
    }

    // A missing schema the role may not create: create(true) inside the caller's transaction must not lose the
    // caller's work silently either.
    @Test
    public void createTrueForMissingSchemaWithoutCreateNeverLosesCallerWorkSilently() throws SQLException {
        caller = session(schema + "." + TABLE);
        RuntimeException failure = null;
        caller.beginTransaction();
        execute(caller, "SET LOCAL ROLE " + role, "INSERT INTO " + marker + " (ID) VALUES (1)");
        try {
            manager(caller).createDefaultTables(true);
        } catch (RuntimeException reported) {
            failure = reported;
        }
        boolean aborted = !query(caller, "SELECT 1 = 1", true);
        caller.commitTransaction();
        Assert.assertFalse("The role cannot create the schema", schemaExists(schema.toLowerCase(Locale.ROOT)));
        if (failure == null) {
            Assert.assertFalse("create(true) reported nothing but left the caller's transaction aborted", aborted);
            Assert.assertEquals("The caller's earlier insert must survive", 1L, count(marker));
        }
    }

    // A missing schema an account with the privilege creates inside its transaction, as before.
    @Test
    public void createTrueInCallerTransactionStillCreatesMissingSchema() throws SQLException {
        caller = session(schema + "." + TABLE);
        caller.beginTransaction();
        execute(caller, "INSERT INTO " + marker + " (ID) VALUES (1)");
        manager(caller).createDefaultTables(true);
        caller.commitTransaction();
        Assert.assertTrue("create(true) must create the schema", schemaExists(schema.toLowerCase(Locale.ROOT)));
        Assert.assertTrue("create(true) must create the mapped table", tableExists(schema.toLowerCase(Locale.ROOT)));
        Assert.assertEquals("The caller's earlier insert must survive", 1L, count(marker));
    }

    // The caller's own savepoints must still work after create(true), including one named like the internal one.
    @Test
    public void createTrueLeavesCallerSavepointsIntact() throws SQLException {
        execute(admin, "CREATE SCHEMA " + schema + " AUTHORIZATION " + role);
        for (String name : new String[] {"eclipselink_schema_manager", "caller_savepoint"}) {
            caller = session(schema + "." + TABLE);
            caller.beginTransaction();
            execute(caller, "SET LOCAL ROLE " + role, "INSERT INTO " + marker + " (ID) VALUES (1)", "SAVEPOINT " + name,
                    "INSERT INTO " + marker + " (ID) VALUES (2)");
            manager(caller).createDefaultTables(true);
            execute(caller, "ROLLBACK TO SAVEPOINT " + name);
            caller.commitTransaction();
            caller.logout();
            caller = null;
            Assert.assertEquals("Only the insert before the caller's savepoint must survive, savepoint " + name,
                    1L, count(marker));
            Assert.assertFalse("Rolling back to the caller's savepoint must undo the mapped table, savepoint " + name,
                    tableExists(schema.toLowerCase(Locale.ROOT)));
            execute(admin, "DELETE FROM " + marker);
        }
    }

    private void createInCallerTransaction(String table, boolean checkExistence, int id) throws SQLException {
        caller = session(table);
        boolean original = TableCreator.CHECK_EXISTENCE;
        try {
            TableCreator.CHECK_EXISTENCE = checkExistence;
            caller.beginTransaction();
            execute(caller, "SET LOCAL ROLE " + role, "INSERT INTO " + marker + " (ID) VALUES (" + id + ")");
            manager(caller).createDefaultTables(true);
            caller.commitTransaction();
        } finally {
            TableCreator.CHECK_EXISTENCE = original;
            if (caller.isInTransaction()) {
                caller.rollbackTransaction();
            }
            caller.logout();
            caller = null;
        }
        Assert.assertEquals("The caller's earlier insert must survive, checkExistence=" + checkExistence,
                1L, count(marker + " WHERE ID = " + id));
    }

    private static SchemaManager manager(DatabaseSession session) {
        SchemaManager manager = new SchemaManager(session);
        manager.setCreateDatabaseSchemas(true);
        return manager;
    }

    private DatabaseSession session(String table) {
        RelationalDescriptor descriptor = new RelationalDescriptor();
        descriptor.setJavaClass(CreateDropRecord.class);
        descriptor.setTableName(table);
        descriptor.addPrimaryKeyFieldName("RECORD_ID");
        descriptor.addDirectMapping("id", "RECORD_ID");
        descriptor.addDirectMapping("value", "RECORD_VALUE");
        Project project = new Project((DatabaseLogin) server().getDatasourceLogin().clone());
        project.addDescriptor(descriptor);
        DatabaseSession session = project.createDatabaseSession();
        session.setSessionLog(server().getSessionLog());
        session.login();
        return session;
    }

    private ServerSession server() {
        return ((JpaEntityManagerFactory) emf).getServerSession();
    }

    private boolean tableExists(String storedSchema) throws SQLException {
        return query(admin, "SELECT EXISTS (SELECT 1 FROM pg_catalog.pg_tables WHERE schemaname = '" + storedSchema
                + "' AND tablename = '" + TABLE.toLowerCase(Locale.ROOT) + "')");
    }

    private boolean schemaExists(String storedSchema) throws SQLException {
        return query(admin, "SELECT EXISTS (SELECT 1 FROM pg_catalog.pg_namespace WHERE nspname = '" + storedSchema + "')");
    }

    private long count(String tableAndCondition) throws SQLException {
        try (Statement statement = connection(admin).createStatement();
             ResultSet rows = statement.executeQuery("SELECT COUNT(*) FROM " + tableAndCondition)) {
            rows.next();
            return rows.getLong(1);
        }
    }

    private static boolean query(DatabaseSession session, String sql) throws SQLException {
        return query(session, sql, false);
    }

    // With tolerateFailure, a failed query (an aborted transaction) answers false.
    private static boolean query(DatabaseSession session, String sql, boolean tolerateFailure) throws SQLException {
        try (Statement statement = connection(session).createStatement();
             ResultSet rows = statement.executeQuery(sql)) {
            rows.next();
            return rows.getBoolean(1);
        } catch (SQLException failure) {
            if (tolerateFailure) {
                return false;
            }
            throw failure;
        }
    }

    private static void execute(DatabaseSession session, String... statements) throws SQLException {
        try (Statement statement = connection(session).createStatement()) {
            for (String sql : statements) {
                statement.execute(sql);
            }
        }
    }

    private static Connection connection(DatabaseSession session) {
        return ((DatabaseAccessor) ((AbstractSession) session).getAccessor()).getConnection();
    }
}
