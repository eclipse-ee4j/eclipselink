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

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.IOException;
import java.io.Writer;
import java.util.Vector;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.exceptions.ConcurrencyException;
import org.eclipse.persistence.exceptions.ValidationException;
import org.eclipse.persistence.internal.helper.ConcurrencyManager;
import org.eclipse.persistence.internal.helper.DeferredLockManager;
import org.eclipse.persistence.internal.helper.WriteLockManager;
import org.eclipse.persistence.internal.identitymaps.CacheKey;
import org.eclipse.persistence.internal.identitymaps.FullIdentityMap;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.internal.sessions.MergeManager;
import org.eclipse.persistence.internal.sessions.ObjectChangeSet;
import org.eclipse.persistence.internal.sessions.UnitOfWorkImpl;
import org.eclipse.persistence.logging.AbstractSessionLog;
import org.eclipse.persistence.logging.SessionLog;
import org.eclipse.persistence.sessions.interceptors.CacheKeyInterceptor;
import org.junit.After;
import org.junit.Test;

/**
 * {@link UnitOfWorkImpl#releaseWriteLocks()} releases only the acquires this merge recorded.
 * An outer deferred lock, and a later acquire of the same key, stay held.
 */
public class ReleaseWriteLocksOwnershipTest {

    private ParentSession parent;
    private UnitOfWorkImpl uow;
    private Writer savedWriter;
    private int savedLevel = -1;

    @After
    public void cleanUp() {
        ConcurrencyManager.removeDeferredLockManager(Thread.currentThread());
        if (this.savedLevel >= 0) {
            AbstractSessionLog log = (AbstractSessionLog) AbstractSessionLog.getLog();
            log.setWriter(this.savedWriter);
            log.setLevel(this.savedLevel);
            this.savedWriter = null;
            this.savedLevel = -1;
        }
    }

    @Test
    public void ordinaryInnerMerge_doesNotReleaseOuterDeferredLock() throws InterruptedException {
        CacheKey outer = new CacheKey(1L);
        outer.acquireDeferredLock();
        try {
            MergeManager merge = startMerge();
            CacheKey inner = new CacheKey(2L);
            inner.acquire();
            merge.getAcquiredLocks().add(inner);

            this.uow.releaseWriteLocks();

            assertOuterStillHeld(outer);
            assertFree(inner);
            outer.releaseDeferredLock();
            assertOtherThreadAcquires(outer);
        } finally {
            releaseIfHeld(outer);
        }
    }

    @Test
    public void deferredInnerMerge_doesNotReleaseOuterDeferredLock() throws InterruptedException {
        CacheKey outer = new CacheKey(3L);
        outer.acquireDeferredLock();
        try {
            MergeManager merge = startMerge();
            CacheKey inner = new CacheKey(4L);
            inner.acquire();
            merge.getAcquiredLocks().add(inner);
            writeLockManager().transitionToDeferredLocks(merge);

            this.uow.releaseWriteLocks();

            assertOuterStillHeld(outer);
            assertFree(inner);
            DeferredLockManager manager = ConcurrencyManager.getDeferredLockManager(Thread.currentThread());
            assertNotNull(manager);
            assertFalse(containsIdentity(manager.getActiveLocks(), inner));
            assertEquals(1, manager.getThreadDepth());
            outer.releaseDeferredLock();
            assertOtherThreadAcquires(outer);
        } finally {
            releaseIfHeld(outer);
        }
    }

    @Test
    public void reacquiredKey_staysHeldAcrossReleaseWriteLocks() throws InterruptedException {
        MergeManager merge = startMerge();
        writeLockManager().transitionToDeferredLocks(merge);
        assertNull(ConcurrencyManager.getDeferredLockManager(Thread.currentThread()));
        CacheKey key = new CacheKey(5L);
        key.acquire();
        merge.getAcquiredLocks().add(key);
        key.release();
        key.acquire();

        this.uow.releaseWriteLocks();

        assertEquals(1, key.getDepth());
        assertSame(Thread.currentThread(), key.getActiveThread());
        assertFalse(acquiredByOtherThread(key));
        key.release();
        assertOtherThreadAcquires(key);
    }

    @Test
    public void appendLock_recordsKeyBeforeSevereLog() {
        MergeManager merge = startMerge();
        writeLockManager().transitionToDeferredLocks(merge);
        ClassDescriptor descriptor = new ClassDescriptor();
        descriptor.setJavaClass(Holder.class);
        descriptor.setIdentityMapClass(FullIdentityMap.class);
        descriptor.setIdentityMapSize(32);
        AbstractSessionLog log = (AbstractSessionLog) AbstractSessionLog.getLog();
        this.savedWriter = log.getWriter();
        this.savedLevel = log.getLevel();
        CacheKey locked = null;
        try {
            log.setLevel(SessionLog.SEVERE);
            log.setWriter(new Writer() {
                @Override
                public void write(char[] cbuf, int off, int len) throws IOException {
                    throw new IOException("closed");
                }

                @Override
                public void flush() {
                }

                @Override
                public void close() {
                }
            });
            try {
                writeLockManager().appendLock(Long.valueOf(1L), new Holder(), descriptor, merge, this.parent);
                fail("expected ValidationException");
            } catch (ValidationException expected) {
                assertFalse(merge.getAcquiredLocks().isEmpty());
                locked = merge.getAcquiredLocks().get(0);
                assertNotNull(locked);
                assertTrue(locked.isAcquired());
            }
        } finally {
            log.setWriter(this.savedWriter);
            log.setLevel(this.savedLevel);
            this.savedWriter = null;
            this.savedLevel = -1;
        }
        assertNotNull(locked);
        this.uow.releaseWriteLocks();
        assertFree(locked);
    }

    @Test
    public void middleReleaseThrow_releasesLaterKeysOnce() {
        MergeManager merge = startMerge();
        CountingKey first = new CountingKey(6L);
        ThrowingKey middle = new ThrowingKey(7L);
        CacheKey last = new CacheKey(8L);
        first.acquire();
        middle.acquire();
        last.acquire();
        merge.getAcquiredLocks().add(first);
        merge.getAcquiredLocks().add(middle);
        merge.getAcquiredLocks().add(last);

        try {
            this.uow.releaseWriteLocks();
            fail("expected IllegalStateException");
        } catch (IllegalStateException thrown) {
            assertEquals("middle", thrown.getMessage());
        }

        assertEquals(1, first.decrements);
        assertFree(first);
        assertFree(last);
        assertTrue(middle.isAcquired());
        assertNull(this.uow.getMergeManager());
    }

    @Test
    public void untransitionedMerge_releasesOnlyItsOwnKeys() {
        MergeManager merge = startMerge();
        CacheKey first = new CacheKey(9L);
        CacheKey second = new CacheKey(10L);
        CacheKey third = new CacheKey(11L);
        first.acquire();
        second.acquire();
        third.acquire();
        merge.getAcquiredLocks().add(first);
        merge.getAcquiredLocks().add(second);

        this.uow.releaseWriteLocks();

        assertFree(first);
        assertFree(second);
        assertEquals(1, third.getDepth());
        third.release();
    }

