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

// Contributors:
//     12/01/2026: Doug Clarke
//       - #3076: SchemaManager create(false) and drop(false)
package org.eclipse.persistence.internal.jpa;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.eclipse.persistence.internal.sessions.DatabaseSessionImpl;
import org.eclipse.persistence.sessions.DatabaseLogin;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

/**
 * {@link jakarta.persistence.SchemaManager#create(boolean)} and
 * {@link jakarta.persistence.SchemaManager#drop(boolean)} must always create or drop
 * the persistence unit's tables. The flag only controls database schemas
 * (eclipse-ee4j/eclipselink#3076).
 */
class SchemaManagerCreateDropTest {

    @Test
    void createWithoutSchemasCreatesTables() {
        RecordingSchemaManagerImpl impl = new RecordingSchemaManagerImpl();
        impl.create(false);
        Assertions.assertEquals(List.of("create schemas=false"), impl.calls);
    }

    @Test
    void createWithSchemasCreatesTablesAndSchemas() {
        RecordingSchemaManagerImpl impl = new RecordingSchemaManagerImpl();
        impl.create(true);
        Assertions.assertEquals(List.of("create schemas=true"), impl.calls);
    }

    @Test
    void dropWithoutSchemasDropsTables() {
        RecordingSchemaManagerImpl impl = new RecordingSchemaManagerImpl();
        impl.drop(false);
        Assertions.assertEquals(List.of("drop schemas=false"), impl.calls);
    }

    @Test
    void dropWithSchemasDropsTablesAndSchemas() {
        RecordingSchemaManagerImpl impl = new RecordingSchemaManagerImpl();
        impl.drop(true);
        Assertions.assertEquals(List.of("drop schemas=true"), impl.calls);
    }

    @Test
    void eachCallUsesNewManager() {
        RecordingSchemaManagerImpl impl = new RecordingSchemaManagerImpl();
        impl.drop(true);
        impl.drop(false);
        impl.create(false);
        Assertions.assertEquals(List.of("drop schemas=true", "drop schemas=false", "create schemas=false"), impl.calls);
        Assertions.assertEquals(3, impl.managers.size());
        Assertions.assertNotSame(impl.managers.get(0), impl.managers.get(1));
    }

    private static class RecordingSchemaManagerImpl extends SchemaManagerImpl {
        final List<String> calls = new ArrayList<>();
        final List<org.eclipse.persistence.tools.schemaframework.SchemaManager> managers = new ArrayList<>();

        private final DatabaseSessionImpl testSession;

        RecordingSchemaManagerImpl() {
            this(new DatabaseSessionImpl(new DatabaseLogin()));
        }

        private RecordingSchemaManagerImpl(DatabaseSessionImpl session) {
            super(session, Map.of());
            this.testSession = session;
        }

        @Override
        org.eclipse.persistence.tools.schemaframework.SchemaManager newSchemaManager(boolean databaseSchemas) {
            org.eclipse.persistence.tools.schemaframework.SchemaManager manager =
                    new org.eclipse.persistence.tools.schemaframework.SchemaManager(testSession) {
                        private boolean schemas;

                        @Override
                        public void setCreateDatabaseSchemas(boolean createDatabaseSchemas) {
                            schemas = createDatabaseSchemas;
                        }

                        @Override
                        public void createDefaultTables(boolean generateFKConstraints) {
                            calls.add("create schemas=" + schemas);
                        }

                        @Override
                        public void dropDefaultTables() {
                            calls.add("drop schemas=" + schemas);
                        }
                    };
            manager.setCreateDatabaseSchemas(databaseSchemas);
            managers.add(manager);
            return manager;
        }
    }
}
