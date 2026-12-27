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

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import jakarta.persistence.CacheRetrieveMode;
import jakarta.persistence.CacheStoreMode;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityAgent;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Id;
import jakarta.persistence.Persistence;
import jakarta.persistence.PersistenceConfiguration;
import jakarta.persistence.PersistenceUnitTransactionType;
import jakarta.persistence.Table;

import org.eclipse.persistence.annotations.Partitioned;
import org.eclipse.persistence.annotations.PinnedPartitioning;
import org.eclipse.persistence.config.BatchWriting;
import org.eclipse.persistence.config.EntityManagerProperties;
import org.eclipse.persistence.config.PersistenceUnitProperties;
import org.eclipse.persistence.config.QueryHints;
import org.eclipse.persistence.internal.databaseaccess.DatabaseCall;
import org.eclipse.persistence.internal.jpa.deployment.SEPersistenceUnitInfo;
import org.eclipse.persistence.jpa.PersistenceProvider;
import org.eclipse.persistence.queries.DatabaseQuery;
import org.eclipse.persistence.queries.ObjectLevelReadQuery;
import org.eclipse.persistence.sessions.SessionEvent;
import org.eclipse.persistence.sessions.SessionEventAdapter;
import org.eclipse.persistence.sessions.server.ClientSession;
import org.eclipse.persistence.sessions.server.ServerSession;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

/**
 * Properties of the persistence unit have the same effect on every entity agent. The first agent of a factory
 * can be the one that deploys the persistence unit, so each test creates two agents and nothing else before them.
 */
public class TestEntityAgentUnitProperties {
    private static final String OTHER_POOL = PersistenceUnitProperties.CONNECTION_POOL + "other.";

    private final String unitName = "agent-unit-" + UUID.randomUUID();
    private final String otherName = "agent-unit-other-" + UUID.randomUUID();
    private Connection unitDatabase;
    private Connection otherDatabase;
    private EntityManagerFactory emf;

    @Before
    public void createDatabases() throws SQLException {
        unitDatabase = createDatabase(unitName, "unit");
        otherDatabase = createDatabase(otherName, "other");
    }

    @After
    public void close() throws SQLException {
        try {
            if (emf != null) {
                emf.close();
            }
        } finally {
            unitDatabase.close();
            otherDatabase.close();
        }
    }

    @Test
    public void cacheModes() {
        createFactory(Map.of(QueryHints.CACHE_RETRIEVE_MODE, "BYPASS", QueryHints.CACHE_STORE_MODE, "BYPASS"));
        for (int i = 1; i <= 2; i++) {
            try (EntityAgent agent = emf.createEntityAgent()) {
                assertEquals("Agent " + i, CacheRetrieveMode.BYPASS, agent.getCacheRetrieveMode());
                assertEquals("Agent " + i, CacheStoreMode.BYPASS, agent.getCacheStoreMode());
            }
        }
    }

    @Test
    public void suppliedCacheModeReplacesCacheModeOfUnit() {
        createFactory(Map.of(QueryHints.CACHE_RETRIEVE_MODE, "BYPASS", QueryHints.CACHE_STORE_MODE, "BYPASS"));
        for (int i = 1; i <= 2; i++) {
            try (EntityAgent agent = emf.createEntityAgent(Map.of(QueryHints.CACHE_STORE_MODE, CacheStoreMode.USE))) {
                assertEquals("Agent " + i, CacheRetrieveMode.BYPASS, agent.getCacheRetrieveMode());
                assertEquals("Agent " + i, CacheStoreMode.USE, agent.getCacheStoreMode());
            }
        }
    }

    @Test
    public void propertiesListTenantOfUnit() {
        createFactory(Map.of(EntityManagerProperties.MULTITENANT_PROPERTY_DEFAULT, "unit tenant"));
        for (int i = 1; i <= 2; i++) {
            try (EntityAgent agent = emf.createEntityAgent()) {
                assertEquals("Agent " + i, "unit tenant",
                        agent.getProperties().get(EntityManagerProperties.MULTITENANT_PROPERTY_DEFAULT));
            }
        }
    }

    @Test
    public void batchWritingJdbc() {
        readWithTwoAgents(PersistenceUnitProperties.BATCH_WRITING, BatchWriting.JDBC);
    }

    @Test
    public void batchWritingBuffered() {
        readWithTwoAgents(PersistenceUnitProperties.BATCH_WRITING, BatchWriting.Buffered);
    }

