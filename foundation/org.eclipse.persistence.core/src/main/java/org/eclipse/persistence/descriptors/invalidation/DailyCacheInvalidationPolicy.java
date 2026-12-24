/*
 * Copyright (c) 1998, 2026 Oracle and/or its affiliates. All rights reserved.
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
//     Oracle - initial API and implementation from Oracle TopLink
package org.eclipse.persistence.descriptors.invalidation;

import org.eclipse.persistence.internal.identitymaps.CacheKey;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Calendar;
import java.util.Objects;
import java.util.TimeZone;
import java.util.concurrent.atomic.AtomicReference;

/**
 * PUBLIC:
 * A {@linkplain CacheInvalidationPolicy} that allows objects to expire every day at a specific time.
 * A daily cache invalidation policy is created with an hour, minute, second and millisecond
 * when objects will expire. Objects will expire in the cache every day at that time.
 * @see CacheInvalidationPolicy
 */
public class DailyCacheInvalidationPolicy extends CacheInvalidationPolicy {
    /** A 24-hour estimate used only to jump close to the right local day. */
    private static final long DAY_MILLIS = 86_400_000L;

    /**
     * How far a 24-hour estimate can miss after a 23-hour or 25-hour local day.
     * The correction is a few local days, not one step per stale day.
     */
    private static final int MAX_DAY_ADJUSTMENTS = 8;

    /** Gap days in a row this export will step past before keeping the stored fields anyway. */
    private static final int MAX_EXPORT_GAP_STEPS = 3;

    /**
     * The published window. Replaced as a whole so cache checks never share a {@link Calendar}.
     * Not final: {@link #clone()} must install a new reference.
     */
    private AtomicReference<Expiry> expiry = new AtomicReference<>();

    /**
     * INTERNAL:
     * Default constructor for Project XML
     * if setters are not called to set expiry times, expiry time will be the time of
     * day at which this object is instantiated.
     */
    public DailyCacheInvalidationPolicy() {
        long now = System.currentTimeMillis();
        ZoneId zone = ZoneId.systemDefault();
        ZonedDateTime current = Instant.ofEpochMilli(now).atZone(zone);
        LocalTime localTime = current.toLocalTime();
        int millisecond = localTime.getNano() / 1_000_000;
        long previousMillis = localMillis(current.toLocalDate().minusDays(1), localTime, zone);
        expiry.set(new Expiry(localTime.getHour(), localTime.getMinute(), localTime.getSecond(),
                millisecond, zone, previousMillis, now));
    }

    /**
     * PUBLIC:
     * Construct a daily policy that will allow objects to expire at a specific time of day.
     * Provide the hour, minute, second and millisecond.  Objects that make use of this policy
     * will be set to expire at that exact time every day.
     */
    public DailyCacheInvalidationPolicy(int hour, int minute, int second, int millisecond) {
        setExpiryTime(hour, minute, second, millisecond);
    }

    /**
     * INTERNAL:
     * Return the next expiry time.
     */
    @Override
    public long getExpiryTimeInMillis(CacheKey key) {
        incrementExpiry();
        return expiry.get().nextMillis;
    }

    /**
     * PUBLIC:
     * Return the configured time of day. The nanosecond field is the stored
     * millisecond times 1_000_000. This is not the cache expiry instant.
     * {@link #getExpiryTimeInMillis(CacheKey)} is that instant.
     */
    public LocalTime getExpiryTimeOfDay() {
        Expiry snapshot = expiry.get();
        return LocalTime.of(snapshot.hour, snapshot.minute, snapshot.second,
                snapshot.millisecond * 1_000_000);
    }

    /**
     * INTERNAL:
     * Return a new calendar whose hour, minute, second and millisecond are the
     * stored time of day. Used for deployment XML and project source generation.
     * This is not the cache expiry instant when that instant was adjusted across
     * a daylight-saving gap.
     * {@link #getExpiryTimeInMillis(CacheKey)} is the cache expiry.
     *
     * @deprecated Since 6.0, for removal no earlier than 7.0.
     *             Use {@link #getExpiryTimeOfDay()} for the stored time of day.
     *             Sessions XML still marshals this calendar. The written
     *             {@code xsd:dateTime} has no offset. Do not replace this method
     *             with an {@code OffsetDateTime}.
     */
    @Deprecated(forRemoval = true, since = "6.0")
    public Calendar getExpiryTime() {
        return calendarForExport(expiry.get());
    }

    /**
     * INTERNAL:
     * Return true if this object has expired or is invalid
     */
    @Override
    public boolean isInvalidated(CacheKey key, long currentTimeMillis) {
        if (key.getInvalidationState() == CacheKey.CACHE_KEY_INVALID) {
            return true;
        }

        // One snapshot for the whole check. Do not catch up before choosing the branch:
        // the passed time can still be before an expiry the wall clock has already passed.
        Expiry snapshot = expiry.get();
        long expiryMillis = snapshot.nextMillis;
        long readTime = key.getReadTime();

        if (currentTimeMillis < expiryMillis) {
            long previousExpiryMillis = snapshot.previousMillis;
            if (readTime >= previousExpiryMillis) {
                // both current time and read time are between expiry yesterday and expiry today - not expired
                return false;
            } else if (currentTimeMillis >= previousExpiryMillis) {
                // read time is less than previous expiry and current time is after it. - expired and need update of expiry
                return true;
            } else {
                // read time is before previous expiry and so is current time - strange case, but not expired
                return false;
            }
        } else {
            // Move the window from the wall clock only. The branch result stays on this snapshot.
            incrementExpiry();
            if (readTime < expiryMillis) {
                // current time is greater than expiry and read time is before - expire and update expiry
                return true;
            } else {
                // current time and read time are greater than expiry - no expire and update expiry
                return false;
            }
        }
    }

