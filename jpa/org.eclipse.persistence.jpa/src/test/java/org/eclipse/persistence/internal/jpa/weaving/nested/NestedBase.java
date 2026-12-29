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

import jakarta.persistence.MappedSuperclass;

@MappedSuperclass
public abstract class NestedBase {

    protected String code;
    private String secret;

    public String getSecret() {
        return secret;
    }

    /** Nested in a mapped superclass. */
    static final class BaseEditor {

        static void code(NestedBase base, String value) {
            base.code = value;
        }

        static void secret(NestedBase base, String value) {
            base.secret = value;
        }
    }
}
