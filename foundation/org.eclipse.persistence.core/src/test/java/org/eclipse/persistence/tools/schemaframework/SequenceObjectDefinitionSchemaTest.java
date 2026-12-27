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
// Generated with the assistance of Claude Code (Anthropic)
package org.eclipse.persistence.tools.schemaframework;

import java.io.ObjectStreamClass;
import java.util.HashSet;
import java.util.Set;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A sequence object reports its schema, so the schema manager creates and drops it with the
 * database schemas of the tables (eclipse-ee4j/eclipselink#3076).
 */
public class SequenceObjectDefinitionSchemaTest {

    @Test
    public void reportsItsSchema() {
        SequenceObjectDefinition definition = new SequenceObjectDefinition("SEQ");
        definition.setQualifier("S");
        assertEquals("S", definition.getDatabaseSchema());

        Set<String> created = new HashSet<>();
        assertTrue(definition.shouldCreateDatabaseSchema(created));
        created.add("S");
        assertFalse(definition.shouldCreateDatabaseSchema(created), "A schema is created only once");
    }

    @Test
    public void unqualifiedSequenceHasNoSchema() {
        SequenceObjectDefinition definition = new SequenceObjectDefinition("SEQ");
        assertFalse(definition.shouldCreateDatabaseSchema(new HashSet<>()));
        definition.setQualifier(null);
        assertNull(definition.getDatabaseSchema());
        assertFalse(definition.shouldCreateDatabaseSchema(new HashSet<>()));
    }

    // Values computed before #3076. TableDefinition only gained a private method.
    @Test
    public void serialVersionUIDsAreUnchanged() {
        assertEquals(6361633164274572439L, ObjectStreamClass.lookup(SequenceObjectDefinition.class).getSerialVersionUID());
        assertEquals(-8138938812115559759L, ObjectStreamClass.lookup(TableDefinition.class).getSerialVersionUID());
        assertEquals(-2427963604736929282L, ObjectStreamClass.lookup(DatabaseObjectDefinition.class).getSerialVersionUID());
    }
}
