/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation. All rights reserved.
 * Copyright (c) 1998, 2026 Oracle and/or its affiliates. All rights reserved.
 * Copyright (c) 2020 IBM Corporation. All rights reserved.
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
//     Oracle - initial API and implementation from Oracle TopLink
//     02/04/2013-2.5 Guy Pelletier
//       - 389090: JPA 2.1 DDL Generation Support
//     12/03/2026: Doug Clarke
//       - #3076: compare the undelimited schema with database metadata
//         (with Claude Code (Anthropic) AI assistance)
//     12/22/2026: Doug Clarke
//       - #3103: truncate and its DELETE fallback use the schema-qualified, delimited table name
//         (with Claude Code (Anthropic) AI assistance)
//     12/29/2026: Doug Clarke
//       - #3495: document the class and its operations, replacing the removed user guide page
//         (with Claude Code (Anthropic) AI assistance)
package org.eclipse.persistence.tools.schemaframework;

import java.io.IOException;
import java.io.StringWriter;
import java.io.Writer;
import java.sql.JDBCType;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

import org.eclipse.persistence.exceptions.DatabaseException;
import org.eclipse.persistence.exceptions.ValidationException;
import org.eclipse.persistence.internal.helper.DatabaseField;
import org.eclipse.persistence.internal.sessions.AbstractRecord;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.logging.SessionLog;
import org.eclipse.persistence.platform.database.DatabasePlatform;
import org.eclipse.persistence.queries.SQLCall;
import org.eclipse.persistence.sequencing.Sequence;
import org.eclipse.persistence.sequencing.TableSequence;
import org.eclipse.persistence.sessions.DatabaseSession;
import org.eclipse.persistence.sessions.Session;

/**
 * <b>Purpose</b>: Create, drop, replace, extend and validate a set of tables, with their constraints, in an order
 * that respects the foreign keys between them.
 * <p>
 * A table creator holds one {@link TableDefinition} for each table. It gets them in one of two ways:
 * <ul>
 * <li>{@link DefaultTableGenerator#generateDefaultTableCreator()} builds them from the mappings of a project. The
 * {@code ...DefaultTables} methods of {@link SchemaManager} do this for you.
 * <li>You add them yourself with {@link #addTableDefinition(TableDefinition)}, for example in a subclass whose
 * constructor adds one definition per table, or for tables that no descriptor maps.
 * </ul>
 * Each operation takes the {@link DatabaseSession} to run on, which decides the database platform and therefore
 * the column types and DDL syntax, and optionally the {@link SchemaManager} to use. Pass a schema manager that
 * writes to a file or writer (see {@link SchemaManager#outputDDLToWriter(java.io.Writer)}) to produce a script
 * instead of changing the database.
 * <p>
 * The operations:
 * <ul>
 * <li>{@link #createTables(DatabaseSession)} creates the tables that do not exist yet, then their unique and
 * foreign key constraints, then the sequences of the session's project. Tables that already exist are skipped
 * and keep their rows and constraints.
 * <li>{@link #dropTables(DatabaseSession)} drops the foreign key constraints, then the tables.
 * <li>{@link #replaceTables(DatabaseSession)} drops the tables, ignoring failures, then creates them, so all their
 * rows are lost.
 * <li>{@link #extendTables(DatabaseSession, SchemaManager)} creates missing tables and adds missing columns to
 * existing tables. It never removes or changes a column.
 * <li>{@link #validateTables(DatabaseSession, SchemaManager, Consumer, boolean)} reports missing tables and
 * missing, surplus or different columns.
 * </ul>
 * The default sequence table (see {@link TableSequence}) is never created or dropped as one of the definitions:
 * it is handled with the sequences. Whether the counters survive a drop or replace depends on the operation and
 * on whether a sequence names its table explicitly; see "Sequence tables" in {@link SchemaManager}.
 * <p>
 * By default a {@link DatabaseException} from a statement is thrown and stops the operation. After
 * {@link #setIgnoreDatabaseException(boolean) setIgnoreDatabaseException(true)} failed statements are skipped and the
 * operation goes on. The table creators that {@link SchemaManager} builds for its {@code ...DefaultTables} methods
 * ignore database exceptions.
 * <p>
 * <b>Example</b>: a table creator for two tables and a foreign key between them.
 * <pre>{@code
 * public class OrderTables extends TableCreator {
 *     public OrderTables() {
 *         setName("OrderTables");
 *
 *         TableDefinition customer = new TableDefinition("CUSTOMER");
 *         customer.addPrimaryKeyField("ID", Long.class);
 *         customer.addField("NAME", String.class, 80);
 *         addTableDefinition(customer);
 *
 *         TableDefinition order = new TableDefinition("PURCHASE_ORDER");
 *         order.addPrimaryKeyField("ID", Long.class);
 *         order.addField("CUSTOMER_ID", Long.class);
 *         order.addField("TOTAL", java.math.BigDecimal.class, 12, 2);
 *         order.addForeignKeyConstraint("FK_ORDER_CUSTOMER", "CUSTOMER_ID", "ID", "CUSTOMER");
 *         addTableDefinition(order);
 *     }
 * }
 *
 * new OrderTables().replaceTables(session);   // drop if present, then create
 * new OrderTables().dropTables(session);
 * }</pre>
 *
 * @see SchemaManager
 * @see DefaultTableGenerator
 * @since TopLink 2.0
 * @author Peter Krogh
 */
public class TableCreator {
    /**
     * Whether {@code createTables} and {@code extendTables} check that a table exists before creating it.
     * When {@code false}, every table is created, and creating one that exists fails.
     * This is a global setting for all table creators.
     */
    public static boolean CHECK_EXISTENCE = true;

    protected List<TableDefinition> tableDefinitions;
    protected String name;
    protected boolean ignoreDatabaseException; //if true, DDL generation will continue even if exceptions occur

    /**
     * Create a table creator with no tables. Add them with {@link #addTableDefinition(TableDefinition)}.
     */
    public TableCreator() {
        this(new ArrayList<>());
    }

