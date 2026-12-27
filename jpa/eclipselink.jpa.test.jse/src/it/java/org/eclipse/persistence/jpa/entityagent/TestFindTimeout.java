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
package org.eclipse.persistence.jpa.entityagent;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import jakarta.persistence.CacheRetrieveMode;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityAgent;
import jakarta.persistence.EntityHandler;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Id;
import jakarta.persistence.LockModeType;
import jakarta.persistence.PersistenceConfiguration;
import jakarta.persistence.PersistenceUnitTransactionType;
import jakarta.persistence.QueryTimeoutException;
import jakarta.persistence.Table;
import jakarta.persistence.Timeout;
import jakarta.persistence.TypedQuery;

import org.eclipse.persistence.config.PersistenceUnitProperties;
import org.eclipse.persistence.config.QueryHints;
import org.eclipse.persistence.internal.databaseaccess.DatabaseCall;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.jpa.JpaHelper;
import org.eclipse.persistence.jpa.PersistenceProvider;
import org.eclipse.persistence.queries.ReadObjectQuery;
import org.eclipse.persistence.sessions.SessionEvent;
import org.eclipse.persistence.sessions.SessionEventAdapter;
import org.eclipse.persistence.sessions.server.ServerSession;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertThrows;

/**
 * A timeout passed to an operation that reads by primary key reaches the database call. Without joins and graphs
 * these operations use the prepared read query of the descriptor, which all sessions share.
 */
public class TestFindTimeout {
    private static final Timeout TIMEOUT = Timeout.milliseconds(3000);

    private final String databaseName = "find-timeout-" + UUID.randomUUID();
    private final List<Integer> timeouts = Collections.synchronizedList(new ArrayList<>());
    private final List<TimeUnit> units = Collections.synchronizedList(new ArrayList<>());
    private Connection database;
    private EntityManagerFactory emf;

    @Before
    public void createDatabase() throws SQLException {
        database = DriverManager.getConnection("jdbc:h2:mem:" + databaseName, "sa", "");
        try (var statement = database.createStatement()) {
            statement.execute("CREATE TABLE FIND_TIMEOUT_ITEM (ID INTEGER PRIMARY KEY, NAME VARCHAR(20))");
            statement.execute("INSERT INTO FIND_TIMEOUT_ITEM VALUES (1, 'one'), (2, 'two')");
            statement.execute("CREATE VIEW FIND_TIMEOUT_SLOW AS SELECT 1 AS ID, SUM(SIN(X)) AS TOTAL FROM SYSTEM_RANGE(1, 100000000)");
        }
        createFactory(Map.of());
    }

    @After
    public void close() throws SQLException {
        try {
            emf.close();
        } finally {
            database.close();
        }
    }

    @Test
    public void agentFind() {
        assertAgentTimeouts(agent -> assertNotNull(agent.find(Item.class, 1, TIMEOUT)), 3000);
    }

    @Test
    public void agentGet() {
        assertAgentTimeouts(agent -> agent.get(Item.class, 1, TIMEOUT), 3000);
    }

    @Test
    public void agentFindMultiple() {
        assertAgentTimeouts(agent -> assertEquals(2, agent.findMultiple(Item.class, List.of(1, 2), TIMEOUT).size()), 3000, 3000);
    }

    @Test
    public void agentGetMultiple() {
        assertAgentTimeouts(agent -> agent.getMultiple(Item.class, List.of(1, 2), TIMEOUT), 3000, 3000);
    }

    @Test
    public void agentFindWithGraph() {
        assertAgentTimeouts(agent -> agent.find(agent.createEntityGraph(Item.class), 1, TIMEOUT), 3000);
    }

    @Test
    public void agentFindWithLock() {
        assertAgentTimeouts(agent -> {
            agent.getTransaction().begin();
            agent.find(Item.class, 1, LockModeType.PESSIMISTIC_WRITE, TIMEOUT);
            agent.getTransaction().commit();
        }, 3000);
    }

    @Test
    public void agentFindInTransaction() {
        assertAgentTimeouts(agent -> {
            agent.getTransaction().begin();
            agent.find(Item.class, 1, TIMEOUT);
            agent.getTransaction().commit();
        }, 3000);
    }

    /** The timeout of one operation must not stay in the shared query of the descriptor. */
    @Test
    public void agentFindWithDifferentTimeouts() {
        assertAgentTimeouts(agent -> {
            agent.find(Item.class, 1);
            agent.find(Item.class, 1, TIMEOUT);
            agent.find(Item.class, 1, Timeout.seconds(7));
            agent.find(Item.class, 1);
            agent.refresh(agent.find(Item.class, 1));
        }, 0, 3000, 7000, 0, 0, 0);
    }

