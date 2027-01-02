/*
 * Copyright (c) 2027 Contributors to the Eclipse Foundation. All rights reserved.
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

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

/**
 * The type of a table and the type and the indexing method of an index are part of the comparison of two mappings.
 */
class TableTypeMetadataTest {

    @Test
    void tableType() {
        assertEquals(table("CACHED"), table("CACHED"));
        assertNotEquals(table("CACHED"), table("MEMORY"));
        assertNotEquals(table("CACHED"), table(null));
    }

    @Test
    void indexTypeAndMethod() {
        assertEquals(index("HASH", "BTREE"), index("HASH", "BTREE"));
        assertNotEquals(index("HASH", "BTREE"), index("BITMAP", "BTREE"));
        assertNotEquals(index("HASH", "BTREE"), index("HASH", "GIN"));
        assertNotEquals(index("HASH", "BTREE"), index("HASH", null));
    }

    private static TableMetadata table(String type) {
        TableMetadata table = new TableMetadata();
        table.setType(type);
        return table;
    }

    private static IndexMetadata index(String type, String using) {
        IndexMetadata index = new IndexMetadata();
        index.setType(type);
        index.setUsing(using);
        return index;
    }
}
