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

import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Supplier;

import org.eclipse.persistence.exceptions.ConcurrencyException;
import org.eclipse.persistence.internal.helper.type.ReadLockAcquisitionMetadata;
import org.eclipse.persistence.internal.identitymaps.CacheKey;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** What a cache key and the thread record about read locks, for the reports about threads which wait too long. */
@Timeout(value = 60, unit = TimeUnit.SECONDS)
public class ReadLockTrackingTest {

    private static final int ROUNDS = 200_000;

    private final ReadLockTestFixture fixture = new ReadLockTestFixture();

    @AfterEach
    public void cleanUp() {
        fixture.cleanUp();
    }

    @Test
    public void countsAcquiredAndReleasedLocks() {
        CacheKey key = fixture.locked(1);
        key.acquireReadLock();
        assertCounters(key, 2, 0, 0);

        key.releaseReadLock();
        assertCounters(key, 2, 1, 0);

        key.releaseReadLock();
        assertCounters(key, 2, 2, 0);
        assertEquals(0, key.getNumberOfReaders());
    }

    @Test
    public void countsFailedReleases() {
        CacheKey key = fixture.drained(1);

        assertThrows(ConcurrencyException.class, key::releaseReadLock);

        assertCounters(key, 1, 1, 1);
    }

    /** The clone used to share its counters with the original. */
    @Test
    public void cloneCountsForItself() {
        CacheKey key = fixture.locked(1);
        key.releaseReadLock();
        CacheKey clone = (CacheKey) key.clone();

        key.acquireReadLock();

        assertCounters(key, 2, 1, 0);
        assertCounters(clone, 1, 1, 0);
    }

    @Test
    public void knowsWhenItWasCreatedAndLocked() {
        long before = System.currentTimeMillis();
        CacheKey key = fixture.locked(1);
        long after = System.currentTimeMillis();

        ReadLockAcquisitionMetadata metadata = tracked().get(0);
        assertBetween(before, after, key.getConcurrencyManagerCreationDate());
        assertBetween(before, after, metadata.getDateOfReadLockAcquisition());
        assertTrue(metadata.toString().contains("dateOfReadLockAcquisition=" + metadata.getDateOfReadLockAcquisition()),
                metadata.toString());
    }

    @Test
    public void threadIsTrackedWhileItHoldsALock() {
        Thread thread = Thread.currentThread();
        assertNull(ConcurrencyManager.getReadLockManager(thread));

        CacheKey first = fixture.locked(1);
        ReadLockManager manager = ConcurrencyManager.getReadLockManager(thread);
        CacheKey second = fixture.locked(2);
        assertSame(manager, ConcurrencyManager.getReadLockManager(thread));
        assertEquals(2, tracked().size());
        assertSame(second, tracked().get(0).getCacheKeyWhoseNumberOfReadersThreadIsIncrementing());
        assertSame(first, tracked().get(1).getCacheKeyWhoseNumberOfReadersThreadIsIncrementing());

        first.releaseReadLock();
        assertEquals(1, tracked().size());
        assertSame(second, tracked().get(0).getCacheKeyWhoseNumberOfReadersThreadIsIncrementing());

        second.releaseReadLock();
        assertNull(ConcurrencyManager.getReadLockManager(thread));
    }

    /** A manager with a problem to report stays, although the thread holds no lock any more. */
    @Test
    public void releaseWithoutALockIsRemembered() {
        CacheKey key = fixture.drained(1);

        assertThrows(ConcurrencyException.class, key::releaseReadLock);

        ReadLockManager manager = ConcurrencyManager.getReadLockManager(Thread.currentThread());
        assertNotNull(manager);
        assertFalse(manager.getRemoveReadLockProblemsDetected().isEmpty());
    }

    @Test
    public void readerWaitsForAWriter() throws Exception {
        CacheKey key = fixture.free(1);
        key.acquire();
        Waiter waiter = new Waiter(() -> {
            key.acquireReadLock();
            key.releaseReadLock();
        });

        waiter.awaitWaiting(ConcurrencyManager::getThreadsToWaitOnAcquireReadLockSnapshot);
        key.release();
        waiter.finish();

        assertCounters(key, 1, 1, 0);
        assertFalse(ConcurrencyManager.getThreadsToWaitOnAcquireReadLockSnapshot().containsKey(waiter.thread));
    }

    @Test
    public void writerWaitsForAReader() throws Exception {
        CacheKey key = fixture.locked(1);
        Waiter waiter = new Waiter(() -> {
            key.acquire();
            key.release();
        });

        waiter.awaitWaiting(ConcurrencyManager::getThreadsToWaitOnAcquireSnapshot);
        key.releaseReadLock();
        waiter.finish();

        assertFalse(key.isAcquired());
        assertFalse(ConcurrencyManager.getThreadsToWaitOnAcquireSnapshot().containsKey(waiter.thread));
    }

