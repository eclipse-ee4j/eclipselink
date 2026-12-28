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
package org.eclipse.persistence.jpa.test.inheritance;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;

import jakarta.persistence.CacheRetrieveMode;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityAgent;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Id;
import jakarta.persistence.Inheritance;
import jakarta.persistence.InheritanceType;
import jakarta.persistence.NamedQuery;
import jakarta.persistence.PersistenceConfiguration;
import jakarta.persistence.PersistenceUnitTransactionType;
import jakarta.persistence.Table;
import jakarta.persistence.Timeout;
import jakarta.persistence.TypedQuery;

import org.eclipse.persistence.config.HintValues;
import org.eclipse.persistence.config.PersistenceUnitProperties;
import org.eclipse.persistence.config.QueryHints;
import org.eclipse.persistence.jpa.PersistenceProvider;
import org.eclipse.persistence.queries.ComplexQueryResult;
import org.eclipse.persistence.queries.ReadAllQuery;
import org.eclipse.persistence.sessions.Session;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * A query on a TABLE_PER_CLASS hierarchy keeps a prepared query for each subclass, and all executions of the query
 * share it. The options of one execution must not apply to the next ones.
 */
public class TestTablePerClassQueryState {
    private final String databaseName = "table-per-class-" + UUID.randomUUID();
    private Connection database;
    private EntityManagerFactory emf;

    @Before
    public void createDatabase() throws SQLException {
        database = DriverManager.getConnection("jdbc:h2:mem:" + databaseName, "sa", "");
        execute("CREATE TABLE TPC_STATE_ROOT (ID INTEGER PRIMARY KEY, NAME VARCHAR(20))");
        execute("CREATE TABLE TPC_STATE_CHILD (ID INTEGER PRIMARY KEY, NAME VARCHAR(20))");
        execute("INSERT INTO TPC_STATE_ROOT VALUES (1, 'root')");
        execute("INSERT INTO TPC_STATE_CHILD VALUES (2, 'old')");
        emf = new PersistenceConfiguration(databaseName)
                .provider(PersistenceProvider.class.getName())
                .transactionType(PersistenceUnitTransactionType.RESOURCE_LOCAL)
                .managedClass(Root.class)
                .managedClass(Child.class)
                .property(PersistenceUnitProperties.JDBC_DRIVER, "org.h2.Driver")
                .property(PersistenceUnitProperties.JDBC_URL, "jdbc:h2:mem:" + databaseName)
                .property(PersistenceUnitProperties.JDBC_USER, "sa")
                .property(PersistenceUnitProperties.JDBC_PASSWORD, "")
                .createEntityManagerFactory();
    }

    @After
    public void close() throws SQLException {
        try {
            if (emf != null) {
                emf.close();
            }
        } finally {
            database.close();
        }
    }

    @Test
    public void findAfterFindOfAgent() {
        // Prepares the read query of the descriptor, but not the ones of the subclasses: the find uses a copy.
        inManager(manager -> assertNotNull(manager.find(Root.class, 1, Timeout.milliseconds(5000))));
        evictAll();
        try (EntityAgent agent = emf.createEntityAgent()) {
            assertNotNull(agent.find(Root.class, 1));
        }
        evictAll();
        assertChangeIsSaved(manager -> manager.find(Root.class, 2));
    }

    @Test
    public void findOfAgentAfterFind() {
        inManager(manager -> assertNotNull(manager.find(Root.class, 2)));
        updateChild("new");
        try (EntityAgent agent = emf.createEntityAgent()) {
            agent.setCacheRetrieveMode(CacheRetrieveMode.BYPASS);
            assertEquals("new", agent.find(Root.class, 2).name);
        }
    }

    @Test
    public void namedQueryAfterReadOnly() {
        inManager(manager -> assertFalse(manager.contains(child(query(manager).setHint(QueryHints.READ_ONLY, HintValues.TRUE)))));
        assertChangeIsSaved(manager -> child(query(manager)));
    }

    @Test
    public void namedQueryAfterMaintainCacheFalse() {
        inManager(manager -> assertFalse(manager.contains(child(query(manager).setHint(QueryHints.MAINTAIN_CACHE, HintValues.FALSE)))));
        assertChangeIsSaved(manager -> child(query(manager)));
    }

