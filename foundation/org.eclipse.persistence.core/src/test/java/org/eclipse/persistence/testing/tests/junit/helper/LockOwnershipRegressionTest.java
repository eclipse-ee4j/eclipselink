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
import java.util.concurrent.atomic.AtomicInteger;

import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.exceptions.OptimisticLockException;
import org.eclipse.persistence.exceptions.ValidationException;
import org.eclipse.persistence.internal.helper.ConcurrencyManager;
import org.eclipse.persistence.internal.helper.WriteLockManager;
import org.eclipse.persistence.internal.identitymaps.CacheKey;
import org.eclipse.persistence.internal.identitymaps.FullIdentityMap;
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

    @Test public void emptyPlaceholderCannotDiscardAConcurrentWrite() {
        Object published = new Value();
        class MapWithCheckpoint extends FullIdentityMap {
            boolean wrote;
            MapWithCheckpoint() { super(8, null, null, false); }
            @Override public Object remove(CacheKey key) {
                // Schedule a real competing writer exactly at the start of removal.
                wrote = onWorker(() -> {
                    CacheKey other = acquireLockNoWait(key.getKey(), false);
                    if (other == null) return false;
                    try { other.setObject(published); } finally { other.release(); }
                    return true;
                });
                return super.remove(key);
            }
        }
        MapWithCheckpoint map = new MapWithCheckpoint();
        MergeManager merge = begin();
        merge.getAcquiredLocks().add(map.acquireLockNoWait(1L, true));
        uow.releaseWriteLocks();
        if (map.wrote) {
            assertSame("A competing writer populated the entry, but cleanup discarded it", published, map.get(1L));
        } else {
            assertNull("An empty placeholder must be removed", map.getCacheKey(1L, false));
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
        outer.releaseDeferredLock();
        assertEquals(0, outer.getDepth());
        assertEquals(0, inner.getDepth());
    }

    @Test public void deferredReadThenAppendOfSameKeyDoesNotOrphanTheFirstHold() {
        MergeManager merge = begin();
        ClassDescriptor d = descriptor();
        locks.appendLock(1L, new Value(), d, merge, parent);
        locks.transitionToDeferredLocks(merge);
        CacheKey key = parent.getIdentityMapAccessorInstance().acquireDeferredLock(2L, Value.class, d, true);
        Value value = new Value();
        key.setObject(value);
        key.releaseDeferredLock();
        assertEquals(1, key.getDepth());
        assertSame(key, locks.appendLock(2L, value, d, merge, parent));
        assertEquals(2, key.getDepth());
        uow.releaseWriteLocks();
        assertTrue("After cleanup another writer must be able to acquire the key", onWorker(() -> {
            if (!key.acquireNoWait()) return false;
            key.release();
            return true;
        }));
        assertEquals(0, key.getDepth());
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
            try {
                outer.releaseDeferredLock();
            } catch (ValidationException expected) {
                // The logging error must not undo the separate outer acquisition.
            }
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
        onWorker(() -> { uow.releaseWriteLocks(); return null; });
        assertEquals("Both owners released their individual holds", 0, isolated.getDepth());
    }
}