    @Test
    public void timeoutPropertyOfAgent() {
        assertAgentTimeouts(agent -> {
            agent.setProperty(QueryHints.QUERY_TIMEOUT, 5000);
            Item item = agent.find(Item.class, 1);
            agent.refresh(item);
            agent.refreshMultiple(List.of(item));
            agent.find(Item.class, 1, TIMEOUT);
        }, 5000, 5000, 5000, 3000);
    }

    @Test
    public void timeoutPropertyWithUnit() {
        assertAgentTimeouts(agent -> {
            agent.setProperty(QueryHints.QUERY_TIMEOUT_UNIT, TimeUnit.SECONDS);
            agent.setProperty(QueryHints.QUERY_TIMEOUT, 5);
            agent.find(Item.class, 1);
        }, 5);
    }

    @Test
    public void timeoutReplacesTheOneOfTheUnit() {
        emf.close();
        createFactory(Map.of(PersistenceUnitProperties.QUERY_TIMEOUT, "9000"));
        assertAgentTimeouts(agent -> {
            agent.find(Item.class, 1, TIMEOUT);
            agent.find(Item.class, 1, Timeout.milliseconds(0));
        }, 3000, 0);
    }

    /** A timeout option is in milliseconds. A timeout property without a unit has the one of the persistence unit. */
    @Test
    public void timeUnitOfTheUnit() {
        emf.close();
        createFactory(Map.of(PersistenceUnitProperties.QUERY_TIMEOUT_UNIT, "SECONDS"));
        for (int i = 1; i <= 2; i++) {
            assertAgentTimeouts(agent -> {
                Item item = agent.find(Item.class, 1, TIMEOUT);
                agent.setProperty(QueryHints.QUERY_TIMEOUT, 6);
                agent.find(Item.class, 1);
                agent.refresh(item);
            }, 3000, 6, 6);
            assertEquals(List.of(TimeUnit.MILLISECONDS, TimeUnit.SECONDS, TimeUnit.SECONDS), units);
        }
        assertManagerTimeouts(manager -> {
            Item item = manager.find(Item.class, 1, TIMEOUT);
            manager.refresh(item, TIMEOUT);
            manager.refresh(item, Map.of(QueryHints.QUERY_TIMEOUT, 6));
            manager.getTransaction().begin();
            manager.lock(item, LockModeType.PESSIMISTIC_WRITE, Map.of(QueryHints.QUERY_TIMEOUT, 6));
            manager.getTransaction().rollback();
        }, 3000, 3000, 6, 6);
        assertEquals(List.of(TimeUnit.MILLISECONDS, TimeUnit.MILLISECONDS, TimeUnit.SECONDS, TimeUnit.SECONDS), units);
    }

    /** The unit can also be set on the session, for example by a customizer. */
    @Test
    public void timeUnitOfTheSession() {
        session().setQueryTimeoutUnitDefault(TimeUnit.SECONDS);
        assertAgentTimeouts(agent -> {
            agent.setProperty(QueryHints.QUERY_TIMEOUT, 6);
            agent.refresh(agent.find(Item.class, 1));
        }, 6, 6);
        assertEquals(List.of(TimeUnit.SECONDS, TimeUnit.SECONDS), units);
        assertManagerTimeouts(manager -> manager.refresh(manager.find(Item.class, 1), Map.of(QueryHints.QUERY_TIMEOUT, 6)), 0, 6);
        assertEquals(List.of(TimeUnit.SECONDS, TimeUnit.SECONDS), units);
    }

    /** The same number with another unit is another timeout. */
    @Test
    public void sameNumberWithOtherUnit() {
        emf.close();
        createFactory(Map.of(PersistenceUnitProperties.QUERY_TIMEOUT, "3000"));
        assertManagerTimeouts(manager -> {
            Item item = manager.find(Item.class, 1);
            manager.refresh(item);
            manager.refresh(item, Map.of(QueryHints.QUERY_TIMEOUT, 3000, QueryHints.QUERY_TIMEOUT_UNIT, TimeUnit.SECONDS));
        }, 3000, 3000, 3000);
        assertEquals(List.of(TimeUnit.MILLISECONDS, TimeUnit.MILLISECONDS, TimeUnit.SECONDS), units);
    }

    /** A read query with SQL of the application stays in use. */
    @Test
    public void customReadQuery() {
        ReadObjectQuery query = new ReadObjectQuery(Item.class);
        query.setSQLString("SELECT ID, 'custom' AS NAME FROM FIND_TIMEOUT_ITEM WHERE ID = #ID");
        session().getDescriptor(Item.class).getQueryManager().setReadObjectQuery(query);
        assertAgentTimeouts(agent -> {
            assertEquals("custom", agent.find(Item.class, 1).name);
            assertEquals("custom", agent.find(Item.class, 2, TIMEOUT).name);
            assertEquals("custom", agent.find(Item.class, 1).name);
        }, 0, 3000, 0);
    }