    @Test
    public void readOnlyAfterNamedQuery() {
        inManager(manager -> assertTrue(manager.contains(child(query(manager)))));
        inManager(manager -> assertFalse(manager.contains(child(query(manager).setHint(QueryHints.READ_ONLY, HintValues.TRUE)))));
    }

    @Test
    public void refreshAfterNamedQuery() {
        inManager(manager -> assertEquals("old", child(query(manager)).name));
        updateChild("new");
        inManager(manager -> assertEquals("new", child(query(manager).setHint(QueryHints.REFRESH, HintValues.TRUE)).name));
    }

    @Test
    public void repeatedRefresh() {
        for (String name : List.of("first", "second", "third")) {
            updateChild(name);
            inManager(manager -> assertEquals(name, child(query(manager).setHint(QueryHints.REFRESH, HintValues.TRUE)).name));
        }
    }

    @Test
    public void namedQueryAfterRefresh() {
        inManager(manager -> assertEquals("old", child(query(manager).setHint(QueryHints.REFRESH, HintValues.TRUE)).name));
        evictAll();
        inManager(manager -> assertEquals("old", manager.find(Child.class, 2).name));
        updateChild("new");
        // The entity is in the shared cache and this query does not ask for a refresh.
        inManager(manager -> assertEquals("old", child(query(manager)).name));
    }

    @Test
    public void findWithCacheBypassAfterFind() {
        inManager(manager -> assertEquals("old", manager.find(Root.class, 2).name));
        updateChild("new");
        inManager(manager -> assertEquals("new", manager.find(Root.class, 2,
                Map.of(QueryHints.CACHE_RETRIEVE_MODE, CacheRetrieveMode.BYPASS)).name));
    }

    @Test
    public void nativeQueryWithAndWithoutData() {
        for (boolean first : new boolean[] {false, true}) {
            ReadAllQuery query = new ReadAllQuery(Root.class);
            for (boolean includeData : new boolean[] {first, !first}) {
                query.setShouldIncludeData(includeData);
                inManager(manager -> {
                    Object result = manager.unwrap(Session.class).executeQuery(query);
                    List<?> entities = includeData ? (List<?>) ((ComplexQueryResult) result).getResult() : (List<?>) result;
                    assertEquals(2, entities.size());
                    if (includeData) {
                        assertEquals(2, ((List<?>) ((ComplexQueryResult) result).getData()).size());
                    }
                });
            }
        }
    }

    private void assertChangeIsSaved(Function<EntityManager, Root> read) {
        inManager(manager -> {
            manager.getTransaction().begin();
            Root child = read.apply(manager);
            assertTrue(manager.contains(child));
            child.setName("changed");
            manager.getTransaction().commit();
        });
        evictAll();
        inManager(manager -> assertEquals("changed", manager.find(Child.class, 2).name));
    }

    private void inManager(Consumer<EntityManager> work) {
        try (EntityManager manager = emf.createEntityManager()) {
            try {
                work.accept(manager);
            } finally {
                if (manager.getTransaction().isActive()) {
                    manager.getTransaction().rollback();
                }
            }
        }
    }

    private static TypedQuery<Root> query(EntityManager manager) {
        return manager.createNamedQuery("TpcStateRoot.all", Root.class);
    }

    private static Root child(TypedQuery<Root> query) {
        List<Root> children = query.getResultList().stream().filter(Child.class::isInstance).toList();
        assertEquals(1, children.size());
        return children.get(0);
    }

    private void evictAll() {
        emf.getCache().evictAll();
    }

    private void updateChild(String name) {
        try {
            execute("UPDATE TPC_STATE_CHILD SET NAME = '" + name + "'");
        } catch (SQLException e) {
            throw new AssertionError(e);
        }
    }

    private void execute(String sql) throws SQLException {
        try (var statement = database.createStatement()) {
            statement.execute(sql);
        }
    }

    @Entity(name = "TpcStateRoot")
    @Table(name = "TPC_STATE_ROOT")
    @Inheritance(strategy = InheritanceType.TABLE_PER_CLASS)
    @NamedQuery(name = "TpcStateRoot.all", query = "select r from TpcStateRoot r")
    public static class Root {
        @Id
        public int id;
        public String name;

        // The static weaver adds change tracking to the entity class only, so the test must not write the field.
        void setName(String name) {
            this.name = name;
        }
    }

    @Entity(name = "TpcStateChild")
    @Table(name = "TPC_STATE_CHILD")
    public static class Child extends Root {
    }
}
