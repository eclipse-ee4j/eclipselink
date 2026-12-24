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

package org.eclipse.persistence.testing.tests.junit.invalidation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.eclipse.persistence.descriptors.invalidation.DailyCacheInvalidationPolicy;
import org.eclipse.persistence.internal.identitymaps.CacheKey;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/**
 * Daily expiry without a shared calendar. No database.
 * Daylight-saving instants are in {@code DailyCacheInvalidationPolicyTimeTest}.
 */
@Timeout(value = 120, unit = TimeUnit.SECONDS)
public class DailyCacheInvalidationPolicyTest {
    private static final long ONE_DAY_MILLIS = 86_400_000L;

    @Test
    public void sameLocalDayWhenTimeOfDayHasNotPassed() {
        LocalSlot slot = timeStillToday(true);
        Assumptions.assumeTrue(slot != null,
                "no local time at least 10 minutes ahead and 10 minutes before midnight");
        DailyCacheInvalidationPolicy policy = policyAt(slot);
        ZonedDateTime expected = ZonedDateTime.of(slot.date, slot.time, slot.zone);
        if (expected.toLocalTime().equals(slot.time)) {
            assertEquals(expected.toInstant().toEpochMilli(), policy.getExpiryTimeInMillis(new CacheKey(1)));
        }
        assertTimeFields(policy, slot.time);
        assertNotSame(policy.getExpiryTime(), policy.getExpiryTime());
    }

    @Test
    public void nextLocalDayWhenTimeOfDayHasPassed() {
        LocalSlot slot = timeStillToday(false);
        Assumptions.assumeTrue(slot != null,
                "no local time at least 10 minutes ago and 10 minutes after midnight");
        DailyCacheInvalidationPolicy policy = policyAt(slot);
        ZonedDateTime expected = ZonedDateTime.of(slot.date.plusDays(1), slot.time, slot.zone);
        if (expected.toLocalTime().equals(slot.time)) {
            assertEquals(expected.toInstant().toEpochMilli(), policy.getExpiryTimeInMillis(new CacheKey(1)));
        }
        assertTimeFields(policy, slot.time);
    }

    @Test
    public void callerTimeDoesNotCatchUpTheWindow() {
        LocalSlot slot = timeStillToday(true);
        Assumptions.assumeTrue(slot != null,
                "no local time at least 10 minutes ahead and 10 minutes before midnight");
        DailyCacheInvalidationPolicy policy = policyAt(slot);
        CacheKey key = new CacheKey(1);
        long sample = policy.getExpiryTimeInMillis(key);
        key.setReadTime(0);
        assertTrue(policy.isInvalidated(key, sample + ONE_DAY_MILLIS));
        assertEquals(sample, policy.getExpiryTimeInMillis(key));
    }

    @Test
    public void branches() {
        LocalSlot slot = timeStillToday(true);
        Assumptions.assumeTrue(slot != null,
                "no local time at least 10 minutes ahead and 10 minutes before midnight");
        DailyCacheInvalidationPolicy policy = policyAt(slot);
        long now = System.currentTimeMillis();
        CacheKey key = new CacheKey(1);

        key.setReadTime(now);
        assertFalse(policy.isInvalidated(key, now));

        key.setReadTime(0);
        assertTrue(policy.isInvalidated(key, now));

        key.setReadTime(0);
        assertFalse(policy.isInvalidated(key, 0L));

        // setReadTime resets invalidationState, so the invalid mark must be set after it.
        key.setReadTime(now);
        key.setInvalidationState(CacheKey.CACHE_KEY_INVALID);
        assertTrue(policy.isInvalidated(key, now));
    }

    @Test
    public void cloneDoesNotShareMutableState() {
        DailyCacheInvalidationPolicy original = new DailyCacheInvalidationPolicy(1, 2, 3, 4);
        DailyCacheInvalidationPolicy copy = (DailyCacheInvalidationPolicy) original.clone();
        assertNotSame(original, copy);
        assertEquals(original.getExpiryTime().getTimeInMillis(), copy.getExpiryTime().getTimeInMillis());
        assertFields(original, 1, 2, 3, 4);
        assertFields(copy, 1, 2, 3, 4);

        copy.setExpiryTime(5, 6, 7, 8);
        assertFields(original, 1, 2, 3, 4);
        assertFields(copy, 5, 6, 7, 8);

        original.setExpiryTime(9, 10, 11, 12);
        assertFields(copy, 5, 6, 7, 8);
        assertFields(original, 9, 10, 11, 12);

        Calendar exported = original.getExpiryTime();
        exported.add(Calendar.DAY_OF_YEAR, 1);
        assertFields(original, 9, 10, 11, 12);
    }

