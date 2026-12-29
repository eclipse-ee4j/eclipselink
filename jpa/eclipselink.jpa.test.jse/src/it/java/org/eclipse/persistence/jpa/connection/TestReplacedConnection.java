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
package org.eclipse.persistence.jpa.connection;

import java.io.IOException;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.SQLNonTransientConnectionException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import javax.sql.DataSource;

import jakarta.persistence.Entity;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Id;
import jakarta.persistence.PersistenceConfiguration;
import jakarta.persistence.PersistenceUnitTransactionType;
import jakarta.persistence.Table;

import org.eclipse.persistence.config.EntityManagerProperties;
import org.eclipse.persistence.config.ExclusiveConnectionMode;
import org.eclipse.persistence.config.PersistenceUnitProperties;
import org.eclipse.persistence.descriptors.RelationalDescriptor;
import org.eclipse.persistence.exceptions.DatabaseException;
import org.eclipse.persistence.internal.databaseaccess.Accessor;
import org.eclipse.persistence.internal.databaseaccess.ConnectionCustomizer;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.jpa.PersistenceProvider;
import org.eclipse.persistence.platform.database.H2Platform;
import org.eclipse.persistence.queries.CursoredStream;
import org.eclipse.persistence.queries.DataReadQuery;
import org.eclipse.persistence.sequencing.TableSequence;
import org.eclipse.persistence.services.RuntimeServices;
import org.eclipse.persistence.sessions.DatabaseLogin;
import org.eclipse.persistence.sessions.DatabaseSession;
import org.eclipse.persistence.sessions.JNDIConnector;
import org.eclipse.persistence.sessions.Project;
import org.eclipse.persistence.sessions.Session;
import org.eclipse.persistence.sessions.SessionEvent;
import org.eclipse.persistence.sessions.SessionEventAdapter;
import org.eclipse.persistence.sessions.server.ClientSession;
import org.eclipse.persistence.sessions.server.ConnectionPolicy;
import org.eclipse.persistence.sessions.server.ServerSession;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/** A dead connection has to be closed when a call is retried with a new one. */
public class TestReplacedConnection {
    private static final String INSERT = "insert into REPLACED_ROW values (1)";
    private static final String DELETE = "delete from REPLACED_ROW where ID = 0";

    /** All connections of the data source, which allows only one open connection by default. */
    private final List<TestConnection> connections = new ArrayList<>();
    private final List<String> events = new ArrayList<>();
    private String url;
    private Connection database;
    private ServerSession server;
    private DatabaseSession session;
    private boolean databaseDown;
    private boolean newConnectionsAreDead;
    private boolean failClose;
    private boolean failNextCheck;
    private boolean customize;
    /** What the customizer does with the connection when it is cleared. */
    private Action onClear = () -> { };
    private int maxConnections = 1;
    private int retryAttempts = 2;

    @Before
    public void createDatabase() throws SQLException {
        url = "jdbc:h2:mem:replaced-connection-" + UUID.randomUUID();
        database = DriverManager.getConnection(url, "sa", "");
        try (var statement = database.createStatement()) {
            statement.execute("create table REPLACED_ROW (ID integer)");
        }
    }

    @After
    public void logout() throws SQLException {
        failClose = false;
        onClear = () -> { };
        try (Connection toClose = database) {
            if (session != null) {
                session.logout();
            }
            if (server != null) {
                server.logout();
            }
        }
    }

    /** The data source has only one connection, so the dead one must be returned before the new one is requested. */
    @Test(timeout = 10000)
    public void deadConnectionAtBegin() throws SQLException {
        for (boolean lazy : new boolean[] {true, false}) {
            ClientSession client = nonPooledClient(lazy);
            client.executeNonSelectingSQL(DELETE);
            connection(client).dead = true;
            client.beginTransaction();
            client.executeNonSelectingSQL(INSERT);
            assertEquals(1, openConnections());
            assertEquals(1, server.getNumberOfNonPooledConnectionsUsed());
            client.commitTransaction();
            client.release();
            assertReleased();
        }
        assertEquals(2, rows());
    }

