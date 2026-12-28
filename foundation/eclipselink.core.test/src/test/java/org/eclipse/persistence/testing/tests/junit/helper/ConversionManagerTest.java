/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation. All rights reserved.
 * Copyright (c) 2018, 2026 Oracle and/or its affiliates. All rights reserved.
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
//     IBM - Fix for issue 2905: ConversionException when entity @Version field is LocalDateTime
//           and the database returns an OffsetDateTime
// Additional boundary and compatibility tests generated with assistance from OpenAI Codex.
//     11/28/2026-6.0 Doug Clarke
//       - OffsetDateTime to java.sql.Timestamp tests (follow-up to issue 2905),
//         developed with assistance from Claude Code (Anthropic), per the Eclipse Foundation generative AI policy.
package org.eclipse.persistence.testing.tests.junit.helper;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Calendar;
import java.util.Date;
import java.util.GregorianCalendar;
import java.util.TimeZone;
import java.util.concurrent.atomic.AtomicLong;

import org.eclipse.persistence.exceptions.ConversionException;
import org.eclipse.persistence.internal.helper.ConversionManager;
import org.eclipse.persistence.internal.helper.JPAConversionManager;
import org.eclipse.persistence.oxm.platform.SAXPlatform;
import org.junit.Assert;
import org.junit.Test;

/**
 * Unit tests for {@link ConversionManager} covering the fix for issue 2905:
 * EclipseLink failed with a ConversionException when a Jakarta Persistence
 * entity had a {@code @Version} attribute of type {@link LocalDateTime} and
 * the JDBC driver returned an {@link OffsetDateTime} for the TIMESTAMP column.
 */
public class ConversionManagerTest {

    private final ConversionManager cm = ConversionManager.getDefaultManager();

    /**
     * Reproduces the exact scenario from issue 2905:
     * an OffsetDateTime value coming from the database must be converted to
     * LocalDateTime without throwing a ConversionException.
     */
    @Test
    public void testConvertOffsetDateTimeToLocalDateTime() {
        // OffsetDateTime as reported in the bug: 2026-05-14T15:58:09.122371-05:00
        OffsetDateTime odt = OffsetDateTime.of(2026, 5, 14, 15, 58, 9, 122371000, ZoneOffset.ofHours(-5));

        LocalDateTime result = cm.convertObject(odt, LocalDateTime.class);

        // toLocalDateTime() strips the offset – the local part must be preserved as-is
        Assert.assertEquals(
                "OffsetDateTime should be converted to its local date-time part without applying the offset",
                odt.toLocalDateTime(),
                result);
    }

    /**
     * OffsetDateTime with UTC offset converts correctly.
     */
    @Test
    public void testConvertOffsetDateTimeUtcToLocalDateTime() {
        OffsetDateTime odt = OffsetDateTime.of(2024, 1, 15, 10, 30, 0, 0, ZoneOffset.UTC);

        LocalDateTime result = cm.convertObject(odt, LocalDateTime.class);

        Assert.assertEquals(
                "OffsetDateTime with UTC offset should convert to its local date-time part",
                odt.toLocalDateTime(),
                result);
    }

    /**
     * OffsetDateTime with a positive offset converts correctly.
     */
    @Test
    public void testConvertOffsetDateTimePositiveOffsetToLocalDateTime() {
        OffsetDateTime odt = OffsetDateTime.of(2024, 6, 21, 8, 0, 0, 0, ZoneOffset.ofHours(5));

        LocalDateTime result = cm.convertObject(odt, LocalDateTime.class);

        Assert.assertEquals(
                "OffsetDateTime with positive offset should convert to its local date-time part",
                odt.toLocalDateTime(),
                result);
    }

    /**
     * An OffsetDateTime converted to Instant must produce the same instant
     * as calling {@link OffsetDateTime#toInstant()} directly.
     */
    @Test
    public void testConvertOffsetDateTimeToInstant() {
        OffsetDateTime odt = OffsetDateTime.of(2026, 5, 14, 15, 58, 9, 122371000, ZoneOffset.ofHours(-5));

        Instant result = cm.convertObject(odt, Instant.class);

        Assert.assertEquals(
                "OffsetDateTime should be converted to the equivalent Instant",
                odt.toInstant(),
                result);
    }

