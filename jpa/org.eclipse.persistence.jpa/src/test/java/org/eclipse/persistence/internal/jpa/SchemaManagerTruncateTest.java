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
// Generated with the assistance of Claude Code (Anthropic)
package org.eclipse.persistence.internal.jpa;

import jakarta.persistence.PersistenceException;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.eclipse.persistence.internal.sessions.DatabaseSessionImpl;
import org.eclipse.persistence.sessions.DatabaseLogin;
import org.eclipse.persistence.sessions.broker.SessionBroker;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import static org.eclipse.persistence.config.PersistenceUnitProperties.SCHEMA_GENERATION_SQL_LOAD_SCRIPT_SOURCE;

/**
 * {@link jakarta.persistence.SchemaManager#truncate()} must import data from the
 * SQL load script after the tables have been truncated (eclipse-ee4j/eclipselink#2816).
 */
class SchemaManagerTruncateTest {

    @Test
    void truncateImportsLoadScript() {
        RecordingSession session = new RecordingSession();
        new SchemaManagerImpl(session, Map.of(SCHEMA_GENERATION_SQL_LOAD_SCRIPT_SOURCE,
                new StringReader("first statement\nsecond statement"))).truncate();
        Assertions.assertEquals(List.of("first statement", "second statement"), session.sql);
    }

    @Test
    void readerLoadScriptReimportedAfterStartupImport() {
        RecordingSession session = new RecordingSession();
        StringReader reader = new StringReader("first statement\nsecond statement");
        // Startup schema generation imports the script first and closes the Reader.
        EntityManagerSetupImpl.executeSourceScript(reader, session, getClass().getClassLoader());
        Assertions.assertEquals(List.of("first statement", "second statement"), session.sql);

        SchemaManagerImpl schemaManager = new SchemaManagerImpl(session, Map.of(SCHEMA_GENERATION_SQL_LOAD_SCRIPT_SOURCE, reader));
        schemaManager.truncate();
        Assertions.assertEquals(List.of("first statement", "second statement",
                "first statement", "second statement"), session.sql);
        schemaManager.truncate();
        Assertions.assertEquals(List.of("first statement", "second statement",
                "first statement", "second statement",
                "first statement", "second statement"), session.sql);
    }

    @Test
    void readerLoadScriptReimportedOnRepeatedTruncate() {
        RecordingSession session = new RecordingSession();
        SchemaManagerImpl schemaManager = new SchemaManagerImpl(session, Map.of(SCHEMA_GENERATION_SQL_LOAD_SCRIPT_SOURCE,
                new StringReader("only statement")));
        schemaManager.truncate();
        schemaManager.truncate();
        Assertions.assertEquals(List.of("only statement", "only statement"), session.sql);
    }

    @Test
    void truncateWithoutLoadScriptRunsNoScriptSql() {
        String old = System.getProperty(SCHEMA_GENERATION_SQL_LOAD_SCRIPT_SOURCE);
        try {
            System.clearProperty(SCHEMA_GENERATION_SQL_LOAD_SCRIPT_SOURCE);
            RecordingSession session = new RecordingSession();
            new SchemaManagerImpl(session, Map.of()).truncate();
            Assertions.assertTrue(session.sql.isEmpty());
        } finally {
            if (old != null) {
                System.setProperty(SCHEMA_GENERATION_SQL_LOAD_SCRIPT_SOURCE, old);
            }
        }
    }

    @Test
    void truncateLoadScriptFailureIsPersistenceException() {
        Assertions.assertThrows(PersistenceException.class, () -> new SchemaManagerImpl(new RecordingSession(),
                Map.of(SCHEMA_GENERATION_SQL_LOAD_SCRIPT_SOURCE, 17)).truncate());
    }

    @Test
    void compositeBrokerTruncateSkipsLoadScript() {
        StringReader reader = new StringReader("must not run") {
            @Override
            public int read() {
                Assertions.fail("Composite truncate must not read the load script");
                return -1;
            }
        };
        SessionBroker broker = new SessionBroker() {
            @Override
            public void executeNonSelectingSQL(String sql) {
                Assertions.fail("Composite truncate must not run load script SQL");
            }
        };
        Assertions.assertDoesNotThrow(() -> new SchemaManagerImpl(broker,
                Map.of(SCHEMA_GENERATION_SQL_LOAD_SCRIPT_SOURCE, reader)).truncate());
    }

    private static class RecordingSession extends DatabaseSessionImpl {
        final List<String> sql = new ArrayList<>();

        RecordingSession() {
            super(new DatabaseLogin());
        }

        @Override
        public void executeNonSelectingSQL(String statement) {
            sql.add(statement);
        }
    }
}
