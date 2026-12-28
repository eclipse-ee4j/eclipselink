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

import jakarta.persistence.DiscriminatorColumn;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.NamedNativeQuery;
import jakarta.persistence.Table;

/** An entity hierarchy with a class in the middle which is no entity. */
@Entity
@Table(name = "NATIVE_OBJECT_ROOT")
@DiscriminatorColumn(name = "KIND")
@NamedNativeQuery(name = "NativeObjectRoot.leaves",
        query = "SELECT ID, KIND FROM NATIVE_OBJECT_ROOT WHERE KIND = 'Leaf'", resultClass = NativeObjectRoot.Leaf.class)
@NamedNativeQuery(name = "NativeObjectRoot.all",
        query = "SELECT ID, KIND FROM NATIVE_OBJECT_ROOT ORDER BY ID", resultClass = NativeObjectRoot.Leaf.class)
public class NativeObjectRoot {

    @Id
    private int id;

    protected NativeObjectRoot() {
    }

    protected NativeObjectRoot(int id) {
        this.id = id;
    }

    public abstract static class Middle extends NativeObjectRoot {

        protected Middle() {
        }

        protected Middle(int id) {
            super(id);
        }
    }

    /** Not an entity either, but takes the columns of the query. */
    public static class ConcreteMiddle extends Middle {

        protected ConcreteMiddle() {
        }

        protected ConcreteMiddle(int id) {
            super(id);
        }

        public ConcreteMiddle(int id, String kind) {
            super(id);
        }
    }

    @Entity(name = "Leaf")
    public static class Leaf extends ConcreteMiddle {

        protected Leaf() {
        }

        public Leaf(int id) {
            super(id);
        }
    }

    @Entity(name = "Sibling")
    public static class Sibling extends NativeObjectRoot {

        protected Sibling() {
        }

        public Sibling(int id) {
            super(id);
        }
    }
}