    /**
     * Follow-up to issue 2905: a timestamp version value (java.sql.Timestamp) read from a database that returns
     * TIMESTAMP WITH TIME ZONE as OffsetDateTime keeps the same instant, including nanoseconds.
     */
    @Test
    public void testConvertOffsetDateTimeToTimestamp() {
        OffsetDateTime odt = OffsetDateTime.of(2026, 5, 14, 15, 58, 9, 122371000, ZoneOffset.ofHours(-5));

        Timestamp result = cm.convertObject(odt, Timestamp.class);

        Assert.assertEquals("OffsetDateTime should be converted to a Timestamp for the same instant",
                odt.toInstant(), result.toInstant());
        Assert.assertEquals(122371000, result.getNanos());
    }

    @Test
    public void testConvertOffsetDateTimeAcrossDateLineToTimestamp() {
        OffsetDateTime source = OffsetDateTime.of(2024, 1, 1, 0, 15, 30, 123456789, ZoneOffset.ofHours(14));

        Timestamp result = cm.convertObject(source, Timestamp.class);

        Assert.assertEquals(Instant.parse("2023-12-31T10:15:30.123456789Z"), result.toInstant());
        Assert.assertEquals(123456789, result.getNanos());
    }

    @Test
    public void testConvertPositiveOffsetAcrossPreviousYearWithNanoseconds() {
        OffsetDateTime source = OffsetDateTime.of(2024, 1, 1, 0, 15, 30, 123456789, ZoneOffset.ofHours(14));

        Assert.assertEquals(Instant.parse("2023-12-31T10:15:30.123456789Z"), cm.convertObject(source, Instant.class));
        Assert.assertEquals(LocalDateTime.of(2024, 1, 1, 0, 15, 30, 123456789),
                cm.convertObject(source, LocalDateTime.class));
    }

    @Test
    public void testConvertNegativeOffsetAcrossNextYearWithNanoseconds() {
        OffsetDateTime source = OffsetDateTime.of(2024, 12, 31, 23, 45, 59, 987654321, ZoneOffset.ofHours(-12));

        Assert.assertEquals(Instant.parse("2025-01-01T11:45:59.987654321Z"), cm.convertObject(source, Instant.class));
        Assert.assertEquals(LocalDateTime.of(2024, 12, 31, 23, 45, 59, 987654321),
                cm.convertObject(source, LocalDateTime.class));
    }

    @Test
    public void testConvertTimestampPreservesNanoseconds() {
        Instant expected = Instant.parse("2024-06-21T08:00:00.123456789Z");
        Timestamp source = Timestamp.from(expected);

        Assert.assertEquals(expected, cm.convertObject(source, Instant.class));
        Assert.assertEquals(LocalDateTime.ofInstant(expected, ZoneId.systemDefault()),
                cm.convertObject(source, LocalDateTime.class));
    }

    @Test
    public void testConvertStringsPreservesNanoseconds() {
        Assert.assertEquals(Instant.parse("2024-06-21T08:00:00.123456789Z"),
                cm.convertObject("2024-06-21T08:00:00.123456789Z", Instant.class));
        Assert.assertEquals(LocalDateTime.of(2024, 6, 21, 8, 0, 0, 123456789),
                cm.convertObject("2024-06-21 08:00:00.123456789", LocalDateTime.class));
    }

    @Test
    public void testConvertCalendarPreservesInstantAndLocalFields() {
        Calendar source = new GregorianCalendar(TimeZone.getTimeZone("GMT+14:00"));
        source.clear();
        source.set(2024, Calendar.JANUARY, 1, 0, 15, 30);

        Assert.assertEquals(Instant.parse("2023-12-31T10:15:30Z"), cm.convertObject(source, Instant.class));
        Assert.assertEquals(LocalDateTime.of(2024, 1, 1, 0, 15, 30),
                cm.convertObject(source, LocalDateTime.class));
    }

    @Test
    public void testConvertUtilDatePreservesInstantAndLocalFields() {
        Instant expected = Instant.parse("2024-06-21T08:00:00Z");
        Date source = Date.from(expected);

        Assert.assertEquals(expected, cm.convertObject(source, Instant.class));
        Assert.assertEquals(LocalDateTime.ofInstant(expected, ZoneId.systemDefault()),
                cm.convertObject(source, LocalDateTime.class));
    }

    @Test
    public void testConvertNullTemporalValues() {
        Assert.assertNull(cm.convertObject(null, Instant.class));
        Assert.assertNull(cm.convertObject(null, LocalDateTime.class));
    }

