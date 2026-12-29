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

/**
 * A class which is not managed, with an entity nested in it.
 */
public final class NestedContainer {

    private NestedContainer() {
    }

    static void name(Content content, String value) {
        content.name = value;
    }

    @Entity
    public static class Content {

        @Id
        private long id;
        private String name;
    }

    static final class Sibling {
        static void name(Content content, String value) {
            content.name = value;
        }
    }
}
