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

import java.io.IOException;
import java.io.StringWriter;

import org.eclipse.persistence.internal.databaseaccess.DatabasePlatform;
import org.eclipse.persistence.internal.helper.DatabaseTable;
import org.eclipse.persistence.platform.database.DerbyPlatform;
import org.eclipse.persistence.platform.database.H2Platform;
import org.eclipse.persistence.platform.database.MySQLPlatform;
import org.eclipse.persistence.platform.database.OraclePlatform;
import org.eclipse.persistence.platform.database.PostgreSQLPlatform;
import org.eclipse.persistence.platform.database.SQLServerPlatform;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link DatabasePlatform#writeTruncateTable} names the table the way it is created, dropped and probed
 * ({@link TableDefinition#getFullName()}), so TRUNCATE never resolves to a same-named table in the
 * connection's default schema. (eclipse-ee4j/eclipselink#3103)
 */
public class TruncateTableNameTest {

    private static final DatabasePlatform[] PLATFORMS = {
            new DatabasePlatform(), new H2Platform(), new PostgreSQLPlatform(), new DerbyPlatform(),
            new MySQLPlatform(), new OraclePlatform(), new SQLServerPlatform()};

    @Test
    void unqualifiedTable() throws IOException {
        for (DatabasePlatform platform : PLATFORMS) {
            assertEquals("TRUNCATE TABLE T", truncate(platform, definition(platform, "T", "", false)), name(platform));
        }
    }

    @Test
    void schemaQualifiedTable() throws IOException {
        for (DatabasePlatform platform : PLATFORMS) {
            assertEquals("TRUNCATE TABLE A.T", truncate(platform, definition(platform, "T", "A", false)), name(platform));
        }
    }

    @Test
    void delimitedSchemaAndTable() throws IOException {
        for (DatabasePlatform platform : PLATFORMS) {
            String start = platform.getStartDelimiter();
            String end = platform.getEndDelimiter();
            assertEquals("TRUNCATE TABLE " + start + "Mixed" + end + "." + start + "Tab" + end,
                    truncate(platform, definition(platform, "Tab", "Mixed", true)), name(platform));
        }
    }

    @Test
    void definitionWithoutDatabaseTable() throws IOException {
        // A definition built by hand (no mapped DatabaseTable) is truncated by its own name and qualifier.
        TableDefinition table = new TableDefinition();
        table.setName("T");
        table.setQualifier("A");
        assertEquals("TRUNCATE TABLE A.T", truncate(new DatabasePlatform(), table));
    }

    @Test
    void sequenceTableIsRecognized() {
        DatabasePlatform platform = new DatabasePlatform();
        // Same schema, or both without one, delimited or not
        assertTrue(TableCreator.isSequenceTable(definition(platform, "SEQ", "", false), "SEQ"));
        assertTrue(TableCreator.isSequenceTable(definition(platform, "SEQ", "", true), "SEQ"));
        assertTrue(TableCreator.isSequenceTable(definition(platform, "SEQ", "A", false), "A.SEQ"));
        assertTrue(TableCreator.isSequenceTable(definition(platform, "SEQ", "A", true), "A.SEQ"));
        // Without a schema the sequence table may be in A, if A is the connection's default schema
        assertTrue(TableCreator.isSequenceTable(definition(platform, "SEQ", "A", false), "SEQ"));
    }

    @Test
    void otherTableIsNotTakenForSequenceTable() {
        DatabasePlatform platform = new DatabasePlatform();
        assertFalse(TableCreator.isSequenceTable(definition(platform, "SEQ", "B", false), "A.SEQ"));
        assertFalse(TableCreator.isSequenceTable(definition(platform, "SEQ", "B", true), "A.SEQ"));
        assertFalse(TableCreator.isSequenceTable(definition(platform, "SEQ", "", false), "A.SEQ"));
        assertFalse(TableCreator.isSequenceTable(definition(platform, "T", "A", false), "A.SEQ"));
        // No table sequence is used
        assertFalse(TableCreator.isSequenceTable(definition(platform, "SEQ", "A", false), null));
    }

    // Built the way DefaultTableGenerator builds a definition from a mapped table.
    private static TableDefinition definition(DatabasePlatform platform, String name, String schema, boolean delimited) {
        DatabaseTable databaseTable = new DatabaseTable(name, schema);
        databaseTable.setUseDelimiters(delimited);
        TableDefinition table = new TableDefinition();
        table.setTable(databaseTable);
        table.setName(databaseTable.getNameDelimited(platform));
        table.setQualifier(databaseTable.getTableQualifierDelimited(platform));
        return table;
    }

    private static String truncate(DatabasePlatform platform, TableDefinition table) throws IOException {
        StringWriter writer = new StringWriter();
        platform.writeTruncateTable(writer, null, table);
        return writer.toString();
    }

    private static String name(DatabasePlatform platform) {
        return platform.getClass().getSimpleName();
    }
}
