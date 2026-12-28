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
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import jakarta.persistence.Entity;
import jakarta.persistence.EntityAgent;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Id;
import jakarta.persistence.PersistenceConfiguration;
import jakarta.persistence.PersistenceUnitTransactionType;
import jakarta.persistence.Query;
import jakarta.persistence.Table;

import org.eclipse.persistence.config.ExclusiveConnectionMode;
import org.eclipse.persistence.config.PersistenceUnitProperties;
import org.eclipse.persistence.jpa.PersistenceProvider;
import org.eclipse.persistence.queries.Cursor;
import org.eclipse.persistence.queries.ReadAllQuery;
import org.eclipse.persistence.sessions.SessionEvent;
import org.eclipse.persistence.sessions.SessionEventAdapter;
import org.eclipse.persistence.sessions.server.ConnectionPool;
import org.eclipse.persistence.sessions.server.ServerSession;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

/** The connections that reads need if the write connection is acquired eagerly, as documented for the property. */
public class TestEagerWriteConnection {
    private String url;
    private Connection database;
    private EntityManagerFactory emf;

    @Before
    public void createDatabase() throws Exception {
        url = "jdbc:h2:mem:eager-write-" + UUID.randomUUID();
        database = DriverManager.getConnection(url, "sa", "");
        try (var statement = database.createStatement()) {
            statement.execute("create table EAGER_COUNTRY (ID integer primary key, NAME varchar(255))");
            statement.execute("insert into EAGER_COUNTRY values (1, 'country'), (2, 'second country'), (3, 'third country')");
        }
    }

    @After
    public void closeUnit() throws Exception {
        try {
            if (emf != null) {
                emf.close();
            }
        } finally {
            database.close();
        }
    }

    @Test(timeout = 10000)
    public void transactionalModeReadsThroughSecondConnection() {
        createUnit(2, Map.of());
        assertEquals("the read uses a connection besides the write connection", 2, mostConnectionsUsedByRead());
    }

    /** An open cursor keeps its connection, so another read needs a third one. */
    @Test(timeout = 10000)
    public void readWithOpenCursorUsesThirdConnection() {
        createUnit(3, Map.of());
        ConnectionPool pool = emf.unwrap(ServerSession.class).getDefaultConnectionPool();
        AtomicInteger most = recordMostConnectionsInUse(pool);
        try (EntityManager em = emf.createEntityManager()) {
            Query query = em.createQuery("select c from EagerWriteCountry c order by c.id");
            query.unwrap(ReadAllQuery.class).useCursoredStream(1, 1);
            Cursor cursor = (Cursor) query.getSingleResult();
            assertEquals("country", ((Country) cursor.next()).name);
            assertFalse(cursor.isClosed());
            assertEquals("third country", em.find(Country.class, 3).name);
            assertFalse(cursor.isClosed());
            cursor.close();
        }
        assertEquals(3, most.get());
        assertEquals(0, connectionsInUse(pool));
    }

    /** An entity agent holds a write connection, too. */
    @Test(timeout = 10000)
    public void readWithEntityAgentUsesThirdConnection() {
        createUnit(3, Map.of());
        ConnectionPool pool = emf.unwrap(ServerSession.class).getDefaultConnectionPool();
        AtomicInteger most = recordMostConnectionsInUse(pool);
        try (EntityManager em = emf.createEntityManager(); EntityAgent agent = emf.createEntityAgent()) {
            assertEquals("country", em.find(Country.class, 1).name);
            assertEquals("second country", agent.get(Country.class, 2).name);
        }
        assertEquals(3, most.get());
        assertEquals(0, connectionsInUse(pool));
    }

    @Test(timeout = 10000)
    public void alwaysModeReadsThroughWriteConnection() {
        createUnit(1, Map.of(PersistenceUnitProperties.EXCLUSIVE_CONNECTION_MODE, ExclusiveConnectionMode.Always));
        assertEquals(1, mostConnectionsUsedByRead());
    }

    @Test(timeout = 10000)
    public void separateReadPoolLeavesWritePoolAlone() {
        createUnit(1, Map.of(
                PersistenceUnitProperties.CONNECTION_POOL_READ + PersistenceUnitProperties.CONNECTION_POOL_INITIAL, "1",
                PersistenceUnitProperties.CONNECTION_POOL_READ + PersistenceUnitProperties.CONNECTION_POOL_MIN, "1",
                PersistenceUnitProperties.CONNECTION_POOL_READ + PersistenceUnitProperties.CONNECTION_POOL_MAX, "1"));
        AtomicInteger mostRead = recordMostConnectionsInUse(emf.unwrap(ServerSession.class).getReadConnectionPool());
        assertEquals(1, mostConnectionsUsedByRead());
        assertEquals("the read uses the read pool", 1, mostRead.get());
    }

    /** Return the most connections of the default pool that were in use at once while an entity manager read an entity. */
    private int mostConnectionsUsedByRead() {
        ConnectionPool pool = emf.unwrap(ServerSession.class).getDefaultConnectionPool();
        AtomicInteger most = recordMostConnectionsInUse(pool);
        try (EntityManager em = emf.createEntityManager()) {
            assertEquals("country", em.find(Country.class, 1).name);
            assertEquals("the write connection is held", 1, connectionsInUse(pool));
        }
        assertEquals(0, connectionsInUse(pool));
        return most.get();
    }

    private AtomicInteger recordMostConnectionsInUse(ConnectionPool pool) {
        AtomicInteger most = new AtomicInteger();
        emf.unwrap(ServerSession.class).getEventManager().addListener(new SessionEventAdapter() {
            @Override
            public void postAcquireConnection(SessionEvent event) {
                most.accumulateAndGet(connectionsInUse(pool), Math::max);
            }
        });
        return most;
    }

    private static int connectionsInUse(ConnectionPool pool) {
        return pool.getTotalNumberOfConnections() - pool.getConnectionsAvailable().size();
    }

    private void createUnit(int maxConnections, Map<String, String> properties) {
        PersistenceConfiguration configuration = new PersistenceConfiguration("eager-write-" + UUID.randomUUID())
                .provider(PersistenceProvider.class.getName())
                .transactionType(PersistenceUnitTransactionType.RESOURCE_LOCAL)
                .managedClass(Country.class)
                .property(PersistenceUnitProperties.JDBC_DRIVER, "org.h2.Driver")
                .property(PersistenceUnitProperties.JDBC_URL, url)
                .property(PersistenceUnitProperties.JDBC_USER, "sa")
                .property(PersistenceUnitProperties.JDBC_PASSWORD, "")
                .property(PersistenceUnitProperties.EXCLUSIVE_CONNECTION_IS_LAZY, "false")
                .property(PersistenceUnitProperties.CONNECTION_POOL + PersistenceUnitProperties.CONNECTION_POOL_INITIAL, "1")
                .property(PersistenceUnitProperties.CONNECTION_POOL + PersistenceUnitProperties.CONNECTION_POOL_MIN, "1")
                .property(PersistenceUnitProperties.CONNECTION_POOL + PersistenceUnitProperties.CONNECTION_POOL_MAX,
                        String.valueOf(maxConnections))
                .property(PersistenceUnitProperties.WEAVING, "false")
                .property(PersistenceUnitProperties.LOGGING_LEVEL, "OFF");
        properties.forEach(configuration::property);
        emf = configuration.createEntityManagerFactory();
    }

    @Entity(name = "EagerWriteCountry")
    @Table(name = "EAGER_COUNTRY")
    public static class Country {
        @Id
        public int id;
        public String name;
    }
}