    @Test
    public void testConvertInvalidTemporalStringsThrowsConversionException() {
        Assert.assertThrows(ConversionException.class, () -> cm.convertObject("not-a-date", Instant.class));
        Assert.assertThrows(ConversionException.class, () -> cm.convertObject("not-a-date", LocalDateTime.class));
    }

    @Test
    public void testConvertUnsupportedTemporalSourceThrowsConversionException() {
        Object source = new Object();

        Assert.assertThrows(ConversionException.class, () -> cm.convertObject(source, Instant.class));
        Assert.assertThrows(ConversionException.class, () -> cm.convertObject(source, LocalDateTime.class));
        Assert.assertThrows(ConversionException.class, () -> cm.convertObject(source, Timestamp.class));
    }

    /**
     * Values that a double can't hold must not change in query results and in XML and JSON.
     */
    @Test
    public void testNumberOfResultKeepsExactValue() {
        ConversionManager xml = new SAXPlatform().getConversionManager();
        BigDecimal large = new BigDecimal("9007199254740993");

        for (Object value : new Object[] {9007199254740993L, new AtomicLong(9007199254740993L), new BigInteger("9007199254740993"), large}) {
            Assert.assertEquals(large, cm.convertResult(value, Number.class));
            Assert.assertEquals(large, xml.convertObject(value, Number.class));
        }
        // the scale of the column does not matter, and the zeros of a huge exponent are not written out
        for (String[] value : new String[][] {{"0.10", "0.1"}, {"10.00", "10"}, {"1E+2", "100"}, {"0.00", "0"}, {"1E-400", "1E-400"}}) {
            Assert.assertEquals(new BigDecimal(value[1]), cm.convertResult(new BigDecimal(value[0]), Number.class));
            Assert.assertEquals(new BigDecimal(value[1]), xml.convertObject(new BigDecimal(value[0]), Number.class));
        }

        BigDecimal huge = new BigDecimal("1E+1000000000");
        Assert.assertEquals(huge, cm.convertResult(huge, Number.class));
        // XML and JSON are written without exponent
        String message = Assert.assertThrows(ConversionException.class, () -> xml.convertObject(huge, Number.class)).getMessage();
        Assert.assertTrue(message.contains("[1E+1000000000]"));
        Assert.assertEquals(BigDecimal.ZERO, xml.convertObject(new BigDecimal("1E-1000000000"), Number.class));
    }

    /**
     * Everything else is converted as before.
     */
    @Test
    public void testOtherResultsAreConvertedAsBefore() {
        for (Object value : new Object[] {(byte) 2, 2, 0.1f, 0.1d, "0.10", true}) {
            Assert.assertEquals(cm.convertObject(value, Number.class), cm.convertResult(value, Number.class));
        }
        Assert.assertEquals("2", cm.convertResult(2L, String.class));
        Assert.assertNull(cm.convertResult(null, Number.class));
    }

    /**
     * Attributes and ids of type Number were always stored after a conversion through double. Existing rows must still be found.
     */
    @Test
    public void testNumberOfEntityIsConvertedThroughDouble() {
        for (Object value : new Object[] {9007199254740993L, new BigDecimal("0.1"), 0.1d}) {
            Assert.assertEquals(new BigDecimal(((Number) value).doubleValue()), cm.convertObject(value, Number.class));
        }
    }

    /**
     * An application can still decide how the results of its queries are converted.
     */
    @Test
    public void testOwnConversionManagerIsUsedForResults() {
        BigDecimal tooLarge = new BigDecimal("1E+400");
        ConversionException rejection = ConversionException.couldNotBeConverted(tooLarge, Number.class);
        ConversionManager rounding = new ConversionManager() {
            @Override
            protected BigDecimal convertObjectToNumber(Object sourceObject) {
                if (tooLarge.equals(sourceObject)) {
                    throw rejection;
                }
                return ((BigDecimal) sourceObject).setScale(2, RoundingMode.HALF_UP);
            }
        };
        Assert.assertEquals(new BigDecimal("0.10"), rounding.convertResult(new BigDecimal("0.1"), Number.class));
        // the same as after a conversion through double
        Assert.assertEquals(new BigDecimal("0.25"), rounding.convertResult(new BigDecimal("0.25000000000000001"), Number.class));
        Assert.assertSame(rejection, Assert.assertThrows(ConversionException.class, () -> rounding.convertResult(tooLarge, Number.class)));

        Assert.assertEquals(new BigDecimal("0.25000000000000001"),
                new JPAConversionManager().convertResult(new BigDecimal("0.25000000000000001"), Number.class));
    }
}