    /**
     * INTERNAL:
     * Move the published window forward to the configured local time.
     * The wall clock must be strictly after the published expiry. An equal instant does not move.
     * A compare-and-set that loses rereads the window, so a concurrent {@link #setExpiryTime(int, int, int, int)}
     * is not overwritten by an advance of the previous time of day.
     */
    public void incrementExpiry() {
        long now = System.currentTimeMillis();
        Expiry current = expiry.get();
        if (now <= current.nextMillis) {
            return;
        }
        Expiry advanced = advance(current, now);
        while (true) {
            if (compareAndSetExpiry(current, advanced)) {
                return;
            }
            current = expiry.get();
            if (now <= current.nextMillis) {
                return;
            }
            if (differentTime(current, advanced)) {
                advanced = advance(current, now);
                continue;
            }
            if (current.nextMillis >= advanced.nextMillis) {
                return;
            }
            advanced = advance(current, now);
        }
    }

    /**
     * PUBLIC:
     * Set a new expiry time for this object.
     * <p>
     * Provide the hour, minute, second and millisecond.  Objects which make use of this policy
     * will be set to expire at that exact time every day.
     */
    public void setExpiryTime(int hour, int minute, int second, int millisecond) {
        expiry.set(windowFor(hour, minute, second, millisecond, ZoneId.systemDefault(), System.currentTimeMillis()));
    }

    /**
     * PUBLIC:
     * Set the time of day. Null is rejected. A nanosecond field that is not a
     * whole number of milliseconds is rejected. The zone is the JVM default,
     * the same rule as {@link #setExpiryTime(int, int, int, int)}.
     */
    public void setExpiryTimeOfDay(LocalTime expiryTime) {
        Objects.requireNonNull(expiryTime, "expiryTime");
        int nano = expiryTime.getNano();
        if (nano % 1_000_000 != 0) {
            throw new IllegalArgumentException(
                    "expiry time of day must have whole milliseconds");
        }
        setExpiryTime(expiryTime.getHour(), expiryTime.getMinute(),
                expiryTime.getSecond(), nano / 1_000_000);
    }

    /**
     * INTERNAL:
     * Set the expiry time from deployment XML. Only hour, minute, second, and
     * millisecond are kept. The date and the calendar zone are ignored.
     *
     * @deprecated Since 6.0, for removal no earlier than 7.0.
     *             Use {@link #setExpiryTimeOfDay(LocalTime)}. The same four
     *             fields are kept, and the zone is still the JVM default.
     */
    @Deprecated(forRemoval = true, since = "6.0")
    public void setExpiryTime(Calendar calendar) {
        setExpiryTimeOfDay(LocalTime.of(
                calendar.get(Calendar.HOUR_OF_DAY),
                calendar.get(Calendar.MINUTE),
                calendar.get(Calendar.SECOND),
                calendar.get(Calendar.MILLISECOND) * 1_000_000));
    }

    @Override
    public Object clone() {
        DailyCacheInvalidationPolicy clone = (DailyCacheInvalidationPolicy) super.clone();
        // New box, same snapshot. setExpiryTime on either side must not move the other.
        clone.expiry = new AtomicReference<>(this.expiry.get());
        return clone;
    }

    /**
     * Publish {@code advanced} only while {@code expected} is still the published window.
     * {@link #incrementExpiry()} is the production caller.
     */
    boolean compareAndSetExpiry(Expiry expected, Expiry advanced) {
        return expiry.compareAndSet(expected, advanced);
    }

    /**
     * The expiry window for this time of day at {@code nowMillis}, in {@code zone}.
     * The same package test calls this. It is not a public API.
     */
    static Expiry windowFor(int hour, int minute, int second, int millisecond, ZoneId zone, long nowMillis) {
        int[] timeOfDay = normalize(hour, minute, second, millisecond);
        hour = timeOfDay[0];
        minute = timeOfDay[1];
        second = timeOfDay[2];
        millisecond = timeOfDay[3];
        LocalTime localTime = LocalTime.of(hour, minute, second, millisecond * 1_000_000);
        LocalDate date = Instant.ofEpochMilli(nowMillis).atZone(zone).toLocalDate();
        long candidateMillis = localMillis(date, localTime, zone);
        // An equal instant is already the next expiry. Only a later clock rolls forward.
        if (nowMillis > candidateMillis) {
            long estimatedDays = (nowMillis - candidateMillis) / DAY_MILLIS;
            if (estimatedDays > 0) {
                date = date.plusDays(estimatedDays);
            }
        }
        for (int adjustment = 0; adjustment < MAX_DAY_ADJUSTMENTS; adjustment++) {
            long nextMillis = localMillis(date, localTime, zone);
            long previousMillis = localMillis(date.minusDays(1), localTime, zone);
            if (previousMillis >= nextMillis) {
                throw new IllegalStateException("daily expiry previous instant is not before the next instant");
            }
            if (nextMillis < nowMillis) {
                date = date.plusDays(1);
                continue;
            }
            if (previousMillis > nowMillis) {
                date = date.minusDays(1);
                continue;
            }
            return new Expiry(hour, minute, second, millisecond, zone, previousMillis, nextMillis);
        }
        throw new IllegalStateException("could not place a daily expiry window");
    }

