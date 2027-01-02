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
package org.eclipse.persistence.internal.helper;

import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import org.eclipse.persistence.internal.identitymaps.CacheKey;
import org.eclipse.persistence.internal.identitymaps.FullIdentityMap;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Timeout(60)
public class CacheLockStateTest {

    @Test
    public void clonedMapDoesNotKeepAnOriginalReader() {
        FullIdentityMap map = new FullIdentityMap(8, null, null, false);
        CacheKey original = map.put(1, new Object(), null, 0);
        CacheKey copy;
        original.acquireReadLock();
        try {
            copy = map.clone().getCacheKey(1, false);
            assertEquals(1, original.getNumberOfReaders());
        } finally {
            original.releaseReadLock();
        }
        assertEquals(0, copy.getNumberOfReaders());
        assertTrue(copy.acquireNoWait());
        copy.release();
    }

    @Test
    public void clonedIsolatedKeyDoesNotKeepAnOriginalAcquisition() {
        CacheKey key = new CacheKey(1);
        key.setIsolated(true);
        key.acquire();
        CacheKey copy;
        try {
            copy = (CacheKey) key.clone();
            assertEquals(1, key.getDepth());
        } finally {
            key.release();
        }
        assertFalse(copy.isAcquired());
        assertTrue(copy.acquireIfUnownedNoWait());
        copy.release();
    }

    @Test
    public void clonedKeyDoesNotKeepAnOriginalWriter() throws Exception {
        CacheKey key = new CacheKey(1);
        key.acquire(true);
        CacheKey copy;
        try {
            copy = (CacheKey) key.clone();
            assertEquals(1, key.getDepth());
        } finally {
            key.release();
        }
        assertFalse(copy.isAcquired());
        assertFalse(copy.isLockedByMergeManager());

        // Another thread, as the one that held the original could always acquire the copy.
        FutureTask<Boolean> work = new FutureTask<>(() -> {
            boolean acquired = copy.acquireNoWait();
            if (acquired) {
                copy.release();
            }
            return acquired;
        });
        Thread writer = new Thread(work, "writer");
        writer.setDaemon(true);
        writer.start();
        assertTrue(work.get(10, TimeUnit.SECONDS));
    }

    @Test
    public void deferredWriterWaitingForReaderThenLateOwnerIsCountedOnce() throws Exception {
        ConcurrencyManager lock = new ConcurrencyManager();
        FutureTask<Void> work = new FutureTask<>(() -> {
            lock.acquireDeferredLock();
            lock.releaseDeferredLock();
            return null;
        });
        Thread writer = new Thread(work, "deferred writer");
        writer.setDaemon(true);
        lock.acquireReadLock();
        try {
            writer.start();
            await(() -> lock.getNumberOfWritersWaiting() == 1);
            // Simulate a late owner, as in ReadLockTrackingTest.
            lock.setActiveThread(Thread.currentThread());
        } finally {
            lock.releaseReadLock();
        }

        try {
            await(() -> {
                String location = ConcurrencyManager.getThreadsToWaitOnAcquireMethodNameSnapshot().get(writer);
                return location != null && location.endsWith(".acquire(...)");
            });
            lock.getInstanceLock().lock();
            try {
                assertEquals(1, lock.getNumberOfWritersWaiting());
            } finally {
                lock.getInstanceLock().unlock();
            }
        } finally {
            lock.getInstanceLock().lock();
            try {
                lock.setActiveThread(null);
                lock.getInstanceLockCondition().signalAll();
            } finally {
                lock.getInstanceLock().unlock();
            }
            work.get(10, TimeUnit.SECONDS);
        }
        assertEquals(0, lock.getNumberOfWritersWaiting());
        assertEquals(0, lock.getDepth());
    }

    private static void await(BooleanSupplier ready) {
        long start = System.nanoTime();
        while (!ready.getAsBoolean()) {
            assertTrue(System.nanoTime() - start < TimeUnit.SECONDS.toNanos(10), "Writer did not enter the expected wait");
            Thread.onSpinWait();
        }
    }
}
