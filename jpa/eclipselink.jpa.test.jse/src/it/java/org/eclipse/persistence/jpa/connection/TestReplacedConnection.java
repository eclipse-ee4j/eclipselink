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

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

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
import org.eclipse.persistence.exceptions.DatabaseException;
import org.eclipse.persistence.internal.databaseaccess.Accessor;
import org.eclipse.persistence.internal.databaseaccess.ConnectionCustomizer;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.jpa.PersistenceProvider;
import org.eclipse.persistence.platform.database.H2Platform;
import org.eclipse.persistence.queries.DataModifyQuery;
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

/** A connection that is replaced by a new one has to be closed, without committing its unfinished work. */
public class TestReplacedConnection {
    private static final String INSERT = "insert into REPLACED_ROW values (1)";
    private static final String DELETE = "delete from REPLACED_ROW where ID = 0";

    /** All connections of the data source, which allows only one open connection. */
    private final List<TestConnection> connections = new ArrayList<>();
    private final List<String> events = new ArrayList<>();
    private String url;
    private Connection database;
    private ServerSession server;
    private DatabaseSession session;
    private boolean databaseDown;
    private boolean newConnectionsAreDead;
    private boolean failClose;
    private boolean customize;
    private boolean batchWriting;
    private boolean bindParameters;
    private int isolationLevel = Connection.TRANSACTION_READ_COMMITTED;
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

    @Test(timeout = 10000)
    public void openTransactionOfDatabaseSession() throws SQLException {
        databaseSession(false);
        session.beginTransaction();
        session.executeNonSelectingSQL(INSERT);
        List<String> published = new ArrayList<>();
        accessor(session).getSequencingCallback(() -> accessor -> published.add("sequence numbers"));
        reestablish();
        assertEquals(List.of("rollback", "close"), events);
        assertEquals(0, rows());
        assertEquals(1, openConnections());
        session.commitTransaction();
        assertEquals(List.of(), published);
        assertEquals(0, rows());
        session.beginTransaction();
        session.executeNonSelectingSQL(INSERT);
        session.commitTransaction();
        assertEquals(1, rows());
    }

    /** Statements that wait in the batch belong to the transaction that is rolled back. */
    @Test(timeout = 10000)
    public void batchedStatementsAreDiscarded() throws SQLException {
        for (boolean bind : new boolean[] {true, false}) {
            batchWriting = true;
            bindParameters = bind;
            databaseSession(false);
            session.beginTransaction();
            executeBatched(1);
            executeBatched(1);
            reestablish();
            session.commitTransaction();
            session.beginTransaction();
            executeBatched(2);
            session.commitTransaction();
            assertEquals(1, rows());
            session.beginTransaction();
            session.executeNonSelectingSQL("delete from REPLACED_ROW");
            session.commitTransaction();
            session.logout();
        }
    }

    /** The new connection isn't in a transaction, so it gets the isolation level of the login. */
    @Test(timeout = 10000)
    public void isolationLevelAfterOpenTransaction() throws SQLException {
        isolationLevel = Connection.TRANSACTION_SERIALIZABLE;
        databaseSession(false);
        session.beginTransaction();
        reestablish();
        assertEquals(isolationLevel, accessor(session).getConnection().getTransactionIsolation());
        session.rollbackTransaction();
    }

    /** A second connection would exceed the maximum of the data source. */
    @Test(timeout = 30000)
    public void parallelResets() throws Exception {
        databaseSession(false);
        ExecutorService executor = Executors.newFixedThreadPool(4);
        try {
            List<Future<?>> resets = new ArrayList<>();
            for (int i = 0; i < 200; i++) {
                resets.add(executor.submit(this::reestablish));
            }
            for (Future<?> reset : resets) {
                reset.get();
            }
        } finally {
            executor.shutdownNow();
        }
        assertEquals(201, connections.size());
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
        reestablish();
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

    /** The application started the transaction on the JDBC connection, the accessor doesn't know it. */
    @Test(timeout = 10000)
    public void unknownTransactionOfDatabaseSession() throws SQLException {
        databaseSession(false);
        Connection connection = accessor(session).getConnection();
        connection.setAutoCommit(false);
        try (var statement = connection.createStatement()) {
            statement.execute(INSERT);
        }
        reestablish();
        assertEquals(List.of("rollback", "close"), events);
        assertEquals(0, rows());
        assertEquals(1, openConnections());
    }

    /** Clearing the customizer may end the database session, for example a proxy session of Oracle. */
    @Test(timeout = 10000)
    public void rollbackBeforeCustomizerIsCleared() {
        customize = true;
        databaseSession(false);
        session.beginTransaction();
        session.executeNonSelectingSQL(INSERT);
        events.clear();
        reestablish();
        assertEquals(List.of("rollback", "clear", "close", "customize"),
                events.stream().distinct().toList());
        session.rollbackTransaction();
    }

    @Test(timeout = 10000)
    public void transactionOfExternalController() {
        databaseSession(true);
        session.beginTransaction();
        session.executeNonSelectingSQL(DELETE);
        reestablish();
        assertEquals(List.of("close"), events);
        assertEquals(1, openConnections());
        session.rollbackTransaction();
    }

    private void reestablish() {
        new RuntimeServices((AbstractSession) session) { }.resetAllConnections();
    }

    private void executeBatched(int id) {
        DataModifyQuery query = new DataModifyQuery("insert into REPLACED_ROW values (#ID)");
        query.addArgument("ID", Integer.class);
        query.setIsBatchExecutionSupported(true);
        session.executeQuery(query, List.of(id));
    }

    private void databaseSession(boolean externalController) {
        DatabaseLogin login = login();
        login.setTransactionIsolation(isolationLevel);
        if (batchWriting) {
            login.useBatchWriting();
            login.useJDBCBatchWriting();
            login.setShouldBindAllParameters(bindParameters);
        }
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
                    if (openConnections() > 0) {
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
            active = false;
            events.add("clear");
        }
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

    /** Commits when it is closed, as Oracle does. */
    private class TestConnection implements InvocationHandler {
        private final Connection connection = DriverManager.getConnection(url, "sa", "");
        private final Connection proxy = (Connection) Proxy.newProxyInstance(
                getClass().getClassLoader(), new Class<?>[] {Connection.class}, this);
        private boolean dead;
        private int returned;

        TestConnection() throws SQLException {
        }

        @Override
        public Object invoke(Object self, Method method, Object[] arguments) throws Throwable {
            if (method.getName().equals("close")) {
                close();
                return null;
            }
            if (dead && !method.getName().equals("isClosed")) {
                throw new SQLException("dead connection", "08006");
            }
            if (method.getName().equals("rollback")) {
                events.add("rollback");
            }
            try {
                return method.invoke(connection, arguments);
            } catch (InvocationTargetException e) {
                throw e.getCause();
            }
        }

        private void close() throws SQLException {
            if (connection.isClosed()) {
                return;
            }
            returned++;
            events.add("close");
            if (!connection.getAutoCommit()) {
                connection.commit();
            }
            connection.close();
            if (failClose) {
                throw new SQLException("test close");
            }
        }
    }
}
