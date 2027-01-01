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

import java.io.IOError;
import java.io.IOException;
import java.io.Writer;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.eclipse.persistence.internal.helper.ConcurrencyManager;
import org.eclipse.persistence.internal.helper.WriteLockManager;
import org.eclipse.persistence.internal.identitymaps.CacheKey;
import org.eclipse.persistence.internal.sessions.MergeManager;
import org.eclipse.persistence.logging.AbstractSessionLog;
import org.eclipse.persistence.logging.SessionLog;
import org.eclipse.persistence.sessions.interceptors.CacheKeyInterceptor;
import org.junit.Test;
import static org.junit.Assert.*;

public class DeferredReleaseRetryTest {
    private enum Failure { FINAL_LOG, BEFORE_RELEASE, AFTER_RELEASE }

    @Test public void errorWritingFinalLog() throws Exception {
        verifyRetry(Failure.FINAL_LOG);
    }

    @Test public void errorBeforeInterceptorRelease() throws Exception {
        verifyRetry(Failure.BEFORE_RELEASE);
    }

    @Test public void errorAfterInterceptorRelease() throws Exception {
        verifyRetry(Failure.AFTER_RELEASE);
    }

    private static CacheKey key(long id) {
        CacheKey key = new CacheKey(id);
        key.setObject(new Object());
        return key;
    }

    private void verifyRetry(Failure point) throws Exception {
        WriteLockManager locks = new WriteLockManager();
        MergeManager merge = new MergeManager(null);
        CacheKey first = key(1L);
        CacheKey outer = key(2L);
        CacheKey foreign = key(3L);
        CacheKey wrapped = key(4L);
        CacheKey tail = key(5L);
        IOError failure = new IOError(new IOException(point.name()));
        CacheKey interceptor = new CacheKeyInterceptor(wrapped) {
            private boolean failed;

            @Override public void release() {
                if (!failed && point == Failure.BEFORE_RELEASE) {
                    failed = true;
                    throw failure;
                }
                super.release();
                if (!failed && point == Failure.AFTER_RELEASE) {
                    failed = true;
                    throw failure;
                }
            }
        };

        outer.acquire(); // Separate hold. The merge must release only its own level.
        first.acquire();
        outer.acquire();
        merge.getAcquiredLocks().add(first);
        merge.getAcquiredLocks().add(outer);
        if (point != Failure.FINAL_LOG) {
            wrapped.acquire(); // Also ensure a failure after release does not lose this hold.
            interceptor.acquire();
            tail.acquire();
            merge.getAcquiredLocks().add(interceptor);
            merge.getAcquiredLocks().add(tail);
        }
        locks.transitionToDeferredLocks(merge);

        // Exercise the deferred dependency path with a real second thread.
        ExecutorService worker = Executors.newSingleThreadExecutor();
        try {
            worker.submit(() -> { foreign.acquire(); }).get(10, TimeUnit.SECONDS);
            foreign.acquireDeferredLock();
            foreign.releaseDeferredLock();
            worker.submit(() -> { foreign.release(); }).get(10, TimeUnit.SECONDS);
        } finally {
            worker.shutdownNow();
        }

        AbstractSessionLog log = (AbstractSessionLog) AbstractSessionLog.getLog();
        Writer writer = log.getWriter();
        int level = log.getLevel();
        Throwable caught = null;
        try {
            if (point == Failure.FINAL_LOG) {
                log.setLevel(SessionLog.FINER);
                log.setWriter(new Writer() {
                    private boolean failed;
                    @Override public void write(char[] c, int off, int len) {
                        if (!failed) {
                            failed = true;
                            throw failure;
                        }
                    }
                    @Override public void flush() { }
                    @Override public void close() { }
                });
            }
            locks.releaseAllAcquiredLocks(merge);
        } catch (RuntimeException | IOError ex) {
            caught = ex;
        } finally {
            log.setWriter(writer);
            log.setLevel(level);
        }
        try {
            System.out.printf("%s caught=%s first=%d outer=%d wrapped=%d tail=%d%n",
                    point, caught == null ? "none" : caught.getClass().getSimpleName(),
                    first.getDepth(), outer.getDepth(), wrapped.getDepth(), tail.getDepth());
            assertEquals("An unrelated outer hold was lost", 1, outer.getDepth());
            assertSame(Thread.currentThread(), outer.getActiveThread());
            assertEquals(0, first.getDepth());
            assertEquals(0, tail.getDepth());
            if (point != Failure.FINAL_LOG) {
                assertEquals("Only the intercepted merge hold should be released", 1, wrapped.getDepth());
            }
            assertSame("Propagate the original error", failure, caught);
            assertNull(ConcurrencyManager.getDeferredLockManager(Thread.currentThread()));
        } finally {
            ConcurrencyManager.removeDeferredLockManager(Thread.currentThread());
            for (CacheKey key : new CacheKey[]{first, outer, wrapped, tail}) {
                while (key.getActiveThread() == Thread.currentThread()) {
                    key.release();
                }
            }
        }
    }