    @Test(timeout = 10000)
    public void closeOfDeadConnectionFails() {
        retryAttempts = 1;
        ClientSession client = nonPooledClient(false);
        connection(client).dead = true;
        failClose = true;
        client.beginTransaction();
        client.executeNonSelectingSQL(DELETE);
        client.commitTransaction();
        client.release();
        assertReleased();
    }

    @Test(timeout = 10000)
    public void everyRetryGetsDeadConnection() {
        ClientSession client = nonPooledClient(false);
        connection(client).dead = true;
        newConnectionsAreDead = true;
        assertThrows(DatabaseException.class, client::beginTransaction);
        assertEquals(3, connections.size());
        assertEquals(1, openConnections());
        client.release();
        assertReleased();
    }

    /** The session has to connect again when the database is back. */
    @Test(timeout = 10000)
    public void databaseIsDownDuringRetries() {
        ClientSession client = nonPooledClient(false);
        connection(client).dead = true;
        databaseDown = true;
        assertThrows(DatabaseException.class, client::beginTransaction);
        assertThrows(DatabaseException.class, client::rollbackTransaction);
        assertEquals(0, openConnections());
        databaseDown = false;
        client.beginTransaction();
        client.executeNonSelectingSQL(DELETE);
        client.commitTransaction();
        client.release();
        assertReleased();
    }

    @Test(timeout = 10000)
    public void databaseIsDownDuringQueryOfDatabaseSession() {
        databaseSession(false);
        connection(session).dead = true;
        databaseDown = true;
        assertThrows(DatabaseException.class, () -> session.executeSQL("select ID from REPLACED_ROW"));
        databaseDown = false;
        assertEquals(0, session.executeSQL("select ID from REPLACED_ROW").size());
        assertEquals(1, openConnections());
    }

    /** A listener may wait for another thread that uses the session. */
    @Test(timeout = 10000)
    public void listenerWaitsForOtherThread() {
        databaseSession(false);
        List<Integer> results = new ArrayList<>();
        session.getEventManager().addListener(new SessionEventAdapter() {
            @Override
            public void postConnect(SessionEvent event) {
                results.add(CompletableFuture.supplyAsync(
                        () -> session.executeSQL("select ID from REPLACED_ROW").size()).join());
            }
        });
        connection(session).dead = true;
        assertEquals(0, session.executeSQL("select ID from REPLACED_ROW").size());
        assertEquals(List.of(0), results);
    }

    /** An entity manager with its own data source and an exclusive connection, which it keeps between transactions. */
    @Test(timeout = 30000)
    public void entityManagerWithDataSource() throws SQLException {
        try (EntityManagerFactory emf = new PersistenceConfiguration("replaced-connection-" + UUID.randomUUID())
                .provider(PersistenceProvider.class.getName())
                .transactionType(PersistenceUnitTransactionType.RESOURCE_LOCAL)
                .managedClass(Row.class)
                .property(PersistenceUnitProperties.JDBC_DRIVER, "org.h2.Driver")
                .property(PersistenceUnitProperties.JDBC_URL, url)
                .property(PersistenceUnitProperties.JDBC_USER, "sa")
                .property(PersistenceUnitProperties.JDBC_PASSWORD, "")
                .property(PersistenceUnitProperties.WEAVING, "false")
                .property(PersistenceUnitProperties.LOGGING_LEVEL, "OFF")
                .createEntityManagerFactory()) {
            emf.unwrap(ServerSession.class).getLogin().setDelayBetweenConnectionAttempts(1);
            try (EntityManager em = emf.createEntityManager(Map.of(
                    EntityManagerProperties.NON_JTA_DATASOURCE, dataSource(),
                    EntityManagerProperties.JDBC_USER, "",
                    EntityManagerProperties.EXCLUSIVE_CONNECTION_MODE, ExclusiveConnectionMode.Always))) {
                for (int id = 1; id <= 3; id++) {
                    em.getTransaction().begin();
                    em.persist(new Row(id));
                    em.getTransaction().commit();
                    assertEquals(1, openConnections());
                    connections.get(connections.size() - 1).dead = true;
                }
            }
            assertEquals(0, openConnections());
        }
        assertEquals(3, rows());
    }

