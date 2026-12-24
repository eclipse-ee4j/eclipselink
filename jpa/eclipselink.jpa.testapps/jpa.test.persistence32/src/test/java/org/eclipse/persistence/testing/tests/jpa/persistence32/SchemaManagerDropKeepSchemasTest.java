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

import jakarta.persistence.PersistenceException;
import jakarta.persistence.SchemaManager;
import junit.framework.Test;
import org.eclipse.persistence.logging.SessionLog;

import static org.eclipse.persistence.testing.tests.jpa.persistence32.AbstractPokemonSuite.TEAMS;
import static org.eclipse.persistence.testing.tests.jpa.persistence32.AbstractPokemonSuite.TRAINERS;
import static org.eclipse.persistence.testing.tests.jpa.persistence32.AbstractPokemonSuite.TYPES;

/**
 * Verify jakarta.persistence 3.2 API changes in {@link SchemaManager}.
 * Test {@link SchemaManager#drop(boolean)} method with {@code dropSchemas} set to {@code false}:
 * tables must be dropped while their schemas are left in place (eclipse-ee4j/eclipselink#3076).
 */
public class SchemaManagerDropKeepSchemasTest extends AbstractSchemaManager {

    public static Test suite() {
        return suite(
                "SchemaManagerDropKeepSchemasTest",
                new SchemaManagerDropKeepSchemasTest("testDropKeepSchemas")
        );
    }
    public SchemaManagerDropKeepSchemasTest() {
    }

    public SchemaManagerDropKeepSchemasTest(String name) {
        super(name);
    }

    // Test SchemaManager drop method without schema removal
    public void testDropKeepSchemas() {
        // Make sure that tables exist before being dropped
        createTables();
        // ...and persist call works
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
        // Drop the schema
        SchemaManager schemaManager = emf.getSchemaManager();
        schemaManager.drop(false);
        // Turn off logging to suppress expected SQL errors warnings
        int logLevel = emf.getDatabaseSession().getSessionLog().getLevel();
        emf.getDatabaseSession().getSessionLog().setLevel(SessionLog.OFF);
        // Verify that reading each entity throws an exception because of missing tables.
        // A query is used rather than persisting the same entities again: those would fail
        // with duplicate keys even if the tables had not been dropped.
        for (String entity : new String[] {"Team", "Trainer", "Type"}) {
            try {
                emf.runInTransaction(em -> em.createQuery("SELECT COUNT(e) FROM " + entity + " e").getSingleResult());
                fail("Querying " + entity + " after drop(false) shall throw an exception because its table was dropped.");
            } catch (PersistenceException pe) {
                // Silently ignore PersistenceException
            }
        }
        emf.getDatabaseSession().getSessionLog().setLevel(logLevel);
    }

}
