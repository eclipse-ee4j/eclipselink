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

package org.eclipse.persistence.testing.tests.junit.helper;

import java.io.IOException;
import java.io.Writer;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.exceptions.OptimisticLockException;
import org.eclipse.persistence.exceptions.ValidationException;
import org.eclipse.persistence.internal.helper.ConcurrencyManager;
import org.eclipse.persistence.internal.helper.DeferredLockManager;
import org.eclipse.persistence.internal.helper.WriteLockManager;
import org.eclipse.persistence.internal.identitymaps.CacheIdentityMap;
import org.eclipse.persistence.internal.identitymaps.CacheKey;
import org.eclipse.persistence.internal.identitymaps.FullIdentityMap;
import org.eclipse.persistence.internal.identitymaps.LinkedCacheKey;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.internal.sessions.MergeManager;
import org.eclipse.persistence.internal.sessions.UnitOfWorkImpl;
import org.eclipse.persistence.logging.AbstractSessionLog;
import org.eclipse.persistence.logging.SessionLog;
import org.eclipse.persistence.sessions.interceptors.CacheKeyInterceptor;
import org.junit.After;
import org.junit.Test;
import static org.junit.Assert.*;

public class LockOwnershipRegressionTest {
    private static final class Parent extends AbstractSession { }
    public static final class Value { }
    private final Parent parent = new Parent();
    private final UnitOfWorkImpl uow = new UnitOfWorkImpl();
    private final WriteLockManager locks = parent.getIdentityMapAccessorInstance().getWriteLockManager();
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "competing-writer");
        t.setDaemon(true);
        return t;
    });

    private MergeManager begin() {
        uow.setParent(parent);
        MergeManager merge = new MergeManager(uow);
        merge.setLockThread(Thread.currentThread());
        uow.setMergeManager(merge);
        return merge;
    }

    private static ClassDescriptor descriptor() {
        ClassDescriptor d = new ClassDescriptor();
        d.setJavaClass(Value.class);
        d.setIdentityMapClass(FullIdentityMap.class);
        d.setIdentityMapSize(32);
        return d;
    }

    private <T> T onWorker(Callable<T> work) {
        try {
            return worker.submit(work).get(5, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    @After public void cleanup() {
        worker.shutdownNow();
        ConcurrencyManager.removeDeferredLockManager(Thread.currentThread());
    }

    @Test public void emptyPlaceholderCannotDiscardAConcurrentWrite() throws Exception {
        final Object published = new Value();
        final AtomicReference<CacheKey> heldRef = new AtomicReference<CacheKey>();
        final AtomicBoolean publishedBeforeDelete = new AtomicBoolean(false);
        final CountDownLatch releaseStillMapped = new CountDownLatch(1);
        final CountDownLatch writerPublished = new CountDownLatch(1);
        FullIdentityMap map = new FullIdentityMap(8, null, null, false) {
            @Override
            public CacheKey createCacheKey(Object primaryKey, Object object, Object writeLockValue, long readTime) {
                return new CacheKey(primaryKey, object, writeLockValue, readTime, isIsolated) {
                    @Override
                    public boolean releaseAcquisition(int acquisitionId) {
                        boolean retired = super.releaseAcquisition(acquisitionId);
                        if (this == heldRef.get() && getDepth() == 0 && getOwningMap() != null && getObject() == null) {
                            publishedBeforeDelete.set(true);
                            releaseStillMapped.countDown();
                            try {
                                if (!writerPublished.await(5, TimeUnit.SECONDS)) {
                                    throw new AssertionError("writer did not publish before the empty entry was deleted");
                                }
                            } catch (InterruptedException interrupted) {
                                Thread.currentThread().interrupt();
                                throw new AssertionError(interrupted);
                            }
                        }
                        return retired;
                    }
                };
            }
        };
        MergeManager merge = begin();
        CacheKey held = map.acquireLockNoWait(1L, true);
        heldRef.set(held);
        merge.getAcquiredLocks().add(held);
        Future<?> publishing = worker.submit(() -> {
            releaseStillMapped.await(5, TimeUnit.SECONDS);
            if (!publishedBeforeDelete.get()) {
                return null;
            }
            CacheKey key = map.acquireLockNoWait(1L, false);
            if (key == null) {
                throw new AssertionError("released empty entry was not acquirable");
            }
            try {
                key.setObject(published);
            } finally {
                key.release();
            }
            writerPublished.countDown();
            return null;
        });
        uow.releaseWriteLocks();
        releaseStillMapped.countDown();
        publishing.get(5, TimeUnit.SECONDS);
        assertEquals(0, held.getDepth());
        if (!publishedBeforeDelete.get()) {
            assertNull("An empty placeholder must be removed before a writer publishes", map.getCacheKey(1L, false));
            CacheKey replacement = map.acquireLockNoWait(1L, false);
            assertNotNull(replacement);
            try {
                replacement.setObject(published);
            } finally {
                replacement.release();
            }
        }
        assertSame("A writer that published before the empty entry was deleted must keep that object", published, map.get(1L));
    }

    @Test public void emptyPlaceholderOnFullCacheIdentityMapDoesNotDeadlock() throws Exception {
        final Object published = new Value();
        final CountDownLatch evictionEnteredRemove = new CountDownLatch(1);
        CacheIdentityMap map = new CacheIdentityMap(1, null, null, false) {
            @Override
            public Object remove(CacheKey key) {
                evictionEnteredRemove.countDown();
                return super.remove(key);
            }
        };
        MergeManager merge = begin();
        CacheKey held = map.acquireLockNoWait(1L, true);
        merge.getAcquiredLocks().add(held);
        Future<Boolean> evicting = worker.submit(() -> {
            CacheKey created = map.acquireLockNoWait(2L, true);
            if (created == null) {
                return false;
            }
            try {
                created.setObject(published);
            } finally {
                created.release();
            }
            return true;
        });
        assertTrue(evictionEnteredRemove.await(5, TimeUnit.SECONDS));
        uow.releaseWriteLocks();
        assertTrue(evicting.get(5, TimeUnit.SECONDS));
        assertSame(published, map.get(2L));
        assertEquals(0, held.getDepth());
    }

    @Test public void stalePlaceholderEvictionMustKeepTheReplacement() throws Exception {
        final Object published = new Value();
        final AtomicReference<CacheKey> placeholder = new AtomicReference<CacheKey>();
        final CountDownLatch removedFromMap = new CountDownLatch(1);
        final CountDownLatch replacementPublished = new CountDownLatch(1);
        CacheIdentityMap map = new CacheIdentityMap(2, null, null, false) {
            @Override
            public boolean removeExactInstance(CacheKey key) {
                boolean removed = super.removeExactInstance(key);
                if (removed && key == placeholder.get()) {
                    removedFromMap.countDown();
                    try {
                        if (!replacementPublished.await(5, TimeUnit.SECONDS)) {
                            throw new AssertionError("replacement was not published before the stale node was unlinked");
                        }
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        throw new AssertionError(interrupted);
                    }
                }
                return removed;
            }
        };
        CacheKey held = map.acquireLockNoWait(1L, true);
        placeholder.set(held);
        CacheKey resident = map.acquireLockNoWait(2L, true);
        resident.setObject(new Value());
        resident.release();
        MergeManager merge = begin();
        merge.getAcquiredLocks().add(held);
        Future<?> writer = worker.submit(() -> {
            if (!removedFromMap.await(5, TimeUnit.SECONDS)) {
                throw new AssertionError("placeholder was not removed from the map");
            }
            CacheKey replacement = map.acquireLockNoWait(1L, true);
            if (replacement == null) {
                throw new AssertionError("replacement acquire failed");
            }
            try {
                replacement.setObject(published);
                CacheKey overflow = map.acquireLockNoWait(3L, true);
                if (overflow == null) {
                    throw new AssertionError("evicting acquire failed");
                }
                try {
                    overflow.setObject(new Value());
                } finally {
                    overflow.release();
                }
            } finally {
                replacement.release();
            }
            replacementPublished.countDown();
            return null;
        });
        uow.releaseWriteLocks();
        writer.get(5, TimeUnit.SECONDS);
        assertSame(published, map.get(1L));
        assertEquals(0, held.getDepth());
    }

    @Test public void appendAfterTransitionReleasesThatHoldNotANewerAcquire() {
        CacheKey outer = new CacheKey(1L);
        outer.acquire();
        try {
            MergeManager merge = begin();
            merge.getAcquiredLocks().add(outer);
            locks.transitionToDeferredLocks(merge);
            CacheKey appended = locks.appendLock(2L, new Value(), descriptor(), merge, parent);
            int appendedId = appended.newestOpenAcquisitionId();
            assertTrue(appendedId != 0);
            appended.acquire();
            int newerId = appended.newestOpenAcquisitionId();
            assertTrue(newerId != appendedId);
            assertTrue(appended.holdsOpenAcquisition(appendedId));
            uow.releaseWriteLocks();
            assertFalse(appended.holdsOpenAcquisition(appendedId));
            assertTrue(appended.holdsOpenAcquisition(newerId));
            assertEquals(1, appended.getDepth());
            appended.release();
            assertEquals(0, appended.getDepth());
        } finally {
            if (outer.isAcquired()) {
                outer.release();
            }
        }
    }

    @Test public void twoRealAcquisitionsBeforeTransitionBalanceAtOuterRelease() {
        CacheKey outer = new CacheKey(1L);
        outer.acquireDeferredLock();
        MergeManager merge = begin();
        ClassDescriptor d = descriptor();
        Value value = new Value();
        CacheKey inner = locks.appendLock(2L, value, d, merge, parent);
        assertSame(inner, locks.appendLock(2L, value, d, merge, parent));
        assertEquals(2, inner.getDepth());
        locks.transitionToDeferredLocks(merge);
        uow.releaseWriteLocks();
        assertEquals(0, inner.getDepth());
        assertEquals(1, outer.getDepth());
        assertSame(Thread.currentThread(), outer.getActiveThread());
        outer.releaseDeferredLock();
        assertEquals(0, outer.getDepth());
    }

    @Test public void deferredReadThenAppendOfSameKeyDoesNotOrphanTheFirstHold() {
        CacheKey outer = new CacheKey(9L);
        outer.acquireDeferredLock();
        try {
            MergeManager merge = begin();
            ClassDescriptor d = descriptor();
            locks.appendLock(1L, new Value(), d, merge, parent);
            locks.transitionToDeferredLocks(merge);
            CacheKey key = parent.getIdentityMapAccessorInstance().acquireDeferredLock(2L, Value.class, d, true);
            Value value = new Value();
            key.setObject(value);
            key.releaseDeferredLock();
            assertEquals(1, key.getDepth());
            int deferredReadId = key.newestOpenAcquisitionId();
            assertTrue(deferredReadId != 0);
            assertSame(key, locks.appendLock(2L, value, d, merge, parent));
            assertEquals(2, key.getDepth());
            int appendId = key.newestOpenAcquisitionId();
            assertTrue(appendId != 0 && appendId != deferredReadId);
            assertTrue(key.holdsOpenAcquisition(deferredReadId));
            assertTrue(key.holdsOpenAcquisition(appendId));
            CacheKey deferred = new CacheKey(3L);
            onWorker(() -> { deferred.acquire(); return null; });
            deferred.acquireDeferredLock();
            try {
                uow.releaseWriteLocks();
                assertEquals(1, outer.getDepth());
                assertSame(Thread.currentThread(), outer.getActiveThread());
                assertEquals(1, key.getDepth());
                assertSame(Thread.currentThread(), key.getActiveThread());
                assertTrue(key.holdsOpenAcquisition(deferredReadId));
                assertFalse(key.holdsOpenAcquisition(appendId));
                DeferredLockManager manager = ConcurrencyManager.getDeferredLockManager(Thread.currentThread());
                assertNotNull(manager);
                manager.releaseActiveLocksOnThread();
                assertEquals(0, key.getDepth());
                assertTrue("After cleanup another writer must be able to acquire the key", onWorker(() -> {
                    if (!key.acquireNoWait()) return false;
                    key.release();
                    return true;
                }));
            } finally {
                onWorker(() -> { if (deferred.isAcquired()) deferred.release(); return null; });
            }
        } finally {
            if (outer.isAcquired()) {
                outer.releaseDeferredLock();
            }
        }
    }

    @Test public void topLevelMergeReleasesTheNestedReadAndKeepsAnUnrelatedHold() {
        CacheKey unrelated = new CacheKey(9L);
        try {
            MergeManager merge = begin();
            unrelated.acquireDeferredLock();
            int survivingId = unrelated.newestOpenAcquisitionId();
            assertTrue(survivingId != 0);
            ClassDescriptor d = descriptor();
            locks.appendLock(1L, new Value(), d, merge, parent);
            locks.transitionToDeferredLocks(merge);
            CacheKey key = parent.getIdentityMapAccessorInstance().acquireDeferredLock(2L, Value.class, d, true);
            Value value = new Value();
            key.setObject(value);
            key.releaseDeferredLock();
            assertEquals(1, key.getDepth());
            int readId = key.newestOpenAcquisitionId();
            assertTrue(readId != 0);
            // The nested read left its write id open. The merge records that id, the same way a
            // deferred append does, so release retires it without retiring the baseline hold.
            if (key.holdsOpenAcquisition(readId)) {
                merge.noteOwnedAcquire(key, readId);
            }
            assertSame(key, locks.appendLock(2L, value, d, merge, parent));
            int appendId = key.newestOpenAcquisitionId();
            assertTrue(appendId != 0 && appendId != readId);
            assertTrue(key.holdsOpenAcquisition(readId));
            uow.releaseWriteLocks();
            assertTrue(unrelated.holdsOpenAcquisition(survivingId));
            assertEquals(1, unrelated.getDepth());
            assertSame(Thread.currentThread(), unrelated.getActiveThread());
            DeferredLockManager manager = ConcurrencyManager.getDeferredLockManager(Thread.currentThread());
            assertNotNull(manager);
            assertTrue(containsIdentity(manager.getActiveLocks(), unrelated));
            assertFalse(key.holdsOpenAcquisition(readId));
            assertFalse(key.holdsOpenAcquisition(appendId));
            assertEquals(0, key.getDepth());
            assertTrue("After cleanup another writer must be able to acquire the key", onWorker(() -> {
                if (!key.acquireNoWait()) {
                    return false;
                }
                key.release();
                return true;
            }));
        } finally {
            if (unrelated.isAcquired() && unrelated.getActiveThread() == Thread.currentThread()) {
                unrelated.release();
            }
            ConcurrencyManager.removeDeferredLockManager(Thread.currentThread());
        }
    }

    @Test public void readerIsRefusedUntilDeferredBuildIsThreadComplete() throws Exception {
        CacheKey key = new CacheKey(41L);
        key.setObject(new Value());
        key.acquire();
        int id = key.newestOpenAcquisitionId();
        DeferredLockManager manager = new DeferredLockManager();
        assertTrue(key.releaseAcquisition(id, manager));
        assertEquals(0, key.getDepth());
        assertNull(key.getActiveThread());
        assertFalse(onWorker(() -> key.acquireReadLockNoWait()));
        assertFalse(onWorker(() -> key.acquireNoWait()));
        assertFalse(onWorker(() -> key.acquireIfUnownedNoWait(false)));
        Future<Boolean> blocked = worker.submit(() -> {
            key.checkReadLock();
            return true;
        });
        try {
            blocked.get(300, TimeUnit.MILLISECONDS);
            fail("checkReadLock returned before the build was thread-complete");
        } catch (TimeoutException expected) {
            // The reader is still outside the gated key.
        }
        manager.setIsThreadComplete(true);
        assertTrue(blocked.get(5, TimeUnit.SECONDS));
        assertTrue(onWorker(() -> {
            if (!key.acquireReadLockNoWait()) {
                return false;
            }
            key.releaseReadLock();
            return true;
        }));
        assertTrue(onWorker(() -> {
            if (!key.acquireNoWait()) {
                return false;
            }
            key.release();
            return true;
        }));
    }

    @Test public void mutualNestedWaitsReturnAndKeepTheirBaseline() throws Exception {
        CacheKey baselineA = new CacheKey(51L);
        CacheKey keyForB = new CacheKey(52L);
        CacheKey baselineB = new CacheKey(53L);
        CacheKey keyForA = new CacheKey(54L);
        CountDownLatch held = new CountDownLatch(2);
        CountDownLatch finished = new CountDownLatch(2);
        AtomicReference<Throwable> failureA = new AtomicReference<Throwable>();
        AtomicReference<Throwable> failureB = new AtomicReference<Throwable>();
        Thread waiterA = new Thread(() -> {
            try {
                baselineA.acquireDeferredLock();
                keyForB.acquireDeferredLock();
                int baselineId = baselineA.newestOpenAcquisitionId();
                DeferredLockManager manager = ConcurrencyManager.getDeferredLockManager(Thread.currentThread());
                held.countDown();
                assertTrue(held.await(5, TimeUnit.SECONDS));
                ConcurrencyManager.waitUntilDeferredDependenciesComplete(manager,
                        Collections.singletonList(keyForA), Collections.emptyList(), false);
                assertTrue(baselineA.holdsOpenAcquisition(baselineId));
                assertEquals(1, baselineA.getDepth());
                assertSame(Thread.currentThread(), baselineA.getActiveThread());
                assertEquals(1, keyForB.getDepth());
                assertSame(Thread.currentThread(), keyForB.getActiveThread());
            } catch (Throwable failure) {
                failureA.set(failure);
            } finally {
                releaseThisThreadsDeferredLocks();
                finished.countDown();
            }
        }, "mutual-waiter-a");
        Thread waiterB = new Thread(() -> {
            try {
                baselineB.acquireDeferredLock();
                keyForA.acquireDeferredLock();
                int baselineId = baselineB.newestOpenAcquisitionId();
                DeferredLockManager manager = ConcurrencyManager.getDeferredLockManager(Thread.currentThread());
                held.countDown();
                assertTrue(held.await(5, TimeUnit.SECONDS));
                ConcurrencyManager.waitUntilDeferredDependenciesComplete(manager,
                        Collections.singletonList(keyForB), Collections.emptyList(), false);
                assertTrue(baselineB.holdsOpenAcquisition(baselineId));
                assertEquals(1, baselineB.getDepth());
                assertSame(Thread.currentThread(), baselineB.getActiveThread());
                assertEquals(1, keyForA.getDepth());
                assertSame(Thread.currentThread(), keyForA.getActiveThread());
            } catch (Throwable failure) {
                failureB.set(failure);
            } finally {
                releaseThisThreadsDeferredLocks();
                finished.countDown();
            }
        }, "mutual-waiter-b");
        waiterA.setDaemon(true);
        waiterB.setDaemon(true);
        try {
            waiterA.start();
            waiterB.start();
            assertTrue("A real mutual nested wait did not return", finished.await(5, TimeUnit.SECONDS));
            if (failureA.get() != null) {
                throw new AssertionError(failureA.get());
            }
            if (failureB.get() != null) {
                throw new AssertionError(failureB.get());
            }
        } finally {
            waiterA.interrupt();
            waiterB.interrupt();
            waiterA.join(2000);
            waiterB.join(2000);
            releaseIfOwned(baselineA);
            releaseIfOwned(keyForB);
            releaseIfOwned(baselineB);
            releaseIfOwned(keyForA);
        }
    }

    @Test public void unrelatedNestedWaitsDoNotReleaseBaselineHolds() throws Exception {
        CacheKey baselineA = new CacheKey(61L);
        CacheKey keyForB = new CacheKey(62L);
        CacheKey baselineB = new CacheKey(63L);
        CacheKey stuckForA = new CacheKey(64L);
        CountDownLatch held = new CountDownLatch(1);
        CountDownLatch releaseStuck = new CountDownLatch(1);
        Thread holder = new Thread(() -> {
            stuckForA.acquire();
            held.countDown();
            try {
                releaseStuck.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            } finally {
                if (stuckForA.isAcquired() && stuckForA.getActiveThread() == Thread.currentThread()) {
                    stuckForA.release();
                }
            }
        }, "stuck-holder");
        holder.setDaemon(true);
        holder.start();
        assertTrue(held.await(5, TimeUnit.SECONDS));
        CountDownLatch acquired = new CountDownLatch(2);
        CountDownLatch finished = new CountDownLatch(2);
        AtomicBoolean returnedB = new AtomicBoolean(false);
        AtomicReference<Throwable> failureA = new AtomicReference<Throwable>();
        AtomicReference<Throwable> failureB = new AtomicReference<Throwable>();
        Thread waiterA = new Thread(() -> {
            try {
                baselineA.acquireDeferredLock();
                keyForB.acquireDeferredLock();
                int baselineId = baselineA.newestOpenAcquisitionId();
                DeferredLockManager manager = ConcurrencyManager.getDeferredLockManager(Thread.currentThread());
                acquired.countDown();
                assertTrue(acquired.await(5, TimeUnit.SECONDS));
                ConcurrencyManager.waitUntilDeferredDependenciesComplete(manager,
                        Collections.singletonList(stuckForA), Collections.emptyList(), false);
                assertTrue(baselineA.holdsOpenAcquisition(baselineId));
                assertEquals(1, baselineA.getDepth());
                assertSame(Thread.currentThread(), baselineA.getActiveThread());
                assertEquals(1, keyForB.getDepth());
            } catch (Throwable failure) {
                failureA.set(failure);
            } finally {
                releaseThisThreadsDeferredLocks();
                finished.countDown();
            }
        }, "unrelated-waiter-a");
        Thread waiterB = new Thread(() -> {
            try {
                baselineB.acquireDeferredLock();
                int baselineId = baselineB.newestOpenAcquisitionId();
                DeferredLockManager manager = ConcurrencyManager.getDeferredLockManager(Thread.currentThread());
                acquired.countDown();
                assertTrue(acquired.await(5, TimeUnit.SECONDS));
                ConcurrencyManager.waitUntilDeferredDependenciesComplete(manager,
                        Collections.singletonList(keyForB), Collections.emptyList(), false);
                returnedB.set(true);
                assertTrue(baselineB.holdsOpenAcquisition(baselineId));
                assertEquals(1, baselineB.getDepth());
                assertSame(Thread.currentThread(), baselineB.getActiveThread());
            } catch (Throwable failure) {
                failureB.set(failure);
            } finally {
                releaseThisThreadsDeferredLocks();
                finished.countDown();
            }
        }, "unrelated-waiter-b");
        waiterA.setDaemon(true);
        waiterB.setDaemon(true);
        try {
            waiterA.start();
            waiterB.start();
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            boolean bothWaiting = false;
            while (System.nanoTime() < deadline) {
                java.util.Set<Thread> waiting = ConcurrencyManager.getThreadsWaitingToReleaseDeferredLocksSnapshot();
                if (waiting.contains(waiterA) && waiting.contains(waiterB)) {
                    bothWaiting = true;
                    break;
                }
                if (returnedB.get()) {
                    break;
                }
                Thread.yield();
            }
            assertFalse("Unrelated nested wait returned while its key was still held", returnedB.get());
            assertTrue(bothWaiting);
            assertEquals(1, baselineA.getDepth());
            assertSame(waiterA, baselineA.getActiveThread());
            assertEquals(1, baselineB.getDepth());
            assertSame(waiterB, baselineB.getActiveThread());
            assertEquals(1, keyForB.getDepth());
            assertSame(waiterA, keyForB.getActiveThread());
            assertFalse(finished.await(400, TimeUnit.MILLISECONDS));
            releaseStuck.countDown();
            assertTrue(finished.await(5, TimeUnit.SECONDS));
            if (failureA.get() != null) {
                throw new AssertionError(failureA.get());
            }
            if (failureB.get() != null) {
                throw new AssertionError(failureB.get());
            }
        } finally {
            releaseStuck.countDown();
            waiterA.interrupt();
            waiterB.interrupt();
            holder.interrupt();
            waiterA.join(2000);
            waiterB.join(2000);
            holder.join(2000);
            releaseIfOwned(baselineA);
            releaseIfOwned(keyForB);
            releaseIfOwned(baselineB);
            releaseIfOwned(stuckForA);
        }
    }

    @Test public void openAcquisitionSurvivesActiveThreadMove() {
        CacheKey key = new CacheKey(71L);
        key.acquire();
        int id = key.newestOpenAcquisitionId();
        assertTrue(id != 0);
        DeferredLockManager waiter = new DeferredLockManager();
        waiter.publishNestedWait(Collections.singletonList(key), null);
        Thread moved = new Thread("moved-owner");
        key.setActiveThread(moved);
        assertTrue(key.holdsOpenAcquisition(id));
        assertTrue(key.isAcquired());
        assertEquals(1, key.getDepth());
        assertSame(moved, key.getActiveThread());
        assertFalse(waiter.nestedWaitOwnerWasReplaced(key));
        assertTrue(key.releaseAcquisition(id));
        assertEquals(0, key.getDepth());
        assertFalse(key.holdsOpenAcquisition(id));
        assertTrue(waiter.nestedWaitOwnerWasReplaced(key));
    }

    @Test public void deadUnitOfWorkUnlinksPlaceholderWhenOuterHoldDrops() {
        CacheIdentityMap map = new CacheIdentityMap(4, null, null, false);
        MergeManager merge = begin();
        CacheKey outer = map.acquireLockNoWait(2L, true);
        outer.setObject(new Value());
        DeferredLockManager outerManager = new DeferredLockManager();
        outerManager.addActiveLock(outer);
        outerManager.incrementDepth();
        outer.putDeferredLock(Thread.currentThread(), outerManager);
        try {
            CacheKey empty = map.acquireLockNoWait(1L, true);
            assertNull(empty.getObject());
            merge.getAcquiredLocks().add(empty);
            uow.afterExternalTransactionRollback();
            assertSame(merge, uow.getMergeManager());
            assertNull(map.getCacheKeys().get(1L));
            LinkedCacheKey linked = (LinkedCacheKey) empty;
            assertNotNull(linked.getNext());
            uow.release();
            assertTrue(uow.isDead());
            assertSame(merge, uow.getMergeManager());
            assertNotNull(linked.getNext());
            outer.release();
            assertNull(linked.getNext());
            assertNull(linked.getPrevious());
        } finally {
            if (outer.isAcquired()) {
                outer.release();
            }
            ConcurrencyManager.removeDeferredLockManager(Thread.currentThread());
        }
    }

    private boolean complete() {
        Thread t = Thread.currentThread();
        return ConcurrencyManager.isBuildObjectOnThreadComplete(t, new IdentityHashMap<>(),
                Collections.singletonList(t), false);
    }

    @Test public void unrelatedMergeDoesNotClearAnOuterReadDependency() {
        CacheKey outer = new CacheKey(1L);
        CacheKey foreign = new CacheKey(2L);
        outer.acquireDeferredLock();
        onWorker(() -> { foreign.acquire(); return null; });
        try {
            foreign.acquireDeferredLock();
            foreign.releaseDeferredLock();
            assertFalse(complete());
            MergeManager merge = begin();
            locks.appendLock(3L, new Value(), descriptor(), merge, parent);
            uow.releaseWriteLocks();
            assertEquals(1, outer.getDepth());
            DeferredLockManager manager = ConcurrencyManager.getDeferredLockManager(Thread.currentThread());
            assertNotNull(manager);
            assertTrue(containsIdentity(manager.getActiveLocks(), outer));
            assertTrue(containsIdentity(manager.getDeferredLocks(), foreign));
            assertTrue(foreign.isAcquired());
            assertFalse("The owner is still writing the object required by the outer read", complete());
        } finally {
            onWorker(() -> { foreign.release(); return null; });
            outer.releaseDeferredLock();
        }
    }

    @Test public void mergeReleaseNotifiesCacheKeyInterceptor() {
        AtomicInteger callbacks = new AtomicInteger();
        CacheKey underlying = new CacheKey(1L);
        underlying.setObject(new Value());
        CacheKeyInterceptor wrapper = new CacheKeyInterceptor(underlying) {
            @Override public void release() {
                callbacks.incrementAndGet();
                super.release();
            }
        };
        MergeManager merge = begin();
        wrapper.acquire(true);
        merge.getAcquiredLocks().add(wrapper);
        uow.releaseWriteLocks();
        assertEquals(0, underlying.getDepth());
        assertEquals("Interceptor release callback count", 1, callbacks.get());
    }

    @Test public void interceptorReleaseThrowSurfacesAfterOnePhysicalRelease() {
        CacheKey underlying = new CacheKey(2L);
        underlying.setObject(new Value());
        CacheKeyInterceptor wrapper = new CacheKeyInterceptor(underlying) {
            @Override public void release() {
                wrappedKey.release();
                throw OptimisticLockException.objectChangedSinceLastMerge(underlying.getObject());
            }
        };
        MergeManager merge = begin();
        wrapper.acquire(true);
        merge.getAcquiredLocks().add(wrapper);
        try {
            uow.releaseWriteLocks();
            fail("There was no Optimistic Lock Exception");
        } catch (RuntimeException thrown) {
            assertTrue(isOptimisticLock(thrown));
        }
        assertEquals(0, underlying.getDepth());
    }

    private static boolean isOptimisticLock(Throwable thrown) {
        for (Throwable cause = thrown; cause != null; cause = cause.getCause()) {
            if (cause instanceof OptimisticLockException) {
                return true;
            }
        }
        return false;
    }

    @Test public void loggingFailureAfterDeferredReleaseCannotRepeatRelease() {
        CacheKey outer = new CacheKey(1L);
        CacheKey foreign = new CacheKey(2L);
        outer.acquire();
        outer.acquireDeferredLock();
        onWorker(() -> { foreign.acquire(); return null; });
        foreign.acquireDeferredLock();
        foreign.releaseDeferredLock();
        onWorker(() -> { foreign.release(); return null; });
        AbstractSessionLog log = (AbstractSessionLog) AbstractSessionLog.getLog();
        Writer writer = log.getWriter();
        int level = log.getLevel();
        try {
            log.setLevel(SessionLog.FINER);
            log.setWriter(new Writer() {
                private boolean first = true;
                @Override public void write(char[] c, int off, int len) throws IOException {
                    if (first) {
                        first = false;
                        throw new IOException("Failed to write final log entry");
                    }
                }
                @Override public void flush() { }
                @Override public void close() { }
            });
            boolean logFailed = false;
            try {
                outer.releaseDeferredLock();
            } catch (ValidationException expected) {
                logFailed = true;
            }
            assertTrue("The final log write must fail", logFailed);
        } finally {
            log.setWriter(writer);
            log.setLevel(level);
        }
        assertEquals("The original write lock must remain held", 1, outer.getDepth());
        outer.release();
    }

    @Test public void isolatedNormalReleaseCannotConsumeAnotherThreadsMergeId() {
        CacheKey isolated = new CacheKey(1L, new Value(), null, 0L, true);
        isolated.acquire();
        onWorker(() -> {
            MergeManager merge = begin();
            isolated.acquire(true);
            merge.getAcquiredLocks().add(isolated);
            return null;
        });
        assertEquals(2, isolated.getDepth());
        isolated.release();
        assertEquals(1, isolated.getDepth());
        Integer afterWorker = onWorker(() -> {
            assertEquals(1, isolated.getDepth());
            uow.releaseWriteLocks();
            return isolated.getDepth();
        });
        assertEquals("Both owners released their individual holds", Integer.valueOf(0), afterWorker);
        assertEquals(0, isolated.getDepth());
    }

    @Test public void isolatedReleaseWithoutAnIdDoesNotDropAnotherThreadsDepth() {
        final CacheKey key = new CacheKey(4L, null, null, 0L, true);
        key.acquire();
        int depth = key.getDepth();
        int id = key.newestOpenAcquisitionId();
        onWorker(() -> {
            key.release();
            return null;
        });
        assertEquals(depth, key.getDepth());
        assertTrue(key.holdsOpenAcquisition(id));
        key.release();
        assertEquals(0, key.getDepth());
    }

    @Test public void nestedArmedReleaseStillRetiresTheOuterId() {
        CacheKey outerKey = new CacheKey(5L);
        CacheKey innerKey = new CacheKey(6L);
        outerKey.acquire();
        int olderOuterId = outerKey.newestOpenAcquisitionId();
        outerKey.acquire();
        int newerOuterId = outerKey.newestOpenAcquisitionId();
        innerKey.acquire();
        int innerId = innerKey.newestOpenAcquisitionId();
        CacheKeyInterceptor outerWrap = new CacheKeyInterceptor(outerKey) {
            @Override
            public void release() {
                ConcurrencyManager.armReleaseAcquisition(innerKey, innerId);
                try {
                    innerKey.release();
                } finally {
                    ConcurrencyManager.disarmReleaseAcquisition(innerKey);
                }
                super.release();
            }
        };
        ConcurrencyManager.armReleaseAcquisition(outerKey, olderOuterId);
        try {
            outerWrap.release();
        } finally {
            ConcurrencyManager.disarmReleaseAcquisition(outerKey);
        }
        assertFalse(outerKey.holdsOpenAcquisition(olderOuterId));
        assertTrue(outerKey.holdsOpenAcquisition(newerOuterId));
        assertEquals(0, innerKey.getDepth());
        assertEquals(1, outerKey.getDepth());
        outerKey.release();
    }

    private static void releaseThisThreadsDeferredLocks() {
        DeferredLockManager manager = ConcurrencyManager.getDeferredLockManager(Thread.currentThread());
        if (manager == null) {
            return;
        }
        try {
            manager.releaseActiveLocksOnThread();
        } finally {
            ConcurrencyManager.removeDeferredLockManager(Thread.currentThread());
        }
    }

    private static void releaseIfOwned(CacheKey key) {
        if (key != null && key.isAcquired() && key.getActiveThread() == Thread.currentThread()) {
            key.release();
        }
    }

    private static boolean containsIdentity(java.util.Vector<ConcurrencyManager> locks, ConcurrencyManager key) {
        for (ConcurrencyManager entry : locks) {
            if (entry == key) {
                return true;
            }
        }
        return false;
    }
}
