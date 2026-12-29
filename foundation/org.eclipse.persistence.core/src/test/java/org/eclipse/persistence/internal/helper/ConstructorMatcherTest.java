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
package org.eclipse.persistence.internal.helper;

import org.eclipse.persistence.internal.security.PrivilegedAccessHelper;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Constructor;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.sql.Date;
import java.sql.Time;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.Year;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Every choice is checked against constructors in several orders, because the order of the JVM is not defined. */
public class ConstructorMatcherTest {

    public static class Numbers {
        public Numbers(String value) {}
        public Numbers(Integer value) {}
        public Numbers(Long value) {}
        public Numbers(Double value) {}
    }

    public static class Fractions {
        public Fractions(BigInteger value) {}
        public Fractions(Float value) {}
        public Fractions(BigDecimal value) {}
    }

    public static class Primitives {
        public Primitives(int value) {}
        public Primitives(Long value) {}
        public Primitives(short value) {}
    }

    public static class Dates {
        public Dates(String value) {}
        public Dates(LocalDate value) {}
        public Dates(LocalDateTime value) {}
    }

    public static class DateOnly {
        public DateOnly(String value) {}
        public DateOnly(LocalDate value) {}
    }

    public static class Flags {
        public Flags(String value) {}
        public Flags(Boolean value) {}
    }

    public static class General {
        public General(Number value) {}
        public General(Comparable<?> value) {}
        public General(CharSequence value) {}
    }

    public static class Supertypes {
        public Supertypes(Object value) {}
        public Supertypes(Number value) {}
        public Supertypes(Integer value) {}
    }

    public static class Pairs {
        public Pairs(Object first, String second) {}
        public Pairs(Number first, String second) {}
        public Pairs(Number first, Integer second) {}
        public Pairs(Object first, Integer second) {}
        public Pairs(String first, String second) {}
        public Pairs(Integer first) {}
    }

    public static class Unboxing {
        public Unboxing(int value) {}
        public Unboxing(Number value) {}
        public Unboxing(Object value) {}
    }

    public static class UnboxingOnly {
        public UnboxingOnly(int value) {}
        public UnboxingOnly(String value) {}
    }

    public static class UnboxingPair {
        public UnboxingPair(int first, Object second) {}
        public UnboxingPair(Number first, String second) {}
    }

    public static class Declared {
        public Declared(String first, Integer second) {}
        public Declared(Comparable<?> first, Number second) {}
    }

    public static class Classes {
        public Classes(Class<?> value) {}
        public Classes(Integer value) {}
    }

    public static class Calendars {
        public Calendars(Calendar value) {}
        public Calendars(java.sql.Time value) {}
    }

    public static class Instants {
        public Instants(Instant value) {}
        public Instants(Year value) {}
    }

    public static class Times {
        public Times(LocalTime value) {}
        public Times(Integer value) {}
    }

    public static class Floats {
        public Floats(Float value) {}
        public Floats(LocalDate value) {}
    }

    public static class OnlyPrimitives {
        public OnlyPrimitives(int value) {}
        public OnlyPrimitives(short value) {}
    }

    private static Class<?>[] types(Class<?>... types) {
        return types;
    }

    /** The parameters of the constructor for an argument whose type is not known. */
    private static Class<?> choose(Class<?> javaClass, Object value) {
        return choose(javaClass, Object.class, value);
    }

    private static Class<?> choose(Class<?> javaClass, Class<?> type, Object value) {
        return chooseAll(javaClass, types(type), value)[0];
    }

    private static Class<?>[] chooseAll(Class<?> javaClass, Class<?>[] types, Object... values) {
        Constructor<?> constructor = ConstructorMatcher.find(javaClass, types);
        ConstructorMatcher matcher = ConstructorMatcher.byValues(constructor, types);
        assertNotNull(matcher);
        return matcher.match(values).getParameterTypes();
    }

