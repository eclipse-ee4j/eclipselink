/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation. All rights reserved.
 * Copyright (c) 2023, 2025 Oracle and/or its affiliates. All rights reserved.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License v. 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0,
 * or the Eclipse Distribution License v. 1.0 which is available at
 * http://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: EPL-2.0 OR BSD-3-Clause
 */
package org.eclipse.persistence.testing.tests.jpa.persistence32;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import jakarta.persistence.SchemaManager;
import junit.framework.Test;

import static org.eclipse.persistence.testing.tests.jpa.persistence32.AbstractPokemonSuite.TEAMS;
import static org.eclipse.persistence.testing.tests.jpa.persistence32.AbstractPokemonSuite.TRAINERS;
import static org.eclipse.persistence.testing.tests.jpa.persistence32.AbstractPokemonSuite.TYPES;

/**
 * Verify jakarta.persistence 3.2 API changes in {@link SchemaManager}.
 * Test {@link SchemaManager#truncate()} method on database with already existing schema and data.
 */
public class SchemaManagerTruncateOnExistingTest extends AbstractSchemaManager {

    // Tables of the persistence unit under test, as the database names them.
    private static final String TRAINER_TABLE = "PERSISTENCE32_TRAINER";
    private static final String TEAM_TABLE = "PERSISTENCE32_TEAM";

    public static Test suite() {
        return suite(
                "SchemaManagerTruncateOnExistingTest",
                new SchemaManagerTruncateOnExistingTest("testTruncateOnExistingSchema")
        );
    }
    public SchemaManagerTruncateOnExistingTest() {
    }

    public SchemaManagerTruncateOnExistingTest(String name) {
        super(name);
    }

    // Test SchemaManager truncate method
    public void testTruncateOnExistingSchema() {
        // Tables are always dropped in setUp() method
        // Make sure that tables exist and contain data
        createTables();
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
        // Foreign key constraints of the schema before the truncation
        List<String> foreignKeysBeforeTruncate = foreignKeys();
        // The constraint of the Trainer table, referenced by the enforcement
        // check below: its name and referenced column are taken from the
        // database, the mapping defaults are not assumed.
        String trainerForeignKey = foreignKeysBeforeTruncate.stream()
                .filter(foreignKey -> {
                    String upper = foreignKey.toUpperCase(java.util.Locale.ROOT);
                    return upper.startsWith(TRAINER_TABLE + " |") && upper.contains(" -> " + TEAM_TABLE);
                })
                .findFirst()
                .orElse(null);
        assertNotNull("The Trainer table shall declare the foreign key to the Team table", trainerForeignKey);
        // Truncate the schema
        SchemaManager schemaManager = emf.getSchemaManager();
        schemaManager.truncate();
        // Verify that tables still exist but are empty
        // Team is referenced by a foreign key from Trainer, so truncating it requires
        // the foreign key enforcement to be handled by the database on the
        // databases that reject truncating a referenced table
        assertEquals("Team table shall be empty after truncate()", 0L, count("Team"));
        assertEquals("Trainer table shall be empty after truncate()", 0L, count("Trainer"));
        assertEquals("Type table shall be empty after truncate()", 0L, count("Type"));
        // Verify that the schema was left as it was found: the constraint
        // including its name and its rules survived the truncation, and no
        // constraint was added or duplicated.
        assertEquals("Foreign key constraints shall not be modified by truncate()",
                     foreignKeysBeforeTruncate,
                     foreignKeys());
        // The constraint is not only present in the metadata, it is still
        // enforced: a disabled constraint reports the same metadata as an
        // enforced one, so the enforcement is proven with a rejected insert.
        String referencingColumn = trainerForeignKey.split("\\|")[2].trim().split("\\s")[0].split("\\.")[1];
        execute("INSERT INTO PERSISTENCE32_TEAM (ID, NAME) VALUES (1, 'Kanto')");
        try {
            execute("INSERT INTO " + TRAINER_TABLE + " (ID, NAME, " + referencingColumn + ") VALUES (1001, 'Gary', 1)");
        } catch (RuntimeException ex) {
            fail("Insert of a Trainer referencing an existing Team shall be accepted: " + ex.getMessage());
        }
        assertTrue("Insert of a Trainer referencing a missing Team shall be rejected",
                   statementRejected("INSERT INTO " + TRAINER_TABLE + " (ID, NAME, " + referencingColumn + ") VALUES (1002, 'Blue', 8888)"));
    }

