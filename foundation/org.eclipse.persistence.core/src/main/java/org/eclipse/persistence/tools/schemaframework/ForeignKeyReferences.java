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
//     12/07/2026: Renat Safiullin
//       - 2759: Foreign key references read from the database for truncate()
package org.eclipse.persistence.tools.schemaframework;

import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * INTERNAL:
 * Foreign key constraints of a set of tables as they are defined in the
 * database. The constraints are read from the JDBC metadata
 * ({@link DatabaseMetaData#getExportedKeys(String, String, String)}) and not
 * from the mapping model, so constraints created outside of EclipseLink, with
 * custom names, custom delete rules or missing altogether, are taken as they are.
 *
 * @see TableCreator#truncateTables(org.eclipse.persistence.sessions.DatabaseSession, SchemaManager, boolean)
 */
public class ForeignKeyReferences {

    /**
     * INTERNAL:
     * A single foreign key constraint of the schema.
     */
    public static final class ForeignKey {

        private final String foreignKeySchema;
        private final String foreignKeyTable;
        private final String foreignKeyName;
        private final String foreignKeyColumn;
        private final String primaryKeySchema;
        private final String primaryKeyTable;
        private final String primaryKeyColumn;
        private final short deleteRule;
        // Nullability of the referencing column, only resolved for self
        // references; null when the database did not report the column.
        private Boolean referencingColumnNullable;

        private ForeignKey(String foreignKeySchema, String foreignKeyTable, String foreignKeyName, String foreignKeyColumn,
                           String primaryKeySchema, String primaryKeyTable, String primaryKeyColumn, short deleteRule) {
            this.foreignKeySchema = foreignKeySchema;
            this.foreignKeyTable = foreignKeyTable;
            this.foreignKeyName = foreignKeyName;
            this.foreignKeyColumn = foreignKeyColumn;
            this.primaryKeySchema = primaryKeySchema;
            this.primaryKeyTable = primaryKeyTable;
            this.primaryKeyColumn = primaryKeyColumn;
            this.deleteRule = deleteRule;
        }

        /** Schema of the table declaring the constraint; may be {@code null}. */
        public String getForeignKeySchema() {
            return foreignKeySchema;
        }

        /** Table declaring the constraint (the referencing or child table). */
        public String getForeignKeyTable() {
            return foreignKeyTable;
        }

        /** Constraint name; may be {@code null} when the driver does not report it. */
        public String getForeignKeyName() {
            return foreignKeyName;
        }

        /** Referencing (child) column. */
        public String getForeignKeyColumn() {
            return foreignKeyColumn;
        }

        /** Schema of the referenced table; may be {@code null}. */
        public String getPrimaryKeySchema() {
            return primaryKeySchema;
        }

        /** Referenced table (the parent table). */
        public String getPrimaryKeyTable() {
            return primaryKeyTable;
        }

        /** Referenced (parent) column. */
        public String getPrimaryKeyColumn() {
            return primaryKeyColumn;
        }

        /** Delete rule, one of the {@code DatabaseMetaData.importedKey*} values. */
        public short getDeleteRule() {
            return deleteRule;
        }

        /**
         * Whether the constraint references the table that declares it.
         * @return {@code true} for a self referencing constraint
         */
        public boolean isSelfReference() {
            return equalsIgnoreCase(foreignKeyTable, primaryKeyTable);
        }

        /**
         * Whether the referencing column of a self reference accepts {@code NULL},
         * which decides if the rows can be detached from each other before deletion.
         * @return {@code TRUE} or {@code FALSE} when known, {@code null} when the
         * database did not report the column
         */
        public Boolean isReferencingColumnNullable() {
            return referencingColumnNullable;
        }

        /**
         * Human readable description of the constraint for error messages.
         * @return the constraint description
         */
        public String describe() {
            StringBuilder description = new StringBuilder();
            if (foreignKeyName != null && !foreignKeyName.isEmpty()) {
                description.append(foreignKeyName);
            } else {
                description.append("FOREIGN KEY");
            }
            description.append(" on ").append(qualifiedName(foreignKeySchema, foreignKeyTable))
                       .append('(').append(foreignKeyColumn).append(')')
                       .append(" referencing ").append(qualifiedName(primaryKeySchema, primaryKeyTable))
                       .append('(').append(primaryKeyColumn).append(')');
            return description.toString();
        }

        @Override
        public String toString() {
            return describe();
        }
    }

    // Tables of the set by their lower case name, mapped to the name used by
    // the database; tables that are not present in the database metadata are
    // mapped to their given name.
    private final Map<String, String> knownTables;
    // Referencing (child) constraints by the lower case name of the referenced
    // (parent) table, including self references and constraints declared by
    // tables outside of the set.
    private final Map<String, List<ForeignKey>> exportedKeys;

    private ForeignKeyReferences(Map<String, String> knownTables, Map<String, List<ForeignKey>> exportedKeys) {
        this.knownTables = knownTables;
        this.exportedKeys = exportedKeys;
    }

    /**
     * INTERNAL:
     * Reads the foreign key constraints of the given tables from the database.
     * @param metaData the JDBC metadata of the connected database
     * @param catalog the catalog of the connection; may be {@code null}
     * @param tableNames names of the tables to inspect, as they will be used in
     * the statements truncating them
     * @return the constraints of the tables
     * @throws SQLException if the metadata cannot be read
     */
    public static ForeignKeyReferences read(DatabaseMetaData metaData, String catalog, Collection<String> tableNames) throws SQLException {
        Map<String, String> databaseTableNames = readTableNames(metaData, catalog);
        Map<String, String> knownTables = new HashMap<>(tableNames.size());
        for (String tableName : tableNames) {
            String simpleName = simpleName(tableName);
            String databaseName = databaseTableNames.get(simpleName.toLowerCase(Locale.ROOT));
            // A table missing from the metadata keeps its given name: the
            // truncation reports it when the statement fails.
            String resolvedName = databaseName != null ? databaseName : tableName;
            knownTables.put(simpleName.toLowerCase(Locale.ROOT), resolvedName);
        }
        Map<String, List<ForeignKey>> exportedKeys = new HashMap<>();
        for (String resolvedName : knownTables.values()) {
            String resolvedSimpleName = simpleName(resolvedName).toLowerCase(Locale.ROOT);
            try (ResultSet keys = metaData.getExportedKeys(catalog, null, simpleName(resolvedName))) {
                while (keys.next()) {
                    ForeignKey foreignKey = new ForeignKey(
                            keys.getString("FKTABLE_SCHEM"),
                            keys.getString("FKTABLE_NAME"),
                            keys.getString("FK_NAME"),
                            keys.getString("FKCOLUMN_NAME"),
                            keys.getString("PKTABLE_SCHEM"),
                            keys.getString("PKTABLE_NAME"),
                            keys.getString("PKCOLUMN_NAME"),
                            keys.getShort("DELETE_RULE"));
                    exportedKeys.computeIfAbsent(resolvedSimpleName, key -> new ArrayList<>()).add(foreignKey);
                }
            }
        }
        resolveSelfReferenceNullability(metaData, catalog, exportedKeys);
        return new ForeignKeyReferences(knownTables, exportedKeys);
    }

    /**
     * INTERNAL:
     * Creates references containing no constraints.
     * @return the empty references
     */
    public static ForeignKeyReferences empty() {
        return new ForeignKeyReferences(Collections.emptyMap(), Collections.emptyMap());
    }

    /**
     * INTERNAL:
     * Returns whether any of the tables is referenced by a foreign key declared
     * by a table outside of the set.
     * @return {@code true} when an outside table references one of the tables
     */
    public boolean hasExternalReferences() {
        for (Map.Entry<String, List<ForeignKey>> entry : exportedKeys.entrySet()) {
            for (ForeignKey foreignKey : entry.getValue()) {
                if (!isKnownTable(foreignKey.getForeignKeyTable())) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * INTERNAL:
     * Returns whether the table is referenced by a foreign key from another
     * table, a self reference excluded. Tables referenced from outside of the
     * set are included: such a table cannot be truncated neither, so it is
     * emptied with a delete instead.
     * @param tableName name of the table
     * @return {@code true} when another table references the table
     */
    public boolean isReferencedByOtherTable(String tableName) {
        for (ForeignKey foreignKey : referencesTo(tableName)) {
            if (!foreignKey.isSelfReference()) {
                return true;
            }
        }
        return false;
    }

    /**
     * INTERNAL:
     * Returns whether the table is referenced by a foreign key at all,
     * self references included.
     * @param tableName name of the table
     * @return {@code true} when a table, possibly the table itself, references it
     */
    public boolean isReferencedIncludingSelf(String tableName) {
        return !referencesTo(tableName).isEmpty();
    }

    /**
     * INTERNAL:
     * Returns the constraints of the tables in the set that reference the given
     * table from outside of the set.
     * @param tableName name of the referenced table
     * @return the outside constraints, empty when there are none
     */
    public List<ForeignKey> externalReferencesTo(String tableName) {
        List<ForeignKey> external = null;
        for (ForeignKey foreignKey : referencesTo(tableName)) {
            if (!isKnownTable(foreignKey.getForeignKeyTable())) {
                if (external == null) {
                    external = new ArrayList<>(1);
                }
                external.add(foreignKey);
            }
        }
        return external == null ? Collections.emptyList() : external;
    }

    /**
     * INTERNAL:
     * Returns the constraints of the tables in the set referencing the given
     * table, self references included.
     * @param tableName name of the referenced table
     * @return the constraints of the tables in the set
     */
    public List<ForeignKey> internalReferencesTo(String tableName) {
        List<ForeignKey> internal = null;
        for (ForeignKey foreignKey : referencesTo(tableName)) {
            if (isKnownTable(foreignKey.getForeignKeyTable())) {
                if (internal == null) {
                    internal = new ArrayList<>(1);
                }
                internal.add(foreignKey);
            }
        }
        return internal == null ? Collections.emptyList() : internal;
    }

    /**
     * INTERNAL:
     * Returns the names of the tables in the set that reference the given table,
     * the table itself excluded.
     * @param tableName name of the referenced table
     * @return the referencing tables of the set
     */
    public Set<String> referencingTablesOf(String tableName) {
        Set<String> children = new LinkedHashSet<>();
        for (ForeignKey foreignKey : internalReferencesTo(tableName)) {
            String child = foreignKey.getForeignKeyTable().toLowerCase(Locale.ROOT);
            if (!equalsIgnoreCase(child, tableName)) {
                children.add(child);
            }
        }
        return children;
    }

    /**
     * INTERNAL:
     * Returns the self referencing constraints of a table.
     * @param tableName name of the table
     * @return the self references, empty when there are none
     */
    public List<ForeignKey> selfReferences(String tableName) {
        List<ForeignKey> selfReferences = null;
        for (ForeignKey foreignKey : referencesTo(tableName)) {
            if (foreignKey.isSelfReference()) {
                if (selfReferences == null) {
                    selfReferences = new ArrayList<>(1);
                }
                selfReferences.add(foreignKey);
            }
        }
        return selfReferences == null ? Collections.emptyList() : selfReferences;
    }

    /**
     * INTERNAL:
     * Finds a cycle of foreign keys between the tables of the set, self
     * references excluded.
     * @return the tables of the cycle in reference order closed by its first
     * table, or {@code null} when the tables of the set are not cyclic
     */
    public List<String> findCycle() {
        Map<String, Boolean> states = new HashMap<>();
        for (String table : knownTables.keySet()) {
            List<String> cycle = findCycle(table, states, new ArrayList<>());
            if (cycle != null) {
                List<String> names = new ArrayList<>(cycle.size());
                for (String key : cycle) {
                    names.add(knownTables.getOrDefault(key, key));
                }
                return names;
            }
        }
        return null;
    }

    private List<String> findCycle(String table, Map<String, Boolean> states, List<String> stack) {
        Boolean state = states.get(table);
        if (Boolean.TRUE.equals(state)) {
            // A back edge: the tables between the first visit of the table on
            // the stack and this visit form the cycle.
            List<String> cycle = new ArrayList<>(stack.subList(stack.indexOf(table), stack.size()));
            cycle.add(table);
            return cycle;
        }
        if (state != null) {
            return null;
        }
        states.put(table, Boolean.TRUE);
        stack.add(table);
        for (String parent : referencedTablesOf(table)) {
            List<String> cycle = findCycle(parent, states, stack);
            if (cycle != null) {
                return cycle;
            }
        }
        stack.remove(stack.size() - 1);
        states.put(table, Boolean.FALSE);
        return null;
    }

    /**
     * INTERNAL:
     * Orders the given tables so that every table follows the tables of the set
     * referencing it, which makes the order suitable for deleting rows: the
     * child rows are removed before the parent rows they reference. Tables not
     * in the given collection are considered already emptied. The collection
     * must not contain cycles, see {@link #findCycle()}.
     * @param tables tables to order
     * @return the tables in child-first order
     */
    public List<String> childFirstOrder(Collection<String> tables) {
        Set<String> remaining = new LinkedHashSet<>();
        for (String table : tables) {
            String key = simpleName(table).toLowerCase(Locale.ROOT);
            if (!key.isEmpty()) {
                remaining.add(key);
            }
        }
        // The tables of the subset referencing each table of the subset, self
        // references excluded.
        Map<String, Set<String>> childrenOf = new HashMap<>(remaining.size());
        for (String table : remaining) {
            childrenOf.put(table, new HashSet<>());
        }
        for (Map.Entry<String, List<ForeignKey>> entry : exportedKeys.entrySet()) {
            String parent = entry.getKey();
            if (!remaining.contains(parent)) {
                continue;
            }
            for (ForeignKey foreignKey : entry.getValue()) {
                String child = simpleName(foreignKey.getForeignKeyTable()).toLowerCase(Locale.ROOT);
                if (remaining.contains(child) && !child.equals(parent)) {
                    childrenOf.get(parent).add(child);
                }
            }
        }
        List<String> order = new ArrayList<>(remaining.size());
        while (!remaining.isEmpty()) {
            boolean progressed = false;
            for (String candidate : new ArrayList<>(remaining)) {
                // A table can be deleted once every table of the subset referencing it is deleted.
                Set<String> blockers = new HashSet<>(childrenOf.get(candidate));
                blockers.retainAll(remaining);
                if (blockers.isEmpty()) {
                    order.add(candidate);
                    remaining.remove(candidate);
                    progressed = true;
                }
            }
            if (!progressed) {
                // Unreachable after findCycle(), kept for the case the caller skips the check.
                order.addAll(remaining);
                break;
            }
        }
        return order;
    }

    /**
     * INTERNAL:
     * Returns the tables in the set that the given table references with its own
     * foreign keys, the table itself excluded.
     * @param tableName name of the referencing table
     * @return the referenced tables of the set
     */
    public Set<String> referencedTablesOf(String tableName) {
        Set<String> parents = new LinkedHashSet<>();
        String childKey = simpleName(tableName).toLowerCase(Locale.ROOT);
        for (Map.Entry<String, List<ForeignKey>> entry : exportedKeys.entrySet()) {
            String parent = entry.getKey();
            if (parent.equals(childKey)) {
                // A self reference is not a dependency between two tables.
                continue;
            }
            for (ForeignKey foreignKey : entry.getValue()) {
                if (!foreignKey.isSelfReference()
                        && equalsIgnoreCase(simpleName(foreignKey.getForeignKeyTable()), childKey)
                        && isKnownTable(foreignKey.getPrimaryKeyTable())) {
                    parents.add(parent);
                }
            }
        }
        return parents;
    }

    /**
     * INTERNAL:
     * Returns every constraint referencing the given table, self references and
     * constraints of outside tables included.
     * @param tableName name of the referenced table
     * @return the referencing constraints
     */
    public List<ForeignKey> referencesTo(String tableName) {
        List<ForeignKey> references = exportedKeys.get(simpleName(tableName).toLowerCase(Locale.ROOT));
        return references == null ? Collections.emptyList() : references;
    }

    /**
     * INTERNAL:
     * Resolves whether the referencing column of every self reference accepts
     * {@code NULL}. It decides if the rows of the table can be detached from
     * each other before the table is emptied.
     */
    private static void resolveSelfReferenceNullability(DatabaseMetaData metaData, String catalog, Map<String, List<ForeignKey>> exportedKeys) {
        for (List<ForeignKey> references : exportedKeys.values()) {
            for (ForeignKey foreignKey : references) {
                if (foreignKey.isSelfReference() && foreignKey.isReferencingColumnNullable() == null) {
                    try (ResultSet columns = metaData.getColumns(catalog, null, foreignKey.getForeignKeyTable(), foreignKey.getForeignKeyColumn())) {
                        while (columns.next()) {
                            if (equalsIgnoreCase(columns.getString("COLUMN_NAME"), foreignKey.getForeignKeyColumn())) {
                                foreignKey.referencingColumnNullable = columns.getInt("NULLABLE") == DatabaseMetaData.columnNullable;
                            }
                        }
                    } catch (SQLException ignored) {
                        // The nullability stays unknown; the statement failing to empty the table is reported.
                    }
                }
            }
        }
    }

    /**
     * INTERNAL:
     * Lists the tables of the database by their lower case name.
     */
    private static Map<String, String> readTableNames(DatabaseMetaData metaData, String catalog) throws SQLException {
        Map<String, String> tables = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        try (ResultSet tablesInDatabase = metaData.getTables(catalog, null, "%", new String[] {"TABLE"})) {
            while (tablesInDatabase.next()) {
                String table = tablesInDatabase.getString("TABLE_NAME");
                if (table != null) {
                    tables.put(table.toLowerCase(Locale.ROOT), table);
                }
            }
        }
        return tables;
    }

    private boolean isKnownTable(String tableName) {
        return tableName != null && knownTables.containsKey(simpleName(tableName).toLowerCase(Locale.ROOT));
    }

    private static String simpleName(String tableName) {
        if (tableName == null) {
            return "";
        }
        int qualifier = tableName.lastIndexOf('.');
        return qualifier == -1 ? tableName : tableName.substring(qualifier + 1);
    }

    private static String qualifiedName(String schema, String table) {
        return schema == null || schema.isEmpty() ? table : schema + "." + table;
    }

    private static boolean equalsIgnoreCase(String first, String second) {
        return first == null ? second == null : first.equalsIgnoreCase(second);
    }
}