    @Test
    public void numbers() {
        assertSame(Integer.class, choose(Numbers.class, 1));
        assertSame(Long.class, choose(Numbers.class, 1L));
        assertSame(Double.class, choose(Numbers.class, 1.5d));
        assertSame(String.class, choose(Numbers.class, "1"));
    }

    @Test
    public void numbersOfAnotherType() {
        // A database can return a BigDecimal for every number
        assertSame(Long.class, choose(Numbers.class, new BigDecimal("2")));
        assertSame(Long.class, choose(Numbers.class, BigInteger.TWO));
        assertSame(Double.class, choose(Numbers.class, new BigDecimal("2.00")));
        assertSame(Double.class, choose(Numbers.class, new BigDecimal("2.5")));
        assertSame(Double.class, choose(Numbers.class, 2.5f));
        assertSame(Integer.class, choose(Numbers.class, (short) 2));
        assertSame(BigInteger.class, choose(Fractions.class, 2));
        assertSame(BigDecimal.class, choose(Fractions.class, 2.5d));
        assertSame(BigDecimal.class, choose(Fractions.class, new BigDecimal("2.5")));
    }

    @Test
    public void numbersKeepTheirValue() {
        assertSame(Double.class, choose(Numbers.class, new BigDecimal("1E+30")));
        assertSame(Double.class, choose(Numbers.class, new BigDecimal("1E+1000000000")));
        assertSame(Double.class, choose(Numbers.class, Double.NaN));
        assertSame(Long.class, choose(Primitives.class, new BigDecimal("3000000000")));
        assertSame(int.class, choose(Primitives.class, 3));
        assertSame(short.class, choose(Primitives.class, (short) 3));
    }

    @Test
    public void nullIsNoPrimitive() {
        assertSame(Long.class, choose(Primitives.class, null));
        assertSame(String.class, choose(UnboxingOnly.class, null));
        assertSame(int.class, choose(UnboxingOnly.class, 1));
    }

    @Test
    public void wrapperIsNotUnboxed() throws Exception {
        // As in Java, a wrapper is only passed to a primitive if nothing else takes it, the value may be null
        Constructor<?> constructor = PrivilegedAccessHelper.getConstructorFor(Unboxing.class, types(Integer.class), true);
        assertArrayEquals(types(Number.class), constructor.getParameterTypes());
        assertNull(ConstructorMatcher.byValues(constructor, types(Integer.class)));
        assertArrayEquals(types(int.class),
                PrivilegedAccessHelper.getConstructorFor(Unboxing.class, types(int.class), true).getParameterTypes());
    }

    @Test
    public void primitiveIsNoChoiceForNull() {
        // The types prefer the primitive here, only the value shows that it can't be used
        Class<?>[] types = types(Integer.class, Object.class);
        assertArrayEquals(types(int.class, Object.class), ConstructorMatcher.find(UnboxingPair.class, types).getParameterTypes());
        assertArrayEquals(types(Number.class, String.class), chooseAll(UnboxingPair.class, types, null, "x"));
    }

    @Test
    public void nullIsText() {
        // Nothing tells the type of null, but the choice must not depend on names
        assertSame(String.class, choose(Numbers.class, null));
        assertSame(String.class, choose(Dates.class, null));
    }

    @Test
    public void declaredTypeNeedsNoValueOfIt() {
        // The database can return another type than the declared one, that is no reason for a more general constructor
        assertArrayEquals(types(String.class, Integer.class),
                chooseAll(Declared.class, types(Object.class, Integer.class), "x", new BigDecimal("5")));
    }

    @Test
    public void dates() {
        assertSame(LocalDate.class, choose(Dates.class, Date.valueOf("2026-02-03")));
        assertSame(LocalDateTime.class, choose(Dates.class, Timestamp.valueOf("2026-02-03 00:00:00")));
        assertSame(String.class, choose(Dates.class, "2026-02-03"));
        assertSame(LocalDate.class, choose(DateOnly.class, Timestamp.valueOf("2026-02-03 00:00:00")));
    }