    @Test
    public void batchWritingNone() {
        readWithTwoAgents(PersistenceUnitProperties.BATCH_WRITING, BatchWriting.None);
    }

    @Test
    public void bindParameters() {
        readWithTwoAgents(PersistenceUnitProperties.JDBC_BIND_PARAMETERS, "false");
    }

    @Test
    public void compositeUnitMember() {
        readWithTwoAgents(PersistenceUnitProperties.COMPOSITE_UNIT_MEMBER, "false");
    }

    @Test
    public void queryResultsCacheValidation() {
        readWithTwoAgents(PersistenceUnitProperties.QUERY_RESULTS_CACHE_VALIDATION, "true");
    }

    /** The policy of the entity has priority over the one of the persistence unit. */
    @Test
    public void partitioning() {
        createFactory(Map.of(PersistenceUnitProperties.PARTITIONING, "unit-policy",
                PersistenceUnitProperties.JDBC_BIND_PARAMETERS, "true"));
        for (int i = 1; i <= 2; i++) {
            try (EntityAgent agent = emf.createEntityAgent(Map.of(QueryHints.CACHE_RETRIEVE_MODE, CacheRetrieveMode.BYPASS))) {
                assertEquals("Agent " + i, "unit", agent.find(Item.class, 1).name);
                assertEquals("Agent " + i, "other", agent.find(PartitionedItem.class, 1).name);
            }
        }
    }

    /** The timeout of the entity has priority over the one of the persistence unit. */
    @Test
    public void queryTimeout() {
        createFactory(Map.of(PersistenceUnitProperties.QUERY_TIMEOUT, "5000", PersistenceUnitProperties.JDBC_BIND_PARAMETERS, "true"));
        for (int i = 1; i <= 2; i++) {
            try (EntityAgent agent = emf.createEntityAgent(Map.of(QueryHints.CACHE_RETRIEVE_MODE, CacheRetrieveMode.BYPASS))) {
                ClientSession session = agent.unwrap(ClientSession.class);
                session.getDescriptor(PartitionedItem.class).getQueryManager().setQueryTimeout(7000);
                assertEquals("Agent " + i, 5000, findCall(agent, Item.class).getQueryTimeout());
                assertEquals("Agent " + i, 7000, findCall(agent, PartitionedItem.class).getQueryTimeout());
            }
        }
    }

    @Test
    public void lockTimeout() {
        createFactory(Map.of(PersistenceUnitProperties.PESSIMISTIC_LOCK_TIMEOUT, "4000"));
        for (int i = 1; i <= 2; i++) {
            try (EntityAgent agent = emf.createEntityAgent(Map.of(QueryHints.CACHE_RETRIEVE_MODE, CacheRetrieveMode.BYPASS))) {
                assertEquals("Agent " + i, Integer.valueOf(4000), ((ObjectLevelReadQuery) findCall(agent, Item.class).getQuery()).getEffectiveWaitTimeout());
            }
        }
    }

    /**
     * Hints of the agent itself are options of its find operations, also with a name that a unit property has too.
     * A find operation without the hint for binding uses the prepared query of the entity, which has its own timeout.
     */
    @Test
    public void hintsOfAgent() {
        createFactory(Map.of(PersistenceUnitProperties.QUERY_TIMEOUT, "5000"));
        for (int i = 1; i <= 2; i++) {
            try (EntityAgent agent = emf.createEntityAgent(Map.of(QueryHints.QUERY_TIMEOUT, 6000,
                    QueryHints.BIND_PARAMETERS, "true", QueryHints.CACHE_RETRIEVE_MODE, CacheRetrieveMode.BYPASS))) {
                assertEquals("Agent " + i, 6000, agent.getProperties().get(QueryHints.QUERY_TIMEOUT));
                assertEquals("Agent " + i, 6000, findCall(agent, Item.class).getQueryTimeout());
                agent.setProperty(QueryHints.QUERY_TIMEOUT, 8000);
                assertEquals("Agent " + i, 8000, agent.getProperties().get(QueryHints.QUERY_TIMEOUT));
                assertEquals("Agent " + i, 8000, findCall(agent, Item.class).getQueryTimeout());
            }
        }
    }

