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
package org.eclipse.persistence.platform.database;

import java.io.IOException;
import java.io.ObjectStreamClass;
import java.io.StringWriter;

import org.eclipse.persistence.internal.databaseaccess.DatabasePlatform;
import org.eclipse.persistence.tools.schemaframework.TableDefinition;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * CREATE/DROP SCHEMA syntax per platform, and the serialVersionUID of the platforms whose members
 * changed for it, which must keep the values released before (eclipse-ee4j/eclipselink#3076).
 */
public class DatabaseSchemaDdlTest {

    @Test
    public void createSchemaSyntax() {
        assertEquals("CREATE SCHEMA S", new DatabasePlatform().getCreateDatabaseSchemaString("S"));
        assertEquals("CREATE SCHEMA S", new DB2Platform().getCreateDatabaseSchemaString("S"));
        assertEquals("CREATE SCHEMA S", new DerbyPlatform().getCreateDatabaseSchemaString("S"));
        assertEquals("CREATE SCHEMA IF NOT EXISTS S", new PostgreSQLPlatform().getCreateDatabaseSchemaString("S"));
        assertEquals("CREATE SCHEMA IF NOT EXISTS S", new H2Platform().getCreateDatabaseSchemaString("S"));
        assertEquals("CREATE SCHEMA IF NOT EXISTS S", new MySQLPlatform().getCreateDatabaseSchemaString("S"));
        assertEquals("CREATE SCHEMA IF NOT EXISTS S", new MariaDBPlatform().getCreateDatabaseSchemaString("S"));
    }

    @Test
    public void dropSchemaSyntax() {
        assertEquals("DROP SCHEMA S", new DatabasePlatform().getDropDatabaseSchemaString("S"));
        assertEquals("DROP SCHEMA S RESTRICT", new DB2Platform().getDropDatabaseSchemaString("S"));
        assertEquals("DROP SCHEMA S RESTRICT", new DerbyPlatform().getDropDatabaseSchemaString("S"));
        assertEquals("DROP SCHEMA S RESTRICT", new H2Platform().getDropDatabaseSchemaString("S"));
        assertEquals("DROP SCHEMA IF EXISTS S", new MySQLPlatform().getDropDatabaseSchemaString("S"));
        assertEquals("DROP SCHEMA IF EXISTS S", new MariaDBPlatform().getDropDatabaseSchemaString("S"));
    }

    @Test
    public void truncateTableSyntax() throws IOException {
        assertEquals("TRUNCATE TABLE T", truncate(new DatabasePlatform()));
        assertEquals("TRUNCATE TABLE T IMMEDIATE", truncate(new DB2Platform()));
        assertEquals("TRUNCATE TABLE T", truncate(new DerbyPlatform()));
    }

    private static String truncate(DatabasePlatform platform) throws IOException {
        TableDefinition table = new TableDefinition();
        table.setName("T");
        StringWriter writer = new StringWriter();
        platform.writeTruncateTable(writer, null, table);
        return writer.toString();
    }

    // Values of these classes in 5.0.2; serialized logins carry the platform.
    @Test
    public void serialVersionUIDsAreUnchanged() {
        assertUid(6426258817332684938L, DB2Platform.class);
        assertUid(1172253490549540445L, DerbyPlatform.class);
        assertUid(-6342859585357178418L, MySQLPlatform.class);
        assertUid(8917773860908116381L, MariaDBPlatform.class);
        assertUid(-6657450400019087400L, PostgreSQLPlatform.class);
        assertUid(-2935483687958482934L, H2Platform.class);
    }

    private static void assertUid(long expected, Class<?> platform) {
        assertEquals(expected, ObjectStreamClass.lookup(platform).getSerialVersionUID(), platform.getName());
    }
}