    /**
     * Create a table creator for the given tables. The list is used as it is, not copied.
     *
     * @param tableDefinitions the tables, in any order
     */
    public TableCreator(List<TableDefinition> tableDefinitions) {
        super();
        this.tableDefinitions = tableDefinitions;
    }

    /**
     * Add a table. Tables can be added in any order: constraints are created after all the tables.
     *
     * @param tableDefinition the table to add
     */
    public void addTableDefinition(TableDefinition tableDefinition) {
        this.tableDefinitions.add(tableDefinition);
    }

    /**
     * Add several tables.
     *
     * @param tableDefs the tables to add
     */
    public void addTableDefinitions(Collection<TableDefinition> tableDefs) {
        this.tableDefinitions.addAll(tableDefs);
    }


    /**
     * Create the unique and foreign key constraints of all the tables, which must already exist.
     * Unique constraints are created first, because a foreign key can refer to one.
     *
     * @param session the session to run on
     */
    public void createConstraints(DatabaseSession session) {
        //CR2612669
        createConstraints(session, new SchemaManager(session));
    }

    /**
     * Create the unique and foreign key constraints of all the tables, which must already exist.
     *
     * @param session the session to run on
     * @param schemaManager the schema manager that runs or writes the statements
     */
    public void createConstraints(DatabaseSession session, SchemaManager schemaManager) {
        createConstraints(session, schemaManager, true);
    }

    /**
     * Create the unique and foreign key constraints of all the tables, which must already exist.
     *
     * @param session the session to run on
     * @param schemaManager the schema manager that runs or writes the statements
     * @param build whether to first turn the foreign keys declared on fields
     *              ({@link FieldDefinition#setForeignKeyFieldName(String)}) into constraints
     */
    public void createConstraints(DatabaseSession session, SchemaManager schemaManager, boolean build) {
        createConstraints(getTableDefinitions(), session, schemaManager, build);
    }

    /**
     * Create the unique and foreign key constraints of the given tables, which must already exist.
     *
     * @param tables the tables whose constraints to create
     * @param session the session to run on
     * @param schemaManager the schema manager that runs or writes the statements
     * @param build whether to first turn the foreign keys declared on fields of all this creator's tables
     *              into constraints
     */
    public void createConstraints(List<TableDefinition> tables, DatabaseSession session, SchemaManager schemaManager, boolean build) {
        buildConstraints(schemaManager, build);

        // Unique constraints should be generated before foreign key constraints,
        // because foreign key constraints can reference unique constraints
        for (TableDefinition table : tables) {
            try {
                schemaManager.createUniqueConstraints(table);
            } catch (DatabaseException ex) {
                if (!shouldIgnoreDatabaseException()) {
                    throw ex;
                }
            }
        }

        for (TableDefinition table : tables) {
            try {
                schemaManager.createForeignConstraints(table);
            } catch (DatabaseException ex) {
                if (!shouldIgnoreDatabaseException()) {
                    throw ex;
                }
            }
        }
    }

    /**
     * Create the tables that do not exist yet, their constraints, and the sequences of the session's project.
     * <p>
     * Each table is first checked for on the database (unless {@link #CHECK_EXISTENCE} is {@code false}). Tables
     * that exist are skipped, keep their rows, and do not get constraints added. Sequence tables are created if
     * missing, and existing sequence counters are kept. When the schema manager writes to a script, nothing is
     * checked and every table is written.
     *
     * @param session the session to run on
     * @throws DatabaseException if a statement fails and database exceptions are not ignored
     */
    public void createTables(DatabaseSession session) {
        //CR2612669
        createTables(session, new SchemaManager(session));
    }

    /**
     * Create the tables that do not exist yet, their constraints, and the sequences of the session's project.
     * See {@link #createTables(DatabaseSession)}.
     *
     * @param session the session to run on
     * @param schemaManager the schema manager that runs or writes the statements
     * @throws DatabaseException if a statement fails and database exceptions are not ignored
     */
    public void createTables(DatabaseSession session, SchemaManager schemaManager) {
        createTables(session, schemaManager, true);
    }

    /**
     * Create the tables that do not exist yet, their constraints, and the sequences of the session's project.
     * See {@link #createTables(DatabaseSession)}.
     *
     * @param session the session to run on
     * @param schemaManager the schema manager that runs or writes the statements
     * @param build whether to first turn the foreign keys declared on fields into constraints
     * @throws DatabaseException if a statement fails and database exceptions are not ignored
     */
    public void createTables(DatabaseSession session, SchemaManager schemaManager, boolean build) {
        createTables(session, schemaManager, build, true, true, true);
    }

    /**
     * Create the tables, their constraints, and the sequences of the session's project.
     * See {@link #createTables(DatabaseSession)}.
     *
     * @param session the session to run on
     * @param schemaManager the schema manager that runs or writes the statements
     * @param build whether to first turn the foreign keys declared on fields into constraints
     * @param check whether to skip tables that already exist; when {@code false}, creating a table that exists
     *              fails
     * @param createSequenceTables {@code true} to create missing sequence tables without first replacing them,
     *                             {@code false} to drop and recreate them, which loses every row in them, also
     *                             the counters of other applications in a shared table
     * @param createSequences {@code true} to create missing sequences or {@code false} to reset them.
     *                        For the effect on generator tables, see "Sequence tables" in
     *                        {@link SchemaManager}.
     * @throws DatabaseException if a statement fails and database exceptions are not ignored
     */
    public void createTables(final DatabaseSession session, final SchemaManager schemaManager, final boolean build,
            final boolean check, final boolean createSequenceTables, final boolean createSequences) {
        buildConstraints(schemaManager, build);

        final String sequenceTableName = getSequenceTableName(session);
        final List<TableDefinition> missingTables = new ArrayList<>();
        for (TableDefinition table : getTableDefinitions()) {
            // Must not create sequence table as done in createSequences.
            if (!table.getName().equals(sequenceTableName)) {
                boolean alreadyExists = false;
                // Check if the table already exists, to avoid logging create error.
                if (check && CHECK_EXISTENCE && schemaManager.shouldWriteToDatabase()) {
                    alreadyExists = schemaManager.checkTableExists(table);
                }
                if (!alreadyExists) {
                    missingTables.add(table);
                    try {
                        schemaManager.createObject(table);
                        session.getSessionLog().log(SessionLog.FINEST, SessionLog.DDL, "default_tables_created", table.getFullName());
                    } catch (DatabaseException ex) {
                        session.getSessionLog().log(SessionLog.FINEST, SessionLog.DDL, "default_tables_already_existed", table.getFullName());
                        if (!shouldIgnoreDatabaseException()) {
                            throw ex;
                        }
                    }
                }
            }
        }

        createConstraints(missingTables, session, schemaManager, false);

        schemaManager.createOrReplaceSequences(createSequenceTables, createSequences);
    }