    @Test
    public void cacheKeyInterceptor_releasesWrappedKey_andLeavesLaterAcquire() {
        CacheKey wrapped = new CacheKey(12L);
        CacheKeyInterceptor wrapper = new CacheKeyInterceptor(wrapped);

        wrapped.acquire();
        MergeManager firstMerge = startMerge();
        firstMerge.getAcquiredLocks().add(wrapper);
        this.uow.releaseWriteLocks();
        assertEquals(0, wrapped.getDepth());

        MergeManager secondMerge = startMerge();
        wrapped.acquire();
        secondMerge.getAcquiredLocks().add(wrapper);
        wrapped.release();
        wrapped.acquire();
        this.uow.releaseWriteLocks();
        assertEquals(1, wrapped.getDepth());
        // The reacquire case leaves this hold. The transition case starts from an unheld key.
        wrapped.release();

        MergeManager thirdMerge = startMerge();
        wrapped.acquire();
        thirdMerge.getAcquiredLocks().add(wrapper);
        writeLockManager().transitionToDeferredLocks(thirdMerge);
        DeferredLockManager created = ConcurrencyManager.getDeferredLockManager(Thread.currentThread());
        assertNotNull(created);
        Vector<ConcurrencyManager> activeLocks = created.getActiveLocks();
        assertTrue(containsIdentity(activeLocks, wrapper));
        assertFalse(containsIdentity(activeLocks, wrapped));
        this.uow.releaseWriteLocks();
        assertEquals(0, wrapped.getDepth());
        assertFalse(containsIdentity(activeLocks, wrapper));
        assertFalse(containsIdentity(activeLocks, wrapped));
    }

    @Test
    public void appendLockWhileAnotherThreadHoldsTheKey_removesManagerThisMergeCreated() throws Exception {
        assertReaderSeesBuilderCompletion(false, false, false);
    }

    @Test
    public void appendLockWithDeferredBuilder_readerWaitsForCompleteName() throws Exception {
        assertReaderSeesBuilderCompletion(false, true, false);
    }

    @Test
    public void deferredBuilderFinishedBeforeRelease_readerSeesCompleteName() throws Exception {
        assertReaderSeesBuilderCompletion(false, true, true);
    }

    @Test
    public void changeSetLookupWhileOrdinaryBuilderHoldsTheKey_readerWaitsForCompleteName() throws Exception {
        assertReaderSeesBuilderCompletion(true, false, false);
    }

    @Test
    public void changeSetLookupWhileDeferredBuilderHoldsTheKey_readerWaitsForCompleteName() throws Exception {
        assertReaderSeesBuilderCompletion(true, true, false);
    }