    @Test
    public void otherConversions() {
        assertSame(Boolean.class, choose(Flags.class, 1));
        assertSame(Boolean.class, choose(Flags.class, true));
        assertSame(String.class, choose(Flags.class, "true"));
        // A text is no class name if another constructor can take it
        assertSame(Integer.class, choose(Classes.class, "7"));
    }

    @Test
    public void supertypesOfTheValue() {
        assertSame(Number.class, choose(General.class, 1));
        assertSame(CharSequence.class, choose(General.class, "text"));
        assertSame(Comparable.class, choose(General.class, LocalDate.EPOCH));
    }

    @Test
    public void declaredTypeWins() throws Exception {
        // The value doesn't matter if a constructor takes everything the argument can be
        for (Class<?> type : types(Object.class, Number.class, Integer.class)) {
            Constructor<?> constructor = PrivilegedAccessHelper.getConstructorFor(Supertypes.class, types(type), true);
            assertArrayEquals(types(type), constructor.getParameterTypes());
            assertNull(ConstructorMatcher.byValues(constructor, types(type)));
        }
        assertArrayEquals(types(Number.class),
                PrivilegedAccessHelper.getConstructorFor(Supertypes.class, types(Long.class), true).getParameterTypes());
        assertArrayEquals(types(Object.class),
                PrivilegedAccessHelper.getConstructorFor(Supertypes.class, types(String.class), true).getParameterTypes());
    }

    @Test
    public void severalArguments() throws Exception {
        assertArrayEquals(types(Number.class, String.class),
                PrivilegedAccessHelper.getConstructorFor(Pairs.class, types(Long.class, String.class), true).getParameterTypes());
        assertArrayEquals(types(Number.class, Integer.class),
                PrivilegedAccessHelper.getConstructorFor(Pairs.class, types(Long.class, int.class), true).getParameterTypes());
        assertArrayEquals(types(Number.class, Integer.class), chooseAll(Pairs.class, types(Long.class, Object.class), 1L, 2));
        assertArrayEquals(types(Number.class, String.class), chooseAll(Pairs.class, types(Long.class, Object.class), 1L, "2"));
        assertArrayEquals(types(Number.class, String.class), chooseAll(Pairs.class, types(Long.class, Object.class), null, "2"));
    }

    @Test
    public void onlyConstructor() throws Exception {
        Constructor<?> constructor = PrivilegedAccessHelper.getConstructorFor(Pairs.class, types(Object.class), true);
        assertArrayEquals(types(Integer.class), constructor.getParameterTypes());
        assertNull(ConstructorMatcher.byValues(constructor, types(Object.class)));
        assertThrows(NoSuchMethodException.class,
                () -> PrivilegedAccessHelper.getConstructorFor(Pairs.class, types(String.class), true));
    }

    @Test
    public void orderOfTheConstructorsDoesNotMatter() {
        for (Class<?> javaClass : types(Supertypes.class, Numbers.class, Primitives.class)) {
            Class<?>[] argument = types(Short.class);
            if (javaClass == Numbers.class) {
                argument = types(Object.class);
            }
            List<Constructor<?>> constructors = Arrays.asList(javaClass.getConstructors());
            Constructor<?> expected = ConstructorMatcher.mostSpecific(constructors, argument);
            for (int index = 0; index < constructors.size(); index++) {
                Collections.rotate(constructors, 1);
                assertEquals(expected, ConstructorMatcher.mostSpecific(constructors, argument));
            }
        }
    }

    /** The parameter of the constructor that takes the value without a loss, or null. */
    private static Class<?> chooseExactly(Class<?> javaClass, Object value) {
        Class<?>[] types = types(Object.class);
        Constructor<?> constructor = ConstructorMatcher.byValues(ConstructorMatcher.find(javaClass, types), types).matchExactly(new Object[] {value});
        return constructor == null ? null : constructor.getParameterTypes()[0];
    }

