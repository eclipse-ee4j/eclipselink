/*
 * Copyright (c) 2026 Oracle and/or its affiliates. All rights reserved.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License v. 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0,
 * or the Eclipse Distribution License v. 1.0 which is available at
 * http://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: EPL-2.0 OR BSD-3-Clause
 */
package org.eclipse.persistence.jpa.test.query;

import java.util.List;
import java.util.function.Consumer;
import java.util.stream.Stream;

import jakarta.data.repository.Find;
import jakarta.data.repository.Query;
import jakarta.persistence.CacheRetrieveMode;
import jakarta.persistence.CacheStoreMode;
import jakarta.persistence.EntityHandler;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.FlushModeType;
import jakarta.persistence.LockModeType;
import jakarta.persistence.PessimisticLockScope;
import jakarta.persistence.QueryFlushMode;
import jakarta.persistence.TransactionRequiredException;
import jakarta.persistence.query.JakartaQuery;
import jakarta.persistence.query.JakartaStatement;
import jakarta.persistence.query.NativeQuery;
import jakarta.persistence.query.NativeStatement;
import jakarta.persistence.query.QueryOptions;
import jakarta.persistence.query.StatementOptions;

import org.eclipse.persistence.jpa.entityagent.model.AgentNamedOptionsRecord;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.jpa.test.framework.Property;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

@RunWith(EmfRunner.class)
public class TestMethodQueryAndStatement {
    public record Summary(Integer id, String name) {
    }

    public interface Declarations {
        @JakartaQuery("SELECT r.id, r.name FROM AgentNamedOptionsRecord r ORDER BY r.id")
        List<Summary> summaries();

        @JakartaQuery("SELECT r.id, r.name FROM AgentNamedOptionsRecord r ORDER BY r.id")
        Stream<Summary> stream();

        @JakartaQuery("SELECT r.id, r.name FROM AgentNamedOptionsRecord r WHERE r.id = :id")
        Summary lookup(int id);

        @JakartaQuery("SELECT r.id, r.name FROM AgentNamedOptionsRecord r WHERE r.id = :id")
        Object[] row(int id);

        @NativeQuery("SELECT NAME FROM EA_NAMED_OPTIONS WHERE NAME = ?1")
        String lookup(String name);

        @JakartaQuery("SELECT r FROM AgentNamedOptionsRecord r WHERE r.id = :id")
        @QueryOptions(lockMode = LockModeType.PESSIMISTIC_WRITE, lockScope = PessimisticLockScope.EXTENDED, timeout = 4000)
        AgentNamedOptionsRecord locked(int id);

        @JakartaQuery("SELECT r FROM AgentNamedOptionsRecord r WHERE r.id = 1")
        @QueryOptions(entityGraph = "EANamed.tags", cacheRetrieveMode = CacheRetrieveMode.BYPASS,
                cacheStoreMode = CacheStoreMode.BYPASS)
        AgentNamedOptionsRecord withTags();

        @JakartaStatement("UPDATE AgentNamedOptionsRecord r SET r.name = :replacement WHERE r.name = :original")
        @StatementOptions(flush = QueryFlushMode.FLUSH)
        int rename(String replacement, String original);

        @NativeStatement("DELETE FROM EA_NAMED_OPTIONS WHERE NAME = ?1")
        @StatementOptions(flush = QueryFlushMode.FLUSH, timeout = 5000)
        long remove(String name);

        @Query("SELECT r.id FROM AgentNamedOptionsRecord r WHERE r.name = :name")
        int idOf(String name);

        @Query("UPDATE AgentNamedOptionsRecord r SET r.name = :replacement WHERE r.id = :id")
        void replace(int id, String replacement);

        @Query("DELETE FROM AgentNamedOptionsRecord r WHERE r.id = :id")
        int delete(int id);

        @Query("FROM AgentNamedOptionsRecord")
        List<AgentNamedOptionsRecord> allRecords();

        @Query("SELECT name WHERE name = :name")
        String selectFragment(String name);

        @Query("where name = :name")
        AgentNamedOptionsRecord fragment(String name);

        @Find
        @QueryOptions(timeout = 2000)
        AgentNamedOptionsRecord findByName(String name);
    }

    @Emf(name = "method-query-and-statement", createTables = DDLGen.DROP_CREATE,
            classes = {AgentNamedOptionsRecord.class, Declarations.class},
            properties = @Property(name = "eclipselink.cache.shared.default", value = "false"))
    private EntityManagerFactory emf;

    private static String name(String signature) {
        return Declarations.class.getCanonicalName() + "#" + signature;
    }

    @Before
    public void seed() {
        clear();
        emf.runInTransaction(em -> {
            var first = new AgentNamedOptionsRecord();
            first.id = 1;
            first.name = "Alpha";
            first.tags.add("tag");
            em.persist(first);
            var second = new AgentNamedOptionsRecord();
            second.id = 2;
            second.name = "Beta";
            em.persist(second);
        });
    }

    @After
    public void clear() {
        emf.runInTransaction(em -> em.createQuery("SELECT r FROM AgentNamedOptionsRecord r", AgentNamedOptionsRecord.class)
                .getResultList().forEach(em::remove));
    }

    private void withHandlers(Consumer<EntityHandler> test) {
        try (var manager = emf.createEntityManager()) {
            test.accept(manager);
        }
        try (var agent = emf.createEntityAgent()) {
            test.accept(agent);
        }
    }

