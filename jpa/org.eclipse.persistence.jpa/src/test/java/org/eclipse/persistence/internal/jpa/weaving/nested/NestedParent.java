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

import jakarta.persistence.Id;
import jakarta.persistence.MappedSuperclass;

/**
 * Children are in different persistence units, or have a field with the same name.
 */
@MappedSuperclass
public class NestedParent {

    @Id
    private long id;
    private String name;
    private String text;

    public static class Access {

        public static void setName(NestedParent parent, String value) {
            parent.name = value;
        }

        public static String getName(NestedParent parent) {
            return parent.name;
        }

        public static void setText(NestedParent parent, String value) {
            parent.text = value;
        }

        public static String getText(NestedParent parent) {
            return parent.text;
        }
    }
}