    /** The check of the connection may be wrong. Clearing the customizer may commit too, so the rollback comes first. */
    @Test(timeout = 10000)
    public void workingConnectionIsTakenForDead() throws SQLException {
        customize = true;
        databaseSession(false);
        insertWithoutSession();
        events.clear();
        failQueryAndCheck();
        assertEquals(List.of("rollback", "clear", "rollback", "close", "customize"), events);
        assertEquals(0, rows());
        assertEquals(1, openConnections());
    }

    /** The session doesn't know the work any more after the rollback failed. The driver ignores abort, as H2 does. */
    @Test(timeout = 10000)
    public void unfinishedWorkOfFailedRollback() throws SQLException {
        for (boolean isValidTimesOut : new boolean[] {false, true}) {
            maxConnections = 2;
            connections.clear();
            TestConnection replaced = failRollback();
            replaced.isValidTimesOut = isValidTimesOut;
            failQueryAndCheck();
            assertEquals(List.of("rollback"), events);
            session.logout();
            replaced.connection.close();
            assertEquals(0, rows());
        }
    }

    @Test(timeout = 10000)
    public void unfinishedWorkIsAborted() throws SQLException {
        TestConnection replaced = failRollback();
        replaced.supportsAbort = true;
        failQueryAndCheck();
        assertEquals(List.of("rollback", "abort", "close"), events);
        assertEquals(0, rows());
        assertEquals(1, openConnections());
    }

    /** Only the wrapper fails, its connection still has the work. */
    @Test(timeout = 10000)
    public void autoCommitModeIsUnknown() throws SQLException {
        databaseSession(false);
        insertWithoutSession();
        connection(session).failAutoCommit = true;
        events.clear();
        failQueryAndCheck();
        assertEquals(List.of("rollback", "close"), events);
        assertEquals(0, rows());
        assertEquals(1, openConnections());
    }

    @Test(timeout = 10000)
    public void autoCommitModeIsUnknownAfterFailedRollback() throws SQLException {
        for (boolean abort : new boolean[] {true, false}) {
            maxConnections = 2;
            connections.clear();
            TestConnection replaced = failRollback();
            replaced.failAutoCommit = true;
            replaced.supportsAbort = abort;
            failQueryAndCheck();
            assertEquals(abort ? List.of("rollback", "abort", "close") : List.of("rollback"), events);
            assertEquals(0, rows());
            session.logout();
            replaced.connection.close();
        }
        assertEquals(0, rows());
    }

    /** A logout must not commit what the replacement didn't commit. */
    @Test(timeout = 10000)
    public void logoutWithUnfinishedWork() throws SQLException {
        TestConnection kept = failRollback();
        databaseDown = true;
        failNextCheck = true;
        assertThrows(DatabaseException.class, () -> session.executeSQL("select MISSING from REPLACED_ROW"));
        session.logout();
        assertEquals(0, kept.returned);
        assertEquals(0, rows());
        kept.connection.close();
    }

    /** H2 doesn't use class 08, and the connection of a pool may not notice that it is closed. It must be returned. */
    @Test(timeout = 10000)
    public void connectionIsLost() throws SQLException {
        for (SQLException failure : List.of(new SQLNonTransientConnectionException("test lost", "90121"),
                new SQLException("test lost", "08006"))) {
            maxConnections = 1;
            connections.clear();
            TestConnection replaced = failRollback();
            replaced.rollbackFailure = failure;
            replaced.hidesClose = true;
            replaced.connection.close();
            failQueryAndCheck();
            assertEquals(1, replaced.returned);
            session.logout();
            assertEquals(0, openConnections());
            assertEquals(0, rows());
        }
    }