    @Test
    public void exactMatch() {
        assertSame(Long.class, chooseExactly(Numbers.class, 1L));
        assertSame(Double.class, chooseExactly(Numbers.class, new BigDecimal("0.10")));
        assertSame(Double.class, chooseExactly(Numbers.class, 0.1f));
        assertSame(LocalDate.class, chooseExactly(DateOnly.class, Timestamp.valueOf("2026-02-03 00:00:00")));
        assertSame(LocalDateTime.class, chooseExactly(Dates.class, Timestamp.valueOf("2026-02-03 04:05:06.123456")));
        assertSame(Boolean.class, chooseExactly(Flags.class, 1));
        assertSame(Boolean.class, chooseExactly(Flags.class, new BigDecimal("0")));
        assertSame(Double.class, chooseExactly(Numbers.class, BigInteger.TWO.pow(70)));
        assertSame(Double.class, chooseExactly(Numbers.class, Float.NaN));
        assertSame(Integer.class, chooseExactly(Classes.class, "7"));
        // Another constructor takes the whole value
        assertSame(String.class, chooseExactly(DateOnly.class, Timestamp.valueOf("2026-02-03 04:05:06")));
        assertSame(String.class, chooseExactly(Numbers.class, new BigDecimal("0.12345678901234567890")));
        assertSame(String.class, chooseExactly(Numbers.class, new BigDecimal("1E+400")));
        assertSame(String.class, chooseExactly(Flags.class, 5));
    }

    @Test
    public void exactMatchOfPointsInTime() {
        Timestamp timestamp = Timestamp.valueOf("2026-02-03 04:05:06.123456");
        assertSame(Instant.class, chooseExactly(Instants.class, timestamp));
        assertSame(Instant.class, chooseExactly(Instants.class, OffsetDateTime.parse("2026-02-03T04:05:06.123456+05:00")));
        assertSame(Year.class, chooseExactly(Instants.class, 2026));
        // The calendar rules differ before 1900
        assertSame(Calendar.class, chooseExactly(Calendars.class, Timestamp.valueOf("1753-01-01 00:00:00")));
        assertSame(LocalTime.class, chooseExactly(Times.class, Time.valueOf("04:05:06")));
        assertNull(chooseExactly(Times.class, new Time(Time.valueOf("04:05:06").getTime() + 123)));
        assertNull(chooseExactly(Times.class, timestamp));
    }

    @Test
    public void exactMatchOfInfinity() {
        assertSame(Float.class, chooseExactly(Floats.class, Double.POSITIVE_INFINITY));
        assertNull(chooseExactly(Floats.class, 1e300));
    }

    @Test
    public void noExactMatch() {
        assertNull(chooseExactly(Classes.class, 4294967297L));
        assertNull(chooseExactly(Classes.class, "java.lang.String"));
        assertNull(chooseExactly(Classes.class, "007"));
        assertNull(chooseExactly(Calendars.class, Timestamp.valueOf("2026-02-03 04:05:06.123456")));
        assertSame(Calendar.class, chooseExactly(Calendars.class, Timestamp.valueOf("2026-02-03 04:05:06.123")));
        assertNull(chooseExactly(OnlyPrimitives.class, null));
        assertNull(chooseExactly(OnlyPrimitives.class, 4294967297L));
        assertSame(int.class, chooseExactly(OnlyPrimitives.class, 70000L));
    }

    @Test
    public void conversionType() {
        assertSame(Integer.class, ConstructorMatcher.getConversionType(Object.class, Integer.class));
        assertSame(int.class, ConstructorMatcher.getConversionType(Number.class, int.class));
        assertSame(Long.class, ConstructorMatcher.getConversionType(Long.class, Number.class));
        assertSame(Long.class, ConstructorMatcher.getConversionType(Long.class, long.class));
    }
}
