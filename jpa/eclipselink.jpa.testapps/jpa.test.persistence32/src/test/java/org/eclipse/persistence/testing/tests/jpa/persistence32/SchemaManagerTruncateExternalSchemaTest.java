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

import java.util.List;

import jakarta.persistence.SchemaManager;
import junit.framework.Test;

import static org.eclipse.persistence.testing.tests.jpa.persistence32.TruncateSchemaSupport.CHILD;
import static org.eclipse.persistence.testing.tests.jpa.persistence32.TruncateSchemaSupport.LINKED;
import static org.eclipse.persistence.testing.tests.jpa.persistence32.TruncateSchemaSupport.NODE;
import static org.eclipse.persistence.testing.tests.jpa.persistence32.TruncateSchemaSupport.OUTSIDE;
import static org.eclipse.persistence.testing.tests.jpa.persistence32.TruncateSchemaSupport.PARENT;

/**
 * Test {@link SchemaManager#truncate()} against a schema created with plain
 * DDL, where the foreign key constraints differ from what the mappings would
 * generate: a named constraint with {@code ON DELETE CASCADE}, a mapped
 * relationship without any constraint, a nullable self reference and a table
 * outside of the persistence unit referencing one of the truncated tables with
 * a {@code NULL} row.
 * <p>
 * The truncation must empty the mapped tables, leave every constraint exactly
 * as it found it and change nothing in the outside table.
 */
public class SchemaManagerTruncateExternalSchemaTest extends AbstractSchemaManager {

    public static Test suite() {
        return suite(
                "SchemaManagerTruncateExternalSchemaTest",
                new SchemaManagerTruncateExternalSchemaTest("testTruncateExternalSchema")
        );
    }

    public SchemaManagerTruncateExternalSchemaTest() {
    }

    public SchemaManagerTruncateExternalSchemaTest(String name) {
        super(name);
    }

    @Override
    public String getPersistenceUnitName() {
        return "persistence32_truncate_fk";
    }

    @Override
    public void setUp() {
        super.setUp();
        // The schema of this test is created by plain DDL, not by schema generation.
        TruncateSchemaSupport.dropAndCreate(emf);
    }

    @Override
    void dropTables() {
        TruncateSchemaSupport.dropOutsideTable(emf);
        super.dropTables();
    }

    public void testTruncateExternalSchema() {
        // Foreign keys of the schema before the truncation.
        List<String> foreignKeysBeforeTruncate = TruncateSchemaSupport.foreignKeys(emf);
        assertEquals("The schema shall start with its three foreign keys",
                     3, foreignKeysBeforeTruncate.size());

        // The truncation must succeed: the row of the outside table does not
        // reference anything, so it neither blocks nor is affected.
        emf.getSchemaManager().truncate();

        // Every mapped table is emptied, the self referencing one included.
        assertEquals("Parent table shall be empty after truncate()", 0L, TruncateSchemaSupport.count(emf, PARENT));
        assertEquals("Child table shall be empty after truncate()", 0L, TruncateSchemaSupport.count(emf, CHILD));
        assertEquals("Linked table shall be empty after truncate()", 0L, TruncateSchemaSupport.count(emf, LINKED));
        assertEquals("Node table shall be empty after truncate()", 0L, TruncateSchemaSupport.count(emf, NODE));

        // The table outside of the persistence unit kept its rows.
        assertEquals("Outside table shall not be modified by truncate()",
                     1L, TruncateSchemaSupport.count(emf, OUTSIDE));

        // The constraints survived the truncation unchanged: same names, same
        // rules, and no extra constraint added from the mapping defaults. The
        // comparison is a list, so a duplicate on the same columns shows up.
        assertEquals("Foreign key constraints shall not be modified by truncate()",
                     foreignKeysBeforeTruncate,
                     TruncateSchemaSupport.foreignKeys(emf));

        // The mapped relationship without a database constraint did not acquire
        // one: only the three named constraints reference the tables.
        List<String> linkedConstraints = TruncateSchemaSupport.foreignKeys(emf).stream()
                .filter(foreignKey -> foreignKey.contains("| " + LINKED + " |"))
                .toList();
        assertEquals("No constraint shall be added on the linked table", List.of(), linkedConstraints);

        // The constraints are not only present in the metadata, they are still
        // enforced: metadata alone does not show a disabled constraint.
        assertTrue("ON DELETE CASCADE constraint shall still be enforced",
                   TruncateSchemaSupport.statementRejected(emf,
                           "INSERT INTO " + CHILD + " (ID, PARENT_ID) VALUES (99, 99)"));
        assertTrue("Self referencing constraint shall still be enforced",
                   TruncateSchemaSupport.statementRejected(emf,
                           "INSERT INTO " + NODE + " (ID, PARENT_ID) VALUES (98, 999)"));
        assertTrue("Outside table constraint shall still be enforced",
                   TruncateSchemaSupport.statementRejected(emf,
                           "INSERT INTO " + OUTSIDE + " (ID, PARENT_ID) VALUES (99, 99)"));
    }

}
