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

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.MappedSuperclass;
import jakarta.persistence.NamedNativeQuery;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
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

    abstract class AbstractSummary {
    }

    /** Can't take the columns of a query. */
    class EmptySummary extends AbstractSummary {
    }

    /** Neither an entity nor a mapped superclass, but takes the columns of the query. */
    class Summary extends EmptySummary {

        @Transient
        public String label;

        protected Summary() {
        }

        public Summary(Integer id, String name) {
            label = id + " " + name;
        }
    }

    @Entity(name = "NativeObjectSummarized")
    @Table(name = "NATIVE_OBJECT_SUMMARIZED")
    @NamedNativeQuery(name = "NativeObjectSummarized.all",
            query = "SELECT ID, NAME FROM NATIVE_OBJECT_SUMMARIZED", resultClass = Summarized.class)
    class Summarized extends Summary {

        @Id
        private int id;

        private String name;

        protected Summarized() {
        }

        public Summarized(int id, String name) {
            this.id = id;
            this.name = name;
        }
    }

    interface Queries {

        @NativeQuery("SELECT NAME FROM NATIVE_OBJECT_ITEM ORDER BY ID")
        List<Object> names();
    }
}