    /** The driver says that the connection is lost, but it still works. */
    @Test(timeout = 10000)
    public void connectionIsNotLost() throws SQLException {
        TestConnection replaced = failRollback();
        replaced.rollbackFailure = new SQLException("test interrupted", "08006");
        replaced.supportsAbort = true;
        failQueryAndCheck();
        assertEquals(List.of("rollback", "abort", "close"), events);
        assertEquals(0, rows());
    }

    /** Clearing the customizer would commit the work, so the connection stays as it is. */
    @Test(timeout = 10000)
    public void customizerWouldCommitUnfinishedWork() throws SQLException {
        maxConnections = 2;
        customize = true;
        onClear = () -> accessor(session).getConnection().commit();
        TestConnection replaced = failRollback();
        failQueryAndCheck();
        assertTrue(events.toString(), !events.contains("clear") && !events.contains("close"));
        replaced.connection.close();
        assertEquals(0, rows());
    }

    @Test(timeout = 10000)
    public void customizerFailsWithUnfinishedWork() throws SQLException {
        customize = true;
        onClear = () -> {
            insertWithoutSession();
            // Other languages can throw a checked exception.
            TestReplacedConnection.<RuntimeException>throwUnchecked(new IOException("test clear"));
        };
        databaseSession(false);
        events.clear();
        failQueryAndCheck();
        assertEquals(List.of("clear", "rollback", "close", "customize"), events);
        assertEquals(0, rows());
        assertEquals(1, openConnections());
    }

    /** The query of the customizer must not replace the connection too. */
    @Test(timeout = 10000)
    public void customizerUsesDeadConnection() {
        customize = true;
        onClear = () -> session.executeSQL("select ID from REPLACED_ROW");
        assertReplacedOnce();
        assertEquals(List.of("clear", "close", "customize"), events);
    }

    @Test(timeout = 10000)
    public void customizerConnectsAgain() {
        maxConnections = 2;
        customize = true;
        onClear = () -> accessor(session).reestablishConnection((AbstractSession) session);
        assertReplacedOnce();
    }

    /** The number was incremented on the lost connection. A new connection would return the old one again. */
    @Test(timeout = 10000)
    public void sequenceConnectionDiesAfterUpdate() throws SQLException {
        for (int size : new int[] {1, 5}) {
            maxConnections = openConnections() + 2;
            sequenceSession(size);
            List<Number> values = new ArrayList<>();
            for (int i = 0; i < size; i++) {
                values.add(nextValue());
            }
            TestConnection sequencing = connections.get(connections.size() - 1);
            sequencing.dieAtSequenceSelect = true;
            assertThrows(DatabaseException.class, this::nextValue);
            // There is a new connection for the next number.
            values.add(nextValue());
            assertEquals(1, sequencing.returned);
            assertEquals(size == 1 ? List.of(101L, 102L) : List.of(101L, 102L, 103L, 104L, 105L, 106L),
                    values.stream().map(Number::longValue).toList());
            session.logout();
            assertEquals(0, openConnections());
        }
    }

    /** A connection that isn't prepared must not be used for numbers, and must not stay open. */
    @Test(timeout = 10000)
    public void listenerFailsForNewSequenceConnection() throws SQLException {
        maxConnections = 2;
        sequenceSession(1);
        assertEquals(101, nextValue().intValue());
        SessionEventAdapter listener = new SessionEventAdapter() {
            @Override
            public void postConnect(SessionEvent event) {
                try {
                    insert(((Accessor) event.getResult()).getConnection());
                } catch (SQLException exception) {
                    throw new AssertionError(exception);
                }
                throw new IllegalStateException("test listener");
            }
        };
        session.getEventManager().addListener(listener);
        connections.get(connections.size() - 1).dieAtSequenceSelect = true;
        assertThrows(DatabaseException.class, this::nextValue);
        for (int i = 0; i < 3; i++) {
            assertThrows(IllegalStateException.class, this::nextValue);
            assertEquals(1, openConnections());
        }
        assertEquals(0, rows());
        session.getEventManager().removeListener(listener);
        assertEquals(102, nextValue().intValue());
        assertEquals(2, openConnections());
    }

