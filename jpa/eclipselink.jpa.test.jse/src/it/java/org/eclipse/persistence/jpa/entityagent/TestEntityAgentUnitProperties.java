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
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

import jakarta.persistence.CacheRetrieveMode;
import jakarta.persistence.CacheStoreMode;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityAgent;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.FindOption;
import jakarta.persistence.Id;
import jakarta.persistence.Inheritance;
import jakarta.persistence.InheritanceType;
import jakarta.persistence.LockModeType;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Persistence;
import jakarta.persistence.PersistenceConfiguration;
import jakarta.persistence.PersistenceException;
import jakarta.persistence.PersistenceUnitTransactionType;
import jakarta.persistence.Table;
import jakarta.persistence.Timeout;

import org.eclipse.persistence.annotations.JoinFetch;
import org.eclipse.persistence.annotations.Partitioned;
import org.eclipse.persistence.annotations.PinnedPartitioning;
import org.eclipse.persistence.config.BatchWriting;
import org.eclipse.persistence.config.EntityManagerProperties;
import org.eclipse.persistence.config.PersistenceUnitProperties;
import org.eclipse.persistence.config.QueryHints;
import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.descriptors.DescriptorCustomizer;
import org.eclipse.persistence.descriptors.DescriptorQueryManager;
import org.eclipse.persistence.descriptors.FetchGroupManager;
import org.eclipse.persistence.exceptions.QueryException;
import org.eclipse.persistence.expressions.Expression;
import org.eclipse.persistence.expressions.ExpressionBuilder;
import org.eclipse.persistence.internal.databaseaccess.DatabaseCall;
import org.eclipse.persistence.internal.jpa.deployment.SEPersistenceUnitInfo;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.jpa.JpaHelper;
import org.eclipse.persistence.jpa.PersistenceProvider;
import org.eclipse.persistence.queries.DatabaseQuery;
import org.eclipse.persistence.queries.FetchGroup;
import org.eclipse.persistence.queries.FetchGroupTracker;
import org.eclipse.persistence.queries.ObjectLevelReadQuery;
import org.eclipse.persistence.queries.ReadObjectQuery;
import org.eclipse.persistence.queries.SQLCall;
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
import static org.junit.Assert.assertThrows;
import static org.junit.Assume.assumeTrue;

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

    /** A lock timeout without a time unit has the one of the session, from the property or for example from a customizer. */
    @Test
    public void lockTimeoutUnit() {
        createFactory(Map.of(PersistenceUnitProperties.PESSIMISTIC_LOCK_TIMEOUT_UNIT, "SECONDS"));
        AbstractSession session = (AbstractSession) JpaHelper.getEntityManagerFactory(emf).getDatabaseSession();
        List<Integer> timeouts = new ArrayList<>();
        session.getEventManager().addListener(new SessionEventAdapter() {
            @Override
            public void postExecuteCall(SessionEvent event) {
                ObjectLevelReadQuery query = (ObjectLevelReadQuery) ((DatabaseCall) event.getCall()).getQuery();
                timeouts.add(query.getLockingClause().getWaitTimeout());
            }
        });
        for (int i = 1; i <= 2; i++) {
            try (EntityAgent agent = emf.createEntityAgent(Map.of(QueryHints.PESSIMISTIC_LOCK_TIMEOUT, 6))) {
                agent.getTransaction().begin();
                assertNotNull(agent.find(Item.class, 1, LockModeType.PESSIMISTIC_WRITE));
                agent.getTransaction().rollback();
            }
            session.setPessimisticLockTimeoutUnitDefault(TimeUnit.MINUTES);
        }
        assertEquals(List.of(6, 360), timeouts);
    }

    /**
     * Hints of the agent itself are options of its find operations, also with a name that a unit property has too.
     * With the hint for binding, a find operation does not use the prepared query of the entity.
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

    @Test
    public void partitioningOfAgentWithBinding() {
        partitioningOfAgent("true");
    }

    @Test
    public void partitioningOfAgentWithoutBinding() {
        partitioningOfAgent("false");
    }

    /** The policy of the agent has priority over the ones of the entity and the persistence unit. */
    private void partitioningOfAgent(String binding) {
        createFactory(Map.of(PersistenceUnitProperties.JDBC_BIND_PARAMETERS, binding,
                PersistenceUnitProperties.PARTITIONING, "unit-policy"));
        for (int i = 1; i <= 2; i++) {
            try (EntityAgent agent = emf.createEntityAgent(Map.of(QueryHints.PARTITIONING, "entity-policy",
                    QueryHints.CACHE_RETRIEVE_MODE, CacheRetrieveMode.BYPASS))) {
                Item item = agent.find(Item.class, 1);
                assertEquals("Agent " + i, "other", item.name);
                agent.setProperty(QueryHints.PARTITIONING, "unit-policy");
                assertEquals("Agent " + i, "unit", agent.find(PartitionedItem.class, 1).name);
                agent.refresh(item);
                assertEquals("Agent " + i, "unit", item.name);
                agent.setProperty(QueryHints.PARTITIONING, "entity-policy");
                agent.refresh(item);
                assertEquals("Agent " + i, "other", item.name);
            }
        }
    }

    @Test
    public void hintsOfAgentWithBinding() {
        hintsOfAgent("true");
    }

    @Test
    public void hintsOfAgentWithoutBinding() {
        hintsOfAgent("false");
    }

    /** Hints of the agent and options of the call have priority over the settings of the persistence unit. */
    private void hintsOfAgent(String binding) {
        createFactory(Map.of(PersistenceUnitProperties.JDBC_BIND_PARAMETERS, binding,
                PersistenceUnitProperties.QUERY_TIMEOUT, "5000", PersistenceUnitProperties.PESSIMISTIC_LOCK_TIMEOUT, "3000"));
        for (int i = 1; i <= 2; i++) {
            try (EntityAgent agent = emf.createEntityAgent(Map.of(QueryHints.QUERY_TIMEOUT, 6000,
                    QueryHints.PESSIMISTIC_LOCK_TIMEOUT, 4000, QueryHints.JDBC_FETCH_SIZE, 33,
                    QueryHints.CACHE_RETRIEVE_MODE, CacheRetrieveMode.BYPASS))) {
                DatabaseCall call = findCall(agent, Item.class);
                ObjectLevelReadQuery query = (ObjectLevelReadQuery) call.getQuery();
                assertEquals("Agent " + i, 6000, call.getQueryTimeout());
                assertEquals("Agent " + i, 33, query.getFetchSize());
                assertEquals("Agent " + i, Integer.valueOf(4000), query.getEffectiveWaitTimeout());
                assertEquals("Agent " + i, 8000, findCall(agent, Item.class, Timeout.milliseconds(8000)).getQueryTimeout());
            }
        }
    }

    /** The option of the call is enough, the agent itself has no hints but the cache mode. */
    @Test
    public void timeoutOfCall() {
        createFactory(Map.of(PersistenceUnitProperties.JDBC_BIND_PARAMETERS, "true",
                PersistenceUnitProperties.QUERY_TIMEOUT, "5000"));
        for (int i = 1; i <= 2; i++) {
            try (EntityAgent agent = emf.createEntityAgent(Map.of(QueryHints.CACHE_RETRIEVE_MODE, CacheRetrieveMode.BYPASS))) {
                assertEquals("Agent " + i, 8000, findCall(agent, Item.class, Timeout.milliseconds(8000)).getQueryTimeout());
                assertEquals("Agent " + i, 5000, findCall(agent, Item.class).getQueryTimeout());
            }
        }
    }

    /** Without other hints, the setting of the persistence unit must not replace the read query of the entity. */
    @Test
    public void customReadQueryWithBindingOfUnit() {
        createFactory(Map.of(PersistenceUnitProperties.JDBC_BIND_PARAMETERS, "true",
                PersistenceUnitProperties.DESCRIPTOR_CUSTOMIZER_ + "UnitPropertyItem", CustomReadQuery.class.getName()));
        for (int i = 1; i <= 2; i++) {
            try (EntityAgent agent = emf.createEntityAgent()) {
                Item item = agent.find(Item.class, 1);
                assertEquals("Agent " + i, "custom", item.name);
                item.name = "changed";
                agent.refresh(item);
                assertEquals("Agent " + i, "custom", item.name);
                assertEquals("Agent " + i, "unit", agent.find(Item.class, 1, CacheRetrieveMode.BYPASS, Timeout.milliseconds(8000)).name);
                agent.setCacheRetrieveMode(CacheRetrieveMode.BYPASS);
                agent.setCacheStoreMode(CacheStoreMode.BYPASS);
                assertEquals("Agent " + i, "custom", agent.find(Item.class, 1).name);
            }
        }
    }

    @Test
    public void joinedRelation() throws SQLException {
        joinedRelation(Map.of(), JoinedItem.class, joined -> joined.item);
    }

    @Test
    public void joinedRelationWithBindingOfUnit() throws SQLException {
        joinedRelation(Map.of(PersistenceUnitProperties.JDBC_BIND_PARAMETERS, "true"), JoinedItem.class, joined -> joined.item);
    }

    @Test
    public void joinedRelationWithoutBindingOfUnit() throws SQLException {
        joinedRelation(Map.of(PersistenceUnitProperties.JDBC_BIND_PARAMETERS, "false"), JoinedItem.class, joined -> joined.item);
    }

    /** The query that the application sets for the entity must be used as well. */
    @Test
    public void joinedRelationWithReadQueryOfEntity() throws SQLException {
        joinedRelation(Map.of(PersistenceUnitProperties.DESCRIPTOR_CUSTOMIZER_ + "UnitPropertyJoinedItem", FilteringReadQuery.class.getName()),
                JoinedItem.class, joined -> joined.item);
        for (int i = 1; i <= 2; i++) {
            try (EntityAgent agent = emf.createEntityAgent()) {
                assertNull("Agent " + i, agent.find(JoinedItem.class, 2));
                assertEquals("Agent " + i, 0, agent.createQuery("select j from UnitPropertyJoinedItem j where j.id = 2", JoinedItem.class)
                        .getResultList().size());
            }
        }
    }

    @Test
    public void relationJoinedByReadQueryOfEntity() throws SQLException {
        joinedRelation(Map.of(PersistenceUnitProperties.DESCRIPTOR_CUSTOMIZER_ + "UnitPropertyReferringItem", JoiningReadQuery.class.getName()),
                ReferringItem.class, referring -> referring.item);
    }

    @Test
    public void relationJoinedByReadQueryOfEntityWithBindingOfUnit() throws SQLException {
        joinedRelation(Map.of(PersistenceUnitProperties.DESCRIPTOR_CUSTOMIZER_ + "UnitPropertyReferringItem", JoiningReadQuery.class.getName(),
                PersistenceUnitProperties.JDBC_BIND_PARAMETERS, "true"), ReferringItem.class, referring -> referring.item);
    }

    /** An application can also change the query that the descriptor has created. */
    @Test
    public void joinedRelationWithChangedReadQuery() throws SQLException {
        changedReadQuery(JoinedItem.class, joined -> joined.item, FilterInPlace.class, true);
    }

    @Test
    public void joinedRelationWithChangedCopyOfReadQuery() throws SQLException {
        changedReadQuery(JoinedItem.class, joined -> joined.item, FilterInCopy.class, true);
    }

    @Test
    public void relationJoinedByChangedReadQuery() throws SQLException {
        changedReadQuery(ReferringItem.class, referring -> referring.item, JoinInPlace.class, false);
    }

    @Test
    public void relationJoinedByChangedCopyOfReadQuery() throws SQLException {
        changedReadQuery(ReferringItem.class, referring -> referring.item, JoinInCopy.class, false);
    }

    @Test
    public void relationBatchReadByChangedReadQuery() throws SQLException {
        changedReadQuery(ReferringItem.class, referring -> referring.item, BatchInPlace.class, false);
    }

    /** The joins of a JPQL query are not known before it is prepared. */
    @Test
    public void relationJoinedByJpqlReadQueryOfEntity() throws SQLException {
        joinedRelation(Map.of(PersistenceUnitProperties.DESCRIPTOR_CUSTOMIZER_ + "UnitPropertyReferringItem", JpqlReadQuery.class.getName()),
                ReferringItem.class, referring -> referring.item);
    }

    /** The internal reads of update and upsert must not put a joined relation into the shared cache either. */
    @Test
    public void joinedRelationOfWrittenEntity() {
        createFactory(Map.of());
        for (boolean upsert : List.of(false, true)) {
            try (EntityAgent agent = emf.createEntityAgent()) {
                agent.getTransaction().begin();
                Item changed = new Item();
                changed.id = 1;
                changed.name = "rolled back";
                agent.update(changed);
                JoinedItem joined = new JoinedItem();
                joined.id = 1;
                joined.item = changed;
                if (upsert) {
                    agent.upsert(joined);
                } else {
                    agent.update(joined);
                }
                agent.getTransaction().rollback();
            }
            try (EntityManager em = emf.createEntityManager()) {
                assertEquals("Upsert " + upsert, "unit", em.find(Item.class, 1).name);
            }
            emf.getCache().evictAll();
        }
    }

    /** An agent does not know that attributes are missing, so it would write null values. */
    @Test
    public void fetchGroupOfReadQueryOfEntity() throws SQLException {
        fetchGroupOfReadQuery(PartialReadQuery.class);
    }

    @Test
    public void namedFetchGroupOfReadQueryOfEntity() throws SQLException {
        fetchGroupOfReadQuery(NamedPartialReadQuery.class);
    }

    private void fetchGroupOfReadQuery(Class<? extends DescriptorCustomizer> customizer) throws SQLException {
        assumeTrue("Fetch groups need a woven entity", FetchGroupTracker.class.isAssignableFrom(PartialItem.class));
        createFactory(Map.of(PersistenceUnitProperties.DESCRIPTOR_CUSTOMIZER_ + "UnitPropertyPartialItem", customizer.getName()));
        for (int i = 1; i <= 2; i++) {
            try (EntityAgent agent = emf.createEntityAgent()) {
                agent.getTransaction().begin();
                agent.update(agent.find(PartialItem.class, 1));
                agent.getTransaction().commit();
            }
            try (var statement = unitDatabase.createStatement(); var result = statement.executeQuery("SELECT NAME FROM AGENT_UNIT_ITEM")) {
                result.next();
                assertEquals("Agent " + i, "unit", result.getString(1));
            }
        }
    }

    /** This query fails, but the agent must not ignore the selection criteria of the application. */
    @Test
    public void changedReadQueryOfTablePerClass() {
        createFactory(Map.of(PersistenceUnitProperties.SESSION_EVENT_LISTENER_CLASS, FilterOfTablePerClass.class.getName()));
        for (int i = 1; i <= 2; i++) {
            try (EntityAgent agent = emf.createEntityAgent()) {
                assertThrows("Agent " + i, PersistenceException.class, () -> agent.find(TableParent.class, 1));
            }
        }
    }

    @Test
    public void redirectedReadQueryOfTablePerClass() {
        createFactory(Map.of(PersistenceUnitProperties.SESSION_EVENT_LISTENER_CLASS, RedirectorOfTablePerClass.class.getName()));
        for (int i = 1; i <= 2; i++) {
            try (EntityAgent agent = emf.createEntityAgent()) {
                assertNull("Agent " + i, agent.find(TableParent.class, 1));
            }
        }
    }

    private <T> void changedReadQuery(Class<T> type, Function<T, Item> relation, Class<? extends ReadQueryChange> change, boolean filter)
            throws SQLException {
        for (String binding : List.of("", "true", "false")) {
            Map<String, String> properties = new HashMap<>(Map.of(PersistenceUnitProperties.SESSION_EVENT_LISTENER_CLASS, change.getName()));
            if (!binding.isEmpty()) {
                properties.put(PersistenceUnitProperties.JDBC_BIND_PARAMETERS, binding);
            }
            joinedRelation(properties, type, relation);
            // The filter applies to entity managers as well.
            try (EntityAgent agent = emf.createEntityAgent(); EntityManager em = emf.createEntityManager()) {
                assertEquals("Binding " + binding, filter, em.find(type, 2) == null);
                assertEquals("Binding " + binding, filter, agent.find(type, 2) == null);
            }
            emf.close();
            emf = null;
        }
    }

    /** The query that the descriptor creates cannot read a class with a table per subclass and a joined relation. */
    @Test
    public void joinedRelationOfTablePerClass() {
        createFactory(Map.of(PersistenceUnitProperties.JDBC_BIND_PARAMETERS, "true"));
        for (int i = 1; i <= 2; i++) {
            try (EntityAgent agent = emf.createEntityAgent()) {
                assertEquals("Agent " + i, "unit", agent.find(TableParent.class, 1).item.name);
            }
            // An entity manager fails with this query, which must not have an effect on the next agent.
            try (EntityManager em = emf.createEntityManager()) {
                assertThrows(QueryException.class, () -> em.find(TableParent.class, 1));
            }
        }
    }

    /** An agent must not read a joined relation from the shared cache or put it there, least of all uncommitted data. */
    private <T> void joinedRelation(Map<String, String> properties, Class<T> type, Function<T, Item> relation) throws SQLException {
        createFactory(properties);
        for (int i = 1; i <= 2; i++) {
            try (EntityAgent agent = emf.createEntityAgent()) {
                agent.getTransaction().begin();
                Item changed = new Item();
                changed.id = 1;
                changed.name = "rolled back";
                agent.update(changed);
                T found = agent.find(type, 1);
                assertEquals("Agent " + i, "rolled back", relation.apply(found).name);
                agent.refresh(found);
                assertEquals("Agent " + i, "rolled back", relation.apply(found).name);
                agent.getTransaction().rollback();
            }
            try (EntityManager em = emf.createEntityManager()) {
                assertEquals("Agent " + i, "unit", em.find(Item.class, 1).name);
                // The second agent runs after an entity manager has prepared the query of the entity.
                assertEquals("Agent " + i, "unit", relation.apply(em.find(type, 1)).name);
            }
            // The entity is in the shared cache now, so a change by somebody else is visible in the database only.
            setName("committed");
            try (EntityAgent agent = emf.createEntityAgent()) {
                assertEquals("Agent " + i, "committed", relation.apply(agent.find(type, 1, CacheRetrieveMode.BYPASS)).name);
            }
            setName("unit");
            emf.getCache().evictAll();
        }
    }

    private void setName(String name) throws SQLException {
        try (var statement = unitDatabase.createStatement()) {
            statement.execute("UPDATE AGENT_UNIT_ITEM SET NAME = '" + name + "'");
        }
    }

    /** The agent can replace the setting of the persistence unit. */
    @Test
    public void bindingOfAgent() {
        createFactory(Map.of(PersistenceUnitProperties.JDBC_BIND_PARAMETERS, "true"));
        for (int i = 1; i <= 2; i++) {
            try (EntityAgent agent = emf.createEntityAgent(Map.of(QueryHints.JDBC_FETCH_SIZE, 33,
                    QueryHints.CACHE_RETRIEVE_MODE, CacheRetrieveMode.BYPASS))) {
                assertEquals("Agent " + i, Boolean.TRUE, findCall(agent, Item.class).getQuery().getShouldBindAllParameters());
                agent.setProperty(QueryHints.BIND_PARAMETERS, "false");
                assertEquals("Agent " + i, Boolean.FALSE, findCall(agent, Item.class).getQuery().getShouldBindAllParameters());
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
    private static DatabaseCall findCall(EntityAgent agent, Class<?> entity, FindOption... options) {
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
            assertNotNull(agent.find(entity, 1, options));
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
                .managedClass(JoinedItem.class)
                .managedClass(ReferringItem.class)
                .managedClass(TableParent.class)
                .managedClass(TableChild.class)
                .managedClass(PartialItem.class)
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
            statement.execute("CREATE TABLE AGENT_UNIT_JOINED (ID INTEGER PRIMARY KEY, ITEM_ID INTEGER)");
            statement.execute("INSERT INTO AGENT_UNIT_JOINED VALUES (1, 1), (2, 1)");
            for (String table : List.of("AGENT_UNIT_PARENT", "AGENT_UNIT_CHILD")) {
                statement.execute("CREATE TABLE " + table + " (ID INTEGER PRIMARY KEY, ITEM_ID INTEGER)");
            }
            statement.execute("INSERT INTO AGENT_UNIT_CHILD VALUES (1, 1)");
        }
        return connection;
    }

    private static String url(String name) {
        return "jdbc:h2:mem:" + name;
    }

    public static class CustomReadQuery implements DescriptorCustomizer {
        @Override
        public void customize(ClassDescriptor descriptor) {
            descriptor.getQueryManager().setReadObjectQuery(new ReadObjectQuery(Item.class,
                    new SQLCall("SELECT ID, 'custom' AS NAME FROM AGENT_UNIT_ITEM WHERE ID = #ID")));
        }
    }

    /** Does not find the entity with id 2. */
    public static class FilteringReadQuery implements DescriptorCustomizer {
        @Override
        public void customize(ClassDescriptor descriptor) {
            ExpressionBuilder builder = new ExpressionBuilder();
            descriptor.getQueryManager().setReadObjectQuery(new ReadObjectQuery(JoinedItem.class,
                    builder.getField("AGENT_UNIT_JOINED.ID").equal(builder.getParameter("AGENT_UNIT_JOINED.ID"))
                            .and(builder.get("id").notEqual(2))));
        }
    }

    /** Joins a relation that the mapping does not join. */
    public static class JoiningReadQuery implements DescriptorCustomizer {
        @Override
        public void customize(ClassDescriptor descriptor) {
            ExpressionBuilder builder = new ExpressionBuilder();
            ReadObjectQuery query = new ReadObjectQuery(ReferringItem.class,
                    builder.getField("AGENT_UNIT_JOINED.ID").equal(builder.getParameter("AGENT_UNIT_JOINED.ID")));
            query.addJoinedAttribute("item");
            descriptor.getQueryManager().setReadObjectQuery(query);
        }
    }

    public static class JpqlReadQuery implements DescriptorCustomizer {
        @Override
        public void customize(ClassDescriptor descriptor) {
            ReadObjectQuery query = new ReadObjectQuery(ReferringItem.class);
            query.setJPQLString("select r from UnitPropertyReferringItem r join fetch r.item where r.id = :ID");
            query.addArgument("ID", Integer.class);
            descriptor.getQueryManager().setReadObjectQuery(query);
        }
    }

    /** Reads only the id. */
    public static class PartialReadQuery implements DescriptorCustomizer {
        @Override
        public void customize(ClassDescriptor descriptor) {
            ExpressionBuilder builder = new ExpressionBuilder();
            ReadObjectQuery query = new ReadObjectQuery(PartialItem.class,
                    builder.getField("AGENT_UNIT_ITEM.ID").equal(builder.getParameter("AGENT_UNIT_ITEM.ID")));
            FetchGroup group = new FetchGroup("partial");
            group.addAttribute("id");
            setFetchGroup(descriptor, query, group);
            descriptor.getQueryManager().setReadObjectQuery(query);
        }

        void setFetchGroup(ClassDescriptor descriptor, ReadObjectQuery query, FetchGroup group) {
            query.setFetchGroup(group);
        }
    }

    public static class NamedPartialReadQuery extends PartialReadQuery {
        @Override
        void setFetchGroup(ClassDescriptor descriptor, ReadObjectQuery query, FetchGroup group) {
            descriptor.setFetchGroupManager(new FetchGroupManager());
            descriptor.getFetchGroupManager().addFetchGroup(group);
            query.setFetchGroupName(group.getName());
        }
    }

    public static class RedirectorOfTablePerClass extends SessionEventAdapter {
        @Override
        public void postLogin(SessionEvent event) {
            event.getSession().getClassDescriptor(TableParent.class).getQueryManager().getReadObjectQuery()
                    .setRedirector((query, row, session) -> null);
        }
    }

    /** Changes the read query of the descriptor after the login. By default, it does not find the entity with id 2 then. */
    public abstract static class ReadQueryChange extends SessionEventAdapter {
        private final Class<?> type;
        private final boolean copy;

        ReadQueryChange(Class<?> type, boolean copy) {
            this.type = type;
            this.copy = copy;
        }

        @Override
        public void postLogin(SessionEvent event) {
            DescriptorQueryManager manager = event.getSession().getClassDescriptor(type).getQueryManager();
            ReadObjectQuery query = manager.getReadObjectQuery();
            if (copy) {
                query = (ReadObjectQuery) query.clone();
            }
            change(query);
            if (copy) {
                manager.setReadObjectQuery(query);
            }
        }

        void change(ReadObjectQuery query) {
            Expression criteria = query.getSelectionCriteria();
            query.setSelectionCriteria(criteria.and(criteria.getBuilder().get("id").notEqual(2)));
        }
    }

    public static class FilterInPlace extends ReadQueryChange {
        public FilterInPlace() {
            super(JoinedItem.class, false);
        }
    }

    public static class FilterOfTablePerClass extends ReadQueryChange {
        public FilterOfTablePerClass() {
            super(TableParent.class, false);
        }
    }

    public static class FilterInCopy extends ReadQueryChange {
        public FilterInCopy() {
            super(JoinedItem.class, true);
        }
    }

    public static class JoinInPlace extends ReadQueryChange {
        public JoinInPlace() {
            super(ReferringItem.class, false);
        }

        @Override
        void change(ReadObjectQuery query) {
            query.addJoinedAttribute("item");
        }
    }

    public static class JoinInCopy extends ReadQueryChange {
        public JoinInCopy() {
            super(ReferringItem.class, true);
        }

        @Override
        void change(ReadObjectQuery query) {
            query.addJoinedAttribute("item");
        }
    }

    public static class BatchInPlace extends ReadQueryChange {
        public BatchInPlace() {
            super(ReferringItem.class, false);
        }

        @Override
        void change(ReadObjectQuery query) {
            query.addBatchReadAttribute("item");
        }
    }

    @Entity(name = "UnitPropertyItem")
    @Table(name = "AGENT_UNIT_ITEM")
    @PinnedPartitioning(name = "unit-policy", connectionPool = "default")
    public static class Item {
        @Id
        public int id;
        public String name;
    }

    @Entity(name = "UnitPropertyPartialItem")
    @Table(name = "AGENT_UNIT_ITEM")
    public static class PartialItem {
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

    @Entity(name = "UnitPropertyJoinedItem")
    @Table(name = "AGENT_UNIT_JOINED")
    public static class JoinedItem {
        @Id
        public int id;
        @ManyToOne
        @JoinFetch
        public Item item;
    }

    @Entity(name = "UnitPropertyReferringItem")
    @Table(name = "AGENT_UNIT_JOINED")
    public static class ReferringItem {
        @Id
        public int id;
        @ManyToOne
        public Item item;
    }

    @Entity(name = "UnitPropertyParent")
    @Table(name = "AGENT_UNIT_PARENT")
    @Inheritance(strategy = InheritanceType.TABLE_PER_CLASS)
    public static class TableParent {
        @Id
        public int id;
        @ManyToOne
        @JoinFetch
        public Item item;
    }

    @Entity(name = "UnitPropertyChild")
    @Table(name = "AGENT_UNIT_CHILD")
    public static class TableChild extends TableParent {
    }

    @Test
    public void expressionFilterForManager() {
        createFactory(Map.of(PersistenceUnitProperties.SESSION_EVENT_LISTENER_CLASS, FilterInPlace.class.getName()));
        try (EntityManager em = emf.createEntityManager()) {
            assertNull(em.find(JoinedItem.class, 2));
            assertNull(em.findMultiple(JoinedItem.class, List.of(1, 2)).get(1));
        }
    }

    @Test
    public void expressionFilterForAgent() {
        createFactory(Map.of(PersistenceUnitProperties.SESSION_EVENT_LISTENER_CLASS, FilterInCopy.class.getName()));
        try (EntityAgent agent = emf.createEntityAgent()) {
            assertNull(agent.find(JoinedItem.class, 2));
            assertNull(agent.findMultiple(JoinedItem.class, List.of(1, 2)).get(1));
        }
    }

    @Test
    public void multipleWithRedirector() {
        createFactory(Map.of());
        try (EntityAgent agent = emf.createEntityAgent()) {
            var query = agent.unwrap(ClientSession.class).getDescriptor(Item.class).getQueryManager().getReadObjectQuery();
            query.setRedirector((q, row, session) -> null);
            assertNull(agent.find(Item.class, 1));
            assertNull(agent.findMultiple(Item.class, List.of(1)).getFirst());
        }
    }

    @Test
    public void multipleWithPartitionedId() {
        createFactory(Map.of());
        try (EntityAgent agent = emf.createEntityAgent()) {
            var policy = new org.eclipse.persistence.descriptors.partitioning.ValuePartitioningPolicy("ID");
            policy.addPartition(1, "other");
            agent.unwrap(ClientSession.class).getDescriptor(Item.class).setPartitioningPolicy(policy);
            assertEquals("other", agent.find(Item.class, 1).name);
            assertEquals("other", agent.getMultiple(Item.class, List.of(1)).getFirst().name);
        }
    }

    @Entity(name = "MultiReadText")
    @Table(name = "MULTI_READ_TEXT")
    public static class TextEntry {
        @Id
        public String id;
    }

    @Test
    public void multipleWithCaseInsensitiveKey() throws SQLException {
        try (var statement = unitDatabase.createStatement()) {
            statement.execute("CREATE TABLE MULTI_READ_TEXT (ID VARCHAR_IGNORECASE(20) PRIMARY KEY)");
            statement.execute("INSERT INTO MULTI_READ_TEXT VALUES ('abc')");
        }
        emf = new PersistenceConfiguration(unitName)
                .provider(PersistenceProvider.class.getName())
                .transactionType(PersistenceUnitTransactionType.RESOURCE_LOCAL)
                .managedClass(TextEntry.class)
                .property(PersistenceUnitProperties.JDBC_DRIVER, "org.h2.Driver")
                .property(PersistenceUnitProperties.JDBC_URL, url(unitName))
                .property(PersistenceUnitProperties.JDBC_USER, "sa")
                .property(PersistenceUnitProperties.JDBC_PASSWORD, "")
                .property(PersistenceUnitProperties.WEAVING, "false")
                .createEntityManagerFactory();
        try (var agent = emf.createEntityAgent()) {
            assertEquals("abc", agent.find(TextEntry.class, "ABC").id);
            assertEquals("abc", agent.getMultiple(TextEntry.class, List.of("ABC")).getFirst().id);
        }
    }
}
