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

import jakarta.persistence.MappedSuperclass;
import jakarta.persistence.query.NativeQuery;

import java.util.List;

/** The result types of the queries on {@link NativeObjectItem}. */
public interface NativeObjectResults {

    interface Named {
        String getName();
    }

    @MappedSuperclass
    class Base {

        protected Base() {
        }

        /** Takes the columns of the queries, but an entity which is a Base is not replaced by a new Base. */
        public Base(Integer id, String name) {
        }
    }

    record Row(Integer id, String name) implements Named {

        @Override
        public String getName() {
            return name;
        }
    }

    class Parent {

        public final String name;

        public Parent(Integer id, String name) {
            this.name = name;
        }
    }

    class Child extends Parent {

        public Child(Integer id, String name) {
            super(id, name);
        }
    }

    interface Queries {

        @NativeQuery("SELECT NAME FROM NATIVE_OBJECT_ITEM ORDER BY ID")
        List<Object> names();
    }
}
