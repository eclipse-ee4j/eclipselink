/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation.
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

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;

import jakarta.persistence.CacheStoreMode;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityAgent;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.EntityNotFoundException;
import jakarta.persistence.Id;
import jakarta.persistence.LockModeType;
import jakarta.persistence.LockTimeoutException;
import jakarta.persistence.PersistenceConfiguration;
import jakarta.persistence.PersistenceException;
import jakarta.persistence.PersistenceUnitTransactionType;
import jakarta.persistence.Table;
import jakarta.persistence.TransactionRequiredException;

import org.eclipse.persistence.annotations.ReadOnly;
import org.eclipse.persistence.config.PersistenceUnitProperties;
import org.eclipse.persistence.jpa.PersistenceProvider;
import org.eclipse.persistence.jpa.entityagent.model.AgentCompositeKey;
import org.eclipse.persistence.jpa.entityagent.model.AgentCompositeRecord;
import org.eclipse.persistence.jpa.entityagent.model.AgentRecord;
import org.eclipse.persistence.jpa.entityagent.model.AgentSpecialRecord;
import org.eclipse.persistence.jpa.entityagent.model.AgentTarget;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.jpa.test.framework.Property;
import org.eclipse.persistence.sessions.SessionEvent;
import org.eclipse.persistence.sessions.SessionEventAdapter;
import org.eclipse.persistence.sessions.server.ServerSession;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

@RunWith(EmfRunner.class)
public class TestMultipleIdSemantics {
    @Emf(createTables = DDLGen.DROP_CREATE,
            classes = {AgentRecord.class, AgentSpecialRecord.class, AgentTarget.class,
                    AgentCompositeRecord.class, BatchItem.class, Scaled.class, Snapshot.class},
            properties = @Property(name = "jakarta.persistence.validation.mode", value = "NONE"))
    private EntityManagerFactory emf;

    @Entity(name = "ReviewScaled")
    @Table(name = "REVIEW_SCALED")
    public static class Scaled {
        @Id
        @Column(precision = 12, scale = 2)
        public BigDecimal id;
    }

    @Entity(name = "ReviewBatchItem")
    @Table(name = "REVIEW_BATCH_ITEM")
    public static class BatchItem {
        @Id
        public int id;
        public String label;
    }

    private void persistSimple(long id, String name) {
        emf.runInTransaction(em -> em.persist(new AgentRecord(id, name)));
    }

    private void persistBatch(int id) {
        var item = new BatchItem();
        item.id = id;
        item.label = "value";
        emf.runInTransaction(em -> em.persist(item));
    }

    private void evict(long id) {
        emf.getCache().evict(AgentRecord.class, id);
    }

    private SessionEventAdapter listener;

    private AtomicInteger listen() {
        AtomicInteger count = new AtomicInteger();
        listener = new SessionEventAdapter() {
            @Override
            public void preExecuteCall(SessionEvent event) {
                count.incrementAndGet();
            }
        };
        emf.unwrap(ServerSession.class).getEventManager().addListener(listener);
        return count;
    }

    private void unlisten() {
        emf.unwrap(ServerSession.class).getEventManager().removeListener(listener);
    }

    @Test
    public void optimisticRequiresTransaction() {
        persistSimple(201, "warm");
        try (EntityManager em = emf.createEntityManager()) {
            assertThrows(TransactionRequiredException.class,
                    () -> em.findMultiple(AgentRecord.class, List.of(201L), LockModeType.OPTIMISTIC));
        }
    }

    @Test
    public void forceIncrementIncludesCachedIds() {
        persistSimple(202, "warm");
        persistSimple(203, "cold");
        evict(203L);
        emf.runInTransaction(em -> {
            em.find(AgentRecord.class, 202L);
            em.getMultiple(AgentRecord.class, List.of(202L, 203L), LockModeType.OPTIMISTIC_FORCE_INCREMENT);
        });
        emf.getCache().evictAll();
        try (EntityManager em = emf.createEntityManager()) {
            assertEquals(List.of(2, 2), List.of(em.find(AgentRecord.class, 202L).version, em.find(AgentRecord.class, 203L).version));
        }
    }