    @Test
    public void concurrentChecksAgree() throws Exception {
        DailyCacheInvalidationPolicy policy = policyAwayFromNow();
        Assumptions.assumeTrue(policy != null,
                "no local time at least 10 minutes from now and from midnight");
        int threads = 8;
        int iterations = 2000;
        CyclicBarrier start = new CyclicBarrier(threads);
        long[][] observed = new long[threads][iterations];
        AtomicReference<Throwable> failure = new AtomicReference<>();
        long before = policy.getExpiryTimeInMillis(new CacheKey(1));
        Thread[] workers = new Thread[threads];
        for (int index = 0; index < threads; index++) {
            int id = index;
            Thread worker = new Thread(() -> {
                try {
                    start.await();
                    CacheKey key = new CacheKey(1);
                    long previous = Long.MIN_VALUE;
                    for (int i = 0; i < iterations; i++) {
                        if (i % 2 == 0) {
                            key.setReadTime(0L);
                            policy.isInvalidated(key, before - 1);
                        } else {
                            key.setReadTime(Long.MAX_VALUE);
                            policy.isInvalidated(key, before + ONE_DAY_MILLIS);
                        }
                        long expiry = policy.getExpiryTimeInMillis(key);
                        policy.incrementExpiry();
                        if (expiry < before) {
                            throw new AssertionError("expiry moved backward from the sample: " + expiry + " < " + before);
                        }
                        if (expiry < previous) {
                            throw new AssertionError("expiry decreased from " + previous + " to " + expiry);
                        }
                        observed[id][i] = expiry;
                        previous = expiry;
                    }
                } catch (Throwable thrown) {
                    failure.compareAndSet(null, thrown);
                }
            }, "daily-cache-check-" + id);
            worker.setDaemon(true);
            workers[id] = worker;
        }
        for (Thread worker : workers) {
            worker.start();
        }
        for (Thread worker : workers) {
            worker.join(30_000L);
            assertFalse(worker.isAlive(), "worker did not finish");
        }
        if (failure.get() != null) {
            throw new AssertionError(failure.get());
        }
        long after = policy.getExpiryTimeInMillis(new CacheKey(1));
        for (long[] row : observed) {
            long previous = Long.MIN_VALUE;
            for (long value : row) {
                assertTrue(value >= before, value + " is before the initial sample " + before);
                assertTrue(after >= value, after + " is before an observed expiry " + value);
                assertTrue(value >= previous, value + " decreased from " + previous);
                previous = value;
            }
        }
    }

    @Test
    public void setExpiryTimeWinsOverConcurrentIncrement() throws Exception {
        DailyCacheInvalidationPolicy policy = new DailyCacheInvalidationPolicy(10, 0, 0, 0);
        // A fresh setExpiryTime window is already at or after the wall clock, so incrementExpiry
        // returns before compare-and-set. Install a 10:00 snapshot that is already due.
        installStaleTenOClock(policy);
        AtomicBoolean setterDone = new AtomicBoolean(false);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        CountDownLatch reachedCompareAndSet = new CountDownLatch(1);
        CountDownLatch publishSixteen = new CountDownLatch(1);
        AtomicInteger compareAndSetArrivals = new AtomicInteger();
        List<int[]> seen = new ArrayList<>();
        setBeforeCompareAndSet(policy, () -> {
            if (compareAndSetArrivals.getAndIncrement() == 0) {
                reachedCompareAndSet.countDown();
                try {
                    if (!publishSixteen.await(10, TimeUnit.SECONDS)) {
                        throw new AssertionError("setter did not publish 16:00 before compareAndSet");
                    }
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new AssertionError("interrupted before compareAndSet", interrupted);
                }
            }
        });
        try {
            Thread incrementer = new Thread(() -> {
                try {
                    CacheKey key = new CacheKey(1);
                    while (true) {
                        policy.incrementExpiry();
                        policy.getExpiryTimeInMillis(key);
                        synchronized (seen) {
                            seen.add(timeFields(policy));
                        }
                        if (setterDone.get()) {
                            break;
                        }
                    }
                } catch (Throwable thrown) {
                    failure.compareAndSet(null, thrown);
                }
            }, "daily-cache-increment");
            incrementer.setDaemon(true);
            Thread setter = new Thread(() -> {
                try {
                    assertTrue(reachedCompareAndSet.await(10, TimeUnit.SECONDS),
                            "incrementExpiry did not reach compareAndSet");
                    policy.setExpiryTime(10, 0, 0, 0);
                    policy.setExpiryTime(16, 0, 0, 0);
                } catch (Throwable thrown) {
                    failure.compareAndSet(null, thrown);
                } finally {
                    setterDone.set(true);
                    publishSixteen.countDown();
                }
            }, "daily-cache-setter");
            setter.setDaemon(true);
            incrementer.start();
            setter.start();
            setter.join(30_000L);
            assertFalse(setter.isAlive(), "setter did not finish");
            incrementer.join(30_000L);
            assertFalse(incrementer.isAlive(), "incrementer did not finish");
            if (failure.get() != null) {
                throw new AssertionError(failure.get());
            }
            assertTrue(compareAndSetArrivals.get() > 0, "compareAndSet was not reached");
            synchronized (seen) {
                assertFalse(seen.isEmpty(), "incrementer did not observe an expiry");
                for (int[] fields : seen) {
                    boolean ten = fields[0] == 10 && fields[1] == 0 && fields[2] == 0 && fields[3] == 0;
                    boolean sixteen = fields[0] == 16 && fields[1] == 0 && fields[2] == 0 && fields[3] == 0;
                    assertTrue(ten || sixteen,
                            "unexpected expiry fields " + fields[0] + ":" + fields[1] + ":" + fields[2] + "." + fields[3]);
                }
            }
            // The in-flight 10:00 advance has already landed or lost. Do not set 16:00 again.
            setBeforeCompareAndSet(policy, null);
            policy.incrementExpiry();
            assertFields(policy, 16, 0, 0, 0);
        } finally {
            setBeforeCompareAndSet(policy, null);
        }
    }

