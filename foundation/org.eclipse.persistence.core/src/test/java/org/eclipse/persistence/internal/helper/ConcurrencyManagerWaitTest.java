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

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

import org.eclipse.persistence.exceptions.ConcurrencyException;
import org.eclipse.persistence.internal.identitymaps.CacheKey;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Threads that wait for a lock have to be woken up by the release, not by the end of their waiting time. */
@Timeout(value = 60, unit = TimeUnit.SECONDS)
public class ConcurrencyManagerWaitTest {

    /** Longer than the timeout of the test, so only a signal ends the wait. */
    private static final int WAIT = 600_000;

    private static final int THREADS = 4;

    @Test
    public void releaseWakesUpTheFirstWaitingThread() throws Exception {
        checkWakeUp(new ConcurrencyManager());
    }

    @Test
    public void deserializedLockWakesUpWaitingThread() throws Exception {
        ConcurrencyManager used = new ConcurrencyManager();
        checkWakeUp(used);
        checkWakeUp(copy(used));
        checkWakeUp(copy(new ConcurrencyManager()));
    }

    @Test
    public void releaseWakesUpEveryWaitingThread() throws Exception {
        ConcurrencyManager lock = new ConcurrencyManager();
        lock.acquire();
        checkWakeUpOfSeveral(lock, lock::release);
    }

    @Test
    public void releaseOfAReadLockWakesUpEveryWaitingThread() throws Exception {
        ConcurrencyManager lock = new ConcurrencyManager();
        lock.acquireReadLock();
        checkWakeUpOfSeveral(lock, lock::releaseReadLock);
    }

    /** Isolated keys do not take the instance lock, so only atomic counting keeps the depth right. */
    @Test
    public void isolatedKeyCountsTheDepthOfAllThreads() throws Exception {
        int rounds = 200_000;
        CacheKey key = new CacheKey(1);
        key.setIsolated(true);

        runInThreads(() -> {
            for (int i = 0; i < rounds; i++) {
                key.acquire();
            }
        });
        assertEquals(THREADS * rounds, key.getDepth());

        runInThreads(() -> {
            for (int i = 0; i < rounds; i++) {
                key.release();
            }
        });
        assertEquals(0, key.getDepth());
    }

    @Test
    public void waitingWriterIsCountedUntilItGetsTheLock() throws Exception {
        ConcurrencyManager lock = new ConcurrencyManager();
        checkCountOfWaitingWriter(lock, lock::acquire, lock::release, false);
    }

    @Test
    public void waitingDeferredWriterIsCountedUntilItGetsTheLock() throws Exception {
        ConcurrencyManager lock = new ConcurrencyManager();
        checkCountOfWaitingWriter(lock, lock::acquireDeferredLock, lock::releaseDeferredLock, false);
    }

    @Test
    public void interruptedWriterIsNotCountedAnyMore() throws Exception {
        ConcurrencyManager lock = new ConcurrencyManager();
        checkCountOfWaitingWriter(lock, lock::acquire, lock::release, true);
    }

    @Test
    public void interruptedDeferredWriterIsNotCountedAnyMore() throws Exception {
        ConcurrencyManager lock = new ConcurrencyManager();
        checkCountOfWaitingWriter(lock, lock::acquireDeferredLock, lock::releaseDeferredLock, true);
    }

    /** Uses the default waiting time, with which a waiting thread tries again and again. */
    private static void checkCountOfWaitingWriter(ConcurrencyManager lock, Task acquire, Task release, boolean interrupt) throws Exception {
        CompletableFuture<Void> result = new CompletableFuture<>();
        Thread thread;
        lock.acquireReadLock();
        try {
            thread = start(result, () -> {
                acquire.run();
                release.run();
            });
            long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
            while (lock.getNumberOfWritersWaiting() == 0) {
                assertFalse(result.isDone(), "The writer has to wait");
                assertTrue(System.nanoTime() < limit, "The writer has to be counted");
                Thread.onSpinWait();
            }
            for (int i = 0; i < 10_000; i++) {
                assertEquals(1, lock.getNumberOfWritersWaiting());
            }
            if (interrupt) {
                thread.interrupt();
                ExecutionException failure = assertThrows(ExecutionException.class, () -> result.get(30, TimeUnit.SECONDS));
                assertInstanceOf(ConcurrencyException.class, failure.getCause());
            }
        } finally {
            lock.releaseReadLock();
        }
        if (!interrupt) {
            result.get(30, TimeUnit.SECONDS);
        }
        assertEquals(0, lock.getNumberOfWritersWaiting());
        assertEquals(0, lock.getNumberOfReaders());
        assertEquals(0, lock.getDepth());
        assertNull(ConcurrencyManager.getDeferredLockManager(thread));
    }

