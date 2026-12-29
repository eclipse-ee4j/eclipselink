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
package org.eclipse.persistence.internal.jpa.metadata.packagegenerators.repeated;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.SequenceGenerator;
import jakarta.persistence.TableGenerator;

/** Entities that use named generators of packages and classes. */
public final class RepeatedModels {
    private RepeatedModels() {
    }

    @Entity(name = "RepeatedBookRow")
    public static class BookRow {
        @Id
        @GeneratedValue(strategy = GenerationType.TABLE, generator = "bookRow")
        int id;
    }

    @Entity(name = "RepeatedInvoiceRow")
    public static class InvoiceRow {
        @Id
        @GeneratedValue(strategy = GenerationType.TABLE, generator = "invoiceRow")
        int id;
    }

    @Entity(name = "RepeatedBookRowAgain")
    public static class BookRowAgain {
        @Id
        @GeneratedValue(strategy = GenerationType.TABLE, generator = "bookRowAgain")
        int id;
    }

    @Entity(name = "RepeatedOtherRow")
    public static class OtherRow {
        @Id
        @GeneratedValue(strategy = GenerationType.TABLE, generator = "otherRow")
        int id;
    }

    @Entity(name = "RepeatedBookSequence")
    public static class BookSequence {
        @Id
        @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "bookSequence")
        int id;
    }

    @Entity(name = "RepeatedInvoiceSequence")
    public static class InvoiceSequence {
        @Id
        @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "invoiceSequence")
        int id;
    }

    @Entity(name = "RepeatedBookSequenceAgain")
    public static class BookSequenceAgain {
        @Id
        @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "bookSequenceAgain")
        int id;
    }

    @Entity(name = "RepeatedImplicit")
    public static class Implicit {
        @Id
        @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "implicit")
        int id;
    }

    @Entity(name = "RepeatedClassRow")
    @TableGenerator(name = "classRow", table = "CLASS_IDS", pkColumnValue = "NEXT_ID")
    public static class ClassRow {
        @Id
        @GeneratedValue(strategy = GenerationType.TABLE, generator = "classRow")
        int id;
    }

    @Entity(name = "RepeatedOtherClassRow")
    @TableGenerator(name = "otherClassRow", table = "OTHER_CLASS_IDS", pkColumnValue = "NEXT_ID")
    public static class OtherClassRow {
        @Id
        @GeneratedValue(strategy = GenerationType.TABLE, generator = "otherClassRow")
        int id;
    }

    @Entity(name = "RepeatedAuto")
    public static class Auto {
        @Id
        @GeneratedValue
        int id;
    }

    @Entity(name = "RepeatedNamedAuto")
    public static class NamedAuto {
        @Id
        @GeneratedValue(generator = "NAMED_AUTO")
        int id;
    }

    @Entity(name = "RepeatedSequenceOfRow")
    public static class SequenceOfRow {
        @Id
        @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "sequenceOfRow")
        int id;
    }

    @Entity(name = "RepeatedClassSequence")
    @SequenceGenerator(name = "classSequence", schema = "CLASS", sequenceName = "NEXT_NUMBER")
    public static class ClassSequence {
        @Id
        @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "classSequence")
        int id;
    }

    @Entity(name = "RepeatedOtherClassSequence")
    @SequenceGenerator(name = "otherClassSequence", schema = "OTHER", sequenceName = "NEXT_NUMBER")
    public static class OtherClassSequence {
        @Id
        @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "otherClassSequence")
        int id;
    }

    @Entity(name = "RepeatedClassAuto")
    @SequenceGenerator(name = "classAuto", schema = "BILLING", sequenceName = "NEXT_AUTO")
    public static class ClassAuto {
        @Id
        @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "classAuto")
        int id;
    }

    @Entity(name = "RepeatedSingleRow")
    public static class SingleRow {
        @Id
        @GeneratedValue(strategy = GenerationType.TABLE, generator = "singleRow")
        int id;
    }

    @Entity(name = "RepeatedSingleSequence")
    public static class SingleSequence {
        @Id
        @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "singleSequence")
        int id;
    }

    /** Only declares a sequence with the name of the rows. */
    @Entity(name = "RepeatedDeclaresSequence")
    @SequenceGenerator(name = "declaredSequence", sequenceName = "NEXT_ID")
    public static class DeclaresSequence {
        @Id
        int id;
    }
}
