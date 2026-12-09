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

import org.eclipse.persistence.internal.databaseaccess.DatabasePlatform;

/**
 * INTERNAL:
 * Foreign key constraints of a set of tables as they are defined in the
 * database. The constraints are read from the JDBC metadata
 * ({@link DatabaseMetaData#getExportedKeys(String, String, String)}) and not
 * from the mapping model, so constraints created outside of EclipseLink, with
 * custom names, custom delete rules or missing altogether, are taken as they are.
 * <p>
 * Tables are keyed by schema (catalog on MySQL) plus name so a same-named table
 * in another schema is not treated as part of the truncated set.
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
            return equalsIgnoreCase(foreignKeyTable, primaryKeyTable)
                    && equalsIgnoreCase(foreignKeySchema, primaryKeySchema);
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

    // Tables of the set by schema+name key, mapped to the statement name used
    // when truncating them (qualified / delimited as emitted by the platform).
    private final Map<String, String> knownTables;
    // Referencing (child) constraints by the schema+name key of the referenced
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
     * @param connectionCatalog the catalog of the connection; may be {@code null}
     * @param tables the tables to inspect
     * @param platform the database platform, used for catalog/schema mapping and
     * the statement names of the truncation
     * @return the constraints of the tables
     * @throws SQLException if the metadata cannot be read
     */
    public static ForeignKeyReferences read(DatabaseMetaData metaData, String connectionCatalog,
                                            List<TableDefinition> tables, DatabasePlatform platform) throws SQLException {
        Map<String, String> knownTables = new HashMap<>(tables.size());
        // Resolved schema key and JDBC catalog/schema used to read each table.
        List<String> resolvedKeys = new ArrayList<>(tables.size());
        List<String> mdCatalogs = new ArrayList<>(tables.size());
        List<String> mdSchemas = new ArrayList<>(tables.size());
        for (TableDefinition table : tables) {
            String name = table.getName();
            String mdCatalog = platform.truncationMetaDataCatalog(table, connectionCatalog);
            String mdSchema = platform.truncationMetaDataSchema(table);
            String schemaKey = platform.truncationSchemaKey(table, connectionCatalog);
            // Tables mapped without a qualifier still live in a real schema
            // (PUBLIC on H2/PostgreSQL, the connection catalog on MySQL). Resolve
            // it from metadata so foreign key rows that report that schema match
            // the truncated set, while a same-named table in another schema does not.
            if (schemaKey == null || schemaKey.isEmpty()) {
                schemaKey = resolveSchemaFromMetaData(metaData, mdCatalog, name, platform);
                if (mdSchema == null && schemaKey != null) {
                    // Prefer the concrete schema for the exported-keys lookup too.
                    if (platform.truncationNullabilitySchema(schemaKey) != null) {
                        mdSchema = schemaKey;
                    } else {
                        mdCatalog = schemaKey;
                    }
                }
            }
            String key = tableKey(schemaKey, name);
            knownTables.put(key, platform.getTruncationTableName(table));
            resolvedKeys.add(key);
            mdCatalogs.add(mdCatalog);
            mdSchemas.add(mdSchema);
        }
        Map<String, List<ForeignKey>> exportedKeys = new HashMap<>();
        for (int i = 0; i < tables.size(); i++) {
            TableDefinition table = tables.get(i);
            String key = resolvedKeys.get(i);
            try (ResultSet keys = metaData.getExportedKeys(mdCatalogs.get(i), mdSchemas.get(i), table.getName())) {
                while (keys.next()) {
                    String fkSchema = platform.truncationSchemaKeyFromMetaData(
                            keys.getString("FKTABLE_CAT"), keys.getString("FKTABLE_SCHEM"));
                    String pkSchema = platform.truncationSchemaKeyFromMetaData(
                            keys.getString("PKTABLE_CAT"), keys.getString("PKTABLE_SCHEM"));
                    ForeignKey foreignKey = new ForeignKey(
                            fkSchema,
                            keys.getString("FKTABLE_NAME"),
                            keys.getString("FK_NAME"),
                            keys.getString("FKCOLUMN_NAME"),
                            pkSchema,
                            keys.getString("PKTABLE_NAME"),
                            keys.getString("PKCOLUMN_NAME"),
                            keys.getShort("DELETE_RULE"));
                    exportedKeys.computeIfAbsent(key, ignored -> new ArrayList<>()).add(foreignKey);
                }
            }
        }
        resolveSelfReferenceNullability(metaData, connectionCatalog, platform, exportedKeys);
        return new ForeignKeyReferences(knownTables, exportedKeys);
    }

    /**
     * Resolves the schema (or catalog-as-schema) of a table that was mapped
     * without a qualifier, from {@link DatabaseMetaData#getTables}. When more
     * than one schema contains the name, returns {@code null} so the table stays
     * keyed without a schema and only exact metadata matches succeed.
     */
    private static String resolveSchemaFromMetaData(DatabaseMetaData metaData, String catalog, String tableName,
                                                    DatabasePlatform platform) throws SQLException {
        String match = null;
        try (ResultSet tablesInDatabase = metaData.getTables(catalog, null, tableName, new String[] {"TABLE"})) {
            while (tablesInDatabase.next()) {
                String schemaKey = platform.truncationSchemaKeyFromMetaData(
                        tablesInDatabase.getString("TABLE_CAT"), tablesInDatabase.getString("TABLE_SCHEM"));
                if (match != null && !equalsIgnoreCase(match, schemaKey)) {
                    return null;
                }
                match = schemaKey;
            }
        }
        return match;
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
                if (!isKnownTable(foreignKey.getForeignKeySchema(), foreignKey.getForeignKeyTable())) {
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
     * @param tableName statement name or simple name of the table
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
     * @param tableName statement name or simple name of the table
     * @return {@code true} when a table, possibly the table itself, references it
     */
    public boolean isReferencedIncludingSelf(String tableName) {
        return !referencesTo(tableName).isEmpty();
    }

    /**
     * INTERNAL:
     * Returns the constraints of the tables in the set that reference the given
     * table from outside of the set.
     * @param tableName statement name or simple name of the referenced table
     * @return the outside constraints, empty when there are none
     */
    public List<ForeignKey> externalReferencesTo(String tableName) {
        List<ForeignKey> external = null;
        for (ForeignKey foreignKey : referencesTo(tableName)) {
            if (!isKnownTable(foreignKey.getForeignKeySchema(), foreignKey.getForeignKeyTable())) {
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
     * @param tableName statement name or simple name of the referenced table
     * @return the constraints of the tables in the set
     */
    public List<ForeignKey> internalReferencesTo(String tableName) {
        List<ForeignKey> internal = null;
        for (ForeignKey foreignKey : referencesTo(tableName)) {
            if (isKnownTable(foreignKey.getForeignKeySchema(), foreignKey.getForeignKeyTable())) {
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
     * @param tableName statement name or simple name of the referenced table
     * @return the referencing tables of the set as statement names
     */
    public Set<String> referencingTablesOf(String tableName) {
        Set<String> children = new LinkedHashSet<>();
        String parentKey = resolveKey(tableName);
        for (ForeignKey foreignKey : internalReferencesTo(tableName)) {
            String childKey = resolveKnownKey(foreignKey.getForeignKeySchema(), foreignKey.getForeignKeyTable());
            if (childKey != null && !childKey.equals(parentKey)) {
                children.add(knownTables.get(childKey));
            }
        }
        return children;
    }

    /**
     * INTERNAL:
     * Returns the self referencing constraints of a table.
     * @param tableName statement name or simple name of the table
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
     * table, as statement names, or {@code null} when the tables of the set are
     * not cyclic
     */
    public List<String> findCycle() {
        Map<String, Boolean> states = new HashMap<>();
        for (String tableKey : knownTables.keySet()) {
            List<String> cycle = findCycle(tableKey, states, new ArrayList<>());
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

    private List<String> findCycle(String tableKey, Map<String, Boolean> states, List<String> stack) {
        Boolean state = states.get(tableKey);
        if (Boolean.TRUE.equals(state)) {
            List<String> cycle = new ArrayList<>(stack.subList(stack.indexOf(tableKey), stack.size()));
            cycle.add(tableKey);
            return cycle;
        }
        if (state != null) {
            return null;
        }
        states.put(tableKey, Boolean.TRUE);
        stack.add(tableKey);
        for (String parentKey : referencedTableKeysOf(tableKey)) {
            List<String> cycle = findCycle(parentKey, states, stack);
            if (cycle != null) {
                return cycle;
            }
        }
        stack.remove(stack.size() - 1);
        states.put(tableKey, Boolean.FALSE);
        return null;
    }

    /**
     * INTERNAL:
     * Orders the given tables so that every table follows the tables of the set
     * referencing it, which makes the order suitable for deleting rows: the
     * child rows are removed before the parent rows they reference. Tables not
     * in the given collection are considered already emptied. The collection
     * must not contain cycles, see {@link #findCycle()}.
     * @param tables statement names of the tables to order
     * @return the statement names in child-first order
     */
    public List<String> childFirstOrder(Collection<String> tables) {
        Map<String, String> keyToStatement = new HashMap<>();
        Set<String> remaining = new LinkedHashSet<>();
        for (String statementName : tables) {
            String key = resolveKey(statementName);
            if (key != null) {
                remaining.add(key);
                keyToStatement.put(key, knownTables.containsKey(key) ? knownTables.get(key) : statementName);
            }
        }
        Map<String, Set<String>> childrenOf = new HashMap<>(remaining.size());
        for (String tableKey : remaining) {
            childrenOf.put(tableKey, new HashSet<>());
        }
        for (Map.Entry<String, List<ForeignKey>> entry : exportedKeys.entrySet()) {
            String parentKey = entry.getKey();
            if (!remaining.contains(parentKey)) {
                continue;
            }
            for (ForeignKey foreignKey : entry.getValue()) {
                String childKey = resolveKnownKey(foreignKey.getForeignKeySchema(), foreignKey.getForeignKeyTable());
                if (childKey != null && remaining.contains(childKey) && !childKey.equals(parentKey)) {
                    childrenOf.get(parentKey).add(childKey);
                }
            }
        }
        List<String> order = new ArrayList<>(remaining.size());
        while (!remaining.isEmpty()) {
            boolean progressed = false;
            for (String candidate : new ArrayList<>(remaining)) {
                Set<String> blockers = new HashSet<>(childrenOf.get(candidate));
                blockers.retainAll(remaining);
                if (blockers.isEmpty()) {
                    order.add(keyToStatement.get(candidate));
                    remaining.remove(candidate);
                    progressed = true;
                }
            }
            if (!progressed) {
                for (String leftover : remaining) {
                    order.add(keyToStatement.get(leftover));
                }
                break;
            }
        }
        return order;
    }

    /**
     * INTERNAL:
     * Returns the tables in the set that the given table references with its own
     * foreign keys, the table itself excluded.
     * @param tableName statement name or simple name of the referencing table
     * @return the referenced tables of the set as statement names
     */
    public Set<String> referencedTablesOf(String tableName) {
        Set<String> parents = new LinkedHashSet<>();
        for (String parentKey : referencedTableKeysOf(resolveKey(tableName))) {
            parents.add(knownTables.get(parentKey));
        }
        return parents;
    }

    private Set<String> referencedTableKeysOf(String childKey) {
        Set<String> parents = new LinkedHashSet<>();
        if (childKey == null) {
            return parents;
        }
        for (Map.Entry<String, List<ForeignKey>> entry : exportedKeys.entrySet()) {
            String parentKey = entry.getKey();
            if (parentKey.equals(childKey)) {
                continue;
            }
            for (ForeignKey foreignKey : entry.getValue()) {
                if (!foreignKey.isSelfReference()
                        && childKey.equals(resolveKnownKey(foreignKey.getForeignKeySchema(), foreignKey.getForeignKeyTable()))
                        && knownTables.containsKey(parentKey)) {
                    parents.add(parentKey);
                }
            }
        }
        return parents;
    }

    /**
     * INTERNAL:
     * Returns every constraint referencing the given table, self references and
     * constraints of outside tables included.
     * @param tableName statement name or simple name of the referenced table
     * @return the referencing constraints
     */
    public List<ForeignKey> referencesTo(String tableName) {
        String key = resolveKey(tableName);
        if (key == null) {
            return Collections.emptyList();
        }
        List<ForeignKey> references = exportedKeys.get(key);
        return references == null ? Collections.emptyList() : references;
    }

    /**
     * INTERNAL:
     * Resolves whether the referencing column of every self reference accepts
     * {@code NULL}. It decides if the rows of the table can be detached from
     * each other before the table is emptied.
     */
    private static void resolveSelfReferenceNullability(DatabaseMetaData metaData, String connectionCatalog,
                                                        DatabasePlatform platform,
                                                        Map<String, List<ForeignKey>> exportedKeys) {
        for (List<ForeignKey> references : exportedKeys.values()) {
            for (ForeignKey foreignKey : references) {
                if (foreignKey.isSelfReference() && foreignKey.isReferencingColumnNullable() == null) {
                    String catalog = platform.truncationNullabilityCatalog(
                            foreignKey.getForeignKeySchema(), connectionCatalog);
                    String schema = platform.truncationNullabilitySchema(foreignKey.getForeignKeySchema());
                    try (ResultSet columns = metaData.getColumns(catalog, schema,
                            foreignKey.getForeignKeyTable(), foreignKey.getForeignKeyColumn())) {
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

    private boolean isKnownTable(String schema, String tableName) {
        return resolveKnownKey(schema, tableName) != null;
    }

    private String resolveKnownKey(String schema, String tableName) {
        if (tableName == null) {
            return null;
        }
        String exact = tableKey(schema, tableName);
        if (knownTables.containsKey(exact)) {
            return exact;
        }
        if (schema == null || schema.isEmpty()) {
            // Driver omitted the schema: accept only when the simple name is unique
            // among the truncated tables.
            String match = null;
            String nameKey = tableName.toLowerCase(Locale.ROOT);
            for (String key : knownTables.keySet()) {
                int separator = key.indexOf('\0');
                String knownName = separator < 0 ? key : key.substring(separator + 1);
                if (knownName.equals(nameKey)) {
                    if (match != null) {
                        return null;
                    }
                    match = key;
                }
            }
            return match;
        }
        return null;
    }

    private String resolveKey(String statementOrName) {
        if (statementOrName == null) {
            return null;
        }
        for (Map.Entry<String, String> entry : knownTables.entrySet()) {
            if (entry.getValue().equalsIgnoreCase(statementOrName)) {
                return entry.getKey();
            }
        }
        // Fall back: treat the argument as a simple name when it is unique.
        return resolveKnownKey(null, simpleName(statementOrName));
    }

    private static String tableKey(String schema, String tableName) {
        String schemaPart = schema == null ? "" : schema.toLowerCase(Locale.ROOT);
        String namePart = tableName == null ? "" : tableName.toLowerCase(Locale.ROOT);
        return schemaPart + '\0' + namePart;
    }

    private static String simpleName(String tableName) {
        if (tableName == null) {
            return "";
        }
        // Strip optional delimiters then take the last qualifier segment.
        String trimmed = tableName.replace("\"", "").replace("`", "").replace("[", "").replace("]", "");
        int qualifier = trimmed.lastIndexOf('.');
        return qualifier == -1 ? trimmed : trimmed.substring(qualifier + 1);
    }

    private static String qualifiedName(String schema, String table) {
        return schema == null || schema.isEmpty() ? table : schema + "." + table;
    }

    private static boolean equalsIgnoreCase(String first, String second) {
        return first == null ? second == null : first.equalsIgnoreCase(second);
    }
}