    /** A timeout of the agent without a time unit has the time unit of the persistence unit. */
    @Test
    public void timeoutUnits() {
        createFactory(Map.of(PersistenceUnitProperties.QUERY_TIMEOUT_UNIT, "SECONDS",
                PersistenceUnitProperties.PESSIMISTIC_LOCK_TIMEOUT_UNIT, "SECONDS"));
        for (int i = 1; i <= 2; i++) {
            try (EntityAgent agent = emf.createEntityAgent(Map.of(QueryHints.QUERY_TIMEOUT, 6, QueryHints.PESSIMISTIC_LOCK_TIMEOUT, 4,
                    QueryHints.BIND_PARAMETERS, "true", QueryHints.CACHE_RETRIEVE_MODE, CacheRetrieveMode.BYPASS))) {
                ObjectLevelReadQuery query = (ObjectLevelReadQuery) findCall(agent, Item.class).getQuery();
                assertEquals("Agent " + i, 6, query.getQueryTimeout());
                assertEquals("Agent " + i, TimeUnit.SECONDS, query.getQueryTimeoutUnit());
                assertEquals("Agent " + i, Integer.valueOf(4), query.getWaitTimeout());
                assertEquals("Agent " + i, TimeUnit.SECONDS, query.getWaitTimeoutUnit());
                agent.setProperty(QueryHints.QUERY_TIMEOUT_UNIT, TimeUnit.MINUTES);
                assertEquals("Agent " + i, TimeUnit.MINUTES, findCall(agent, Item.class).getQuery().getQueryTimeoutUnit());
            }
        }
    }

    /** The older hint for the query timeout uses the same time unit. */
    @Test
    public void jdbcTimeoutUnit() {
        createFactory(Map.of(PersistenceUnitProperties.QUERY_TIMEOUT_UNIT, "SECONDS"));
        for (int i = 1; i <= 2; i++) {
            try (EntityAgent agent = emf.createEntityAgent(Map.of(QueryHints.JDBC_TIMEOUT, 6,
                    QueryHints.BIND_PARAMETERS, "true", QueryHints.CACHE_RETRIEVE_MODE, CacheRetrieveMode.BYPASS))) {
                DatabaseQuery query = findCall(agent, Item.class).getQuery();
                assertEquals("Agent " + i, 6, query.getQueryTimeout());
                assertEquals("Agent " + i, TimeUnit.SECONDS, query.getQueryTimeoutUnit());
            }
        }
    }

    /** The supplied map can contain the properties of the persistence unit, as with an entity manager. */
    @Test
    public void propertiesOfFactoryAndOtherAgent() {
        createFactory(Map.of(PersistenceUnitProperties.BATCH_WRITING, BatchWriting.JDBC));
        Map<String, Object> properties;
        try (EntityAgent agent = emf.createEntityAgent()) {
            properties = agent.getProperties();
        }
        for (Map<String, Object> supplied : List.of(emf.getProperties(), properties)) {
            try (EntityAgent agent = emf.createEntityAgent(supplied)) {
                read("Supplied properties", agent, PersistenceUnitProperties.BATCH_WRITING, BatchWriting.JDBC);
            }
        }
    }

    /** The factory is created with the property, so it returns the property also before the deployment. */
    @Test
    public void batchWritingOfCompositeUnit() throws Exception {
        Path jar = TestEntityAgentCompositeUnit.memberJar(
                TestEntityAgentCompositeUnit.member(unitName, "RESOURCE_LOCAL", Item.class));
        try {
            SEPersistenceUnitInfo info = TestEntityAgentCompositeUnit.compositeUnit(jar, PersistenceUnitTransactionType.RESOURCE_LOCAL);
            emf = Persistence.createEntityManagerFactory(info.getPersistenceUnitName(), Map.of(
                    PersistenceUnitProperties.ECLIPSELINK_SE_PUINFO, info,
                    PersistenceUnitProperties.COMPOSITE_UNIT, "true",
                    PersistenceUnitProperties.BATCH_WRITING, BatchWriting.JDBC,
                    PersistenceUnitProperties.WEAVING, "false",
                    PersistenceUnitProperties.LOGGING_LEVEL, "OFF",
                    PersistenceUnitProperties.COMPOSITE_UNIT_PROPERTIES, Map.of(unitName, Map.of(
                            PersistenceUnitProperties.JDBC_DRIVER, "org.h2.Driver",
                            PersistenceUnitProperties.JDBC_URL, url(unitName),
                            PersistenceUnitProperties.JDBC_USER, "sa",
                            PersistenceUnitProperties.JDBC_PASSWORD, ""))));
            for (int i = 1; i <= 2; i++) {
                try (EntityAgent agent = emf.createEntityAgent()) {
                    read("Agent " + i, agent, PersistenceUnitProperties.BATCH_WRITING, BatchWriting.JDBC);
                }
            }
        } finally {
            Files.deleteIfExists(jar);
        }
    }