    /**
     * Drop the foreign key constraints of all the tables, and their separately created unique constraints on
     * platforms that create them apart from the table. A constraint that cannot be dropped, for example because
     * it or its table does not exist, is skipped.
     *
     * @param session the session to run on
     */
    public void dropConstraints(DatabaseSession session) {
        //CR2612669
        dropConstraints(session, new SchemaManager(session));
    }

    /**
     * Drop the foreign key constraints of all the tables, skipping any that cannot be dropped.
     *
     * @param session the session to run on
     * @param schemaManager the schema manager that runs or writes the statements
     */
    public void dropConstraints(DatabaseSession session, SchemaManager schemaManager) {
        dropConstraints(session, schemaManager, true);
    }

    /**
     * Drop the foreign key constraints of all the tables, skipping any that cannot be dropped.
     *
     * @param session the session to run on
     * @param schemaManager the schema manager that runs or writes the statements
     * @param build whether to first turn the foreign keys declared on fields into constraints
     */
    public void dropConstraints(DatabaseSession session, SchemaManager schemaManager, boolean build) {
        buildConstraints(schemaManager, build);

        for (TableDefinition table : getTableDefinitions()) {
            try {
                schemaManager.dropConstraints(table);
            } catch (DatabaseException exception) {
                //ignore
            }
        }
    }

    /**
     * Drop the foreign key constraints of the tables, then the tables. The default sequence table and the
     * sequences are not dropped.
     * <p>
     * When {@link SchemaManager#FORCE_DROP} is {@code true} (the default) and database exceptions are ignored,
     * tables that fail to drop are tried again, up to five times, for references from tables dropped later. While
     * dropping, the session log stops printing stack traces, and logs nothing below {@code SEVERE} unless its level
     * is {@code FINE} or lower.
     *
     * @param session the session to run on
     * @throws DatabaseException if a table cannot be dropped, for example because it does not exist, and database
     *                           exceptions are not ignored
     */
    public void dropTables(DatabaseSession session) {
        //CR2612669
        dropTables(session, new SchemaManager(session));
    }

    /**
     * Drop the foreign key constraints of the tables, then the tables. See {@link #dropTables(DatabaseSession)}.
     *
     * @param session the session to run on
     * @param schemaManager the schema manager that runs or writes the statements
     * @throws DatabaseException if a table cannot be dropped and database exceptions are not ignored
     */
    public void dropTables(DatabaseSession session, SchemaManager schemaManager) {
        dropTables(session, schemaManager, true);
    }

    /**
     * Drop the foreign key constraints of the tables, then the tables. See {@link #dropTables(DatabaseSession)}.
     *
     * @param session the session to run on
     * @param schemaManager the schema manager that runs or writes the statements
     * @param build whether to first turn the foreign keys declared on fields into constraints
     * @throws DatabaseException if a table cannot be dropped and database exceptions are not ignored
     */
    public void dropTables(final DatabaseSession session, final SchemaManager schemaManager, final boolean build) {
        buildConstraints(schemaManager, build);

        // CR 3870467, do not log stack, or log at all if not fine
        boolean shouldLogExceptionStackTrace = session.getSessionLog().shouldLogExceptionStackTrace();
        final int level = session.getSessionLog().getLevel();
        if (shouldLogExceptionStackTrace) {
            session.getSessionLog().setShouldLogExceptionStackTrace(false);
        }
        if (level > SessionLog.FINE) {
            session.getSessionLog().setLevel(SessionLog.SEVERE);
        }
        try {
            dropConstraints(session, schemaManager, false);

            final String sequenceTableName = getSequenceTableName(session);
            List<TableDefinition> tables = getTableDefinitions();
            int trys = 1;
            if (SchemaManager.FORCE_DROP) {
                trys = 5;
            }
            while ((trys > 0) && !tables.isEmpty()) {
                trys--;
                final List<TableDefinition> failed = new ArrayList<>();
                final Set<String> tableNames = new HashSet<>(tables.size());
                for (final TableDefinition table : tables) {
                    final String tableName = table.getName();
                    // Must not create sequence table as done in createSequences.
                    if (!tableName.equals(sequenceTableName)) {
                        try {
                            schemaManager.dropObject(table);
                            tableNames.add(tableName);
                        } catch (DatabaseException exception) {
                            failed.add(table);
                            if (!shouldIgnoreDatabaseException()) {
                                throw exception;
                            }
                        }
                    }
                }
                tables = failed;
            }
        } finally {
            if (shouldLogExceptionStackTrace) {
                session.getSessionLog().setShouldLogExceptionStackTrace(true);
            }
            if (level > SessionLog.FINE) {
                session.getSessionLog().setLevel(level);
            }
        }
    }

    /**
     * Return the name of this table creator, for information only.
     */
    public String getName() {
        return name;
    }

    /**
     * Return the tables. The list is live: changes to it change this table creator.
     */
    public List<TableDefinition> getTableDefinitions() {
        return tableDefinitions;
    }

    /**
     * Drop the tables and create them again, with their constraints. All rows in the tables are lost.
     * <p>
     * Failures while dropping are ignored, so tables that do not exist yet are simply created. Sequence tables
     * and sequences are created if missing. Replacing a generator table as an ordinary mapped table loses
     * all its counters. See "Sequence tables" in {@link SchemaManager}.
     *
     * @param session the session to run on
     * @throws DatabaseException if creating a table fails and database exceptions are not ignored
     */
    public void replaceTables(DatabaseSession session) {
        replaceTables(session, new SchemaManager(session));
    }

