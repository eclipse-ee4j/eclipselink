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

// Contributors:
//     12/08/2026: Renat Safiullin
//       - 2759: Schema created by plain DDL and metadata snapshots for truncate() tests
package org.eclipse.persistence.testing.tests.jpa.persistence32;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import org.eclipse.persistence.jpa.JpaEntityManagerFactory;

/**
 * Schema of {@link org.eclipse.persistence.testing.models.jpa.persistence32.TruncateSchemaModel}
 * created with plain DDL: constraint names assigned outside of EclipseLink,
 * {@code ON DELETE CASCADE} the mappings do not declare, a mapped relationship
 * without any database constraint, a nullable self reference and a referencing
 * table which is not mapped at all. Shared by the truncate tests running
 * against that schema.
 */
final class TruncateSchemaSupport {

    // The tables of the schema in deletion order: referencing tables first.
    static final String CHILD = "PERSISTENCE32_T_CHILD";
    static final String OUTSIDE = "PERSISTENCE32_T_OUTSIDE";
    static final String LINKED = "PERSISTENCE32_T_LINKED";
    static final String NODE = "PERSISTENCE32_T_NODE";
    static final String PARENT = "PERSISTENCE32_T_PARENT";

    private static final String[] STATEMENTS = {
        "DROP TABLE IF EXISTS " + CHILD,
        "DROP TABLE IF EXISTS " + OUTSIDE,
        "DROP TABLE IF EXISTS " + LINKED,
        "DROP TABLE IF EXISTS " + NODE,
        "DROP TABLE IF EXISTS " + PARENT,
        "CREATE TABLE " + PARENT + " (ID INTEGER NOT NULL, NAME VARCHAR(50), PRIMARY KEY (ID))",
        "CREATE TABLE " + NODE + " (ID INTEGER NOT NULL, PARENT_ID INTEGER, PRIMARY KEY (ID),"
                + " CONSTRAINT FK_T_NODE_PARENT FOREIGN KEY (PARENT_ID) REFERENCES " + NODE + " (ID))",
        "CREATE TABLE " + LINKED + " (ID INTEGER NOT NULL, OTHER_ID INTEGER, PRIMARY KEY (ID))",
        // The name and the delete rule are both different from what EclipseLink
        // would generate for the mapping of TruncateChild.
        "CREATE TABLE " + CHILD + " (ID INTEGER NOT NULL, PARENT_ID INTEGER, PRIMARY KEY (ID),"
                + " CONSTRAINT FK_T_CHILD_PARENT FOREIGN KEY (PARENT_ID) REFERENCES " + PARENT + " (ID) ON DELETE CASCADE)",
        // References the parent from outside of the persistence unit.
        "CREATE TABLE " + OUTSIDE + " (ID INTEGER NOT NULL, PARENT_ID INTEGER, PRIMARY KEY (ID),"
                + " CONSTRAINT FK_T_OUTSIDE_PARENT FOREIGN KEY (PARENT_ID) REFERENCES " + PARENT + " (ID))",
        "INSERT INTO " + PARENT + " (ID, NAME) VALUES (1, 'Parent 1')",
        "INSERT INTO " + CHILD + " (ID, PARENT_ID) VALUES (1, 1)",
        "INSERT INTO " + LINKED + " (ID, OTHER_ID) VALUES (1, 1)",
        "INSERT INTO " + NODE + " (ID, PARENT_ID) VALUES (1, NULL)",
        "INSERT INTO " + NODE + " (ID, PARENT_ID) VALUES (2, 1)",
        // The outside table holds a row which does not reference anything, so
        // the truncation of the mapped tables is allowed while the rows of the
        // outside table must survive it.
        "INSERT INTO " + OUTSIDE + " (ID, PARENT_ID) VALUES (1, NULL)",
    };

    private TruncateSchemaSupport() {
    }

    /**
     * (Re)creates the schema and its data, dropping whatever is left behind.
     * The databases which have no {@code DROP TABLE IF EXISTS} report the
     * missing tables on the drops, what the schema being created first allows.
     */
    static void dropAndCreate(JpaEntityManagerFactory emf) {
        // Drop the optional namesake-outside schema first: it references PARENT
        // and would block the plain DROP TABLE PARENT of the shared fixture.
        statementRejected(emf, "DROP TABLE IF EXISTS EL_T_NS." + CHILD);
        statementRejected(emf, "DROP SCHEMA IF EXISTS EL_T_NS CASCADE");
        statementRejected(emf, "DROP SCHEMA IF EXISTS EL_T_NS");
        for (String statement : STATEMENTS) {
            if (statement.startsWith("DROP TABLE")) {
                // Try once and never re-execute: databases without
                // DROP TABLE IF EXISTS reject the syntax itself (Derby), and
                // retrying the same unsupported statement fails setup.
                statementRejected(emf, statement);
                continue;
            }
            execute(emf, statement);
        }
    }