    /** Other languages can throw a checked exception. The next allocation must not wait for ever. */
    @Test(timeout = 10000)
    public void listenerThrowsCheckedExceptionInCall() throws SQLException {
        maxConnections = 2;
        sequenceSession(1);
        assertEquals(101, nextValue().intValue());
        SessionEventAdapter listener = new SessionEventAdapter() {
            @Override
            public void postConnect(SessionEvent event) {
                // As an open cursor does.
                ((Accessor) event.getResult()).incrementCallCount((AbstractSession) event.getSession());
                TestReplacedConnection.<RuntimeException>throwUnchecked(new IOException("test listener"));
            }
        };
        session.getEventManager().addListener(listener);
        connections.get(connections.size() - 1).dieAtSequenceSelect = true;
        assertThrows(DatabaseException.class, this::nextValue);
        for (int i = 0; i < 2; i++) {
            assertThrows(IOException.class, this::nextValue);
            assertEquals(1, openConnections());
        }
        session.getEventManager().removeListener(listener);
        assertEquals(102, nextValue().intValue());
    }

    @SuppressWarnings("unchecked")
    private static <T extends Throwable> void throwUnchecked(Throwable failure) throws T {
        throw (T) failure;
    }

    /** The listener's row must not be committed, neither when the connection is given up nor at the logout. */
    @Test(timeout = 10000)
    public void newSequenceConnectionIsNotRolledBack() throws SQLException {
        for (boolean abort : new boolean[] {true, false}) {
            maxConnections = openConnections() + 2;
            sequenceSession(1);
            assertEquals(101, nextValue().intValue());
            connections.get(connections.size() - 1).dieAtSequenceSelect = true;
            assertThrows(DatabaseException.class, this::nextValue);
            session.getEventManager().addListener(new SessionEventAdapter() {
                @Override
                public void postConnect(SessionEvent event) {
                    TestConnection created = connections.get(connections.size() - 1);
                    created.failRollback = true;
                    created.supportsAbort = abort;
                    try {
                        insert(created.proxy);
                    } catch (SQLException exception) {
                        throw new AssertionError(exception);
                    }
                    throw new IllegalStateException("test listener");
                }
            });
            assertThrows(IllegalStateException.class, this::nextValue);
            TestConnection created = connections.get(connections.size() - 1);
            assertEquals(abort ? 1 : 0, created.returned);
            assertEquals(0, rows());
            session.logout();
            assertEquals(abort ? 1 : 0, created.returned);
            assertEquals(0, rows());
            created.connection.close();
        }
    }

    /** The connection could be neither rolled back nor replaced at first, and must not commit then. */
    @Test(timeout = 10000)
    public void sequenceConnectionIsRolledBackLater() throws SQLException {
        maxConnections = 2;
        sequenceSession(1);
        assertEquals(101, nextValue().intValue());
        TestConnection sequencing = connections.get(connections.size() - 1);
        sequencing.failRollback = true;
        sequencing.failSequenceSelect = true;
        for (int i = 0; i < 2; i++) {
            assertThrows(DatabaseException.class, this::nextValue);
        }
        assertEquals(0, sequencing.returned);
        sequencing.failRollback = false;
        assertEquals(102, nextValue().intValue());
        assertEquals(1, sequencing.returned);
        assertEquals(2, openConnections());
    }