    @Test
    public void readerWaitsForAnOwnerThatAppearsLate() throws Exception {
        CacheKey key = fixture.free(1);

        lockWhileAnOwnerComesAndGoes(key, () -> {
            key.acquireReadLock();
            key.releaseReadLock();
        });

        assertCounters(key, ROUNDS, ROUNDS, 0);
    }

    @Test
    public void writerWaitsForAnOwnerThatAppearsLate() throws Exception {
        CacheKey key = fixture.free(1);

        lockWhileAnOwnerComesAndGoes(key, () -> {
            key.acquire();
            key.release();
        });
    }

    @Test
    public void interruptedReaderReleasesItsDeferredLocks() throws Exception {
        interruptedWaiterReleasesItsDeferredLocks(ConcurrencyManager::acquireReadLock,
                ConcurrencyManager::getThreadsToWaitOnAcquireReadLockSnapshot);
    }

    @Test
    public void interruptedWriterReleasesItsDeferredLocks() throws Exception {
        interruptedWaiterReleasesItsDeferredLocks(ConcurrencyManager::acquire,
                ConcurrencyManager::getThreadsToWaitOnAcquireSnapshot);
    }

    private void interruptedWaiterReleasesItsDeferredLocks(Consumer<ConcurrencyManager> lock,
            Supplier<Map<Thread, ConcurrencyManager>> waiting) throws Exception {
        CacheKey wanted = fixture.free(1);
        CacheKey built = fixture.free(2);
        wanted.acquire();
        try {
            Waiter waiter = new Waiter(() -> {
                built.acquireDeferredLock();
                assertThrows(ConcurrencyException.class, () -> lock.accept(wanted));
            });

            waiter.awaitWaiting(waiting);
            assertTrue(built.isAcquired());
            waiter.thread.interrupt();
            waiter.finish();

            assertFalse(built.isAcquired());
            assertNull(ConcurrencyManager.getDeferredLockManager(waiter.thread));
            assertFalse(waiting.get().containsKey(waiter.thread));
        } finally {
            wanted.release();
        }
    }

    /**
     * {@link ConcurrencyManager#setActiveThread(Thread)} does not take the instance lock, so an owner can appear after
     * a thread has seen a free lock. The thread has to wait then, and must not be taken for one that waits too long.
     * It is a new thread, because a thread that has just reported a long wait does not fail for some time.
     */
    private static void lockWhileAnOwnerComesAndGoes(CacheKey key, Runnable lockAndRelease) throws Exception {
        Thread owner = new Thread("late owner");
        AtomicBoolean stop = new AtomicBoolean();
        Thread switcher = new Thread(() -> {
            while (!stop.get()) {
                key.setActiveThread(owner);
                pause();
                key.setActiveThread(null);
                pause();
            }
        });
        switcher.setDaemon(true);
        switcher.start();
        try {
            new Waiter(() -> {
                for (int i = 0; i < ROUNDS; i++) {
                    lockAndRelease.run();
                }
            }).finish();
        } finally {
            stop.set(true);
            switcher.join();
        }
    }

    private static void pause() {
        for (int i = 0; i < 20; i++) {
            Thread.onSpinWait();
        }
    }

    private static List<ReadLockAcquisitionMetadata> tracked() {
        Thread thread = Thread.currentThread();
        return ConcurrencyManager.getReadLockManager(thread).getMapThreadToReadLockAcquisitionMetadata()
                .get(thread.getId());
    }

    private static void assertCounters(CacheKey key, long acquired, long released, long failed) {
        assertEquals(acquired, key.getTotalNumberOfKeysAcquiredForReading());
        assertEquals(released, key.getTotalNumberOfKeysReleasedForReading());
        assertEquals(failed,
                key.getTotalNumberOfKeysReleasedForReadingBlewUpExceptionDueToCacheKeyHavingReachedCounterZero());
    }

    private static void assertBetween(long before, long after, Date date) {
        assertTrue(before <= date.getTime() && date.getTime() <= after, date.toString());
    }

    /** Runs something that has to wait for a lock on another thread. */
    private static final class Waiter {

        private final AtomicReference<Throwable> failure = new AtomicReference<>();
        private final Thread thread;

        private Waiter(Runnable action) {
            thread = new Thread(action);
            thread.setDaemon(true);
            thread.setUncaughtExceptionHandler((failed, exception) -> failure.set(exception));
            thread.start();
        }

        private void awaitWaiting(Supplier<Map<Thread, ConcurrencyManager>> waiting) throws InterruptedException {
            while (!waiting.get().containsKey(thread)) {
                assertTrue(thread.isAlive(), "did not wait");
                Thread.sleep(1);
            }
        }

        private void finish() throws InterruptedException {
            thread.join();
            assertNull(failure.get());
        }
    }
}