    /**
     * A new calendar whose time fields are the stored time of day, on a local date where that time exists.
     * Not {@code setTimeInMillis} of the cache expiry: a gap-adjusted instant would report a different hour
     * and project generation would persist that hour.
     */
    static Calendar calendarForExport(Expiry snapshot) {
        LocalTime storedTime = LocalTime.of(snapshot.hour, snapshot.minute, snapshot.second, snapshot.millisecond * 1_000_000);
        LocalDate date = Instant.ofEpochMilli(snapshot.nextMillis).atZone(snapshot.zone).toLocalDate();
        for (int step = 0; step < MAX_EXPORT_GAP_STEPS && !localTimeExists(snapshot.zone, date, storedTime); step++) {
            date = date.plusDays(1);
        }
        Calendar calendar = Calendar.getInstance(TimeZone.getTimeZone(snapshot.zone));
        // clear so a leftover WEEK_OF_YEAR cannot override the date we set.
        calendar.clear();
        calendar.set(Calendar.YEAR, date.getYear());
        calendar.set(Calendar.MONTH, date.getMonthValue() - 1);
        calendar.set(Calendar.DAY_OF_MONTH, date.getDayOfMonth());
        calendar.set(Calendar.HOUR_OF_DAY, snapshot.hour);
        calendar.set(Calendar.MINUTE, snapshot.minute);
        calendar.set(Calendar.SECOND, snapshot.second);
        calendar.set(Calendar.MILLISECOND, snapshot.millisecond);
        return calendar;
    }

    static Expiry advance(Expiry current, long now) {
        if (now <= current.nextMillis) {
            throw new IllegalStateException("daily expiry advance requires a time after the published expiry");
        }
        Expiry advanced = windowFor(current.hour, current.minute, current.second, current.millisecond, current.zone, now);
        if (advanced.nextMillis <= current.nextMillis) {
            throw new IllegalStateException("daily expiry did not move forward");
        }
        return advanced;
    }

    private static boolean differentTime(Expiry current, Expiry advanced) {
        return current.hour != advanced.hour
                || current.minute != advanced.minute
                || current.second != advanced.second
                || current.millisecond != advanced.millisecond
                || !current.zone.equals(advanced.zone);
    }

    /**
     * In-range fields are kept as passed. Out-of-range fields are normalized once.
     * The extra date roll (hour 25 landing on the next day) is discarded.
     */
    private static int[] normalize(int hour, int minute, int second, int millisecond) {
        if (hour >= 0 && hour <= 23
                && minute >= 0 && minute <= 59
                && second >= 0 && second <= 59
                && millisecond >= 0 && millisecond <= 999) {
            return new int[] {hour, minute, second, millisecond};
        }
        Calendar calendar = Calendar.getInstance();
        calendar.set(Calendar.HOUR_OF_DAY, hour);
        calendar.set(Calendar.MINUTE, minute);
        calendar.set(Calendar.SECOND, second);
        calendar.set(Calendar.MILLISECOND, millisecond);
        return new int[] {
            calendar.get(Calendar.HOUR_OF_DAY),
            calendar.get(Calendar.MINUTE),
            calendar.get(Calendar.SECOND),
            calendar.get(Calendar.MILLISECOND)
        };
    }

    private static long localMillis(LocalDate date, LocalTime localTime, ZoneId zone) {
        // Gap: the local time moves forward by the length of the gap. Overlap: the earlier offset.
        return ZonedDateTime.of(date, localTime, zone).toInstant().toEpochMilli();
    }

    private static boolean localTimeExists(ZoneId zone, LocalDate date, LocalTime localTime) {
        return !zone.getRules().getValidOffsets(LocalDateTime.of(date, localTime)).isEmpty();
    }

    /** Time of day, the zone captured at configuration, and one published expiry window. */
    static final class Expiry implements java.io.Serializable {
        final int hour;
        final int minute;
        final int second;
        final int millisecond;
        final ZoneId zone;
        final long previousMillis;
        final long nextMillis;

        Expiry(int hour, int minute, int second, int millisecond, ZoneId zone, long previousMillis, long nextMillis) {
            this.hour = hour;
            this.minute = minute;
            this.second = second;
            this.millisecond = millisecond;
            this.zone = zone;
            this.previousMillis = previousMillis;
            this.nextMillis = nextMillis;
        }
    }
}