    /** The pool disconnects its dead connections before the retry. */
    @Test(timeout = 10000)
    public void readWithPool() {
        maxConnections = 10;
        DatabaseLogin login = login();
        login.dontUseExternalConnectionPooling();
        server = (ServerSession) new Project(login).createServerSession(2, 2);
        server.dontLogMessages();
        server.login();
        connections.forEach(connection -> connection.dead = true);
        ClientSession client = server.acquireClientSession();
        assertEquals(0, client.executeSQL("select ID from REPLACED_ROW").size());
        client.release();
    }

    /** The transaction belongs to the external controller. */
    @Test(timeout = 10000)
    public void externalController() throws SQLException {
        databaseSession(true);
        insertWithoutSession();
        failQueryAndCheck();
        assertEquals(List.of("close"), events);
        assertEquals(1, openConnections());
    }

    /** The check may be wrong, and the cursor still reads from the connection. */
    @Test(timeout = 10000)
    public void connectionIsInUse() throws SQLException {
        maxConnections = 2;
        try (var statement = database.createStatement()) {
            statement.execute("insert into REPLACED_ROW values (1), (2)");
        }
        databaseSession(false);
        DataReadQuery query = new DataReadQuery("select ID from REPLACED_ROW");
        query.useCursoredStream(1, 1);
        CursoredStream cursor = (CursoredStream) session.executeQuery(query);
        TestConnection used = connection(session);
        failQueryAndCheck();
        assertEquals(List.of(), events);
        assertEquals(2, cursor.read(2).size());
        cursor.close();
        used.connection.close();
    }

    /** The replaced connection may still work, and closing it could commit. So a reset leaves it alone. */
    @Test(timeout = 10000)
    public void resetDoesNotCloseConnection() throws SQLException {
        maxConnections = 2;
        databaseSession(false);
        insertWithoutSession();
        TestConnection replaced = connection(session);
        new RuntimeServices((AbstractSession) session) { }.resetAllConnections();
        assertEquals(List.of(), events);
        assertEquals(0, rows());
        assertEquals(2, openConnections());
        replaced.connection.close();
    }

    /** The application starts a transaction on the JDBC connection, the accessor doesn't know it. */
    private void insertWithoutSession() throws SQLException {
        insert(accessor(session).getConnection());
    }

    private static void insert(Connection connection) throws SQLException {
        connection.setAutoCommit(false);
        try (var statement = connection.createStatement()) {
            statement.execute(INSERT);
        }
    }

    private TestConnection failRollback() {
        databaseSession(false);
        TestConnection connection = connection(session);
        session.beginTransaction();
        session.executeNonSelectingSQL(INSERT);
        connection.failRollback = true;
        assertThrows(DatabaseException.class, session::rollbackTransaction);
        events.clear();
        return connection;
    }

    private void assertReplacedOnce() {
        databaseSession(false);
        events.clear();
        connection(session).dead = true;
        assertEquals(0, session.executeSQL("select ID from REPLACED_ROW").size());
        assertEquals(2, connections.size());
        assertEquals(1, connections.get(0).returned);
        assertEquals(1, openConnections());
    }

    /** Uses one connection for the numbers and one for everything else. */
    private void sequenceSession(int size) throws SQLException {
        try (var statement = database.createStatement()) {
            statement.execute("create table if not exists ROW_SEQUENCE (SEQ_NAME varchar(20), SEQ_COUNT bigint)");
            statement.execute("delete from ROW_SEQUENCE");
            statement.execute("insert into ROW_SEQUENCE values ('ROW_SEQ', 100)");
        }
        RelationalDescriptor descriptor = new RelationalDescriptor();
        descriptor.setJavaClass(Row.class);
        descriptor.setTableName("REPLACED_ROW");
        descriptor.addPrimaryKeyFieldName("ID");
        descriptor.setSequenceNumberFieldName("ID");
        descriptor.setSequenceNumberName("ROW_SEQ");
        descriptor.addDirectMapping("id", "ID");
        DatabaseLogin login = login();
        TableSequence sequence = new TableSequence("ROW_SEQ", size);
        sequence.setTableName("ROW_SEQUENCE");
        login.addSequence(sequence);
        Project project = new Project(login);
        project.addDescriptor(descriptor);
        session = project.createDatabaseSession();
        session.dontLogMessages();
        session.getSequencingControl().setShouldUseSeparateConnection(true);
        session.login();
    }

