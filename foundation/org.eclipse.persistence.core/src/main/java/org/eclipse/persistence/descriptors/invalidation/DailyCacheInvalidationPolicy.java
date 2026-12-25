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

import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Calendar;
import java.util.GregorianCalendar;
import java.util.Objects;
import java.util.TimeZone;
import java.util.concurrent.atomic.AtomicReference;

/**
 * PUBLIC:
 * A {@linkplain CacheInvalidationPolicy} that allows objects to expire every day at a specific time.
 * A daily cache invalidation policy is created with an hour, minute, second and millisecond
 * when objects will expire. Objects will expire in the cache every day at that time.
 * The time zone is the one {@link Calendar#getInstance()} would use at configuration:
 * a FORMAT locale {@code tz} extension when present, otherwise {@link TimeZone#getDefault()},
 * including a custom zone java.time does not know.
 * <p>
 * 6.0 keeps {@link #expiryTime} and {@link #previousExpiry} so a subclass compiled
 * against an earlier release still links. Cache checks do not read those fields.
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
     * @deprecated Since 6.0. Cache checks do not read this field.
     * Kept so a subclass compiled against an earlier release still links.
     * Replaced, not mutated, when a window is published. Mutating it does not change expiry.
     */
    @Deprecated(since = "6.0")
    protected Calendar expiryTime;

    /**
     * @deprecated Since 6.0. See {@link #expiryTime}.
     */
    @Deprecated(since = "6.0")
    protected Calendar previousExpiry;

    /**
     * INTERNAL:
     * Default constructor for Project XML
     * if setters are not called to set expiry times, expiry time will be the time of
     * day at which this object is instantiated.
     */
    public DailyCacheInvalidationPolicy() {
        long now = System.currentTimeMillis();
        TimeZone timeZone = configuredTimeZone();
        ZoneId zone = standardZoneId(timeZone);
        if (zone == null) {
            Calendar calendar = new GregorianCalendar((TimeZone) timeZone.clone());
            calendar.setTimeInMillis(now);
            Calendar previous = (Calendar) calendar.clone();
            previous.add(Calendar.DAY_OF_YEAR, -1);
            publish(new Expiry(
                    calendar.get(Calendar.HOUR_OF_DAY),
                    calendar.get(Calendar.MINUTE),
                    calendar.get(Calendar.SECOND),
                    calendar.get(Calendar.MILLISECOND),
                    null,
                    timeZone,
                    previous.getTimeInMillis(),
                    now));
            return;
        }
        ZonedDateTime current = Instant.ofEpochMilli(now).atZone(zone);
        LocalTime localTime = current.toLocalTime();
        int millisecond = localTime.getNano() / 1_000_000;
        long previousMillis = localMillis(current.toLocalDate().minusDays(1), localTime, zone);
        publish(new Expiry(localTime.getHour(), localTime.getMinute(), localTime.getSecond(),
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
     * a daylight-saving gap. The calendar is Gregorian, matching the chronology
     * of the calculated fields.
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
                publishBoundaries(advanced);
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
     * will be set to expire at that exact time every day. The zone is captured from
     * {@link Calendar#getInstance()} and is not read again on a cache check.
     */
    public void setExpiryTime(int hour, int minute, int second, int millisecond) {
        publish(windowFor(hour, minute, second, millisecond, configuredTimeZone(), System.currentTimeMillis()));
    }

    /**
     * PUBLIC:
     * Set the time of day. Null is rejected. A nanosecond field that is not a
     * whole number of milliseconds is rejected. The zone is the one
     * {@link #setExpiryTime(int, int, int, int)} captures.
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
     *             fields are kept. The calendar's zone is ignored. The zone
     *             is the one {@link #setExpiryTime(int, int, int, int)} captures.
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
    @SuppressWarnings("deprecation")
    public Object clone() {
        DailyCacheInvalidationPolicy clone = (DailyCacheInvalidationPolicy) super.clone();
        Expiry snapshot;
        Calendar next;
        Calendar previous;
        synchronized (expiry) {
            snapshot = expiry.get();
            next = expiryTime;
            previous = previousExpiry;
        }
        // New box, same snapshot. setExpiryTime on either side must not move the other.
        clone.expiry = new AtomicReference<>(snapshot);
        clone.expiryTime = detachedCalendar(next);
        clone.previousExpiry = detachedCalendar(previous);
        return clone;
    }

    /**
     * {@link Calendar#clone()} shares the time zone. A caller can change that zone
     * on one policy and move the other.
     */
    private static Calendar detachedCalendar(Calendar calendar) {
        if (calendar == null) {
            return null;
        }
        Calendar copy = (Calendar) calendar.clone();
        TimeZone zone = calendar.getTimeZone();
        if (zone != null) {
            copy.setTimeZone((TimeZone) zone.clone());
        }
        return copy;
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
     * A standard id uses java.time. A custom {@link TimeZone} keeps that zone's rules.
     * The same package test calls this. It is not a public API.
     */
    static Expiry windowFor(int hour, int minute, int second, int millisecond, TimeZone timeZone, long nowMillis) {
        Objects.requireNonNull(timeZone, "timeZone");
        TimeZone stored = (TimeZone) timeZone.clone();
        ZoneId zone = standardZoneId(stored);
        if (zone != null) {
            return windowFor(hour, minute, second, millisecond, zone, nowMillis);
        }
        int[] timeOfDay = normalize(hour, minute, second, millisecond);
        hour = timeOfDay[0];
        minute = timeOfDay[1];
        second = timeOfDay[2];
        millisecond = timeOfDay[3];
        Calendar anchor = new GregorianCalendar((TimeZone) stored.clone());
        anchor.setTimeInMillis(nowMillis);
        int dayShift = 0;
        long candidate = customLocalMillis(anchor, dayShift, hour, minute, second, millisecond);
        if (nowMillis > candidate) {
            long estimatedDays = (nowMillis - candidate) / DAY_MILLIS;
            if (estimatedDays > 0) {
                dayShift = estimatedDays > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) estimatedDays;
            }
        }
        for (int adjustment = 0; adjustment < MAX_DAY_ADJUSTMENTS; adjustment++) {
            long nextMillis = customLocalMillis(anchor, dayShift, hour, minute, second, millisecond);
            long previousMillis = customLocalMillis(anchor, dayShift - 1, hour, minute, second, millisecond);
            if (previousMillis >= nextMillis) {
                throw new IllegalStateException("daily expiry previous instant is not before the next instant");
            }
            if (nextMillis < nowMillis) {
                dayShift++;
                continue;
            }
            if (previousMillis > nowMillis) {
                dayShift--;
                continue;
            }
            return new Expiry(hour, minute, second, millisecond, null, stored, previousMillis, nextMillis);
        }
        throw new IllegalStateException("could not place a daily expiry window");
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
        if (snapshot.zone == null) {
            return customCalendarForExport(snapshot);
        }
        LocalTime storedTime = LocalTime.of(snapshot.hour, snapshot.minute, snapshot.second, snapshot.millisecond * 1_000_000);
        LocalDate date = Instant.ofEpochMilli(snapshot.nextMillis).atZone(snapshot.zone).toLocalDate();
        for (int step = 0; step < MAX_EXPORT_GAP_STEPS && !localTimeExists(snapshot.zone, date, storedTime); step++) {
            date = date.plusDays(1);
        }
        // Gregorian, not Calendar.getInstance(): a Buddhist calendar would read these ISO fields as its own year.
        return gregorianExport(TimeZone.getTimeZone(snapshot.zone), date.getYear(), date.getMonthValue() - 1,
                date.getDayOfMonth(), snapshot);
    }

    static Expiry advance(Expiry current, long now) {
        if (now <= current.nextMillis) {
            throw new IllegalStateException("daily expiry advance requires a time after the published expiry");
        }
        Expiry advanced = current.customZone == null
                ? windowFor(current.hour, current.minute, current.second, current.millisecond, current.zone, now)
                : windowFor(current.hour, current.minute, current.second, current.millisecond, current.customZone, now);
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
                || !sameZone(current, advanced);
    }

    private static boolean sameZone(Expiry left, Expiry right) {
        if (left.zone != null || right.zone != null) {
            return left.zone != null && left.zone.equals(right.zone);
        }
        return left.customZone.hasSameRules(right.customZone);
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

    /**
     * The zone {@link Calendar#getInstance()} would use, cloned so a later default change
     * does not move a policy that has already been configured.
     */
    private static TimeZone configuredTimeZone() {
        return (TimeZone) Calendar.getInstance().getTimeZone().clone();
    }

    /**
     * The java.time zone when its rules are the {@link TimeZone} rules.
     * An unknown id, or a custom zone that only reuses a known id, returns null.
     */
    private static ZoneId standardZoneId(TimeZone timeZone) {
        String id = timeZone.getID();
        TimeZone canonical = TimeZone.getTimeZone(id);
        if (!id.equals(canonical.getID()) || !canonical.hasSameRules(timeZone)) {
            return null;
        }
        try {
            ZoneId zone = timeZone.toZoneId();
            long sample = 1_704_067_200_000L;
            int expected = timeZone.getOffset(sample);
            int actual = zone.getRules().getOffset(Instant.ofEpochMilli(sample)).getTotalSeconds() * 1000;
            if (expected != actual) {
                return null;
            }
            return zone;
        } catch (DateTimeException exception) {
            return null;
        }
    }

    @SuppressWarnings("deprecation")
    private void publish(Expiry snapshot) {
        Calendar next = boundaryCalendar(snapshot, snapshot.nextMillis);
        Calendar previous = boundaryCalendar(snapshot, snapshot.previousMillis);
        synchronized (expiry) {
            expiry.set(snapshot);
            expiryTime = next;
            previousExpiry = previous;
        }
    }

    /**
     * Fill the legacy fields only while {@code snapshot} is still the published window.
     * A configuration that won the race keeps its own calendars.
     */
    @SuppressWarnings("deprecation")
    private void publishBoundaries(Expiry snapshot) {
        Calendar next = boundaryCalendar(snapshot, snapshot.nextMillis);
        Calendar previous = boundaryCalendar(snapshot, snapshot.previousMillis);
        synchronized (expiry) {
            if (expiry.get() != snapshot) {
                return;
            }
            expiryTime = next;
            previousExpiry = previous;
        }
    }

    private static Calendar boundaryCalendar(Expiry snapshot, long millis) {
        TimeZone timeZone = snapshot.customZone != null
                ? (TimeZone) snapshot.customZone.clone()
                : TimeZone.getTimeZone(snapshot.zone);
        Calendar calendar = new GregorianCalendar(timeZone);
        calendar.setTimeInMillis(millis);
        return calendar;
    }

    private static long customLocalMillis(Calendar anchor, int dayShift, int hour, int minute, int second, int millisecond) {
        Calendar calendar = (Calendar) anchor.clone();
        if (dayShift != 0) {
            calendar.add(Calendar.DAY_OF_YEAR, dayShift);
        }
        int year = calendar.get(Calendar.YEAR);
        int month = calendar.get(Calendar.MONTH);
        int day = calendar.get(Calendar.DAY_OF_MONTH);
        calendar.clear();
        calendar.set(Calendar.YEAR, year);
        calendar.set(Calendar.MONTH, month);
        calendar.set(Calendar.DAY_OF_MONTH, day);
        calendar.set(Calendar.HOUR_OF_DAY, hour);
        calendar.set(Calendar.MINUTE, minute);
        calendar.set(Calendar.SECOND, second);
        calendar.set(Calendar.MILLISECOND, millisecond);
        return calendar.getTimeInMillis();
    }

    private static Calendar customCalendarForExport(Expiry snapshot) {
        Calendar anchor = new GregorianCalendar((TimeZone) snapshot.customZone.clone());
        anchor.setTimeInMillis(snapshot.nextMillis);
        Calendar exported = null;
        for (int step = 0; step <= MAX_EXPORT_GAP_STEPS; step++) {
            exported = gregorianExport((TimeZone) snapshot.customZone.clone(),
                    anchor.get(Calendar.YEAR),
                    anchor.get(Calendar.MONTH),
                    anchor.get(Calendar.DAY_OF_MONTH),
                    snapshot);
            if (exported.get(Calendar.HOUR_OF_DAY) == snapshot.hour
                    && exported.get(Calendar.MINUTE) == snapshot.minute
                    && exported.get(Calendar.SECOND) == snapshot.second
                    && exported.get(Calendar.MILLISECOND) == snapshot.millisecond) {
                return exported;
            }
            anchor.add(Calendar.DAY_OF_YEAR, 1);
        }
        return exported;
    }

    private static Calendar gregorianExport(TimeZone timeZone, int year, int month, int day, Expiry snapshot) {
        Calendar calendar = new GregorianCalendar(timeZone);
        // clear so a leftover WEEK_OF_YEAR cannot override the date we set.
        calendar.clear();
        calendar.set(Calendar.YEAR, year);
        calendar.set(Calendar.MONTH, month);
        calendar.set(Calendar.DAY_OF_MONTH, day);
        calendar.set(Calendar.HOUR_OF_DAY, snapshot.hour);
        calendar.set(Calendar.MINUTE, snapshot.minute);
        calendar.set(Calendar.SECOND, snapshot.second);
        calendar.set(Calendar.MILLISECOND, snapshot.millisecond);
        return calendar;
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
        /** Null when {@link #customZone} holds rules java.time does not know. */
        final ZoneId zone;
        /** Null when {@link #zone} is a standard id. A clone, never the caller's instance. */
        final TimeZone customZone;
        final long previousMillis;
        final long nextMillis;

        Expiry(int hour, int minute, int second, int millisecond, ZoneId zone, long previousMillis, long nextMillis) {
            this(hour, minute, second, millisecond, Objects.requireNonNull(zone, "zone"), null, previousMillis, nextMillis);
        }

        Expiry(int hour, int minute, int second, int millisecond, ZoneId zone, TimeZone customZone,
                long previousMillis, long nextMillis) {
            if (zone == null && customZone == null) {
                throw new IllegalArgumentException("daily expiry zone is required");
            }
            this.hour = hour;
            this.minute = minute;
            this.second = second;
            this.millisecond = millisecond;
            this.zone = zone;
            this.customZone = customZone;
            this.previousMillis = previousMillis;
            this.nextMillis = nextMillis;
        }
    }
}
