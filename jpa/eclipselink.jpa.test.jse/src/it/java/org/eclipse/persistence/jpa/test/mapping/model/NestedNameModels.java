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
package org.eclipse.persistence.jpa.test.mapping.model;

import java.util.ArrayList;
import java.util.List;

import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;

/** Nested classes that use the default entity name. The classes without annotations are mapped in XML. */
public class NestedNameModels {

    @Entity
    public static class NestedNameOrder {
        @Id
        public int id;
        @ElementCollection
        public List<String> tags = new ArrayList<>();
        @OneToMany
        public List<NestedNameLine> lines = new ArrayList<>();
    }

    @Entity
    public static class NestedNameLine {
        @Id
        public int id;
    }

    @Entity
    public static class NestedNameSubLine extends NestedNameLine {
    }

    public static class Level {
        @Entity
        public static class NestedNameDeep {
            @Id
            public int id;
        }
    }

    /** The $ belongs to the simple name. Derby needs a table name without it. */
    @Entity
    @Table(name = "NESTED_NAME_DOLLAR")
    public static class Nested$NameDollar {
        @Id
        public int id;
    }

    public static class XmlNamed {
        public int id;
    }

    public static class Left {
        public static class Same {
            public int id;
        }
    }

    public static class Right {
        public static class Same {
            public int id;
        }
    }
}
