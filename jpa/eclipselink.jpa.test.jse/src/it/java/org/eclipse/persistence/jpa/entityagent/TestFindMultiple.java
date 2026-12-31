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

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;

import jakarta.persistence.CacheRetrieveMode;
import jakarta.persistence.EntityAgent;
import jakarta.persistence.EntityGraph;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.EntityNotFoundException;
import jakarta.persistence.Id;

import org.eclipse.persistence.annotations.AdditionalCriteria;
import org.eclipse.persistence.internal.databaseaccess.DatabaseCall;
import org.eclipse.persistence.internal.databaseaccess.DatabasePlatform;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.internal.sessions.UnitOfWorkImpl;
import org.eclipse.persistence.jpa.entityagent.model.AgentCompositeKey;
import org.eclipse.persistence.jpa.entityagent.model.AgentCompositeRecord;
import org.eclipse.persistence.jpa.entityagent.model.AgentRecord;
import org.eclipse.persistence.jpa.entityagent.model.AgentSpecialRecord;
import org.eclipse.persistence.jpa.entityagent.model.AgentTarget;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.jpa.test.framework.Property;
import org.eclipse.persistence.platform.database.DerbyPlatform;
import org.eclipse.persistence.platform.database.H2Platform;
import org.eclipse.persistence.sessions.SessionEvent;
import org.eclipse.persistence.sessions.SessionEventAdapter;
import org.eclipse.persistence.sessions.server.ServerSession;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/**
 * findMultiple and getMultiple select the ids that are not already cached.
 */
@RunWith(EmfRunner.class)
public class TestFindMultiple {
    @Emf(createTables = DDLGen.DROP_CREATE,
            classes = {AgentRecord.class, AgentSpecialRecord.class, AgentTarget.class, AgentCompositeRecord.class,
                    BatchItem.class, TenantItem.class},
            properties = @Property(name = "jakarta.persistence.validation.mode", value = "NONE"))
    private EntityManagerFactory emf;

    @Test
    public void mixedCacheUsesOneSelectForMisses() {
        persistSimple(1, "one");
        persistSimple(2, "two");
        persistSimple(3, "three");
        persistSimple(4, "four");
        persistSimple(5, "five");
        evict(4L);
        evict(5L);
        AtomicInteger selects = listen();
        try (EntityManager em = emf.createEntityManager()) {
            selects.set(0);
            List<AgentRecord> found = em.findMultiple(AgentRecord.class, List.of(1L, 2L, 3L, 4L, 5L, 999L));
            assertEquals(1, selects.get());
            assertEquals(6, found.size());
            assertEquals("one", found.get(0).name);
            assertEquals("four", found.get(3).name);
            assertEquals("five", found.get(4).name);
            assertNull(found.get(5));
            assertSame(found.get(0), em.find(AgentRecord.class, 1L));
        } finally {
            unlisten();
        }
    }

    @Test
    public void everyCachedIdSkipsTheDatabase() {
        persistSimple(11, "cached");
        AtomicInteger selects = listen();
        try (EntityManager em = emf.createEntityManager()) {
            AgentRecord first = em.find(AgentRecord.class, 11L);
            selects.set(0);
            List<AgentRecord> found = em.findMultiple(AgentRecord.class, List.of(11L, 11L));
            assertEquals(0, selects.get());
            assertSame(first, found.get(0));
            assertSame(first, found.get(1));
        } finally {
            unlisten();
        }
    }

    @Test
    public void noCachedIdsUseOneSelect() {
        persistSimple(21, "a");
        persistSimple(22, "b");
        persistSimple(23, "c");
        emf.getCache().evictAll();
        AtomicInteger selects = listen();
        try (EntityManager em = emf.createEntityManager()) {
            selects.set(0);
            List<AgentRecord> found = em.findMultiple(AgentRecord.class, List.of(21L, 22L, 23L, 22L));
            assertEquals(1, selects.get());
            assertEquals("b", found.get(1).name);
            assertSame(found.get(1), found.get(3));
        } finally {
            unlisten();
        }
    }

