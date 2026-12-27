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
import org.junit.After;
import org.junit.Assert;
import org.junit.Assume;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

/**
 * drop(true) and create(true) on SQL Server for a database user whose view of the catalog is restricted. An
 * object-level DENY VIEW DEFINITION hides a table from the catalog even when VIEW DEFINITION on its schema is
 * effective, so the schema can look empty when it is not. A refused DROP SCHEMA (error 3729) or CREATE SCHEMA
 * (error 2714) inside a caller's transaction with XACT_ABORT ON rolls the whole transaction back. Every result is
 * read back from an independent connection. (eclipse-ee4j/eclipselink#3076)
 */
@RunWith(EmfRunner.class)
public class TestSchemaManagerSQLServerPrivileges {
    private static final String TABLE = "SM_PRIV_RECORD";
    private static final String UNRELATED = "SM_PRIV_UNRELATED";

    // Supplies the connection settings; its own tables are never created.
    @Emf(name = "SQLServerPrivileges", classes = {CreateDropRecord.class}, createTables = DDLGen.NONE)
    private EntityManagerFactory emf;

    private final String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 10);
    private final String schema = "SM3076SS_" + suffix;
    private final String user = "sm3076_user_" + suffix;
    private final String marker = "dbo.SM3076_MARKER_" + suffix;

    private DatabaseSession admin;
    private DatabaseSession caller;
    private int nextId;

    @Before
    public void setUp() throws SQLException {
        Assume.assumeTrue("SQL Server only", server().getPlatform().isSQLServer());
        admin = session();
        Assume.assumeTrue("The test account must be able to create users and grant permissions",
                scalar(admin, "SELECT HAS_PERMS_BY_NAME(DB_NAME(), 'DATABASE', 'CONTROL')") == 1);
        execute(admin, "CREATE SCHEMA " + schema);
        execute(admin, "CREATE USER " + user + " WITHOUT LOGIN",
                "CREATE TABLE " + marker + " (ID INT NOT NULL PRIMARY KEY)",
                "GRANT INSERT ON " + marker + " TO " + user,
                "GRANT CREATE TABLE TO " + user,
                "DENY CREATE SCHEMA TO " + user,
                "GRANT CONTROL ON SCHEMA::" + schema + " TO " + user);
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
                    for (String table : new String[] {TABLE, UNRELATED}) {
                        execute(admin, "IF OBJECT_ID(N'" + schema + "." + table + "', 'U') IS NOT NULL DROP TABLE " + schema + "." + table);
                    }
                    execute(admin, "IF SCHEMA_ID(N'" + schema + "') IS NOT NULL EXEC(N'DROP SCHEMA " + schema + "')",
                            "IF OBJECT_ID(N'" + marker + "', 'U') IS NOT NULL DROP TABLE " + marker,
                            "IF USER_ID(N'" + user + "') IS NOT NULL DROP USER " + user);
                } finally {
                    admin.logout();
                }
            }
        }
    }

    // The issue as reported: the schema looks empty because an unrelated table in it is hidden.
    @Test
    public void dropTrueInCallerTransactionKeepsCallerWorkWhenAnUnrelatedTableIsHidden() throws SQLException {
        hideUnrelatedTable();
        for (boolean abort : new boolean[] {true, false}) {
            for (boolean commit : new boolean[] {true, false}) {
                String label = "XACT_ABORT " + (abort ? "ON" : "OFF") + ", " + (commit ? "commit" : "rollback");
                createMappedTable();
                int id = dropInCallerTransaction(abort, commit);
                Assert.assertEquals("The caller's insert must follow its " + label, commit ? 1 : 0, count(marker + " WHERE ID = " + id));
                Assert.assertEquals("The mapped table must follow the caller's " + label, !commit, mappedTableExists());
                Assert.assertEquals("The unrelated row must survive, " + label, 73, scalar(admin, "SELECT ID FROM " + schema + "." + UNRELATED));
                Assert.assertTrue("A schema that still holds a table must be kept, " + label, schemaExists());
                dropMappedTable();
            }
        }
    }

    // A raw transaction the session does not know about, and implicit transactions, count as the caller's too.
    @Test
    public void dropTrueKeepsSchemaInsideATransactionTheSessionDidNotStart() throws SQLException {
        for (String begin : new String[] {"BEGIN TRANSACTION", "SET IMPLICIT_TRANSACTIONS ON"}) {
            createMappedTable();
            caller = callerSession();
            execute(caller, "SET XACT_ABORT ON", begin, "INSERT INTO " + marker + " (ID) VALUES (" + ++nextId + ")");
            manager(caller).dropDefaultTables();
            Assert.assertEquals("The caller's transaction must still be committable after " + begin,
                    1, scalar(caller, "SELECT XACT_STATE()"));
            execute(caller, "COMMIT TRANSACTION", "SET IMPLICIT_TRANSACTIONS OFF");
            closeCaller();
            Assert.assertEquals("The caller's insert must survive " + begin, 1, count(marker + " WHERE ID = " + nextId));
            Assert.assertFalse("drop(true) must drop the mapped table, " + begin, mappedTableExists());
            Assert.assertTrue("The schema must be kept inside a transaction, " + begin, schemaExists());
        }
    }

    // Autocommit: the schema looks empty, DROP SCHEMA is refused (3729), and that is tolerated.
    @Test
    public void dropTrueInAutocommitToleratesRefusedSchemaDrop() throws SQLException {
        hideUnrelatedTable();
        for (boolean abort : new boolean[] {true, false}) {
            createMappedTable();
            caller = callerSession();
            execute(caller, "SET XACT_ABORT " + (abort ? "ON" : "OFF"));
            manager(caller).dropDefaultTables();
            closeCaller();
            Assert.assertFalse("drop(true) must drop the mapped table", mappedTableExists());
            Assert.assertTrue("The refused schema drop must keep the schema", schemaExists());
            Assert.assertEquals("The unrelated row must survive", 73, scalar(admin, "SELECT ID FROM " + schema + "." + UNRELATED));
        }
    }

    // Autocommit with nothing else in the schema: drop(true) drops it, as before.
    @Test
    public void dropTrueInAutocommitDropsEmptySchema() throws SQLException {
        createMappedTable();
        caller = callerSession();
        manager(caller).dropDefaultTables();
        closeCaller();
        Assert.assertFalse("drop(true) must drop the mapped table", mappedTableExists());
        Assert.assertFalse("drop(true) must drop the empty schema", schemaExists());
    }

    // The mapped table itself is hidden from the user. Whatever drop(true) can do with it, the caller's
    // transaction must stay committable and its earlier work must survive.
    @Test
    public void dropTrueInCallerTransactionKeepsCallerWorkWhenTheMappedTableIsHidden() throws SQLException {
        for (boolean abort : new boolean[] {true, false}) {
            createMappedTable();
            execute(admin, "DENY VIEW DEFINITION ON OBJECT::" + schema + "." + TABLE + " TO " + user);
            int id = dropInCallerTransaction(abort, true);
            Assert.assertEquals("The caller's insert must survive, XACT_ABORT " + (abort ? "ON" : "OFF"),
                    1, count(marker + " WHERE ID = " + id));
            Assert.assertTrue("The schema must be kept inside a transaction", schemaExists());
            dropMappedTable();
        }
    }

    // create(true) for a schema that exists but which the user may not create. With XACT_ABORT ON, a refused
    // CREATE SCHEMA, or the failed query that checks whether the missing table exists, rolls back the caller's
    // transaction, and the JDBC driver's implicit transactions silently start a new one, so the transaction state
    // alone cannot show the loss; the caller's committed insert does.
    @Test
    public void createTrueInCallerTransactionKeepsCallerWorkWhenSchemaExists() throws SQLException {
        for (boolean abort : new boolean[] {true, false}) {
            caller = callerSession();
            execute(caller, "SET XACT_ABORT " + (abort ? "ON" : "OFF"));
            caller.beginTransaction();
            execute(caller, "INSERT INTO " + marker + " (ID) VALUES (" + ++nextId + ")");
            manager(caller).createDefaultTables(true);
            Assert.assertEquals("The caller's XACT_ABORT setting must be restored", abort ? 1 : 0,
                    scalar(caller, "SELECT CASE WHEN (@@OPTIONS & 16384) <> 0 THEN 1 ELSE 0 END"));
            caller.commitTransaction();
            closeCaller();
            Assert.assertEquals("The caller's insert must survive", 1, count(marker + " WHERE ID = " + nextId));
            Assert.assertTrue("create(true) must create the mapped table in the existing schema", mappedTableExists());
            dropMappedTable();
        }
    }

    private int dropInCallerTransaction(boolean abort, boolean commit) throws SQLException {
        caller = callerSession();
        execute(caller, "SET XACT_ABORT " + (abort ? "ON" : "OFF"));
        caller.beginTransaction();
        int id = ++nextId;
        execute(caller, "INSERT INTO " + marker + " (ID) VALUES (" + id + ")");
        manager(caller).dropDefaultTables();
        Assert.assertEquals("The caller's transaction must still be committable", 1, scalar(caller, "SELECT XACT_STATE()"));
        if (commit) {
            caller.commitTransaction();
        } else {
            caller.rollbackTransaction();
        }
        closeCaller();
        return id;
    }

    private void hideUnrelatedTable() throws SQLException {
        execute(admin, "CREATE TABLE " + schema + "." + UNRELATED + " (ID INT NOT NULL)",
                "INSERT INTO " + schema + "." + UNRELATED + " (ID) VALUES (73)",
                "DENY VIEW DEFINITION ON OBJECT::" + schema + "." + UNRELATED + " TO " + user);
        caller = callerSession();
        Assert.assertEquals("Setup: VIEW DEFINITION on the schema must be effective",
                1, scalar(caller, "SELECT HAS_PERMS_BY_NAME(N'" + schema + "', 'SCHEMA', 'VIEW DEFINITION')"));
        Assert.assertEquals("Setup: the unrelated table must be hidden from the user", 0, scalar(caller,
                "SELECT COUNT(*) FROM sys.objects WHERE schema_id = SCHEMA_ID(N'" + schema + "')"));
        closeCaller();
    }

    private void createMappedTable() throws SQLException {
        execute(admin, "CREATE TABLE " + schema + "." + TABLE + " (RECORD_ID INT NOT NULL PRIMARY KEY, RECORD_VALUE VARCHAR(255))");
    }

    private void dropMappedTable() throws SQLException {
        execute(admin, "IF OBJECT_ID(N'" + schema + "." + TABLE + "', 'U') IS NOT NULL DROP TABLE " + schema + "." + TABLE);
    }

    private boolean mappedTableExists() throws SQLException {
        return scalar(admin, "SELECT CASE WHEN OBJECT_ID(N'" + schema + "." + TABLE + "', 'U') IS NULL THEN 0 ELSE 1 END") == 1;
    }

    private boolean schemaExists() throws SQLException {
        return scalar(admin, "SELECT CASE WHEN SCHEMA_ID(N'" + schema + "') IS NULL THEN 0 ELSE 1 END") == 1;
    }

    private int count(String tableAndCondition) throws SQLException {
        return scalar(admin, "SELECT COUNT(*) FROM " + tableAndCondition);
    }

    // A session mapping the table in the test schema, working as the restricted user.
    private DatabaseSession callerSession() throws SQLException {
        DatabaseSession session = session();
        execute(session, "EXECUTE AS USER = '" + user + "'");
        return session;
    }

    private void closeCaller() {
        if (caller.isInTransaction()) {
            caller.rollbackTransaction();
        }
        caller.logout();
        caller = null;
    }

    private static SchemaManager manager(DatabaseSession session) {
        SchemaManager manager = new SchemaManager(session);
        manager.setCreateDatabaseSchemas(true);
        return manager;
    }

    private DatabaseSession session() {
        RelationalDescriptor descriptor = new RelationalDescriptor();
        descriptor.setJavaClass(CreateDropRecord.class);
        descriptor.setTableName(schema + "." + TABLE);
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

    private static int scalar(DatabaseSession session, String sql) throws SQLException {
        try (Statement statement = connection(session).createStatement();
             ResultSet rows = statement.executeQuery(sql)) {
            Assert.assertTrue(rows.next());
            return rows.getInt(1);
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
