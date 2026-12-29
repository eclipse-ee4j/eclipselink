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
package org.eclipse.persistence.internal.jpa.weaving.nested;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Transient;

/**
 * Contains child entities.
 */
@Entity
public class NestedRoot {

    @Id
    private long id;
    private String name;
    String text;

    public NestedRoot() {
    }

    public NestedRoot(String name) {
        this.name = name;
        this.text = name;
    }

    static NestedRoot create() {
        return new NestedRoot("constant");
    }

    @Entity
    public static class Child extends NestedRoot {

        private String copy;

        public Child() {
        }

        public Child(NestedRoot other) {
            copy = other.name;
        }
    }

    /** Has a transient field with the same name as an attribute of its parent. */
    @Entity
    public static class Hiding extends NestedRoot {

        @Transient
        private String name;
    }

    public static class Access {

        public static void setOwnName(Hiding entity, String value) {
            entity.name = value;
        }

        public static String getName(NestedRoot entity) {
            return entity.name;
        }

        public static void setCopy(Child entity, String value) {
            entity.copy = value;
        }

        public static void setInheritedText(Child entity, String value) {
            entity.text = value;
        }
    }

    /** The field is not private, so that this class can be used as a class file of an old version. */
    public interface Constant {

        Object VALUE = create().text;
    }
}