    @Test
    public void cachedUnversionedOptimistic() {
        persistBatch(215);
        try (EntityManager em = emf.createEntityManager()) {
            em.getTransaction().begin();
            try {
                em.find(BatchItem.class, 215);
                assertThrows(PersistenceException.class,
                        () -> em.findMultiple(BatchItem.class, List.of(215), LockModeType.OPTIMISTIC));
            } finally {
                em.getTransaction().rollback();
            }
        }
    }

    @Test
    public void missingReferenceIsNotAHit() {
        try (EntityManager em = emf.createEntityManager()) {
            em.getReference(AgentRecord.class, 204L);
            assertNull(em.findMultiple(AgentRecord.class, List.of(204L)).get(0));
        }
    }

    @Test
    public void referenceToMissingRowStillThrows() {
        try (EntityManager em = emf.createEntityManager()) {
            em.getReference(AgentRecord.class, 222L);
            assertThrows(EntityNotFoundException.class, () -> em.getMultiple(AgentRecord.class, List.of(222L)));
        }
    }

    @Test
    public void missingRefreshInvalidatesStaleRow() {
        persistBatch(214);
        emf.runInTransaction(em -> {
            try (var statement = em.unwrap(Connection.class).createStatement()) {
                statement.executeUpdate("DELETE FROM REVIEW_BATCH_ITEM WHERE ID = 214");
            } catch (SQLException ex) {
                throw new IllegalStateException(ex);
            }
        });
        try (EntityManager em = emf.createEntityManager()) {
            assertNull(em.findMultiple(BatchItem.class, List.of(214), CacheStoreMode.REFRESH).get(0));
        }
        try (EntityManager em = emf.createEntityManager()) {
            assertNull(em.find(BatchItem.class, 214));
        }
    }

    @Test
    public void agentRejectsWrongIdType() {
        persistSimple(207, "valid");
        try (EntityAgent agent = emf.createEntityAgent()) {
            agent.getTransaction().begin();
            assertThrows(IllegalArgumentException.class,
                    () -> agent.getMultiple(AgentRecord.class, List.of(List.of(207L))));
            agent.getTransaction().commit();
        }
    }

    @Test
    public void agentBadKeyDoesNotPoisonTransaction() {
        persistSimple(942, "held");
        try (EntityAgent agent = emf.createEntityAgent()) {
            agent.getTransaction().begin();
            assertThrows(IllegalArgumentException.class,
                    () -> agent.getMultiple(AgentRecord.class, Arrays.asList(942L, null)));
            assertFalse(agent.getTransaction().getRollbackOnly());
            agent.getTransaction().commit();
        }
    }

    @Test
    public void agentGraphBadKeyDoesNotPoisonTransaction() {
        persistSimple(943, "held");
        try (EntityAgent agent = emf.createEntityAgent()) {
            agent.getTransaction().begin();
            var graph = agent.createEntityGraph(AgentRecord.class);
            graph.addAttributeNodes("name");
            assertThrows(IllegalArgumentException.class,
                    () -> agent.getMultiple(graph, Arrays.asList(943L, "bad")));
            assertFalse(agent.getTransaction().getRollbackOnly());
            agent.getTransaction().commit();
        }
    }

    @Test
    public void missingBeforeForceIncrementManager() {
        persistSimple(941, "held");
        try (EntityManager em = emf.createEntityManager()) {
            em.getTransaction().begin();
            try {
                assertThrows(EntityNotFoundException.class, () -> em.getMultiple(AgentRecord.class,
                        List.of(999L, 941L), LockModeType.OPTIMISTIC_FORCE_INCREMENT));
                assertFalse(em.getTransaction().getRollbackOnly());
                em.getTransaction().commit();
            } finally {
                if (em.getTransaction().isActive()) {
                    em.getTransaction().rollback();
                }
            }
        }
        emf.getCache().evictAll();
        try (EntityManager em = emf.createEntityManager()) {
            assertEquals(Integer.valueOf(1), em.find(AgentRecord.class, 941L).version);
        }
    }

