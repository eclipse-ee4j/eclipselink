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

import java.util.Set;

import org.eclipse.persistence.internal.sessions.DatabaseSessionImpl;
import org.eclipse.persistence.platform.database.H2Platform;
import org.eclipse.persistence.sequencing.DefaultSequence;
import org.eclipse.persistence.sequencing.NativeSequence;
import org.eclipse.persistence.sequencing.Sequence;
import org.eclipse.persistence.sequencing.TableSequence;
import org.eclipse.persistence.sequencing.UUIDSequence;
import org.eclipse.persistence.sequencing.UnaryTableSequence;
import org.eclipse.persistence.sessions.DatabaseLogin;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link SchemaManager#buildSequenceDefinition} must name the table that the sequence really uses, for every type of
 * sequence, registered by name or used through the default sequence. {@code truncate()} keeps the counters of the
 * tables named there. (eclipse-ee4j/eclipselink#3103)
 */
public class SequenceDefinitionTableTest {

    private final H2Platform platform = new H2Platform();
    private final SchemaManager schemaManager = new SchemaManager(new DatabaseSessionImpl(new DatabaseLogin(platform)));

    @Test
    void namedUnarySequence() {
        assertUnary(define(null, unary("COUNTER", "")), "COUNTER", "");
        assertUnary(define(new TableSequence("OTHER", 1, "SEQ"), unary("COUNTER", "A")), "COUNTER", "A");
        assertUnary(define(new NativeSequence("OTHER"), unary("COUNTER", "A")), "COUNTER", "A");
    }

    @Test
    void namedUnarySequenceBesideUnaryDefault() {
        assertUnary(define(unary("OTHER", "B"), unary("COUNTER", "A")), "COUNTER", "A");
    }

    // The sequence reads and writes the table with its own name, in the schema of the default sequence.
    @Test
    void referenceToUnaryDefault() {
        assertUnary(define(unary("OTHER", "A"), new DefaultSequence("COUNTER", 1)), "COUNTER", "A");
    }

    @Test
    void tableSequences() {
        TableSequence table = new TableSequence("COUNTER", 1, "SEQ");
        table.setQualifier("A");
        assertTable(define(null, table), "SEQ", "A");
        assertTable(define(unary("OTHER", "B"), table), "SEQ", "A");

        TableSequence defaultTable = new TableSequence("OTHER", 1, "SEQ");
        defaultTable.setQualifier("A");
        assertTable(define(defaultTable, new DefaultSequence("COUNTER", 1)), "SEQ", "A");
    }

    @Test
    void sequencesWithoutTable() {
        assertInstanceOf(SequenceObjectDefinition.class, define(null, new NativeSequence("COUNTER", 1, false)));
        assertInstanceOf(SequenceObjectDefinition.class,
                define(new NativeSequence("OTHER", 1, false), new DefaultSequence("COUNTER", 1)));
        assertNull(define(null, new UUIDSequence("COUNTER")));
    }

    private void assertUnary(SequenceDefinition definition, String table, String schema) {
        assertInstanceOf(UnaryTableSequenceDefinition.class, definition);
        assertEquals("CNT", ((TableSequenceDefinition) definition).getSequenceCounterFieldName());
        assertTable(definition, table, schema);
    }

    private void assertTable(SequenceDefinition definition, String table, String schema) {
        TableSequenceDefinition sequenceTable = assertInstanceOf(TableSequenceDefinition.class, definition);
        assertEquals("COUNTER", sequenceTable.getName());
        assertEquals(table, sequenceTable.getSequenceTableName());
        assertEquals(schema, sequenceTable.getSequenceTableQualifier());

        Set<SequenceDefinition> sequences = Set.of(definition);
        assertTrue(schemaManager.mayBeSequenceTable(mapped(table, schema), sequences));
        assertTrue(schemaManager.mayBeSequenceTable(mapped(table.toLowerCase(), schema), sequences));
        assertFalse(schemaManager.mayBeSequenceTable(mapped("OTHER", schema), sequences));
        // Without a schema on either side the name alone decides
        assertEquals(schema.isEmpty(), schemaManager.mayBeSequenceTable(mapped(table, "Z"), sequences));
    }

    private SequenceDefinition define(Sequence defaultSequence, Sequence sequence) {
        if (defaultSequence != null) {
            platform.setDefaultSequence(defaultSequence);
            defaultSequence.onConnect(platform);
        }
        sequence.onConnect(platform);
        try {
            return schemaManager.buildSequenceDefinition(sequence);
        } finally {
            sequence.onDisconnect(platform);
            if (defaultSequence != null) {
                defaultSequence.onDisconnect(platform);
            }
        }
    }

    private static UnaryTableSequence unary(String name, String schema) {
        UnaryTableSequence sequence = new UnaryTableSequence(name, 1, "CNT");
        sequence.setQualifier(schema);
        return sequence;
    }

    private static TableDefinition mapped(String name, String schema) {
        TableDefinition table = new TableDefinition();
        table.setName(name);
        table.setQualifier(schema);
        return table;
    }
}
