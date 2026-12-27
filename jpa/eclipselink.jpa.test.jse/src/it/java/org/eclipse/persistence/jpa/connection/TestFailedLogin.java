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

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;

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
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.jpa.PersistenceProvider;
import org.eclipse.persistence.sessions.Connector;
import org.eclipse.persistence.sessions.DatabaseLogin;
import org.eclipse.persistence.sessions.DefaultConnector;
import org.eclipse.persistence.sessions.Session;
import org.eclipse.persistence.sessions.UnitOfWork;
import org.eclipse.persistence.sessions.server.ClientSession;
import org.eclipse.persistence.sessions.server.ConnectionPolicy;
import org.eclipse.persistence.sessions.server.ServerSession;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;

/** A failed login of a separate connection must fail once, it must neither be repeated nor block. */
public class TestFailedLogin {
    /** H2 refuses this one at once, but delays the answer to a wrong user or password. */
    private static final String MISSING_DATABASE = "jdbc:h2:mem:failed-login-missing;IFEXISTS=TRUE";

    private String url;
    private Connection database;
    private EntityManagerFactory emf;
    private ServerSession server;

    @Before
    public void createUnit() throws Exception {
        url = "jdbc:h2:mem:failed-login-" + UUID.randomUUID();
        database = DriverManager.getConnection(url, "sa", "");
        database.createStatement().execute("CREATE TABLE FL_ITEM (ID INTEGER PRIMARY KEY)");
        emf = new PersistenceConfiguration("failed-login-" + UUID.randomUUID())
                .provider(PersistenceProvider.class.getName())
                .transactionType(PersistenceUnitTransactionType.RESOURCE_LOCAL)
                .managedClass(Item.class)
                .property(PersistenceUnitProperties.JDBC_DRIVER, "org.h2.Driver")
                .property(PersistenceUnitProperties.JDBC_URL, url)
                .property(PersistenceUnitProperties.JDBC_USER, "sa")
                .property(PersistenceUnitProperties.JDBC_PASSWORD, "")
                .property(PersistenceUnitProperties.WEAVING, "false")
                .property(PersistenceUnitProperties.LOGGING_LEVEL, "OFF")
                .createEntityManagerFactory();
        server = emf.unwrap(ServerSession.class);
    }

    @After
    public void closeUnit() throws Exception {
        try (Connection connection = database; EntityManagerFactory unit = emf) {
            // Only close.
        }
    }

    @Test(timeout = 30000)
    public void wrongUser() {
        assertLoginFails("28000", Map.of(EntityManagerProperties.JDBC_USER, "nobody",
                EntityManagerProperties.JDBC_PASSWORD, "wrong"));
    }

    @Test(timeout = 10000)
    public void missingDatabase() {
        assertLoginFails("90146", Map.of(EntityManagerProperties.JDBC_URL, MISSING_DATABASE));
    }

    @Test(timeout = 10000)
    public void missingDatabaseWithExclusiveConnection() {
        assertLoginFails("90146", Map.of(EntityManagerProperties.JDBC_URL, MISSING_DATABASE,
                EntityManagerProperties.EXCLUSIVE_CONNECTION_MODE, ExclusiveConnectionMode.Always));
    }

    @Test(timeout = 10000)
    public void loginIsNotRepeated() {
        int[] logins = new int[1];
        DefaultConnector connector = new DefaultConnector("org.h2.Driver", "", MISSING_DATABASE) {
            @Override
            public Connection connect(Properties properties, Session session) {
                logins[0]++;
                return super.connect(properties, session);
            }
        };
        assertLoginFails(connector);
        assertEquals(1, logins[0]);
    }

    /** Without a limit nothing blocks, but the login must not be repeated until the stack overflows. */
    @Test(timeout = 10000)
    public void unlimitedSeparateConnections() {
        server.setMaxNumberOfNonPooledConnections(ServerSession.NO_MAX);
        assertLoginFails(new DefaultConnector("org.h2.Driver", "", MISSING_DATABASE));
    }

    /** An own connector may build the exception for its session in the same way. */
    @Test(timeout = 10000)
    public void ownConnector() {
        int[] logins = new int[1];
        SQLException failure = new SQLException("test login");
        DatabaseException exception = assertLoginFails(new FailingConnector(failure, logins));
        assertSame(failure, exception.getInternalException());
        assertEquals(1, logins[0]);
    }