    @Test
    public void missingBeforeForceIncrementAgent() {
        persistSimple(944, "held");
        try (EntityAgent agent = emf.createEntityAgent()) {
            agent.getTransaction().begin();
            assertThrows(EntityNotFoundException.class, () -> agent.getMultiple(AgentRecord.class,
                    List.of(999L, 944L), LockModeType.OPTIMISTIC_FORCE_INCREMENT));
            assertFalse(agent.getTransaction().getRollbackOnly());
            agent.getTransaction().commit();
        }
        emf.getCache().evictAll();
        try (EntityManager em = emf.createEntityManager()) {
            assertEquals(Integer.valueOf(1), em.find(AgentRecord.class, 944L).version);
        }
    }

    @Test
    public void readOnlyRefreshMiss() {
        try (EntityManager em = emf.createEntityManager()) {
            em.getTransaction().begin();
            em.createNativeQuery("INSERT INTO REVIEW_SNAPSHOT (ID, LABEL) VALUES (1, 'kept')").executeUpdate();
            em.getTransaction().commit();
        }
        try (EntityManager em = emf.createEntityManager()) {
            assertEquals("kept", em.find(Snapshot.class, 1).label);
        }
        try (EntityManager em = emf.createEntityManager()) {
            em.getTransaction().begin();
            em.createNativeQuery("DELETE FROM REVIEW_SNAPSHOT WHERE ID = 1").executeUpdate();
            em.getTransaction().commit();
        }
        try (EntityManager em = emf.createEntityManager()) {
            assertNull(em.findMultiple(Snapshot.class, List.of(1), CacheStoreMode.REFRESH).get(0));
        }
        try (EntityManager em = emf.createEntityManager()) {
            assertNull(em.find(Snapshot.class, 1));
        }
    }

    @Test
    public void readAllOnlyRedirect() {
        persistBatch(219);
        var descriptor = emf.unwrap(ServerSession.class).getDescriptor(BatchItem.class);
        var previous = descriptor.getDefaultReadAllQueryRedirector();
        descriptor.setDefaultReadAllQueryRedirector((query, arguments, session) -> List.of());
        try {
            emf.getCache().evictAll();
            try (EntityManager em = emf.createEntityManager()) {
                assertNotNull(em.find(BatchItem.class, 219));
            }
            emf.getCache().evictAll();
            try (EntityManager em = emf.createEntityManager()) {
                assertNotNull(em.findMultiple(BatchItem.class, List.of(219)).get(0));
            }
        } finally {
            descriptor.setDefaultReadAllQueryRedirector(previous);
        }
    }

    @Test
    public void mixedSpellingManager() throws Exception {
        try (FoldedKeys keys = FoldedKeys.open()) {
            try (EntityManager em = keys.factory.createEntityManager()) {
                List<FoldedKey> found = em.findMultiple(FoldedKey.class, List.of("abc", "ABC"));
                assertNotNull(found.get(0));
                assertNotNull(found.get(1));
                assertEquals("abc", found.get(0).id);
                assertEquals("abc", found.get(1).id);
            }
        }
    }

    @Test
    public void mixedSpellingAgent() throws Exception {
        try (FoldedKeys keys = FoldedKeys.open()) {
            try (EntityAgent agent = keys.factory.createEntityAgent()) {
                List<FoldedKey> found = agent.getMultiple(FoldedKey.class, List.of("ABC", "abc"));
                assertEquals("abc", found.get(0).id);
                assertEquals("abc", found.get(1).id);
            }
        }
    }