    @Test
    public void inClauseLimitUsesSeveralSelects() {
        for (int id = 1; id <= 5; id++) {
            persistBatch(id);
        }
        emf.getCache().evictAll();
        ServerSession server = emf.unwrap(ServerSession.class);
        DatabasePlatform platform = server.getPlatform();
        DatabasePlatform limited = limited(platform);
        if (limited == null) {
            return;
        }
        server.getLogin().setPlatform(limited);
        usePlatform(server, limited);
        AtomicInteger selects = listen();
        try (EntityManager em = emf.createEntityManager()) {
            UnitOfWorkImpl unitOfWork = em.unwrap(UnitOfWorkImpl.class);
            usePlatform(unitOfWork, limited);
            usePlatform((AbstractSession) unitOfWork.getParent(), limited);
            selects.set(0);
            List<BatchItem> found = em.findMultiple(BatchItem.class, List.of(1, 2, 3, 4, 5));
            assertEquals(5, found.size());
            int seen = unitOfWork.getPlatform().getINClauseLimit();
            assertTrue("limit=" + seen + " selects=" + selects.get(), selects.get() > 1);
            assertTrue(selects.get() < 5);
        } finally {
            server.getLogin().setPlatform(platform);
            usePlatform(server, platform);
            unlisten();
        }
    }

    @Test
    public void bindLimitUsesSeveralSelects() {
        for (int id = 11; id <= 15; id++) {
            persistBatch(id);
        }
        emf.getCache().evictAll();
        ServerSession server = emf.unwrap(ServerSession.class);
        DatabasePlatform platform = server.getPlatform();
        DatabasePlatform limited = limitedBinds(platform);
        if (limited == null) {
            return;
        }
        server.getLogin().setPlatform(limited);
        usePlatform(server, limited);
        AtomicInteger selects = listen();
        List<Integer> binds = new java.util.ArrayList<>();
        SessionEventAdapter bindListener = new SessionEventAdapter() {
            @Override
            public void preExecuteCall(SessionEvent event) {
                org.eclipse.persistence.internal.databaseaccess.DatabaseCall call =
                        (org.eclipse.persistence.internal.databaseaccess.DatabaseCall) event.getCall();
                String sql = call.getSQLString();
                int questions = 0;
                if (sql != null) {
                    for (int index = 0; index < sql.length(); index++) {
                        if (sql.charAt(index) == '?') {
                            questions++;
                        }
                    }
                }
                binds.add(questions);
            }
        };
        server.getEventManager().addListener(bindListener);
        try (EntityManager em = emf.createEntityManager()) {
            UnitOfWorkImpl unitOfWork = em.unwrap(UnitOfWorkImpl.class);
            usePlatform(unitOfWork, limited);
            usePlatform((AbstractSession) unitOfWork.getParent(), limited);
            selects.set(0);
            List<BatchItem> found = em.findMultiple(BatchItem.class, List.of(11, 12, 13, 14, 15));
            assertEquals(5, found.size());
            assertTrue("selects=" + selects.get() + " binds=" + binds, selects.get() > 1);
            assertTrue(selects.get() < 5);
            for (Integer count : binds) {
                assertTrue("statement bind count " + count, count <= 2);
            }
        } finally {
            server.getEventManager().removeListener(bindListener);
            server.getLogin().setPlatform(platform);
            usePlatform(server, platform);
            unlisten();
        }
    }

    @Test
    public void graphOnACachedIdKeepsTheManagedInstance() {
        persistSimple(71, "loaded");
        AtomicInteger selects = listen();
        try (EntityManager em = emf.createEntityManager()) {
            AgentRecord cached = em.find(AgentRecord.class, 71L);
            EntityGraph<AgentRecord> graph = em.createEntityGraph(AgentRecord.class);
            graph.addAttributeNodes("name");
            selects.set(0);
            AgentRecord again = em.findMultiple(graph, List.of(71L)).get(0);
            assertSame(cached, again);
            assertEquals("loaded", again.name);
            assertEquals(0, selects.get());
        } finally {
            unlisten();
        }
    }

