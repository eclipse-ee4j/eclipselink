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

import java.io.StringWriter;
import java.util.List;
import java.util.Set;

import org.eclipse.persistence.internal.sessions.DatabaseSessionImpl;
import org.eclipse.persistence.platform.database.H2Platform;
import org.eclipse.persistence.platform.database.MariaDBPlatform;
import org.eclipse.persistence.platform.database.MySQLPlatform;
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
    void schemaInUnarySequenceName() {
        for (SequenceDefinition counter : List.of(
                define(null, unary("SALES.COUNTER", "")),
                define(unary("OTHER", ""), new DefaultSequence("SALES.COUNTER", 1)))) {
            assertEquals("SALES.COUNTER", counter.buildTableDefinition().getFullName());
            assertEquals("SALES", counter.buildTableDefinition().getDatabaseSchema());
            assertEquals("SALES", counter.getDatabaseSchema());
            assertSequenceTable(counter, true, "COUNTER", "SALES");
            assertSequenceTable(counter, true, "counter", "sales");
            assertSequenceTable(counter, true, "COUNTER", "");
            assertSequenceTable(counter, false, "COUNTER", "OTHER");
            assertSequenceTable(counter, false, "OTHER", "SALES");
            assertSequenceTable(counter, false, "SALES", "");
        }
    }

    @Test
    void schemaInTableSequenceTableName() {
        SequenceDefinition counter = define(null, new TableSequence("COUNTER", 1, "SALES.SEQ"));
        assertSequenceTable(counter, true, "SEQ", "SALES");
        assertSequenceTable(counter, false, "SEQ", "OTHER");
    }

    @Test
    void quotedSequenceObjectUsesTheDelimitersOfThePlatform() {
        MariaDBPlatform mariaDB = new MariaDBPlatform();
        var sequence = new NativeSequence("\"Seq\"", 1, false) {
            String selectSQL() {
                return buildSelectQuery(getName(), 1).getSQLString();
            }
        };
        sequence.setQualifier("\"own\"");
        sequence.onConnect(mariaDB);
        SchemaManager manager = new SchemaManager(new DatabaseSessionImpl(new DatabaseLogin(mariaDB)));

        assertEquals("`own`.`Seq`", manager.buildSequenceDefinition(sequence).getFullName());
        assertEquals("select nextval(`own`.`Seq`)", sequence.selectSQL());
        assertEquals("\"Seq\"", sequence.getName());
    }

    @Test
    void schemaOfName() {
        assertEquals("", SchemaManager.schemaOf("COUNTER"));
        assertEquals("", SchemaManager.schemaOf("\"Sales.Counter\""));
        assertEquals("", SchemaManager.schemaOf("CAT..COUNTER"));
        assertEquals("SALES", SchemaManager.schemaOf("SALES.COUNTER"));
        assertEquals("CAT.SALES", SchemaManager.schemaOf("CAT.SALES.COUNTER"));
        assertEquals("\"My.Sales\"", SchemaManager.schemaOf("\"My.Sales\".\"Counter\""));
    }

    // The qualifier can name just the catalog, and the sequence name the schema.
    @Test
    void schemaOfUnarySequenceWithCatalog() {
        for (SequenceDefinition counter : List.of(
                define(null, unary("SALES.COUNTER", "CAT")),
                define(null, unary("COUNTER", "CAT.SALES")),
                define(null, unary("CAT.SALES.COUNTER", "")),
                define(unary("OTHER", "CAT"), new DefaultSequence("SALES.COUNTER", 1)))) {
            assertEquals("CAT.SALES.COUNTER", counter.buildTableDefinition().getFullName());
            assertEquals("CAT.SALES", counter.getDatabaseSchema());
            assertEquals("CAT.SALES", counter.buildTableDefinition().getDatabaseSchema());
        }
        assertEquals("", define(null, unary(".COUNTER", "CAT")).getDatabaseSchema());
    }

    // The catalog can be given on one side only, and is then the connection's.
    @Test
    void catalogOnOneSide() {
        for (SequenceDefinition counter : List.of(
                define(null, unary("COUNTER", "SALES")), define(null, unary("SALES.COUNTER", "")),
                define(null, unary("COUNTER", "CAT.SALES")), define(null, unary("SALES.COUNTER", "CAT")),
                define(null, unary("CAT..COUNTER", "")))) {
            assertSequenceTable(counter, true, "COUNTER", "SALES");
            assertSequenceTable(counter, true, "COUNTER", "CAT.SALES");
            assertSequenceTable(counter, false, "OTHER", "CAT.SALES");
        }
        assertSequenceTable(define(null, unary("COUNTER", "CAT.SALES")), false, "COUNTER", "OTHER.SALES");
        assertSequenceTable(define(null, unary("COUNTER", "CAT.SALES")), false, "COUNTER", "CAT.OTHER");
    }

    @Test
    void delimitedSequenceNames() {
        SequenceDefinition quoted = define(null, unary("\"Sales\".\"Counter\"", ""));
        assertSequenceTable(quoted, true, "\"Counter\"", "\"Sales\"");
        assertSequenceTable(quoted, false, "\"Counter\"", "\"Other\"");
        // SQL can use other delimiters than the platform writes
        assertSequenceTable(define(null, unary("[Sales].`Counter`", "")), true, "\"Counter\"", "\"Sales\"");
        // A dot inside a delimited name does not separate
        SequenceDefinition separate = define(null, unary("\"Invoice.Ids\"", "\"Sales\""));
        assertSequenceTable(separate, true, "\"Invoice.Ids\"", "\"Sales\"");
        assertSequenceTable(separate, true, "\"Sales\".\"Invoice.Ids\"", "");
        assertSequenceTable(separate, false, "\"Other\".\"Invoice.Ids\"", "");
        SequenceDefinition dotted = define(null, unary("\"Sales.Counter\"", ""));
        assertSequenceTable(dotted, true, "\"Sales.Counter\"", "");
        assertSequenceTable(dotted, false, "Counter", "Sales");
        // A table sequence splits this name at the dot, and the SQL joins it again
        assertSequenceTable(define(null, new TableSequence("COUNTER", 1, "\"Sales.Seq\"")), true, "\"Sales.Seq\"", "");
    }

    // MySQL has no sequence objects, so a native sequence that must not use IDENTITY can use the sequence table.
    @Test
    void nativeSequenceDelegatingToTable() {
        MySQLPlatform mySQL = new MySQLPlatform();
        mySQL.setDefaultNativeSequenceToTable(true);
        mySQL.setTableQualifier("A");
        NativeSequence sequence = new NativeSequence("COUNTER", 1, false);
        mySQL.setDefaultSequence(sequence);
        sequence.onConnect(mySQL);
        DefaultSequence reference = new DefaultSequence("OTHER", 1);
        reference.onConnect(mySQL);
        for (Sequence used : List.of(sequence, reference)) {
            SequenceDefinition delegate = schemaManager.buildDelegateSequenceDefinition(used);
            assertSequenceTable(delegate, true, "SEQUENCE", "A");
            assertSequenceTable(delegate, false, "SEQUENCE", "B");
        }
        assertNull(schemaManager.buildDelegateSequenceDefinition(unary("COUNTER", "")));
    }

    private void assertSequenceTable(SequenceDefinition sequence, boolean expected, String table, String schema) {
        assertEquals(expected, schemaManager.mayBeSequenceTable(mapped(table, schema), Set.of(sequence)),
                schema + " " + table);
    }

    // Without a schema of its own the sequence uses the default table qualifier of the login.
    @Test
    void unarySequenceInDefaultQualifier() {
        platform.setTableQualifier("A");
        assertUnary(define(null, unary("COUNTER", "")), "COUNTER", "A");
        assertUnary(define(unary("OTHER", ""), new DefaultSequence("COUNTER", 1)), "COUNTER", "A");
        assertUnary(define(null, unary("COUNTER", "B")), "COUNTER", "B");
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
        String fullName = schema.isEmpty() ? table : schema + "." + table;
        assertEquals("INSERT INTO " + fullName + "(CNT) values (0)", insert(definition));
        assertEquals("DELETE FROM " + fullName, delete(definition));
    }

    private void assertTable(SequenceDefinition definition, String table, String schema) {
        TableSequenceDefinition sequenceTable = assertInstanceOf(TableSequenceDefinition.class, definition);
        assertEquals("COUNTER", sequenceTable.getName());
        assertEquals(table, sequenceTable.getSequenceTableName());
        assertEquals(schema, sequenceTable.getSequenceTableQualifier());
        // The table that is created, dropped and probed
        assertEquals(schema.isEmpty() ? table : schema + "." + table, definition.buildTableDefinition().getFullName());
        assertEquals(schema, definition.buildTableDefinition().getDatabaseSchema());

        Set<SequenceDefinition> sequences = Set.of(definition);
        assertTrue(schemaManager.mayBeSequenceTable(mapped(table, schema), sequences));
        assertTrue(schemaManager.mayBeSequenceTable(mapped(table.toLowerCase(), schema), sequences));
        assertFalse(schemaManager.mayBeSequenceTable(mapped("OTHER", schema), sequences));
        // Without a schema on either side the name alone decides
        assertEquals(schema.isEmpty(), schemaManager.mayBeSequenceTable(mapped(table, "Z"), sequences));
    }

    @SuppressWarnings("removal")
    private static String insert(SequenceDefinition definition) {
        return definition.buildCreationWriter(null, new StringWriter()).toString();
    }

    @SuppressWarnings("removal")
    private static String delete(SequenceDefinition definition) {
        return definition.buildDeletionWriter(null, new StringWriter()).toString();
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