    @Test
    public void releaseWriteLocksInterruptedDuringDeferredWait_keepsPartialObjectUnreadable() throws Exception {
        this.parent = new ParentSession();
        this.uow = new UnitOfWorkImpl();
        this.uow.setParent(this.parent);
        final ClassDescriptor descriptor = holderDescriptor();
        final Holder built = new Holder();
        final AtomicReference<CacheKey> held = new AtomicReference<CacheKey>();
        final AtomicReference<CacheKey> published = new AtomicReference<CacheKey>();
        final AtomicReference<Throwable> builderFailure = new AtomicReference<Throwable>();
        final AtomicReference<Throwable> mergerFailure = new AtomicReference<Throwable>();
        final AtomicReference<Thread> mergerThread = new AtomicReference<Thread>();
        final CountDownLatch builderReady = new CountDownLatch(1);
        final CountDownLatch finishBuild = new CountDownLatch(1);
        Thread builder = new Thread(new Runnable() {
            @Override
            public void run() {
                CacheKey key = null;
                try {
                    key = parent.getIdentityMapAccessorInstance().acquireLockNoWait(
                            Long.valueOf(42L), Holder.class, false, descriptor);
                    if (key != null) {
                        key.setObject(built);
                    }
                    held.set(key);
                    builderReady.countDown();
                    assertTrue(finishBuild.await(20, TimeUnit.SECONDS));
                    built.name = "complete";
                } catch (Throwable failure) {
                    builderFailure.set(failure);
                } finally {
                    builderReady.countDown();
                    releaseOwned(key, false);
                }
            }
        });
        builder.setDaemon(true);
        Thread merger = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    MergeManager merge = startMerge();
                    Holder merged = new Holder();
                    CacheKey locked = writeLockManager().appendLock(Long.valueOf(1L), merged, descriptor, merge, parent);
                    published.set(locked);
                    CacheKey related = writeLockManager().appendLock(Long.valueOf(42L), new Holder(), descriptor, merge, parent);
                    merged.related = (Holder) related.getObject();
                    mergerThread.set(Thread.currentThread());
                    uow.releaseWriteLocks();
                    mergerFailure.set(new IllegalStateException("releaseWriteLocks returned"));
                } catch (Throwable failure) {
                    mergerFailure.set(failure);
                } finally {
                    ConcurrencyManager.removeDeferredLockManager(Thread.currentThread());
                }
            }
        });
        merger.setDaemon(true);
        builder.start();
        CacheKey early = null;
        try {
            assertTrue(builderReady.await(5, TimeUnit.SECONDS));
            merger.start();
            waitUntilMergerRegistered(merger, mergerThread, mergerFailure);
            rethrowIfSet(mergerFailure.get());
            assertTrue(ConcurrencyManager.getThreadsWaitingToReleaseDeferredLocksSnapshot().contains(mergerThread.get()));
            merger.interrupt();
            merger.join(5000);
            assertFalse(merger.isAlive());
            rethrowIfSet(builderFailure.get());
            Throwable failure = mergerFailure.get();
            assertTrue(failure instanceof ConcurrencyException);
            assertTrue(published.get().isAcquired());
            assertSame(merger, published.get().getActiveThread());
            assertNull(built.name);
            early = this.parent.getIdentityMapAccessorInstance().acquireReadLockOnCacheKeyNoWait(
                    Long.valueOf(1L), Holder.class, descriptor);
            assertNull(early);
        } finally {
            finishBuild.countDown();
            builder.join(5000);
            if (merger.getState() != Thread.State.NEW) {
                merger.join(5000);
            }
            if (early != null) {
                early.releaseReadLock();
            }
            releaseIfHeld(published.get());
            releaseIfHeld(held.get());
        }
    }

    @Test
    public void nestedMergeBreaksCycleWithBuilderDeferredOnOuterKey() throws Exception {
        this.parent = new ParentSession();
        this.uow = new UnitOfWorkImpl();
        this.uow.setParent(this.parent);
        final ClassDescriptor descriptor = holderDescriptor();
        final Holder built = new Holder();
        final AtomicReference<CacheKey> outerRef = new AtomicReference<CacheKey>();
        final AtomicReference<CacheKey> published = new AtomicReference<CacheKey>();
        final AtomicReference<CacheKey> thirdKey = new AtomicReference<CacheKey>();
        final AtomicReference<Throwable> builderFailure = new AtomicReference<Throwable>();
        final AtomicReference<Throwable> mergerFailure = new AtomicReference<Throwable>();
        final AtomicReference<Throwable> thirdFailure = new AtomicReference<Throwable>();
        final CountDownLatch outerReady = new CountDownLatch(1);
        final CountDownLatch builderReady = new CountDownLatch(1);
        final CountDownLatch thirdReady = new CountDownLatch(1);
        final CountDownLatch lookupDone = new CountDownLatch(1);
        final CountDownLatch mergeDone = new CountDownLatch(1);
        final CountDownLatch releaseOuter = new CountDownLatch(1);
        Thread builder = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    assertTrue(outerReady.await(5, TimeUnit.SECONDS));
                    CacheKey key = parent.getIdentityMapAccessorInstance().acquireDeferredLock(
                            Long.valueOf(82L), Holder.class, descriptor, true);
                    key.setObject(built);
                    parent.getIdentityMapAccessorInstance().acquireDeferredLock(
                            Long.valueOf(80L), Holder.class, descriptor, true);
                    key.releaseDeferredLock();
                    builderReady.countDown();
                    assertTrue(lookupDone.await(5, TimeUnit.SECONDS));
                    built.name = "complete";
                    key.releaseDeferredLock();
                } catch (Throwable failure) {
                    builderFailure.set(failure);
                } finally {
                    builderReady.countDown();
                    lookupDone.countDown();
                }
            }
        });
        builder.setDaemon(true);
        Thread third = new Thread(new Runnable() {
            @Override
            public void run() {
                CacheKey owned = null;
                try {
                    assertTrue(outerReady.await(5, TimeUnit.SECONDS));
                    owned = parent.getIdentityMapAccessorInstance().acquireDeferredLock(
                            Long.valueOf(83L), Holder.class, descriptor, true);
                    owned.setObject(new Holder());
                    thirdKey.set(owned);
                    parent.getIdentityMapAccessorInstance().acquireDeferredLock(
                            Long.valueOf(80L), Holder.class, descriptor, true);
                    owned.releaseDeferredLock();
                    thirdReady.countDown();
                    owned.releaseDeferredLock();
                } catch (Throwable failure) {
                    thirdFailure.set(failure);
                } finally {
                    thirdReady.countDown();
                    releaseOwned(owned, true);
                }
            }
        });
        third.setDaemon(true);
        Thread merger = new Thread(new Runnable() {
            @Override
            public void run() {
                CacheKey outer = null;
                try {
                    outer = parent.getIdentityMapAccessorInstance().acquireDeferredLock(
                            Long.valueOf(80L), Holder.class, descriptor, true);
                    outer.setObject(new Holder());
                    outerRef.set(outer);
                    outerReady.countDown();
                    assertTrue(builderReady.await(5, TimeUnit.SECONDS));
                    assertTrue(thirdReady.await(5, TimeUnit.SECONDS));
                    MergeManager merge = startMerge();
                    Holder merged = new Holder();
                    CacheKey locked = writeLockManager().appendLock(Long.valueOf(81L), merged, descriptor, merge, parent);
                    published.set(locked);
                    CacheKey related = writeLockManager().appendLock(Long.valueOf(82L), new Holder(), descriptor, merge, parent);
                    merged.related = (Holder) related.getObject();
                    lookupDone.countDown();
                    uow.releaseWriteLocks();
                    assertFree(locked);
                    assertTrue(outer.isAcquired());
                    assertEquals(1, outer.getDepth());
                    assertSame(Thread.currentThread(), outer.getActiveThread());
                    DeferredLockManager manager = ConcurrencyManager.getDeferredLockManager(Thread.currentThread());
                    assertNotNull(manager);
                    assertFalse(manager.isThreadComplete());
                    assertEquals("complete", built.name);
                    mergeDone.countDown();
                    assertTrue(releaseOuter.await(5, TimeUnit.SECONDS));
                    outer.releaseDeferredLock();
                    assertFalse(outer.isAcquired());
                } catch (Throwable failure) {
                    mergerFailure.set(failure);
                } finally {
                    outerReady.countDown();
                    lookupDone.countDown();
                    mergeDone.countDown();
                    if (outer != null && outer.isAcquired() && outer.getActiveThread() == Thread.currentThread()) {
                        outer.releaseDeferredLock();
                    }
                    ConcurrencyManager.removeDeferredLockManager(Thread.currentThread());
                }
            }
        });
        merger.setDaemon(true);
        builder.start();
        third.start();
        merger.start();
        try {
            assertTrue(mergeDone.await(5, TimeUnit.SECONDS));
            rethrowIfSet(builderFailure.get());
            rethrowIfSet(mergerFailure.get());
            rethrowIfSet(thirdFailure.get());
            assertTrue(third.isAlive());
            assertTrue(thirdKey.get().isAcquired());
            assertTrue(outerRef.get().isAcquired());
            final AtomicBoolean observedComplete = new AtomicBoolean(true);
            Thread observer = new Thread(new Runnable() {
                @Override
                public void run() {
                    DeferredLockManager manager = ConcurrencyManager.getDeferredLockManager(merger);
                    observedComplete.set(manager != null && manager.isThreadComplete());
                }
            });
            observer.start();
            observer.join(5000);
            assertFalse(observer.isAlive());
            assertFalse(observedComplete.get());
            releaseOuter.countDown();
            builder.join(5000);
            third.join(5000);
            merger.join(5000);
            assertFalse(builder.isAlive());
            assertFalse(third.isAlive());
            assertFalse(merger.isAlive());
            rethrowIfSet(builderFailure.get());
            rethrowIfSet(thirdFailure.get());
            rethrowIfSet(mergerFailure.get());
            assertFalse(outerRef.get().isAcquired());
            assertFalse(thirdKey.get().isAcquired());
        } finally {
            lookupDone.countDown();
            releaseOuter.countDown();
            builder.join(5000);
            third.join(5000);
            if (merger.getState() != Thread.State.NEW) {
                merger.join(5000);
            }
            releaseIfHeld(published.get());
            releaseIfHeld(outerRef.get());
            releaseIfHeld(thirdKey.get());
        }
    }

    @Test
    public void interruptNestedMerge_oneOuterReleaseStillDropsTheOuterKey() throws Exception {
        this.parent = new ParentSession();
        this.uow = new UnitOfWorkImpl();
        this.uow.setParent(this.parent);
        final ClassDescriptor descriptor = holderDescriptor();
        final Holder built = new Holder();
        final AtomicReference<CacheKey> outerRef = new AtomicReference<CacheKey>();
        final AtomicReference<CacheKey> published = new AtomicReference<CacheKey>();
        final AtomicReference<Throwable> builderFailure = new AtomicReference<Throwable>();
        final AtomicReference<Throwable> mergerFailure = new AtomicReference<Throwable>();
        final AtomicReference<Thread> mergerThread = new AtomicReference<Thread>();
        final AtomicBoolean singleReleaseFreedOuter = new AtomicBoolean(false);
        final CountDownLatch builderReady = new CountDownLatch(1);
        final CountDownLatch interrupted = new CountDownLatch(1);
        final CountDownLatch builderFinished = new CountDownLatch(1);
        final CountDownLatch finishBuild = new CountDownLatch(1);
        Thread builder = new Thread(new Runnable() {
            @Override
            public void run() {
                CacheKey key = null;
                try {
                    key = parent.getIdentityMapAccessorInstance().acquireLockNoWait(
                            Long.valueOf(92L), Holder.class, false, descriptor);
                    if (key != null) {
                        key.setObject(built);
                    }
                    builderReady.countDown();
                    assertTrue(finishBuild.await(20, TimeUnit.SECONDS));
                    built.name = "complete";
                } catch (Throwable failure) {
                    builderFailure.set(failure);
                } finally {
                    builderReady.countDown();
                    releaseOwned(key, false);
                    builderFinished.countDown();
                }
            }
        });
        builder.setDaemon(true);
        Thread merger = new Thread(new Runnable() {
            @Override
            public void run() {
                CacheKey outer = new CacheKey(90L);
                outer.acquireDeferredLock();
                outerRef.set(outer);
                try {
                    MergeManager merge = startMerge();
                    Holder merged = new Holder();
                    CacheKey locked = writeLockManager().appendLock(Long.valueOf(91L), merged, descriptor, merge, parent);
                    published.set(locked);
                    writeLockManager().appendLock(Long.valueOf(92L), new Holder(), descriptor, merge, parent);
                    merged.related = built;
                    mergerThread.set(Thread.currentThread());
                    try {
                        uow.releaseWriteLocks();
                        mergerFailure.set(new IllegalStateException("releaseWriteLocks returned"));
                    } catch (Throwable failure) {
                        mergerFailure.set(failure);
                    }
                    interrupted.countDown();
                    assertTrue(builderFinished.await(5, TimeUnit.SECONDS));
                    outer.releaseDeferredLock();
                    singleReleaseFreedOuter.set(!outer.isAcquired());
                } catch (Throwable failure) {
                    if (mergerFailure.get() == null) {
                        mergerFailure.set(failure);
                    }
                } finally {
                    interrupted.countDown();
                    if (outer.isAcquired() && outer.getActiveThread() == Thread.currentThread()) {
                        outer.releaseDeferredLock();
                    }
                    ConcurrencyManager.removeDeferredLockManager(Thread.currentThread());
                }
            }
        });
        merger.setDaemon(true);
        builder.start();
        try {
            assertTrue(builderReady.await(5, TimeUnit.SECONDS));
            merger.start();
            waitUntilMergerRegistered(merger, mergerThread, mergerFailure);
            rethrowIfSet(mergerFailure.get());
            merger.interrupt();
            assertTrue(interrupted.await(5, TimeUnit.SECONDS));
            final AtomicBoolean observedComplete = new AtomicBoolean(true);
            Thread observer = new Thread(new Runnable() {
                @Override
                public void run() {
                    DeferredLockManager manager = ConcurrencyManager.getDeferredLockManager(merger);
                    observedComplete.set(manager != null && manager.isThreadComplete());
                }
            });
            observer.start();
            observer.join(5000);
            assertFalse(observer.isAlive());
            assertFalse(observedComplete.get());
            DeferredLockManager manager = ConcurrencyManager.getDeferredLockManager(merger);
            assertNotNull(manager);
            assertFalse(manager.isThreadComplete());
            assertEquals(1, manager.getThreadDepth());
            assertTrue(published.get().isAcquired());
            assertTrue(outerRef.get().isAcquired());
            assertNull(built.name);
            finishBuild.countDown();
            merger.join(5000);
            builder.join(5000);
            assertFalse(merger.isAlive());
            assertFalse(builder.isAlive());
            rethrowIfSet(builderFailure.get());
            Throwable failure = mergerFailure.get();
            assertTrue(failure instanceof ConcurrencyException);
            assertTrue(singleReleaseFreedOuter.get());
            assertFalse(outerRef.get().isAcquired());
        } finally {
            finishBuild.countDown();
            builder.join(5000);
            if (merger.getState() != Thread.State.NEW) {
                merger.join(5000);
            }
            releaseIfHeld(published.get());
            releaseIfHeld(outerRef.get());
        }
    }

    @Test
    public void reacquiredNestedDependency_isNotStillTheCyclePartner() throws Exception {
        this.parent = new ParentSession();
        this.uow = new UnitOfWorkImpl();
        this.uow.setParent(this.parent);
        final ClassDescriptor descriptor = holderDescriptor();
        final Holder built = new Holder();
        final AtomicReference<CacheKey> outerRef = new AtomicReference<CacheKey>();
        final AtomicReference<CacheKey> builtKey = new AtomicReference<CacheKey>();
        final AtomicReference<Throwable> builderFailure = new AtomicReference<Throwable>();
        final AtomicReference<Throwable> mergerFailure = new AtomicReference<Throwable>();
        final CountDownLatch outerReady = new CountDownLatch(1);
        final CountDownLatch builderReady = new CountDownLatch(1);
        final CountDownLatch lookupDone = new CountDownLatch(1);
        final CountDownLatch mergeDone = new CountDownLatch(1);
        final CountDownLatch reacquire = new CountDownLatch(1);
        final CountDownLatch holdingAgain = new CountDownLatch(1);
        final CountDownLatch releaseOuter = new CountDownLatch(1);
        Thread builder = new Thread(new Runnable() {
            @Override
            public void run() {
                CacheKey key = null;
                try {
                    assertTrue(outerReady.await(5, TimeUnit.SECONDS));
                    key = parent.getIdentityMapAccessorInstance().acquireDeferredLock(
                            Long.valueOf(112L), Holder.class, descriptor, true);
                    builtKey.set(key);
                    key.setObject(built);
                    parent.getIdentityMapAccessorInstance().acquireDeferredLock(
                            Long.valueOf(110L), Holder.class, descriptor, true);
                    key.releaseDeferredLock();
                    builderReady.countDown();
                    assertTrue(lookupDone.await(5, TimeUnit.SECONDS));
                    built.name = "complete";
                    key.releaseDeferredLock();
                    assertTrue(reacquire.await(5, TimeUnit.SECONDS));
                    key = parent.getIdentityMapAccessorInstance().acquireDeferredLock(
                            Long.valueOf(112L), Holder.class, descriptor, true);
                    builtKey.set(key);
                    parent.getIdentityMapAccessorInstance().acquireDeferredLock(
                            Long.valueOf(110L), Holder.class, descriptor, true);
                    key.releaseDeferredLock();
                    holdingAgain.countDown();
                    key.releaseDeferredLock();
                } catch (Throwable failure) {
                    builderFailure.set(failure);
                } finally {
                    builderReady.countDown();
                    holdingAgain.countDown();
                    releaseOwned(key, true);
                }
            }
        });
        builder.setDaemon(true);
        Thread merger = new Thread(new Runnable() {
            @Override
            public void run() {
                CacheKey outer = null;
                try {
                    outer = parent.getIdentityMapAccessorInstance().acquireDeferredLock(
                            Long.valueOf(110L), Holder.class, descriptor, true);
                    outer.setObject(new Holder());
                    outerRef.set(outer);
                    outerReady.countDown();
                    assertTrue(builderReady.await(5, TimeUnit.SECONDS));
                    MergeManager merge = startMerge();
                    Holder merged = new Holder();
                    CacheKey locked = writeLockManager().appendLock(Long.valueOf(111L), merged, descriptor, merge, parent);
                    CacheKey related = writeLockManager().appendLock(Long.valueOf(112L), new Holder(), descriptor, merge, parent);
                    merged.related = (Holder) related.getObject();
                    lookupDone.countDown();
                    uow.releaseWriteLocks();
                    assertFree(locked);
                    assertEquals("complete", built.name);
                    assertTrue(outer.isAcquired());
                    mergeDone.countDown();
                    assertTrue(releaseOuter.await(5, TimeUnit.SECONDS));
                    outer.releaseDeferredLock();
                } catch (Throwable failure) {
                    mergerFailure.set(failure);
                } finally {
                    outerReady.countDown();
                    lookupDone.countDown();
                    mergeDone.countDown();
                    if (outer != null && outer.isAcquired() && outer.getActiveThread() == Thread.currentThread()) {
                        outer.releaseDeferredLock();
                    }
                    ConcurrencyManager.removeDeferredLockManager(Thread.currentThread());
                }
            }
        });
        merger.setDaemon(true);
        builder.start();
        merger.start();
        try {
            assertTrue(mergeDone.await(5, TimeUnit.SECONDS));
            rethrowIfSet(builderFailure.get());
            rethrowIfSet(mergerFailure.get());
            reacquire.countDown();
            assertTrue(holdingAgain.await(5, TimeUnit.SECONDS));
            long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (!ConcurrencyManager.getThreadsWaitingToReleaseDeferredLocksSnapshot().contains(builder)) {
                if (builderFailure.get() != null || System.nanoTime() > limit) {
                    break;
                }
                Thread.yield();
            }
            rethrowIfSet(builderFailure.get());
            assertTrue(ConcurrencyManager.getThreadsWaitingToReleaseDeferredLocksSnapshot().contains(builder));
            assertTrue(builtKey.get().isAcquired());
            assertSame(builder, builtKey.get().getActiveThread());
            assertTrue(outerRef.get().isAcquired());
            releaseOuter.countDown();
            builder.join(5000);
            merger.join(5000);
            assertFalse(builder.isAlive());
            assertFalse(merger.isAlive());
            rethrowIfSet(builderFailure.get());
            rethrowIfSet(mergerFailure.get());
            assertFalse(builtKey.get().isAcquired());
            assertFalse(outerRef.get().isAcquired());
        } finally {
            reacquire.countDown();
            releaseOuter.countDown();
            builder.join(5000);
            if (merger.getState() != Thread.State.NEW) {
                merger.join(5000);
            }
            releaseIfHeld(outerRef.get());
            releaseIfHeld(builtKey.get());
        }
    }

    @Test
    public void outerDeferredKeyDoesNotStallNestedWaitForB() throws Exception {
        this.parent = new ParentSession();
        this.uow = new UnitOfWorkImpl();
        this.uow.setParent(this.parent);
        final ClassDescriptor descriptor = holderDescriptor();
        final Holder built = new Holder();
        final AtomicReference<CacheKey> outerRef = new AtomicReference<CacheKey>();
        final AtomicReference<CacheKey> parkedRef = new AtomicReference<CacheKey>();
        final AtomicReference<Throwable> builderFailure = new AtomicReference<Throwable>();
        final AtomicReference<Throwable> ownerFailure = new AtomicReference<Throwable>();
        final AtomicReference<Throwable> mergerFailure = new AtomicReference<Throwable>();
        final CountDownLatch anchorReady = new CountDownLatch(1);
        final CountDownLatch ownerHoldsParked = new CountDownLatch(1);
        final CountDownLatch parkedOnManager = new CountDownLatch(1);
        final CountDownLatch ownerWaiting = new CountDownLatch(1);
        final CountDownLatch builderHolds = new CountDownLatch(1);
        final CountDownLatch lookupDone = new CountDownLatch(1);
        final CountDownLatch mergeDone = new CountDownLatch(1);
        final CountDownLatch releaseAnchor = new CountDownLatch(1);
        Thread owner = new Thread(new Runnable() {
            @Override
            public void run() {
                CacheKey parked = null;
                try {
                    assertTrue(anchorReady.await(5, TimeUnit.SECONDS));
                    parked = parent.getIdentityMapAccessorInstance().acquireDeferredLock(
                            Long.valueOf(121L), Holder.class, descriptor, true);
                    parked.setObject(new Holder());
                    parkedRef.set(parked);
                    ownerHoldsParked.countDown();
                    assertTrue(parkedOnManager.await(5, TimeUnit.SECONDS));
                    parent.getIdentityMapAccessorInstance().acquireDeferredLock(
                            Long.valueOf(120L), Holder.class, descriptor, true);
                    parked.releaseDeferredLock();
                    ownerWaiting.countDown();
                    parked.releaseDeferredLock();
                } catch (Throwable failure) {
                    ownerFailure.set(failure);
                } finally {
                    ownerHoldsParked.countDown();
                    ownerWaiting.countDown();
                    releaseOwned(parked, true);
                }
            }
        });
        owner.setDaemon(true);
        Thread builder = new Thread(new Runnable() {
            @Override
            public void run() {
                CacheKey key = null;
                try {
                    assertTrue(ownerWaiting.await(5, TimeUnit.SECONDS));
                    key = parent.getIdentityMapAccessorInstance().acquireDeferredLock(
                            Long.valueOf(122L), Holder.class, descriptor, true);
                    key.setObject(built);
                    builderHolds.countDown();
                    assertTrue(lookupDone.await(5, TimeUnit.SECONDS));
                    built.name = "complete";
                    parent.getIdentityMapAccessorInstance().acquireDeferredLock(
                            Long.valueOf(120L), Holder.class, descriptor, true);
                    key.releaseDeferredLock();
                    key.releaseDeferredLock();
                } catch (Throwable failure) {
                    builderFailure.set(failure);
                } finally {
                    builderHolds.countDown();
                    releaseOwned(key, true);
                }
            }
        });
        builder.setDaemon(true);
        Thread merger = new Thread(new Runnable() {
            @Override
            public void run() {
                CacheKey anchor = null;
                try {
                    anchor = parent.getIdentityMapAccessorInstance().acquireDeferredLock(
                            Long.valueOf(120L), Holder.class, descriptor, true);
                    anchor.setObject(new Holder());
                    outerRef.set(anchor);
                    anchorReady.countDown();
                    assertTrue(ownerHoldsParked.await(5, TimeUnit.SECONDS));
                    parent.getIdentityMapAccessorInstance().acquireDeferredLock(
                            Long.valueOf(121L), Holder.class, descriptor, true);
                    anchor.releaseDeferredLock();
                    parkedOnManager.countDown();
                    assertTrue(ownerWaiting.await(5, TimeUnit.SECONDS));
                    assertTrue(builderHolds.await(5, TimeUnit.SECONDS));
                    MergeManager merge = startMerge();
                    Holder merged = new Holder();
                    CacheKey locked = writeLockManager().appendLock(Long.valueOf(123L), merged, descriptor, merge, parent);
                    CacheKey related = writeLockManager().appendLock(Long.valueOf(122L), new Holder(), descriptor, merge, parent);
                    merged.related = (Holder) related.getObject();
                    DeferredLockManager manager = ConcurrencyManager.getDeferredLockManager(Thread.currentThread());
                    assertNotNull(manager);
                    assertTrue(containsIdentity(manager.getDeferredLocks(), parkedRef.get()));
                    lookupDone.countDown();
                    uow.releaseWriteLocks();
                    assertFree(locked);
                    assertEquals("complete", built.name);
                    assertTrue(anchor.isAcquired());
                    assertTrue(parkedRef.get().isAcquired());
                    assertSame(owner, parkedRef.get().getActiveThread());
                    mergeDone.countDown();
                    assertTrue(releaseAnchor.await(5, TimeUnit.SECONDS));
                    anchor.releaseDeferredLock();
                } catch (Throwable failure) {
                    mergerFailure.set(failure);
                } finally {
                    anchorReady.countDown();
                    parkedOnManager.countDown();
                    lookupDone.countDown();
                    mergeDone.countDown();
                    if (anchor != null && anchor.isAcquired() && anchor.getActiveThread() == Thread.currentThread()) {
                        anchor.releaseDeferredLock();
                    }
                    ConcurrencyManager.removeDeferredLockManager(Thread.currentThread());
                }
            }
        });
        merger.setDaemon(true);
        owner.start();
        builder.start();
        merger.start();
        try {
            assertTrue(mergeDone.await(5, TimeUnit.SECONDS));
            rethrowIfSet(ownerFailure.get());
            rethrowIfSet(builderFailure.get());
            rethrowIfSet(mergerFailure.get());
            assertTrue(owner.isAlive());
            assertTrue(outerRef.get().isAcquired());
            assertTrue(parkedRef.get().isAcquired());
            releaseAnchor.countDown();
            owner.join(5000);
            builder.join(5000);
            merger.join(5000);
            assertFalse(owner.isAlive());
            assertFalse(builder.isAlive());
            assertFalse(merger.isAlive());
            rethrowIfSet(ownerFailure.get());
            rethrowIfSet(builderFailure.get());
            rethrowIfSet(mergerFailure.get());
            assertFalse(outerRef.get().isAcquired());
            assertFalse(parkedRef.get().isAcquired());
        } finally {
            releaseAnchor.countDown();
            owner.join(5000);
            builder.join(5000);
            if (merger.getState() != Thread.State.NEW) {
                merger.join(5000);
            }
            releaseIfHeld(outerRef.get());
            releaseIfHeld(parkedRef.get());
        }
    }

    @Test
    public void nestedOwnerDeferredAcquire_doesNotKeepExtraWriteDepth() {
        MergeManager merge = startMerge();
        CacheKey key = new CacheKey(43L);
        key.acquire();
        merge.getAcquiredLocks().add(key);
        writeLockManager().transitionToDeferredLocks(merge);
        assertEquals(1, key.getDepth());
        key.acquireDeferredLock();
        assertEquals(2, key.getDepth());
        key.releaseDeferredLock();
        assertEquals(1, key.getDepth());
        DeferredLockManager manager = ConcurrencyManager.getDeferredLockManager(Thread.currentThread());
        assertNotNull(manager);
        assertEquals(1, countIdentity(manager.getActiveLocks(), key));
        this.uow.releaseWriteLocks();
        assertFree(key);
        assertNull(ConcurrencyManager.getDeferredLockManager(Thread.currentThread()));
    }

    @Test
    public void finishedDeferredPair_leavesOuterManagerAndOuterKey() throws Exception {
        this.parent = new ParentSession();
        this.uow = new UnitOfWorkImpl();
        this.uow.setParent(this.parent);
        final ClassDescriptor descriptor = holderDescriptor();
        final Holder built = new Holder();
        final AtomicReference<CacheKey> held = new AtomicReference<CacheKey>();
        final AtomicReference<CacheKey> outerRef = new AtomicReference<CacheKey>();
        final AtomicReference<Throwable> builderFailure = new AtomicReference<Throwable>();
        final AtomicReference<Throwable> mergerFailure = new AtomicReference<Throwable>();
        final AtomicReference<Thread> mergerThread = new AtomicReference<Thread>();
        final CountDownLatch builderReady = new CountDownLatch(1);
        final CountDownLatch finishBuild = new CountDownLatch(1);
        Thread builder = new Thread(new Runnable() {
            @Override
            public void run() {
                CacheKey key = null;
                try {
                    key = parent.getIdentityMapAccessorInstance().acquireLockNoWait(
                            Long.valueOf(52L), Holder.class, false, descriptor);
                    if (key != null) {
                        key.setObject(built);
                    }
                    held.set(key);
                    builderReady.countDown();
                    assertTrue(finishBuild.await(20, TimeUnit.SECONDS));
                    built.name = "complete";
                } catch (Throwable failure) {
                    builderFailure.set(failure);
                } finally {
                    builderReady.countDown();
                    releaseOwned(key, false);
                }
            }
        });
        builder.setDaemon(true);
        Thread merger = new Thread(new Runnable() {
            @Override
            public void run() {
                CacheKey outer = new CacheKey(50L);
                outer.acquireDeferredLock();
                outerRef.set(outer);
                try {
                    MergeManager merge = startMerge();
                    Holder merged = new Holder();
                    CacheKey locked = writeLockManager().appendLock(Long.valueOf(51L), merged, descriptor, merge, parent);
                    CacheKey related = writeLockManager().appendLock(Long.valueOf(52L), new Holder(), descriptor, merge, parent);
                    assertSame(held.get(), related);
                    merged.related = (Holder) related.getObject();
                    DeferredLockManager manager = ConcurrencyManager.getDeferredLockManager(Thread.currentThread());
                    assertNotNull(manager);
                    assertTrue(containsIdentity(manager.getDeferredLocks(), held.get()));
                    mergerThread.set(Thread.currentThread());
                    uow.releaseWriteLocks();
                    assertSame(manager, ConcurrencyManager.getDeferredLockManager(Thread.currentThread()));
                    assertFalse(containsIdentity(manager.getDeferredLocks(), held.get()));
                    assertTrue(outer.isAcquired());
                    assertEquals(1, outer.getDepth());
                    assertSame(Thread.currentThread(), outer.getActiveThread());
                    assertTrue(containsIdentity(manager.getActiveLocks(), outer));
                    assertEquals(1, manager.getThreadDepth());
                    assertFree(locked);
                } catch (Throwable failure) {
                    mergerFailure.set(failure);
                } finally {
                    if (outer.isAcquired() && outer.getActiveThread() == Thread.currentThread()) {
                        outer.releaseDeferredLock();
                    }
                    ConcurrencyManager.removeDeferredLockManager(Thread.currentThread());
                }
            }
        });
        merger.setDaemon(true);
        builder.start();
        CacheKey early = null;
        try {
            assertTrue(builderReady.await(5, TimeUnit.SECONDS));
            assertNotNull(held.get());
            merger.start();
            waitUntilMergerRegistered(merger, mergerThread, mergerFailure);
            rethrowIfSet(mergerFailure.get());
            assertTrue(ConcurrencyManager.getThreadsWaitingToReleaseDeferredLocksSnapshot().contains(mergerThread.get()));
            assertTrue(outerRef.get().isAcquired());
            assertSame(merger, outerRef.get().getActiveThread());
            assertSame(builder, held.get().getActiveThread());
            early = this.parent.getIdentityMapAccessorInstance().acquireReadLockOnCacheKeyNoWait(
                    Long.valueOf(51L), Holder.class, descriptor);
            assertNull(early);
            finishBuild.countDown();
            builder.join(5000);
            merger.join(5000);
            assertFalse(builder.isAlive());
            assertFalse(merger.isAlive());
            rethrowIfSet(builderFailure.get());
            rethrowIfSet(mergerFailure.get());
            CacheKey read = this.parent.getIdentityMapAccessorInstance().acquireReadLockOnCacheKeyNoWait(
                    Long.valueOf(51L), Holder.class, descriptor);
            assertNotNull(read);
            try {
                Holder visible = (Holder) read.getObject();
                assertSame(built, visible.related);
                assertEquals("complete", visible.related.name);
            } finally {
                read.releaseReadLock();
            }
        } finally {
            finishBuild.countDown();
            builder.join(5000);
            if (merger.getState() != Thread.State.NEW) {
                merger.join(5000);
            }
            if (early != null) {
                early.releaseReadLock();
            }
            releaseIfHeld(outerRef.get());
            releaseIfHeld(held.get());
        }
    }

    @Test
    public void nestedFirstWriteLock_staysUntilOutermostRelease() {
        CacheKey parentKey = new CacheKey(53L);
        CacheKey related = new CacheKey(54L);
        parentKey.acquireDeferredLock();
        try {
            related.acquireDeferredLock();
            assertEquals(1, related.getDepth());
            related.releaseDeferredLock();
            assertEquals(1, related.getDepth());
            assertSame(Thread.currentThread(), related.getActiveThread());
            DeferredLockManager manager = ConcurrencyManager.getDeferredLockManager(Thread.currentThread());
            assertNotNull(manager);
            assertEquals(1, manager.getThreadDepth());
            assertTrue(containsIdentity(manager.getActiveLocks(), related));
            assertTrue(containsIdentity(manager.getActiveLocks(), parentKey));
            parentKey.releaseDeferredLock();
            assertFree(related);
            assertFree(parentKey);
            assertNull(ConcurrencyManager.getDeferredLockManager(Thread.currentThread()));
        } finally {
            releaseIfHeld(related);
            releaseIfHeld(parentKey);
        }
    }

    @Test
    public void retiredId_doesNotRemoveMapEntryWhileDepthRemains() {
        MergeManager merge = startMerge();
        CountingRemovalKey key = new CountingRemovalKey(44L);
        key.acquire();
        merge.getAcquiredLocks().add(key);
        key.release();
        key.acquire();
        this.uow.releaseWriteLocks();
        assertEquals(0, key.removals);
        assertEquals(1, key.getDepth());
        key.release();

        MergeManager second = startMerge();
        CountingRemovalKey only = new CountingRemovalKey(45L);
        only.acquire();
        second.getAcquiredLocks().add(only);
        this.uow.releaseWriteLocks();
        assertEquals(1, only.removals);
        assertEquals(0, only.getDepth());
    }

    @Test
    public void repeatedAdd_registersOneAcquisition() {
        MergeManager merge = startMerge();
        CacheKey key = new CacheKey(46L);
        key.acquire();
        assertTrue(merge.getAcquiredLocks().add(key));
        assertFalse(merge.getAcquiredLocks().add(key));
        assertEquals(1, merge.getAcquiredLocks().size());
        writeLockManager().transitionToDeferredLocks(merge);
        DeferredLockManager manager = ConcurrencyManager.getDeferredLockManager(Thread.currentThread());
        assertNotNull(manager);
        assertEquals(1, manager.getThreadDepth());
        assertEquals(1, countIdentity(manager.getActiveLocks(), key));
        this.uow.releaseWriteLocks();
        assertFree(key);
        assertNull(ConcurrencyManager.getDeferredLockManager(Thread.currentThread()));
    }

    @Test
    public void isolatedAdd_recordsTheIdThisThreadAcquired() throws Exception {
        final CacheKey key = new CacheKey(47L, null, null, 0L, true);
        final CountDownLatch bHolding = new CountDownLatch(1);
        final CountDownLatch aAdded = new CountDownLatch(1);
        final CountDownLatch bAdded = new CountDownLatch(1);
        final CountDownLatch aReleased = new CountDownLatch(1);
        final AtomicInteger depthAfterB = new AtomicInteger(-1);
        MergeManager mergeA = startMerge();
        Thread b = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    key.acquire();
                    bHolding.countDown();
                    if (!aAdded.await(5, TimeUnit.SECONDS)) {
                        return;
                    }
                    MergeManager mergeB = new MergeManager(uow);
                    mergeB.setLockThread(Thread.currentThread());
                    mergeB.getAcquiredLocks().add(key);
                    bAdded.countDown();
                    if (!aReleased.await(5, TimeUnit.SECONDS)) {
                        return;
                    }
                    writeLockManager().releaseAllAcquiredLocks(mergeB);
                    depthAfterB.set(key.getDepth());
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
            }
        });
        b.setDaemon(true);
        key.acquire();
        b.start();
        try {
            assertTrue(bHolding.await(5, TimeUnit.SECONDS));
            mergeA.getAcquiredLocks().add(key);
            aAdded.countDown();
            assertTrue(bAdded.await(5, TimeUnit.SECONDS));
            this.uow.releaseWriteLocks();
            aReleased.countDown();
            b.join(5000);
            assertFalse(b.isAlive());
            assertEquals(0, depthAfterB.get());
            assertEquals(0, key.getDepth());
        } finally {
            aAdded.countDown();
            aReleased.countDown();
            b.join(5000);
            if (key.isAcquired()) {
                while (key.getDepth() > 0) {
                    key.release();
                }
            }
        }
    }

    @Test
    public void isolatedKey_isReleasedOnce() {
        CacheKey key = new CacheKey(13L, null, null, 0L, true);
        key.acquire();
        assertTrue(key.isIsolated());
        MergeManager firstMerge = startMerge();
        firstMerge.getAcquiredLocks().add(key);
        this.uow.releaseWriteLocks();
        assertEquals(0, key.getDepth());
        assertFalse(key.isAcquired());

        MergeManager secondMerge = startMerge();
        key.acquire();
        secondMerge.getAcquiredLocks().add(key);
        key.release();
        key.acquire();
        this.uow.releaseWriteLocks();
        assertEquals(1, key.getDepth());
        key.release();
    }

    @Test
    public void retiredRegistration_detachesActiveLock_andKeepsReacquire() throws InterruptedException {
        CacheKey outer = new CacheKey(14L);
        outer.acquireDeferredLock();
        try {
            MergeManager merge = startMerge();
            CacheKey inner = new CacheKey(15L);
            inner.acquire();
            merge.getAcquiredLocks().add(inner);
            writeLockManager().transitionToDeferredLocks(merge);
            inner.release();
            inner.acquire();

            this.uow.releaseWriteLocks();

            DeferredLockManager manager = ConcurrencyManager.getDeferredLockManager(Thread.currentThread());
            assertNotNull(manager);
            assertFalse(containsIdentity(manager.getActiveLocks(), inner));
            assertEquals(1, inner.getDepth());
            assertFalse(acquiredByOtherThread(inner));
            inner.release();
            assertOtherThreadAcquires(inner);
            assertTrue(outer.isAcquired());
            assertOuterStillHeld(outer);
        } finally {
            releaseIfHeld(outer);
            ConcurrencyManager.removeDeferredLockManager(Thread.currentThread());
        }
    }

    private void assertReaderSeesBuilderCompletion(final boolean viaChangeSet, final boolean deferredBuilder,
            final boolean finishEarly) throws Exception {
        this.parent = new ParentSession();
        if (viaChangeSet) {
            this.uow = new PendingUnitOfWork(this.parent);
        } else {
            this.uow = new UnitOfWorkImpl();
            this.uow.setParent(this.parent);
        }
        final ClassDescriptor descriptor = holderDescriptor();
        final Holder built = new Holder();
        final AtomicReference<CacheKey> held = new AtomicReference<CacheKey>();
        final AtomicReference<Throwable> builderFailure = new AtomicReference<Throwable>();
        final AtomicReference<Throwable> mergerFailure = new AtomicReference<Throwable>();
        final AtomicReference<Thread> mergerThread = new AtomicReference<Thread>();
        final CountDownLatch builderReady = new CountDownLatch(1);
        final CountDownLatch builderDone = new CountDownLatch(1);
        final CountDownLatch finishBuild = new CountDownLatch(1);
        Thread builder = new Thread(new Runnable() {
            @Override
            public void run() {
                CacheKey key = null;
                try {
                    if (deferredBuilder) {
                        key = parent.getIdentityMapAccessorInstance().acquireDeferredLock(
                                Long.valueOf(42L), Holder.class, descriptor, true);
                    } else {
                        key = parent.getIdentityMapAccessorInstance().acquireLockNoWait(
                                Long.valueOf(42L), Holder.class, false, descriptor);
                    }
                    if (key != null) {
                        key.setObject(built);
                    }
                    held.set(key);
                    builderReady.countDown();
                    // The lookup must observe the hold. finishEarly releases only after that lookup.
                    assertTrue(finishBuild.await(20, TimeUnit.SECONDS));
                    built.name = "complete";
                } catch (Throwable failure) {
                    builderFailure.set(failure);
                } finally {
                    builderReady.countDown();
                    releaseOwned(key, deferredBuilder);
                    builderDone.countDown();
                }
            }
        });
        builder.setDaemon(true);
        Thread merger = new Thread(new Runnable() {
            @Override
            public void run() {
                CacheKey mine = null;
                try {
                    MergeManager merge = startMerge();
                    mine = new CacheKey(41L);
                    mine.acquire();
                    merge.getAcquiredLocks().add(mine);
                    Holder merged = new Holder();
                    CacheKey locked = writeLockManager().appendLock(Long.valueOf(1L), merged, descriptor, merge, parent);
                    if (viaChangeSet) {
                        ObjectChangeSet change = new ObjectChangeSet();
                        change.setDescriptor(descriptor);
                        change.setId(Long.valueOf(42L));
                        merged.related = (Holder) change.getTargetVersionOfSourceObject(merge, parent);
                    } else {
                        CacheKey related = writeLockManager().appendLock(Long.valueOf(42L), new Holder(), descriptor, merge, parent);
                        assertSame(held.get(), related);
                        merged.related = (Holder) related.getObject();
                    }
                    assertSame(built, merged.related);
                    assertTrue(merge.isTransitionedToDeferredLocks());
                    DeferredLockManager manager = ConcurrencyManager.getDeferredLockManager(Thread.currentThread());
                    assertNotNull(manager);
                    assertTrue(containsIdentity(manager.getDeferredLocks(), held.get()));
                    if (finishEarly) {
                        finishBuild.countDown();
                        assertTrue(builderDone.await(5, TimeUnit.SECONDS));
                    }
                    mergerThread.set(Thread.currentThread());
                    uow.releaseWriteLocks();
                    assertNull(ConcurrencyManager.getDeferredLockManager(Thread.currentThread()));
                    assertFree(mine);
                    assertFree(locked);
                } catch (Throwable failure) {
                    mergerFailure.set(failure);
                } finally {
                    if (mine != null && mine.isAcquired() && mine.getActiveThread() == Thread.currentThread()) {
                        mine.release();
                    }
                    ConcurrencyManager.removeDeferredLockManager(Thread.currentThread());
                }
            }
        });
        merger.setDaemon(true);
        builder.start();
        CacheKey early = null;
        try {
            assertTrue(builderReady.await(5, TimeUnit.SECONDS));
            assertNotNull(held.get());
            rethrowIfSet(builderFailure.get());
            merger.start();
            if (finishEarly) {
                merger.join(5000);
                assertFalse("Merge did not return after the builder finished", merger.isAlive());
                rethrowIfSet(builderFailure.get());
                rethrowIfSet(mergerFailure.get());
            } else {
                waitUntilMergerRegistered(merger, mergerThread, mergerFailure);
                rethrowIfSet(mergerFailure.get());
                assertNotNull(mergerThread.get());
                assertTrue(ConcurrencyManager.getThreadsWaitingToReleaseDeferredLocksSnapshot().contains(mergerThread.get()));
                assertSame(builder, held.get().getActiveThread());
                assertTrue(held.get().isAcquired());
                early = this.parent.getIdentityMapAccessorInstance().acquireReadLockOnCacheKeyNoWait(
                        Long.valueOf(1L), Holder.class, descriptor);
                assertNull(early);
                finishBuild.countDown();
                builder.join(5000);
                merger.join(5000);
                assertFalse(builder.isAlive());
                assertFalse(merger.isAlive());
                rethrowIfSet(builderFailure.get());
                rethrowIfSet(mergerFailure.get());
            }
            CacheKey read = this.parent.getIdentityMapAccessorInstance().acquireReadLockOnCacheKeyNoWait(
                    Long.valueOf(1L), Holder.class, descriptor);
            assertNotNull(read);
            try {
                Holder visible = (Holder) read.getObject();
                assertSame(built, visible.related);
                assertEquals("complete", visible.related.name);
            } finally {
                read.releaseReadLock();
            }
            assertFalse(held.get().isAcquired());
        } finally {
            finishBuild.countDown();
            builderDone.countDown();
            builder.join(5000);
            if (merger.getState() != Thread.State.NEW) {
                merger.join(5000);
            }
            if (early != null) {
                early.releaseReadLock();
            }
            releaseIfHeld(held.get());
        }
    }

    private Thread waitUntilMergerRegistered(Thread merger, AtomicReference<Thread> mergerThread,
            AtomicReference<Throwable> mergerFailure) {
        long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (merger.isAlive() && (mergerThread.get() == null
                || !ConcurrencyManager.getThreadsWaitingToReleaseDeferredLocksSnapshot().contains(mergerThread.get()))) {
            if (mergerFailure.get() != null) {
                return mergerThread.get();
            }
            if (System.nanoTime() > limit) {
                fail("Merge did not register as waiting for the builder");
            }
            Thread.yield();
        }
        return mergerThread.get();
    }

    private static ClassDescriptor holderDescriptor() {
        ClassDescriptor descriptor = new ClassDescriptor();
        descriptor.setJavaClass(Holder.class);
        descriptor.setIdentityMapClass(FullIdentityMap.class);
        descriptor.setIdentityMapSize(32);
        return descriptor;
    }

    private static void releaseOwned(CacheKey key, boolean deferredBuilder) {
        if (key == null || key.getActiveThread() != Thread.currentThread()) {
            return;
        }
        if (deferredBuilder) {
            key.releaseDeferredLock();
        } else if (key.isAcquired()) {
            key.release();
        }
    }

    private MergeManager startMerge() {
        if (this.parent == null) {
            this.parent = new ParentSession();
            this.uow = new UnitOfWorkImpl();
            this.uow.setParent(this.parent);
        }
        MergeManager merge = new MergeManager(this.uow);
        merge.setLockThread(Thread.currentThread());
        this.uow.setMergeManager(merge);
        return merge;
    }

    private WriteLockManager writeLockManager() {
        return this.parent.getIdentityMapAccessorInstance().getWriteLockManager();
    }

    private static void assertOuterStillHeld(CacheKey outer) throws InterruptedException {
        assertTrue(outer.isAcquired());
        assertEquals(1, outer.getDepth());
        assertSame(Thread.currentThread(), outer.getActiveThread());
        DeferredLockManager manager = ConcurrencyManager.getDeferredLockManager(Thread.currentThread());
        assertNotNull(manager);
        assertEquals(1, manager.getThreadDepth());
        assertTrue(containsIdentity(manager.getActiveLocks(), outer));
        assertFalse(acquiredByOtherThread(outer));
    }

    private static void assertFree(CacheKey key) {
        assertFalse(key.isAcquired());
        assertEquals(0, key.getDepth());
        assertNull(key.getActiveThread());
    }

    private static int countIdentity(Vector<ConcurrencyManager> locks, ConcurrencyManager key) {
        int count = 0;
        for (ConcurrencyManager entry : locks) {
            if (entry == key) {
                count++;
            }
        }
        return count;
    }

    private static boolean containsIdentity(Vector<ConcurrencyManager> locks, ConcurrencyManager key) {
        for (ConcurrencyManager entry : locks) {
            if (entry == key) {
                return true;
            }
        }
        return false;
    }

    private static boolean acquiredByOtherThread(final CacheKey key) throws InterruptedException {
        final boolean[] acquired = new boolean[] {false};
        Thread competitor = new Thread(new Runnable() {
            @Override
            public void run() {
                acquired[0] = key.acquireNoWait();
            }
        });
        competitor.setDaemon(true);
        competitor.start();
        competitor.join(5000);
        assertFalse(competitor.isAlive());
        return acquired[0];
    }

    private static void assertOtherThreadAcquires(final CacheKey key) throws InterruptedException {
        final boolean[] acquired = new boolean[] {false};
        Thread competitor = new Thread(new Runnable() {
            @Override
            public void run() {
                acquired[0] = key.acquireNoWait();
                if (acquired[0]) {
                    key.release();
                }
            }
        });
        competitor.setDaemon(true);
        competitor.start();
        competitor.join(5000);
        assertFalse(competitor.isAlive());
        assertTrue(acquired[0]);
    }

    private static void releaseIfHeld(CacheKey key) {
        if (key != null && key.isAcquired()) {
            key.release();
        }
        ConcurrencyManager.removeDeferredLockManager(Thread.currentThread());
    }

    private static void rethrowIfSet(Throwable failure) throws Exception {
        if (failure == null) {
            return;
        }
        if (failure instanceof Error) {
            throw (Error) failure;
        }
        if (failure instanceof Exception) {
            throw (Exception) failure;
        }
        throw new Exception(failure);
    }

    private static final class ParentSession extends AbstractSession {
    }

    private static final class PendingUnitOfWork extends UnitOfWorkImpl {
        private PendingUnitOfWork(ParentSession session) {
            setParent(session);
            setLifecycle(MergePending);
        }
    }

    private static final class Holder {
        private Holder related;
        private String name;
    }

    private static final class CountingRemovalKey extends CacheKey {
        private int removals;

        private CountingRemovalKey(Object primaryKey) {
            super(primaryKey);
        }

        @Override
        public Object removeFromOwningMap() {
            this.removals++;
            return null;
        }
    }

    private static final class CountingKey extends CacheKey {
        private int decrements;

        private CountingKey(Object primaryKey) {
            super(primaryKey);
        }

        @Override
        protected void onWriteLockDecrement() {
            this.decrements++;
            super.onWriteLockDecrement();
        }
    }

    private static final class ThrowingKey extends CacheKey {
        private ThrowingKey(Object primaryKey) {
            super(primaryKey);
        }

        @Override
        protected void onWriteLockDecrement() {
            throw new IllegalStateException("middle");
        }
    }
}
