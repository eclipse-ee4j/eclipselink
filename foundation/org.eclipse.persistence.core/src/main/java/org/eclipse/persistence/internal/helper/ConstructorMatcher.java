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

import org.eclipse.persistence.exceptions.ConversionException;

import java.lang.reflect.Constructor;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.sql.Array;
import java.sql.ResultSet;
import java.sql.Struct;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.OffsetTime;
import java.time.Year;
import java.time.temporal.Temporal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * INTERNAL:
 * <p><b>Purpose</b>: Finds the constructor that fits the given arguments best.
 * <p>
 * The order of {@link Class#getConstructors()} is not defined and differs between two starts of the same JVM, so the
 * result must not depend on it. A parameter can have the type of the argument, a supertype or a subtype of it. A subtype
 * only fits some values, for example every parameter is a subtype of an argument whose type is not known, which is passed
 * as <code>Object</code>. Only the value can tell which of the subtypes is right.
 */
public final class ConstructorMatcher {

    // How well a parameter fits, lower is better.
    private static final int DECLARED_TYPE = 0;
    private static final int DECLARED_SUPERTYPE = 1;
    /** A primitive cannot take null, so a supertype is better for a wrapper, as in Java. */
    private static final int UNBOXED = 2;
    private static final int VALUE_TYPE = 3;
    private static final int VALUE_SUPERTYPE = 4;
    private static final int SAME_KIND = 5;
    private static final int CONVERTED = 6;
    /** Every value can be converted to a text, so this says nothing about the value. */
    private static final int TEXT = 7;
    private static final int LOSES_VALUE = 8;
    private static final int IMPOSSIBLE = 9;

    /** Integral types, then fractional types, each from narrow to wide. */
    private static final List<Class<?>> NUMBERS = List.of(Byte.class, Short.class, Integer.class, Long.class, BigInteger.class,
            Float.class, Double.class, BigDecimal.class);
    private static final int BIG_INTEGER = NUMBERS.indexOf(BigInteger.class);

    private final List<? extends Constructor<?>> constructors;
    private final Class<?>[] types;

    private ConstructorMatcher(List<? extends Constructor<?>> constructors, Class<?>[] types) {
        this.constructors = constructors;
        this.types = types;
    }

    /**
     * Return the public constructor that fits the types best, or null if there is none.
     */
    public static <T> Constructor<T> find(Class<T> javaClass, Class<?>[] types) {
        return best(candidates(javaClass, types), types);
    }

    /**
     * Return a matcher that chooses the constructor by the values of the arguments, or null if the given constructor,
     * found with the same types, is the right one for all values.
     */
    public static ConstructorMatcher byValues(Constructor<?> constructor, Class<?>[] types) {
        Class<?>[] parameterTypes = constructor.getParameterTypes();
        for (int index = 0; index < types.length; index++) {
            if (!boxed(parameterTypes[index]).isAssignableFrom(boxed(types[index]))
                    || parameterTypes[index].isPrimitive() && !types[index].isPrimitive()) {
                List<? extends Constructor<?>> candidates = candidates(constructor.getDeclaringClass(), types);
                if (candidates.size() < 2) {
                    return null;
                }
                // The class may be not public
                candidates.forEach(Constructor::trySetAccessible);
                return new ConstructorMatcher(candidates, types.clone());
            }
        }
        return null;
    }

    /**
     * Return the constructor that fits the values best, and convert the exact arguments that it doesn't take as they are.
     * @param values the arguments after their conversion to the declared types
     * @param exact the arguments that must keep their value, the caller converts all others to any parameter
     * @throws IllegalArgumentException if every constructor would change one of these arguments or can't take it
     */
    public Constructor<?> match(Object[] values, boolean[] exact) {
        Fit fit = bestFit(constructors, types, values, exact);
        if (fit.loss()) {
            throw new IllegalArgumentException("No constructor of " + fit.constructor().getDeclaringClass().getName()
                    + " takes the values of the row without a loss, their types are "
                    + Arrays.stream(values).map(value -> value == null ? "null" : value.getClass().getName()).toList());
        }
        convert(values, exact, fit.constructor());
        return fit.constructor();
    }

    private static void convert(Object[] values, boolean[] exact, Constructor<?> constructor) {
        Class<?>[] parameterTypes = constructor.getParameterTypes();
        for (int index = 0; index < values.length; index++) {
            if (exact[index] && (values[index] == null ? parameterTypes[index].isPrimitive()
                    : !boxed(parameterTypes[index]).isInstance(values[index]))) {
                values[index] = ConversionManager.getDefaultManager().convertResult(values[index], parameterTypes[index]);
            }
        }
    }

    /**
     * Return the constructor whose parameters are the closest to the types, or null if there is no constructor.
     */
    public static Constructor<?> mostSpecific(List<Constructor<?>> constructors, Class<?>[] types) {
        return best(constructors, types);
    }

    @SuppressWarnings("unchecked")
    private static <C extends Constructor<?>> C best(List<C> constructors, Class<?>[] types) {
        Fit fit = bestFit(constructors, types, null, null);
        return fit == null ? null : (C) fit.constructor();
    }

    /** The values are null if only the types are known. */
    private static Fit bestFit(List<? extends Constructor<?>> constructors, Class<?>[] types, Object[] values, boolean[] exact) {
        Fit bestFit = null;
        boolean direct = values != null && constructors.stream().anyMatch(constructor -> takes(constructor, types, values));
        for (Constructor<?> constructor : constructors) {
            if (direct && !takes(constructor, types, values)) {
                // It needs a conversion of a value, which is always worse and expensive to try
                continue;
            }
            Fit fit = Fit.of(constructor, types, values, exact);
            if (bestFit == null || fit.compareTo(bestFit) < 0) {
                bestFit = fit;
            }
        }
        return bestFit;
    }

    /** Whether the parameters take the values as they are, or after the conversion to the declared types. */
    private static boolean takes(Constructor<?> constructor, Class<?>[] types, Object[] values) {
        Class<?>[] parameterTypes = constructor.getParameterTypes();
        for (int index = 0; index < values.length; index++) {
            Class<?> parameterType = boxed(parameterTypes[index]);
            if (values[index] == null ? parameterTypes[index].isPrimitive()
                    : !parameterType.isAssignableFrom(boxed(types[index])) && !parameterType.isInstance(values[index])) {
                return false;
            }
        }
        return true;
    }

    @SuppressWarnings("unchecked")
    private static <T> List<Constructor<T>> candidates(Class<T> javaClass, Class<?>[] types) {
        List<Constructor<T>> candidates = new ArrayList<>();
        for (Constructor<?> constructor : javaClass.getConstructors()) {
            if (canTake(constructor.getParameterTypes(), types)) {
                candidates.add((Constructor<T>) constructor);
            }
        }
        return candidates;
    }

    private static boolean canTake(Class<?>[] parameterTypes, Class<?>[] types) {
        if (parameterTypes.length != types.length) {
            return false;
        }
        for (int index = 0; index < types.length; index++) {
            Class<?> parameterType = boxed(parameterTypes[index]);
            Class<?> type = boxed(types[index]);
            if (!parameterType.isAssignableFrom(type) && !type.isAssignableFrom(parameterType)) {
                return false;
            }
        }
        return true;
    }

    /**
     * A loss decides first, then the worst parameter, then all of them together. The signature only makes the choice repeatable.
     */
    private record Fit(boolean loss, int worst, int sum, int preference, Constructor<?> constructor) implements Comparable<Fit> {

        static Fit of(Constructor<?> constructor, Class<?>[] types, Object[] values, boolean[] exact) {
            Class<?>[] parameterTypes = constructor.getParameterTypes();
            boolean loss = false;
            int worst = 0;
            int sum = 0;
            int preference = 0;
            for (int index = 0; index < types.length; index++) {
                Class<?> parameterType = parameterTypes[index];
                Object value = values == null ? null : values[index];
                int rank;
                if (values != null && value == null && parameterType.isPrimitive()
                        && ConversionManager.getDefaultManager().getDefaultNullValue(parameterType) == null) {
                    rank = IMPOSSIBLE;
                } else {
                    rank = rank(boxed(parameterType), boxed(types[index]), value);
                    if (rank == DECLARED_TYPE && parameterType.isPrimitive() && !types[index].isPrimitive()) {
                        rank = UNBOXED;
                    } else if (exact != null && exact[index] && rank >= SAME_KIND && rank < LOSES_VALUE
                            && !isKept(value, boxed(parameterType))) {
                        rank = LOSES_VALUE;
                    }
                }
                loss |= exact != null && exact[index] && rank >= LOSES_VALUE;
                worst = Math.max(worst, rank);
                sum += rank;
                preference += prefer(boxed(parameterType), value, rank);
            }
            return new Fit(loss, worst, sum, preference, constructor);
        }

        @Override
        public int compareTo(Fit other) {
            int result = Boolean.compare(loss, other.loss);
            if (result == 0) {
                result = Integer.compare(worst, other.worst);
            }
            if (result == 0) {
                result = Integer.compare(sum, other.sum);
            }
            if (result == 0) {
                result = Integer.compare(other.preference, preference);
            }
            return result != 0 ? result : constructor.toString().compareTo(other.constructor.toString());
        }
    }

    private static int rank(Class<?> parameterType, Class<?> type, Object value) {
        if (parameterType == type) {
            return DECLARED_TYPE;
        }
        if (parameterType.isAssignableFrom(type)) {
            return DECLARED_SUPERTYPE;
        }
        // null fits every subtype
        if (value == null || parameterType == value.getClass()) {
            return VALUE_TYPE;
        }
        if (parameterType.isInstance(value)) {
            return VALUE_SUPERTYPE;
        }
        // A conversion to a class would load the class which the text names
        if (parameterType == Class.class || !isConvertible(value, parameterType)) {
            return IMPOSSIBLE;
        }
        if (parameterType == String.class) {
            return TEXT;
        }
        if (value instanceof Number number && NUMBERS.contains(parameterType)) {
            return NUMBERS.indexOf(parameterType) > BIG_INTEGER || isIntegral(number, parameterType) ? SAME_KIND : LOSES_VALUE;
        }
        return isTemporal(parameterType) && isTemporal(value.getClass())
                && isDate(parameterType) == isDate(value.getClass())
                && isTime(parameterType) == isTime(value.getClass()) ? SAME_KIND : CONVERTED;
    }

    /** Decides between parameters of the same rank, higher is better. */
    private static int prefer(Class<?> parameterType, Object value, int rank) {
        return switch (rank) {
            // null does not tell the type, a text is the most likely to be ready for it
            case VALUE_TYPE -> value == null && parameterType == String.class ? 1 : 0;
            // The most specific type, it has more supertypes than each of them
            case DECLARED_SUPERTYPE, VALUE_SUPERTYPE -> supertypes(parameterType, new HashSet<>()).size();
            case SAME_KIND -> value instanceof Number number ? closeness(parameterType, number) : 0;
            // A date with a time keeps both parts
            case CONVERTED -> isDate(parameterType) || isTime(parameterType) ? 0 : 1;
            default -> 0;
        };
    }

    /**
     * The nearest wider type of the same kind is the closest one, then the widest narrower type. The kind is that of the
     * value: some databases return a BigDecimal for whole numbers too.
     */
    private static int closeness(Class<?> parameterType, Number value) {
        int target = NUMBERS.indexOf(parameterType);
        int source = NUMBERS.indexOf(value.getClass());
        if (value instanceof BigDecimal decimal && decimal.scale() <= 0) {
            source = BIG_INTEGER;
        }
        boolean sameKind = target > BIG_INTEGER == source > BIG_INTEGER;
        if (sameKind && target >= source) {
            return 3 * NUMBERS.size() - (target - source);
        }
        return sameKind ? NUMBERS.size() + target : target;
    }

    private static boolean isIntegral(Number value, Class<?> parameterType) {
        BigDecimal decimal;
        try {
            decimal = new BigDecimal(value.toString()).stripTrailingZeros();
        } catch (NumberFormatException exception) {
            // Not a number, or infinite
            return false;
        }
        if (decimal.scale() > 0) {
            return false;
        }
        if (parameterType == BigInteger.class) {
            return true;
        }
        int bits = parameterType == Long.class ? Long.SIZE : parameterType == Integer.class ? Integer.SIZE
                : parameterType == Short.class ? Short.SIZE : Byte.SIZE;
        // The first check avoids to write out a number with a huge exponent
        return decimal.precision() - decimal.scale() <= 19 && decimal.toBigInteger().bitLength() < bits;
    }

    private static boolean isConvertible(Object value, Class<?> parameterType) {
        try {
            return parameterType.isInstance(ConversionManager.getDefaultManager().convertObject(value, parameterType));
        } catch (ConversionException exception) {
            return false;
        }
    }

    /** Whether the text of the value shows the whole value. */
    private static boolean isText(Object value) {
        return !value.getClass().isArray() && !(value instanceof Array || value instanceof Struct || value instanceof ResultSet)
                || value instanceof byte[] || value instanceof Byte[] || value instanceof char[] || value instanceof Character[];
    }

    /** Whether the converted value is still the same. A conversion that can't be checked counts as a loss. */
    private static boolean isKept(Object value, Class<?> parameterType) {
        if (parameterType == String.class) {
            // The text of a time has no milliseconds, that of an array or a row doesn't show the values
            return value instanceof java.sql.Time time ? time.getTime() % 1000 == 0 : isText(value);
        }
        ConversionManager manager = ConversionManager.getDefaultManager();
        try {
            Object converted = manager.convertObject(value, parameterType);
            if (value instanceof Number number) {
                return converted instanceof Boolean flag ? isEqual(number, flag ? 1 : 0)
                        : converted instanceof Year year ? isEqual(number, year.getValue())
                        : converted instanceof Number other && isEqual(number, other);
            }
            if (converted instanceof Instant instant) {
                // The same point in time, a date and time without an offset names none
                return value instanceof Timestamp timestamp ? instant.equals(timestamp.toInstant())
                        : value instanceof OffsetDateTime dateTime && instant.equals(dateTime.toInstant());
            }
            if (isTemporal(value.getClass())) {
                LocalDateTime dateTime = toDateTime(value);
                return isTime(value.getClass()) == isTime(parameterType) && (dateTime != null && dateTime.equals(toDateTime(converted))
                        || isTemporal(parameterType) && value.equals(manager.convertObject(converted, value.getClass())));
            }
            return Objects.deepEquals(value, manager.convertObject(converted, value.getClass()));
        } catch (ConversionException exception) {
            return false;
        }
    }

    /**
     * Whole numbers have to be the same exactly. A fraction such as 0.1 has no exact float or double, there the shortest
     * text can be the same too.
     */
    private static boolean isEqual(Number first, Number second) {
        if (Double.isNaN(first.doubleValue()) || Double.isInfinite(first.doubleValue()) || Double.isInfinite(second.doubleValue())) {
            return first.toString().equals(second.toString());
        }
        BigDecimal firstText = new BigDecimal(first.toString());
        BigDecimal secondText = new BigDecimal(second.toString());
        return exact(first, firstText).compareTo(exact(second, secondText)) == 0
                || firstText.stripTrailingZeros().scale() > 0 && firstText.compareTo(secondText) == 0;
    }

    private static BigDecimal exact(Number number, BigDecimal text) {
        return number instanceof Double || number instanceof Float ? new BigDecimal(number.doubleValue()) : text;
    }

    /** Return the date and time, or null for all other types, for which the conversion back tells about a loss. */
    private static LocalDateTime toDateTime(Object value) {
        if (value instanceof Timestamp timestamp) {
            return timestamp.toLocalDateTime();
        } else if (value instanceof java.sql.Date date) {
            return date.toLocalDate().atStartOfDay();
        } else if (value instanceof java.sql.Time time) {
            return new Timestamp(time.getTime()).toLocalDateTime().toLocalTime().atDate(LocalDate.EPOCH);
        } else if (value instanceof Date date) {
            return new Timestamp(date.getTime()).toLocalDateTime();
        } else if (value instanceof Calendar calendar) {
            return LocalDateTime.ofInstant(calendar.toInstant(), calendar.getTimeZone().toZoneId());
        } else if (value instanceof LocalTime time) {
            return time.atDate(LocalDate.EPOCH);
        } else if (value instanceof LocalDate date) {
            return date.atStartOfDay();
        }
        return value instanceof LocalDateTime dateTime ? dateTime : null;
    }

    private static boolean isTemporal(Class<?> type) {
        return Date.class.isAssignableFrom(type) || Calendar.class.isAssignableFrom(type) || Temporal.class.isAssignableFrom(type);
    }

    private static boolean isDate(Class<?> type) {
        return type == java.sql.Date.class || type == LocalDate.class;
    }

    private static boolean isTime(Class<?> type) {
        return type == java.sql.Time.class || type == LocalTime.class || type == OffsetTime.class;
    }

    private static Set<Class<?>> supertypes(Class<?> type, Set<Class<?>> types) {
        if (type != null && type != Object.class && types.add(type)) {
            supertypes(type.getSuperclass(), types);
            for (Class<?> parent : type.getInterfaces()) {
                supertypes(parent, types);
            }
        }
        return types;
    }

    private static Class<?> boxed(Class<?> type) {
        return Helper.getObjectClass(type);
    }
}
