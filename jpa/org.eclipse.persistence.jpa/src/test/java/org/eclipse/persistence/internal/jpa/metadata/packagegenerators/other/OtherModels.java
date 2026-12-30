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
package org.eclipse.persistence.internal.jpa.metadata.packagegenerators.other;

import java.util.UUID;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;

import org.eclipse.persistence.internal.jpa.metadata.packagegenerators.defaults.DefaultsModels;

/** Entities in a package without default generators. */
public final class OtherModels {
    private OtherModels() {
    }

    /** The generated value is declared in the package with the default generators. */
    @Entity(name = "InheritedGeneratedValue")
    public static class Inheriting extends DefaultsModels.Base {
    }

    @Entity(name = "InheritedProperty")
    public static class InheritingProperty extends DefaultsModels.PropertyBase {
    }

    @Entity(name = "OutsideSequence")
    public static class BySequence {
        @Id
        @GeneratedValue(strategy = GenerationType.SEQUENCE)
        int id;
    }

    @Entity(name = "SharedSequence")
    public static class BySharedSequence {
        @Id
        @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "secondSequence")
        int id;
    }

    @Entity(name = "SharedTable")
    public static class BySharedTable {
        @Id
        @GeneratedValue(strategy = GenerationType.TABLE, generator = "firstTable")
        int id;
    }

    @Entity(name = "RefersToSequence")
    public static class RefersToSequence {
        @Id
        @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "DefaultSequence")
        int id;
    }

    @Entity(name = "RefersToTable")
    public static class RefersToTable {
        @Id
        @GeneratedValue(strategy = GenerationType.TABLE, generator = "DefaultTable")
        int id;
    }

    @Entity(name = "RefersToSequenceByAuto")
    public static class RefersToSequenceByAuto {
        @Id
        @GeneratedValue(generator = "DefaultSequence")
        int id;
    }

    @Entity(name = "RefersToTableByAuto")
    public static class RefersToTableByAuto {
        @Id
        @GeneratedValue(generator = "DefaultTable")
        int id;
    }

    @Entity(name = "RefersToTableRoot")
    public static class RefersToTableRoot {
        @Id
        @GeneratedValue(strategy = GenerationType.TABLE, generator = "TableRoot")
        int id;
    }

    @Entity(name = "OutsideTable")
    public static class ByTable {
        @Id
        @GeneratedValue(strategy = GenerationType.TABLE)
        int id;
    }

    @Entity(name = "IdentityWithName")
    public static class IdentityWithName {
        @Id
        @GeneratedValue(strategy = GenerationType.IDENTITY, generator = "DefaultTable")
        int id;
    }

    @Entity(name = "UuidWithName")
    public static class UuidWithName {
        @Id
        @GeneratedValue(strategy = GenerationType.UUID, generator = "DefaultTable")
        UUID id;
    }

    @Entity(name = "UuidByAutoWithName")
    public static class UuidByAutoWithName {
        @Id
        @GeneratedValue(generator = "DefaultTable")
        UUID id;
    }
}
