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
package org.eclipse.persistence.internal.jpa.metadata.packagegenerators.defaults;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Inheritance;
import jakarta.persistence.InheritanceType;
import jakarta.persistence.MappedSuperclass;
import jakarta.persistence.SequenceGenerator;
import jakarta.persistence.TableGenerator;

/** Entities in a package that declares default generators. */
public final class DefaultsModels {
    private DefaultsModels() {
    }

    @Entity(name = "DefaultSequence")
    public static class BySequence {
        @Id
        @GeneratedValue(strategy = GenerationType.SEQUENCE)
        int id;
    }

    @Entity(name = "OtherDefaultSequence")
    public static class ByOtherSequence {
        private int id;

        @Id
        @GeneratedValue(strategy = GenerationType.SEQUENCE)
        public int getId() {
            return id;
        }

        public void setId(int id) {
            this.id = id;
        }
    }

    @Entity(name = "DefaultTable")
    public static class ByTable {
        @Id
        @GeneratedValue(strategy = GenerationType.TABLE)
        int id;
    }

    @Entity(name = "NamedByGeneratedValue")
    public static class ByName {
        @Id
        @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "undeclared")
        int id;
    }

    @Entity(name = "OwnGenerator")
    public static class WithOwnGenerator {
        @Id
        @GeneratedValue(strategy = GenerationType.SEQUENCE)
        @SequenceGenerator(sequenceName = "OWN_SEQ", allocationSize = 2)
        int id;
    }

    @Entity(name = "ByIdentity")
    public static class ByIdentity {
        @Id
        @GeneratedValue(strategy = GenerationType.IDENTITY)
        int id;
    }

    @Entity(name = "ByAuto")
    public static class ByAuto {
        @Id
        @GeneratedValue
        int id;
    }

    @Entity(name = "TableRoot")
    @Inheritance(strategy = InheritanceType.TABLE_PER_CLASS)
    public static class TableRoot {
        @Id
        @GeneratedValue(strategy = GenerationType.TABLE)
        int id;
    }

    @Entity(name = "TableChild")
    public static class TableChild extends TableRoot {
    }

    @Entity(name = "SequenceRoot")
    @Inheritance(strategy = InheritanceType.TABLE_PER_CLASS)
    public static class SequenceRoot extends Base {
    }

    @Entity(name = "SequenceChild")
    public static class SequenceChild extends SequenceRoot {
    }

    /** Its sequence has the name of a row that ByTable uses. */
    @Entity(name = "SequenceOfRow")
    public static class WithSequenceOfRow {
        @Id
        @GeneratedValue(strategy = GenerationType.SEQUENCE)
        @SequenceGenerator(sequenceName = "DefaultTable")
        int id;
    }

    /** Its row has the name of the sequence that BySequence uses. */
    @Entity(name = "RowOfSequence")
    public static class WithRowOfSequence {
        @Id
        @GeneratedValue(strategy = GenerationType.TABLE)
        @TableGenerator(pkColumnValue = "DefaultSequence_SEQ")
        int id;
    }

    /** Its row has the name that ByTable uses, but in another table. */
    @Entity(name = "RowInOtherTable")
    public static class WithRowInOtherTable {
        @Id
        @GeneratedValue(strategy = GenerationType.TABLE, generator = "otherTable")
        @TableGenerator(name = "otherTable", table = "OTHER_GEN", pkColumnValue = "DefaultTable")
        int id;
    }

    /** Uses a sequence named like its generator, which is the row that ByTable uses. */
    @Entity(name = "SequenceByGeneratorName")
    public static class WithSequenceByGeneratorName {
        @Id
        @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "DefaultTable")
        int id;
    }

    /** Declares generators that nobody uses, or only the hierarchy of TableRoot. */
    @Entity(name = "OnlyDeclaring")
    @SequenceGenerator(name = "unused", sequenceName = "DefaultTable")
    @TableGenerator(name = "TableRoot", table = "ROOT_GEN")
    public static class OnlyDeclaring {
        @Id
        int id;
    }

    @MappedSuperclass
    public static class Base {
        @Id
        @GeneratedValue(strategy = GenerationType.SEQUENCE)
        int id;
    }

    @MappedSuperclass
    public static class PropertyBase {
        private int id;

        @Id
        @GeneratedValue(strategy = GenerationType.SEQUENCE)
        public int getId() {
            return id;
        }

        public void setId(int id) {
            this.id = id;
        }
    }
}
