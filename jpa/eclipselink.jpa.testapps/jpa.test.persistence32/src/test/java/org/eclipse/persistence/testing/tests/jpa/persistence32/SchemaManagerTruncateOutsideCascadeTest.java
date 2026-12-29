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
import junit.framework.Test;

import static org.eclipse.persistence.testing.tests.jpa.persistence32.TruncateSchemaSupport.OUTSIDE;
import static org.eclipse.persistence.testing.tests.jpa.persistence32.TruncateSchemaSupport.PARENT;

/**
 * Test {@link jakarta.persistence.SchemaManager#truncate()} against a table
 * outside of the persistence unit, in the same schema as the mapped tables,
 * whose foreign key to a truncated table is {@code ON DELETE CASCADE} and
 * holds a row referencing it. Emptying the referenced table with
 * {@code DELETE FROM} would silently delete that outside row, so
 * {@code truncate()} must reject the request before changing anything and
 * leave the referenced rows, the outside rows and the constraints intact.
 */
public class SchemaManagerTruncateOutsideCascadeTest extends AbstractSchemaManager {

    public static Test suite() {
        var suite = suite(
                "SchemaManagerTruncateOutsideCascadeTest",
                new SchemaManagerTruncateOutsideCascadeTest("testTruncateRejectedByOutsideCascade"));
        suite.addTest(new SchemaManagerTruncateOutsideCascadeTest("testLiteralBracketsInOutsideTableName"));
        return suite;
    }

    public SchemaManagerTruncateOutsideCascadeTest() {
    }

    public SchemaManagerTruncateOutsideCascadeTest(String name) {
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

    public void testLiteralBracketsInOutsideTableName() {
        var platform = emf.getDatabaseSession().getPlatform();
        String outside = platform.getStartDelimiter() + "[" + TruncateSchemaSupport.CHILD + "]" + platform.getEndDelimiter();
        var fixture = new TruncateSchemaSupport.Fixture();
        try {
            fixture.createTable(emf, outside, " (ID INTEGER PRIMARY KEY, PARENT_ID INTEGER,"
                    + " FOREIGN KEY (PARENT_ID) REFERENCES " + PARENT + " (ID) ON DELETE CASCADE)");
            TruncateSchemaSupport.execute(emf, "INSERT INTO " + outside + " (ID, PARENT_ID) VALUES (1, 1)");
            assertOutsideCascadeRejected(outside);
        } finally {
            fixture.close(emf);
        }
    }

    public void testTruncateRejectedByOutsideCascade() {
        TruncateSchemaSupport.createOutsideCascadeReference(emf);
        assertOutsideCascadeRejected(OUTSIDE);
    }

    private void assertOutsideCascadeRejected(String outside) {
        long parentBefore = TruncateSchemaSupport.count(emf, PARENT);
        long outsideBefore = TruncateSchemaSupport.count(emf, outside);
        List<String> foreignKeysBeforeTruncate = TruncateSchemaSupport.foreignKeys(emf);
        assertTrue("Parent table shall start populated", parentBefore > 0);
        assertEquals("Outside table shall start with its referencing row", 1L, outsideBefore);

        // The outside table references the parent table with ON DELETE CASCADE,
        // so no statement sequence can empty the parent without deleting the
        // outside row: the failure shall be reported before any change.
        try {
            emf.getSchemaManager().truncate();
            fail("truncate() shall reject an outside ON DELETE CASCADE reference");
        } catch (PersistenceException expected) {
            // The only acceptable outcome.
        }

        assertEquals("Parent rows shall survive the rejected truncate()",
                     parentBefore, TruncateSchemaSupport.count(emf, PARENT));
        assertEquals("Outside rows shall survive the rejected truncate()",
                     outsideBefore, TruncateSchemaSupport.count(emf, outside));
        assertEquals("Foreign key constraints shall not be modified by the rejected truncate()",
                     foreignKeysBeforeTruncate,
                     TruncateSchemaSupport.foreignKeys(emf));
    }

}
