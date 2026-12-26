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

package org.eclipse.persistence.descriptors.invalidation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Calendar;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/**
 * Fixed America/New_York instants for a 23-hour day, a 25-hour day, a gap, and an overlap.
 * Also checks that a stale 10:00 advance cannot replace a later setExpiryTime.
 * Does not change the JVM default time zone.
 */
@Timeout(value = 30, unit = TimeUnit.SECONDS)
public class DailyCacheInvalidationPolicyTimeTest {
    private static final ZoneId NEW_YORK = ZoneId.of("America/New_York");

    /** 2026-03-08 12:00, the spring-forward Sunday. */
    private static final long SPRING_NOON = 1772985600000L;

    /** 2026-03-07 12:00. Twenty-three hours before {@link #SPRING_NOON}. */
    private static final long SPRING_PREVIOUS_NOON = 1772902800000L;

    /** 2026-11-01 00:30, the earlier (only) offset. Twenty-five hours before the next midnight-thirty. */
    private static final long FALL_PREVIOUS = 1793507400000L;

    /** 2026-11-02 00:30. */
    private static final long FALL_NEXT = 1793597400000L;

    /** 2026-03-08 03:30, the gap adjustment of 02:30. */
    private static final long GAP_ADJUSTED = 1772955000000L;

    /** 2026-03-09 02:30. The configured hour again, which Calendar.add does not keep. */
    private static final long DAY_AFTER_GAP = 1773037800000L;

    /** 2026-11-01 01:30 at the earlier offset. Not Calendar's later 1793514600000. */
    private static final long OVERLAP_EARLIER = 1793511000000L;

    private static final long OVERLAP_LATER = 1793514600000L;

    @Test
    public void springForwardNoonIsTwentyThreeHours() {
        DailyCacheInvalidationPolicy.Expiry expiry = DailyCacheInvalidationPolicy.windowFor(
                12, 0, 0, 0, NEW_YORK, SPRING_NOON - 1);
        assertEquals(SPRING_NOON, expiry.nextMillis);
        assertEquals(SPRING_PREVIOUS_NOON, expiry.previousMillis);
        assertEquals(82_800_000L, expiry.nextMillis - expiry.previousMillis);
    }

    @Test
    public void fallBackFromMidnightIsTwentyFiveHours() {
        DailyCacheInvalidationPolicy.Expiry expiry = DailyCacheInvalidationPolicy.windowFor(
                0, 30, 0, 0, NEW_YORK, at(2026, 11, 1, 12, 0));
        assertEquals(FALL_PREVIOUS, expiry.previousMillis);
        assertEquals(FALL_NEXT, expiry.nextMillis);
        assertEquals(90_000_000L, expiry.nextMillis - expiry.previousMillis);
    }

    @Test
    public void gapDayKeepsConfiguredHour() {
        DailyCacheInvalidationPolicy.Expiry expiry = DailyCacheInvalidationPolicy.windowFor(
                2, 30, 0, 0, NEW_YORK, at(2026, 3, 8, 1, 0));
        assertEquals(GAP_ADJUSTED, expiry.nextMillis);
        assertEquals(2, expiry.hour);
    }

    @Test
    public void dayAfterGapKeepsConfiguredHour() {
        DailyCacheInvalidationPolicy.Expiry expiry = DailyCacheInvalidationPolicy.windowFor(
                2, 30, 0, 0, NEW_YORK, at(2026, 3, 8, 12, 0));
        assertEquals(DAY_AFTER_GAP, expiry.nextMillis);
        assertEquals(2, expiry.hour);
    }

    @Test
    public void overlapUsesEarlierOffset() {
        DailyCacheInvalidationPolicy.Expiry expiry = DailyCacheInvalidationPolicy.windowFor(
                1, 30, 0, 0, NEW_YORK, OVERLAP_EARLIER - 1);
        assertEquals(OVERLAP_EARLIER, expiry.nextMillis);
        assertNotEquals(OVERLAP_LATER, expiry.nextMillis);
    }

    /**
     * 2026-11-01 05:55Z is 01:55 EDT. Ten minutes later is 01:05 EST.
     * Rebuilding 01:05 picks 01:05 EDT, which has already passed, so the window rolls forward.
     */
    @Test
    public void overlapWhoseEarlierOffsetIsPastRollsForward() {
        long now = Instant.parse("2026-11-01T05:55:00Z").toEpochMilli();
        DailyCacheInvalidationPolicy.Expiry expiry = DailyCacheInvalidationPolicy.windowFor(1, 5, 0, 0, NEW_YORK, now);
        ZonedDateTime earlierToday = ZonedDateTime.of(2026, 11, 1, 1, 5, 0, 0, NEW_YORK);
        assertTrue(earlierToday.toInstant().toEpochMilli() < now);
        ZonedDateTime nextDay = ZonedDateTime.of(2026, 11, 2, 1, 5, 0, 0, NEW_YORK);
        assertEquals(nextDay.toInstant().toEpochMilli(), expiry.nextMillis);
    }

