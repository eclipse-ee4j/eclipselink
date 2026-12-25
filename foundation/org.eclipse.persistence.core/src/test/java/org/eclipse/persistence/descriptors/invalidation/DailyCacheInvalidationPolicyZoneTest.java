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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.time.ZoneId;
import java.util.Calendar;
import java.util.Date;
import java.util.GregorianCalendar;
import java.util.Locale;
import java.util.SimpleTimeZone;
import java.util.TimeZone;
import java.util.concurrent.TimeUnit;

import org.eclipse.persistence.internal.identitymaps.CacheKey;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/**
 * The zone captured when a daily policy is configured.
 * Each test restores the default zone and FORMAT locale.
 */
@Timeout(value = 30, unit = TimeUnit.SECONDS)
@SuppressWarnings({"deprecation", "removal"})
public class DailyCacheInvalidationPolicyZoneTest {
    @Test
    public void formatLocaleZoneBeatsTheJvmDefault() {
        withDefaults(Locale.forLanguageTag("en-US-u-tz-inccu"), TimeZone.getTimeZone("UTC"), () -> {
            Calendar expected = hourAhead();
            DailyCacheInvalidationPolicy policy = policyFrom(expected);
            assertEquals("Asia/Calcutta", expected.getTimeZone().getID());
            assertSameInstant(expected, policy);
            assertEquals("UTC", TimeZone.getDefault().getID());
        });
    }

    @Test
    public void customFixedOffsetDoesNotAskZoneRules() {
        SimpleTimeZone zone = new SimpleTimeZone(19_800_000, "TenantZone");
        withDefaults(Locale.US, zone, () -> {
            Calendar expected = hourAhead();
            DailyCacheInvalidationPolicy policy = policyFrom(expected);
            assertSameInstant(expected, policy);
            assertEquals("TenantZone", policy.expiryTime.getTimeZone().getID());
        });
    }

    @Test
    public void customZoneIsNotSharedWithExportedOrProtectedCalendars() {
        SimpleTimeZone zone = new SimpleTimeZone(19_800_000, "TenantZone");
        withDefaults(Locale.US, zone, () -> {
            Calendar expected = hourAhead();
            DailyCacheInvalidationPolicy policy = policyFrom(expected);
            DailyCacheInvalidationPolicy copy = (DailyCacheInvalidationPolicy) policy.clone();

            copy.getExpiryTime().getTimeZone().setRawOffset(0);
            assertSameInstant(expected, policy);
            assertSameInstant(expected, copy);

            policy.expiryTime.getTimeZone().setRawOffset(0);
            assertEquals(zone.getRawOffset(), policy.previousExpiry.getTimeZone().getRawOffset());
            policy.previousExpiry.getTimeZone().setRawOffset(0);
            assertSameInstant(expected, policy);
            assertSameInstant(expected, copy);

            int protectedOffset = policy.expiryTime.getTimeZone().getRawOffset();
            copy.expiryTime.getTimeZone().setRawOffset(0);
            assertEquals(protectedOffset, policy.expiryTime.getTimeZone().getRawOffset());
        });
    }

    @Test
    public void customDaylightRulesMoveTheInstant() {
        SimpleTimeZone zone = new SimpleTimeZone(0, "TenantDst");
        zone.setDSTSavings(3_600_000);
        zone.setStartRule(Calendar.MARCH, 8, 2 * 3_600_000);
        zone.setEndRule(Calendar.NOVEMBER, 1, 2 * 3_600_000);
        long summer = Instant.parse("2026-07-01T00:00:00Z").toEpochMilli();
        long winter = Instant.parse("2026-01-15T00:00:00Z").toEpochMilli();

        DailyCacheInvalidationPolicy.Expiry summerExpiry = DailyCacheInvalidationPolicy.windowFor(
                10, 15, 12, 123, zone, summer);
        DailyCacheInvalidationPolicy.Expiry winterExpiry = DailyCacheInvalidationPolicy.windowFor(
                10, 15, 12, 123, zone, winter);

        assertEquals(calendarAt(zone, summer, 10, 15, 12, 123), summerExpiry.nextMillis);
        assertEquals(calendarAt(zone, winter, 10, 15, 12, 123), winterExpiry.nextMillis);
        assertTrue(zone.inDaylightTime(new Date(summerExpiry.nextMillis)));
        assertFalse(zone.inDaylightTime(new Date(winterExpiry.nextMillis)));
        assertNotEquals(summerExpiry.nextMillis - Instant.parse("2026-07-01T10:15:12.123Z").toEpochMilli(), 0);
    }

    @Test
    public void thaiExportUsesTheCalculatedChronology() {
        withDefaults(Locale.forLanguageTag("th-TH"), TimeZone.getTimeZone("UTC"), () -> {
            Calendar expected = hourAhead();
            assertEquals("sun.util.BuddhistCalendar", expected.getClass().getName());
            DailyCacheInvalidationPolicy policy = policyFrom(expected);
            Calendar exported = policy.getExpiryTime();
            assertEquals(expected.getTimeInMillis(), policy.getExpiryTimeInMillis(new CacheKey(1)));
            assertEquals(expected.getTimeInMillis(), exported.getTimeInMillis());
            assertEquals(expected.toInstant().atZone(ZoneId.of("UTC")).getYear(), exported.get(Calendar.YEAR));
            assertTrue(exported.get(Calendar.YEAR) > 2000);
        });
    }

