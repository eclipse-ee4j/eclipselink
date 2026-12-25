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
//       - initial API and implementation (issues 3166 and 3250), developed with assistance from Claude Code
//         (Anthropic), per the Eclipse Foundation generative AI policy.
package org.eclipse.persistence.jpa.test.cache;

import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;

import org.eclipse.persistence.config.QueryHints;
import org.eclipse.persistence.internal.identitymaps.IdentityMap;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.jpa.JpaHelper;
import org.eclipse.persistence.jpa.test.cache.model.LruRingNode;
import org.eclipse.persistence.jpa.test.cache.model.RingNode;
import org.junit.After;
import org.junit.Assert;
import org.junit.Test;

/**
 * Reading an eager ring or chain into a size-limited cache ({@code CacheType.CACHE}) that it fills. Eviction
 * must not remove a node that the read still needs, or the reference back to it misses the cache and the ring
 * is read again until the stack overflows. Another thread building an unrelated node at the same time keeps
 * that node's entry in use; the entry does not count towards the size, so no node of the ring is evicted in its
 * place (issue 3166 review). Subclasses run these checks with and without weaving of the eager reference.
 */
public abstract class CacheTypeCacheRingChecks {
    protected static final int SIZE = LruRingNode.CACHE_SIZE;
    private static final long UNRELATED = 99;
    private static final long OTHER = 98;

    protected abstract EntityManagerFactory emf();

    protected abstract Class<? extends RingNode> nodeClass();

    protected abstract String table();

    @After
    public void cleanup() {
        LruRingNode.BUILDING_SLOW.remove();
        String entity = nodeClass().getSimpleName();
        try (EntityManager em = emf().createEntityManager()) {
            em.getTransaction().begin();
            em.createQuery("UPDATE " + entity + " n SET n.next = NULL").executeUpdate();
            em.createQuery("DELETE FROM " + entity + " n").executeUpdate();
            em.getTransaction().commit();
        }
        emf().getCache().evictAll();
    }

    // The regression of the first fix for 3166: the ring fits, but an unrelated entry is in use.
    @Test
    public void fullRingWithConcurrentLoad() throws Exception {
        check(SIZE, true, true);
    }

    @Test
    public void fullRingWithoutConcurrentLoad() throws Exception {
        check(SIZE, true, false);
    }

    @Test
    public void smallerRingWithConcurrentLoad() throws Exception {
        check(SIZE - 1, true, true);
    }

    @Test
    public void chainWithConcurrentLoad() throws Exception {
        check(SIZE, false, true);
    }

    // A refresh builds the ring again over the cached nodes.
    @Test
    public void refreshOfAFullRing() throws Exception {
        populate(SIZE, true);
        try (EntityManager em = emf().createEntityManager()) {
            RingNode first = em.find(nodeClass(), 1L, Map.of(QueryHints.REFRESH, "true"));
            assertRing(first, SIZE, true);
        }
        assertShrinksBack();
    }

    protected void check(int length, boolean ring, boolean concurrent) throws Exception {
        populate(length, ring);
        if (!concurrent) {
            readGraph(length, ring);
        } else {
            CountDownLatch started = new CountDownLatch(1);
            ExecutorService executor = Executors.newSingleThreadExecutor(runnable -> {
                Thread thread = new Thread(runnable, getClass().getSimpleName());
                thread.setDaemon(true);
                return thread;
            });
            try {
                Future<Long> other = executor.submit(() -> {
                    LruRingNode.BUILDING_SLOW.set(started);
                    try (EntityManager em = emf().createEntityManager()) {
                        return em.find(nodeClass(), UNRELATED, Map.of(QueryHints.READ_ONLY, "true")).getId();
                    } finally {
                        LruRingNode.BUILDING_SLOW.remove();
                    }
                });
                Assert.assertTrue("the unrelated read did not start", started.await(30, TimeUnit.SECONDS));
                readGraph(length, ring);
                Assert.assertEquals(UNRELATED, other.get(30, TimeUnit.SECONDS).longValue());
            } finally {
                executor.shutdownNow();
            }
        }
        assertShrinksBack();
        cleanup();
    }

    private void readGraph(int length, boolean ring) {
        try (EntityManager em = emf().createEntityManager()) {
            assertRing(em.find(nodeClass(), 1L), length, ring);
        }
    }

    private static void assertRing(RingNode first, int length, boolean ring) {
        RingNode current = first;
        for (long id = 1; id <= length; id++) {
            Assert.assertNotNull("node " + id, current);
            Assert.assertEquals(id, current.getId());
            current = current.nextNode();
        }
        if (ring) {
            Assert.assertSame("the ring closes on the first instance", first, current);
        } else {
            Assert.assertNull(current);
        }
    }

    // Once nothing is in use, the next insert trims the cache back to its size.
    private void assertShrinksBack() {
        emf().getCache().evict(nodeClass(), OTHER);
        try (EntityManager em = emf().createEntityManager()) {
            Assert.assertNotNull(em.find(nodeClass(), OTHER));
        }
        IdentityMap map = ((AbstractSession) JpaHelper.getServerSession(emf())).getIdentityMapAccessorInstance()
                .getIdentityMap(nodeClass());
        Assert.assertTrue("the cache holds " + map.getSize() + " entries", map.getSize() <= SIZE);
    }

    // Nodes 1 to length, each referring to the next, the last to the first if a ring; and two unrelated nodes.
    private void populate(int length, boolean ring) {
        try (EntityManager em = emf().createEntityManager()) {
            em.getTransaction().begin();
            for (long id = 1; id <= length; id++) {
                insert(em, id, "member");
            }
            insert(em, UNRELATED, LruRingNode.SLOW);
            insert(em, OTHER, "other");
            for (long id = 1; id <= length; id++) {
                long next = id < length ? id + 1 : (ring ? 1 : 0);
                if (next != 0) {
                    em.createNativeQuery("UPDATE " + table() + " SET NEXT_ID = ? WHERE ID = ?")
                            .setParameter(1, next).setParameter(2, id).executeUpdate();
                }
            }
            em.getTransaction().commit();
        }
        emf().getCache().evictAll();
    }

    private void insert(EntityManager em, long id, String name) {
        em.createNativeQuery("INSERT INTO " + table() + " (ID, NAME) VALUES (?, ?)")
                .setParameter(1, id).setParameter(2, name).executeUpdate();
    }
}
