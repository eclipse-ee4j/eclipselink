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

import jakarta.persistence.PersistenceException;
import junit.framework.Test;

import static org.eclipse.persistence.testing.tests.jpa.persistence32.TruncateSchemaSupport.PARENT;

/**
 * An unmapped child table that shares the mapped child's simple name, but lives
 * in another schema, must be treated as an outside reference: {@code truncate()}
 * rejects the request and leaves both the parent and the namesake child intact.
 */
public class SchemaManagerTruncateNamesakeOutsideTest extends AbstractSchemaManager {

    private boolean namesakeCreated;

    public static Test suite() {
        return suite(
                "SchemaManagerTruncateNamesakeOutsideTest",
                new SchemaManagerTruncateNamesakeOutsideTest("testTruncateRejectedByNamesakeOutsideChild")
        );
    }

    public SchemaManagerTruncateNamesakeOutsideTest() {
    }

    public SchemaManagerTruncateNamesakeOutsideTest(String name) {
        super(name);
    }

    @Override
    public String getPersistenceUnitName() {
        return "persistence32_truncate_fk";
    }

    private final TruncateSchemaSupport.Fixture fixture = new TruncateSchemaSupport.Fixture();

    @Override
    public void tearDown() {
        try {
            fixture.close(emf);
        } finally {
            super.tearDown();
        }
    }

    @Override
    public void setUp() {
        super.setUp();
        TruncateSchemaSupport.dropAndCreate(emf);
        namesakeCreated = TruncateSchemaSupport.createNamesakeOutsideChild(emf, fixture);
    }

    @Override
    void dropTables() {
        TruncateSchemaSupport.dropOutsideTable(emf);
        super.dropTables();
    }

    public void testTruncateRejectedByNamesakeOutsideChild() {
        assertTrue("CREATE SCHEMA for the namesake outside child must work on this database",
                   namesakeCreated);
        long parentBefore = TruncateSchemaSupport.count(emf, PARENT);
        long namesakeBefore = TruncateSchemaSupport.countNamesakeOutsideChild(emf);
        assertTrue("Parent shall start populated", parentBefore > 0);
        assertEquals("Namesake outside child shall start with one row", 1L, namesakeBefore);

        try {
            emf.getSchemaManager().truncate();
            fail("truncate() shall reject an outside CASCADE namesake child");
        } catch (PersistenceException expected) {
            // Expected: outside ON DELETE CASCADE cannot be applied safely.
        }

        assertEquals("Parent rows shall survive the rejected truncate()",
                     parentBefore, TruncateSchemaSupport.count(emf, PARENT));
        assertEquals("Namesake outside child shall survive the rejected truncate()",
                     namesakeBefore, TruncateSchemaSupport.countNamesakeOutsideChild(emf));
    }
}