    private Number nextValue() {
        return (Number) ((AbstractSession) session).getSequencing().getNextValue(Row.class);
    }

    private void failQueryAndCheck() {
        failNextCheck = true;
        assertThrows(DatabaseException.class, () -> session.executeSQL("select MISSING from REPLACED_ROW"));
        assertEquals(2, connections.size());
    }

    private void databaseSession(boolean externalController) {
        DatabaseLogin login = login();
        if (externalController) {
            login.useExternalTransactionController();
        }
        session = new Project(login).createDatabaseSession();
        session.dontLogMessages();
        session.login();
    }

    /** The pools have their own connections, only the client session uses the data source. */
    private ClientSession nonPooledClient(boolean lazy) {
        if (server == null) {
            DatabaseLogin login = new DatabaseLogin(new H2Platform());
            login.setDriverClassName("org.h2.Driver");
            login.setConnectionString(url);
            login.setUserName("sa");
            login.setPassword("");
            login.setQueryRetryAttemptCount(retryAttempts);
            login.setDelayBetweenConnectionAttempts(1);
            server = (ServerSession) new Project(login).createServerSession(1, 1);
            server.dontLogMessages();
            server.setMaxNumberOfNonPooledConnections(1);
            server.login();
        }
        ConnectionPolicy policy = new ConnectionPolicy(login());
        policy.setIsLazy(lazy);
        if (lazy) {
            policy.setExclusiveMode(ConnectionPolicy.ExclusiveMode.Always);
        }
        return server.acquireClientSession(policy);
    }

    private DatabaseLogin login() {
        DatabaseLogin login = new DatabaseLogin(new CustomizingPlatform());
        login.setConnector(new JNDIConnector(dataSource()));
        login.setQueryRetryAttemptCount(retryAttempts);
        login.setDelayBetweenConnectionAttempts(1);
        return login;
    }

