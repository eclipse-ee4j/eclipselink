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
//     12/23/2026-6.0 Doug Clarke
//       - Review fixes: entries in use do not count, eager weaving, large builds (issue 3166), developed with
//         assistance from Claude Code (Anthropic), per the Eclipse Foundation generative AI policy.
package org.eclipse.persistence.testing.tests.junit.identitymaps;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.eclipse.persistence.internal.helper.ConcurrencyManager;
import org.eclipse.persistence.internal.identitymaps.CacheId;
import org.eclipse.persistence.internal.identitymaps.CacheIdentityMap;
import org.eclipse.persistence.internal.identitymaps.CacheKey;
import org.eclipse.persistence.internal.identitymaps.FullIdentityMap;
import org.eclipse.persistence.internal.identitymaps.HardCacheWeakIdentityMap;
import org.eclipse.persistence.internal.identitymaps.LinkedCacheKey;
import org.eclipse.persistence.internal.identitymaps.SoftCacheWeakIdentityMap;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Issue 3166: a size-limited {@link CacheIdentityMap} must not wait for an entry's lock while it
 * holds the monitor of its LRU list, because every lookup in the map needs that monitor. Each
 * test sets up the lock state by hand, so none of them depends on timing or load.
 */
@Timeout(value = 120, unit = TimeUnit.SECONDS)
public class CacheIdentityMapEvictionTest {
    /** Upper bound for a wait that only guards against a hang. */
    static final long HANG_GUARD_SECONDS = 30;

    /** Threads are daemons, so a test that fails by hanging does not keep the JVM alive. */
    private final ExecutorService executor = Executors.newCachedThreadPool(runnable -> {
        Thread thread = new Thread(runnable, "CacheIdentityMapEvictionTest");
        thread.setDaemon(true);
        return thread;
    });

    /** Read locks taken by the tests' reader threads, released in {@link #releaseReaders()}. */
    private final List<Reader> readers = new ArrayList<>();

    @AfterEach
    public void releaseReaders() throws Exception {
        for (Reader reader : readers) {
            reader.close();
        }
        executor.shutdownNow();
    }

    /**
     * The entry to evict is being read by another thread. The insert used to wait for that reader
     * under the list monitor, so the reader could never look up the next object it needed.
     */
    @Test
    public void evictionSkipsAnEntryThatAnotherThreadReads() throws Exception {
        TestCacheIdentityMap map = new TestCacheIdentityMap(2);
        CacheKey a = map.put(id(1), "a", null, 0);
        map.put(id(2), "b", null, 0);
        Reader reader = read(a);

        call(() -> map.put(id(3), "c", null, 0));
        // The reader can still use the map.
        assertNotNull(reader.call(() -> map.getCacheKey(id(3), false)));

        assertTrue(map.getCacheKeys().containsKey(id(1)), "an entry that is being read must not be evicted");
        assertTrue(map.getCacheKeys().containsKey(id(2)), "and no newer entry is evicted in its place");
        assertTrue(map.getCacheKeys().containsKey(id(3)));
        assertEquals(3, map.getSize());
        assertListMatchesMap(map);

        // Once the entry is free, the next insert evicts the least recently used entries first.
        reader.close();
        call(() -> map.put(id(4), "d", null, 0));
        assertEquals(Set.of(id(3), id(4)), map.getCacheKeys().keySet());
        assertListMatchesMap(map);
    }

    /** The entry to evict is locked by another thread, for example while it builds the object. */
    @Test
    public void evictionSkipsAnEntryThatAnotherThreadLocks() throws Exception {
        TestCacheIdentityMap map = new TestCacheIdentityMap(2);
        CacheKey a = map.put(id(1), "a", null, 0);
        map.put(id(2), "b", null, 0);
        Reader owner = lock(a);

        call(() -> map.put(id(3), "c", null, 0));
        assertNotNull(owner.call(() -> map.getCacheKey(id(3), false)));

        assertEquals(Set.of(id(1), id(2), id(3)), map.getCacheKeys().keySet(),
                "the locked entry stays, and no newer entry is evicted in its place");
        assertListMatchesMap(map);
    }