    /**
     * Drop the tables and create them again. See {@link #replaceTables(DatabaseSession)}.
     *
     * @param session the session to run on
     * @param schemaManager the schema manager that runs or writes the statements
     * @throws DatabaseException if creating a table fails and database exceptions are not ignored
     */
    public void replaceTables(DatabaseSession session, SchemaManager schemaManager) {
        replaceTables(session, schemaManager, true, true);
    }

    /**
     * Drop the tables and create them again. See {@link #replaceTables(DatabaseSession)}.
     * Sequences are reset. For the effect on generator tables, see "Sequence tables" in {@link SchemaManager}.
     *
     * @param session the session to run on
     * @param schemaManager the schema manager that runs or writes the statements
     * @param createSequenceTables {@code true} to create missing sequence tables without first replacing them,
     *                             {@code false} to drop and recreate them, which loses every row in them
     * @throws DatabaseException if creating a table fails and database exceptions are not ignored
     */
    public void replaceTables(DatabaseSession session, SchemaManager schemaManager, boolean createSequenceTables) {
        replaceTables(session, schemaManager, createSequenceTables, false);
    }

    /**
     * Drop the tables and create them again. See {@link #replaceTables(DatabaseSession)}.
     *
     * @param session the session to run on
     * @param schemaManager the schema manager that runs or writes the statements
     * @param createSequenceTables {@code true} to create missing sequence tables without first replacing them,
     *                             {@code false} to drop and recreate them, which loses every row in them, also
     *                             the counters of other applications in a shared table
     * @param createSequences {@code true} to create missing sequences or {@code false} to reset them.
     *                        For the effect on generator tables, see "Sequence tables" in
     *                        {@link SchemaManager}.
     * @throws DatabaseException if creating a table fails and database exceptions are not ignored
     */
    public void replaceTables(DatabaseSession session, SchemaManager schemaManager, boolean createSequenceTables, boolean createSequences) {
        replaceTablesAndConstraints(schemaManager, session, createSequenceTables, createSequences);
    }

    /**
     * Truncate all tables in the database.
     *
     * @param session current database session
     * @param schemaManager database schema manager
     * @param generateFKConstraints attempt to create fk constraints when {@code true}
     */
    void truncateTables(DatabaseSession session, SchemaManager schemaManager, boolean generateFKConstraints) {
        TableCreator tableCreator = schemaManager.getDefaultTableCreator(generateFKConstraints);
        String sequenceTableName = tableCreator.getSequenceTableName(session);
        // Every table generator in use, named or default, and the default sequence table keep their counters
        Set<SequenceDefinition> sequences = schemaManager.buildSequenceDefinitionsInUse();
        List<TableDefinition> tables = tableCreator.getTableDefinitions();
        dropConstraints(session, schemaManager, false);
        for (TableDefinition table : tables) {
            // Skip tables that are not on the database. Emptying a table that does not exist is
            // a no-op, but attempting it costs two failed statements - the TRUNCATE and then the
            // DELETE it falls back to - and the accessor logs each of them at WARNING before this
            // method swallows them. SchemaManager.checkTableExists suppresses logging for the
            // probe itself and restores the previous setting afterwards.
            if (!isSequenceTable(table, sequenceTableName) && !schemaManager.mayBeSequenceTable(table, sequences)
                    && schemaManager.checkTableExists(table)) {
                try {
                    Writer stmtWriter = new StringWriter();
                    session.getPlatform().writeTruncateTable(stmtWriter, ((AbstractSession) session), table);
                    schemaManager.executeGuarded(schemaManager.refusedTruncateEndsTransaction()
                            ? "DELETE FROM " + table.getFullName() : stmtWriter.toString());
                } catch (DatabaseException ex) {
                    // Many databases refuse TRUNCATE TABLE on a table whose primary key is
                    // referenced by a foreign key (Derby XCL48, Oracle ORA-02266, SQL Server
                    // 4712), regardless of whether the referencing table holds any rows. The
                    // constraints dropped above are only the ones this persistence unit maps,
                    // so a reference from any other table in the schema makes TRUNCATE
                    // permanently unusable. DELETE has no such restriction and empties the
                    // table just the same, so fall back to it before giving up. Each statement is
                    // guarded, so that a refused TRUNCATE does not abort a caller's transaction.
                    try {
                        schemaManager.executeGuarded("DELETE FROM " + table.getFullName());
                    } catch (DatabaseException deleteEx) {
                        if (!shouldIgnoreDatabaseException()) {
                            throw deleteEx;
                        }
                    }
                // stmtWriter is StringWriter so this is not expected to happen
                } catch (IOException ex) {
                    throw ValidationException.tablesTruncationFailed(ex);
                }
            }
        }
        createConstraints(tables, session, schemaManager, false);
    }

    /**
     * Whether a mapped table is, or may be, the default sequence table, whose counters truncate must keep.
     * A sequence table without a schema may be in any schema that is the connection's default, so the table
     * name alone decides. Otherwise the schemas must match too. The name of a sequence table is never
     * delimited, so it is also compared with the undelimited name of the table.
     */
    static boolean isSequenceTable(TableDefinition table, String sequenceTableName) {
        return table.getName().equals(sequenceTableName)
                || table.getFullName().equals(sequenceTableName)
                || (table.getTable() != null && table.getTable().getQualifiedName().equals(sequenceTableName));
    }

    protected void replaceTablesAndConstraints(SchemaManager schemaManager, DatabaseSession session, boolean createSequenceTables, boolean createSequences) {
        buildConstraints(schemaManager, true);
        boolean ignore = shouldIgnoreDatabaseException();
        setIgnoreDatabaseException(true);
        try {
            dropTables(session, schemaManager, false);
        } finally {
            setIgnoreDatabaseException(ignore);
        }
        createTables(session, schemaManager, false, false, createSequenceTables, createSequences);
    }

    protected void replaceTablesAndConstraints(SchemaManager schemaManager, DatabaseSession session) {
        replaceTables(session, schemaManager, false, false);
    }

    /**
     * Convert any field constraint to constraint objects.
     */
    protected void buildConstraints(SchemaManager schemaManager, boolean build) {
        if (build) {
            for (TableDefinition table : getTableDefinitions()) {
                schemaManager.buildFieldTypes(table);
            }
        }
    }

