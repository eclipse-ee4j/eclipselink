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

package org.eclipse.persistence.platform.database;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.StringWriter;
import java.sql.Types;
import java.time.OffsetDateTime;
import java.time.OffsetTime;
import java.util.UUID;
import java.util.stream.Stream;

import org.eclipse.persistence.internal.helper.DatabaseField;
import org.eclipse.persistence.tools.schemaframework.FieldDefinition;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class PostgreSQLPlatformTest {

    static Stream<PostgreSQLPlatform> platforms() {
        return Stream.of(new PostgreSQLPlatform(), new PostgreSQL10Platform());
    }

    @ParameterizedTest
    @MethodSource("platforms")
    void offsetTypesKeepTheZone(PostgreSQLPlatform platform) throws IOException {
        FieldDefinition.DatabaseType offsetDateTime = platform.getDatabaseType(OffsetDateTime.class);
        assertEquals("TIMESTAMP", offsetDateTime.name());
        assertEquals("WITH TIME ZONE", offsetDateTime.suffix());
        assertEquals("TIMESTAMP WITH TIME ZONE", printedType(platform, OffsetDateTime.class, 0));
        assertEquals("TIMESTAMP(5) WITH TIME ZONE", printedType(platform, OffsetDateTime.class, 5));

        FieldDefinition.DatabaseType offsetTime = platform.getDatabaseType(OffsetTime.class);
        assertEquals("TIME", offsetTime.name());
        assertEquals("WITH TIME ZONE", offsetTime.suffix());
        assertEquals("TIME WITH TIME ZONE", printedType(platform, OffsetTime.class, 0));
        assertEquals("TIME(4) WITH TIME ZONE", printedType(platform, OffsetTime.class, 4));
    }

    private static String printedType(PostgreSQLPlatform platform, Class<?> type, int size) throws IOException {
        StringWriter writer = new StringWriter();
        platform.printFieldTypeSize(writer, new FieldDefinition("COL", type, size), platform.getDatabaseType(type), false);
        return writer.toString();
    }

    @ParameterizedTest
    @MethodSource("platforms")
    void nullUuidUsesOtherJdbcType(PostgreSQLPlatform platform) {
        DatabaseField field = new DatabaseField("OPTIONAL_UUID");
        field.setType(UUID.class);

        // PostgreSQL rejects a VARCHAR-typed null for a native UUID column (issue #2717).
        assertEquals(Types.OTHER, platform.getJDBCTypeForSetNull(field));
    }

    @ParameterizedTest
    @MethodSource("platforms")
    void nullUuidPreservesExplicitJdbcType(PostgreSQLPlatform platform) {
        DatabaseField field = new DatabaseField("OPTIONAL_UUID");
        field.setType(UUID.class);
        field.setSqlType(Types.VARCHAR);

        assertEquals(Types.VARCHAR, platform.getJDBCTypeForSetNull(field));

        field.setSqlType(Types.BINARY);
        assertEquals(Types.BINARY, platform.getJDBCTypeForSetNull(field));
    }

    @ParameterizedTest
    @MethodSource("platforms")
    void otherNullTypesKeepDefaultMapping(PostgreSQLPlatform platform) {
        DatabaseField field = new DatabaseField("VALUE");

        assertEquals(Types.VARCHAR, platform.getJDBCTypeForSetNull(null));
        assertEquals(Types.VARCHAR, platform.getJDBCTypeForSetNull(field));

        field.setType(String.class);
        assertEquals(Types.VARCHAR, platform.getJDBCTypeForSetNull(field));

        field.setType(Integer.class);
        assertEquals(Types.INTEGER, platform.getJDBCTypeForSetNull(field));
    }

    @ParameterizedTest
    @MethodSource("platforms")
    void generatedKeyColumnIsNamedAsInTheDatabase(PostgreSQLPlatform platform) {
        assertTrue(platform.supportsReturnGeneratedKeys());
        assertEquals("id", platform.getGeneratedKeyColumnName(new DatabaseField("COFFEE.ID"), null));
        // only A to Z are lowered
        assertEquals("\u00dcber_id", platform.getGeneratedKeyColumnName(new DatabaseField("COFFEE.\u00dcBER_ID"), null));
        // a descriptor built in code can keep the double quotes in the name; they keep the case
        assertEquals("My_Id", platform.getGeneratedKeyColumnName(new DatabaseField("\"My_Id\""), null));
        assertEquals("My_Id", platform.getGeneratedKeyColumnName(new DatabaseField("COFFEE.\"My_Id\""), null));
        assertEquals("My\"Id", platform.getGeneratedKeyColumnName(new DatabaseField("\"My\"\"Id\""), null));
        // too short to be in quotes
        assertEquals("\"\"", platform.getGeneratedKeyColumnName(new DatabaseField("\"\""), null));

        DatabaseField delimited = new DatabaseField("Id");
        delimited.setUseDelimiters(true);
        assertEquals("Id", platform.getGeneratedKeyColumnName(delimited, null));
        delimited.setName("Id\"\"No");
        assertEquals("Id\"No", platform.getGeneratedKeyColumnName(delimited, null));
    }
}