    @Test
    public void exportCalendarOnGapDayKeepsConfiguredHour() {
        DailyCacheInvalidationPolicy.Expiry expiry = DailyCacheInvalidationPolicy.windowFor(
                2, 30, 0, 0, NEW_YORK, at(2026, 3, 8, 1, 0));
        Calendar calendar = DailyCacheInvalidationPolicy.calendarForExport(expiry);
        assertEquals(2, calendar.get(Calendar.HOUR_OF_DAY));
        assertEquals(30, calendar.get(Calendar.MINUTE));
        assertNotEquals(GAP_ADJUSTED, calendar.getTimeInMillis());
        assertEquals(2026, calendar.get(Calendar.YEAR));
        assertEquals(Calendar.MARCH, calendar.get(Calendar.MONTH));
        assertEquals(9, calendar.get(Calendar.DAY_OF_MONTH));
    }

    @Test
    public void setExpiryTimeWinsOverConcurrentIncrement() throws Exception {
        DailyCacheInvalidationPolicy policy = new DailyCacheInvalidationPolicy(10, 0, 0, 0);
        long staleNext = System.currentTimeMillis() - 86_400_000L;
        DailyCacheInvalidationPolicy.Expiry stale = new DailyCacheInvalidationPolicy.Expiry(
                10, 0, 0, 0, ZoneId.systemDefault(), staleNext - 86_400_000L, staleNext);
        installExpiry(policy, stale);

        long now = System.currentTimeMillis();
        DailyCacheInvalidationPolicy.Expiry advanced = DailyCacheInvalidationPolicy.advance(stale, now);
        assertEquals(10, advanced.hour);
        assertTrue(advanced.nextMillis > stale.nextMillis);

        // The stale next instant is already past, so catch-up does not return early.
        policy.incrementExpiry();
        DailyCacheInvalidationPolicy.Expiry caughtUp = publishedExpiry(policy);
        assertEquals(10, caughtUp.hour);
        assertTrue(caughtUp.nextMillis > stale.nextMillis);

        policy.setExpiryTime(10, 0, 0, 0);
        policy.setExpiryTime(16, 0, 0, 0);
        assertFalse(policy.compareAndSetExpiry(stale, advanced));
        assertFields(policy, 16, 0, 0, 0);

        policy.incrementExpiry();
        assertFields(policy, 16, 0, 0, 0);
    }

    @Test
    public void timeOfDayDoesNotCatchUp() throws Exception {
        DailyCacheInvalidationPolicy policy = new DailyCacheInvalidationPolicy(10, 0, 0, 0);
        long staleNext = System.currentTimeMillis() - 86_400_000L;
        DailyCacheInvalidationPolicy.Expiry stale = new DailyCacheInvalidationPolicy.Expiry(
                10, 0, 0, 0, ZoneId.systemDefault(), staleNext - 86_400_000L, staleNext);
        installExpiry(policy, stale);
        assertTrue(publishedExpiry(policy).nextMillis < System.currentTimeMillis());

        assertEquals(LocalTime.of(10, 0), policy.getExpiryTimeOfDay());
        assertSame(stale, publishedExpiry(policy));
        assertEquals(staleNext, publishedExpiry(policy).nextMillis);
        assertEquals(LocalTime.of(10, 0), policy.getExpiryTimeOfDay());
        assertSame(stale, publishedExpiry(policy));
    }

    private static void assertFields(DailyCacheInvalidationPolicy policy, int hour, int minute, int second, int millisecond) {
        LocalTime time = policy.getExpiryTimeOfDay();
        assertEquals(hour, time.getHour());
        assertEquals(minute, time.getMinute());
        assertEquals(second, time.getSecond());
        assertEquals(millisecond, time.getNano() / 1_000_000);
    }

    private static void installExpiry(DailyCacheInvalidationPolicy policy, DailyCacheInvalidationPolicy.Expiry snapshot)
            throws Exception {
        expiryReference(policy).set(snapshot);
    }

    private static DailyCacheInvalidationPolicy.Expiry publishedExpiry(DailyCacheInvalidationPolicy policy) throws Exception {
        return expiryReference(policy).get();
    }

    @SuppressWarnings("unchecked")
    private static AtomicReference<DailyCacheInvalidationPolicy.Expiry> expiryReference(DailyCacheInvalidationPolicy policy)
            throws Exception {
        Field field = DailyCacheInvalidationPolicy.class.getDeclaredField("expiry");
        field.setAccessible(true);
        return (AtomicReference<DailyCacheInvalidationPolicy.Expiry>) field.get(policy);
    }

    private static long at(int year, int month, int day, int hour, int minute) {
        return ZonedDateTime.of(year, month, day, hour, minute, 0, 0, NEW_YORK).toInstant().toEpochMilli();
    }
}
