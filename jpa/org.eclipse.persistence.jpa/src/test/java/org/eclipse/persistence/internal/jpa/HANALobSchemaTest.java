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
package org.eclipse.persistence.internal.jpa;

import java.io.StringWriter;
import java.sql.Clob;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.regex.Pattern;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Lob;
import jakarta.persistence.Persistence;
import jakarta.persistence.PersistenceUnitTransactionType;
import jakarta.persistence.Table;
import org.eclipse.persistence.config.PersistenceUnitProperties;
import org.eclipse.persistence.config.TargetDatabase;
import org.eclipse.persistence.internal.jpa.deployment.SEPersistenceUnitInfo;
import org.eclipse.persistence.jpa.PersistenceProvider;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Character LOBs are NCLOB columns on HANA, while ordinary character arrays keep their length and can be indexed
 * (eclipse-ee4j/eclipselink#1081).
 */
class HANALobSchemaTest {

    @Test
    void characterLobs() {
        String schema = createSchema();
        assertColumn(schema, "LOB_STRING NCLOB");
        assertColumn(schema, "LOB_CHARS NCLOB");
        assertColumn(schema, "LOB_CHARACTERS NCLOB");
        assertColumn(schema, "LOB_CLOB NCLOB");
    }

    @Test
    void ordinaryArrays() {
        String schema = createSchema();
        assertColumn(schema, "PLAIN_CHARS NVARCHAR(32)");
        assertColumn(schema, "PLAIN_CHARACTERS NVARCHAR(16)");
        assertColumn(schema, "DEFAULT_CHARS NVARCHAR(255)");
        assertTrue(schema.contains("CREATE INDEX IX_PLAIN ON HANA_LOB (PLAIN_CHARS)"), schema);
    }

    private static void assertColumn(String schema, String column) {
        assertTrue(schema.matches("(?s).*[ (]" + Pattern.quote(column) + "[ ,)].*"), schema);
    }

    /** The schema is only written to a script, so no database is needed. */
    private static String createSchema() {
        String name = "hana-lob-schema";
        SEPersistenceUnitInfo info = new SEPersistenceUnitInfo();
        info.setPersistenceUnitName(name);
        info.setPersistenceProviderClassName(PersistenceProvider.class.getName());
        info.setTransactionType(PersistenceUnitTransactionType.RESOURCE_LOCAL);
        info.setClassLoader(LobEntity.class.getClassLoader());
        info.setNewTempClassLoader(LobEntity.class.getClassLoader());
        info.setPersistenceUnitRootUrl(LobEntity.class.getProtectionDomain().getCodeSource().getLocation());
        info.setManagedClassNames(List.of(LobEntity.class.getName()));
        info.setExcludeUnlistedClasses(true);
        info.setProperties(new Properties());
        StringWriter script = new StringWriter();
        Map<String, Object> properties = new HashMap<>();
        properties.put(PersistenceUnitProperties.ECLIPSELINK_SE_PUINFO, info);
        properties.put(PersistenceUnitProperties.WEAVING, "false");
        properties.put(PersistenceUnitProperties.TARGET_DATABASE, TargetDatabase.HANA);
        properties.put(PersistenceUnitProperties.SCHEMA_DATABASE_PRODUCT_NAME, "HDB");
        properties.put(PersistenceUnitProperties.SCHEMA_GENERATION_SCRIPTS_ACTION, PersistenceUnitProperties.SCHEMA_GENERATION_CREATE_ACTION);
        properties.put(PersistenceUnitProperties.SCHEMA_GENERATION_SCRIPTS_CREATE_TARGET, script);
        Persistence.generateSchema(name, properties);
        return script.toString();
    }

    @Entity
    @Table(name = "HANA_LOB", indexes = @Index(name = "IX_PLAIN", columnList = "PLAIN_CHARS"))
    static class LobEntity {
        @Id
        private int id;
        @Lob
        @Column(name = "LOB_STRING")
        private String lobString;
        @Lob
        @Column(name = "LOB_CHARS")
        private char[] lobChars;
        @Lob
        @Column(name = "LOB_CHARACTERS")
        private Character[] lobCharacters;
        @Lob
        @Column(name = "LOB_CLOB")
        private Clob lobClob;
        @Column(name = "PLAIN_CHARS", length = 32)
        private char[] plainChars;
        @Column(name = "PLAIN_CHARACTERS", length = 16)
        private Character[] plainCharacters;
        @Column(name = "DEFAULT_CHARS")
        private char[] defaultChars;
    }
}
