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
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.internal.helper.ConcurrencyManager;
import org.eclipse.persistence.internal.helper.WriteLockManager;
import org.eclipse.persistence.internal.identitymaps.CacheKey;
import org.eclipse.persistence.internal.identitymaps.FullIdentityMap;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.internal.sessions.MergeManager;
import org.eclipse.persistence.internal.sessions.UnitOfWorkImpl;
import org.junit.Test;

import static org.junit.Assert.*;

public class InFlightReaderTest {
    private static final long OUTER = 80L, MERGED = 81L, B = 82L, C = 83L;

    private static final class Parent extends AbstractSession { }

    public static final class Value {
        Value related;
        String name;
    }

    private final Parent session = new Parent();
    private final ClassDescriptor descriptor = new ClassDescriptor();
    private final ExecutorService workers = Executors.newFixedThreadPool(4, task -> {
        Thread thread = new Thread(task);
        thread.setDaemon(true);
        return thread;
    });

    public InFlightReaderTest() {
        descriptor.setJavaClass(Value.class);
        descriptor.setIdentityMapClass(FullIdentityMap.class);
        descriptor.setIdentityMapSize(16);
    }

    private CacheKey deferred(long id) {
        return session.getIdentityMapAccessorInstance().acquireDeferredLock(id, Value.class, descriptor, true);
    }

    // Each builder retains the actual reference it obtains from the other writer.
    private Future<?> build(long id, long dependency, CompletableFuture<Thread> ready) {
        return workers.submit(() -> {
            CacheKey owned = deferred(id);
            Value value = new Value();
            owned.setObject(value);
            CacheKey other = deferred(dependency);
            try {
                assertNotSame(Thread.currentThread(), other.getActiveThread());
                value.related = (Value) other.getObject();
                assertNotNull(value.related);
            } finally {
                other.releaseDeferredLock();
            }
            value.name = "complete";
            ready.complete(Thread.currentThread());
            owned.releaseDeferredLock();
            return null;
        });
    }

    @Test
    public void mergedKeyMustNotExposeUnfinishedOuterObject() throws Exception {
        verify(false);
    }

    @Test
    public void mergedKeyMustNotExposeOuterObjectViaTwoBuilders() throws Exception {
        verify(true);
    }

