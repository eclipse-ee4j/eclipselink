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

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import org.eclipse.persistence.internal.helper.ConcurrencyManager;
import org.eclipse.persistence.internal.helper.WriteLockManager;
import org.eclipse.persistence.internal.identitymaps.CacheKey;
import org.eclipse.persistence.internal.sessions.MergeManager;
import org.eclipse.persistence.sessions.interceptors.CacheKeyInterceptor;
import org.junit.Test;
import static org.junit.Assert.*;

public class CopiedKeyHandoffTest {
    @Test
    public void newOwnerKeepsItsAcquisition() throws Exception {
        handoff(true);
    }

    @Test
    public void handoffWithoutDuplicate() throws Exception {
        handoff(false);
    }

    @Test
    public void equalIdsAndWrappedKeysUseTheirOwnAcquisitions() {
        WriteLockManager locks = new WriteLockManager();
        MergeManager merge = new MergeManager(null);
        CacheKey first = new CacheKey(1L);
        CacheKey second = new CacheKey(1L);
        CacheKey nested = new CacheKeyInterceptor(new CacheKeyInterceptor(first));
        first.setObject(new Object());
        second.setObject(new Object());
        first.acquire();
        nested.acquire();
        first.acquire();
        second.acquire();
        merge.getAcquiredLocks().add(nested);
        merge.getAcquiredLocks().add(second);
        merge.getAcquiredLocks().add(first);
        try {
            locks.transitionToDeferredLocks(merge);
            locks.releaseAllAcquiredLocks(merge);
            assertEquals(1, first.getDepth());
            assertEquals(0, second.getDepth());
            assertSame(Thread.currentThread(), first.getActiveThread());
        } finally {
            ConcurrencyManager.removeDeferredLockManager(Thread.currentThread());
            while (first.getActiveThread() == Thread.currentThread()) {
                first.release();
            }
        }
    }

    private static void handoff(boolean duplicate) throws Exception {
        WriteLockManager locks = new WriteLockManager();
        MergeManager merge = new MergeManager(null);
        CacheKey a = new CacheKey(1L);
        CacheKey b = new CacheKey(2L);
        a.setObject(new Object());
        b.setObject(new Object());
        a.acquire();
        b.acquire();
        merge.getAcquiredLocks().add(a);
        merge.getAcquiredLocks().add(b);
        if (duplicate) {
            merge.getAcquiredLocks().add(a);
        }
        locks.transitionToDeferredLocks(merge);
        CountDownLatch ready = new CountDownLatch(1);
        CountDownLatch checked = new CountDownLatch(1);
        FutureTask<Void> writer = new FutureTask<>(() -> {
            // Hold the gate for B so that the handoff occurs between A and B.
            // A and B are ordinary cache keys. Neither release method is overridden.
            b.getInstanceLock().lock();
            try {
                ready.countDown();
                assertTrue("Writer failed to acquire A", a.acquireWithWait(false, 10000));
            } finally {
                b.getInstanceLock().unlock();
            }
            try {
                assertTrue(checked.await(10, TimeUnit.SECONDS));
            } finally {
                if (a.getActiveThread() == Thread.currentThread()) {
                    a.release();
                }
            }
            return null;
        });
        Thread next = new Thread(writer, "new-owner");
        next.start();
        try {
            assertTrue(ready.await(10, TimeUnit.SECONDS));
            locks.releaseAllAcquiredLocks(merge);
            assertEquals(0, b.getDepth());
            assertNull(ConcurrencyManager.getDeferredLockManager(Thread.currentThread()));
            assertEquals("Depth of A while the new writer is still holding it", 1, a.getDepth());
            assertSame(next, a.getActiveThread());
        } finally {
            checked.countDown();
            ConcurrencyManager.removeDeferredLockManager(Thread.currentThread());
            writer.get(10, TimeUnit.SECONDS);
        }
        assertEquals(0, a.getDepth());
    }
}