    private DataSource dataSource() {
        return (DataSource) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] {DataSource.class},
                (self, method, arguments) -> {
                    if (!method.getName().equals("getConnection")) {
                        throw new UnsupportedOperationException(method.getName());
                    }
                    if (databaseDown) {
                        throw new SQLException("database is down", "08001");
                    }
                    if (openConnections() >= maxConnections) {
                        throw new SQLException("all connections of the data source are in use");
                    }
                    TestConnection connection = new TestConnection();
                    connection.dead = newConnectionsAreDead;
                    connections.add(connection);
                    return connection.proxy;
                });
    }

    private void assertReleased() {
        assertEquals(0, openConnections());
        assertEquals(0, server.getNumberOfNonPooledConnectionsUsed());
        assertTrue(connections.stream().allMatch(connection -> connection.returned == 1));
    }

    private int openConnections() {
        return (int) connections.stream().filter(connection -> connection.returned == 0).count();
    }

    private int rows() throws SQLException {
        try (var statement = database.createStatement();
             var result = statement.executeQuery("select count(*) from REPLACED_ROW")) {
            result.next();
            return result.getInt(1);
        }
    }

    private static Accessor accessor(Session session) {
        return ((AbstractSession) session).getAccessor();
    }

    private static TestConnection connection(ClientSession client) {
        return (TestConnection) Proxy.getInvocationHandler(client.getWriteConnection().getConnection());
    }

    private static TestConnection connection(DatabaseSession session) {
        return (TestConnection) Proxy.getInvocationHandler(accessor(session).getConnection());
    }

    private class CustomizingPlatform extends H2Platform {
        @Override
        public ConnectionCustomizer createConnectionCustomizer(Accessor accessor, AbstractSession session) {
            return customize ? new TestCustomizer(accessor, session) : null;
        }

        @Override
        public boolean wasFailureCommunicationBased(SQLException exception, Connection connection,
                AbstractSession sessionForProfile) {
            if (failNextCheck) {
                failNextCheck = false;
                return true;
            }
            return super.wasFailureCommunicationBased(exception, connection, sessionForProfile);
        }
    }

    private class TestCustomizer extends ConnectionCustomizer {
        private boolean active;

        TestCustomizer(Accessor accessor, Session session) {
            super(accessor, session);
        }

        @Override
        public void customize() {
            active = true;
            events.add("customize");
        }

        @Override
        public boolean isActive() {
            return active;
        }

        @Override
        public void clear() {
            events.add("clear");
            try {
                onClear.run();
            } catch (SQLException exception) {
                throw new IllegalStateException(exception);
            } finally {
                active = false;
            }
        }
    }

    private interface Action {
        void run() throws SQLException;
    }

    @Entity(name = "ReplacedRow")
    @Table(name = "REPLACED_ROW")
    public static class Row {
        @Id
        private int id;

        public Row() {
        }

        Row(int id) {
            this.id = id;
        }
    }

    /** Commits when it is closed, as Oracle does. The driver has no isValid. */
    private class TestConnection implements InvocationHandler {
        private final Connection connection = DriverManager.getConnection(url, "sa", "");
        private final Connection proxy = (Connection) Proxy.newProxyInstance(
                getClass().getClassLoader(), new Class<?>[] {Connection.class}, this);
        private boolean dead;
        private boolean dieAtSequenceSelect;
        private boolean failAutoCommit;
        private boolean failRollback;
        private SQLException rollbackFailure = new SQLException("test rollback");
        private boolean hidesClose;
        private boolean failSequenceSelect;
        private boolean isValidTimesOut;
        private boolean supportsAbort;
        private int returned;

        TestConnection() throws SQLException {
        }

        @Override
        public Object invoke(Object self, Method method, Object[] arguments) throws Throwable {
            if (method.getName().equals("close")) {
                close();
                return null;
            }
            if (method.getName().equals("isClosed") && hidesClose) {
                return false;
            }
            if (method.getName().equals("isValid")) {
                if (isValidTimesOut) {
                    return false;
                }
                throw new AbstractMethodError("driver without isValid");
            }
            if (dead && !method.getName().equals("isClosed")) {
                throw new SQLException("dead connection", "08006");
            }
            if (method.getName().equals("getAutoCommit") && failAutoCommit) {
                throw new SQLException("test auto-commit");
            }
            if (method.getName().equals("rollback")) {
                events.add("rollback");
                if (failRollback) {
                    throw rollbackFailure;
                }
            }
            if (method.getName().equals("abort") && supportsAbort) {
                events.add("abort");
                connection.close();
                return null;
            }
            if (failSequenceSelect && method.getName().equals("prepareStatement")
                    && ((String) arguments[0]).startsWith("SELECT")) {
                failSequenceSelect = false;
                failNextCheck = true;
                throw new SQLException("test select");
            }
            if (dieAtSequenceSelect && method.getName().equals("prepareStatement")
                    && ((String) arguments[0]).startsWith("SELECT")) {
                // H2 rolls back.
                connection.close();
            }
            try {
                return method.invoke(connection, arguments);
            } catch (InvocationTargetException e) {
                throw e.getCause();
            }
        }

        private void close() throws SQLException {
            if (returned > 0) {
                return;
            }
            returned++;
            events.add("close");
            if (!dead && !connection.isClosed() && !connection.getAutoCommit()) {
                connection.commit();
            }
            connection.close();
            if (failClose) {
                throw new SQLException("test close");
            }
        }
    }
}