    @Test
    public void jpqlDeclarationsInferListStreamAndSingleConstructorResults() {
        var expected = List.of(new Summary(1, "Alpha"), new Summary(2, "Beta"));
        withHandlers(handler -> {
            assertEquals(expected, handler.createNamedQuery(name("summaries()")).getResultList());
            try (var stream = handler.createNamedQuery(name("stream()")).getResultStream()) {
                assertEquals(expected, stream.toList());
            }
            assertEquals(expected.getFirst(), handler.createNamedQuery(name("lookup(int)"))
                    .setParameter("id", 1).getSingleResult());
            assertArrayEquals(new Object[] {1, "Alpha"}, (Object[]) handler.createNamedQuery(name("row(int)"))
                    .setParameter("id", 1).getSingleResult());
            assertEquals("Beta", handler.createNamedQuery(name("lookup(java.lang.String)"))
                    .setParameter(1, "Beta").getSingleResult());
        });
    }

    @Test
    public void jpqlLockAndTimeoutApplyToNewQueries() {
        withHandlers(handler -> {
            var query = handler.createNamedQuery(name("locked(int)"), AgentNamedOptionsRecord.class).setParameter("id", 1);
            assertEquals(LockModeType.PESSIMISTIC_WRITE, query.getLockMode());
            assertEquals(PessimisticLockScope.EXTENDED, query.getLockScope());
            assertEquals(Integer.valueOf(4000), query.getTimeout());
            assertThrows(TransactionRequiredException.class, query::getSingleResult);
        });
    }

    @Test
    public void jpqlEntityGraphLoadsTheDeclaredAttribute() {
        withHandlers(handler -> {
            var query = handler.createNamedQuery(name("withTags()"), AgentNamedOptionsRecord.class);
            assertEquals(CacheRetrieveMode.BYPASS, query.getCacheRetrieveMode());
            assertEquals(CacheStoreMode.BYPASS, query.getCacheStoreMode());
            var record = query.getSingleResult();
            assertTrue(emf.getPersistenceUnitUtil().isLoaded(record, "tags"));
            assertFalse(emf.getPersistenceUnitUtil().isLoaded(record, "notes"));
            assertEquals(List.of("tag"), record.tags);
        });
    }

    @Test
    public void namedStatementsExecuteDmlWithIndependentParameterBindings() {
        withHandlers(handler -> {
            var rename = handler.createNamedStatement(name("rename(java.lang.String,java.lang.String)"))
                    .setParameter("replacement", "Gamma").setParameter("original", "Alpha");
            var remove = handler.createNamedStatement(name("remove(java.lang.String)")).setParameter(1, "Beta");
            assertEquals(Integer.valueOf(5000), remove.getTimeout());
            handler.getTransaction().begin();
            try {
                assertEquals(1, rename.execute());
                assertEquals(0, rename.execute());
                assertEquals(1, remove.execute());
                assertEquals(0, remove.execute());
                assertEquals(List.of(new Summary(1, "Gamma")), handler.createNamedQuery(name("summaries()")).getResultList());
            } finally {
                handler.getTransaction().rollback();
            }
        });
    }

    @Test
    public void statementOptionsFlushPendingChangesForBothLanguages() {
        try (var manager = emf.createEntityManager()) {
            manager.setFlushMode(FlushModeType.EXPLICIT);
            manager.getTransaction().begin();
            try {
                manager.find(AgentNamedOptionsRecord.class, 1).setName("PendingJPQL");
                assertEquals(0, manager.createNamedStatement(name("rename(java.lang.String,java.lang.String)"))
                        .setQueryFlushMode(QueryFlushMode.NO_FLUSH)
                        .setParameter("original", "PendingJPQL").setParameter("replacement", "Written").execute());
                assertEquals(1, manager.createNamedStatement(name("rename(java.lang.String,java.lang.String)"))
                        .setParameter("original", "PendingJPQL").setParameter("replacement", "Written").execute());
                manager.find(AgentNamedOptionsRecord.class, 2).setName("PendingSQL");
                assertEquals(1, manager.createNamedStatement(name("remove(java.lang.String)")).setParameter(1, "PendingSQL").execute());
            } finally {
                manager.getTransaction().rollback();
            }
        }
    }

    @Test
    public void jakartaDataFullQueriesAndStatementsUseTheSameRegistry() {
        emf.runInTransaction(manager -> {
            var id = manager.createNamedQuery(name("idOf(java.lang.String)"));
            assertEquals(1, id.setParameter("name", "Alpha").getSingleResult());
            assertEquals(2, manager.createNamedQuery(name("allRecords()"), AgentNamedOptionsRecord.class).getResultList().size());
            assertEquals(1, manager.createNamedStatement(name("replace(int,java.lang.String)"))
                    .setParameter("id", 1).setParameter("replacement", "Delta").execute());
            assertEquals(1, manager.createNamedStatement(name("delete(int)")).setParameter("id", 2).execute());
        });
        try (var agent = emf.createEntityAgent()) {
            assertEquals(List.of(new Summary(1, "Delta")), agent.createNamedQuery(name("summaries()")).getResultList());
            assertThrows(IllegalArgumentException.class, () -> agent.createNamedQuery(name("fragment(java.lang.String)")));
            assertThrows(IllegalArgumentException.class, () -> agent.createNamedQuery(name("selectFragment(java.lang.String)")));
            assertThrows(IllegalArgumentException.class, () -> agent.createNamedQuery(name("findByName(java.lang.String)")));
        }
    }
}
