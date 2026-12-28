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
import org.eclipse.persistence.internal.sessions.UnitOfWorkImpl;
import org.junit.Test;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.junit.Assert.*;

public class MergeHandoffVisibilityTest {
    private static final class Parent extends AbstractSession { }
    public static final class Item {
        Item related;
        String name;
    }
    private final Parent parent = new Parent();
    private final ClassDescriptor descriptor = new ClassDescriptor();
    private final WriteLockManager locks = parent.getIdentityMapAccessorInstance().getWriteLockManager();

    private MergeManager begin(UnitOfWorkImpl uow) {
        uow.setParent(parent);
        MergeManager merge = new MergeManager(uow);
        merge.setLockThread(Thread.currentThread());
        uow.setMergeManager(merge);
        return merge;
    }

    @Test public void transferringAnUnreleasedHoldDoesNotCompleteTheBuild() throws Exception {
        descriptor.setJavaClass(Item.class);
        descriptor.setIdentityMapClass(FullIdentityMap.class);
        descriptor.setIdentityMapSize(16);
        ExecutorService workers = Executors.newFixedThreadPool(2, r -> {
            Thread t = new Thread(r);
            t.setDaemon(true);
            return t;
        });
        CountDownLatch finish = new CountDownLatch(1);
        CompletableFuture<Thread> handedOff = new CompletableFuture<>();
        Item pending = new Item();
        // Use the real after-completion handoff, pausing the merge while B is being updated.
        UnitOfWorkImpl writer = new UnitOfWorkImpl() {
            @Override protected void mergeChangesIntoParent() {
                handedOff.complete(Thread.currentThread());
                try {
                    assertTrue(finish.await(10, SECONDS));
                    pending.name = "complete";
                } catch (InterruptedException e) {
                    throw new AssertionError(e);
                } finally {
                    releaseWriteLocks();
                }
            }
        };
        CacheKey b = locks.appendLock(2L, pending, descriptor, begin(writer), parent);
        assertSame(Thread.currentThread(), b.getActiveThread());
        CompletableFuture<Thread> releasing = new CompletableFuture<>();
        Future<?> readerMerge = workers.submit(() -> {
            CacheKey outer = parent.getIdentityMapAccessorInstance()
                    .acquireDeferredLock(3L, Item.class, descriptor, true);
            outer.setObject(new Item());
            UnitOfWorkImpl nested = new UnitOfWorkImpl();
            MergeManager merge = begin(nested);
            Item a = new Item();
            locks.appendLock(1L, a, descriptor, merge, parent);
            a.related = (Item) locks.appendLock(2L, new Item(), descriptor, merge, parent).getObject();
            assertSame(pending, a.related);
            releasing.complete(Thread.currentThread());
            nested.releaseWriteLocks();
            outer.releaseDeferredLock();
        });
        try {
            Thread waiting = releasing.get(5, SECONDS);
            long deadline = System.nanoTime() + SECONDS.toNanos(5);
            while (!ConcurrencyManager.getThreadsWaitingToReleaseDeferredLocksSnapshot().contains(waiting)) {
                if (readerMerge.isDone()) readerMerge.get();
                if (System.nanoTime() > deadline) fail("Nested worker never waited for B");
                Thread.yield();
            }
            Future<?> completion = workers.submit(writer::mergeClonesAfterCompletion);
            Thread owner = handedOff.get(5, SECONDS);
            assertNotSame(Thread.currentThread(), owner);
            assertSame(owner, b.getActiveThread());
            assertEquals(1, b.getDepth());
            try {
                readerMerge.get(1, SECONDS);
            } catch (TimeoutException stillWaiting) {
                assertTrue(ConcurrencyManager.getThreadsWaitingToReleaseDeferredLocksSnapshot().contains(waiting));
            }
            assertSame(owner, b.getActiveThread());
            assertEquals(1, b.getDepth());
            checkReader(pending, false);
            finish.countDown();
            completion.get(5, SECONDS);
            readerMerge.get(5, SECONDS);
            assertEquals(0, b.getDepth());
            checkReader(pending, true);
        } finally {
            finish.countDown();
            workers.shutdown();
            workers.awaitTermination(5, SECONDS);
        }
    }

    private void checkReader(Item pending, boolean finished) {
        CacheKey read = parent.getIdentityMapAccessorInstance()
                .acquireReadLockOnCacheKeyNoWait(1L, Item.class, descriptor);
        if (finished) assertNotNull(read);
        if (read == null) return;
        try {
            Item a = (Item) read.getObject();
            assertSame(pending, a.related);
            assertEquals("Reader reached unfinished B through A after transfer of the same hold",
                    "complete", a.related.name);
        } finally {
            read.releaseReadLock();
        }
    }
}