    @Test
    public void bypassReadsCachedIds() {
        persistSimple(31, "kept");
        AtomicInteger selects = listen();
        try (EntityManager em = emf.createEntityManager()) {
            em.find(AgentRecord.class, 31L);
            selects.set(0);
            List<AgentRecord> found = em.findMultiple(AgentRecord.class, List.of(31L), CacheRetrieveMode.BYPASS);
            assertEquals("kept", found.get(0).name);
            assertEquals(1, selects.get());
        } finally {
            unlisten();
        }
    }

    @Test
    public void getMultipleRejectsAnAbsentId() {
        persistSimple(41, "present");
        try (EntityManager em = emf.createEntityManager()) {
            assertThrows(EntityNotFoundException.class, () -> em.getMultiple(AgentRecord.class, List.of(41L, 404L)));
        }
    }

    @Test
    public void warmSharedCacheInNewManager() {
        persistSimple(81, "shared");
        try (EntityManager warm = emf.createEntityManager()) {
            assertEquals("shared", warm.find(AgentRecord.class, 81L).name);
        }
        assertTrue(emf.getCache().contains(AgentRecord.class, 81L));
        AtomicInteger selects = listen();
        try (EntityManager em = emf.createEntityManager()) {
            selects.set(0);
            List<AgentRecord> found = em.findMultiple(AgentRecord.class, List.of(81L));
            assertEquals(0, selects.get());
            assertEquals("shared", found.get(0).name);
        } finally {
            unlisten();
        }
    }

    @Test
    public void cachedSiblingIsNotASubclassHit() {
        persistSimple(82, "parent");
        try (EntityManager em = emf.createEntityManager()) {
            AgentRecord cached = em.find(AgentRecord.class, 82L);
            assertNull(em.findMultiple(AgentSpecialRecord.class, List.of(82L)).get(0));
            assertSame(cached, em.find(AgentRecord.class, 82L));
        }
    }

    @Test
    public void bindsIncludeTenant() {
        List<Integer> binds = cappedReads(2100, 0, TenantItem.class, IntStream.rangeClosed(1, 2100).boxed().toList(), true);
        if (binds == null) {
            return;
        }
        assertTrue("calls=" + binds.size(), binds.size() > 1 && binds.size() < 2100);
        int max = 0;
        for (Integer count : binds) {
            max = Math.max(max, count);
            assertTrue("markers " + count, count <= 2100);
        }
        assertTrue(max > 1);
    }

    @Test
    public void reservedParameterCountCapsPlainReads() {
        List<Integer> binds = cappedReads(2100, 2, BatchItem.class, IntStream.rangeClosed(1, 2500).boxed().toList(), false);
        if (binds == null) {
            return;
        }
        assertTrue("calls=" + binds.size(), binds.size() > 1 && binds.size() < 2500);
        for (Integer count : binds) {
            assertTrue("markers " + count, count <= 2098);
        }
    }

    @Test
    public void reservedParameterCountCountsTheExtraPredicate() {
        List<Integer> binds = cappedReads(2100, 2, TenantItem.class, IntStream.rangeClosed(1, 2500).boxed().toList(), true);
        if (binds == null) {
            return;
        }
        assertTrue("calls=" + binds.size(), binds.size() > 1 && binds.size() < 2500);
        int max = 0;
        for (Integer count : binds) {
            max = Math.max(max, count);
            assertTrue("markers " + count, count <= 2098);
        }
        assertEquals(2098, max);
    }

    @Test
    public void nullIdFailsBeforeASelect() {
        persistSimple(51, "present");
        AtomicInteger selects = listen();
        try (EntityManager em = emf.createEntityManager()) {
            selects.set(0);
            assertThrows(IllegalArgumentException.class, () -> em.findMultiple(AgentRecord.class, java.util.Arrays.asList(51L, null)));
            assertEquals(0, selects.get());
        } finally {
            unlisten();
        }
    }

