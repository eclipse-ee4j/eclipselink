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

import org.junit.Test;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import org.eclipse.persistence.internal.helper.*;
import org.eclipse.persistence.internal.identitymaps.*;
import org.eclipse.persistence.internal.sessions.MergeManager;
import org.eclipse.persistence.sessions.interceptors.CacheKeyInterceptor;

public class OuterEvictionTest {
    static final WriteLockManager locks = new WriteLockManager();
    static void waitFor(CountDownLatch latch) {
        try {
            if (!latch.await(3, TimeUnit.SECONDS)) throw new AssertionError("event timeout");
        } catch (InterruptedException failure) {
            throw new AssertionError(failure);
        }
    }

    static void cache(boolean reentrant) throws Exception {
        CountDownLatch firstReleased = new CountDownLatch(1);
        CountDownLatch evictingSecond = new CountDownLatch(1);
        AtomicReference<CacheKey> second = new AtomicReference<>();
        AtomicReference<Throwable> failure = new AtomicReference<>();
        CacheIdentityMap map = new CacheIdentityMap(2, null, null, false) {
            @Override public Object remove(CacheKey victim) {
                if (victim == second.get()) evictingSecond.countDown();
                return super.remove(victim);
            }
        };
        Thread merger = new Thread(() -> {
            CacheKey b = map.acquireLockNoWait(2L, true);
            b.setObject("resident B");
            second.set(b);
            // B is an outer ordinary write hold.
            MergeManager merge = new MergeManager(null);
            CacheKey a = map.acquireLockNoWait(1L, true);
            // Pause only after the physical release. The callback models a context switch.
            merge.getAcquiredLocks().add(new CacheKeyInterceptor(a) {
                @Override public void release() {
                    super.release();
                    if (a.getDepth() != 0 || map.getCacheKeys().get(1L) != null) throw new AssertionError("unexpected A");
                    firstReleased.countDown();
                    waitFor(evictingSecond);
                }
            });
            if (reentrant) {
                if (map.acquireLockNoWait(2L, true) != b) throw new AssertionError("Wrong identity");
                merge.getAcquiredLocks().add(b);
            }
            map.getCacheKey(1L, false); // B is now the LRU entry.
            locks.releaseAllAcquiredLocks(merge);
            if (reentrant) {
                // The pending-unlink callback runs on another ordinary release before B drops.
                CacheKey unrelated = new CacheKey(4L);
                unrelated.acquire();
                unrelated.release();
            }
            b.release();
        }, "merger");
        Thread evictor = new Thread(() -> {
            waitFor(firstReleased);
            map.put(1L, "replacement A", null, 0L);
            map.put(3L, "C", null, 0L);
        }, "evictor");
        for (Thread thread : new Thread[]{merger,evictor}) {
            thread.setDaemon(true);
            thread.setUncaughtExceptionHandler((t,x) -> failure.set(x));
            thread.start();
        }
        waitFor(evictingSecond);
        merger.join(2000);
        evictor.join(1000);
        if (failure.get()!=null) throw new AssertionError(failure.get());
        System.out.printf("B depth=%d, B waiting writers=%d, merger=%s, evictor=%s%n", second.get().getDepth(), second.get().getNumberOfWritersWaiting(), merger.getState(), evictor.getState());
        if (merger.isAlive() || evictor.isAlive()) {
            for (Thread t : new Thread[]{merger, evictor}) {
                System.out.println(t.getName());
                for (StackTraceElement frame : t.getStackTrace()) System.out.println("  "+frame);
            }
            throw new AssertionError("eviction and merge stalled");
        }
        if (!"replacement A".equals(map.get(1L)) || !"C".equals(map.get(3L))) throw new AssertionError("lost a mapping");
    }

    @Test public void evictionWhileOuterWriterOwnsAnotherKey() throws Exception {
        cache(false);
    }

    @Test public void callbackCannotUnlinkWhileOuterWriterStillOwnsReentrantKey() throws Exception {
        cache(true);
    }

}
