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
package org.eclipse.persistence.internal.jpa.metadata.packagegenerators.mixed;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;

/** Entities of a package that declares generators directly and in a container. */
public final class MixedModels {
    private MixedModels() {
    }

    @Entity(name = "MixedByDirectTable")
    public static class ByDirectTable {
        @Id
        @GeneratedValue(strategy = GenerationType.TABLE, generator = "direct")
        int id;
    }

    @Entity(name = "MixedByRepeatedTable")
    public static class ByRepeatedTable {
        @Id
        @GeneratedValue(strategy = GenerationType.TABLE, generator = "repeated")
        int id;
    }

    @Entity(name = "MixedByPlainTable")
    public static class ByPlainTable {
        @Id
        @GeneratedValue(strategy = GenerationType.TABLE, generator = "plain")
        int id;
    }

    @Entity(name = "MixedByDirectSequence")
    public static class ByDirectSequence {
        @Id
        @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "directSequence")
        int id;
    }

    @Entity(name = "MixedByRepeatedSequence")
    public static class ByRepeatedSequence {
        @Id
        @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "repeatedSequence")
        int id;
    }

    @Entity(name = "MixedByDefaultSequence")
    public static class ByDefaultSequence {
        @Id
        @GeneratedValue(strategy = GenerationType.SEQUENCE)
        int id;
    }
}