    @Test
    public void retryPreservesANewWritersHold() throws Exception {
        WriteLockManager locks = new WriteLockManager();
        MergeManager merge = new MergeManager(null);
        CacheKey first = key(6L);
        CacheKey wrapped = key(7L);
        CacheKey foreign = key(8L);
        IOError failure = new IOError(new IOException("after release"));
        ExecutorService worker = Executors.newSingleThreadExecutor();
        CacheKey interceptor = new CacheKeyInterceptor(wrapped) {
            private boolean failed;

            @Override public void release() {
                super.release();
                if (!failed) {
                    failed = true;
                    // The next writer acquires the key before the interceptor reports failure.
                    try {
                        assertTrue(worker.submit(() -> wrapped.acquireNoWait()).get(10, TimeUnit.SECONDS));
                    } catch (Exception ex) {
                        throw new AssertionError(ex);
                    }
                    throw failure;
                }
            }
        };
        try {
            first.acquire();
            interceptor.acquire();
            merge.getAcquiredLocks().add(first);
            merge.getAcquiredLocks().add(interceptor);
            locks.transitionToDeferredLocks(merge);
            Thread writer = worker.submit(() -> {
                foreign.acquire();
                return Thread.currentThread();
            }).get(10, TimeUnit.SECONDS);
            foreign.acquireDeferredLock();
            foreign.releaseDeferredLock();
            worker.submit(() -> { foreign.release(); }).get(10, TimeUnit.SECONDS);

            IOError caught = assertThrows(IOError.class, () -> locks.releaseAllAcquiredLocks(merge));
            assertSame("Retry released the next writer's lock", writer, wrapped.getActiveThread());
            assertEquals(1, wrapped.getDepth());
            assertSame(failure, caught);
            assertNull(ConcurrencyManager.getDeferredLockManager(Thread.currentThread()));
        } finally {
            ConcurrencyManager.removeDeferredLockManager(Thread.currentThread());
            try {
                worker.submit(() -> {
                    if (wrapped.getActiveThread() == Thread.currentThread()) {
                        wrapped.release();
                    }
                }).get(10, TimeUnit.SECONDS);
            } finally {
                worker.shutdownNow();
            }
        }
    }

    @Test
    public void runtimeFailureBeforeReleaseLeavesTheEntryForRetry() {
        verifyRuntimeFailure(false);
    }

    @Test
    public void runtimeFailureAfterReleasePreservesTheOuterHold() {
        verifyRuntimeFailure(true);
    }

    private void verifyRuntimeFailure(boolean afterRelease) {
        WriteLockManager locks = new WriteLockManager();
        MergeManager merge = new MergeManager(null);
        CacheKey first = key(9L);
        CacheKey wrapped = key(10L);
        CacheKey tail = key(11L);
        RuntimeException failure = new IllegalStateException("release");
        CacheKey interceptor = new CacheKeyInterceptor(wrapped) {
            private boolean failed;

            @Override public void release() {
                if (!failed) {
                    failed = true;
                    if (afterRelease) {
                        super.release();
                    }
                    throw failure;
                }
                super.release();
            }
        };
        try {
            first.acquire();
            wrapped.acquire();
            interceptor.acquire();
            tail.acquire();
            merge.getAcquiredLocks().add(first);
            merge.getAcquiredLocks().add(interceptor);
            merge.getAcquiredLocks().add(tail);
            locks.transitionToDeferredLocks(merge);

            assertSame(failure, assertThrows(IllegalStateException.class, () -> locks.releaseAllAcquiredLocks(merge)));
            assertEquals(0, first.getDepth());
            assertEquals(afterRelease ? 1 : 2, wrapped.getDepth());
            assertEquals(1, tail.getDepth());
            // RuntimeException propagates to the caller. Resume cleanup of the unfinished entries.
            first.releaseDeferredLock();
            assertEquals(1, wrapped.getDepth());
            assertSame(Thread.currentThread(), wrapped.getActiveThread());
            assertEquals(0, tail.getDepth());
            assertNull(ConcurrencyManager.getDeferredLockManager(Thread.currentThread()));
        } finally {
            ConcurrencyManager.removeDeferredLockManager(Thread.currentThread());
            for (CacheKey k : new CacheKey[]{first, wrapped, tail}) {
                while (k.getActiveThread() == Thread.currentThread()) {
                    k.release();
                }
            }
        }
    }
}
