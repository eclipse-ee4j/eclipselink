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
package org.eclipse.persistence.platform.database;

import org.eclipse.persistence.internal.databaseaccess.DatabasePlatform;
import org.eclipse.persistence.tools.schemaframework.IndexDefinition;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * CREATE INDEX syntax per platform, with the type and the indexing method of Persistence 4.0.
 */
public class CreateIndexDdlTest {

    @Test
    public void plainIndex() {
        assertEquals("CREATE INDEX S.I ON T (A, B)", sql(new DatabasePlatform(), false, null, null));
        assertEquals("CREATE UNIQUE INDEX S.I ON T (A, B)", sql(new DatabasePlatform(), true, "", " "));
    }

    // The method for a plain index is the one that custom platforms override.
    @Test
    public void plainIndexOfCustomPlatform() {
        assertEquals("CREATE INDEX T.I KEY (A, B)", sql(new SymfowarePlatform(), false, null, null));
    }

    @Test
    public void type() {
        assertEquals("CREATE BITMAP INDEX S.I ON T (A, B)", sql(new OraclePlatform(), false, "BITMAP", null));
        assertEquals("CREATE UNIQUE CLUSTERED INDEX S.I ON T (A, B)", sql(new SQLServerPlatform(), true, " CLUSTERED ", null));
        assertEquals("CREATE unique clustered INDEX S.I ON T (A, B)", sql(new SQLServerPlatform(), true, "unique clustered", null));
    }

    @Test
    public void using() {
        assertEquals("CREATE INDEX S.I ON T USING GIN (A, B)", sql(new PostgreSQLPlatform(), false, null, "GIN"));
        assertEquals("CREATE UNIQUE INDEX S.I ON T (A, B) USING BTREE", sql(new MySQLPlatform(), true, null, "BTREE"));
        assertEquals("CREATE INDEX S.I ON T (A, B) USING HASH", sql(new MariaDBPlatform(), false, null, "HASH"));
        assertEquals("CREATE INDEX S.I ON T (A, B) USING btree", sql(new InformixPlatform(), false, null, "btree"));
    }

    private static String sql(DatabasePlatform platform, boolean unique, String type, String using) {
        IndexDefinition index = new IndexDefinition("I");
        index.setQualifier("S");
        index.setTargetTable("T");
        index.addField("A");
        index.addField("B");
        index.setIsUnique(unique);
        index.setType(type);
        index.setUsing(using);
        return platform.buildCreateIndex(index);
    }
}
