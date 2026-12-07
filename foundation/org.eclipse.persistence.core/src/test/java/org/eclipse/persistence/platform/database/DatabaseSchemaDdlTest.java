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

import java.io.ObjectStreamClass;

import org.eclipse.persistence.internal.databaseaccess.DatabasePlatform;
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

    // Values computed for these classes before #3076; serialized logins carry the platform.
    @Test
    public void serialVersionUIDsAreUnchanged() {
        assertUid(-4227325558365429520L, DB2Platform.class);
        assertUid(6168204648645906704L, DerbyPlatform.class);
        assertUid(-155739356739806936L, MySQLPlatform.class);
        assertUid(-7242108468625165848L, MariaDBPlatform.class);
        assertUid(8702990126597142635L, PostgreSQLPlatform.class);
        assertUid(-2935483687958482934L, H2Platform.class);
    }

    private static void assertUid(long expected, Class<?> platform) {
        assertEquals(expected, ObjectStreamClass.lookup(platform).getSerialVersionUID(), platform.getName());
    }
}
