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
package org.eclipse.persistence.jpa.test.query.model;

import jakarta.persistence.ColumnResult;
import jakarta.persistence.ConstructorResult;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.SqlResultSetMapping;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Date;

/** An entity whose values are passed to constructors that only differ in the type of a parameter. */
@Entity
@Table(name = "CONSTRUCTOR_ITEM")
@SqlResultSetMapping(name = "ConstructorItem.anyType", classes = @ConstructorResult(targetClass = ConstructorItem.Choice.class,
        columns = {@ColumnResult(name = "NAME", type = String.class), @ColumnResult(name = "AMOUNT", type = Object.class)}))
@SqlResultSetMapping(name = "ConstructorItem.date", classes = @ConstructorResult(targetClass = ConstructorItem.DateOnly.class,
        columns = @ColumnResult(name = "V", type = Object.class)))
@SqlResultSetMapping(name = "ConstructorItem.number", classes = @ConstructorResult(targetClass = ConstructorItem.NumberOnly.class,
        columns = @ColumnResult(name = "V", type = Object.class)))
@SqlResultSetMapping(name = "ConstructorItem.integer", classes = @ConstructorResult(targetClass = ConstructorItem.IntegerOnly.class,
        columns = @ColumnResult(name = "V", type = Object.class)))
@SqlResultSetMapping(name = "ConstructorItem.declaredInteger", classes = @ConstructorResult(targetClass = ConstructorItem.IntegerOnly.class,
        columns = @ColumnResult(name = "V", type = Integer.class)))
@SqlResultSetMapping(name = "ConstructorItem.declaredNumber", classes = @ConstructorResult(targetClass = ConstructorItem.NumberOnly.class,
        columns = @ColumnResult(name = "V", type = Number.class)))
@SqlResultSetMapping(name = "ConstructorItem.declaredNumberOfSeveral", classes = @ConstructorResult(targetClass = ConstructorItem.DecimalOrDouble.class,
        columns = @ColumnResult(name = "V", type = Number.class)))
@SqlResultSetMapping(name = "ConstructorItem.integerOrClass", classes = @ConstructorResult(targetClass = ConstructorItem.IntegerOrClass.class,
        columns = @ColumnResult(name = "V", type = Object.class)))
@SqlResultSetMapping(name = "ConstructorItem.dateOrNumber", classes = @ConstructorResult(targetClass = ConstructorItem.DateOrNumber.class,
        columns = @ColumnResult(name = "V", type = Object.class)))
@SqlResultSetMapping(name = "ConstructorItem.dayOrDouble", classes = @ConstructorResult(targetClass = ConstructorItem.DayOrDouble.class,
        columns = @ColumnResult(name = "V", type = Object.class)))
public class ConstructorItem {

    @Id
    private int id;
    private String name;
    private Integer amount;

    public ConstructorItem() {
    }

    public ConstructorItem(int id, String name, Integer amount) {
        this.id = id;
        this.name = name;
        this.amount = amount;
    }

    /** Remembers which constructor was used. */
    public static class Choice {
        private final String name;
        private final Class<?> type;
        private final Object value;

        public Choice(String name, String value) {
            this(name, String.class, value);
        }

        public Choice(String name, Integer value) {
            this(name, Integer.class, value);
        }

        public Choice(String name, Long value) {
            this(name, Long.class, value);
        }

        public Choice(String name, Double value) {
            this(name, Double.class, value);
        }

        private Choice(String name, Class<?> type, Object value) {
            this.name = name;
            this.type = type;
            this.value = value;
        }

        public String getName() {
            return name;
        }

        public Class<?> getType() {
            return type;
        }

        public Object getValue() {
            return value;
        }
    }

    /** The primitive parameter cannot take null. The class is not public, only its constructors are. */
    static class Amount {
        private final Object value;

        public Amount(int value) {
            this.value = value;
        }

        public Amount(Number value) {
            this.value = value;
        }

        public Amount(String value) {
            this.value = value;
        }

        @Override
        public String toString() {
            return String.valueOf(value);
        }
    }

    public static Class<?> amountClass() {
        return Amount.class;
    }

    /** Only one constructor, so every value is converted for it. */
    public static class TextOnly {
        private final String value;

        public TextOnly(String value) {
            this.value = value;
        }

        public String getValue() {
            return value;
        }
    }

    /** Base of the classes for native queries, whose constructors only differ in the type of the value. */
    public abstract static class Holder {
        private final Object value;

        Holder(Object value) {
            this.value = value;
        }

        public Object getValue() {
            return value;
        }
    }

    public static class DateOnly extends Holder {
        public DateOnly(Date value) {
            super(value);
        }
    }

    public static class NumberOnly extends Holder {
        public NumberOnly(Number value) {
            super(value);
        }
    }

    public static class IntegerOnly extends Holder {
        public IntegerOnly(Integer value) {
            super(value);
        }
    }

    public static class IntegerOrClass extends Holder {
        public IntegerOrClass(Integer value) {
            super(value);
        }

        public IntegerOrClass(Class<?> value) {
            super(value);
        }
    }

    public static class DateOrNumber extends Holder {
        public DateOrNumber(Date value) {
            super(value);
        }

        public DateOrNumber(Number value) {
            super(value);
        }
    }

    public static class DecimalOrDouble extends Holder {
        public DecimalOrDouble(BigDecimal value) {
            super(value);
        }

        public DecimalOrDouble(Double value) {
            super(value);
        }
    }

    public static class DayOrDouble extends Holder {
        public DayOrDouble(LocalDate value) {
            super(value);
        }

        public DayOrDouble(Double value) {
            super(value);
        }
    }
}
