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
import org.eclipse.persistence.internal.identitymaps.LinkedCacheKey;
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

        assertEquals(2, map.getSize());
        assertTrue(map.getCacheKeys().containsKey(id(1)), "an entry that is being read must not be evicted");
        assertFalse(map.getCacheKeys().containsKey(id(2)), "the oldest free entry is evicted instead");
        assertTrue(map.getCacheKeys().containsKey(id(3)));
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

        assertTrue(map.getCacheKeys().containsKey(id(1)));
        assertFalse(map.getCacheKeys().containsKey(id(2)));
        assertEquals(2, map.getSize());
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

        assertTrue(map.getCacheKeys().containsKey(id(1)));
        assertFalse(map.getCacheKeys().containsKey(id(2)));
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

    /** Lowering the size evicts the free entries and keeps the ones in use. */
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

        assertTrue(map.getCacheKeys().containsKey(id(1)));
        assertEquals(1, map.getSize(), "only the entry in use is left");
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
        Reader reader = new Reader(key, true);
        readers.add(reader);
        return reader;
    }

    /** Takes the lock on the key in a thread of its own and keeps it until closed. */
    private Reader lock(CacheKey key) throws Exception {
        Reader reader = new Reader(key, false);
        readers.add(reader);
        return reader;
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

    /** Holds a read lock or the lock on a key in its own thread; runs calls in that thread. */
    private final class Reader implements AutoCloseable {
        private final ExecutorService thread = Executors.newSingleThreadExecutor(runnable -> {
            Thread t = new Thread(runnable, "CacheIdentityMapEvictionTest-reader");
            t.setDaemon(true);
            return t;
        });
        private final CacheKey key;
        private final boolean shared;
        private boolean closed;

        Reader(CacheKey key, boolean shared) throws Exception {
            this.key = key;
            this.shared = shared;
            call(() -> {
                if (shared) {
                    key.acquireReadLock();
                } else {
                    key.acquire();
                }
                return null;
            });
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
                        if (shared) {
                            key.releaseReadLock();
                        } else {
                            key.release();
                        }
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
            super(size, null, null, false);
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
