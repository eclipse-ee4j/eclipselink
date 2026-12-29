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

import jakarta.persistence.PersistenceException;
import jakarta.persistence.SchemaManager;
import junit.framework.Test;

import static org.eclipse.persistence.testing.tests.jpa.persistence32.TruncateSchemaSupport.OUTSIDE;
import static org.eclipse.persistence.testing.tests.jpa.persistence32.TruncateSchemaSupport.PARENT;

/**
 * Test {@link SchemaManager#truncate()} against a table of the schema which is
 * referenced, with data, from a table outside of the persistence unit. No
 * strategy truncates such a table safely: the referenced rows must survive and
 * the failure must be reported instead of being swallowed, so the call throws
 * and leaves the referenced rows behind.
 */
public class SchemaManagerTruncateOutsideReferenceTest extends AbstractSchemaManager {

    public static Test suite() {
        return suite(
                "SchemaManagerTruncateOutsideReferenceTest",
                new SchemaManagerTruncateOutsideReferenceTest("testTruncateRejectedByOutsideReference")
        );
    }

    public SchemaManagerTruncateOutsideReferenceTest() {
    }

    public SchemaManagerTruncateOutsideReferenceTest(String name) {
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
        // The row of the outside table now references the parent table.
        TruncateSchemaSupport.execute(emf,
                "INSERT INTO " + OUTSIDE + " (ID, PARENT_ID) VALUES (2, 1)");
    }

    @Override
    void dropTables() {
        TruncateSchemaSupport.dropOutsideTable(emf);
        super.dropTables();
    }

    public void testTruncateRejectedByOutsideReference() {
        List<String> foreignKeysBeforeTruncate = TruncateSchemaSupport.foreignKeys(emf);

        // The outside table references the parent table with a row, so the
        // parent rows cannot be removed: the failure shall be reported.
        try {
            emf.getSchemaManager().truncate();
            fail("truncate() shall report that a table it empties is referenced from outside");
        } catch (PersistenceException expected) {
            // The only acceptable outcome.
        }

        // Whatever the platform strategy attempted, the referenced rows and the
        // rows of the outside table are intact and no constraint was changed.
        assertTrue("Parent table shall still hold its rows after a rejected truncate()",
                   TruncateSchemaSupport.count(emf, PARENT) > 0);
        assertEquals("Outside table shall not be modified by the rejected truncate()",
                     2L, TruncateSchemaSupport.count(emf, OUTSIDE));
        assertEquals("Foreign key constraints shall not be modified by the rejected truncate()",
                     foreignKeysBeforeTruncate,
                     TruncateSchemaSupport.foreignKeys(emf));
    }

}
