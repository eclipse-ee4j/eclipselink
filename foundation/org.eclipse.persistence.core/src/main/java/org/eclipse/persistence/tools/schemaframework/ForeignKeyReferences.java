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
import java.util.Objects;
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
        private final short updateRule;
        // Nullability of the referencing column, only resolved for self
        // references; null when the database did not report the column.
        private Boolean referencingColumnNullable;

        private ForeignKey(String foreignKeySchema, String foreignKeyTable, String foreignKeyName, String foreignKeyColumn,
                           String primaryKeySchema, String primaryKeyTable, String primaryKeyColumn,
                           short deleteRule, short updateRule) {
            this.foreignKeySchema = foreignKeySchema;
            this.foreignKeyTable = foreignKeyTable;
            this.foreignKeyName = foreignKeyName;
            this.foreignKeyColumn = foreignKeyColumn;
            this.primaryKeySchema = primaryKeySchema;
            this.primaryKeyTable = primaryKeyTable;
            this.primaryKeyColumn = primaryKeyColumn;
            this.deleteRule = deleteRule;
            this.updateRule = updateRule;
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

        /** Update rule, one of the {@code DatabaseMetaData.importedKey*} values. */
        public short getUpdateRule() {
            return updateRule;
        }

        /**
         * Whether the constraint references the table that declares it.
         * @return {@code true} for a self referencing constraint
         */
        public boolean isSelfReference() {
            // Physical names as reported by the database: a distinct table
            // whose name differs only in case is not the table itself.
            return foreignKeyTable != null && foreignKeyTable.equals(primaryKeyTable)
                    && Objects.equals(foreignKeySchema, primaryKeySchema);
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
    // when truncating them: the resolved physical table, delimited, when the
    // metadata resolved the table, and the name as declared otherwise.
    private final Map<String, String> knownTables;
    // Statement name per table of the set, by identity: the resolved
    // physical identity the metadata was read for, so the statements empty
    // the same table even when a connection's current schema differs.
    private final java.util.IdentityHashMap<TableDefinition, String> statementNames;
    // Referencing (child) constraints by the schema+name key of the referenced
    // (parent) table, including self references and constraints declared by
    // tables outside of the set.
    private final Map<String, List<ForeignKey>> exportedKeys;
    // Whether the imported keys of the tables of the set agree with the
    // exported keys read for them: when they do not, the metadata of the
    // connection account is incomplete and the foreign key graph cannot be
    // trusted to decide a safe order of emptying.
    private final boolean metadataComplete;

    private ForeignKeyReferences(Map<String, String> knownTables, Map<String, List<ForeignKey>> exportedKeys,
                                 boolean metadataComplete) {
        this(knownTables, exportedKeys, metadataComplete, new java.util.IdentityHashMap<>());
    }

    private ForeignKeyReferences(Map<String, String> knownTables, Map<String, List<ForeignKey>> exportedKeys,
                                 boolean metadataComplete,
                                 java.util.IdentityHashMap<TableDefinition, String> statementNames) {
        this.knownTables = knownTables;
        this.exportedKeys = exportedKeys;
        this.metadataComplete = metadataComplete;
        this.statementNames = statementNames;
    }

    /**
     * INTERNAL:
     * The statement name of a table of the set: the resolved physical
     * table when the metadata resolved it, the name as declared otherwise.
     * @param table the table to empty
     * @param platform the database platform, for the declared name
     * @return the name the truncation statements use for the table
     */
    public String statementName(TableDefinition table, DatabasePlatform platform) {
        String statementName = statementNames.get(table);
        return statementName != null ? statementName : platform.getTruncationTableName(table);
    }

    /**
     * INTERNAL:
     * Returns whether the foreign key metadata read for the tables of the
     * set is complete enough to decide a safe order of emptying: every
     * foreign key a table of the set declares to another table of the set
     * was also reported among the exported keys of the referenced table.
     * @return {@code true} when the metadata agrees with itself
     */
    public boolean isMetadataComplete() {
        return metadataComplete;
    }

    /**
     * INTERNAL:
     * Reads the foreign key constraints of the given tables from the database.
     * Each table is first resolved to the physical table the truncation
     * statement names, using the connection's catalog and schema and the
     * folding rules of the database: a delimited name matches only the
     * physical name as written, an undelimited name only its folded form, so
     * a distinct table whose name differs only in case is never mistaken for
     * the mapped one. The exported keys are then read for the resolved
     * catalog, schema and physical name.
     * @param metaData the JDBC metadata of the connected database
     * @param connectionCatalog the catalog of the connection; may be {@code null}
     * @param connectionSchema the schema of the connection; may be {@code null}
     * @param tables the tables to inspect
     * @param platform the database platform, used for catalog/schema mapping and
     * the statement names of the truncation
     * @return the constraints of the tables
     * @throws SQLException if the metadata cannot be read
     */
    public static ForeignKeyReferences read(DatabaseMetaData metaData, String connectionCatalog, String connectionSchema,
                                            List<TableDefinition> tables, DatabasePlatform platform) throws SQLException {
        Map<String, String> knownTables = new HashMap<>(tables.size());
        java.util.IdentityHashMap<TableDefinition, String> statementNames = new java.util.IdentityHashMap<>();
        // Resolved key, JDBC catalog/schema and physical name used to read
        // the exported keys of each table.
        List<String> resolvedKeys = new ArrayList<>(tables.size());
        List<String> mdCatalogs = new ArrayList<>(tables.size());
        List<String> mdSchemas = new ArrayList<>(tables.size());
        List<String> resolvedNames = new ArrayList<>(tables.size());
        List<Boolean> resolvedByMetaData = new ArrayList<>(tables.size());
        List<String> resolvedSchemaKeys = new ArrayList<>(tables.size());
        for (TableDefinition table : tables) {
            boolean delimited = isDelimitedName(table.getName());
            String physicalName = stripDelimiters(table.getName());
            boolean hasQualifier = table.getQualifier() != null && !table.getQualifier().isEmpty();
            String mdCatalog = platform.truncationMetaDataCatalog(table, connectionCatalog, connectionSchema);
            // The qualifier may be written with delimiters; metadata calls
            // take the physical name.
            boolean schemaDelimited = hasQualifier && isDelimitedName(table.getQualifier());
            String mdSchema = stripDelimiters(platform.truncationMetaDataSchema(table, connectionCatalog, connectionSchema));
            String schemaKey = platform.truncationSchemaKey(table, connectionCatalog, connectionSchema);
            if (hasQualifier) {
                if (mdSchema == null) {
                    mdCatalog = stripDelimiters(mdCatalog);
                }
                schemaKey = stripDelimiters(schemaKey);
            }
            ResolvedTable resolved = resolveTable(metaData, mdCatalog, mdSchema, connectionSchema,
                    physicalName, delimited, schemaDelimited, hasQualifier, schemaKey, platform);
            resolvedByMetaData.add(resolved != null);
            String statementName;
            if (resolved != null) {
                mdCatalog = resolved.catalog;
                mdSchema = resolved.schema;
                schemaKey = resolved.schemaKey;
                physicalName = resolved.name;
                statementName = resolvedStatementName(resolved, platform);
            } else {
                // The metadata calls below take the stored name, which an
                // undelimited identifier has folded. A schema taken from
                // the connection is already the physical name, so it is
                // not folded again.
                if (!delimited) {
                    physicalName = foldIdentifier(physicalName, metaData, platform);
                }
                boolean schemaFromConnection = !hasQualifier && connectionSchema != null && connectionSchema.equals(mdSchema);
                if (!schemaDelimited && !schemaFromConnection && mdSchema != null && !mdSchema.isEmpty()) {
                    mdSchema = foldIdentifier(mdSchema, metaData, platform);
                }
                statementName = platform.getTruncationTableName(table);
            }
            String key = knownTableKey(schemaKey, physicalName);
            if (knownTables.put(key, statementName) != null) {
                return new ForeignKeyReferences(knownTables, Collections.emptyMap(), false, statementNames);
            }
            statementNames.put(table, statementName);
            resolvedKeys.add(key);
            mdCatalogs.add(mdCatalog);
            mdSchemas.add(mdSchema);
            resolvedNames.add(physicalName);
            resolvedSchemaKeys.add(schemaKey);
        }
        Map<String, List<ForeignKey>> exportedKeys = new HashMap<>();
        for (int i = 0; i < tables.size(); i++) {
            String key = resolvedKeys.get(i);
            try (ResultSet keys = metaData.getExportedKeys(mdCatalogs.get(i), mdSchemas.get(i), resolvedNames.get(i))) {
                while (keys.next()) {
                    String fkSchema = platform.truncationSchemaKeyFromMetaData(
                            keys.getString("FKTABLE_CAT"), keys.getString("FKTABLE_SCHEM"));
                    String pkSchema = platform.truncationSchemaKeyFromMetaData(
                            keys.getString("PKTABLE_CAT"), keys.getString("PKTABLE_SCHEM"));
                    // Some drivers return the keys of every table the pattern
                    // matches case-insensitively: keep only the rows of the
                    // resolved physical table.
                    if (!matchesResolvedName(keys.getString("PKTABLE_NAME"), resolvedNames.get(i),
                            resolvedByMetaData.get(i))) {
                        continue;
                    }
                    if (resolvedSchemaKeys.get(i) != null && !resolvedSchemaKeys.get(i).isEmpty()
                            && pkSchema != null && !pkSchema.isEmpty()
                            && !samePhysicalSchema(resolvedSchemaKeys.get(i), pkSchema, resolvedByMetaData.get(i))) {
                        continue;
                    }
                    ForeignKey foreignKey = new ForeignKey(
                            fkSchema,
                            keys.getString("FKTABLE_NAME"),
                            keys.getString("FK_NAME"),
                            keys.getString("FKCOLUMN_NAME"),
                            pkSchema,
                            keys.getString("PKTABLE_NAME"),
                            keys.getString("PKCOLUMN_NAME"),
                            keys.getShort("DELETE_RULE"),
                            keys.getShort("UPDATE_RULE"));
                    exportedKeys.computeIfAbsent(key, ignored -> new ArrayList<>()).add(foreignKey);
                }
            }
        }
        resolveSelfReferenceNullability(metaData, connectionCatalog, connectionSchema, platform, exportedKeys);
        ForeignKeyReferences references = new ForeignKeyReferences(knownTables, exportedKeys, true, statementNames);
        boolean complete = references.isMetadataComplete(metaData, platform, mdCatalogs, mdSchemas, resolvedNames)
                && (knownTables.values().stream().noneMatch(name -> platform.isReferencedForTruncation(name, references))
                    || platform.hasCompleteTruncationVisibility(metaData));
        return complete ? references : new ForeignKeyReferences(knownTables, exportedKeys, false, statementNames);
    }

    // Every foreign key a table of the set declares to another table of the
    // set must also appear among the exported keys read for the referenced
    // table: when it does not, the two metadata calls disagree about the
    // same constraint (for example because the account cannot see it from
    // one side), and no order of emptying can be trusted to be safe.
    private boolean isMetadataComplete(DatabaseMetaData metaData, DatabasePlatform platform,
                                       List<String> catalogs, List<String> schemas, List<String> names) throws SQLException {
        for (int i = 0; i < names.size(); i++) {
            try (ResultSet keys = metaData.getImportedKeys(catalogs.get(i), schemas.get(i), names.get(i))) {
                while (keys.next()) {
                    String pkSchema = platform.truncationSchemaKeyFromMetaData(
                            keys.getString("PKTABLE_CAT"), keys.getString("PKTABLE_SCHEM"));
                    String fkSchema = platform.truncationSchemaKeyFromMetaData(
                            keys.getString("FKTABLE_CAT"), keys.getString("FKTABLE_SCHEM"));
                    String parentKey = resolveKnownKey(pkSchema, keys.getString("PKTABLE_NAME"));
                    if (parentKey == null) {
                        continue;
                    }
                    List<ForeignKey> exported = exportedKeys.get(parentKey);
                    boolean found = false;
                    if (exported != null) {
                        for (ForeignKey foreignKey : exported) {
                            if (Objects.equals(fkSchema, foreignKey.getForeignKeySchema())
                                    && foreignKey.getForeignKeyTable() != null
                                    && foreignKey.getForeignKeyTable().equals(keys.getString("FKTABLE_NAME"))
                                    && foreignKey.getForeignKeyColumn() != null
                                    && foreignKey.getForeignKeyColumn().equalsIgnoreCase(keys.getString("FKCOLUMN_NAME"))
                                    && sameName(foreignKey.getForeignKeyName(), keys.getString("FK_NAME"))) {
                                found = true;
                                break;
                            }
                        }
                    }
                    if (!found) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    private static boolean sameName(String first, String second) {
        return first == null ? second == null : first.equalsIgnoreCase(second);
    }

    // Physical schema names come from the database: an exact comparison
    // keeps a case-only namesake out. Only when the table could not be
    // resolved does a case-insensitive comparison apply, as a last resort.
    private static boolean samePhysicalSchema(String first, String second, boolean resolvedByMetaData) {
        return resolvedByMetaData ? first.equals(second) : first.equalsIgnoreCase(second);
    }

    /** A table as the database reports it in {@link DatabaseMetaData#getTables}. */
    private static final class ResolvedTable {
        private final String catalog;
        private final String schema;
        private final String name;
        private final String schemaKey;

        private ResolvedTable(String catalog, String schema, String name, String schemaKey) {
            this.catalog = catalog;
            this.schema = schema;
            this.name = name;
            this.schemaKey = schemaKey;
        }
    }

    /**
     * Resolves a mapped table to its physical row in {@link DatabaseMetaData#getTables},
     * searching the mapped schema, or the connection's schema for an
     * unqualified name. A qualified name never falls back to the
     * connection's schema: on a platform that carries the qualifier in the
     * catalog argument (MySQL) that would resolve a same-named table in the
     * current database instead of the qualified one. Returns {@code null}
     * when no physical table in the addressed schema matches, so the caller
     * falls back to the mapped name.
     */
    private static ResolvedTable resolveTable(DatabaseMetaData metaData, String catalog, String schema,
                                              String connectionSchema, String physicalName, boolean delimited,
                                              boolean schemaDelimited, boolean hasQualifier, String schemaKey,
                                              DatabasePlatform platform) throws SQLException {
        // Only the schemas the generated SQL can address: the mapped schema,
        // or the connection's schema for an unqualified name. Searching every
        // schema would identify an unrelated same-named table in another
        // schema as the mapped one, so a table that is not in its schema is
        // left unresolved instead.
        List<String> schemasToTry = new ArrayList<>(2);
        if (hasQualifier) {
            if (schema != null) {
                schemasToTry.add(schema);
                if (!schemaDelimited) {
                    String folded = foldIdentifier(schema, metaData, platform);
                    if (!folded.equals(schema)) {
                        schemasToTry.add(folded);
                    }
                }
            } else {
                // The qualifier is carried by the catalog argument (MySQL
                // in CATALOG mode): query by catalog alone and filter the
                // candidates by their schema key below.
                schemasToTry.add(null);
            }
        } else if (connectionSchema != null && !connectionSchema.isEmpty()) {
            // The connection schema is already the physical name JDBC
            // reports, so it is used as written and never folded again.
            schemasToTry.add(connectionSchema);
        }
        // The schema key a candidate must carry: the qualifier as written
        // for a qualified name, the physical catalog/schema the connection
        // reports for an unqualified one.
        String expectedSchemaKey = hasQualifier ? schemaKey
                : (connectionSchema != null && !connectionSchema.isEmpty() ? connectionSchema : catalog);
        // An undelimited name is stored folded by the database, and the
        // metadata pattern is matched against the stored name: search for
        // the folded form, as with the exact match in selectResolvedTable.
        String pattern = delimited ? physicalName : foldIdentifier(physicalName, metaData, platform);
        for (String schemaToTry : schemasToTry) {
            List<ResolvedTable> candidates = new ArrayList<>();
            try (ResultSet tablesInDatabase = metaData.getTables(catalog,
                    schemaToTry == null ? null : escapePattern(schemaToTry, metaData),
                    escapePattern(pattern, metaData), new String[] {"TABLE"})) {
                while (tablesInDatabase.next()) {
                    String name = tablesInDatabase.getString("TABLE_NAME");
                    if (name != null) {
                        ResolvedTable candidate = new ResolvedTable(
                                tablesInDatabase.getString("TABLE_CAT"),
                                tablesInDatabase.getString("TABLE_SCHEM"),
                                name,
                                platform.truncationSchemaKeyFromMetaData(
                                        tablesInDatabase.getString("TABLE_CAT"),
                                        tablesInDatabase.getString("TABLE_SCHEM")));
                        // The schema pattern is matched case-insensitively by
                        // some drivers: keep only the table in the schema the
                        // name addresses, an undelimited schema folded and a
                        // delimited one exact. A connection schema is
                        // physical, so it is compared exactly.
                        if (inExpectedSchema(candidate, expectedSchemaKey, schemaDelimited, !hasQualifier,
                                metaData, platform)) {
                            candidates.add(candidate);
                        }
                    }
                }
            }
            ResolvedTable match = selectResolvedTable(candidates, physicalName, delimited, metaData, platform);
            if (match != null) {
                return match;
            }
        }
        return null;
    }

    /**
     * Whether a metadata row is in the schema the mapped name addresses.
     * The candidate is filtered by its schema key (the JDBC schema, or the
     * catalog on platforms that store schemas there), so a driver that
     * ignores the catalog or schema argument cannot substitute a same-named
     * table from another database.
     */
    private static boolean inExpectedSchema(ResolvedTable candidate, String expectedSchemaKey, boolean schemaDelimited,
                                            boolean physical, DatabaseMetaData metaData, DatabasePlatform platform) {
        if (expectedSchemaKey == null || expectedSchemaKey.isEmpty()) {
            return true;
        }
        if (physical || schemaDelimited) {
            return expectedSchemaKey.equals(candidate.schemaKey);
        }
        return foldIdentifier(expectedSchemaKey, metaData, platform).equals(candidate.schemaKey);
    }

    private static ResolvedTable selectResolvedTable(List<ResolvedTable> candidates, String physicalName,
                                                     boolean delimited, DatabaseMetaData metaData, DatabasePlatform platform) {
        if (candidates.isEmpty()) {
            return null;
        }
        // A delimited name is stored exactly as written.
        for (ResolvedTable candidate : candidates) {
            if (delimited && candidate.name.equals(physicalName)) {
                return candidate;
            }
        }
        // An undelimited name is stored folded by the database.
        String folded = foldIdentifier(physicalName, metaData, platform);
        for (ResolvedTable candidate : candidates) {
            if (!delimited && candidate.name.equals(folded)) {
                return candidate;
            }
        }
        return null;
    }

    /** The statement name of a resolved physical table, delimited exactly. */
    private static String resolvedStatementName(ResolvedTable resolved, DatabasePlatform platform) {
        String start = platform.getStartDelimiter();
        String end = platform.getEndDelimiter();
        String name = start == null || start.isEmpty() ? resolved.name
                : start + resolved.name.replace(end, end + end) + end;
        if (resolved.schemaKey == null || resolved.schemaKey.isEmpty()) {
            return name;
        }
        String schema = start == null || start.isEmpty() ? resolved.schemaKey
                : start + resolved.schemaKey.replace(end, end + end) + end;
        return schema + '.' + name;
    }

    /** Whether a database-reported name is the resolved physical name of a mapped table. */
    private static boolean matchesResolvedName(String reportedName, String resolvedName, boolean resolvedByMetaData) {
        if (reportedName == null) {
            return false;
        }
        // When resolution succeeded the name comes from the database, so an
        // exact comparison keeps a case-only namesake out. Only when the
        // table could not be resolved does a case-insensitive comparison
        // apply, as a last resort.
        return resolvedByMetaData ? reportedName.equals(resolvedName) : reportedName.equalsIgnoreCase(resolvedName);
    }

    /**
     * Folds an undelimited identifier the way the database stores it.
     * PostgreSQL folds only ASCII letters, so {@code FÖO} is stored as
     * {@code fÖo}, not as the separate table {@code föo} a Unicode case
     * fold would name.
     */
    private static String foldIdentifier(String identifier, DatabaseMetaData metaData, DatabasePlatform platform) {
        try {
            if (metaData.storesUpperCaseIdentifiers()) {
                return platform.isPostgreSQL() ? foldAscii(identifier, true) : identifier.toUpperCase(Locale.ROOT);
            }
            if (metaData.storesLowerCaseIdentifiers()) {
                return platform.isPostgreSQL() ? foldAscii(identifier, false) : identifier.toLowerCase(Locale.ROOT);
            }
        } catch (SQLException ignored) {
            // Keep the identifier as written.
        }
        return identifier;
    }

    private static String foldAscii(String identifier, boolean upper) {
        StringBuilder folded = new StringBuilder(identifier.length());
        for (int i = 0; i < identifier.length(); i++) {
            char c = identifier.charAt(i);
            if (upper && c >= 'a' && c <= 'z') {
                folded.append((char) (c - ('a' - 'A')));
            } else if (!upper && c >= 'A' && c <= 'Z') {
                folded.append((char) (c + ('a' - 'A')));
            } else {
                folded.append(c);
            }
        }
        return folded.toString();
    }

    /**
     * Escapes {@code %}, {@code _} and the escape character itself for
     * metadata patterns, with the escape character the driver reports.
     * A driver that reports no escape character (Derby) cannot escape the
     * wildcards: the literal is passed as is and the caller selects the
     * exact physical name among the matches.
     */
    private static String escapePattern(String literal, DatabaseMetaData metaData) {
        String escape;
        try {
            escape = metaData.getSearchStringEscape();
        } catch (SQLException ignored) {
            escape = null;
        }
        if (escape == null || escape.isEmpty()) {
            return literal;
        }
        return literal.replace(escape, escape + escape).replace("%", escape + "%").replace("_", escape + "_");
    }

    private static boolean isDelimitedName(String name) {
        return name != null && name.length() >= 2
                && ((name.startsWith("\"") && name.endsWith("\""))
                        || (name.startsWith("`") && name.endsWith("`"))
                        || (name.startsWith("[") && name.endsWith("]")));
    }

    /** Removes the delimiters of a delimited identifier, un-doubling the end delimiter inside. */
    private static String stripDelimiters(String name) {
        if (!isDelimitedName(name)) {
            return name;
        }
        String end = String.valueOf(name.charAt(name.length() - 1));
        return name.substring(1, name.length() - 1).replace(end + end, end);
    }

    /**
     * INTERNAL:
     * Creates references containing no constraints.
     * @return the empty references
     */
    public static ForeignKeyReferences empty() {
        return new ForeignKeyReferences(Collections.emptyMap(), Collections.emptyMap(), true);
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
     * Returns the constraints declared by tables outside of the set that
     * reference the given column of a table in the set with an update rule
     * that changes the referencing rows ({@code ON UPDATE CASCADE},
     * {@code SET NULL} or {@code SET DEFAULT}). Detaching a column with an
     * {@code UPDATE} would change those outside rows before the table is
     * deleted, so such a request must be rejected before any change.
     * @param tableName statement name or simple name of the referenced table
     * @param columnName the referenced column, as reported by the database
     * @return the offending outside constraints, empty when there are none
     */
    public List<ForeignKey> externalUpdateReferencesTo(String tableName, String columnName) {
        List<ForeignKey> external = null;
        for (ForeignKey foreignKey : referencesTo(tableName)) {
            if (!isKnownTable(foreignKey.getForeignKeySchema(), foreignKey.getForeignKeyTable())
                    && columnName != null && columnName.equals(foreignKey.getPrimaryKeyColumn())
                    && (foreignKey.getUpdateRule() == DatabaseMetaData.importedKeyCascade
                            || foreignKey.getUpdateRule() == DatabaseMetaData.importedKeySetNull
                            || foreignKey.getUpdateRule() == DatabaseMetaData.importedKeySetDefault)) {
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
                                                        String connectionSchema, DatabasePlatform platform,
                                                        Map<String, List<ForeignKey>> exportedKeys) {
        for (List<ForeignKey> references : exportedKeys.values()) {
            for (ForeignKey foreignKey : references) {
                if (foreignKey.isSelfReference() && foreignKey.isReferencingColumnNullable() == null) {
                    String catalog = platform.truncationNullabilityCatalog(
                            foreignKey.getForeignKeySchema(), connectionCatalog, connectionSchema);
                    String schema = platform.truncationNullabilitySchema(foreignKey.getForeignKeySchema(), connectionSchema);
                    try (ResultSet columns = metaData.getColumns(catalog, schema,
                            escapePattern(foreignKey.getForeignKeyTable(), metaData),
                            escapePattern(foreignKey.getForeignKeyColumn(), metaData))) {
                        Boolean exact = null;
                        Boolean folded = null;
                        while (columns.next()) {
                            String columnName = columns.getString("COLUMN_NAME");
                            boolean nullable = columns.getInt("NULLABLE") == DatabaseMetaData.columnNullable;
                            if (foreignKey.getForeignKeyColumn().equals(columnName)) {
                                exact = nullable;
                            } else if (equalsIgnoreCase(columnName, foreignKey.getForeignKeyColumn())) {
                                folded = nullable;
                            }
                        }
                        foreignKey.referencingColumnNullable = exact != null ? exact : folded;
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
        String key = knownTableKey(schema, tableName);
        return knownTables.containsKey(key) ? key : null;
    }

    private String resolveKey(String statementOrName) {
        if (statementOrName == null) {
            return null;
        }
        for (Map.Entry<String, String> entry : knownTables.entrySet()) {
            if (entry.getValue().equals(statementOrName)) {
                return entry.getKey();
            }
        }
        // Fall back: treat the argument as a simple name when it is unique.
        return resolveKnownKey(null, simpleName(statementOrName));
    }

    /**
     * Key of a table in the set: the exact physical schema and name, as the
     * database reports them. No case folding happens here: a delimited name
     * and an undelimited name that differ only in case are distinct tables,
     * and folding either part would merge them.
     */
    private static String knownTableKey(String schema, String physicalName) {
        String schemaPart = schema == null ? "" : schema;
        String namePart = physicalName == null ? "" : physicalName;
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