    private void verify(boolean viaC) throws Exception {
        CompletableFuture<CacheKey> outerReady = new CompletableFuture<>();
        CompletableFuture<Thread> bReady = new CompletableFuture<>();
        CompletableFuture<Thread> cReady = new CompletableFuture<>();
        CompletableFuture<Thread> releasing = new CompletableFuture<>();
        CompletableFuture<Future<String>> observedResult = new CompletableFuture<>();
        CountDownLatch mergeReturned = new CountDownLatch(1);
        CountDownLatch finishOuter = new CountDownLatch(1);
        WriteLockManager locks = session.getIdentityMapAccessorInstance().getWriteLockManager();

        // A owns OUTER while the nested merge creates MERGED -> B.
        Future<?> merger = workers.submit(() -> {
            CacheKey outer = deferred(OUTER);
            Value unfinished = new Value();
            outer.setObject(unfinished);
            outerReady.complete(outer);
            bReady.get(10, TimeUnit.SECONDS);
            UnitOfWorkImpl uow = new UnitOfWorkImpl();
            uow.setParent(session);
            MergeManager merge = new MergeManager(uow);
            merge.setLockThread(Thread.currentThread());
            uow.setMergeManager(merge);
            Value merged = new Value();
            locks.appendLock(MERGED, merged, descriptor, merge, session);
            CacheKey related = locks.appendLock(B, new Value(), descriptor, merge, session);
            merged.related = (Value) related.getObject();
            assertTrue(merge.isTransitionedToDeferredLocks());
            CompletableFuture<Thread> entered = new CompletableFuture<>();
            Future<String> result = workers.submit(() -> {
                entered.complete(Thread.currentThread());
                Value observed = (Value)session.getIdentityMapAccessorInstance().getFromIdentityMapWithDeferredLock(MERGED, Value.class, descriptor);
                Value builder = viaC ? observed.related.related : observed.related;
                return builder.related.name;
            });
            Thread reader = entered.get(5, TimeUnit.SECONDS);
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (!ConcurrencyManager.getThreadsWaitingToReleaseDeferredLocksSnapshot().contains(reader)) {
                if (result.isDone()) fail("Reader finished before merge cleanup: " + result.get());
                assertTrue("No reader waiting", System.nanoTime() < deadline);
                Thread.sleep(1);
            }
            observedResult.complete(result);
            releasing.complete(Thread.currentThread());
            uow.releaseWriteLocks();
            mergeReturned.countDown();
            assertTrue(finishOuter.await(10, TimeUnit.SECONDS));
            unfinished.name = "complete";
            outer.releaseDeferredLock();
            return null;
        });

        try {
            CacheKey outer = outerReady.get(5, TimeUnit.SECONDS);
            // Build B -> OUTER or B -> C -> OUTER before A attempts its lookup.
            Future<?> middle = null;
            if (viaC) {
                middle = build(C, OUTER, cReady);
                cReady.get(5, TimeUnit.SECONDS);
            }
            Future<?> builder = build(B, viaC ? C : OUTER, bReady);
            Thread a = releasing.get(5, TimeUnit.SECONDS);
            if (!mergeReturned.await(3, TimeUnit.SECONDS)) {
                if (merger.isDone()) merger.get();
                if (builder.isDone()) builder.get();
                if (middle != null && middle.isDone()) middle.get();
                var waiting = ConcurrencyManager.getThreadsWaitingToReleaseDeferredLocksSnapshot();
                fail("Nested releaseWriteLocks stalled. Registered deferred waiters: A=" + waiting.contains(a)
                        + ", B=" + waiting.contains(bReady.get()) + ", C=" + (viaC && waiting.contains(cReady.get())));
            }

            if (!viaC) {
                // B may safely stay blocked on OUTER. If its lock drops, a real reader
                // must see a fully built graph, even through the back-reference.
                try {
                    builder.get(1, TimeUnit.SECONDS);
                } catch (TimeoutException e) {
                    assertTrue(ConcurrencyManager.getThreadsWaitingToReleaseDeferredLocksSnapshot().contains(bReady.get()));
                }
                assertSame(a, outer.getActiveThread());
            }
            checkReader(outer, false, viaC);
            Future<String> seen = observedResult.get(5, TimeUnit.SECONDS);
            try { seen.get(300,TimeUnit.MILLISECONDS); } catch (TimeoutException expected) { }
            finishOuter.countDown();
            merger.get(5, TimeUnit.SECONDS);
            builder.get(5, TimeUnit.SECONDS);
            if (middle != null) middle.get(5, TimeUnit.SECONDS);
            assertFalse(outer.isAcquired());
            checkReader(outer, true, viaC);
            assertEquals("Reader already waiting on MERGED saw partial OUTER", "complete", seen.get(5,TimeUnit.SECONDS));
        } finally {
            finishOuter.countDown();
            workers.shutdownNow();
            workers.awaitTermination(3, TimeUnit.SECONDS);
        }
    }

    private void checkReader(CacheKey outer, boolean finished, boolean viaC) {
        CacheKey read = session.getIdentityMapAccessorInstance().acquireReadLockOnCacheKeyNoWait(MERGED, Value.class, descriptor);
        if (finished) assertNotNull(read);
        if (read == null) return;
        try {
            Value merged = (Value) read.getObject();
            Value b = viaC ? merged.related.related : merged.related;
            assertSame(outer.getObject(), b.related);
            assertEquals("Reader reached unfinished OUTER through MERGED", "complete", b.related.name);
        } finally {
            read.releaseReadLock();
        }
    }
}