    @Test
    public void graphCompositeAndSubclassMatchFind() {
        persistSimple(61, "root");
        try (EntityManager em = emf.createEntityManager()) {
            em.getTransaction().begin();
            em.persist(new AgentSpecialRecord(62, "child", "narrow"));
            AgentCompositeKey key = new AgentCompositeKey(7, "row");
            em.persist(new AgentCompositeRecord(key, "composite"));
            em.getTransaction().commit();
        }
        emf.getCache().evictAll();
        AtomicInteger selects = listen();
        try (EntityManager em = emf.createEntityManager()) {
            EntityGraph<AgentRecord> graph = em.createEntityGraph(AgentRecord.class);
            graph.addAttributeNodes("name");
            selects.set(0);
            AgentRecord child = em.findMultiple(graph, List.of(62L)).get(0);
            assertEquals(1, selects.get());
            assertTrue(child instanceof AgentSpecialRecord);
            assertEquals("narrow", ((AgentSpecialRecord) child).specialty);
            selects.set(0);
            var composite = em.findMultiple(AgentCompositeRecord.class,
                    List.of(new AgentCompositeKey(7, "row"), new AgentCompositeKey(7, "missing")));
            // The second key could denote the first row under the column collation.
            assertEquals(2, selects.get());
            assertEquals("composite", composite.get(0).label);
            assertNull(composite.get(1));
            em.clear();
            emf.getCache().evictAll();
            selects.set(0);
            var differentNumber = em.findMultiple(AgentCompositeRecord.class,
                    List.of(new AgentCompositeKey(7, "row"), new AgentCompositeKey(8, "missing")));
            assertEquals(1, selects.get());
            assertEquals("composite", differentNumber.get(0).label);
            assertNull(differentNumber.get(1));
            assertNull(em.findMultiple(AgentCompositeRecord.class, List.of(new AgentCompositeKey(7, "missing"))).get(0));
        } finally {
            unlisten();
        }
        try (EntityAgent agent = emf.createEntityAgent()) {
            emf.getCache().evict(AgentRecord.class, 61L);
            AtomicInteger agentSelects = listen();
            agentSelects.set(0);
            assertEquals("root", agent.findMultiple(AgentRecord.class, List.of(61L, 61L)).get(0).name);
            // The repeated id is read again from the row. That is one extra find, not one statement per id.
            assertTrue(agentSelects.get() > 1 && agentSelects.get() < 8);
            unlisten();
        }
    }

    private void persistSimple(long id, String name) {
        try (EntityManager em = emf.createEntityManager()) {
            em.getTransaction().begin();
            em.persist(new AgentRecord(id, name));
            em.getTransaction().commit();
        }
    }

    private void persistBatch(int id) {
        try (EntityManager em = emf.createEntityManager()) {
            em.getTransaction().begin();
            em.persist(new BatchItem(id, "item-" + id));
            em.getTransaction().commit();
        }
    }

    private void evict(long id) {
        emf.getCache().evict(AgentRecord.class, id);
    }

    private SessionEventAdapter listener;
    private AtomicInteger selects;

    private AtomicInteger listen() {
        selects = new AtomicInteger();
        listener = new SessionEventAdapter() {
            @Override
            public void preExecuteCall(SessionEvent event) {
                selects.incrementAndGet();
            }
        };
        emf.unwrap(ServerSession.class).getEventManager().addListener(listener);
        return selects;
    }

    private void unlisten() {
        if (listener != null) {
            emf.unwrap(ServerSession.class).getEventManager().removeListener(listener);
            listener = null;
        }
    }

    /** Sessions keep the platform they first read. The login change alone is not enough. */
    private static void usePlatform(AbstractSession session, DatabasePlatform platform) {
        try {
            Field field = AbstractSession.class.getDeclaredField("platform");
            field.setAccessible(true);
            field.set(session, platform);
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException(failure);
        }
    }