    /**
     * A thread that reads the least recently used entry and then caches another object used to
     * wait for its own read lock.
     */
    @Test
    public void evictionSkipsAnEntryThatTheSameThreadReads() throws Exception {
        TestCacheIdentityMap map = new TestCacheIdentityMap(2);
        CacheKey a = map.put(id(1), "a", null, 0);
        map.put(id(2), "b", null, 0);

        call(() -> {
            a.acquireReadLock();
            try {
                return map.put(id(3), "c", null, 0);
            } finally {
                a.releaseReadLock();
            }
        });

        assertEquals(Set.of(id(1), id(2), id(3)), map.getCacheKeys().keySet());
        assertListMatchesMap(map);
    }

    /**
     * When every older entry is in use the cache grows beyond its size for a while, keeps the new
     * entry, and shrinks back on the next insert once the entries are free.
     */
    @Test
    public void cacheShrinksBackOnceEntriesAreFree() throws Exception {
        TestCacheIdentityMap map = new TestCacheIdentityMap(1);
        CacheKey a = map.put(id(1), "a", null, 0);
        Reader reader = read(a);

        call(() -> map.put(id(2), "b", null, 0));
        assertEquals(2, map.getSize(), "the entry in use and the new entry stay");
        assertTrue(map.getCacheKeys().containsKey(id(1)));
        assertTrue(map.getCacheKeys().containsKey(id(2)), "the new entry is never the one evicted");
        assertListMatchesMap(map);

        reader.close();
        call(() -> map.put(id(3), "c", null, 0));
        assertEquals(1, map.getSize());
        assertTrue(map.getCacheKeys().containsKey(id(3)));
        assertListMatchesMap(map);
    }

    /** An entry locked by the inserting thread itself is evicted as before: that never waits. */
    @Test
    public void evictionRemovesAnEntryThatTheSameThreadLocks() throws Exception {
        TestCacheIdentityMap map = new TestCacheIdentityMap(1);
        CacheKey a = map.put(id(1), "a", null, 0);

        call(() -> {
            a.acquire();
            try {
                return map.put(id(2), "b", null, 0);
            } finally {
                a.release();
            }
        });

        assertFalse(map.getCacheKeys().containsKey(id(1)));
        assertEquals(CacheKey.CACHE_KEY_INVALID, a.getInvalidationState());
        assertNull(a.getOwningMap());
        assertEquals(1, map.getSize());
        assertListMatchesMap(map);
    }

    /**
     * Lowering the size evicts the least recently used free entries and keeps the ones in use, which
     * do not count towards the size.
     */
    @Test
    public void updateMaxSizeSkipsEntriesInUse() throws Exception {
        TestCacheIdentityMap map = new TestCacheIdentityMap(4);
        CacheKey a = map.put(id(1), "a", null, 0);
        map.put(id(2), "b", null, 0);
        map.put(id(3), "c", null, 0);
        map.put(id(4), "d", null, 0);
        Reader reader = read(a);

        call(() -> {
            map.updateMaxSize(1);
            return null;
        });

        assertEquals(Set.of(id(1), id(4)), map.getCacheKeys().keySet(), "the entry in use and the newest free one");
        assertListMatchesMap(map);
    }