    private void readWithTwoAgents(String property, String value) {
        createFactory(Map.of(property, value));
        for (int i = 1; i <= 2; i++) {
            try (EntityAgent agent = emf.createEntityAgent()) {
                read("Agent " + i, agent, property, value);
            }
        }
    }

    private static void read(String message, EntityAgent agent, String property, String value) {
        assertEquals(message, value, agent.getProperties().get(property));
        Item item = agent.find(Item.class, 1);
        assertEquals(message, "unit", item.name);
        assertEquals(message, "unit", agent.get(Item.class, 1).name);
        assertEquals(message, 1, agent.findMultiple(Item.class, List.of(1)).size());
        assertNull(message, agent.find(Item.class, 2));
        item.name = "changed";
        agent.refresh(item);
        assertEquals(message, "unit", item.name);
        assertEquals(message, 1, agent.createQuery("select i from UnitPropertyItem i", Item.class).getResultList().size());
    }

    /** The database call of the find operation. The parent session executes it, because there is no transaction. */
    private static DatabaseCall findCall(EntityAgent agent, Class<?> entity) {
        DatabaseCall[] executed = new DatabaseCall[1];
        SessionEventAdapter listener = new SessionEventAdapter() {
            @Override
            public void postExecuteCall(SessionEvent event) {
                executed[0] = (DatabaseCall) event.getCall();
            }
        };
        ServerSession session = agent.unwrap(ClientSession.class).getParent();
        session.getEventManager().addListener(listener);
        try {
            assertNotNull(agent.find(entity, 1));
        } finally {
            session.getEventManager().removeListener(listener);
        }
        return executed[0];
    }

    private void createFactory(Map<String, String> properties) {
        PersistenceConfiguration configuration = new PersistenceConfiguration(unitName)
                .provider(PersistenceProvider.class.getName())
                .transactionType(PersistenceUnitTransactionType.RESOURCE_LOCAL)
                .managedClass(Item.class)
                .managedClass(PartitionedItem.class)
                .property(PersistenceUnitProperties.JDBC_DRIVER, "org.h2.Driver")
                .property(PersistenceUnitProperties.JDBC_URL, url(unitName))
                .property(PersistenceUnitProperties.JDBC_USER, "sa")
                .property(PersistenceUnitProperties.JDBC_PASSWORD, "")
                .property(OTHER_POOL + PersistenceUnitProperties.CONNECTION_POOL_URL, url(otherName))
                .property(PersistenceUnitProperties.WEAVING, "false")
                .property(PersistenceUnitProperties.LOGGING_LEVEL, "OFF");
        properties.forEach(configuration::property);
        emf = configuration.createEntityManagerFactory();
    }

    private static Connection createDatabase(String name, String content) throws SQLException {
        Connection connection = DriverManager.getConnection(url(name), "sa", "");
        try (var statement = connection.createStatement()) {
            for (String table : List.of("AGENT_UNIT_ITEM", "AGENT_UNIT_PARTITIONED")) {
                statement.execute("CREATE TABLE " + table + " (ID INTEGER PRIMARY KEY, NAME VARCHAR(20))");
                statement.execute("INSERT INTO " + table + " VALUES (1, '" + content + "')");
            }
        }
        return connection;
    }

    private static String url(String name) {
        return "jdbc:h2:mem:" + name;
    }

    @Entity(name = "UnitPropertyItem")
    @Table(name = "AGENT_UNIT_ITEM")
    @PinnedPartitioning(name = "unit-policy", connectionPool = "default")
    public static class Item {
        @Id
        public int id;
        public String name;
    }

    @Entity(name = "UnitPropertyPartitionedItem")
    @Table(name = "AGENT_UNIT_PARTITIONED")
    @PinnedPartitioning(name = "entity-policy", connectionPool = "other")
    @Partitioned("entity-policy")
    public static class PartitionedItem {
        @Id
        public int id;
        public String name;
    }
}