    /**
     * Set the name of this table creator, for information only.
     */
    public void setName(String name) {
        this.name = name;
    }

    /**
     * Replace the tables. The list is used as it is, not copied.
     */
    public void setTableDefinitions(List<TableDefinition> tableDefinitions) {
        this.tableDefinitions = tableDefinitions;
    }

    /**
     * Return whether a failed statement is skipped instead of stopping the operation with a
     * {@link DatabaseException}. The default is {@code false}.
     */
    public boolean shouldIgnoreDatabaseException() {
        return ignoreDatabaseException;
    }

    /**
     * Set whether a failed statement is skipped instead of stopping the operation with a
     * {@link DatabaseException}. Skipped failures are still logged by the session.
     */
    public void setIgnoreDatabaseException(boolean ignoreDatabaseException) {
        this.ignoreDatabaseException = ignoreDatabaseException;
    }

    /**
     * This returns the Sequence Table's qualified name, without delimiting.
     * @return the qualified table name
     */
    protected String getSequenceTableName(Session session) {
        String sequenceTableName = null;
        if (session.getProject().usesSequencing()) {
            Sequence sequence = session.getLogin().getDefaultSequence();
            if (sequence instanceof TableSequence) {
                sequenceTableName = ((TableSequence)sequence).getQualifiedTableName();
            }
        }
        return sequenceTableName;
    }

    /**
     * Create the tables that do not exist, and add the missing columns to the tables that do, then create the
     * constraints and the sequences of the session's project. Existing columns are not removed or changed, and
     * failed statements are skipped.
     * <p>
     * Columns are matched by name, as the database's JDBC metadata reports them. The unique and foreign key
     * constraints of all the tables are then created. A constraint that already exists fails, and the
     * constraints of the same kind (unique or foreign key) that follow it on that table are then not created
     * either, so add a new constraint to an existing table yourself. Indexes are only created with new tables.
     * <p>
     * Column names are compared with the names the database reports, which on PostgreSQL are in lower case for
     * unquoted names. With upper case names in the definitions, call
     * {@link org.eclipse.persistence.sessions.DatabaseLogin#setShouldForceFieldNamesToUpperCase(boolean)
     * setShouldForceFieldNamesToUpperCase(true)} on the login, or every column is taken to be missing.
     *
     * @param session the session to run on, which must be connected to the database
     * @param schemaManager the schema manager that runs the statements
     */
    public void extendTables(DatabaseSession session, SchemaManager schemaManager) {
        extendTablesAndConstraints(schemaManager, session);
        schemaManager.createOrReplaceSequences(true, true);
    }

    protected void extendTablesAndConstraints(SchemaManager schemaManager, DatabaseSession session) {
        buildConstraints(schemaManager, true);
        boolean ignore = shouldIgnoreDatabaseException();
        setIgnoreDatabaseException(true);
        try {
            extendTables(session, schemaManager, false);
        } finally {
            setIgnoreDatabaseException(ignore);
        }
    }

    /**
     * Compare the tables with the database, using its JDBC metadata. A table that does not exist is reported as
     * {@link TableValidationException.MissingTable}. With an existing table, columns that the definition has and
     * the table lacks, and columns the table has and the definition lacks, are reported as
     * {@link TableValidationException.MissingColumns} and {@link TableValidationException.SurplusColumns}. A full
     * validation also compares the type and nullability of each column
     * ({@link TableValidationException.DifferentColumns}). Constraints and indexes are not compared.
     * This always reads the database, even if the schema manager writes to a script.
     * <p>
     * Column names are compared with the names the database reports, which on PostgreSQL are in lower case for
     * unquoted names. With upper case names in the definitions, call
     * {@link org.eclipse.persistence.sessions.DatabaseLogin#setShouldForceFieldNamesToUpperCase(boolean)
     * setShouldForceFieldNamesToUpperCase(true)} on the login, or every column is taken to be missing.
     *
     * @param session the session to run on
     * @param schemaManager the schema manager to check table existence with
     * @param onFailed optional {@link Consumer} to accept {@link List} of {@link TableValidationException}
     *                 containing validation failures. Consumer is called <b>only</b> when validation failed
     *                 and {@code onFailed} is not null.
     * @param full run full validation when {@code true} or simple when {@code false}
     * @return Value of {@code true} when validation passed or {@code false} otherwise.
     */
    public boolean validateTables(final DatabaseSession session,
                                  final SchemaManager schemaManager,
                                  Consumer<List<TableValidationException>> onFailed,
                                  boolean full) {
        List<TableDefinition> tableDefinitions = getTableDefinitions();
        List<TableValidationException> exceptions = new ArrayList<>(tableDefinitions.size());
        tableDefinitions.forEach(tableDefinition -> {
            String tableName = tableDefinition.getTable() == null
                    ? tableDefinition.getName()
                    : tableDefinition.getTable().getName();
            if (schemaManager.checkTableExists(tableDefinition)) {
                List<AbstractRecord> columnsInfo = readColumnInfo((AbstractSession) session, tableDefinition);
                if (columnsInfo != null && !columnsInfo.isEmpty()) {
                    final Map<DatabaseField, AbstractRecord> columns = parseColumnInfo((AbstractSession) session,
                                                                                       tableDefinition,
                                                                                       columnsInfo);
                    // Database table columns check
                    CheckDatabaseColumns check = new CheckDatabaseColumns(session, columns.size(), full);
                    processColumns(tableDefinition,
                                           columns,
                                           check::checkExisting,
                                           check::addMissing,
                                           check::surplusColumns);
                    // Missing columns
                    if (!check.getMissingColumns().isEmpty()) {
                        exceptions.add(
                                new TableValidationException.MissingColumns(tableName, List.copyOf(check.getMissingColumns())));
                    }
                    // Surplus columns
                    if (!check.getSurplusFields().isEmpty()) {
                        exceptions.add(
                                new TableValidationException.SurplusColumns(
                                        tableName,
                                        List.copyOf(check.getSurplusFields().stream().map(DatabaseField::getName).toList())));
                    }
                    if (!check.getExistingColumnsDiff().isEmpty()) {
                        exceptions.add(
                                new TableValidationException.DifferentColumns(tableName, List.copyOf(check.getExistingColumnsDiff())));
                    }
                }
            } else {
                exceptions.add(new TableValidationException.MissingTable(tableName));
            }
        });
        if (exceptions.isEmpty()) {
            return true;
        } else {
            // Pass validation failures to provided consumer
            if (onFailed != null) {
                onFailed.accept(exceptions);
            }
            return false;
        }
    }

