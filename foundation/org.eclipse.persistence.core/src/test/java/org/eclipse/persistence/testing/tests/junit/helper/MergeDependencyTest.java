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

import java.util.concurrent.*;
import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.internal.helper.ConcurrencyManager;
import org.eclipse.persistence.internal.helper.WriteLockManager;
import org.eclipse.persistence.internal.identitymaps.CacheKey;
import org.eclipse.persistence.internal.identitymaps.FullIdentityMap;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.internal.sessions.MergeManager;
import org.eclipse.persistence.internal.sessions.ObjectChangeSet;
import org.eclipse.persistence.internal.sessions.UnitOfWorkImpl;
import org.junit.Test;
import static org.junit.Assert.*;

public class MergeDependencyTest {
    private static final class Parent extends AbstractSession { }
    public static final class Value {
        Value related;
        String name;
    }

    private static final class PendingUnitOfWork extends UnitOfWorkImpl {
        PendingUnitOfWork(Parent session) {
            setParent(session);
            setLifecycle(MergePending);
        }
    }

    @Test public void appendLockMustPreserveTheDependency() throws Exception {
        verify(false, false, false);
    }

    @Test public void changeSetLookupMustPreserveTheDependency() throws Exception {
        verify(true, false, false);
    }

    @Test public void writerFinishedBeforeRelease() throws Exception {
        verify(true, false, true);
    }

    @Test public void appendLockWithDeferredBuilder() throws Exception {
        verify(false, true, false);
    }

    @Test public void changeSetLookupWithDeferredBuilder() throws Exception {
        verify(true, true, false);
    }

    @Test public void deferredBuilderFinishedBeforeRelease() throws Exception {
        verify(false, true, true);
    }

    private void verify(boolean viaChangeSet, boolean deferredBuilder, boolean finishEarly) throws Exception {
        Parent session = new Parent();
        ClassDescriptor d = new ClassDescriptor();
        d.setJavaClass(Value.class);
        d.setIdentityMapClass(FullIdentityMap.class);
        d.setIdentityMapSize(16);
        WriteLockManager locks = session.getIdentityMapAccessorInstance().getWriteLockManager();

        ExecutorService workers = Executors.newFixedThreadPool(2, task -> {
            Thread t = new Thread(task);
            t.setDaemon(true);
            return t;
        });
        CountDownLatch finishB = new CountDownLatch(1);
        CompletableFuture<CacheKey> heldB = new CompletableFuture<>();
        Future<?> builder = workers.submit(() -> {
            CacheKey key = deferredBuilder
                    ? session.getIdentityMapAccessorInstance().acquireDeferredLock(2L, Value.class, d, true)
                    : session.getIdentityMapAccessorInstance().acquireLockNoWait(2L, Value.class, false, d);
            try {
                Value b = new Value();
                key.setObject(b);
                heldB.complete(key);
                assertTrue(finishB.await(20, TimeUnit.SECONDS));
                b.name = "complete";
            } finally {
                if (deferredBuilder) {
                    key.releaseDeferredLock();
                } else {
                    key.release();
                }
            }
            return null;
        });

        try {
            CacheKey b = heldB.get(5, TimeUnit.SECONDS);
            CompletableFuture<Thread> releasing = new CompletableFuture<>();
            Future<?> merger = workers.submit(() -> {
                UnitOfWorkImpl uow = new PendingUnitOfWork(session);
                MergeManager merge = new MergeManager(uow);
                merge.setLockThread(Thread.currentThread());
                uow.setMergeManager(merge);

                Value a = new Value();
                locks.appendLock(1L, a, d, merge, session);
                if (viaChangeSet) {
                    ObjectChangeSet related = new ObjectChangeSet();
                    related.setDescriptor(d);
                    related.setId(2L);
                    a.related = (Value) related.getTargetVersionOfSourceObject(merge, session);
                } else {
                    CacheKey related = locks.appendLock(2L, new Value(), d, merge, session);
                    assertSame(b, related);
                    a.related = (Value) related.getObject();
                }
                assertSame(b.getObject(), a.related);
                assertTrue(merge.isTransitionedToDeferredLocks());
                assertTrue(ConcurrencyManager.getDeferredLockManager(Thread.currentThread())
                        .getDeferredLocks().contains(b));
                if (finishEarly) {
                    finishB.countDown();
                    builder.get(5, TimeUnit.SECONDS);
                }
                releasing.complete(Thread.currentThread());
                uow.releaseWriteLocks();
                return null;
            });
            Thread thread = releasing.get(5, TimeUnit.SECONDS);
            // Wait until the merge either blocks on its dependency or has returned.
            // No elapsed-time threshold determines success.
            long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (!merger.isDone() &&
                    !ConcurrencyManager.getThreadsWaitingToReleaseDeferredLocksSnapshot().contains(thread)) {
                if (System.nanoTime() > limit) fail("Merge neither waited for B nor returned");
                Thread.yield();
            }
            if (merger.isDone()) merger.get();
            assertEquals(!finishEarly, b.isAcquired());
            CacheKey read = session.getIdentityMapAccessorInstance().acquireReadLockOnCacheKeyNoWait(1L, Value.class, d);
            if (read != null) {
                try {
                    Value visible = (Value) read.getObject();
                    assertSame(b.getObject(), visible.related);
                    assertEquals("Reader reached unfinished B through A",
                            "complete", visible.related.name);
                } finally {
                    read.releaseReadLock();
                }
            }

            finishB.countDown();
            builder.get(5, TimeUnit.SECONDS);
            merger.get(5, TimeUnit.SECONDS);
            read = session.getIdentityMapAccessorInstance().acquireReadLockOnCacheKeyNoWait(1L, Value.class, d);
            assertNotNull(read);
            try {
                assertEquals("complete", ((Value) read.getObject()).related.name);
            } finally {
                read.releaseReadLock();
            }
        } finally {
            finishB.countDown();
            workers.shutdown();
            workers.awaitTermination(5, TimeUnit.SECONDS);
        }
    }
}