    @Test
    public void laterDefaultChangeDoesNotMoveAConfiguredPolicy() {
        withDefaults(Locale.US, TimeZone.getTimeZone("UTC"), () -> {
            Calendar expected = hourAhead();
            DailyCacheInvalidationPolicy policy = policyFrom(expected);
            long runtime = policy.getExpiryTimeInMillis(new CacheKey(1));
            TimeZone.setDefault(TimeZone.getTimeZone("Pacific/Honolulu"));
            assertEquals(runtime, policy.getExpiryTimeInMillis(new CacheKey(1)));
            assertEquals(expected.getTimeInMillis(), runtime);

            Calendar honolulu = hourAhead();
            policy.setExpiryTime(honolulu.get(Calendar.HOUR_OF_DAY), honolulu.get(Calendar.MINUTE), 12, 123);
            assertSameInstant(honolulu, policy);
        });
    }

    @Test
    public void defaultConstructorUsesTheCalendarZone() {
        withDefaults(Locale.forLanguageTag("en-US-u-tz-inccu"), TimeZone.getTimeZone("UTC"), () -> {
            Calendar calcutta = Calendar.getInstance();
            DailyCacheInvalidationPolicy policy = new DailyCacheInvalidationPolicy();
            assertEquals("Asia/Calcutta", policy.expiryTime.getTimeZone().getID());
            assertTrue(Math.abs(policy.expiryTime.getTimeInMillis() - calcutta.getTimeInMillis()) < 2_000L);
            assertEquals(calcutta.get(Calendar.HOUR_OF_DAY), policy.getExpiryTimeOfDay().getHour());
        });
    }

    @Test
    public void protectedFieldsStillLinkAndDoNotDriveExpiry() {
        withDefaults(Locale.US, TimeZone.getTimeZone("UTC"), () -> {
            Calendar expected = hourAhead();
            DailyCacheInvalidationPolicy policy = policyFrom(expected);
            assertNotNull(policy.expiryTime);
            assertNotNull(policy.previousExpiry);
            assertEquals(expected.getTimeInMillis(), policy.expiryTime.getTimeInMillis());
            assertTrue(policy.previousExpiry.getTimeInMillis() < policy.expiryTime.getTimeInMillis());

            long runtime = policy.getExpiryTimeInMillis(new CacheKey(1));
            policy.expiryTime.add(Calendar.HOUR_OF_DAY, 5);
            assertEquals(runtime, policy.getExpiryTimeInMillis(new CacheKey(1)));
            assertEquals(expected.get(Calendar.HOUR_OF_DAY), policy.getExpiryTimeOfDay().getHour());

            DailyCacheInvalidationPolicy copy = (DailyCacheInvalidationPolicy) policy.clone();
            assertNotSame(policy.expiryTime, copy.expiryTime);
            long originalField = policy.expiryTime.getTimeInMillis();
            copy.expiryTime.add(Calendar.DAY_OF_YEAR, 1);
            assertEquals(originalField, policy.expiryTime.getTimeInMillis());
            assertEquals(runtime, policy.getExpiryTimeInMillis(new CacheKey(1)));
            assertEquals(expected.get(Calendar.HOUR_OF_DAY), policy.getExpiryTimeOfDay().getHour());
        });
    }

    private static void assertSameInstant(Calendar expected, DailyCacheInvalidationPolicy policy) {
        long millis = expected.getTimeInMillis();
        assertEquals(millis, policy.getExpiryTimeInMillis(new CacheKey(1)));
        assertEquals(millis, policy.getExpiryTime().getTimeInMillis());
    }

    private static DailyCacheInvalidationPolicy policyFrom(Calendar expected) {
        return new DailyCacheInvalidationPolicy(
                expected.get(Calendar.HOUR_OF_DAY), expected.get(Calendar.MINUTE), 12, 123);
    }

    private static Calendar hourAhead() {
        Calendar expected = Calendar.getInstance();
        expected.add(Calendar.HOUR_OF_DAY, 1);
        expected.set(Calendar.SECOND, 12);
        expected.set(Calendar.MILLISECOND, 123);
        return expected;
    }

    private static long calendarAt(TimeZone zone, long anchor, int hour, int minute, int second, int millisecond) {
        Calendar calendar = new GregorianCalendar(zone);
        calendar.setTimeInMillis(anchor);
        calendar.set(Calendar.HOUR_OF_DAY, hour);
        calendar.set(Calendar.MINUTE, minute);
        calendar.set(Calendar.SECOND, second);
        calendar.set(Calendar.MILLISECOND, millisecond);
        return calendar.getTimeInMillis();
    }

    private static void withDefaults(Locale locale, TimeZone zone, Runnable check) {
        Locale savedLocale = Locale.getDefault(Locale.Category.FORMAT);
        TimeZone savedZone = TimeZone.getDefault();
        try {
            Locale.setDefault(Locale.Category.FORMAT, locale);
            TimeZone.setDefault(zone);
            check.run();
        } finally {
            TimeZone.setDefault(savedZone);
            Locale.setDefault(Locale.Category.FORMAT, savedLocale);
        }
    }
}
