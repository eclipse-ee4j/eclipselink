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

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.exceptions.ConcurrencyException;
import org.eclipse.persistence.internal.helper.ConcurrencyManager;
import org.eclipse.persistence.internal.helper.DeferredLockManager;
import org.eclipse.persistence.internal.helper.WriteLockManager;
import org.eclipse.persistence.internal.identitymaps.CacheKey;
import org.eclipse.persistence.internal.identitymaps.FullIdentityMap;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.internal.sessions.MergeManager;
import org.junit.Test;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.junit.Assert.*;

public class InterruptedCompletionTest {
    private static final class Parent extends AbstractSession {}
    public static final class Item {}

    @Test public void interruptAfterOneWrite() throws Exception { runMerge(1, true); }
    @Test public void interruptAfterTwoWrites() throws Exception { runMerge(2, true); }
    @Test public void completeAfterOneWrite() throws Exception { runMerge(1, false); }
    @Test public void completeAfterTwoWrites() throws Exception { runMerge(2, false); }

    private void runMerge(int writes, boolean interrupt) throws Exception {
        Parent session = new Parent();
        WriteLockManager locks = session.getIdentityMapAccessorInstance().getWriteLockManager();
        ClassDescriptor descriptor = new ClassDescriptor();
        descriptor.setJavaClass(Item.class);
        descriptor.setIdentityMapClass(FullIdentityMap.class);
        descriptor.setIdentityMapSize(16);
        CacheKey c = session.getIdentityMapAccessorInstance().acquireLockNoWait(3L, Item.class, false, descriptor);
        assertNotNull(c);
        c.setObject(new Item());
        CacheKey[] keys = new CacheKey[writes];
        CacheKey next = new CacheKey(4L);
        CompletableFuture<Thread> owner = new CompletableFuture<>();
        ExecutorService pool = Executors.newSingleThreadExecutor(task -> {
            Thread worker = new Thread(task, "distributed-merge");
            worker.setDaemon(true);
            return worker;
        });
        try {
            Future<Boolean> mergeTask = pool.submit(() -> {
                MergeManager merge = new MergeManager(session);
                merge.mergeIntoDistributedCache();
                for (int i = 0; i < writes; i++) {
                    keys[i] = locks.appendLock(1L + i, new Item(), descriptor, merge, session);
                }
                assertSame(c, locks.appendLock(3L, new Item(), descriptor, merge, session));
                assertTrue(merge.isTransitionedToDeferredLocks());
                owner.complete(Thread.currentThread());
                try {
                    locks.releaseAllAcquiredLocks(merge);
                    return false;
                } catch (ConcurrencyException expected) {
                    return true;
                }
            });
            Thread worker = owner.get(5, SECONDS);
            long deadline = System.nanoTime() + SECONDS.toNanos(5);
            while (!ConcurrencyManager.getThreadsWaitingToReleaseDeferredLocksSnapshot().contains(worker)) {
                if (mergeTask.isDone() || System.nanoTime() > deadline) {
                    fail("Merge did not wait for C");
                }
                TimeUnit.MILLISECONDS.sleep(1);
            }
            if (interrupt) {
                worker.interrupt();
            } else {
                c.release();
            }
            assertEquals("Unexpected completion status", interrupt, mergeTask.get(5, SECONDS));
            if (interrupt) {
                assertSame(Thread.currentThread(), c.getActiveThread());
                c.release();
            }
            DeferredLockManager left = ConcurrencyManager.getDeferredLockManager(worker);
            int oldDepth = left == null ? 0 : left.getThreadDepth();
            int held = 0;
            for (CacheKey key : keys) {
                held += key.getDepth();
            }
            pool.submit(() -> {
                assertSame(worker, Thread.currentThread());
                next.acquireDeferredLock();
                next.releaseDeferredLock();
            }).get(5, SECONDS);
            assertTrue("Merge write depth=" + held + ", manager depth after merge=" + oldDepth
                    + ", unrelated key depth after worker reuse=" + next.getDepth(),
                    held == 0 && left == null && !next.isAcquired());
            assertNull(ConcurrencyManager.getDeferredLockManager(worker));
        } finally {
            if (c.getActiveThread() == Thread.currentThread()) {
                c.release();
            }
            pool.shutdownNow();
            pool.awaitTermination(2, SECONDS);
            Thread worker = owner.getNow(null);
            if (worker != null) {
                DeferredLockManager left = ConcurrencyManager.removeDeferredLockManager(worker);
                if (left != null) {
                    left.releaseActiveLocksOnThread();
                }
            }
        }
    }
}