    /**
     * Removing an entry that another thread reads still waits for the reader, but no longer under
     * the list monitor, so the reader and everyone else can keep using the map.
     */
    @Test
    public void removeWaitsForAReaderWithoutBlockingTheMap() throws Exception {
        TestCacheIdentityMap map = new TestCacheIdentityMap(10);
        CacheKey a = map.put(id(1), "a", null, 0);
        map.put(id(2), "b", null, 0);
        Reader reader = read(a);

        Thread[] remover = new Thread[1];
        Future<Object> removal = executor.submit(() -> {
            remover[0] = Thread.currentThread();
            return map.remove(a);
        });
        awaitWaitingInAcquire(remover, removal);

        assertNotNull(reader.call(() -> map.getCacheKey(id(2), false)));
        call(() -> map.put(id(3), "c", null, 0));
        assertFalse(removal.isDone(), "the removal waits for the reader");

        reader.close();
        assertEquals("a", removal.get(HANG_GUARD_SECONDS, TimeUnit.SECONDS));
        assertFalse(map.getCacheKeys().containsKey(id(1)));
        assertEquals(CacheKey.CACHE_KEY_INVALID, a.getInvalidationState());
        assertListMatchesMap(map);
    }

    /**
     * A lookup that finds an entry just before another thread removes it must not link the removed
     * entry back into the list; it would stay there without being in the map.
     */
    @Test
    public void lookupDoesNotLinkARemovedEntryBack() {
        TestCacheIdentityMap map = new TestCacheIdentityMap(10);
        CacheKey a = map.put(id(1), "a", null, 0);
        map.put(id(2), "b", null, 0);

        // Remove the entry between the lookup in the map and the update of the list.
        map.afterLookup(id(1), () -> map.remove(a));
        assertSame(a, map.getCacheKey(id(1), false));

        assertFalse(map.getCacheKeys().containsKey(id(1)));
        assertListMatchesMap(map);
    }

    /** A deferred lock that another thread holds while it builds the object is in use too. */
    @Test
    public void evictionSkipsAnEntryWithAnotherThreadsDeferredLock() throws Exception {
        TestCacheIdentityMap map = new TestCacheIdentityMap(2);
        CacheKey a = map.put(id(1), "a", null, 0);
        map.put(id(2), "b", null, 0);
        Reader builder = hold(a, Hold.DEFERRED);
        assertSame(builder.thread(), a.getActiveThread(), "the deferred lock was acquired");

        call(() -> map.put(id(3), "c", null, 0));
        assertNotNull(builder.call(() -> map.getCacheKey(id(3), false)));

        assertEquals(Set.of(id(1), id(2), id(3)), map.getCacheKeys().keySet());
        assertListMatchesMap(map);
    }

    /**
     * A deferred lock held by the inserting thread is an object build in progress: the entry is
     * not evicted, or a reference back to it would miss and build the object again (issue 3250).
     * Once the build releases it, the next insert evicts it.
     */
    @Test
    public void evictionSkipsAnEntryWithTheSameThreadsDeferredLock() throws Exception {
        TestCacheIdentityMap map = new TestCacheIdentityMap(1);
        CacheKey a = map.put(id(1), "a", null, 0);

        call(() -> {
            a.acquireDeferredLock();
            try {
                map.put(id(2), "b", null, 0);
                assertTrue(map.getCacheKeys().containsKey(id(1)), "an entry being built must not be evicted");
                assertSame(a, map.getCacheKey(id(1), false), "a reference back to it finds the same entry");
                return null;
            } finally {
                a.releaseDeferredLock();
            }
        });
        assertEquals(2, map.getSize());
        assertListMatchesMap(map);

        call(() -> map.put(id(3), "c", null, 0));
        assertFalse(map.getCacheKeys().containsKey(id(1)), "the build is complete, so the entry is evicted");
        assertEquals(1, map.getSize());
        assertEquals(0, a.getDepth());
        assertNull(a.getActiveThread());
        assertListMatchesMap(map);
    }