    @Test
    public void agentFindIsCancelled() {
        try (EntityAgent agent = emf.createEntityAgent()) {
            assertThrows(QueryTimeoutException.class, () -> agent.find(SlowItem.class, 1, Timeout.seconds(1)));
            assertNotNull(agent.find(Item.class, 1));
        }
    }

    @Test
    public void managerFind() {
        assertManagerTimeouts(manager -> manager.find(Item.class, 1, TIMEOUT, CacheRetrieveMode.BYPASS), 3000);
    }

    @Test
    public void managerRefresh() {
        assertManagerTimeouts(manager -> {
            Item item = manager.find(Item.class, 1);
            manager.refresh(item);
            manager.refresh(item, TIMEOUT);
            manager.refresh(item, Map.of(QueryHints.QUERY_TIMEOUT, 4000));
            manager.refresh(item);
        }, 0, 0, 3000, 4000, 0);
    }

    /** The prepared read query of the descriptor answers a query that selects by primary key only, too. */
    @Test
    public void agentQueryByPrimaryKey() {
        assertAgentTimeouts(this::queryByPrimaryKey, 0, 3000, 4000, 5000, 0);
    }

    @Test
    public void managerQueryByPrimaryKey() {
        assertManagerTimeouts(this::queryByPrimaryKey, 0, 3000, 4000, 5000, 0);
    }

    private void queryByPrimaryKey(EntityHandler handler) {
        assertEquals("one", createQueryByPrimaryKey(handler).getSingleResult().name);
        assertEquals("one", createQueryByPrimaryKey(handler).setTimeout(3000).getSingleResult().name);
        assertEquals("one", createQueryByPrimaryKey(handler).setHint(QueryHints.QUERY_TIMEOUT, 4000).getSingleResultOrNull().name);
        assertEquals(1, createQueryByPrimaryKey(handler).setTimeout(5000).getResultList().size());
        assertEquals("one", createQueryByPrimaryKey(handler).getSingleResult().name);
    }

    private static TypedQuery<Item> createQueryByPrimaryKey(EntityHandler handler) {
        return handler.createQuery("select i from FindTimeoutItem i where i.id = :id", Item.class)
                .setParameter("id", 1)
                .setCacheRetrieveMode(CacheRetrieveMode.BYPASS);
    }

    private ServerSession session() {
        return (ServerSession) JpaHelper.getEntityManagerFactory(emf).getDatabaseSession();
    }

    private void assertAgentTimeouts(Consumer<EntityAgent> work, Integer... expected) {
        try (EntityAgent agent = emf.createEntityAgent()) {
            agent.setCacheRetrieveMode(CacheRetrieveMode.BYPASS);
            timeouts.clear();
            units.clear();
            work.accept(agent);
            assertEquals(List.of(expected), timeouts);
        }
    }

    private void assertManagerTimeouts(Consumer<EntityManager> work, Integer... expected) {
        try (EntityManager manager = emf.createEntityManager()) {
            timeouts.clear();
            units.clear();
            work.accept(manager);
            assertEquals(List.of(expected), timeouts);
        }
    }

    private void createFactory(Map<String, String> properties) {
        PersistenceConfiguration configuration = new PersistenceConfiguration(databaseName)
                .provider(PersistenceProvider.class.getName())
                .transactionType(PersistenceUnitTransactionType.RESOURCE_LOCAL)
                .managedClass(Item.class)
                .managedClass(SlowItem.class)
                .property(PersistenceUnitProperties.JDBC_DRIVER, "org.h2.Driver")
                .property(PersistenceUnitProperties.JDBC_URL, "jdbc:h2:mem:" + databaseName)
                .property(PersistenceUnitProperties.JDBC_USER, "sa")
                .property(PersistenceUnitProperties.JDBC_PASSWORD, "")
                .property(PersistenceUnitProperties.WEAVING, "false")
                .property(PersistenceUnitProperties.LOGGING_LEVEL, "OFF");
        properties.forEach(configuration::property);
        emf = configuration.createEntityManagerFactory();
        // Sessions created later take over the listener.
        ((AbstractSession) session()).getEventManager().addListener(new SessionEventAdapter() {
            @Override
            public void postExecuteCall(SessionEvent event) {
                DatabaseCall call = (DatabaseCall) event.getCall();
                timeouts.add(call.getQueryTimeout());
                units.add(call.getQuery().getQueryTimeoutUnit());
            }
        });
    }

    @Entity(name = "FindTimeoutItem")
    @Table(name = "FIND_TIMEOUT_ITEM")
    public static class Item {
        @Id
        public int id;
        public String name;
    }

    @Entity(name = "FindTimeoutSlowItem")
    @Table(name = "FIND_TIMEOUT_SLOW")
    public static class SlowItem {
        @Id
        public int id;
        public double total;
    }
}
