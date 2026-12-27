package org.eclipse.persistence.testing.tests.junit.helper;

import org.junit.Test;
import java.lang.reflect.Field;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import org.eclipse.persistence.internal.helper.*;
import org.eclipse.persistence.internal.identitymaps.*;
import org.eclipse.persistence.internal.sessions.MergeManager;
import org.eclipse.persistence.sessions.interceptors.CacheKeyInterceptor;

public class CacheEvictionTest {
    static final WriteLockManager locks = new WriteLockManager();
    static void overflow(boolean isolated) throws Exception {
        CacheKey key = new CacheKey(1L, new Object(), null, 0, isolated);
        try {
            Field counter = ConcurrencyManager.class.getDeclaredField("nextAcquisitionId");
            counter.setAccessible(true);
            counter.setInt(key, -1);
            System.out.println("Seeded nextAcquisitionId = -1");
        } catch (NoSuchFieldException expectedOnBase) {
            System.out.println("No acquisition counter on this revision");
        }
        if (isolated) {
            key.acquire();
            key.release();
        } else {
            MergeManager merge = new MergeManager(null);
            key.acquire(true);
            merge.getAcquiredLocks().add(key);
            locks.releaseAllAcquiredLocks(merge);
        }
        AtomicBoolean acquired = new AtomicBoolean();
        Thread competingWriter = new Thread(() -> {
            if (key.acquireIfUnownedNoWait()) {
                acquired.set(true);
                key.release();
            }
        });
        competingWriter.start();
        competingWriter.join(2000);
        System.out.printf("isolated=%b, final depth=%d, competitor acquired=%b%n", isolated, key.getDepth(), acquired.get());
        if (key.getDepth() != 0 || !acquired.get()) throw new AssertionError("leaked acquisition");
    }

    static void waitFor(CountDownLatch latch) {
        try {
            if (!latch.await(3, TimeUnit.SECONDS)) throw new AssertionError("event timeout");
        } catch (InterruptedException failure) {
            throw new AssertionError(failure);
        }
    }

    static void cache() throws Exception {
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
            CacheKey b = map.acquireLockNoWait(2L, true);
            b.setObject("resident B");
            second.set(b);
            merge.getAcquiredLocks().add(b);
            map.getCacheKey(1L, false); // B is now the LRU entry.
            locks.releaseAllAcquiredLocks(merge);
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

    @Test public void evictionWhileMergeOwnsAnotherKey() throws Exception {
        cache();
    }

    // Accelerated boundary checks. Only these two tests set the counter by reflection.
    @Test public void ordinaryMergeAfterCounterWrap() throws Exception {
        overflow(false);
    }

    @Test public void isolatedKeyAfterCounterWrap() throws Exception {
        overflow(true);
    }
}