    /**
     * Create the tables that do not exist, and add the missing columns to the tables that do.
     * See {@link #extendTables(DatabaseSession, SchemaManager)}; unlike that method, this one follows
     * {@link #shouldIgnoreDatabaseException()} when a statement fails. With the default setting it therefore
     * throws on an existing table whose constraints exist already, so most callers want the two-argument method.
     *
     * @param session the session to run on, which must be connected to the database
     * @param schemaManager the schema manager that runs the statements
     * @param build whether to first turn the foreign keys declared on fields into constraints
     */
    public void extendTables(final DatabaseSession session, final SchemaManager schemaManager, final boolean build) {
        buildConstraints(schemaManager, build);

        final String sequenceTableName = getSequenceTableName(session);
        for (final TableDefinition table : getTableDefinitions()) {
            // Must not create sequence table as done in createSequences.
            if (!table.getName().equals(sequenceTableName)) {
                final AbstractSession abstractSession = (AbstractSession) session;
                boolean alreadyExists = false;
                // Check if the table already exists, to avoid logging create error.
                if (CHECK_EXISTENCE && schemaManager.shouldWriteToDatabase()) {
                    alreadyExists = schemaManager.checkTableExists(table);
                }
                DatabaseException createTableException = null;
                if (!alreadyExists) {
                    //assume table does not exist
                    try {
                        schemaManager.createObject(table);
                        session.getSessionLog().log(SessionLog.FINEST, SessionLog.DDL, "default_tables_created", table.getFullName());
                    } catch (final DatabaseException exception) {
                        createTableException = exception;
                        alreadyExists = true;
                    }
                }
                if (alreadyExists) {
                    //Assume the table exists, so lookup the column info

                    //While SQL is case insensitive, getColumnInfo is and will not return the table info unless the name is passed in
                    //as it is stored internally.
                    String tableName = table.getTable()==null? table.getName(): table.getTable().getName();
                    final boolean usesDelimiting = (table.getTable()!=null && table.getTable().shouldUseDelimiters());
                    List<AbstractRecord> columnInfo = null;

                    columnInfo = abstractSession.getAccessor().getColumnInfo(tableName, null, abstractSession);

                    if (!usesDelimiting && (columnInfo == null || columnInfo.isEmpty()) ) {
                        tableName = tableName.toUpperCase();
                        columnInfo = abstractSession.getAccessor().getColumnInfo(tableName, null, abstractSession);
                        if (( columnInfo == null || columnInfo.isEmpty()) ){
                            tableName = tableName.toLowerCase();
                            columnInfo = abstractSession.getAccessor().getColumnInfo(tableName, null, abstractSession);
                        }
                    }
                    if (columnInfo != null && !columnInfo.isEmpty()) {
                        //Table exists, add individual fields as necessary

                        //hash the table's existing columns by name
                        final Map<DatabaseField, AbstractRecord> columns = new HashMap<>(columnInfo.size());
                        final DatabaseField columnNameLookupField = new DatabaseField("COLUMN_NAME");
                        final DatabaseField schemaLookupField = new DatabaseField("TABLE_SCHEM");
                        boolean schemaMatchFound = false;
                        // Determine the probably schema for the table, this is a heuristic, so should not cause issues if wrong.
                        String qualifier = undelimitedQualifier(table);
                        if ((qualifier == null) || (qualifier.length() == 0)) {
                            qualifier = session.getDatasourcePlatform().getTableQualifier();
                            if ((qualifier == null) || (qualifier.length() == 0)) {
                                qualifier = session.getLogin().getUserName();
                                // Oracle DB DS defined in WLS does not contain user name so it's stored in platform.
                                if ((qualifier == null) || (qualifier.length() == 0)) {
                                    final DatabasePlatform platform = session.getPlatform();
                                    if (platform.supportsConnectionUserName()) {
                                        qualifier = platform.getConnectionUserName();
                                    }
                                }
                            }
                        }
                        final boolean checkSchema = (qualifier != null) && (qualifier.length() > 0);
                        for (final AbstractRecord record : columnInfo) {
                            final String fieldName = (String)record.get(columnNameLookupField);
                            if (fieldName != null && fieldName.length() > 0) {
                                final DatabaseField column = new DatabaseField(fieldName);
                                if (session.getPlatform().shouldForceFieldNamesToUpperCase()) {
                                    column.useUpperCaseForComparisons(true);
                                }
                                final String schema = (String)record.get(schemaLookupField);
                                // Check the schema as well.  Ignore columns for other schema if a schema match is found.
                                if (schemaMatchFound) {
                                    if (qualifier.equalsIgnoreCase(schema)) {
                                        columns.put(column,  record);
                                    }
                                } else {
                                    if (checkSchema) {
                                        if (qualifier.equalsIgnoreCase(schema)) {
                                            schemaMatchFound = true;
                                            // Remove unmatched columns from other schemas.
                                            columns.clear();
                                        }
                                    }
                                    // If none of the schemas match what is expected, assume what is expected is wrong, and use all columns.
                                    columns.put(column,  record);
                                }
                            }
                        }

                        //Go through each field we need to have in the table to see if it already exists
                        for (final FieldDefinition fieldDef : table.getFields()){
                            DatabaseField dbField = fieldDef.getDatabaseField();
                            if ( dbField == null ) {
                                dbField = new DatabaseField(fieldDef.getName());
                            }
                            if (columns.get(dbField)== null) {
                                //field does not exist so add it to the table
                                try {
                                    table.addFieldOnDatabase(abstractSession, fieldDef);
                                    addCheckConstraints(abstractSession, table, fieldDef);
                                } catch (final DatabaseException addFieldEx) {
                                    session.getSessionLog().log(SessionLog.FINEST,  SessionLog.DDL, "cannot_add_field_to_table", dbField.getName(), table.getFullName(), addFieldEx.getMessage());
                                    if (!shouldIgnoreDatabaseException()) {
                                        throw addFieldEx;
                                    }
                                }
                            }
                        }
                    } else if (createTableException != null) {
                        session.getSessionLog().log(SessionLog.FINEST, SessionLog.DDL, "cannot_create_table", table.getFullName(), createTableException.getMessage());
                        if (!shouldIgnoreDatabaseException()) {
                            throw createTableException;
                        }
                    }
                }
            }
        }
        createConstraints(session, schemaManager, false);

        schemaManager.createSequences();
    }