    /**
     * A nested build: the outer object's entry stays locked until the outermost build is done,
     * and so does the inner one, even after the inner build itself has released its depth.
     */
    @Test
    public void evictionSkipsEntriesOfANestedBuild() throws Exception {
        TestCacheIdentityMap map = new TestCacheIdentityMap(2);
        CacheKey a = map.put(id(1), "a", null, 0);
        CacheKey b = map.put(id(2), "b", null, 0);

        call(() -> {
            a.acquireDeferredLock();
            try {
                b.acquireDeferredLock();
                b.releaseDeferredLock(); // inner build done, but its lock is kept until the outer one is done
                map.put(id(3), "c", null, 0);
                map.put(id(4), "d", null, 0);
                assertTrue(map.getCacheKeys().containsKey(id(1)));
                assertTrue(map.getCacheKeys().containsKey(id(2)));
                return null;
            } finally {
                a.releaseDeferredLock();
            }
        });
        assertListMatchesMap(map);
        call(() -> map.put(id(5), "e", null, 0));
        assertEquals(2, map.getSize(), "the map shrinks back once the build is complete");
        assertListMatchesMap(map);
    }

    /**
     * A large build: every node it registers stays locked until the outermost build is done. Each
     * insert walks past a limited number of them, and tells a build lock from other locks without
     * scanning the thread's locks, so the build takes time in proportion to its size (issue 3166
     * review: walking all of them and scanning the locks for each was about cubic).
     */
    @Test
    public void largeBuildStaysFast() throws Exception {
        int nodes = 20000;
        TestCacheIdentityMap map = new TestCacheIdentityMap(10);
        long start = System.nanoTime();
        call(() -> {
            List<CacheKey> building = new ArrayList<>();
            for (int i = 1; i <= nodes; i++) {
                CacheKey key = map.put(id(i), "x", null, 0);
                key.acquireDeferredLock();
                building.add(key);
            }
            assertEquals(nodes, map.getSize(), "nothing being built is evicted");
            for (int i = building.size() - 1; i >= 0; i--) {
                building.get(i).releaseDeferredLock();
            }
            return null;
        });
        long seconds = TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - start);
        assertTrue(seconds < HANG_GUARD_SECONDS, "the build took " + seconds + " s");
        call(() -> map.put(id(nodes + 1), "x", null, 0));
        assertEquals(10, map.getSize(), "the map shrinks back once the build is complete");
        assertListMatchesMap(map);
    }

    /**
     * An insert walks past at most 64 entries in use. Free entries newer than those stay until the
     * entries in use are free again: the cache is larger than its size for longer, and no entry in
     * use is evicted.
     */
    @Test
    public void evictionWalksPastALimitedNumberOfEntriesInUse() throws Exception {
        int limit = 64;
        TestCacheIdentityMap map = new TestCacheIdentityMap(10);
        call(() -> {
            List<CacheKey> building = new ArrayList<>();
            for (int i = 1; i <= limit; i++) {
                CacheKey key = map.put(id(i), "x", null, 0);
                key.acquireDeferredLock();
                building.add(key);
            }
            for (int i = limit + 1; i <= limit + 5; i++) {
                map.put(id(i), "x", null, 0);
            }
            assertEquals(limit + 5, map.getSize(), "the free entries behind the limit are not reached");
            for (CacheKey key : building) {
                assertSame(key, map.getCacheKey(key.getKey(), false), "an entry in use is evicted");
            }
            assertListMatchesMap(map);
            for (int i = building.size() - 1; i >= 0; i--) {
                building.get(i).releaseDeferredLock();
            }
            return null;
        });
        call(() -> map.put(id(limit + 6), "x", null, 0));
        assertEquals(10, map.getSize(), "the map shrinks back once the entries are free");
        assertListMatchesMap(map);
    }

    /**
     * A lock that the inserting thread took with acquire(), as a commit does for each object it
     * merges, is not a build: the entry is evicted, so the map does not grow during a large commit.
     * The same thread may also be building other objects at the time.
     */
    @Test
    public void evictionRemovesAnEntryLockedForCommitDuringABuild() throws Exception {
        TestCacheIdentityMap map = new TestCacheIdentityMap(2);
        CacheKey a = map.put(id(1), "a", null, 0);
        CacheKey b = map.put(id(2), "b", null, 0);

        call(() -> {
            b.acquireDeferredLock();
            a.acquire();
            try {
                map.put(id(3), "c", null, 0);
                return null;
            } finally {
                a.release();
                b.releaseDeferredLock();
            }
        });

        assertFalse(map.getCacheKeys().containsKey(id(1)), "the commit lock does not protect the entry");
        assertTrue(map.getCacheKeys().containsKey(id(2)), "the build lock does");
        assertEquals(2, map.getSize());
        assertListMatchesMap(map);
    }

    /** A size of 0 means no limit: nothing is evicted and the insert does not loop. */
    @Test
    public void sizeZeroEvictsNothing() throws Exception {
        TestCacheIdentityMap map = new TestCacheIdentityMap(0);
        call(() -> {
            for (int i = 1; i <= 50; i++) {
                map.put(id(i), "x", null, 0);
            }
            return null;
        });
        assertEquals(50, map.getSize());
        assertListMatchesMap(map);

        call(() -> {
            map.updateMaxSize(0);
            return null;
        });
        assertEquals(50, map.getSize());
        call(() -> {
            map.updateMaxSize(5);
            return null;
        });
        assertEquals(5, map.getSize());
        for (int i = 46; i <= 50; i++) {
            assertTrue(map.getCacheKeys().containsKey(id(i)), "the most recent entries stay");
        }
        assertListMatchesMap(map);
    }

    /** With a size of 1 every insert evicts, and the cache always keeps the new entry. */
    @Test
    public void sizeOneKeepsTheNewEntry() throws Exception {
        TestCacheIdentityMap map = new TestCacheIdentityMap(1);
        for (int i = 1; i <= 20; i++) {
            CacheKey key = map.put(id(i), "x", null, 0);
            assertEquals(1, map.getSize());
            assertSame(key, map.getCacheKeys().get(id(i)));
            assertListMatchesMap(map);
        }
    }

    /**
     * The cache keys of an isolated map (a client session's own cache) have no real locks: an entry
     * counts as free, so the map stays at its size.
     */
    @Test
    public void isolatedMapStaysAtItsSize() throws Exception {
        TestCacheIdentityMap map = new TestCacheIdentityMap(3, true);
        call(() -> {
            for (int i = 1; i <= 10; i++) {
                map.put(id(i), "x", null, 0);
            }
            return null;
        });
        assertEquals(3, map.getSize());
        assertListMatchesMap(map);
    }

    /**
     * A removal waits for the entry that another thread locks, outside the list monitor; meanwhile
     * an insert can still use the map, and the removal completes once the lock is released.
     */
    @Test
    public void removeAndEvictionOfAnEntryInUse() throws Exception {
        TestCacheIdentityMap map = new TestCacheIdentityMap(3);
        CacheKey a = map.put(id(1), "a", null, 0);
        map.put(id(2), "b", null, 0);
        map.put(id(3), "c", null, 0);
        Reader owner = lock(a);

        Thread[] remover = new Thread[1];
        Future<Object> removal = executor.submit(() -> {
            remover[0] = Thread.currentThread();
            return map.remove(a);
        });
        awaitWaitingInAcquire(remover, removal);

        call(() -> map.put(id(4), "d", null, 0));
        assertEquals(Set.of(id(1), id(2), id(3), id(4)), map.getCacheKeys().keySet(),
                "the eviction skipped the locked entry, which does not count towards the size");
        assertListMatchesMap(map);

        owner.close();
        assertEquals("a", removal.get(HANG_GUARD_SECONDS, TimeUnit.SECONDS));
        assertEquals(Set.of(id(2), id(3), id(4)), map.getCacheKeys().keySet());
        assertListMatchesMap(map);
    }

    /**
     * An entry removed and then cached again under the same id: a late removal or eviction of the
     * old entry must not remove the new one.
     */
    @Test
    public void evictionOfAStaleEntryKeepsItsReplacement() throws Exception {
        TestCacheIdentityMap map = new TestCacheIdentityMap(2);
        CacheKey old = map.put(id(1), "old", null, 0);
        map.put(id(2), "b", null, 0);
        // Leave the old entry in the list only, as a removal does between its two steps.
        map.getCacheKeys().remove(id(1));
        CacheKey replacement = map.put(id(1), "new", null, 0);
        assertNotSame(old, replacement);

        // Two entries are in the map, so this insert evicts one; the stale one is the oldest.
        call(() -> map.put(id(3), "c", null, 0));
        assertSame(replacement, map.getCacheKeys().get(id(1)), "the replacement stays");
        assertNull(old.getOwningMap());
        assertEquals(CacheKey.CACHE_KEY_INVALID, old.getInvalidationState());
        assertListMatchesMap(map);
    }

    /** Removing an entry that was already evicted leaves the entry cached since for the same id. */
    @Test
    public void removeOfAnEvictedEntryKeepsItsReplacement() throws Exception {
        TestCacheIdentityMap map = new TestCacheIdentityMap(1);
        CacheKey old = map.put(id(1), "old", null, 0);
        map.put(id(2), "b", null, 0);
        assertFalse(map.getCacheKeys().containsKey(id(1)), "the old entry was evicted");
        CacheKey replacement = map.put(id(1), "new", null, 0);

        assertEquals("old", call(() -> map.remove(old)));
        assertSame(replacement, map.getCacheKeys().get(id(1)), "the replacement stays");
        assertListMatchesMap(map);
    }

    /**
     * Caching an object again under an id whose entry another thread reads waits for that reader,
     * as before, but not under the list monitor: other threads keep using the map.
     */
    @Test
    public void putOfAnEntryInUseDoesNotBlockTheMap() throws Exception {
        TestCacheIdentityMap map = new TestCacheIdentityMap(10);
        CacheKey a = map.put(id(1), "a", null, 0);
        map.put(id(2), "b", null, 0);
        Reader reader = read(a);

        Thread[] writer = new Thread[1];
        Future<CacheKey> put = executor.submit(() -> {
            writer[0] = Thread.currentThread();
            return map.put(id(1), "a2", null, 0);
        });
        awaitWaitingInAcquire(writer, put);

        assertNotNull(reader.call(() -> map.getCacheKey(id(2), false)));
        call(() -> map.put(id(3), "c", null, 0));

        reader.close();
        assertSame(a, put.get(HANG_GUARD_SECONDS, TimeUnit.SECONDS));
        assertEquals("a2", a.getObject());
        assertListMatchesMap(map);
    }

    /** Two threads removing the same entry both finish, and the entry is gone from both structures. */
    @Test
    public void concurrentRemovalsOfTheSameEntry() throws Exception {
        TestCacheIdentityMap map = new TestCacheIdentityMap(10);
        CacheKey a = map.put(id(1), "a", null, 0);
        map.put(id(2), "b", null, 0);
        Reader owner = lock(a);

        Thread[] first = new Thread[1];
        Thread[] second = new Thread[1];
        Future<Object> one = executor.submit(() -> {
            first[0] = Thread.currentThread();
            return map.remove(a);
        });
        Future<Object> two = executor.submit(() -> {
            second[0] = Thread.currentThread();
            return map.remove(a);
        });
        awaitWaitingInAcquire(first, one);
        awaitWaitingInAcquire(second, two);
        owner.close();

        one.get(HANG_GUARD_SECONDS, TimeUnit.SECONDS);
        two.get(HANG_GUARD_SECONDS, TimeUnit.SECONDS);
        assertFalse(map.getCacheKeys().containsKey(id(1)));
        assertEquals(1, map.getSize());
        assertListMatchesMap(map);
    }

    @Test
    public void removeOfNullReturnsNull() {
        assertNull(new TestCacheIdentityMap(2).remove(null));
    }

    /**
     * The weak caches with a hard or soft sub-cache drop the oldest sub-cache reference without
     * taking the entry's lock, so they never had this hang; this keeps it that way.
     */
    @Test
    public void weakCachesWithASubCacheDoNotWaitForAnEntryInUse() throws Exception {
        for (FullIdentityMap map : List.of(new HardCacheWeakIdentityMap(2, null, null, false),
                new SoftCacheWeakIdentityMap(2, null, null, false))) {
            CacheKey a = map.put(id(1), new Object(), null, 0);
            Reader reader = read(a);
            call(() -> {
                for (int i = 2; i <= 10; i++) {
                    map.put(id(i), new Object(), null, 0);
                }
                return null;
            });
            assertNotNull(reader.call(() -> map.getCacheKey(id(5), false)), map.getClass().getSimpleName());
            reader.close();
        }
    }

    /** Many threads reading, inserting and removing leave the list and the map in step. */
    @Test
    public void concurrentUseKeepsTheListAndTheMapInStep() throws Exception {
        TestCacheIdentityMap map = new TestCacheIdentityMap(20);
        int threads = 8;
        List<Future<Object>> results = new ArrayList<>();
        for (int t = 0; t < threads; t++) {
            int seed = t;
            results.add(executor.submit(() -> {
                java.util.Random random = new java.util.Random(seed);
                for (int i = 0; i < 20_000; i++) {
                    CacheId key = id(1 + random.nextInt(60));
                    switch (random.nextInt(4)) {
                        case 0 -> map.put(key, "x", null, 0);
                        case 1 -> {
                            CacheKey cacheKey = map.getCacheKey(key, false);
                            if (cacheKey != null) {
                                map.remove(cacheKey);
                            }
                        }
                        default -> {
                            CacheKey cacheKey = map.getCacheKey(key, false);
                            if (cacheKey != null && cacheKey.acquireReadLockNoWait()) {
                                try {
                                    map.put(id(61 + random.nextInt(60)), "y", null, 0);
                                } finally {
                                    cacheKey.releaseReadLock();
                                }
                            }
                        }
                    }
                }
                return null;
            }));
        }
        for (Future<Object> result : results) {
            result.get(HANG_GUARD_SECONDS, TimeUnit.SECONDS);
        }
        assertListMatchesMap(map);
        // Nothing is in use any more, so the next insert trims the cache to its size; the removals
        // may have left it smaller than that.
        int before = map.getSize();
        map.put(id(500), "z", null, 0);
        assertEquals(Math.min(20, before + 1), map.getSize());
        assertListMatchesMap(map);
    }

    private static CacheId id(int value) {
        return new CacheId(new Object[] {value});
    }

    private <T> T call(Callable<T> task) throws Exception {
        try {
            return executor.submit(task).get(HANG_GUARD_SECONDS, TimeUnit.SECONDS);
        } catch (TimeoutException e) {
            throw new AssertionError("the call did not finish within " + HANG_GUARD_SECONDS + " s", e);
        }
    }

    /** Takes a read lock on the key in a thread of its own and keeps it until closed. */
    private Reader read(CacheKey key) throws Exception {
        return hold(key, Hold.READ);
    }

    /** Takes the lock on the key in a thread of its own and keeps it until closed. */
    private Reader lock(CacheKey key) throws Exception {
        return hold(key, Hold.LOCK);
    }

    private Reader hold(CacheKey key, Hold hold) throws Exception {
        Reader reader = new Reader(key, hold);
        readers.add(reader);
        return reader;
    }

    /** How a {@link Reader} holds its key. */
    enum Hold {
        READ, LOCK, DEFERRED;

        void acquire(CacheKey key) {
            switch (this) {
                case READ -> key.acquireReadLock();
                case LOCK -> key.acquire();
                case DEFERRED -> key.acquireDeferredLock();
            }
        }

        void release(CacheKey key) {
            switch (this) {
                case READ -> key.releaseReadLock();
                case LOCK -> key.release();
                case DEFERRED -> key.releaseDeferredLock();
            }
        }
    }

    /** Waits until the thread is inside {@link ConcurrencyManager#acquire(boolean)}, waiting for the lock. */
    private static void awaitWaitingInAcquire(Thread[] thread, Future<?> task) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(HANG_GUARD_SECONDS);
        while (System.nanoTime() < deadline) {
            assertFalse(task.isDone(), "the removal should wait for the reader");
            Thread waiting = thread[0];
            // The state alone is not enough: with a wait time of 0 the thread spins in acquire.
            if (waiting != null) {
                for (StackTraceElement frame : waiting.getStackTrace()) {
                    if (frame.getClassName().equals(ConcurrencyManager.class.getName()) && frame.getMethodName().equals("acquire")) {
                        return;
                    }
                }
            }
            Thread.sleep(1);
        }
        fail("the removal never waited for the reader");
    }

    /** Checks that the LRU list holds exactly the entries of the map. */
    private static void assertListMatchesMap(TestCacheIdentityMap map) {
        Set<CacheKey> linked = new HashSet<>();
        LinkedCacheKey previous = map.first();
        for (LinkedCacheKey key = previous.getNext(); key != map.last(); key = key.getNext()) {
            assertNotNull(key, "the list is broken");
            assertSame(previous, key.getPrevious(), "the list is broken");
            assertTrue(linked.add(key), "the list has a cycle");
            assertSame(key, map.getCacheKeys().get(key.getKey()), "the list holds an entry that is not in the map: " + key.getKey());
            assertTrue(linked.size() <= map.getCacheKeys().size() + 1, "the list is longer than the map");
            previous = key;
        }
        assertSame(previous, map.last().getPrevious(), "the list is broken");
        assertEquals(map.getCacheKeys().size(), linked.size(), "the map holds entries that are not in the list");
    }

    /** Holds a read lock, the lock or a deferred lock on a key in its own thread; runs calls in that thread. */
    private final class Reader implements AutoCloseable {
        private final ExecutorService thread = Executors.newSingleThreadExecutor(runnable -> {
            Thread t = new Thread(runnable, "CacheIdentityMapEvictionTest-reader");
            t.setDaemon(true);
            return t;
        });
        private final CacheKey key;
        private final Hold hold;
        private boolean closed;

        Reader(CacheKey key, Hold hold) throws Exception {
            this.key = key;
            this.hold = hold;
            call(() -> {
                hold.acquire(key);
                return null;
            });
        }

        Thread thread() throws Exception {
            return call(Thread::currentThread);
        }

        <T> T call(Callable<T> task) throws Exception {
            try {
                return thread.submit(task).get(HANG_GUARD_SECONDS, TimeUnit.SECONDS);
            } catch (TimeoutException e) {
                throw new AssertionError("the thread holding the lock could not use the map", e);
            }
        }

        @Override
        public void close() throws Exception {
            if (!closed) {
                closed = true;
                try {
                    call(() -> {
                        hold.release(key);
                        return null;
                    });
                } finally {
                    thread.shutdownNow();
                }
            }
        }
    }

    /** Exposes the list and lets a test act between the lookup in the map and the list update. */
    static final class TestCacheIdentityMap extends CacheIdentityMap {
        private Object hookKey;
        private Runnable hook;

        TestCacheIdentityMap(int size) {
            this(size, false);
        }

        TestCacheIdentityMap(int size, boolean isolated) {
            super(size, null, null, isolated);
            Map<Object, CacheKey> keys = new ConcurrentHashMap<>() {
                @Override
                public CacheKey get(Object key) {
                    CacheKey value = super.get(key);
                    if (hook != null && key.equals(hookKey)) {
                        Runnable run = hook;
                        hook = null;
                        run.run();
                    }
                    return value;
                }
            };
            setCacheKeys(keys);
        }

        void afterLookup(Object key, Runnable hook) {
            this.hookKey = key;
            this.hook = hook;
        }

        LinkedCacheKey first() {
            return first;
        }

        LinkedCacheKey last() {
            return last;
        }
    }
}