    /**
     * Creates a same-named child table in another schema that references the
     * mapped parent with {@code ON DELETE CASCADE}. Before the schema-aware
     * lookup fix, {@code truncate()} treated that namesake as part of the
     * persistence unit and could empty the parent while orphaning or cascading
     * into the outside table.
     *
     * @return {@code true} when the namesake table was created
     */
    static boolean createNamesakeOutsideChild(JpaEntityManagerFactory emf) {
        final String schema = "EL_T_NS";
        final String namesake = schema + "." + CHILD;
        statementRejected(emf, "DROP TABLE IF EXISTS " + namesake);
        statementRejected(emf, "DROP SCHEMA IF EXISTS " + schema + " CASCADE");
        statementRejected(emf, "DROP SCHEMA IF EXISTS " + schema);
        // IF NOT EXISTS keeps re-runs and databases without plain CREATE SCHEMA happy.
        if (statementRejected(emf, "CREATE SCHEMA IF NOT EXISTS " + schema)
                && statementRejected(emf, "CREATE SCHEMA " + schema)) {
            return false;
        }
        try {
            // Qualify the parent: a bare name resolves inside EL_T_NS, not PUBLIC.
            execute(emf, "CREATE TABLE " + namesake
                    + " (ID INTEGER NOT NULL, PARENT_ID INTEGER, PRIMARY KEY (ID),"
                    + " CONSTRAINT FK_T_NS_CHILD_PARENT FOREIGN KEY (PARENT_ID) REFERENCES PUBLIC."
                    + PARENT + " (ID) ON DELETE CASCADE)");
            execute(emf, "INSERT INTO " + namesake + " (ID, PARENT_ID) VALUES (1, 1)");
            return true;
        } catch (RuntimeException ex) {
            return false;
        }
    }

    static long countNamesakeOutsideChild(JpaEntityManagerFactory emf) {
        return count(emf, "EL_T_NS." + CHILD);
    }

    static void execute(JpaEntityManagerFactory emf, String statement) {
        emf.runInTransaction(em -> em.createNativeQuery(statement).executeUpdate());
    }

    static long count(JpaEntityManagerFactory emf, String table) {
        return emf.callInTransaction(em -> ((Number) em.createNativeQuery("SELECT COUNT(*) FROM " + table).getSingleResult()).longValue());
    }

    /**
     * Foreign keys declared by the tables of the schema, as the database reports
     * them: name, columns and rules included, so a constraint replaced from the
     * mapping defaults, dropped away, duplicated or left disabled cannot pass as
     * the original one. A {@link List} instead of a {@link java.util.Set} keeps
     * duplicate constraints visible.
     */
    static List<String> foreignKeys(JpaEntityManagerFactory emf) {
        return emf.callInTransaction(em -> {
            Connection connection = em.unwrap(Connection.class);
            try {
                DatabaseMetaData metaData = connection.getMetaData();
                String catalog = connection.getCatalog();
                List<String> foreignKeys = new ArrayList<>();
                try (ResultSet tables = metaData.getTables(catalog, null, "%", new String[] {"TABLE"})) {
                    List<String> schemaTables = new ArrayList<>();
                    while (tables.next()) {
                        String table = tables.getString("TABLE_NAME");
                        if (table != null && table.toUpperCase(java.util.Locale.ROOT).startsWith("PERSISTENCE32_T_")) {
                            schemaTables.add(table);
                        }
                    }
                    Collections.sort(schemaTables);
                    for (String table : schemaTables) {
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
                }
                return foreignKeys;
            } catch (SQLException e) {
                throw new RuntimeException("Could not read the foreign key constraints", e);
            }
        });
    }

    /**
     * Whether the database rejects the statement, which proves that a constraint
     * is not only present in the metadata but still enforced: a constraint left
     * disabled reports the same metadata as an enforced one.
     */
    static boolean statementRejected(JpaEntityManagerFactory emf, String statement) {
        try {
            emf.runInTransaction(em -> em.createNativeQuery(statement).executeUpdate());
            return false;
        } catch (RuntimeException expected) {
            return true;
        }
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
