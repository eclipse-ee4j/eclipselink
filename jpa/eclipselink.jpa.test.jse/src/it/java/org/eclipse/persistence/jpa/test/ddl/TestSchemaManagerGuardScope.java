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
import java.io.StringWriter;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.eclipse.persistence.descriptors.RelationalDescriptor;
import org.eclipse.persistence.internal.databaseaccess.DatabaseAccessor;
import org.eclipse.persistence.internal.databaseaccess.DatabasePlatform;
import org.eclipse.persistence.internal.helper.DatabaseTable;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.jpa.JpaEntityManagerFactory;
import org.eclipse.persistence.jpa.test.ddl.model.CreateDropRecord;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.logging.DefaultSessionLog;
import org.eclipse.persistence.logging.SessionLog;
import org.eclipse.persistence.logging.SessionLogEntry;
import org.eclipse.persistence.sequencing.NativeSequence;
import org.eclipse.persistence.sessions.DatabaseLogin;
import org.eclipse.persistence.sessions.DatabaseSession;
import org.eclipse.persistence.sessions.Project;
import org.eclipse.persistence.sessions.server.Server;
import org.eclipse.persistence.sessions.server.ServerSession;
import org.eclipse.persistence.tools.schemaframework.FieldDefinition;
import org.eclipse.persistence.tools.schemaframework.SchemaManager;
import org.eclipse.persistence.tools.schemaframework.SequenceObjectDefinition;
import org.eclipse.persistence.tools.schemaframework.TableDefinition;
import org.eclipse.persistence.transaction.AbstractSynchronizationListener;
import org.eclipse.persistence.transaction.AbstractTransactionController;
import org.junit.After;
import org.junit.Assert;
import org.junit.Assume;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

/**
 * Where and how often the schema manager guards the DDL it runs inside a caller's transaction (#3076).
 * <ul>
 * <li>The guard is decided once per operation, and adds no statement outside a transaction (one read of the
 * connection state on SQL Server, which may hold a transaction the session does not know about).</li>
 * <li>Only a session whose statements all run on one connection is guarded: a server session, and a session using
 * external connection pooling outside its own transaction, run the DDL as before, even inside an external (JTA)
 * transaction, so a savepoint or a SET never lands on a different connection than the DDL.</li>
 * <li>A failing external transaction lookup never escapes: the DDL then runs as before.</li>
 * <li>A statement's own failure stays the one thrown when closing its guard fails too.</li>
 * <li>A SQL Server schema kept because the drop runs in a transaction is logged at INFO.</li>
 * <li>Subclasses overriding the TableDefinition and SequenceDefinition methods still have them called.</li>
 * </ul>
 */
@RunWith(EmfRunner.class)
public class TestSchemaManagerGuardScope {

    private static final String TABLE = "SM_GUARD_RECORD";

    @Emf(name = "GuardScope", classes = {CreateDropRecord.class}, createTables = DDLGen.NONE)
    private EntityManagerFactory emf;