    private static DatabasePlatform limited(DatabasePlatform platform) {
        if (platform instanceof DerbyPlatform) {
            return new DerbyPlatform() {
                @Override
                public int getINClauseLimit() {
                    return 2;
                }
            };
        }
        if (platform instanceof H2Platform) {
            return new H2Platform() {
                @Override
                public int getINClauseLimit() {
                    return 2;
                }
            };
        }
        return null;
    }

    private <T> List<Integer> cappedReads(int max, int reserved, Class<T> type, List<Integer> ids, boolean tenant) {
        emf.getCache().evictAll();
        ServerSession server = emf.unwrap(ServerSession.class);
        DatabasePlatform platform = server.getPlatform();
        DatabasePlatform limited = capped(platform, max, reserved);
        if (limited == null) {
            return null;
        }
        server.getLogin().setPlatform(limited);
        usePlatform(server, limited);
        if (tenant) {
            server.setProperty("tenant", "acme");
        }
        List<Integer> binds = new ArrayList<>();
        SessionEventAdapter bindListener = new SessionEventAdapter() {
            @Override
            public void preExecuteCall(SessionEvent event) {
                DatabaseCall call = (DatabaseCall) event.getCall();
                binds.add(questionCount(call.getSQLString()));
            }
        };
        server.getEventManager().addListener(bindListener);
        try (EntityManager em = emf.createEntityManager()) {
            UnitOfWorkImpl unitOfWork = em.unwrap(UnitOfWorkImpl.class);
            usePlatform(unitOfWork, limited);
            usePlatform((AbstractSession) unitOfWork.getParent(), limited);
            if (tenant) {
                unitOfWork.setProperty("tenant", "acme");
                unitOfWork.getParent().setProperty("tenant", "acme");
            }
            assertEquals(ids.size(), em.findMultiple(type, ids).size());
            return new ArrayList<>(binds);
        } finally {
            server.getEventManager().removeListener(bindListener);
            server.getLogin().setPlatform(platform);
            usePlatform(server, platform);
            if (tenant) {
                server.removeProperty("tenant");
            }
        }
    }

    private static int questionCount(String sql) {
        int questions = 0;
        if (sql != null) {
            for (int index = 0; index < sql.length(); index++) {
                if (sql.charAt(index) == '?') {
                    questions++;
                }
            }
        }
        return questions;
    }

    private static DatabasePlatform capped(DatabasePlatform platform, int max, int reserved) {
        if (platform instanceof DerbyPlatform) {
            return new DerbyPlatform() {
                @Override
                public int getMaxParameterCount() {
                    return max;
                }

                @Override
                public int getReservedParameterCount() {
                    return reserved;
                }
            };
        }
        if (platform instanceof H2Platform) {
            return new H2Platform() {
                @Override
                public int getMaxParameterCount() {
                    return max;
                }

                @Override
                public int getReservedParameterCount() {
                    return reserved;
                }
            };
        }
        return null;
    }

    private static DatabasePlatform limitedBinds(DatabasePlatform platform) {
        if (platform instanceof DerbyPlatform) {
            return new DerbyPlatform() {
                @Override
                public int getMaxParameterCount() {
                    return 2;
                }
            };
        }
        if (platform instanceof H2Platform) {
            return new H2Platform() {
                @Override
                public int getMaxParameterCount() {
                    return 2;
                }
            };
        }
        return null;
    }

    @jakarta.persistence.Entity(name = "FindMultipleBatchItem")
    @jakarta.persistence.Table(name = "FIND_MULTIPLE_ITEM")
    public static class BatchItem {
        @Id
        public int id;
        public String label;

        public BatchItem() {
        }

        BatchItem(int id, String label) {
            this.id = id;
            this.label = label;
        }
    }

    @jakarta.persistence.Entity(name = "FindMultipleTenantItem")
    @jakarta.persistence.Table(name = "FIND_MULTIPLE_TENANT")
    @AdditionalCriteria("this.tenant = :tenant")
    public static class TenantItem {
        @Id
        public int id;
        public String tenant;
    }
}
