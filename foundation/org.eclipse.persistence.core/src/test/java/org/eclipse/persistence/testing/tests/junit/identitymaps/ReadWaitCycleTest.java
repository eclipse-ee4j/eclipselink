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

// Contributors:
//     12/14/2026-6.0 Doug Clarke
//       - initial API and implementation, developed with assistance from Claude Code (Anthropic), per the Eclipse
//         Foundation generative AI policy.
package org.eclipse.persistence.testing.tests.junit.identitymaps;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.exceptions.ConcurrencyException;
import org.eclipse.persistence.internal.helper.ConcurrencyManager;
import org.eclipse.persistence.internal.helper.ConcurrencyUtil;
import org.eclipse.persistence.internal.helper.WriteLockManager;
import org.eclipse.persistence.internal.identitymaps.CacheKey;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.internal.sessions.DatabaseSessionImpl;
import org.eclipse.persistence.sessions.DatabaseLogin;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Threads that each build an object and wait to read the next thread's object must not wait for the 40 s limit. */
@Timeout(value = 120, unit = TimeUnit.SECONDS)
public class ReadWaitCycleTest {

    @ParameterizedTest
    @CsvSource({"2,false", "2,true", "3,false", "3,true"})
    void onlyOneThreadOfTheCycleFails(int threads, boolean firstWaitsForRelease) throws Exception {
        List<CacheKey> keys = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            keys.add(new CacheKey(i));
        }
        CyclicBarrier allOwnTheirKey = new CyclicBarrier(threads);
        ExecutorService pool = Executors.newFixedThreadPool(threads, task -> {
            Thread thread = new Thread(task, "read-wait-cycle");
            thread.setDaemon(true);
            return thread;
        });
        try {
            List<Future<Boolean>> results = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                int index = i;
                results.add(pool.submit(() -> {
                    CacheKey own = keys.get(index);
                    CacheKey next = keys.get((index + 1) % threads);
                    own.acquire();
                    try {
                        allOwnTheirKey.await(30, TimeUnit.SECONDS);
                        if (firstWaitsForRelease && index == 0) {
                            next.getInstanceLock().lock();
                            try {
                                next.waitWhileAcquiredByAnotherWriter();
                            } finally {
                                next.getInstanceLock().unlock();
                            }
                        } else {
                            next.acquireReadLock();
                            next.releaseReadLock();
                        }
                        return true;
                    } catch (ConcurrencyException deadlock) {
                        return false;
                    } finally {
                        own.release();
                    }
                }));
            }
            int failed = 0;
            for (Future<Boolean> result : results) {
                if (!result.get(20, TimeUnit.SECONDS)) {
                    failed++;
                }
            }
            assertEquals(1, failed, "Exactly one thread gives up");
            for (CacheKey key : keys) {
                assertFalse(key.isAcquired(), "No writer may be left");
                assertEquals(0, key.getNumberOfReaders(), "No reader may be left");
            }
        } finally {
            pool.shutdownNow();
        }
    }

    /**
     * A thread that waited to clone an object and now refreshes it no longer waits for that object. Another thread may
     * own the object again by then, and read what the first thread builds. Both can continue, so none may fail.
     */
    @Test
    void finishedWaitOfACloneIsNotPartOfACycle() throws Exception {
        Object cached = new Object();
        CacheKey cachedKey = new CacheKey(1, cached, null);
        CacheKey refreshedKey = new CacheKey(2);
        CountDownLatch cachedKeyIsOwned = new CountDownLatch(1);
        CountDownLatch refreshing = new CountDownLatch(1);
        AtomicReference<Thread> reader = new AtomicReference<>();
        ClassDescriptor descriptor = new ClassDescriptor();
        descriptor.setShouldAcquireCascadedLocks(false);
        AbstractSession cloningSession = new DatabaseSessionImpl(new DatabaseLogin()) {
            @Override
            public ClassDescriptor getDescriptor(Object domainObject) {
                return descriptor;
            }

            @Override
            public boolean isConsideredInvalid(Object object, CacheKey cacheKey, ClassDescriptor descriptor) {
                return false;
            }

            @Override
            public void checkAndRefreshInvalidObject(Object object, CacheKey cacheKey, ClassDescriptor descriptor) {
                refreshedKey.acquire();
                try {
                    refreshing.countDown();
                    // Until the other thread waits for this refresh, or has failed.
                    awaitCondition(() -> isWaitingToRead(reader.get(), refreshedKey) || !reader.get().isAlive());
                } finally {
                    refreshedKey.release();
                }
            }
        };

        // The detector lets the thread with the higher id fail, so the reader must be created last.
        FutureTask<Boolean> clone = new FutureTask<>(() -> {
            cachedKeyIsOwned.await(30, TimeUnit.SECONDS);
            Map<?, ?> locked = new WriteLockManager().acquireLocksForClone(cached, descriptor, cachedKey, cloningSession);
            locked.values().forEach(key -> ((CacheKey) key).releaseReadLock());
            return !ConcurrencyManager.getThreadsToWaitOnAcquireReadLockSnapshot().containsKey(Thread.currentThread());
        });
        Thread cloner = daemon(clone);
        FutureTask<Boolean> read = new FutureTask<>(() -> {
            cachedKey.acquire();
            try {
                cachedKeyIsOwned.countDown();
                awaitCondition(() -> isWaitingToRead(cloner, cachedKey));
            } finally {
                cachedKey.release();
            }
            refreshing.await(30, TimeUnit.SECONDS);
            cachedKey.acquire();
            try {
                refreshedKey.acquireReadLock();
                refreshedKey.releaseReadLock();
                return true;
            } finally {
                cachedKey.release();
            }
        });
        reader.set(daemon(read));
        cloner.start();
        reader.get().start();

        assertTrue(read.get(20, TimeUnit.SECONDS), "The reader must not be aborted");
        assertTrue(clone.get(20, TimeUnit.SECONDS), "The clone must not stay registered as waiting");
        assertReleased(cachedKey);
        assertReleased(refreshedKey);
    }

    /** Both properties keep EclipseLink from ending the wait of a reader with an exception. */
    @ParameterizedTest
    @CsvSource({"false,true", "true,false"})
    void noThreadFailsIfExceptionsAreNotAllowed(boolean allowConcurrencyException, boolean allowInterruptedException)
            throws Exception {
        boolean concurrencyException = ConcurrencyUtil.SINGLETON.isAllowConcurrencyExceptionToBeFiredUp();
        boolean interruptedException = ConcurrencyUtil.SINGLETON.isAllowInterruptedExceptionFired();
        ConcurrencyUtil.SINGLETON.setAllowConcurrencyExceptionToBeFiredUp(allowConcurrencyException);
        ConcurrencyUtil.SINGLETON.setAllowInterruptedExceptionFired(allowInterruptedException);
        try {
            CacheKey firstKey = new CacheKey(1);
            CacheKey secondKey = new CacheKey(2);
            CyclicBarrier bothOwnTheirKey = new CyclicBarrier(2);
            FutureTask<Boolean> first = new FutureTask<>(() -> readWhileOwning(firstKey, secondKey, bothOwnTheirKey));
            FutureTask<Boolean> second = new FutureTask<>(() -> readWhileOwning(secondKey, firstKey, bothOwnTheirKey));
            Thread firstThread = daemon(first);
            Thread secondThread = daemon(second);
            firstThread.start();
            secondThread.start();
            awaitCondition(() -> first.isDone() || second.isDone()
                    || (isWaitingToRead(firstThread, secondKey) && isWaitingToRead(secondThread, firstKey)));
            assertThrows(TimeoutException.class, () -> second.get(500, TimeUnit.MILLISECONDS));
            assertFalse(first.isDone(), "The first thread must still wait");

            // End the deadlock.
            secondThread.interrupt();
            assertFalse(second.get(20, TimeUnit.SECONDS));
            assertTrue(first.get(20, TimeUnit.SECONDS));
            assertReleased(firstKey);
            assertReleased(secondKey);
        } finally {
            ConcurrencyUtil.SINGLETON.setAllowConcurrencyExceptionToBeFiredUp(concurrencyException);
            ConcurrencyUtil.SINGLETON.setAllowInterruptedExceptionFired(interruptedException);
        }
    }

    /** User code may catch the exception and continue. No other thread may see the object before its build ends. */
    @Test
    void failedReadKeepsTheLocksOfTheEnclosingBuild() throws Exception {
        CacheKey firstKey = new CacheKey(1);
        CacheKey secondKey = new CacheKey(2);
        CyclicBarrier bothBuild = new CyclicBarrier(2);
        CountDownLatch readFailed = new CountDownLatch(1);
        CountDownLatch endBuild = new CountDownLatch(1);
        FutureTask<Boolean> first = new FutureTask<>(() -> buildAndRead(firstKey, secondKey, bothBuild, readFailed, endBuild));
        FutureTask<Boolean> second = new FutureTask<>(() -> buildAndRead(secondKey, firstKey, bothBuild, readFailed, endBuild));
        daemon(first).start();
        daemon(second).start();

        assertTrue(readFailed.await(20, TimeUnit.SECONDS), "One of the reads must fail");
        assertThrows(TimeoutException.class, () -> first.get(250, TimeUnit.MILLISECONDS));
        assertThrows(TimeoutException.class, () -> second.get(250, TimeUnit.MILLISECONDS));
        endBuild.countDown();

        assertNotEquals(first.get(20, TimeUnit.SECONDS), second.get(20, TimeUnit.SECONDS), "Exactly one read fails");
        assertReleased(firstKey);
        assertReleased(secondKey);
    }

    /**
     * The objects also refer to each other, so each thread defers on the key of the other one. The thread whose read
     * fails then waits for the build of the other thread, which waits to read the first object. That read must fail as
     * well, because the first object is not complete before the other build has ended.
     */
    @Test
    void readOfAThreadThatDeferredOnThisBuildFails() throws Exception {
        CacheKey firstKey = new CacheKey(1);
        CacheKey secondKey = new CacheKey(2);
        CyclicBarrier bothBuild = new CyclicBarrier(2);
        FutureTask<Boolean> first = new FutureTask<>(() -> buildDeferAndRead(firstKey, secondKey, bothBuild, true));
        FutureTask<Boolean> second = new FutureTask<>(() -> buildDeferAndRead(secondKey, firstKey, bothBuild, true));
        daemon(first).start();
        daemon(second).start();

        assertFalse(first.get(20, TimeUnit.SECONDS));
        assertFalse(second.get(20, TimeUnit.SECONDS));
        assertReleased(firstKey);
        assertReleased(secondKey);
    }

    /** A thread that deferred on a build is not waiting for this reader if that build belongs to a third thread. */
    @Test
    void readOfAThreadThatDeferredOnAnotherBuildWaits() throws Exception {
        CacheKey firstKey = new CacheKey(1);
        CacheKey secondKey = new CacheKey(2);
        CacheKey thirdKey = new CacheKey(3);
        CyclicBarrier bothBuild = new CyclicBarrier(2);
        thirdKey.acquire();
        FutureTask<Boolean> first = new FutureTask<>(() -> buildDeferAndRead(firstKey, thirdKey, bothBuild, false));
        FutureTask<Boolean> second = new FutureTask<>(() -> buildDeferAndRead(secondKey, firstKey, bothBuild, true));
        daemon(first).start();
        Thread reader = daemon(second);
        reader.start();
        awaitCondition(() -> isWaitingToRead(reader, firstKey) || second.isDone());
        assertThrows(TimeoutException.class, () -> second.get(250, TimeUnit.MILLISECONDS));
        thirdKey.release();

        assertTrue(first.get(20, TimeUnit.SECONDS));
        assertTrue(second.get(20, TimeUnit.SECONDS));
        assertReleased(firstKey);
        assertReleased(secondKey);
        assertReleased(thirdKey);
    }

    private static boolean buildDeferAndRead(CacheKey own, CacheKey other, CyclicBarrier bothBuild, boolean read)
            throws Exception {
        own.acquireDeferredLock();
        try {
            bothBuild.await(30, TimeUnit.SECONDS);
            if (!read || (other.getActiveThread() != null)) {
                other.acquireDeferredLock();
                other.releaseDeferredLock();
            }
            bothBuild.await(30, TimeUnit.SECONDS);
            if (read) {
                other.acquireReadLock();
                other.releaseReadLock();
            }
            return true;
        } catch (ConcurrencyException deadlock) {
            return false;
        } finally {
            own.releaseDeferredLock();
        }
    }

    private static boolean buildAndRead(CacheKey own, CacheKey other, CyclicBarrier bothBuild, CountDownLatch readFailed,
            CountDownLatch endBuild) throws Exception {
        own.acquireDeferredLock();
        try {
            bothBuild.await(30, TimeUnit.SECONDS);
            try {
                other.acquireReadLock();
                other.releaseReadLock();
                return true;
            } catch (ConcurrencyException deadlock) {
                readFailed.countDown();
                endBuild.await(30, TimeUnit.SECONDS);
                return false;
            }
        } finally {
            own.releaseDeferredLock();
        }
    }

    private static boolean readWhileOwning(CacheKey own, CacheKey other, CyclicBarrier bothOwnTheirKey) throws Exception {
        own.acquire();
        try {
            bothOwnTheirKey.await(30, TimeUnit.SECONDS);
            other.acquireReadLock();
            other.releaseReadLock();
            return true;
        } catch (ConcurrencyException deadlock) {
            return false;
        } finally {
            own.release();
        }
    }

    private static Thread daemon(Runnable task) {
        Thread thread = new Thread(task, "read-wait-cycle");
        thread.setDaemon(true);
        return thread;
    }

    private static boolean isWaitingToRead(Thread thread, CacheKey key) {
        return ConcurrencyManager.getThreadsToWaitOnAcquireReadLockSnapshot().get(thread) == key;
    }

    private static void awaitCondition(BooleanSupplier condition) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) {
                throw new IllegalStateException("The expected state was not reached");
            }
            Thread.onSpinWait();
        }
    }

    private static void assertReleased(CacheKey key) {
        assertFalse(key.isAcquired(), "No writer may be left");
        assertEquals(0, key.getNumberOfReaders(), "No reader may be left");
    }
}