    private final String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 8).toUpperCase(Locale.ROOT);
    private final String schema = "SM3076G_" + suffix;
    private DatabaseSession admin;
    private final List<DatabaseSession> sessions = new ArrayList<>();

    // The SQL a session sends, with the connection each statement ran on.
    static final class RecordingLog extends DefaultSessionLog {
        final List<String> sql = new ArrayList<>();
        final List<Integer> connections = new ArrayList<>();
        final List<String> messages = new ArrayList<>();
        final List<Integer> levels = new ArrayList<>();

        RecordingLog() {
            super(new StringWriter());
            setLevel(SessionLog.FINEST);
        }

        @Override
        public synchronized void log(SessionLogEntry entry) {
            if (SessionLog.SQL.equals(entry.getNameSpace()) && entry.getMessage() != null) {
                sql.add(entry.getMessage());
                connections.add(entry.getConnectionId());
            } else if (entry.getMessage() != null) {
                messages.add(entry.getMessage());
                levels.add(entry.getLevel());
            }
        }

        synchronized void clear() {
            sql.clear();
            connections.clear();
            messages.clear();
            levels.clear();
        }

        synchronized long count(String fragment) {
            return sql.stream().filter(s -> s.toUpperCase(Locale.ROOT).contains(fragment)).count();
        }
    }

    // An external transaction controller standing in for JTA: it reports an active transaction, or fails to look
    // one up.
    public static final class StubTransactionController extends AbstractTransactionController {
        private final boolean failLookup;
        final AtomicInteger lookups = new AtomicInteger();

        StubTransactionController(boolean failLookup) {
            this.failLookup = failLookup;
        }

        @Override
        protected Object getTransaction_impl() {
            lookups.incrementAndGet();
            if (failLookup) {
                throw new IllegalStateException("no transaction manager");
            }
            return this;
        }

        @Override public boolean isRolledBack_impl(Object status) { return false; }
        @Override protected void registerSynchronization_impl(AbstractSynchronizationListener listener, Object txn) { }
        @Override protected Object getTransactionKey_impl(Object transaction) { return transaction; }
        @Override protected Object getTransactionStatus_impl() { return "ACTIVE"; }
        @Override protected void beginTransaction_impl() { }
        @Override protected void commitTransaction_impl() { }
        @Override protected void rollbackTransaction_impl() { }
        @Override protected void markTransactionForRollback_impl() { }
        @Override protected boolean canBeginTransaction_impl(Object status) { return false; }
        @Override protected boolean canCommitTransaction_impl(Object status) { return false; }
        @Override protected boolean canRollbackTransaction_impl(Object status) { return false; }
        @Override protected boolean canIssueSQLToDatabase_impl(Object status) { return true; }
        @Override protected boolean canMergeUnitOfWork_impl(Object status) { return false; }
        @Override protected String statusToString_impl(Object status) { return String.valueOf(status); }
    }

    // Records the calls of the overridable TableDefinition methods, which then run as usual.
    public static final class RecordingTableDefinition extends TableDefinition {
        final List<String> calls = new ArrayList<>();

        @Override
        public void createConstraintsOnDatabase(AbstractSession session) {
            calls.add("createConstraintsOnDatabase");
            super.createConstraintsOnDatabase(session);
        }

        @Override
        public void dropConstraintsOnDatabase(AbstractSession session) {
            calls.add("dropConstraintsOnDatabase");
            super.dropConstraintsOnDatabase(session);
        }
    }

    public static final class RecordingSequenceDefinition extends SequenceObjectDefinition {
        final List<String> calls = new ArrayList<>();

        RecordingSequenceDefinition(NativeSequence sequence) {
            super(sequence);
        }

        @Override
        public void createOnDatabase(AbstractSession session) {
            calls.add("createOnDatabase");
            super.createOnDatabase(session);
        }
    }

    // A table whose creation ends the caller's transaction and then fails: closing the savepoint guard then fails
    // too, since the savepoint is gone.
    public static final class FailingTableDefinition extends TableDefinition {
        @Override
        public void createOnDatabase(AbstractSession session) {
            session.priviledgedExecuteNonSelectingCall(new org.eclipse.persistence.queries.SQLCall("ROLLBACK"));
            throw new IllegalStateException("original failure");
        }
    }

    @Before
    public void setUp() {
        admin = session(null, false);
    }

    @After
    public void cleanUp() {
        for (DatabaseSession session : sessions) {
            try {
                if (((AbstractSession) session).isInTransaction()) {
                    session.rollbackTransaction();
                }
            } catch (RuntimeException ignored) {
                // The session may hold a connection that is gone.
            }
            try {
                session.logout();
            } catch (RuntimeException ignored) {
                // Already logged out.
            }
        }
        if (admin != null) {
            DatabaseSession cleaner = session(null, false);
            quiet(cleaner, "DROP TABLE " + qualified("SM_GUARD_CHILD"), "DROP TABLE " + qualified(TABLE),
                    "DROP SEQUENCE " + qualified("SM_GUARD_SEQ") + (platform().isDerby() ? " RESTRICT" : ""));
            if (usesSchema()) {
                quiet(cleaner, schemasAreCatalogs() ? "DROP DATABASE " + schema
                        : "DROP SCHEMA " + schema + (platform().isSQLServer() ? "" : " RESTRICT"));
            }
            cleaner.logout();
        }
    }

    // Outside any transaction the schema manager adds no statement of its own to guard the DDL. On SQL Server it
    // reads the connection state once per operation, since a transaction may be open on the connection without
    // the session knowing.
    @Test
    public void autocommitAddsNoGuardStatement() {
        RecordingLog log = new RecordingLog();
        DatabaseSession session = session(log, true);
        SchemaManager manager = manager(session);

        log.clear();
        manager.createDefaultTables(true);
        assertNoGuard(log, "create");
        Assert.assertTrue("The table must be created", tableExists(TABLE));

        log.clear();
        manager.dropDefaultTables();
        assertNoGuard(log, "drop");
        Assert.assertFalse("The table must be dropped", tableExists(TABLE));
    }

    // Inside the session's transaction, every guard statement runs on the connection of that transaction, with the
    // DDL; on SQL Server XACT_ABORT is suspended once for the whole operation.
    @Test
    public void sessionTransactionGuardsOnTheTransactionsConnection() throws SQLException {
        Assume.assumeTrue("The guards are needed on PostgreSQL and SQL Server",
                platform().isPostgreSQL() || platform().isSQLServer());
        RecordingLog log = new RecordingLog();
        DatabaseSession session = session(log, true);
        if (platform().isSQLServer()) {
            raw(session, "SET XACT_ABORT ON");
        }
        int connection = System.identityHashCode(connection(session));
        session.beginTransaction();
        log.clear();
        manager(session).createDefaultTables(true);
        List<String> sql = new ArrayList<>(log.sql);
        List<Integer> connections = new ArrayList<>(log.connections);
        session.commitTransaction();

        Assert.assertFalse("The operation must run statements", sql.isEmpty());
        for (int i = 0; i < sql.size(); i++) {
            Assert.assertEquals("Every statement must run on the transaction's connection: " + sql.get(i),
                    Integer.valueOf(connection), connections.get(i));
        }
        if (platform().isPostgreSQL()) {
            long savepoints = sql.stream().filter(s -> s.startsWith("SAVEPOINT")).count();
            long releases = sql.stream().filter(s -> s.startsWith("RELEASE SAVEPOINT")).count();
            Assert.assertTrue("Each statement that may fail runs in a savepoint", savepoints > 0);
            Assert.assertEquals("Every savepoint is released: " + sql, savepoints, releases);
        } else {
            Assert.assertEquals("XACT_ABORT is suspended once for the operation", 1,
                    sql.stream().filter(s -> s.contains("SET XACT_ABORT OFF")).count());
            Assert.assertEquals("XACT_ABORT is restored once for the operation", 1,
                    sql.stream().filter(s -> s.contains("SET XACT_ABORT ON")).count());
            Assert.assertEquals("The connection state is read once for the operation", 1,
                    sql.stream().filter(s -> s.contains("@@OPTIONS")).count());
        }
        Assert.assertTrue("The table must be created", tableExists(TABLE));
    }

    // A server session runs each statement on a connection of its own from the pool, even in an external (JTA)
    // transaction, so the DDL runs unguarded, as before: no savepoint, no SET, no read of the connection state.
    @Test
    public void serverSessionInExternalTransactionIsNotGuarded() {
        RecordingLog log = new RecordingLog();
        ServerSession server = serverSession(log, new StubTransactionController(false));
        SchemaManager manager = manager(server);

        log.clear();
        manager.createDefaultTables(true);
        assertNoGuardStatementAtAll(log, "create");
        Assert.assertTrue("The table must be created", tableExists(TABLE));

        log.clear();
        manager.dropDefaultTables();
        assertNoGuardStatementAtAll(log, "drop");
        Assert.assertFalse("The table must be dropped", tableExists(TABLE));
    }

    // A session using external connection pooling acquires a connection for each statement outside its own
    // transaction, so it is not guarded either, inside an external transaction.
    @Test
    public void externalPoolingOutsideOwnTransactionIsNotGuarded() {
        RecordingLog log = new RecordingLog();
        DatabaseLogin login = login();
        login.useExternalConnectionPooling();
        DatabaseSession session = session(login, log, true);
        session.setExternalTransactionController(new StubTransactionController(false));
        SchemaManager manager = manager(session);

        log.clear();
        manager.createDefaultTables(true);
        assertNoGuardStatementAtAll(log, "create");
        Assert.assertTrue("The table must be created", tableExists(TABLE));

        log.clear();
        manager.dropDefaultTables();
        assertNoGuardStatementAtAll(log, "drop");
        Assert.assertFalse("The table must be dropped", tableExists(TABLE));
    }

    // A failing external transaction lookup never escapes the schema manager: the DDL runs as before, and a
    // schema is dropped as it is outside a transaction.
    @Test
    public void failingTransactionLookupRunsTheDdlAsBefore() {
        RecordingLog log = new RecordingLog();
        DatabaseSession session = session(log, true);
        StubTransactionController controller = new StubTransactionController(true);
        session.setExternalTransactionController(controller);
        SchemaManager manager = manager(session);

        manager.createDefaultTables(true);
        Assert.assertTrue("The table must be created", tableExists(TABLE));
        manager.dropDefaultTables();
        Assert.assertFalse("The table must be dropped", tableExists(TABLE));
        if (usesSchema() && !schemasAreCatalogs()) {
            Assert.assertFalse("The emptied schema must be dropped, as outside a transaction", schemaExists());
        }
        // Only SQL Server asks for the external transaction, to decide whether a schema may be dropped.
        if (platform().isSQLServer()) {
            Assert.assertTrue("The schema manager must have looked the transaction up", controller.lookups.get() > 0);
            Assert.assertTrue("The failed lookup is logged: " + log.messages,
                    log.messages.stream().anyMatch(m -> m.contains("schema_transaction_check_failed")
                            || m.contains("Cannot look up the external transaction")));
        }
    }

    // When closing the guard fails after the statement failed, the statement's failure is the one thrown, and the
    // failure to close the guard is added to it.
    @Test
    public void statementFailureStaysPrimaryWhenTheGuardCannotClose() {
        Assume.assumeTrue("A savepoint guard needs PostgreSQL", platform().isPostgreSQL());
        DatabaseSession session = session(new RecordingLog(), false);
        FailingTableDefinition table = new FailingTableDefinition();
        name(table, "SM_GUARD_FAILING_" + suffix);
        table.addField(new FieldDefinition("ID", Integer.class));
        session.beginTransaction();
        try {
            manager(session).createObject(table);
            Assert.fail("The statement's failure must be thrown");
        } catch (IllegalStateException failure) {
            Assert.assertEquals("original failure", failure.getMessage());
            Assert.assertEquals("Closing the guard failed too, and is added to the failure", 1,
                    failure.getSuppressed().length);
        } finally {
            try {
                session.rollbackTransaction();
            } catch (RuntimeException ignored) {
                // The transaction was already ended.
            }
        }
    }

    // On SQL Server a schema is not dropped inside a transaction; this is logged at INFO, so that it is seen.
    @Test
    public void sqlServerSchemaKeptInTransactionIsLoggedAtInfo() {
        Assume.assumeTrue("SQL Server only", platform().isSQLServer());
        RecordingLog log = new RecordingLog();
        DatabaseSession session = session(log, true);
        SchemaManager manager = manager(session);
        manager.createDefaultTables(true);
        session.beginTransaction();
        log.clear();
        manager.dropDefaultTables();
        session.commitTransaction();

        Assert.assertFalse("The table must be dropped", tableExists(TABLE));
        Assert.assertTrue("The schema is kept inside a transaction", schemaExists());
        int kept = -1;
        for (int i = 0; i < log.messages.size(); i++) {
            if (log.messages.get(i).contains("schema_drop_database_schema_kept_in_transaction")) {
                kept = i;
            }
        }
        Assert.assertTrue("The kept schema is logged: " + log.messages, kept >= 0);
        Assert.assertEquals("The kept schema is logged at INFO", Integer.valueOf(SessionLog.INFO), log.levels.get(kept));
    }

    // A subclass overriding TableDefinition.createConstraintsOnDatabase and dropConstraintsOnDatabase, or
    // SequenceDefinition.createOnDatabase, still has its method called: outside a transaction as before, and inside
    // one too (in one guard).
    @Test
    public void overridingDefinitionsAreCalled() {
        overridingDefinitionsAreCalled(false);
        if (platform().isPostgreSQL() || platform().isSQLServer()) {
            overridingDefinitionsAreCalled(true);
        }
    }

    private void overridingDefinitionsAreCalled(boolean inTransaction) {
        DatabaseSession session = session(new RecordingLog(), false);
        SchemaManager manager = manager(session);
        TableDefinition parent = new TableDefinition();
        name(parent, qualified(TABLE));
        parent.addPrimaryKeyField("ID", Integer.class);
        RecordingTableDefinition child = new RecordingTableDefinition();
        name(child, qualified("SM_GUARD_CHILD"));
        child.addPrimaryKeyField("ID", Integer.class);
        child.addField(new FieldDefinition("PARENT_ID", Integer.class));
        child.addForeignKeyConstraint("SM_GUARD_FK_" + suffix, "PARENT_ID", "ID", qualified(TABLE));
        manager.createObject(parent);
        manager.createObject(child);

        if (inTransaction) {
            session.beginTransaction();
        }
        manager.createConstraints(child);
        manager.dropConstraints(child);
        RecordingSequenceDefinition sequence = null;
        // An overriding SequenceDefinition.createOnDatabase runs in one guard, as the schema manager cannot guard the
        // statements inside it. On PostgreSQL its own existence check (a query on the sequence, failing when it is
        // missing) then ends the transaction, as it does without the schema manager's guards, so it is only called
        // outside a transaction there.
        if (platform().supportsSequenceObjects() && !platform().isMySQL()
                && !(inTransaction && platform().isPostgreSQL())) {
            sequence = new RecordingSequenceDefinition(new NativeSequence(qualified("SM_GUARD_SEQ"), 1, false));
            manager.createObject(sequence);
        }
        if (inTransaction) {
            session.commitTransaction();
        }
        Assert.assertEquals("The overriding constraint methods must be called" + (inTransaction ? " in a transaction" : ""),
                List.of("createConstraintsOnDatabase", "dropConstraintsOnDatabase"), child.calls);
        if (sequence != null) {
            Assert.assertEquals("The overriding sequence method must be called" + (inTransaction ? " in a transaction" : ""),
                    List.of("createOnDatabase"), sequence.calls);
        }
        manager.dropObject(child);
        manager.dropObject(parent);
        if (sequence != null) {
            quiet(admin, "DROP SEQUENCE " + qualified("SM_GUARD_SEQ") + (platform().isDerby() ? " RESTRICT" : ""));
        }
    }

    private void assertNoGuard(RecordingLog log, String operation) {
        Assert.assertEquals("No savepoint outside a transaction (" + operation + ")", 0, log.count("SAVEPOINT"));
        Assert.assertEquals("No SET XACT_ABORT outside a transaction (" + operation + ")", 0, log.count("XACT_ABORT"));
        Assert.assertEquals("At most one read of the connection state per operation (" + operation + ")",
                platform().isSQLServer() ? 1 : 0, log.count("@@OPTIONS"));
    }

    private void assertNoGuardStatementAtAll(RecordingLog log, String operation) {
        Assert.assertEquals("No savepoint (" + operation + "): " + log.sql, 0, log.count("SAVEPOINT"));
        Assert.assertEquals("No SET XACT_ABORT (" + operation + "): " + log.sql, 0, log.count("XACT_ABORT"));
        Assert.assertEquals("No read of the connection state (" + operation + "): " + log.sql, 0, log.count("@@OPTIONS"));
    }

    // A definition built by hand needs its table as well as its name.
    private static void name(TableDefinition definition, String name) {
        definition.setName(name);
        definition.setTable(new DatabaseTable(name));
    }

    private SchemaManager manager(DatabaseSession session) {
        SchemaManager manager = new SchemaManager(session);
        manager.setCreateDatabaseSchemas(usesSchema());
        return manager;
    }

    // Oracle schemas are users, which CREATE SCHEMA does not create; there the tables go in the login's schema.
    private boolean usesSchema() {
        return !platform().isOracle();
    }

    private String qualified(String name) {
        return usesSchema() ? schema + "." + name : name + "_" + suffix;
    }

    private DatabaseLogin login() {
        return (DatabaseLogin) server().getDatasourceLogin().clone();
    }

    private Project project(DatabaseLogin login) {
        RelationalDescriptor descriptor = new RelationalDescriptor();
        descriptor.setJavaClass(CreateDropRecord.class);
        descriptor.setTableName(qualified(TABLE));
        descriptor.addPrimaryKeyFieldName("RECORD_ID");
        descriptor.addDirectMapping("id", "RECORD_ID");
        descriptor.addDirectMapping("value", "RECORD_VALUE");
        Project project = new Project(login);
        project.addDescriptor(descriptor);
        return project;
    }

    private DatabaseSession session(RecordingLog log, boolean mapped) {
        return session(login(), log, mapped);
    }

    private DatabaseSession session(DatabaseLogin login, RecordingLog log, boolean mapped) {
        DatabaseSession session = mapped ? project(login).createDatabaseSession() : new Project(login).createDatabaseSession();
        session.setSessionLog(log != null ? log : server().getSessionLog());
        session.login();
        sessions.add(session);
        return session;
    }

    private ServerSession serverSession(RecordingLog log, StubTransactionController controller) {
        Server server = project(login()).createServerSession(2, 4);
        server.setSessionLog(log);
        server.setExternalTransactionController(controller);
        server.login();
        sessions.add(server);
        return (ServerSession) server;
    }

    private ServerSession server() {
        return ((JpaEntityManagerFactory) emf).getServerSession();
    }

    private DatabasePlatform platform() {
        return server().getPlatform();
    }

    private boolean schemasAreCatalogs() {
        return platform().isMySQL() || platform().isMariaDB();
    }

    private static Connection connection(DatabaseSession session) {
        return ((DatabaseAccessor) ((AbstractSession) session).getAccessor()).getConnection();
    }

    private static void raw(DatabaseSession session, String... statements) throws SQLException {
        try (Statement statement = connection(session).createStatement()) {
            for (String sql : statements) {
                statement.execute(sql);
            }
        }
    }

    private static void quiet(DatabaseSession session, String... statements) {
        for (String sql : statements) {
            try {
                raw(session, sql);
            } catch (SQLException ignored) {
                // Not there.
            }
        }
    }

    private static String stored(DatabaseMetaData md, String name) throws SQLException {
        if (md.storesLowerCaseIdentifiers()) {
            return name.toLowerCase(Locale.ROOT);
        }
        return md.storesUpperCaseIdentifiers() ? name.toUpperCase(Locale.ROOT) : name;
    }

    private boolean tableExists(String table) {
        try {
            DatabaseMetaData md = connection(admin).getMetaData();
            String name = usesSchema() ? table : table + "_" + suffix;
            if (!usesSchema()) {
                try (ResultSet tables = md.getTables(null, null, stored(md, name), null)) {
                    return tables.next();
                }
            }
            String owner = stored(md, schema);
            try (ResultSet tables = schemasAreCatalogs() ? md.getTables(owner, null, stored(md, name), null)
                    : md.getTables(null, owner, stored(md, name), null)) {
                return tables.next();
            }
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    private boolean schemaExists() {
        try {
            DatabaseMetaData md = connection(admin).getMetaData();
            try (ResultSet names = schemasAreCatalogs() ? md.getCatalogs() : md.getSchemas()) {
                while (names.next()) {
                    if (schema.equalsIgnoreCase(names.getString(1))) {
                        return true;
                    }
                }
            }
            return false;
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }
}
