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
package org.eclipse.persistence.jpa.metamodel.model;

import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.MappedSuperclass;
import jakarta.persistence.Table;

/** Nested classes, the metamodel class {@link NestedModels_} is nested like them. */
public class NestedModels {

    public static final Class<?> LINE = Order.Line.class;

    @MappedSuperclass
    public static class Base {
        @Id int id;
    }

    @Embeddable
    public record Address(String street) {
    }

    @Entity(name = "NestedOrder")
    @Table(name = "NESTED_ORDER")
    public static class Order extends Base {
        @Embedded Address address;
        @Embedded My$Part part;
        private State state;

        private enum State { OPEN, CLOSED }

        @Entity(name = "NestedLine")
        @Table(name = "NESTED_LINE")
        static class Line {
            @Id int id;
            String text;
        }

        // The $ is a part of the name.
        @Embeddable
        public static class My$Part {
            String part;
        }
    }
}
