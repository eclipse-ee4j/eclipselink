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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Calendar;
import java.util.TimeZone;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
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
        assertEquals(slot.time, expected.toLocalTime(), "chosen local time must exist");
        assertFalse(expected.toInstant().isBefore(Instant.now()), "chosen instant must still be ahead");
        assertEquals(expected.toInstant().toEpochMilli(), policy.getExpiryTimeInMillis(new CacheKey(1)));
        assertTimeFields(policy, slot.time);
        assertNotSame(policy.getExpiryTime(), policy.getExpiryTime());
    }

    @Test
    public void nextLocalDayWhenTimeOfDayHasPassed() {
        LocalSlot slot = timeStillToday(false);
        Assumptions.assumeTrue(slot != null,
                "no local time at least 10 minutes ago and 10 minutes after midnight");
        DailyCacheInvalidationPolicy policy = policyAt(slot);
        ZonedDateTime todayAtTime = ZonedDateTime.of(slot.date, slot.time, slot.zone);
        assertFalse(todayAtTime.toInstant().isAfter(Instant.now()), "chosen instant must already have passed");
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
    public void expiryTimeOfDayRoundTrip() {
        LocalTime time = LocalTime.of(1, 2, 3, 4_000_000);
        DailyCacheInvalidationPolicy policy = new DailyCacheInvalidationPolicy();
        policy.setExpiryTimeOfDay(time);
        assertEquals(time, policy.getExpiryTimeOfDay());
        assertEquals(4_000_000, policy.getExpiryTimeOfDay().getNano());
    }

    @Test
    @SuppressWarnings({"deprecation", "removal"})
    public void calendarSetterIgnoresZoneAndDate() {
        DailyCacheInvalidationPolicy byInts = new DailyCacheInvalidationPolicy(1, 2, 3, 4);
        TimeZone probeZone = TimeZone.getTimeZone("UTC");
        if (probeZone.hasSameRules(TimeZone.getDefault())) {
            probeZone = TimeZone.getTimeZone("America/New_York");
        }
        assertFalse(probeZone.hasSameRules(TimeZone.getDefault()));
        Calendar probe = Calendar.getInstance(probeZone);
        probe.clear();
        probe.set(Calendar.YEAR, 1999);
        probe.set(Calendar.MONTH, Calendar.JANUARY);
        probe.set(Calendar.DAY_OF_MONTH, 2);
        probe.set(Calendar.HOUR_OF_DAY, 1);
        probe.set(Calendar.MINUTE, 2);
        probe.set(Calendar.SECOND, 3);
        probe.set(Calendar.MILLISECOND, 4);

        DailyCacheInvalidationPolicy fromCalendar = new DailyCacheInvalidationPolicy(8, 8, 8, 8);
        fromCalendar.setExpiryTime(probe);
        assertEquals(LocalTime.of(1, 2, 3, 4_000_000), fromCalendar.getExpiryTimeOfDay());
        assertEquals(byInts.getExpiryTimeInMillis(new CacheKey(1)),
                fromCalendar.getExpiryTimeInMillis(new CacheKey(1)));
    }

    @Test
    public void rejectsSubMillisecond() {
        DailyCacheInvalidationPolicy policy = new DailyCacheInvalidationPolicy(1, 2, 3, 4);
        LocalTime before = policy.getExpiryTimeOfDay();
        // 1 nano, 1 microsecond (aligned, not a whole millisecond), and 1 ns past 1 ms.
        for (int nano : new int[] {1, 1_000, 1_000_001}) {
            int rejected = nano;
            IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class,
                    () -> policy.setExpiryTimeOfDay(LocalTime.of(1, 2, 3, rejected)));
            assertEquals("expiry time of day must have whole milliseconds", thrown.getMessage());
            assertEquals(before, policy.getExpiryTimeOfDay());
        }
    }

    @Test
    public void acceptsWholeMillisecondNanos() {
        DailyCacheInvalidationPolicy policy = new DailyCacheInvalidationPolicy(8, 8, 8, 8);
        policy.setExpiryTimeOfDay(LocalTime.of(1, 2, 3, 1_000_000));
        assertEquals(1_000_000, policy.getExpiryTimeOfDay().getNano());
        policy.setExpiryTimeOfDay(LocalTime.of(1, 2, 3, 999_000_000));
        assertEquals(999_000_000, policy.getExpiryTimeOfDay().getNano());
    }

    @Test
    public void rejectsNullTimeOfDay() {
        DailyCacheInvalidationPolicy policy = new DailyCacheInvalidationPolicy(1, 2, 3, 4);
        LocalTime before = policy.getExpiryTimeOfDay();
        NullPointerException thrown = assertThrows(NullPointerException.class, () -> policy.setExpiryTimeOfDay(null));
        assertEquals("expiryTime", thrown.getMessage());
        assertEquals(before, policy.getExpiryTimeOfDay());
    }

    @Test
    public void cloneDoesNotShareTimeOfDay() {
        LocalTime originalTime = LocalTime.of(1, 2, 3, 4_000_000);
        DailyCacheInvalidationPolicy original = new DailyCacheInvalidationPolicy(1, 2, 3, 4);
        DailyCacheInvalidationPolicy copy = (DailyCacheInvalidationPolicy) original.clone();
        assertNotSame(original, copy);
        assertEquals(originalTime, original.getExpiryTimeOfDay());
        assertEquals(originalTime, copy.getExpiryTimeOfDay());

        LocalTime copyTime = LocalTime.of(5, 6, 7, 8_000_000);
        copy.setExpiryTimeOfDay(copyTime);
        assertEquals(originalTime, original.getExpiryTimeOfDay());
        assertEquals(copyTime, copy.getExpiryTimeOfDay());

        LocalTime replaced = LocalTime.of(9, 10, 11, 12_000_000);
        original.setExpiryTimeOfDay(replaced);
        assertEquals(copyTime, copy.getExpiryTimeOfDay());
        assertEquals(replaced, original.getExpiryTimeOfDay());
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
        for (int step = 0; step < 24 * 60; step++) {
            if (ahead && chosen.isAfter(latest)) {
                return null;
            }
            if (!ahead && chosen.isBefore(earliest)) {
                return null;
            }
            if (chosen.toLocalDate().equals(today)) {
                LocalTime time = chosen.toLocalTime();
                LocalDateTime local = LocalDateTime.of(today, time);
                if (!zone.getRules().getValidOffsets(local).isEmpty()) {
                    ZonedDateTime rebuilt = ZonedDateTime.of(local, zone);
                    boolean onIntendedSide = ahead
                            ? !rebuilt.toInstant().isBefore(earliest.toInstant())
                            : !rebuilt.toInstant().isAfter(latest.toInstant());
                    if (onIntendedSide && rebuilt.toLocalDate().equals(today) && rebuilt.toLocalTime().equals(time)) {
                        return new LocalSlot(today, time, zone);
                    }
                }
            }
            chosen = ahead ? chosen.plusMinutes(1) : chosen.minusMinutes(1);
        }
        return null;
    }

    private static void assertTimeFields(DailyCacheInvalidationPolicy policy, LocalTime time) {
        assertFields(policy, time.getHour(), time.getMinute(), time.getSecond(), time.getNano() / 1_000_000);
    }

    private static void assertFields(DailyCacheInvalidationPolicy policy, int hour, int minute, int second, int millisecond) {
        LocalTime time = policy.getExpiryTimeOfDay();
        assertEquals(hour, time.getHour());
        assertEquals(minute, time.getMinute());
        assertEquals(second, time.getSecond());
        assertEquals(millisecond, time.getNano() / 1_000_000);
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
