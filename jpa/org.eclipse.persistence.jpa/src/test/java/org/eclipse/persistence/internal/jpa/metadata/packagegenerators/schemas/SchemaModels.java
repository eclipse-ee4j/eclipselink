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
package org.eclipse.persistence.internal.jpa.metadata.packagegenerators.schemas;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.TableGenerator;

/** Entities whose table generators have a schema. */
public final class SchemaModels {
    private SchemaModels() {
    }

    @Entity(name = "SchemaByPackage")
    public static class ByPackage {
        @Id
        @GeneratedValue(strategy = GenerationType.TABLE)
        int id;
    }

    @Entity(name = "SchemaByClass")
    public static class ByClass {
        @Id
        @GeneratedValue(strategy = GenerationType.TABLE, generator = "ownSchema")
        @TableGenerator(name = "ownSchema", table = "CLASS_GEN", schema = "OWN")
        int id;
    }

    @Entity(name = "SchemaQuoted")
    public static class ByQuotedSchema {
        @Id
        @GeneratedValue(strategy = GenerationType.TABLE, generator = "quotedSchema")
        @TableGenerator(name = "quotedSchema", table = "QUOTED_GEN", schema = "\"own\"")
        int id;
    }

    @Entity(name = "SchemaWithCatalog")
    public static class ByCatalog {
        @Id
        @GeneratedValue(strategy = GenerationType.TABLE, generator = "catalog")
        @TableGenerator(name = "catalog", table = "CATALOG_GEN", catalog = "CAT", schema = "\"own\"")
        int id;
    }

    @Entity(name = "SchemaSchemaInTableName")
    public static class SchemaInTableName {
        @Id
        @GeneratedValue(strategy = GenerationType.TABLE, generator = "SchemaInTableName")
        @TableGenerator(name = "SchemaInTableName", catalog = "CAT", table = "S1.GEN")
        int id;
    }

    @Entity(name = "SchemaOnlyInTableName")
    public static class SchemaOnlyInTableName {
        @Id
        @GeneratedValue(strategy = GenerationType.TABLE, generator = "SchemaOnlyInTableName")
        @TableGenerator(name = "SchemaOnlyInTableName", table = "S1.GEN")
        int id;
    }

    @Entity(name = "SchemaQuotedTable")
    public static class ByQuotedTable {
        @Id
        @GeneratedValue(strategy = GenerationType.TABLE, generator = "QuotedTable")
        @TableGenerator(name = "QuotedTable", schema = "\"own\"", table = "\"Gen_Ids\"")
        int id;
    }

    @Entity(name = "SchemaDotInTableName")
    public static class DotInTableName {
        @Id
        @GeneratedValue(strategy = GenerationType.TABLE, generator = "DotInTableName")
        @TableGenerator(name = "DotInTableName", schema = "S1", table = "\"G.EN\"")
        int id;
    }
}
