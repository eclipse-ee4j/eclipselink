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
package org.eclipse.persistence.testing.tests.jpa.persistence32;

import jakarta.persistence.SchemaManager;
import junit.framework.Test;

import static org.eclipse.persistence.testing.tests.jpa.persistence32.AbstractPokemonSuite.TEAMS;
import static org.eclipse.persistence.testing.tests.jpa.persistence32.AbstractPokemonSuite.TRAINERS;
import static org.eclipse.persistence.testing.tests.jpa.persistence32.AbstractPokemonSuite.TYPES;

/**
 * Verify jakarta.persistence 3.2 API changes in {@link SchemaManager}.
 * Test {@link SchemaManager#create(boolean)} method with {@code createSchemas} set to {@code false}:
 * tables must be created in schemas that already exist (eclipse-ee4j/eclipselink#3076).
 */
public class SchemaManagerCreateExistingSchemasTest extends AbstractSchemaManager {

    public static Test suite() {
        return suite(
                "SchemaManagerCreateExistingSchemasTest",
                new SchemaManagerCreateExistingSchemasTest("testCreateInExistingSchemas")
        );
    }
    public SchemaManagerCreateExistingSchemasTest() {
    }

    public SchemaManagerCreateExistingSchemasTest(String name) {
        super(name);
    }

    // Test SchemaManager create method without schema creation
    public void testCreateInExistingSchemas() {
        // Tables are always dropped in setUp() method
        // Create the schema
        SchemaManager schemaManager = emf.getSchemaManager();
        schemaManager.create(false);
        // Try to store data into the schema
        emf.runInTransaction(em -> {
            for (int i = 1; i < TEAMS.length; i++) {
                em.persist(TEAMS[i]);
            }
            for (int i = 1; i < TRAINERS.length; i++) {
                em.persist(TRAINERS[i]);
            }
            for (int i = 1; i < TYPES.length; i++) {
                em.persist(TYPES[i]);
            }
        });
    }



}