    // Count of the entity instances stored in the database
    private long count(String entityName) {
        return emf.callInTransaction(
                em -> em.createQuery(String.format("SELECT count(e) FROM %s e", entityName), Long.class)
                        .getSingleResult());
    }

    private void execute(String sql) {
        emf.runInTransaction(em -> em.createNativeQuery(sql).executeUpdate());
    }

    private boolean statementRejected(String sql) {
        try {
            execute(sql);
            return false;
        } catch (RuntimeException expected) {
            return true;
        }
    }

    // Foreign key constraints of the tables of the persistence unit under test
    // as reported by the database: table, constraint name, columns, delete and
    // update rules and deferrability. A List instead of a Set keeps duplicate
    // constraints on the same columns visible, and the name and the rules catch
    // a constraint replaced from the mapping defaults with another name or
    // another delete rule.
    private List<String> foreignKeys() {
        return emf.callInTransaction(em -> {
            Connection connection = em.unwrap(Connection.class);
            assertNotNull("Could not access the database connection", connection);
            try {
                DatabaseMetaData metaData = connection.getMetaData();
                String catalog = connection.getCatalog();
                List<String> foreignKeys = new ArrayList<>();
                for (String table : tables(metaData, catalog)) {
                    try (ResultSet keys = metaData.getImportedKeys(catalog, null, table)) {
                        while (keys.next()) {
                            foreignKeys.add(String.format("%s | %s | %s.%s -> %s.%s | delete=%s update=%s deferrability=%s",
                                    keys.getString("FKTABLE_NAME"),
                                    keys.getString("FK_NAME"),
                                    keys.getString("FKTABLE_NAME"), keys.getString("FKCOLUMN_NAME"),
                                    keys.getString("PKTABLE_NAME"), keys.getString("PKCOLUMN_NAME"),
                                    deleteRuleName(keys.getShort("DELETE_RULE")),
                                    deleteRuleName(keys.getShort("UPDATE_RULE")),
                                    deferrabilityName(keys.getShort("DEFERRABILITY"))));
                        }
                    }
                }
                Collections.sort(foreignKeys);
                return foreignKeys;
            } catch (SQLException e) {
                throw new RuntimeException("Could not read the foreign key constraints", e);
            }
        });
    }

    // Names of the tables of the persistence unit under test. Names are read from the database
    // metadata to match the identifier case used by the database.
    private static List<String> tables(DatabaseMetaData metaData, String catalog) throws SQLException {
        List<String> tables = new ArrayList<>();
        try (ResultSet result = metaData.getTables(catalog, null, "%", new String[] {"TABLE"})) {
            while (result.next()) {
                String table = result.getString("TABLE_NAME");
                if (table != null && table.toUpperCase(java.util.Locale.ROOT).startsWith("PERSISTENCE32_")) {
                    tables.add(table);
                }
            }
        }
        Collections.sort(tables);
        return tables;
    }

    private static String deleteRuleName(short rule) {
        switch (rule) {
            case DatabaseMetaData.importedKeyCascade: return "CASCADE";
            case DatabaseMetaData.importedKeySetNull: return "SET NULL";
            case DatabaseMetaData.importedKeySetDefault: return "SET DEFAULT";
            case DatabaseMetaData.importedKeyRestrict: return "RESTRICT";
            case DatabaseMetaData.importedKeyNoAction: return "NO ACTION";
            default: return "UNKNOWN(" + rule + ")";
        }
    }

    private static String deferrabilityName(short deferrability) {
        switch (deferrability) {
            case DatabaseMetaData.importedKeyNotDeferrable: return "NOT DEFERRABLE";
            case DatabaseMetaData.importedKeyInitiallyDeferred: return "INITIALLY DEFERRED";
            case DatabaseMetaData.importedKeyInitiallyImmediate: return "INITIALLY IMMEDIATE";
            default: return "UNKNOWN(" + deferrability + ")";
        }
    }

}
