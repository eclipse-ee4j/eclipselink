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

// Contributors:
//     12/22/2026-6.0 Doug Clarke
//       - initial API and implementation (issue 3166), developed with assistance from Claude Code (Anthropic), per
//         the Eclipse Foundation generative AI policy.
package org.eclipse.persistence.jpa.test.cache;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;

import org.eclipse.persistence.internal.identitymaps.IdentityMap;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.jpa.JpaCache;
import org.eclipse.persistence.jpa.JpaHelper;
import org.eclipse.persistence.jpa.test.cache.model.LruIsolatedNode;
import org.eclipse.persistence.jpa.test.cache.model.LruNode;
import org.eclipse.persistence.jpa.test.cache.model.LruProtectedNode;
import org.eclipse.persistence.jpa.test.cache.model.LruSharedNode;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.jpa.test.framework.Property;
import org.junit.Assert;
import org.junit.Test;
import org.junit.runner.RunWith;

/**
 * Issue 3166: threads reading, refreshing, updating and evicting entities of a size-limited cache
 * ({@code CacheType.CACHE}) must not hang. Each node refers eagerly to the previous one, in chains of
 * four, so a read builds and locks several objects while other threads insert and evict entries.
 * The cache holds 10 of the 60 nodes, so most reads miss the cache. On master the shared and
 * protected variants hang within seconds.
 */
@RunWith(EmfRunner.class)
public class TestCacheTypeCacheEviction {
    @Emf(createTables = DDLGen.DROP_CREATE, classes = { LruSharedNode.class, LruProtectedNode.class, LruIsolatedNode.class },
            properties = { @Property(name = "eclipselink.connection-pool.default.max", value = "16") })
    private EntityManagerFactory emf;

    private static final int NODES = 60;
    private static final int CHAIN = 4;
    private static final int THREADS = 8;
    private static final int OPERATIONS = 400;
    /** Only guards against a hang; a healthy run takes a few seconds. */
    private static final long HANG_GUARD_SECONDS = 120;

    @Test
    public void sharedCache() throws Exception {
        run(LruSharedNode.class);
    }

    @Test
    public void protectedCache() throws Exception {
        run(LruProtectedNode.class);
    }

    @Test
    public void isolatedCache() throws Exception {
        run(LruIsolatedNode.class);
    }

    private <T extends LruNode> void run(Class<T> type) throws Exception {
        populate(type);
        JpaCache cache = (JpaCache) emf.getCache();
        cache.clear();

        ExecutorService executor = Executors.newFixedThreadPool(THREADS, runnable -> {
            Thread thread = new Thread(runnable, "TestCacheTypeCacheEviction-" + type.getSimpleName());
            thread.setDaemon(true);
            return thread;
        });
        try {
            List<Future<?>> workers = new ArrayList<>();
            for (int t = 0; t < THREADS; t++) {
                long seed = t;
                workers.add(executor.submit(() -> {
                    work(type, cache, new Random(seed));
                    return null;
                }));
            }
            for (Future<?> worker : workers) {
                try {
                    worker.get(HANG_GUARD_SECONDS, TimeUnit.SECONDS);
                } catch (TimeoutException e) {
                    Assert.fail("the threads using " + type.getSimpleName() + " hung:" + System.lineSeparator() + threadDump());
                } catch (ExecutionException e) {
                    throw new AssertionError("a thread using " + type.getSimpleName() + " failed", e.getCause());
                }
            }
        } finally {
            executor.shutdownNow();
        }

        // Nothing is in use any more: every node reads back whole, and the next insert trims the
        // shared cache to its size.
        try (EntityManager em = emf.createEntityManager()) {
            for (long id = 1; id <= NODES; id++) {
                check(id, em.find(type, id));
            }
        }
        if (type != LruIsolatedNode.class) {
            IdentityMap map = ((AbstractSession) JpaHelper.getServerSession(emf)).getIdentityMapAccessorInstance().getIdentityMap(type);
            Assert.assertTrue("the cache holds " + map.getSize() + " entries", map.getSize() <= LruSharedNode.CACHE_SIZE);
        }
    }

    private <T extends LruNode> void work(Class<T> type, JpaCache cache, Random random) {
        for (int i = 0; i < OPERATIONS; i++) {
            long id = 1 + random.nextInt(NODES);
            int operation = random.nextInt(100);
            if (operation < 55) {
                try (EntityManager em = emf.createEntityManager()) {
                    check(id, em.find(type, id));
                }
            } else if (operation < 65) {
                try (EntityManager em = emf.createEntityManager()) {
                    T node = em.find(type, id);
                    em.refresh(node);
                    check(id, node);
                }
            } else if (operation < 75) {
                // Update in a transaction: the commit merges into the shared cache under merge locks.
                long updated = id;
                emf.runInTransaction(em -> {
                    T node = em.find(type, updated);
                    node.setName("node " + updated + " " + random.nextInt(3));
                });
            } else if (operation < 82) {
                try (EntityManager em = emf.createEntityManager()) {
                    List<T> nodes = em.createNamedQuery(type.getSimpleName() + ".byName", type)
                            .setParameter("name", "node " + id + " 0").getResultList();
                    for (T node : nodes) {
                        check(node.getId(), node);
                    }
                }
            } else if (operation < 90) {
                cache.removeObject(type, id);
            } else if (operation < 97) {
                cache.evict(type, id, false);
            } else if (operation < 99) {
                cache.clearQueryCache(type);
            } else {
                cache.clear(type);
            }
        }
    }

    /** Each node is found, and refers to the previous node of its chain. */
    private static void check(long id, LruNode node) {
        Assert.assertNotNull("node " + id + " was not found", node);
        Assert.assertEquals(id, node.getId());
        LruNode previous = node.getPrevious();
        if ((id - 1) % CHAIN == 0) {
            Assert.assertNull("node " + id + " starts a chain", previous);
        } else {
            Assert.assertNotNull("node " + id + " lost its previous node", previous);
            Assert.assertEquals(id - 1, previous.getId());
        }
    }

    private <T extends LruNode> void populate(Class<T> type) throws Exception {
        emf.runInTransaction(em -> {
            em.createQuery("UPDATE " + type.getSimpleName() + " n SET n.previous = NULL").executeUpdate();
            em.createQuery("DELETE FROM " + type.getSimpleName()).executeUpdate();
        });
        emf.runInTransaction(em -> {
            LruNode previous = null;
            for (long id = 1; id <= NODES; id++) {
                LruNode node = newNode(type);
                node.setId(id);
                node.setName("node " + id + " 0");
                node.setPrevious((id - 1) % CHAIN == 0 ? null : previous);
                em.persist(node);
                previous = node;
            }
        });
    }

    private static LruNode newNode(Class<? extends LruNode> type) {
        try {
            return type.getConstructor().newInstance();
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String threadDump() {
        StringBuilder dump = new StringBuilder();
        Thread.getAllStackTraces().forEach((thread, stack) -> {
            if (thread.getName().startsWith("TestCacheTypeCacheEviction")) {
                dump.append(thread.getName()).append(' ').append(thread.getState()).append(System.lineSeparator());
                for (int i = 0; i < Math.min(12, stack.length); i++) {
                    dump.append("    ").append(stack[i]).append(System.lineSeparator());
                }
            }
        });
        return dump.toString();
    }
}
