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

/** An entity whose values are passed to constructors that only differ in the type of a parameter. */
@Entity
@Table(name = "CONSTRUCTOR_ITEM")
@SqlResultSetMapping(name = "ConstructorItem.anyType", classes = @ConstructorResult(targetClass = ConstructorItem.Choice.class,
        columns = {@ColumnResult(name = "NAME", type = String.class), @ColumnResult(name = "AMOUNT", type = Object.class)}))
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
}
