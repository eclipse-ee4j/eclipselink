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
package org.eclipse.persistence.testing.tests.jpa.persistence32;

import junit.framework.Test;

/**
 * {@code truncate()} must empty the schema-qualified mapped table and must not
 * touch a same-named table in the connection's default schema (#3103).
 */
public class SchemaManagerTruncateQualifiedSchemaTest extends AbstractSchemaManager {

    public static Test suite() {
        return suite(
                "SchemaManagerTruncateQualifiedSchemaTest",
                new SchemaManagerTruncateQualifiedSchemaTest("testTruncateQualifiedSchemaOnly")
        );
    }

    public SchemaManagerTruncateQualifiedSchemaTest() {
    }

    public SchemaManagerTruncateQualifiedSchemaTest(String name) {
        super(name);
    }

    @Override
    public String getPersistenceUnitName() {
        return "persistence32_truncate_qualified";
    }

    private boolean schemaReady;

    private final TruncateSchemaSupport.Fixture fixture = new TruncateSchemaSupport.Fixture();

    @Override
    void dropTables() {
        // AbstractSchemaManager also calls this before setup. Only drop tables we created.
        fixture.close(emf);
    }

    @Override
    public void setUp() {
        super.setUp();
        schemaReady = TruncateQualifiedSchemaSupport.create(emf, fixture);
    }

    public void testTruncateQualifiedSchemaOnly() {
        assertTrue("CREATE SCHEMA for the qualified truncate fixture must work on this database",
                   schemaReady);
        assertEquals("Mapped qualified table shall start with one row",
                     1L, TruncateQualifiedSchemaSupport.countQualified(emf));
        assertEquals("Default-schema namesake shall start with one row",
                     1L, TruncateQualifiedSchemaSupport.countDefaultSchema(emf));

        emf.getSchemaManager().truncate();

        assertEquals("truncate() shall empty the schema-qualified mapped table",
                     0L, TruncateQualifiedSchemaSupport.countQualified(emf));
        assertEquals("truncate() shall not empty the same-named table in the default schema",
                     1L, TruncateQualifiedSchemaSupport.countDefaultSchema(emf));
    }
}