    @Test
    public void malformedCompositeIdDoesNotReadAnyRows() {
        emf.runInTransaction(em -> em.persist(new AgentCompositeRecord(new AgentCompositeKey(208, "a"), "row")));
        AtomicInteger count = listen();
        try (EntityAgent agent = emf.createEntityAgent()) {
            count.set(0);
            assertThrows(IllegalArgumentException.class,
                    () -> agent.findMultiple(AgentCompositeRecord.class, List.of(List.of())));
            assertEquals(0, count.get());
        } finally {
            unlisten();
        }
    }

    @Test
    public void decimalScaleDoesNotChangeIdentity() {
        var item = new Scaled();
        item.id = new BigDecimal("1.00");
        emf.runInTransaction(em -> em.persist(item));
        emf.getCache().evictAll();
        try (var em = emf.createEntityManager()) {
            assertNotNull(em.findMultiple(Scaled.class, List.of(BigDecimal.ONE)).get(0));
        }
    }

    @Test
    public void decimalRefreshInvalidatesStaleScale() {
        var item = new Scaled();
        item.id = new BigDecimal("1.00");
        emf.runInTransaction(em -> em.persist(item));
        emf.runInTransaction(em -> {
            try (var statement = em.unwrap(Connection.class).createStatement()) {
                statement.executeUpdate("DELETE FROM REVIEW_SCALED WHERE ID = 1");
            } catch (SQLException ex) {
                throw new IllegalStateException(ex);
            }
        });
        try (var em = emf.createEntityManager()) {
            assertNull(em.findMultiple(Scaled.class, List.of(BigDecimal.ONE), CacheStoreMode.REFRESH).get(0));
        }
        try (var em = emf.createEntityManager()) {
            assertNull(em.find(Scaled.class, new BigDecimal("1.00")));
        }
    }

    @Test
    public void largeCompositeList() {
        var keys = IntStream.range(1, 2501)
                .mapToObj(i -> new AgentCompositeKey(i, "large")).toList();
        emf.runInTransaction(em -> em.persist(new AgentCompositeRecord(keys.get(2499), "last")));
        try (EntityAgent agent = emf.createEntityAgent()) {
            var values = agent.findMultiple(AgentCompositeRecord.class, keys);
            assertEquals("last", values.get(2499).label);
        }
    }

    @Test
    public void agentReturnsSeparateDetachedValues() {
        persistSimple(210, "original");
        try (EntityAgent agent = emf.createEntityAgent()) {
            var found = agent.findMultiple(AgentRecord.class, List.of(210L, 210L));
            found.get(0).name = "changed";
            assertEquals("original", found.get(1).name);
        }
    }

    @Test
    public void transactionLockRequiredCold() {
        persistSimple(232L, "cold");
        evict(232L);
        try (var em = emf.createEntityManager()) {
            assertThrows(TransactionRequiredException.class, () -> em.getMultiple(
                    em.createEntityGraph(AgentRecord.class), List.of(232L), LockModeType.OPTIMISTIC_FORCE_INCREMENT));
        }
    }

    @Test
    public void primeSharedCacheThenForceIncrement() {
        persistSimple(228L, "start");
        emf.runInTransaction(em -> em.getMultiple(AgentRecord.class, List.of(228L), LockModeType.OPTIMISTIC_FORCE_INCREMENT));
        emf.getCache().evictAll();
        try (var em = emf.createEntityManager()) {
            assertEquals(Integer.valueOf(2),em.find(AgentRecord.class, 228L).version);
        }
    }