    private static DailyCacheInvalidationPolicy policyAwayFromNow() {
        LocalSlot slot = timeStillToday(true);
        if (slot == null) {
            slot = timeStillToday(false);
        }
        if (slot == null) {
            return null;
        }
        return policyAt(slot);
    }

    private static DailyCacheInvalidationPolicy policyAt(LocalSlot slot) {
        LocalTime time = slot.time;
        return new DailyCacheInvalidationPolicy(time.getHour(), time.getMinute(), time.getSecond(), time.getNano() / 1_000_000);
    }

    /**
     * A local time on today's date. {@code ahead} is at least 10 minutes from now and from midnight.
     * {@code false} is at least 10 minutes before now and after midnight. Null when that slot does not exist.
     */
    private static LocalSlot timeStillToday(boolean ahead) {
        ZoneId zone = ZoneId.systemDefault();
        ZonedDateTime now = ZonedDateTime.now(zone);
        LocalDate today = now.toLocalDate();
        ZonedDateTime earliest;
        ZonedDateTime latest;
        if (ahead) {
            earliest = now.plusMinutes(10);
            latest = today.plusDays(1).atStartOfDay(zone).minusMinutes(10);
        } else {
            earliest = today.atStartOfDay(zone).plusMinutes(10);
            latest = now.minusMinutes(10);
        }
        if (earliest.isAfter(latest)) {
            return null;
        }
        ZonedDateTime chosen = ahead ? earliest : latest;
        if (!chosen.toLocalDate().equals(today)) {
            return null;
        }
        return new LocalSlot(today, chosen.toLocalTime(), zone);
    }

    private static void assertTimeFields(DailyCacheInvalidationPolicy policy, LocalTime time) {
        assertFields(policy, time.getHour(), time.getMinute(), time.getSecond(), time.getNano() / 1_000_000);
    }

    private static void assertFields(DailyCacheInvalidationPolicy policy, int hour, int minute, int second, int millisecond) {
        int[] fields = timeFields(policy);
        assertEquals(hour, fields[0]);
        assertEquals(minute, fields[1]);
        assertEquals(second, fields[2]);
        assertEquals(millisecond, fields[3]);
    }

    private static int[] timeFields(DailyCacheInvalidationPolicy policy) {
        Calendar calendar = policy.getExpiryTime();
        return new int[] {
            calendar.get(Calendar.HOUR_OF_DAY),
            calendar.get(Calendar.MINUTE),
            calendar.get(Calendar.SECOND),
            calendar.get(Calendar.MILLISECOND)
        };
    }

    /** Hour 10, with nextMillis already before the wall clock, so incrementExpiry must catch up. */
    @SuppressWarnings("unchecked")
    private static void installStaleTenOClock(DailyCacheInvalidationPolicy policy) throws Exception {
        long nextMillis = System.currentTimeMillis() - 86_400_000L;
        long previousMillis = nextMillis - 86_400_000L;
        Class<?> expiryClass = Class.forName(
                "org.eclipse.persistence.descriptors.invalidation.DailyCacheInvalidationPolicy$Expiry");
        Constructor<?> constructor = expiryClass.getDeclaredConstructor(
                int.class, int.class, int.class, int.class, ZoneId.class, long.class, long.class);
        constructor.setAccessible(true);
        Object stale = constructor.newInstance(10, 0, 0, 0, ZoneId.systemDefault(), previousMillis, nextMillis);
        Field expiryField = DailyCacheInvalidationPolicy.class.getDeclaredField("expiry");
        expiryField.setAccessible(true);
        AtomicReference<Object> expiry = (AtomicReference<Object>) expiryField.get(policy);
        expiry.set(stale);
    }

    private static void setBeforeCompareAndSet(DailyCacheInvalidationPolicy policy, Runnable hook) throws Exception {
        Field field = DailyCacheInvalidationPolicy.class.getDeclaredField("beforeCompareAndSet");
        field.setAccessible(true);
        field.set(policy, hook);
    }

    private static final class LocalSlot {
        final LocalDate date;
        final LocalTime time;
        final ZoneId zone;

        LocalSlot(LocalDate date, LocalTime time, ZoneId zone) {
            this.date = date;
            this.time = time;
            this.zone = zone;
        }
    }
}