    /** The unit of work reads statement counters after the failure, that must not log in again. */
    @Test(timeout = 10000)
    public void failedWriteDoesNotLogInAgain() {
        for (boolean commit : new boolean[] {false, true}) {
            int[] logins = new int[1];
            ClientSession client = acquireClientSession(new FailingConnector(new SQLException("test login"), logins));
            try {
                UnitOfWork unit = client.acquireUnitOfWork();
                unit.registerNewObject(new Item(1));
                assertThrows(DatabaseException.class, commit ? unit::commit : unit::writeChanges);
                assertEquals(1, logins[0]);
                assertFalse(client.isInTransaction());
            } finally {
                client.release();
            }
            assertServerIsUsable();
        }
    }

    /** For example if a data source is not found. */
    @Test(timeout = 10000)
    public void otherFailureEndsTransaction() {
        IllegalStateException failure = new IllegalStateException("test lookup");
        ClientSession client = acquireClientSession(new DefaultConnector() {
            @Override
            public Connection connect(Properties properties, Session session) {
                throw failure;
            }
        });
        try {
            UnitOfWork unit = client.acquireUnitOfWork();
            unit.registerNewObject(new Item(1));
            assertSame(failure, assertThrows(IllegalStateException.class, unit::commit));
            assertFalse(client.isInTransaction());
        } finally {
            client.release();
        }
    }

    private void assertLoginFails(String sqlState, Map<String, Object> properties) {
        try (EntityManager em = emf.createEntityManager(properties)) {
            em.getTransaction().begin();
            em.persist(new Item(1));
            RuntimeException failure = assertThrows(RuntimeException.class, em::flush);
            Throwable cause = failure;
            while (cause.getCause() != null && !(cause instanceof SQLException)) {
                cause = cause.getCause();
            }
            assertEquals(sqlState, ((SQLException) cause).getSQLState());
            em.getTransaction().rollback();
        }
        assertServerIsUsable();
    }

    private ClientSession acquireClientSession(Connector connector) {
        DatabaseLogin login = (DatabaseLogin) server.getLogin().clone();
        login.setConnector(connector);
        ConnectionPolicy policy = new ConnectionPolicy(login);
        policy.setIsLazy(true);
        return server.acquireClientSession(policy);
    }

    private DatabaseException assertLoginFails(Connector connector) {
        ClientSession client = acquireClientSession(connector);
        DatabaseException failure;
        try {
            client.beginTransaction();
            failure = assertThrows(DatabaseException.class,
                    () -> client.executeNonSelectingSQL("DELETE FROM FL_ITEM"));
            assertSame(client, failure.getSession());
            // Exception handlers can ask for the connection that failed.
            assertNotNull(failure.getAccessor());
            assertFalse(client.hasWriteConnection());
            client.rollbackTransaction();
        } finally {
            client.release();
        }
        assertServerIsUsable();
        return failure;
    }

    /** Nothing is in use, and a login with the right password works. */
    private void assertServerIsUsable() {
        assertEquals(0, server.getNumberOfNonPooledConnectionsUsed());
        try (EntityManager em = emf.createEntityManager(Map.of(EntityManagerProperties.JDBC_URL, url,
                EntityManagerProperties.JDBC_USER, "sa", EntityManagerProperties.JDBC_PASSWORD, ""))) {
            em.getTransaction().begin();
            em.persist(new Item(2));
            em.flush();
            em.getTransaction().rollback();
        }
        assertEquals(0, server.getNumberOfNonPooledConnectionsUsed());
    }

    private record FailingConnector(SQLException failure, int[] logins) implements Connector {
        @Override
        public Connection connect(Properties properties, Session session) {
            logins[0]++;
            throw DatabaseException.sqlException(failure, (AbstractSession) session, true);
        }

        @Override
        public Object clone() {
            return this;
        }

        @Override
        public String getConnectionDetails() {
            return "";
        }

        @Override
        public void toString(java.io.PrintWriter writer) {
            // Nothing to print.
        }
    }

    @Entity(name = "FailedLoginItem")
    @Table(name = "FL_ITEM")
    public static class Item {
        @Id
        private int id;

        public Item() {
        }

        Item(int id) {
            this.id = id;
        }
    }
}