    /** The threads wait like the ones that need a lock of another thread, but longer. */
    private static void checkWakeUpOfSeveral(ConcurrencyManager lock, Runnable release) throws Exception {
        List<CompletableFuture<Void>> results = new ArrayList<>();
        for (int i = 0; i < THREADS; i++) {
            CompletableFuture<Void> result = new CompletableFuture<>();
            results.add(result);
            Thread thread = start(result, () -> {
                lock.getInstanceLock().lock();
                try {
                    while (lock.isAcquired() || lock.getNumberOfReaders() > 0) {
                        lock.getInstanceLockCondition().await(WAIT, TimeUnit.MILLISECONDS);
                    }
                } finally {
                    lock.getInstanceLock().unlock();
                }
            });
            awaitWaiting(thread, result);
        }

        release.run();

        for (CompletableFuture<Void> result : results) {
            result.get(30, TimeUnit.SECONDS);
        }
    }

    private static void runInThreads(Task task) throws Exception {
        CountDownLatch ready = new CountDownLatch(THREADS);
        List<CompletableFuture<Void>> results = new ArrayList<>();
        for (int i = 0; i < THREADS; i++) {
            CompletableFuture<Void> result = new CompletableFuture<>();
            results.add(result);
            start(result, () -> {
                ready.countDown();
                ready.await();
                task.run();
            });
        }
        for (CompletableFuture<Void> result : results) {
            result.get(30, TimeUnit.SECONDS);
        }
    }

    private static Thread start(CompletableFuture<Void> result, Task task) {
        Thread thread = new Thread(() -> {
            try {
                task.run();
                result.complete(null);
            } catch (Throwable failure) {
                result.completeExceptionally(failure);
            }
        });
        thread.setDaemon(true);
        thread.start();
        return thread;
    }

    private static void awaitWaiting(Thread thread, CompletableFuture<?> result) {
        long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
        while (thread.getState() != Thread.State.TIMED_WAITING) {
            assertFalse(result.isDone(), "The thread has to wait");
            assertTrue(System.nanoTime() < limit, "The thread did not reach its timed wait");
            Thread.onSpinWait();
        }
    }

    private interface Task {
        void run() throws Exception;
    }

    private static void checkWakeUp(ConcurrencyManager lock) throws Exception {
        lock.acquire();
        CompletableFuture<Boolean> writer = new CompletableFuture<>();
        Thread thread = new Thread(() -> {
            try {
                boolean acquired = lock.acquireWithWait(false, WAIT);
                if (acquired) {
                    lock.release();
                }
                writer.complete(acquired);
            } catch (Throwable failure) {
                writer.completeExceptionally(failure);
            }
        });
        thread.setDaemon(true);
        thread.start();
        awaitWaiting(thread, writer);

        lock.release();

        assertTrue(writer.get(30, TimeUnit.SECONDS), "The writer gets the lock");
        assertFalse(lock.isAcquired());
        assertEquals(0, lock.getNumberOfWritersWaiting());
    }

    private static ConcurrencyManager copy(ConcurrencyManager lock) throws IOException, ClassNotFoundException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ObjectOutputStream out = new ObjectOutputStream(bytes)) {
            out.writeObject(lock);
        }
        try (ObjectInputStream in = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
            return (ConcurrencyManager) in.readObject();
        }
    }
}
