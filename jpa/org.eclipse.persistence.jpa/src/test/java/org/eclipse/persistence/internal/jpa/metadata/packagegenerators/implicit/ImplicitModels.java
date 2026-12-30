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
package org.eclipse.persistence.internal.jpa.metadata.packagegenerators.implicit;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;

/** Entities whose generators use names of sequences that the session creates. */
public final class ImplicitModels {
    private ImplicitModels() {
    }

    @Entity(name = "ImplicitRow")
    public static class ByRow {
        @Id
        @GeneratedValue(strategy = GenerationType.TABLE)
        int id;
    }

    @Entity(name = "ImplicitSequence")
    public static class BySequence {
        @Id
        @GeneratedValue(strategy = GenerationType.SEQUENCE)
        int id;
    }

    @Entity(name = "ImplicitAuto")
    public static class ByAuto {
        @Id
        @GeneratedValue
        int id;
    }

    @Entity(name = "ImplicitNamedAuto")
    public static class ByNamedAuto {
        @Id
        @GeneratedValue(generator = "undeclared")
        int id;
    }
}
