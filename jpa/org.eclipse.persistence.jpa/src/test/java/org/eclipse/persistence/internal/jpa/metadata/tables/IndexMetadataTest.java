/*
 * Copyright (c) 2026 Oracle and/or its affiliates. All rights reserved.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License v. 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0,
 * or the Eclipse Distribution License v. 1.0 which is available at
 * http://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: EPL-2.0 OR BSD-3-Clause
 */
package org.eclipse.persistence.internal.jpa.metadata.tables;

import java.io.StringWriter;

import org.eclipse.persistence.internal.helper.DatabaseTable;
import org.eclipse.persistence.internal.jpa.metadata.MetadataDescriptor;
import org.eclipse.persistence.internal.jpa.metadata.MetadataLogger;
import org.eclipse.persistence.internal.jpa.metadata.accessors.objects.MetadataAsmFactory;
import org.eclipse.persistence.internal.sessions.DatabaseSessionImpl;
import org.eclipse.persistence.platform.database.H2Platform;
import org.eclipse.persistence.platform.database.PostgreSQLPlatform;
import org.eclipse.persistence.sessions.DatabaseLogin;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

@SuppressWarnings("removal")
class IndexMetadataTest {

    @Test
    void indexDdlUsesDelimitedSchemaAndTable() {
        assertIndexDdl("\"Mixed\".\"Item\"", "CREATE INDEX \"Mixed\".IDX_ITEM ON \"Mixed\".\"Item\" (VALUE_ID)",
                "DROP INDEX \"Mixed\".IDX_ITEM");
    }

    @Test
    void indexDdlUsesUnquotedIdentifiersWhenTheyAreNotDelimited() {
        assertIndexDdl("Mixed.Item", "CREATE INDEX Mixed.IDX_ITEM ON Mixed.Item (VALUE_ID)",
                "DROP INDEX Mixed.IDX_ITEM");
    }

    @Test
    void explicitIndexSchemaUsesPlatformDelimiters() {
        TableMetadata table = new TableMetadata();
        table.setFullyQualifiedTableName("\"Mixed\".Item");
        IndexMetadata index = new IndexMetadata();
        index.setName("IDX_ITEM");
        index.setColumnList("VALUE_ID");
        index.process(table.getDatabaseTable());
        var definition = table.getDatabaseTable().getIndexes().getFirst();
        definition.setQualifier("\"IndexSchema\"");

        var platform = new H2Platform();
        platform.setStartDelimiter("[");
        platform.setEndDelimiter("]");
        var session = new DatabaseSessionImpl(new DatabaseLogin(platform));
        assertEquals("CREATE INDEX [IndexSchema].IDX_ITEM ON [Mixed].[Item] (VALUE_ID)",
                definition.buildCreationWriter(session, new StringWriter()).toString());
        assertEquals("DROP INDEX [IndexSchema].IDX_ITEM",
                definition.buildDeletionWriter(session, new StringWriter()).toString());
    }

    @Test
    void eclipseLinkIndexWithNoExplicitQualifierOnPostgreSQL() {
        var session = new DatabaseSessionImpl(new DatabaseLogin(new PostgreSQLPlatform()));
        var factory = new MetadataAsmFactory(new MetadataLogger(session), getClass().getClassLoader());
        var descriptor = new MetadataDescriptor(factory.getMetadataClass(getClass().getName()));
        var table = new DatabaseTable("inventory.item");
        descriptor.setPrimaryTable(table);
        var index = new IndexMetadata();
        index.setName("idx_item");
        index.process(descriptor, "val");

        var definition = table.getIndexes().getFirst();
        assertEquals("CREATE INDEX idx_item ON inventory.item (val)",
                definition.buildCreationWriter(session, new StringWriter()).toString());
        assertEquals("DROP INDEX inventory.idx_item",
                definition.buildDeletionWriter(session, new StringWriter()).toString());
    }

    private void assertIndexDdl(String qualifiedTableName, String expectedCreate, String expectedDrop) {
        TableMetadata table = new TableMetadata();
        table.setFullyQualifiedTableName(qualifiedTableName);
        IndexMetadata index = new IndexMetadata();
        index.setName("IDX_ITEM");
        index.setColumnList("VALUE_ID");
        table.getIndexes().add(index);
        table.processIndexes();

        var definition = table.getDatabaseTable().getIndexes().getFirst();
        var session = new DatabaseSessionImpl(new DatabaseLogin(new H2Platform()));
        assertEquals(expectedCreate, definition.buildCreationWriter(session, new StringWriter()).toString());
        assertEquals(expectedDrop, definition.buildDeletionWriter(session, new StringWriter()).toString());
    }
}