    // Adds the check constraints of a field that was added to an existing table.
    private void addCheckConstraints(AbstractSession session, TableDefinition table, FieldDefinition field) {
        if (!session.getPlatform().supportsCheckConstraints()) {
            return;
        }
        for (CheckConstraint constraint : field.getCheckConstraints()) {
            try {
                session.priviledgedExecuteNonSelectingCall(new SQLCall(table.buildAddCheckConstraint(session, constraint)));
            } catch (DatabaseException exception) {
                session.getSessionLog().log(SessionLog.FINEST, SessionLog.DDL, "cannot_add_check_constraint_to_table",
                        constraint.getName(), table.getFullName(), exception.getMessage());
                if (!shouldIgnoreDatabaseException()) {
                    throw exception;
                }
            }
        }
    }

    // The table's schema as database metadata reports it: TableDefinition.getQualifier() may be delimited.
    private static String undelimitedQualifier(TableDefinition table) {
        return table.getTable() == null ? table.getQualifier() : table.getTable().getTableQualifier();
    }

    // Reads column information from the database.
    private List<AbstractRecord> readColumnInfo(AbstractSession session, TableDefinition table) {
        String tableName = table.getTable() == null ? table.getName() : table.getTable().getName();
        boolean notUsesDelimiting = table.getTable() == null || !table.getTable().shouldUseDelimiters();

        List<AbstractRecord> columnInfo = session.getAccessor().getColumnInfo(tableName, null, session);
        if (notUsesDelimiting && (columnInfo == null || columnInfo.isEmpty()) ) {
            tableName = tableName.toUpperCase();
            columnInfo = session.getAccessor().getColumnInfo(tableName, null, session);
            if (( columnInfo == null || columnInfo.isEmpty()) ){
                tableName = tableName.toLowerCase();
                columnInfo = session.getAccessor().getColumnInfo(tableName, null, session);
            }
        }
        return columnInfo;
    }


    // Parse column information read from the database.
    private static Map<DatabaseField, AbstractRecord> parseColumnInfo(AbstractSession session,
                                                                      TableDefinition table,
                                                                      List<AbstractRecord> columnInfo) {
        // Hash the table's existing columns by name
        final Map<DatabaseField, AbstractRecord> columns = new HashMap<>(columnInfo.size());
        final DatabaseField columnNameLookupField = new DatabaseField("COLUMN_NAME");
        final DatabaseField schemaLookupField = new DatabaseField("TABLE_SCHEM");
        boolean schemaMatchFound = false;
        // Determine the probable schema for the table, this is a heuristic, so should not cause issues if wrong.
        String qualifier = undelimitedQualifier(table);
        if ((qualifier == null) || (qualifier.isEmpty())) {
            qualifier = session.getDatasourcePlatform().getTableQualifier();
            if ((qualifier == null) || (qualifier.isEmpty())) {
                qualifier = session.getLogin().getUserName();
                // Oracle DB DS defined in WLS does not contain username, so it's stored in platform.
                if ((qualifier == null) || (qualifier.isEmpty())) {
                    final DatabasePlatform platform = session.getPlatform();
                    if (platform.supportsConnectionUserName()) {
                        qualifier = platform.getConnectionUserName();
                    }
                }
            }
        }
        final boolean checkSchema = (qualifier != null) && (!qualifier.isEmpty());
        for (final AbstractRecord record : columnInfo) {
            final String fieldName = (String)record.get(columnNameLookupField);
            if (fieldName != null && !fieldName.isEmpty()) {
                final DatabaseField column = new DatabaseField(fieldName);
                if (session.getPlatform().shouldForceFieldNamesToUpperCase()) {
                    column.useUpperCaseForComparisons(true);
                }
                final String schema = (String)record.get(schemaLookupField);
                // Check the schema as well.  Ignore columns for other schema if a schema match is found.
                if (schemaMatchFound) {
                    if (qualifier.equalsIgnoreCase(schema)) {
                        columns.put(column,  record);
                    }
                } else {
                    if (checkSchema) {
                        if (qualifier.equalsIgnoreCase(schema)) {
                            schemaMatchFound = true;
                            // Remove unmatched columns from other schemas.
                            columns.clear();
                        }
                    }
                    // If none of the schemas match what is expected, assume what is expected is wrong, and use all columns.
                    columns.put(column,  record);
                }
            }
        }
        return columns;
    }

    // Run provided action for each column missing in the database.
    private static void processMissingColumns(TableDefinition table,
                                              Map<DatabaseField, AbstractRecord> columns,
                                              CheckDatabaseColumns.MissingField missingAction) {
        processColumns(table, columns, null, missingAction, null);
    }