    @Test
    public void agentMalformedCompositeLocksNoRows() {
        var key1 = new AgentCompositeKey(225, "a");
        var key2 = new AgentCompositeKey(226, "b");
        emf.runInTransaction(em -> {
            em.persist(new AgentCompositeRecord(key1, "one"));
            em.persist(new AgentCompositeRecord(key2, "two"));
        });
        try (var agent = emf.createEntityAgent()) {
            var tx = agent.getTransaction();
            tx.begin();
            try {
                assertThrows(IllegalArgumentException.class,
                        () -> agent.findMultiple(AgentCompositeRecord.class, List.of(List.of()),
                                LockModeType.OPTIMISTIC_FORCE_INCREMENT));
            } finally {
                if (tx.isActive()) {
                    tx.rollback();
                }
            }
        }
        emf.getCache().evictAll();
        try (var em = emf.createEntityManager()) {
            assertEquals(List.of(1, 1), List.of(em.find(AgentCompositeRecord.class, key1).version,
                    em.find(AgentCompositeRecord.class, key2).version));
        }
    }

    // Inject a statement-level timeout to isolate transaction handling from database-specific timeout syntax.
    @Test
    public void statementLockTimeoutLeavesTransactionUsable() {
        persistBatch(217);
        SessionEventAdapter timeout = new SessionEventAdapter() {
            @Override
            public void preExecuteQuery(SessionEvent event) {
                if (event.getQuery().isReadObjectQuery()) {
                    throw new LockTimeoutException("statement timed out");
                }
            }
        };
        var events = emf.unwrap(ServerSession.class).getEventManager();
        events.addListener(timeout);
        try (EntityManager em = emf.createEntityManager()) {
            var tx = em.getTransaction();
            tx.begin();
            try {
                assertThrows(LockTimeoutException.class,
                        () -> em.findMultiple(BatchItem.class, List.of(217), LockModeType.PESSIMISTIC_WRITE));
                assertFalse(tx.getRollbackOnly());
            } finally {
                tx.rollback();
            }
        } finally {
            events.removeListener(timeout);
        }
    }

    @Entity(name = "ReviewSnapshot")
    @Table(name = "REVIEW_SNAPSHOT")
    @ReadOnly
    public static class Snapshot {
        @Id
        public int id;
        public String label;
    }

    @Entity(name = "ReviewFoldedKey")
    @Table(name = "REVIEW_FOLDED_KEY")
    public static class FoldedKey {
        @Id
        public String id;
    }

    private static final class FoldedKeys implements AutoCloseable {
        private final Connection database;
        private final EntityManagerFactory factory;

        private FoldedKeys(Connection database, EntityManagerFactory factory) {
            this.database = database;
            this.factory = factory;
        }

        static FoldedKeys open() throws SQLException {
            String name = "folded-" + UUID.randomUUID();
            Connection database = DriverManager.getConnection("jdbc:h2:mem:" + name, "sa", "");
            try (var statement = database.createStatement()) {
                statement.execute("CREATE TABLE REVIEW_FOLDED_KEY (ID VARCHAR_IGNORECASE(20) PRIMARY KEY)");
                statement.execute("INSERT INTO REVIEW_FOLDED_KEY VALUES ('abc')");
            }
            EntityManagerFactory factory = new PersistenceConfiguration(name)
                    .provider(PersistenceProvider.class.getName())
                    .transactionType(PersistenceUnitTransactionType.RESOURCE_LOCAL)
                    .managedClass(FoldedKey.class)
                    .property(PersistenceUnitProperties.JDBC_DRIVER, "org.h2.Driver")
                    .property(PersistenceUnitProperties.JDBC_URL, "jdbc:h2:mem:" + name)
                    .property(PersistenceUnitProperties.JDBC_USER, "sa")
                    .property(PersistenceUnitProperties.JDBC_PASSWORD, "")
                    .property(PersistenceUnitProperties.WEAVING, "false")
                    .property("jakarta.persistence.validation.mode", "NONE")
                    .createEntityManagerFactory();
            return new FoldedKeys(database, factory);
        }

        @Override
        public void close() throws SQLException {
            try {
                factory.close();
            } finally {
                database.close();
            }
        }
    }
}
