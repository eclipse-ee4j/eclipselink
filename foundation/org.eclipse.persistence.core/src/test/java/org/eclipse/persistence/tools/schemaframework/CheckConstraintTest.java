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
package org.eclipse.persistence.tools.schemaframework;

import java.io.StringWriter;

import org.eclipse.persistence.internal.helper.DatabaseTable;
import org.eclipse.persistence.internal.sessions.DatabaseSessionImpl;
import org.eclipse.persistence.platform.database.DBasePlatform;
import org.eclipse.persistence.platform.database.DatabasePlatform;
import org.eclipse.persistence.platform.database.H2Platform;
import org.eclipse.persistence.platform.database.InformixPlatform;
import org.eclipse.persistence.platform.database.MySQLPlatform;
import org.eclipse.persistence.platform.database.PervasivePlatform;
import org.eclipse.persistence.platform.database.TimesTenPlatform;
import org.eclipse.persistence.sessions.DatabaseLogin;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CheckConstraintTest {

    @Test
    void optionsFollowTheConstraint() {
        assertEquals("CONSTRAINT C1 CHECK (A > 0) NOT ENFORCED", write(constraint("C1", "NOT ENFORCED"), new H2Platform()));
        assertEquals("CHECK (A > 0) CONSTRAINT C1 DISABLED", write(constraint("C1", "DISABLED"), new InformixPlatform()));
    }

    @Test
    void constraintWithoutName() {
        assertEquals("CHECK (A > 0)", write(constraint("", null), new H2Platform()));
    }

    @Test
    void constraintsOfTheTableAndItsFields() {
        String ddl = createTable(table(), new H2Platform());
        assertTrue(ddl.endsWith(", CONSTRAINT C1 CHECK (A > 0), CONSTRAINT C2 CHECK (A > 0))"), ddl);
    }

    @Test
    void constraintForAnExistingTable() {
        TableDefinition table = table();
        CheckConstraint constraint = table.getCheckConstraints().get(0);
        assertEquals("ALTER TABLE T ADD CONSTRAINT C1 CHECK (A > 0)", table.buildAddCheckConstraint(session(new H2Platform()), constraint).strip());
        assertEquals("ALTER TABLE T ADD CONSTRAINT CHECK (A > 0) CONSTRAINT C1",
                table.buildAddCheckConstraint(session(new InformixPlatform()), constraint).strip());
    }

    @Test
    void databaseTableKeepsConstraintsWithTheSameName() {
        DatabaseTable table = new DatabaseTable("T");
        table.addCheckConstraint(constraint("C1", null));
        table.addCheckConstraint(constraint("C1", null));
        assertEquals(2, table.getCheckConstraints().size());
    }

    @Test
    void declaredNameHasTheDelimitersOfThePlatform() {
        assertEquals("`My Check`", FrameworkHelper.useDelimitersOf(new MySQLPlatform(), "\"My Check\""));
        assertEquals("C1", FrameworkHelper.useDelimitersOf(new MySQLPlatform(), "C1"));
    }

    @Test
    void platformsWithoutCheckConstraints() {
        for (DatabasePlatform platform : new DatabasePlatform[] {new TimesTenPlatform(), new DBasePlatform(), new PervasivePlatform()}) {
            String ddl = createTable(table(), platform);
            assertFalse(ddl.contains("CHECK"), ddl);
        }
    }

    @Test
    void cloneHasItsOwnConstraints() {
        TableDefinition table = table();
        TableDefinition clone = (TableDefinition) table.clone();
        clone.addCheckConstraint(constraint("C3", null));
        clone.getFields().get(0).addCheckConstraint(constraint("C4", null));
        assertEquals(1, table.getCheckConstraints().size());
        assertEquals(1, table.getFields().get(0).getCheckConstraints().size());
    }

    private static TableDefinition table() {
        TableDefinition table = new TableDefinition("T");
        table.addField("A", Integer.class);
        table.addCheckConstraint(constraint("C1", null));
        table.getFields().get(0).addCheckConstraint(constraint("C2", null));
        return table;
    }

    private static CheckConstraint constraint(String name, String options) {
        CheckConstraint constraint = new CheckConstraint(name, "A > 0");
        constraint.setOptions(options);
        return constraint;
    }

    private static String write(CheckConstraint constraint, DatabasePlatform platform) {
        StringWriter writer = new StringWriter();
        constraint.appendDBString(writer, session(platform));
        return writer.toString().strip();
    }

    private static String createTable(TableDefinition table, DatabasePlatform platform) {
        return table.buildCreationWriter(session(platform), new StringWriter()).toString().strip();
    }

    private static DatabaseSessionImpl session(DatabasePlatform platform) {
        return new DatabaseSessionImpl(new DatabaseLogin(platform));
    }
}