    // Run provided action for each column missing in the database.
    // Optionally provide set of database columns not present in the TableDefinition.
    private static void processColumns(TableDefinition table,
                                       Map<DatabaseField, AbstractRecord> columns,
                                       CheckDatabaseColumns.ExistingField existingAction,
                                       CheckDatabaseColumns.MissingField missingAction,
                                       CheckDatabaseColumns.SurplusFields surplusAction) {
        // Surplus database fields if consumer was provided
        boolean isSurplusAction = surplusAction != null;
        Set<DatabaseField> surplusSet = isSurplusAction ? new HashSet<>(columns.keySet()) : null;
        // Process all fields from TableDefinition
        for (final FieldDefinition fieldDef : table.getFields()) {
            DatabaseField dbField = fieldDef.getDatabaseField();
            if (dbField == null) {
                dbField = new DatabaseField(fieldDef.getName());
            }
            // Run action for missing column
            AbstractRecord dbColumn = columns.get(dbField);
            if (dbColumn == null && missingAction != null) {
                missingAction.accept(fieldDef, dbField);
                // Handle existing column
            } else {
                // Run action for existing column
                if (existingAction != null) {
                    existingAction.accept(fieldDef, dbField, dbColumn);
                }
                // Update surplus columns set
                if (isSurplusAction) {
                    surplusSet.remove(dbField);
                }
            }
        }
        // Supply set of database columns not present in the TableDefinition when requested
        if (isSurplusAction) {
            surplusAction.accept(surplusSet);
        }
    }

    // Tables validator
    private static final class CheckDatabaseColumns {

        // Current database session
        final DatabaseSession session;
        // Run full validation when {@code true} or simple when {@code false)
        final boolean full;
        // List of missing columns
        final List<String> missingColumns;
        // List of differences found in existing columns
        final List<TableValidationException.DifferentColumns.Difference> existingColumnsDiff;
        // List of surplus columns, this set is built in processColumns method
        Set<DatabaseField> surplusFields;

        private CheckDatabaseColumns(DatabaseSession session, int size, boolean full) {
            this.session = session;
            this.full = full;
            this.missingColumns = new ArrayList<>(size);
            this.existingColumnsDiff = new LinkedList<>();
            this.surplusFields = null;
        }

        // Database columns check callback for missing column (existing in TableDefinition but not in database)
        private void addMissing(FieldDefinition fieldDefinition, DatabaseField databaseField) {
            missingColumns.add(databaseField.getName());
        }

        // Database columns check callback for column existing in both TableDefinition and the database
        private void checkExisting(FieldDefinition fieldDefinition, DatabaseField databaseField, AbstractRecord dbRecord) {
            // Existing columns validation only in full mode
            if (full) {
                FieldDefinition.DatabaseType expectedDbType = session.getPlatform().getDatabaseType(
                        fieldDefinition.getType(),
                        fieldDefinition.getTypeName());
                int dbTypeName = (int) dbRecord.get("DATA_TYPE");
                if (dbTypeName != JDBCType.valueOf(expectedDbType.name()).getVendorTypeNumber()) {
                    existingColumnsDiff.add(
                            new TableValidationException.DifferentColumns.TypeDifference(databaseField.getName(),
                                    expectedDbType.name(),
                                    String.valueOf(dbTypeName)));
                }
                // Nullable mismatch
                Nullable dbNullable = dbColumnNullable(dbRecord);
                // Check only for known definition
                if (dbNullable != Nullable.UNKNOWN) {
                    // Based on identical check in FieldDefinition#appendDBString(Writer, AbstractSession, TableDefinition, String)
                    boolean modelIsNullable = fieldDefinition.shouldAllowNull() && expectedDbType.allowNull();
                    switch (dbNullable) {
                        case NO:
                            if (modelIsNullable) {
                                existingColumnsDiff.add(
                                        new TableValidationException.DifferentColumns.NullableDifference(databaseField.getName(),
                                                true,
                                                false));
                            }
                            break;
                        case YES:
                            if (!modelIsNullable) {
                                existingColumnsDiff.add(
                                        new TableValidationException.DifferentColumns.NullableDifference(databaseField.getName(),
                                                false,
                                                true));
                            }
                            break;
                    }
                }
            }
        }

        // Database columns check callback for set of surplus fields (existing in database but not in TableDefinition)
        private void surplusColumns(Set<DatabaseField> databaseFields) {
            this.surplusFields = databaseFields;
        }

        private Set<DatabaseField> getSurplusFields() {
            return surplusFields;
        }

        private List<String> getMissingColumns() {
            return missingColumns;
        }

        private List<TableValidationException.DifferentColumns.Difference> getExistingColumnsDiff() {
            return existingColumnsDiff;
        }

        // Existing fields processing callback definition
        @FunctionalInterface
        private interface ExistingField {
            void accept(FieldDefinition fieldDefinition, DatabaseField databaseField, AbstractRecord dbRecord);
        }

        // Missing fields processing callback definition
        @FunctionalInterface
        private interface MissingField {
            void accept(FieldDefinition fieldDefinition, DatabaseField databaseField);
        }

        // Surplus fields set callback definition
        @FunctionalInterface
        private interface SurplusFields {
            void accept(Set<DatabaseField> surplusFields);
        }

        // Database column description may contain NULLABLE and/or IS_NULLABLE.
        // According to description in org.eclipse.persistence.internal.databaseaccess.DatabaseAccessor and DB manuals:
        // IS_NULLABLE: The column nullability.
        //              The value is YES if NULL values can be stored in the column, NO if not.
        // NULLABLE: The column nullability as INTEGER value as boolean.
        //           The value is 1 if NULL values can be stored in the column, 0 if not.
        // Use one of those values if present or return UNKNOWN when nothing was found.
        private Nullable dbColumnNullable(AbstractRecord dbRecord) {
            Nullable result = Nullable.parseIsNullable((String) dbRecord.get("IS_NULLABLE"));
            if (result == Nullable.UNKNOWN) {
                result = Nullable.parseNullable((Integer) dbRecord.get("NULLABLE"));
            }
            return result;
        }

        // Nullability definition of the database column
        private enum Nullable {
            UNKNOWN,
            YES,
            NO;

            // Parse IS_NULLABLE database column description
            private static Nullable parseIsNullable(String isNullable) {
                if (isNullable == null) {
                    return UNKNOWN;
                }
                return switch (isNullable.toUpperCase()) {
                    case "NO" -> NO;
                    case "YES" -> YES;
                    default -> UNKNOWN;
                };
            }

            // Parse NULLABLE database column description
            private static Nullable parseNullable(Integer nullable) {
                if (nullable == null) {
                    return UNKNOWN;
                }
                return switch (nullable) {
                    case 0 -> NO;
                    case 1 -> YES;
                    default -> UNKNOWN;
                };
            }
        }
    }
}
