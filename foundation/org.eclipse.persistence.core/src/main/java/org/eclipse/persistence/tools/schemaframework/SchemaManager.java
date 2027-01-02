/*
 * Copyright (c) 2026, 2027 Contributors to the Eclipse Foundation. All rights reserved.
 * Copyright (c) 1998, 2026 Oracle and/or its affiliates. All rights reserved.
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
//     Dies Koper - add support for creating indices on tables
//     01/11/2013-2.5 Guy Pelletier
//       - 389090: JPA 2.1 DDL Generation Support
//     02/04/2013-2.5 Guy Pelletier
//       - 389090: JPA 2.1 DDL Generation Support
//     04/12/2013-2.5 Guy Pelletier
//       - 405640: JPA 2.1 schema generation drop operation fails to include dropping defaulted fk constraints.
//     12/05/2023: Tomas Kraus
//       - New Jakarta Persistence 3.2 Features
//     12/01/2026: Doug Clarke
//       - #3076: keep creating an object when its database schema already exists, and on
//         PostgreSQL do not create a schema the catalog already shows; on PostgreSQL, run
//         schema creation, table existence checks, each object's create and drop, each
//         constraint statement, and each sequence existence check inside a caller's
//         transaction in a savepoint;
//         never drop a database schema that still holds other tables;
//         track schemas by the qualifier as the DDL spells it; on PostgreSQL, drop a
//         schema inside a savepoint, released on both paths, so a refused drop keeps the
//         caller's transaction and savepoints;
//         on MySQL and MariaDB never drop the database a schema names, directly or
//         from a drop script; on SQL Server, check a schema is empty
//         before dropping it, and keep it when that cannot be established, never drop
//         a schema inside a transaction, do not create a schema the catalog shows, and
//         inside a transaction run each statement that may fail with XACT_ABORT OFF
//         and do not drop a constraint the catalog does not show
//     12/08/2026: Doug Clarke
//       - #3076: decide the guard once per operation, and only where the guard and the DDL run on
//         the connection of the caller's transaction; otherwise run the DDL as before; keep the
//         TableDefinition and SequenceDefinition methods (and subclass overrides) where no guard
//         is needed; never throw from the external transaction check; keep a statement's own
//         failure primary over a failure to close its guard; log a SQL Server schema kept in a
//         transaction at INFO
//         (with Claude Code (Anthropic) AI assistance)
//     12/29/2026: Doug Clarke
//       - #3495: document the class and its public methods, replacing the removed user guide page
//         (with Claude Code (Anthropic) AI assistance)
package org.eclipse.persistence.tools.schemaframework;

import java.io.FileWriter;
import java.io.IOException;
import java.io.StringWriter;
import java.io.Writer;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;

import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.exceptions.DatabaseException;
import org.eclipse.persistence.exceptions.EclipseLinkException;
import org.eclipse.persistence.exceptions.ValidationException;
import org.eclipse.persistence.internal.databaseaccess.DatabaseAccessor;
import org.eclipse.persistence.internal.helper.DatabaseTable;
import org.eclipse.persistence.internal.databaseaccess.Platform;
import org.eclipse.persistence.internal.helper.SQLIdentifiers;
import org.eclipse.persistence.internal.sequencing.Sequencing;
import org.eclipse.persistence.internal.sessions.AbstractRecord;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.internal.sessions.DatabaseSessionImpl;
import org.eclipse.persistence.logging.SessionLog;
import org.eclipse.persistence.queries.SQLCall;
import org.eclipse.persistence.queries.ValueReadQuery;
import org.eclipse.persistence.sequencing.DefaultSequence;
import org.eclipse.persistence.sequencing.NativeSequence;
import org.eclipse.persistence.sequencing.Sequence;
import org.eclipse.persistence.sequencing.TableSequence;
import org.eclipse.persistence.sequencing.UnaryTableSequence;
import org.eclipse.persistence.sessions.DatabaseSession;
import org.eclipse.persistence.transaction.AbstractTransactionController;

/**
 * <p>
 * <b>Purpose</b>: Create, drop, replace, extend, empty and validate database objects (tables, constraints,
 * sequences, views, stored procedures and database schemas) for a {@link DatabaseSession}, either directly on
 * the database or as DDL written to files or writers.
 * <p>
 * Jakarta Persistence applications normally use {@code jakarta.persistence.SchemaManager}, which
 * {@code EntityManagerFactory.getSchemaManager()} returns, or the schema generation persistence unit properties.
 * EclipseLink implements both with this class. Use this class directly with a native EclipseLink
 * {@link DatabaseSession}, or to work with individual database objects.
 *
 * <h2>Default tables</h2>
 * The {@code ...DefaultTables} methods work on every table, constraint and sequence that the session's project
 * maps. They build a {@link TableCreator} from the project with {@link DefaultTableGenerator}, keep it for the
 * life of this schema manager, and log any {@link DatabaseException} at {@code FINEST} instead of throwing it:
 * <ul>
 * <li>{@link #createDefaultTables(boolean)} creates the tables that do not exist yet, with their constraints, and
 * the sequences. Existing tables are left as they are.
 * <li>{@link #dropDefaultTables()} drops the constraints, the tables and the sequences. How a table sequence is
 * dropped depends on whether its table is named explicitly (see "Sequence tables" below).
 * <li>{@link #replaceDefaultTables()} drops and creates the tables, so all their rows are lost. Sequences are
 * created if missing. For existing counters, see "Sequence tables" below.
 * <li>{@link #extendDefaultTables(boolean)} creates missing tables and adds missing columns to existing ones.
 * Columns are never removed or changed.
 * <li>{@link #truncateDefaultTables(boolean)} empties the tables, and keeps the tables and sequence counters.
 * <li>{@link #validateDefaultTables(Consumer, boolean, boolean)} compares the tables with the database.
 * </ul>
 * The {@code generateFKConstraints} parameter says whether foreign key constraints are generated from the
 * mappings. The table creator is built on the first call and reused, so the value passed first applies to later
 * calls on the same schema manager.
 *
 * <h2>Sequence tables</h2>
 * A table sequence keeps its counter in a row of a sequence table. Which rows a drop or replace removes depends on
 * how the table is named:
 * <ul>
 * <li>The project's default sequence table, and a table sequence whose table is not named explicitly, are an
 * implicit store that other projects and applications may share. {@link #dropDefaultTables()} deletes only the
 * project's own rows and keeps the table. With database schemas dropped too (see below), this also applies to a
 * sequence that names only a schema.
 * <li>A table that a sequence names explicitly ({@link org.eclipse.persistence.sequencing.TableSequence#setTableDeclaredInSchema(boolean)
 * setTableDeclaredInSchema(true)}, as for {@code @TableGenerator(table = "...")} in Jakarta Persistence) belongs to
 * the project. {@link #dropDefaultTables()} drops it, with every row in it, including the rows of other
 * sequences that share it. This does not depend on {@link #setCreateDatabaseSchemas(boolean)}.
 * </ul>
 * The sequence settings apply to tables used only for sequencing. If a descriptor also maps the table,
 * a drop or replacement can remove it as an ordinary mapped table, including every generator row.
 * <p>
 * {@link #replaceDefaultTables()} creates missing sequences and keeps existing counters in sequence-only
 * tables. Passing {@code false} for {@code createSequenceTables} replaces the tables themselves, losing
 * all rows, including counters used by other applications.
 * <p>
 * With {@code createSequenceTables = true} and {@code createSequences = false}, a live replacement
 * normally resets just the generator's row. A generated drop script can instead drop an explicitly
 * named table. With {@link #setCreateDatabaseSchemas(boolean) setCreateDatabaseSchemas(true)}, a live
 * replacement can also drop a schema-qualified, explicitly named table and leave it missing.
 *
 * <h2>Writing DDL instead of running it</h2>
 * By default every statement runs on the database. After {@link #outputDDLToWriter(Writer)},
 * {@link #outputDDLToFile(String)}, or the separate create and drop variants
 * ({@link #outputCreateDDLToWriter(Writer)}, {@link #outputDropDDLToWriter(Writer)},
 * {@link #outputCreateDDLToFile(String)}, {@link #outputDropDDLToFile(String)}), the create and drop statements are
 * written there instead. Drop statements go to the create writer when no drop writer is set. Call
 * {@link #closeDDLWriter()} when done, and {@link #outputDDLToDatabase()} to go back to the database.
 * <p>
 * Only some operations follow the writers, so check before scripting a change to a live database:
 * <ul>
 * <li>Set a create writer, or a combined one, whenever you set a drop writer. With only a drop writer, create
 * statements have no writer and run on the database: {@link #createObject(DatabaseObjectDefinition)} creates
 * the object, although {@link #shouldWriteToDatabase()} returns {@code false}. The example below sets both.
 * <li>With {@link #FAST_TABLE_CREATOR} set, {@link #replaceObject(DatabaseObjectDefinition)} runs
 * {@code DELETE FROM} on the database even when a writer is set.
 * <li>{@link #extendDefaultTables(boolean)} cannot read the database while writing, so the script holds
 * {@code CREATE TABLE} statements for every table, not {@code ALTER TABLE} statements for the missing columns.
 * <li>{@link #truncateDefaultTables(boolean)} and {@link #validateDefaultTables(Consumer, boolean, boolean)}
 * read and change the database even when a writer is set, so call them on a schema manager without one.
 * </ul>
 *
 * <h2>Database schemas</h2>
 * With {@link #setCreateDatabaseSchemas(boolean) setCreateDatabaseSchemas(true)}, creating an object also creates
 * the database schema that its table qualifier names, and dropping objects collects their schemas, which
 * {@link #dropDefaultTables()} and {@link #replaceDefaultTables()} then drop after the tables. A schema is only
 * dropped when it is empty. On MySQL and MariaDB, where a schema is a whole database, the database is never
 * dropped. On SQL Server a schema is not dropped inside a transaction. The collected schemas stay in this schema
 * manager, so use a new instance for each create or drop.
 *
 * <h2>Transactions</h2>
 * Run schema operations outside a transaction where possible: they issue statements that may fail, such as a
 * check that a table exists, and databases differ in what a failed or successful DDL statement does to an open
 * transaction. Inside the session's own transaction on PostgreSQL and SQL Server, the statements that routinely
 * fail are isolated (with savepoints on PostgreSQL), so the caller's earlier work is kept. See "Schema operations
 * and transactions" under {@code eclipselink.ddl-generation} in the persistence property reference for each
 * database.
 *
 * <h2>Individual objects</h2>
 * {@link #createObject(DatabaseObjectDefinition)}, {@link #dropObject(DatabaseObjectDefinition)},
 * {@link #replaceObject(DatabaseObjectDefinition)}, {@link #createConstraints(TableDefinition)} and
 * {@link #dropConstraints(TableDefinition)} work on one {@link TableDefinition}, {@link ViewDefinition},
 * {@link SequenceDefinition}, {@link StoredProcedureDefinition} or other definition. Unlike the
 * {@code ...DefaultTables} methods they throw a {@link DatabaseException} when a statement fails, except
 * {@code replaceObject}, which ignores a failed drop. To create or drop several tables in dependency order, add
 * them to a {@link TableCreator}.
 *
 * <p>
 * A schema manager keeps state between calls (writers, the default table creator, collected schemas), so it must
 * not be shared between threads.
 *
 * <p>
 * <b>Example</b>: create the tables of a native project, and write the DDL of the same project to scripts.
 * <pre>{@code
 * DatabaseSession session = project.createDatabaseSession();
 * session.login();
 *
 * // Drop and create every mapped table, constraint and sequence.
 * new SchemaManager(session).replaceDefaultTables();
 *
 * // Write the drop and create statements to files, without changing the database.
 * SchemaManager scripts = new SchemaManager(session);
 * scripts.outputCreateDDLToFile("create.sql");
 * scripts.outputDropDDLToFile("drop.sql");
 * scripts.replaceDefaultTables();
 * scripts.closeDDLWriter();
 * }</pre>
 *
 * @see TableCreator
 * @see TableDefinition
 * @see DefaultTableGenerator
 */
public class SchemaManager {
    protected DatabaseSessionImpl session;
    protected Writer createSchemaWriter;
    protected Writer dropSchemaWriter;
    protected boolean createSQLFiles = true; //if true, schema writer will add terminator string.
    protected TableCreator defaultTableCreator;

    /**
     * When {@code true}, {@link #replaceObject(DatabaseObjectDefinition)} deletes all the rows of a table instead of
     * dropping and creating it, and sequences are not created or replaced. The {@code DELETE} always runs on the
     * database, also when DDL is written to a file or writer. Meant for test suites that recreate the same tables
     * many times. This is a global setting for all schema managers; the default is {@code false}.
     */
    public static boolean FAST_TABLE_CREATOR = false;

    /**
     * When {@code true} (the default), {@link TableCreator#dropTables(DatabaseSession)} tries tables that fail to drop
     * again, up to five passes, when it ignores database exceptions. This is a global setting for all schema
     * managers.
     */
    public static boolean FORCE_DROP = true;

    /** Flag to determine if database schemas should be created during DDL generation */
    protected boolean createDatabaseSchemas = false;
    protected Set<String> createdDatabaseSchemas = new HashSet<>();
    protected Set<String> createdDatabaseSchemasOnDatabase = new HashSet<>();
    protected Map<String, DatabaseObjectDefinition> dropDatabaseSchemas = new HashMap<>();

    /**
     * INTERNAL:
     * Create a schema manager for the session.
     */
    public SchemaManager(DatabaseSessionImpl session) {
        this.session = session;
    }

    /**
     * Create a schema manager for the session. The session must be logged in for any operation that runs on the
     * database. Statements run on the database until a writer or file is set.
     *
     * @param session the session whose project and database platform the schema manager uses
     */
    public SchemaManager(DatabaseSession session) {
        this((DatabaseSessionImpl)session);
    }

    protected Writer getDropSchemaWriter() {
        return (dropSchemaWriter == null) ? createSchemaWriter : dropSchemaWriter;
    }

    /**
     * PUBLIC: If the schema manager is writing to a writer, append this string
     * to that writer.
     */
    public void appendToDDLWriter(String stringToWrite) {
        // If this method is called, we know that it is the old case, and
        // it would not matter which schemaWriter we use as both the
        // create and drop schemaWriters are essentially the same.
        // So just pick one.
        appendToDDLWriter(createSchemaWriter, stringToWrite);
    }

    public void appendToDDLWriter(Writer schemaWriter, String stringToWrite) {
        if (schemaWriter == null) {
            return; //do nothing.  Ignore append request
        }

        try {
            schemaWriter.write(stringToWrite);
            schemaWriter.flush();
        } catch (IOException ioException) {
            throw ValidationException.fileError(ioException);
        }
    }

    /**
     * INTERNAL:
     * builds the field names based on the type read in from the builder
     */
    public void buildFieldTypes(TableDefinition tableDef) {
        tableDef.buildFieldTypes(getSession());
    }

    /**
     * Flush and close the create and drop writers, if any. Afterwards the schema manager runs statements on the
     * database again.
     */
    public void closeDDLWriter() {
        closeDDLWriter(createSchemaWriter);
        closeDDLWriter(dropSchemaWriter);
        createSchemaWriter = null;
        dropSchemaWriter = null;
    }

    public void closeDDLWriter(Writer schemaWriter) {
        if (schemaWriter == null) {
            return;
        }

        try {
            schemaWriter.flush();
            schemaWriter.close();
        } catch (IOException ioException) {
            throw ValidationException.fileError(ioException);
        }
    }

    /**
     * INTERNAL:
     * Called when dropping tables. Will build a map of those schemas (and a
     * table that references it) that should be dropped.
     */
    protected void collectDatabaseSchemasForDrop(DatabaseObjectDefinition databaseObjectDefinition) {
        if (createDatabaseSchemas && databaseObjectDefinition.hasDatabaseSchema()) {
            String key = databaseSchemaKey(databaseObjectDefinition);
            if (! dropDatabaseSchemas.containsKey(key)) {
                dropDatabaseSchemas.put(key, databaseObjectDefinition);
            }
        }
    }

    // Schemas are tracked by the qualifier as the DDL spells it, so a delimited "Mixed" and an
    // undelimited Mixed, which are different schemas, are both dropped. The schema of a sequence is spelled that way
    // already, and its qualifier can name just the catalog, which its schema shares with others.
    private static String databaseSchemaKey(DatabaseObjectDefinition databaseObjectDefinition) {
        String qualifier = databaseObjectDefinition.getQualifier();
        return qualifier == null || qualifier.isEmpty() || databaseObjectDefinition instanceof SequenceDefinition
                ? databaseObjectDefinition.getDatabaseSchema() : qualifier;
    }

    /**
     * Create the unique and foreign key constraints of a table, after the tables they refer to exist.
     *
     * @param tableDefinition the table whose constraints to create
     * @throws EclipseLinkException if a statement fails
     */
    public void createConstraints(TableDefinition tableDefinition) throws EclipseLinkException {
        boolean usesBatchWriting = false;

        if (getSession().getPlatform().usesBatchWriting()) {
            usesBatchWriting = true;
            getSession().getPlatform().setUsesBatchWriting(false);
        }

        try {
            if (shouldWriteToDatabase()) {
                inOperation(() -> createConstraintsOnDatabase(tableDefinition));
            } else {
                tableDefinition.setCreateSQLFiles(createSQLFiles);
                tableDefinition.createConstraints(getSession(), createSchemaWriter);
            }
        } finally {
            if (usesBatchWriting) {
                getSession().getPlatform().setUsesBatchWriting(true);
            }
        }
    }

    void createUniqueConstraints(TableDefinition tableDefinition) throws EclipseLinkException {
        if (shouldWriteToDatabase()) {
            inOperation(() -> createUniqueConstraintsOnDatabase(tableDefinition));
        } else {
            tableDefinition.setCreateSQLFiles(createSQLFiles);
            tableDefinition.createUniqueConstraints(getSession(), createSchemaWriter);
        }
    }

    void createForeignConstraints(TableDefinition tableDefinition) throws EclipseLinkException {
        if (shouldWriteToDatabase()) {
            inOperation(() -> createForeignConstraintsOnDatabase(tableDefinition));
        } else {
            tableDefinition.setCreateSQLFiles(createSQLFiles);
            tableDefinition.createForeignConstraints(getSession(), createSchemaWriter);
        }
    }

    /**
     * Create one database object, such as a table, view, sequence or stored procedure, or write its DDL. A table
     * is created with its primary key and indexes, but without its foreign key constraints (see
     * {@link #createConstraints(TableDefinition)}). With {@link #setCreateDatabaseSchemas(boolean)
     * setCreateDatabaseSchemas(true)}, the object's database schema is created first, if needed. The DDL goes to
     * the create writer if one is set; with only a drop writer set, the object is created on the database.
     *
     * @param databaseObjectDefinition the object to create
     * @throws EclipseLinkException if a statement fails, for example because the object already exists
     */
    public void createObject(DatabaseObjectDefinition databaseObjectDefinition) throws EclipseLinkException {
        boolean usesBatchWriting = false;

        if (getSession().getPlatform().usesBatchWriting()) {
            usesBatchWriting = true;
            getSession().getPlatform().setUsesBatchWriting(false);
        }

        try {
            if (shouldWriteToDatabase()) {
                // Check if we should create a database schema for this
                // database object definition on the database. It is only
                // create once and for the first database object definition
                // that references it.
                inOperation(() -> {
                    if (shouldCreateDatabaseSchema(databaseObjectDefinition, createdDatabaseSchemasOnDatabase)) {
                        createDatabaseSchemaOnDatabase(databaseObjectDefinition);
                    }

                    if (databaseObjectDefinition instanceof SequenceDefinition sequenceDefinition) {
                        createSequenceOnDatabase(sequenceDefinition);
                    } else {
                        guarded(() -> databaseObjectDefinition.createOnDatabase(getSession()));
                    }
                });
            } else {
                // Check if we should create a database schema for this
                // database object definition on the database. It is only
                // create once and for the first database object definition
                // that references it.
                if (shouldCreateDatabaseSchema(databaseObjectDefinition, createdDatabaseSchemas)) {
                    databaseObjectDefinition.createDatabaseSchema(getSession(), createSchemaWriter, createdDatabaseSchemas);
                    appendToDDLWriter(createSchemaWriter, "\n");
                }

                databaseObjectDefinition.createObject(getSession(), createSchemaWriter);
                if (createSQLFiles){
                    this.appendToDDLWriter(createSchemaWriter, getSession().getPlatform().getStoredProcedureTerminationToken());
                }
                this.appendToDDLWriter(createSchemaWriter, "\n");
            }
            databaseObjectDefinition.postCreateObject(getSession(), createSchemaWriter, createSQLFiles);
        } finally {
            if (usesBatchWriting) {
                getSession().getPlatform().setUsesBatchWriting(true);
            }
        }
    }

    /**
     * Create the sequences of all the descriptors that use sequencing: sequence tables and their rows, or the
     * database's sequence objects. Sequences that exist are kept with their current values. Failures are ignored.
     */
    public void createSequences() throws EclipseLinkException {
        createOrReplaceSequences(true);
    }

    /**
     * Set whether creating an object also creates the database schema that its table qualifier names, and whether
     * dropping objects also drops their schemas. The default is {@code false}. See the class comment for when a
     * schema is kept.
     *
     * @param createDatabaseSchemas {@code true} to create and drop database schemas
     */
    public void setCreateDatabaseSchemas(boolean createDatabaseSchemas) {
        this.createDatabaseSchemas = createDatabaseSchemas;
    }

    /**
     * Set whether DDL written to a writer or file ends each statement with the platform's statement terminator
     * (such as {@code ;}). The default is {@code true}.
     *
     * @param genFlag {@code true} to write terminators
     */
    public void setCreateSQLFiles(boolean genFlag) {
        this.createSQLFiles = genFlag;
    }

    /**
     * Drop and create again the sequences of all the descriptors that use sequencing, which resets them to their
     * initial values. Failures are ignored.
     */
    public void replaceSequences() throws EclipseLinkException {
        createOrReplaceSequences(false);
    }

    /**
     * Common implementor for createSequence and replaceSequence
     * @param create - true to create the sequences, false to replace them (dropped then create)
     */
    protected void createOrReplaceSequences(boolean create) throws EclipseLinkException {
        createOrReplaceSequences(create, create);
    }

    /**
     * Common implementor for createSequence and replaceSequence, distinguishes between sequence tables and sequence objects
     * @param createSequenceTables - true to create the sequences tables, false to replace them (dropped then create)
     * @param createSequences - true to create the sequences objects, false to replace them (dropped then create)
     */
    protected void createOrReplaceSequences(boolean createSequenceTables, boolean createSequences) throws EclipseLinkException {
        // PERF: Allow a special "fast" flag to be set on the session causes a delete from the table instead of a replace.
        boolean fast = FAST_TABLE_CREATOR;
        if (fast) {
            // Assume sequences already created.
            return;
        }

        inOperation(() -> processSequenceDefinitions(createSequenceTables, createSequences, true));
    }

    /**
     * This will drop the database schemas if managing the database schemas.
     */
    protected void dropSequences() {
        inOperation(() -> processSequenceDefinitions(false, false, false));
    }

    /**
     * Method creates database tables/objects. If create is true, it will
     * attempt to create the object and silently ignore exceptions. If create
     * is false, it will drop the object ignoring any exceptions, then create
     * it if the replace flag is true (otherwise a drop only).
     *
     * @param definition - the sequence definition
     * @param createTables - true if table sequence table definitions should be created.
     * @param createSequences - true if the sequence definition should be created,
     *        false if it should be dropped.
     * @param replace - true if table definitions and sequence definitions should be replaced.
     */
    protected void processSequenceDefinition(SequenceDefinition definition, final boolean createTables, final boolean createSequences, final boolean replace, Set<String> createdTableNames, Set<String> droppedTableNames) throws EclipseLinkException {
        try {
            // Handle the table definitions first.
            if (definition.isTableSequenceDefinition()) {
                TableDefinition tableDefinition = definition.buildTableDefinition();
                // Check that we haven't already created the table.
                if (! createdTableNames.contains(tableDefinition.getFullName())) {
                    createdTableNames.add(tableDefinition.getFullName());

                    if (createTables) {
                        // Script generation must not query the database or affect a caller's transaction.
                        // Actual database creation still checks whether the table already exists.
                        if (!shouldWriteToDatabase() || !checkTableExists(tableDefinition)) {
                            createObject(tableDefinition);
                        }
                    } else {
                        // Don't check exists since if writing to scripts only with no connection,
                        // we'll never write the sql out. When executing to the database, the drop
                        // will fail and we'll ignore it. Note: TableSequenceDefinition's will drop
                        // their table definitions as needed (i.e.) when the jpa create database
                        // schemas flag is set and the table definition has a schema. Otherwise,
                        // we should not drop sequence tables since they may be re-used across
                        // persistence units (default behavior right now).
                        if (replace) {
                            dropObject(tableDefinition);
                            createObject(tableDefinition);
                        }
                    }
                }
            }
        } catch (DatabaseException exception) {
            // ignore any database exceptions here and keep going.
        }

        // Handle the sequence objects second.
        try {
            if (createSequences) {
                createObject(definition);
            } else {
                try {
                    // If the sequence definition has and will drop a table definition, then check
                    // if we have already dropped it. Table definitions are dropped as a whole if
                    // they have a schema name and the jpa create database schemas flag is set to true.
                    if (definition.isTableSequenceDefinition()) {
                        if (((TableSequenceDefinition) definition).shouldDropTableDefinition()) {
                            String tableDefinitionTableName = ((TableSequenceDefinition) definition).getSequenceTableName();

                            // If we have already dropped it, move on, otherwise drop it!
                            if (droppedTableNames.contains(tableDefinitionTableName)) {
                                return; // cut out early, we've already seen this table.
                            } else {
                                droppedTableNames.add(tableDefinitionTableName);
                            }
                        }
                    }

                    dropObject(definition);
                } catch (DatabaseException exception) {
                    // Ignore table not found for first creation
                }

                // Drop only scripts we don't want to replace.
                if (replace) {
                    createObject(definition);
                }
            }
        } catch (Exception exception) {
            // ignore any database exceptions here and keep chugging
        }
    }

    /**
     * Common implementor for createSequence and replaceSequence, distinguishes between sequence tables and sequence objects
     * @param createSequenceTables - true to create the sequences tables, false to replace them (dropped then create)
     * @param createSequences - true to create the sequences objects, false to replace them (dropped then create)
     * @param replaceSequences - true to actually replace, false to drop only.
     */
    protected void processSequenceDefinitions(boolean createSequenceTables, boolean createSequences, boolean replaceSequences) throws EclipseLinkException {
        Sequencing sequencing = getSession().getSequencing();

        // Not required on Sybase native etc.
        if (sequencing != null && sequencing.whenShouldAcquireValueForAll() != Sequencing.AFTER_INSERT) {
            // Build the sequence definitions.
            Set<SequenceDefinition> sequenceDefinitions = buildSequenceDefinitions();

            // Now process the sequence definitions.
            // CR 3870467, do not log stack
            boolean shouldLogExceptionStackTrace = session.getSessionLog().shouldLogExceptionStackTrace();
            session.getSessionLog().setShouldLogExceptionStackTrace(false);
            Set<String> createdSequenceTableNames = new HashSet<>();
            Set<String> droppedSequenceTableNames = new HashSet<>();

            // An explicit JPA generator table belongs to the mapped schema. Its DROP
            // covers every generator row in that table, including implicit and native ones.
            boolean dropSchema = !createSequences && (!replaceSequences || (createSequenceTables && !shouldWriteToDatabase()));
            boolean droppedMappedSchema = dropSchema && dropMappedSequenceSchema(sequenceDefinitions);
            if (!droppedMappedSchema || replaceSequences) {
                for (SequenceDefinition sequenceDefinition : sequenceDefinitions) {
                    processSequenceDefinition(sequenceDefinition, createSequenceTables, createSequences || droppedMappedSchema,
                            replaceSequences, createdSequenceTableNames, droppedSequenceTableNames);
                }
            }

            // Set the log stack trace flag back.
            session.getSessionLog().setShouldLogExceptionStackTrace(shouldLogExceptionStackTrace);
        }
    }

    private boolean dropMappedSequenceSchema(Set<SequenceDefinition> definitions) {
        Map<String, TableSequenceDefinition> mappedTables = new HashMap<>();
        for (SequenceDefinition definition : definitions) {
            if (definition instanceof TableSequenceDefinition table && table.tableDeclaredInSchema) {
                mappedTables.putIfAbsent(table.getSequenceTableQualifiedName(), table);
            }
        }
        if (!shouldWriteToDatabase() && !mappedTables.isEmpty()) {
            // An offline script cannot infer a connection's default schema or identifier
            // policy. Retain row-level cleanup when different declarations could alias.
            List<TableSequenceDefinition> declarations = List.copyOf(mappedTables.values());
            mappedTables.values().removeIf(table -> declarations.stream().anyMatch(other -> table != other
                    && sequenceTablesMayAlias(table, other)));
            for (SequenceDefinition definition : definitions) {
                if (definition instanceof TableSequenceDefinition table && table.deleteSchema
                        && declarations.stream().anyMatch(other -> sequenceTablesMayAlias(table, other))) {
                    table.deleteSchema = false; // The per-sequence operation must delete just this row.
                }
            }
        }
        if (mappedTables.isEmpty()) {
            return false;
        }
        // An unqualified name or a different unquoted spelling may resolve to the
        // same table. Delete any remaining sequence rows while their tables still exist.
        Set<String> processedTables = new HashSet<>();
        Set<String> droppedTables = new HashSet<>();
        for (SequenceDefinition definition : definitions) {
            if (!(definition instanceof TableSequenceDefinition table) || !mappedTables.containsKey(table.getSequenceTableQualifiedName())) {
                processSequenceDefinition(definition, false, false, false, processedTables, droppedTables);
            }
        }
        for (TableSequenceDefinition table : mappedTables.values()) {
            try {
                dropObject(table.buildTableDefinition());
            } catch (DatabaseException ignored) {
                // An initial schema drop can encounter tables which do not exist yet.
            }
        }
        return true;
    }

    private boolean sequenceTablesMayAlias(TableSequenceDefinition first, TableSequenceDefinition second) {
        return sequenceIdentifiersMayAlias(first.getSequenceTableName(), second.getSequenceTableName())
                && (first.getSequenceTableQualifier().isEmpty() || second.getSequenceTableQualifier().isEmpty()
                    || sequenceIdentifiersMayAlias(first.getSequenceTableQualifier(), second.getSequenceTableQualifier()));
    }

    /**
     * INTERNAL:
     * Whether a mapped table is, or may be, a table that holds the counters of one of the given sequences.
     * The names are compared as the SQL has them, one identifier at a time from the table name back, because the
     * schema may be part of the name of a unary sequence, and only one of the names may have a catalog. A schema or
     * catalog that one of them lacks may be the connection's default, so it matches any. Identifiers are compared
     * the way {@link #sequenceTablesMayAlias} compares two sequence tables: an undelimited name matches any
     * spelling of it. When in doubt the table counts as a sequence table, because emptying it would lose the
     * counters.
     */
    boolean mayBeSequenceTable(TableDefinition table, Collection<SequenceDefinition> sequences) {
        List<String> mapped = identifiers(table.getQualifier(), table.getName());
        for (SequenceDefinition sequence : sequences) {
            if (sequence instanceof TableSequenceDefinition sequenceTable && sequenceTable.getSequenceTableName() != null
                    && identifiersMayAlias(mapped,
                            identifiers(sequenceTable.getSequenceTableQualifier(), sequenceTable.getSequenceTableName()))) {
                return true;
            }
        }
        return false;
    }

    private boolean identifiersMayAlias(List<String> first, List<String> second) {
        for (int i = 1; i <= Math.min(first.size(), second.size()); i++) {
            String left = first.get(first.size() - i);
            String right = second.get(second.size() - i);
            // SQL Server accepts an empty schema, as in catalog..table
            boolean isDefault = i > 1 && (left.isEmpty() || right.isEmpty());
            if (!isDefault && !sequenceIdentifiersMayAlias(left, right)) {
                return false;
            }
        }
        return true;
    }

    /**
     * Split a table name, as it is written in SQL, into its catalog, schema and table identifiers. A dot inside a
     * delimited identifier does not separate. Delimited identifiers are returned with the platform's delimiters.
     */
    private List<String> identifiers(String qualifier, String name) {
        List<String> identifiers = SQLIdentifiers.split(qualifier == null || qualifier.isEmpty() ? name : qualifier + "." + name);
        identifiers.replaceAll(identifier -> SQLIdentifiers.withDelimitersOf(getSession().getPlatform(), identifier));
        return identifiers;
    }

    /**
     * The part of a table name, as it is written in SQL, that names its schema, with the catalog if it has one.
     * Empty if the name has no schema.
     */
    static String schemaOf(String sqlName) {
        List<String> identifiers = SQLIdentifiers.split(sqlName);
        int schemaEnd = identifiers.size() - 1;
        return schemaEnd == 0 || identifiers.get(schemaEnd - 1).isEmpty()
                ? "" : String.join(".", identifiers.subList(0, schemaEnd));
    }

    /**
     * INTERNAL:
     * The definitions of the sequences that the descriptors use, or none if the session has no sequencing.
     */
    Set<SequenceDefinition> buildSequenceDefinitionsInUse() {
        if (getSession().getSequencing() == null) {
            return Set.of();
        }
        Set<SequenceDefinition> definitions = new HashSet<>(buildSequenceDefinitions());
        for (ClassDescriptor descriptor : getSession().getDescriptors().values()) {
            if (descriptor.usesSequenceNumbers()) {
                String name = descriptor.getSequenceNumberName();
                var platform = getSession().getDatasourcePlatform();
                SequenceDefinition delegate = buildDelegateSequenceDefinition(
                        name == null ? platform.getDefaultSequence() : platform.getSequence(name));
                if (delegate != null) {
                    definitions.add(delegate);
                }
            }
        }
        return definitions;
    }

    /**
     * INTERNAL:
     * The definition of the table sequence that a native sequence delegates to where the platform does not support
     * native sequences, or null. {@link #buildSequenceDefinition} has no definition for such a sequence.
     */
    SequenceDefinition buildDelegateSequenceDefinition(Sequence sequence) {
        Sequence defaultSequence = getDefaultSequenceOrNull(sequence);
        return (defaultSequence == null ? sequence : defaultSequence) instanceof NativeSequence nativeSequence
                && nativeSequence.hasDelegateSequence()
                ? buildSequenceDefinition(nativeSequence.getDelegateSequence()) : null;
    }

    private boolean sequenceIdentifiersMayAlias(String first, String second) {
        if (first.equals(second)) {
            return true;
        }
        var platform = getSession().getPlatform();
        DatabaseTable left = new DatabaseTable();
        DatabaseTable right = new DatabaseTable();
        left.setName(first, platform.getStartDelimiter(), platform.getEndDelimiter());
        right.setName(second, platform.getStartDelimiter(), platform.getEndDelimiter());
        if (left.shouldUseDelimiters() && right.shouldUseDelimiters()
                && (platform.isPostgreSQL() || platform.isOracle() || platform.isDB2() || platform.isDerby())) {
            return left.getName().equals(right.getName());
        }
        return left.getName().equalsIgnoreCase(right.getName());
    }

    /**
     * INTERNAL:
     * Build the sequence definitions.
     */
    protected Set<SequenceDefinition> buildSequenceDefinitions() {
        // Remember the processed - to handle each sequence just once.
        Set<String> processedSequenceNames = new HashSet<>();
        Set<SequenceDefinition> sequenceDefinitions = new HashSet<>();

        for (ClassDescriptor descriptor : getSession().getDescriptors().values()) {
            if (descriptor.usesSequenceNumbers()) {
                String seqName = descriptor.getSequenceNumberName();

                if (seqName == null) {
                    seqName = getSession().getDatasourcePlatform().getDefaultSequence().getName();
                }

                if (! processedSequenceNames.contains(seqName)) {
                    processedSequenceNames.add(seqName);

                    Sequence sequence = getSession().getDatasourcePlatform().getSequence(seqName);
                    SequenceDefinition sequenceDefinition = buildSequenceDefinition(sequence);

                    if (sequenceDefinition != null) {
                        sequenceDefinitions.add(sequenceDefinition);
                    }
                }
            }
        }

        return sequenceDefinitions;
    }

    /**
     * Check if the table exists by issuing a query.
     * @param table database table meta-data
     * @param suppressLogging whether to suppress logging during query execution
     * @return value of {@code true} if given table exists or {@code false} otherwise
     */
    public boolean checkTableExists(TableDefinition table, final boolean suppressLogging) {
        // The check queries the table, which fails when it is missing. Inside a caller's transaction that
        // failure must not roll the transaction back (see guardedCheck()). Logging is restored before the guard
        // is closed, so that the statements closing it are logged like those opening it.
        return inOperation(() -> {
            final boolean loggingOff = session.isLoggingOff();
            return guardedCheck(() -> {
                try {
                    return session.getPlatform().checkTableExists(session, table, suppressLogging);
                } finally {
                    session.setLoggingOff(loggingOff);
                }
            });
        });
    }

    /**
     * Check if the table exists by issuing a query.
     * Logging is suppressed during query execution.
     * @param table database table meta-data
     * @return value of {@code true} if given table exists or {@code false} otherwise
     */
    public boolean checkTableExists(TableDefinition table) {
        return checkTableExists(table, true);
    }

    protected SequenceDefinition buildSequenceDefinition(Sequence sequence) {
        if (sequence.shouldAcquireValueAfterInsert()) {
            return null;
        }
        Sequence defaultSequence = getDefaultSequenceOrNull(sequence);
        if (sequence.isTable() || (defaultSequence != null && defaultSequence.isTable())) {
            TableSequenceDefinition definition = initSequenceDefinition(new TableSequenceDefinition(sequence.getName(), createDatabaseSchemas), sequence);
            TableSequence ts = sequence.isTable() ? (TableSequence) sequence : (TableSequence) defaultSequence;
            if (sequence.isTable()) {
                definition.setInitialCounterValue(ts.getInitialCounterValue());
                definition.tableDeclaredInSchema = ts.isTableDeclaredInSchema();
            }
            definition.setSequenceTableName(ts.getTableName());
            definition.setSequenceTableQualifier(ts.getQualifier());
            definition.setSequenceNameFieldName(ts.getNameFieldName());
            definition.setSequenceCounterFieldName(ts.getCounterFieldName());
            definition.setSequenceTableIndexes(ts.getTableIndexes());
            definition.setSequenceTableCheckConstraints(getNamedCheckConstraints(ts.getTable()));
            definition.setSequenceTableCreationSuffix(ts.getTable().getCreationSuffix());
            return definition;
        } else if (sequence.isUnaryTable() || (defaultSequence != null && defaultSequence.isUnaryTable())) {
            UnaryTableSequenceDefinition definition = initSequenceDefinition(new UnaryTableSequenceDefinition(sequence.getName(), createDatabaseSchemas), sequence);
            UnaryTableSequence ut = sequence.isUnaryTable() ? (UnaryTableSequence) sequence : (UnaryTableSequence) defaultSequence;
            // The table has the name of the sequence itself, also when it refers to a unary default sequence.
            definition.setSequenceTableName(sequence.getName());
            definition.setSequenceTableQualifier(ut.getQualifier());
            definition.setSequenceCounterFieldName(ut.getCounterFieldName());
            return definition;
        } else if (sequence.isNative() || (defaultSequence != null && defaultSequence.isNative())) {
            NativeSequence nativeSequence = sequence.isNative() ? (NativeSequence) sequence : (NativeSequence) defaultSequence;
            if (nativeSequence.hasDelegateSequence()) {
                return buildSequenceDefinition(((NativeSequence)sequence).getDelegateSequence());
            }
            Platform platform = getSession().getPlatform();
            SequenceObjectDefinition definition = initSequenceDefinition(
                    new SequenceObjectDefinition(SQLIdentifiers.withPlatformDelimiters(platform, sequence.getName())), sequence);
            definition.setQualifier(nativeSequence.hasOwnQualifier(sequence.getName())
                    ? "" : SQLIdentifiers.withPlatformDelimiters(platform, sequence.getQualifier()));
            definition.setOptions(nativeSequence.getOptions());
            return definition;
        } else {
            return null;
        }
    }

    /**
     * Drop the foreign key constraints of a table, so that it and the tables it refers to can be dropped. Its
     * separately created unique constraints are dropped too, on platforms that create them apart from the table.
     * On the database, a constraint that fails to drop, for example because it does not exist, is skipped.
     *
     * @param tableDefinition the table whose constraints to drop
     * @throws EclipseLinkException if a statement fails
     */
    public void dropConstraints(TableDefinition tableDefinition) throws EclipseLinkException {
        boolean usesBatchWriting = false;

        if (getSession().getPlatform().usesBatchWriting()) {
            usesBatchWriting = true;
            getSession().getPlatform().setUsesBatchWriting(false);
        }

        try {
            if (shouldWriteToDatabase()) {
                inOperation(() -> dropConstraintsOnDatabase(tableDefinition));
            } else {
                tableDefinition.setCreateSQLFiles(createSQLFiles);
                tableDefinition.dropConstraints(getSession(), getDropSchemaWriter());
            }
        } finally {
            if (usesBatchWriting) {
                getSession().getPlatform().setUsesBatchWriting(true);
            }
        }
    }

    /**
     * Drop one database object, such as a table, view, sequence or stored procedure, or write its DDL. A table's
     * indexes are dropped with it; drop the foreign keys that refer to it first. With
     * {@link #setCreateDatabaseSchemas(boolean) setCreateDatabaseSchemas(true)}, the object's database schema is
     * remembered, to be dropped by {@link #dropDatabaseSchemas()}.
     *
     * @param databaseObjectDefinition the object to drop
     * @throws EclipseLinkException if a statement fails, for example because the object does not exist
     */
    public void dropObject(DatabaseObjectDefinition databaseObjectDefinition) throws EclipseLinkException {
        boolean usesBatchWriting = false;

        if (getSession().getPlatform().usesBatchWriting()) {
            usesBatchWriting = true;
            getSession().getPlatform().setUsesBatchWriting(false);
        }

        try {
            // If the object definition has a database schema collect it.
            collectDatabaseSchemasForDrop(databaseObjectDefinition);

            databaseObjectDefinition.preDropObject(getSession(), getDropSchemaWriter(), this.createSQLFiles);
            if (shouldWriteToDatabase()) {
                // drop actual object
                inOperation(() -> guarded(() -> databaseObjectDefinition.dropFromDatabase(getSession())));
            } else {
                Writer dropSchemaWriter = getDropSchemaWriter();

                // drop actual object
                databaseObjectDefinition.dropObject(getSession(), dropSchemaWriter, createSQLFiles);
                if (this.createSQLFiles){
                    this.appendToDDLWriter(dropSchemaWriter, getSession().getPlatform().getStoredProcedureTerminationToken());
                }
                this.appendToDDLWriter(dropSchemaWriter, "\n");
            }
        } finally {
            if (usesBatchWriting) {
                getSession().getPlatform().setUsesBatchWriting(true);
            }
        }
    }

    /**
     * Drop a table by name.
     *
     * @param tableName the table name, qualified with its schema if needed
     * @throws EclipseLinkException if the statement fails, for example because the table does not exist
     */
    public void dropTable(String tableName) throws EclipseLinkException {
        TableDefinition tableDefinition;

        tableDefinition = new TableDefinition();
        tableDefinition.setName(tableName);
        dropObject(tableDefinition);
    }

    /**
     * INTERNAL:
     * Close the schema writer when the schema manger is garbage collected
     */
    @Override
    public void finalize() {
        try {
            this.closeDDLWriter();
        } catch (ValidationException exception) {
            // do nothing
        }
    }

    /**
     * Use this method to generate stored procedures based on the dynamic SQL generated
     * for your mappings and descriptors.  This should be used with caution as its maintenance
     * will be high.  Stored procedures may be generated either directly on the database
     * or to a file.
     */
    public void generateStoredProcedures() throws EclipseLinkException {
        new StoredProcedureGenerator(this).generateStoredProcedures();
    }

    /**
     * Use this method to generate stored procedures based on the dynamic SQL generated
     * for your mappings and descriptors.  This should be used with caution as s maintenance
     * will be high.  Stored procedures may be generated either directly on the database
     * or to a file.
     */
    public void generateStoredProcedures(Writer writer) throws EclipseLinkException {
        new StoredProcedureGenerator(this).generateStoredProcedures(writer);
    }

    /**
     * Use this method to generate stored procedures based on the dynamic SQL generated
     * for your mappings and descriptors.  This should be used with caution as its maintenance
     * will be high.  Stored procedures may be generated either directly on the database
     * or to a file.
     */
    public void generateStoredProceduresAndAmendmentClass(Writer writer, String fullyQualifiedClassName) throws EclipseLinkException {
        String className = fullyQualifiedClassName.substring(fullyQualifiedClassName.lastIndexOf('.') + 1);
        String packageName = fullyQualifiedClassName.substring(0, fullyQualifiedClassName.lastIndexOf('.'));
        StoredProcedureGenerator storedProcedureGenerator = new StoredProcedureGenerator(this);
        storedProcedureGenerator.generateStoredProcedures();

        storedProcedureGenerator.generateAmendmentClass(writer, packageName, className);
    }

    /**
     * Use this method to generate stored procedures based on the dynamic SQL generated
     * for your mappings and descriptors.  This should be used with caution as its maintenance
     * will be high.  Stored procedures may be generated either directly on the database
     * or to a file.
     */
    public void generateStoredProceduresAndAmendmentClass(String path, String fullyQualifiedClassName) throws EclipseLinkException {
        StoredProcedureGenerator storedProcedureGenerator = new StoredProcedureGenerator(this);

        if (!(path.endsWith("\\") || path.endsWith("/"))) {
            path = path + "\\";
        }

        String className = fullyQualifiedClassName.substring(fullyQualifiedClassName.lastIndexOf('.') + 1);
        String packageName = fullyQualifiedClassName.substring(0, fullyQualifiedClassName.lastIndexOf('.'));
        String fileName = path + className + ".java";
        try (FileWriter fileWriter = new FileWriter(fileName);){
            storedProcedureGenerator.generateStoredProcedures();
            storedProcedureGenerator.generateAmendmentClass(fileWriter, packageName, className);
        } catch (IOException ioException) {
            throw ValidationException.fileError(ioException);
        }
    }

    /**
     * Return the appropriate accessor.
     * Assume we are dealing with a JDBC accessor.
     */
    protected DatabaseAccessor getAccessor() {
        return (DatabaseAccessor) getSession().getAccessor();
    }

    /**
     * Get a description of table columns available in a catalog.
     *
     * <P>Each column description has the following columns:
     *  <OL>
     *    <LI><B>TABLE_CAT</B> String {@literal =>} table catalog (may be null)
     *    <LI><B>TABLE_SCHEM</B> String {@literal =>} table schema (may be null)
     *    <LI><B>TABLE_NAME</B> String {@literal =>} table name
     *    <LI><B>COLUMN_NAME</B> String {@literal =>} column name
     *    <LI><B>DATA_TYPE</B> short {@literal =>} SQL type from java.sql.Types
     *    <LI><B>TYPE_NAME</B> String {@literal =>} Data source dependent type name
     *    <LI><B>COLUMN_SIZE</B> int {@literal =>} column size.  For char or date
     *        types this is the maximum number of characters, for numeric or
     *        decimal types this is precision.
     *    <LI><B>BUFFER_LENGTH</B> is not used.
     *    <LI><B>DECIMAL_DIGITS</B> int {@literal =>} the number of fractional digits
     *    <LI><B>NUM_PREC_RADIX</B> int {@literal =>} Radix (typically either 10 or 2)
     *    <LI><B>NULLABLE</B> int {@literal =>} is NULL allowed?
     *      <UL>
     *      <LI> columnNoNulls - might not allow NULL values
     *      <LI> columnNullable - definitely allows NULL values
     *      <LI> columnNullableUnknown - nullability unknown
     *      </UL>
     *    <LI><B>REMARKS</B> String {@literal =>} comment describing column (may be null)
     *     <LI><B>COLUMN_DEF</B> String {@literal =>} default value (may be null)
     *    <LI><B>SQL_DATA_TYPE</B> int {@literal =>} unused
     *    <LI><B>SQL_DATETIME_SUB</B> int {@literal =>} unused
     *    <LI><B>CHAR_OCTET_LENGTH</B> int {@literal =>} for char types the
     *       maximum number of bytes in the column
     *    <LI><B>ORDINAL_POSITION</B> int    {@literal =>} index of column in table
     *      (starting at 1)
     *    <LI><B>IS_NULLABLE</B> String {@literal =>} "NO" means column definitely
     *      does not allow NULL values; "YES" means the column might
     *      allow NULL values.  An empty string means nobody knows.
     *  </OL>
     *
     * @param tableName a table name pattern
     * @return a List of Records.
     */
    public List<AbstractRecord> getAllColumnNames(String tableName) throws DatabaseException {
        return getAccessor().getColumnInfo(null, null, tableName, null, getSession());
    }

    /**
     * Get a description of table columns available in a catalog.
     *
     * <P>Each column description has the following columns:
     *  <OL>
     *    <LI><B>TABLE_CAT</B> String {@literal =>} table catalog (may be null)
     *    <LI><B>TABLE_SCHEM</B> String {@literal =>} table schema (may be null)
     *    <LI><B>TABLE_NAME</B> String {@literal =>} table name
     *    <LI><B>COLUMN_NAME</B> String {@literal =>} column name
     *    <LI><B>DATA_TYPE</B> short {@literal =>} SQL type from java.sql.Types
     *    <LI><B>TYPE_NAME</B> String {@literal =>} Data source dependent type name
     *    <LI><B>COLUMN_SIZE</B> int {@literal =>} column size.  For char or date
     *        types this is the maximum number of characters, for numeric or
     *        decimal types this is precision.
     *    <LI><B>BUFFER_LENGTH</B> is not used.
     *    <LI><B>DECIMAL_DIGITS</B> int {@literal =>} the number of fractional digits
     *    <LI><B>NUM_PREC_RADIX</B> int {@literal =>} Radix (typically either 10 or 2)
     *    <LI><B>NULLABLE</B> int {@literal =>} is NULL allowed?
     *      <UL>
     *      <LI> columnNoNulls - might not allow NULL values
     *      <LI> columnNullable - definitely allows NULL values
     *      <LI> columnNullableUnknown - nullability unknown
     *      </UL>
     *    <LI><B>REMARKS</B> String {@literal =>} comment describing column (may be null)
     *     <LI><B>COLUMN_DEF</B> String {@literal =>} default value (may be null)
     *    <LI><B>SQL_DATA_TYPE</B> int {@literal =>} unused
     *    <LI><B>SQL_DATETIME_SUB</B> int {@literal =>} unused
     *    <LI><B>CHAR_OCTET_LENGTH</B> int {@literal =>} for char types the
     *       maximum number of bytes in the column
     *    <LI><B>ORDINAL_POSITION</B> int    {@literal =>} index of column in table
     *      (starting at 1)
     *    <LI><B>IS_NULLABLE</B> String {@literal =>} "NO" means column definitely
     *      does not allow NULL values; "YES" means the column might
     *      allow NULL values.  An empty string means nobody knows.
     *  </OL>
     *
     * @param creatorName a schema name pattern; "" retrieves those
     *                    without a schema
     * @param tableName   a table name pattern
     * @return a List of Records.
     */
    public List<AbstractRecord> getAllColumnNames(String creatorName, String tableName) throws DatabaseException {
        return getAccessor().getColumnInfo(null, creatorName, tableName, null, getSession());
    }

    /**
     * Get a description of tables available in a catalog.
     *
     * <P>Each table description has the following columns:
     *  <OL>
     *    <LI><B>TABLE_CAT</B> String {@literal =>} table catalog (may be null)
     *    <LI><B>TABLE_SCHEM</B> String {@literal =>} table schema (may be null)
     *    <LI><B>TABLE_NAME</B> String {@literal =>} table name
     *    <LI><B>TABLE_TYPE</B> String {@literal =>} table type.  Typical types are "TABLE",
     *            "VIEW",    "SYSTEM TABLE", "GLOBAL TEMPORARY",
     *            "LOCAL TEMPORARY", "ALIAS", "SYNONYM".
     *    <LI><B>REMARKS</B> String {@literal =>} explanatory comment on the table
     *  </OL>
     *
     * <P><B>Note:</B> Some databases may not return information for
     * all tables.
     *
     * @return a List of Records.
     */
    public List<AbstractRecord> getAllTableNames() throws DatabaseException {
        return getAccessor().getTableInfo(null, null, null, null, getSession());
    }

    /**
     * Get a description of table columns available in a catalog.
     *
     * <P>Each column description has the following columns:
     *  <OL>
     *    <LI><B>TABLE_CAT</B> String {@literal =>} table catalog (may be null)
     *    <LI><B>TABLE_SCHEM</B> String {@literal =>} table schema (may be null)
     *    <LI><B>TABLE_NAME</B> String {@literal =>} table name
     *    <LI><B>COLUMN_NAME</B> String {@literal =>} column name
     *    <LI><B>DATA_TYPE</B> short {@literal =>} SQL type from java.sql.Types
     *    <LI><B>TYPE_NAME</B> String {@literal =>} Data source dependent type name
     *    <LI><B>COLUMN_SIZE</B> int {@literal =>} column size.  For char or date
     *        types this is the maximum number of characters, for numeric or
     *        decimal types this is precision.
     *    <LI><B>BUFFER_LENGTH</B> is not used.
     *    <LI><B>DECIMAL_DIGITS</B> int {@literal =>} the number of fractional digits
     *    <LI><B>NUM_PREC_RADIX</B> int {@literal =>} Radix (typically either 10 or 2)
     *    <LI><B>NULLABLE</B> int {@literal =>} is NULL allowed?
     *      <UL>
     *      <LI> columnNoNulls - might not allow NULL values
     *      <LI> columnNullable - definitely allows NULL values
     *      <LI> columnNullableUnknown - nullability unknown
     *      </UL>
     *    <LI><B>REMARKS</B> String {@literal =>} comment describing column (may be null)
     *     <LI><B>COLUMN_DEF</B> String {@literal =>} default value (may be null)
     *    <LI><B>SQL_DATA_TYPE</B> int {@literal =>} unused
     *    <LI><B>SQL_DATETIME_SUB</B> int {@literal =>} unused
     *    <LI><B>CHAR_OCTET_LENGTH</B> int {@literal =>} for char types the
     *       maximum number of bytes in the column
     *    <LI><B>ORDINAL_POSITION</B> int    {@literal =>} index of column in table
     *      (starting at 1)
     *    <LI><B>IS_NULLABLE</B> String {@literal =>} "NO" means column definitely
     *      does not allow NULL values; "YES" means the column might
     *      allow NULL values.  An empty string means nobody knows.
     *  </OL>
     *
     * @param creatorName a schema name pattern; "" retrieves those
     *                    without a schema
     * @return a List of Records.
     */
    public List<AbstractRecord> getAllTableNames(String creatorName) throws DatabaseException {
        return getAccessor().getTableInfo(null, creatorName, null, null, getSession());
    }

    /**
     * Get a description of table columns available in a catalog.
     *
     * <P>Only column descriptions matching the catalog, schema, table
     * and column name criteria are returned.  They are ordered by
     * TABLE_SCHEM, TABLE_NAME and ORDINAL_POSITION.
     *
     * <P>Each column description has the following columns:
     *  <OL>
     *    <LI><B>TABLE_CAT</B> String {@literal =>} table catalog (may be null)
     *    <LI><B>TABLE_SCHEM</B> String {@literal =>} table schema (may be null)
     *    <LI><B>TABLE_NAME</B> String {@literal =>} table name
     *    <LI><B>COLUMN_NAME</B> String {@literal =>} column name
     *    <LI><B>DATA_TYPE</B> short {@literal =>} SQL type from java.sql.Types
     *    <LI><B>TYPE_NAME</B> String {@literal =>} Data source dependent type name
     *    <LI><B>COLUMN_SIZE</B> int {@literal =>} column size.  For char or date
     *        types this is the maximum number of characters, for numeric or
     *        decimal types this is precision.
     *    <LI><B>BUFFER_LENGTH</B> is not used.
     *    <LI><B>DECIMAL_DIGITS</B> int {@literal =>} the number of fractional digits
     *    <LI><B>NUM_PREC_RADIX</B> int {@literal =>} Radix (typically either 10 or 2)
     *    <LI><B>NULLABLE</B> int {@literal =>} is NULL allowed?
     *      <UL>
     *      <LI> columnNoNulls - might not allow NULL values
     *      <LI> columnNullable - definitely allows NULL values
     *      <LI> columnNullableUnknown - nullability unknown
     *      </UL>
     *    <LI><B>REMARKS</B> String {@literal =>} comment describing column (may be null)
     *     <LI><B>COLUMN_DEF</B> String {@literal =>} default value (may be null)
     *    <LI><B>SQL_DATA_TYPE</B> int {@literal =>} unused
     *    <LI><B>SQL_DATETIME_SUB</B> int {@literal =>} unused
     *    <LI><B>CHAR_OCTET_LENGTH</B> int {@literal =>} for char types the
     *       maximum number of bytes in the column
     *    <LI><B>ORDINAL_POSITION</B> int    {@literal =>} index of column in table
     *      (starting at 1)
     *    <LI><B>IS_NULLABLE</B> String {@literal =>} "NO" means column definitely
     *      does not allow NULL values; "YES" means the column might
     *      allow NULL values.  An empty string means nobody knows.
     *  </OL>
     *
     * @param catalog a catalog name; "" retrieves those without a
     * catalog; null means drop catalog name from the selection criteria
     * @param schema a schema name pattern; "" retrieves those
     * without a schema
     * @param tableName a table name pattern
     * @param columnName a column name pattern
     * @return a List of Records.
     */
    public List<AbstractRecord> getColumnInfo(String catalog, String schema, String tableName, String columnName) throws DatabaseException {
        return getAccessor().getColumnInfo(catalog, schema, tableName, columnName, getSession());
    }

    public List<AbstractRecord> getColumnInfo(String tableName, String columnName) throws DatabaseException {
        return getAccessor().getColumnInfo(tableName, columnName, getSession());
    }

    public AbstractSession getSession() {
        return session;
    }

    /**
     * Get a description of tables available in a catalog.
     *
     * <P>Only table descriptions matching the catalog, schema, table
     * name and type criteria are returned.  They are ordered by
     * TABLE_TYPE, TABLE_SCHEM and TABLE_NAME.
     *
     * <P>Each table description has the following columns:
     *  <OL>
     *    <LI><B>TABLE_CAT</B> String {@literal =>} table catalog (may be null)
     *    <LI><B>TABLE_SCHEM</B> String {@literal =>} table schema (may be null)
     *    <LI><B>TABLE_NAME</B> String {@literal =>} table name
     *    <LI><B>TABLE_TYPE</B> String {@literal =>} table type.  Typical types are "TABLE",
     *            "VIEW",    "SYSTEM TABLE", "GLOBAL TEMPORARY",
     *            "LOCAL TEMPORARY", "ALIAS", "SYNONYM".
     *    <LI><B>REMARKS</B> String {@literal =>} explanatory comment on the table
     *  </OL>
     *
     * <P><B>Note:</B> Some databases may not return information for
     * all tables.
     *
     * @param catalog a catalog name; "" retrieves those without a
     * catalog; null means drop catalog name from the selection criteria
     * @param schema a schema name pattern; "" retrieves those
     * without a schema
     * @param tableName a table name pattern
     * @param types a list of table types to include; null returns all types
     * @return a List of Records.
     */
    public List<AbstractRecord> getTableInfo(String catalog, String schema, String tableName, String[] types) throws DatabaseException {
        return getAccessor().getTableInfo(catalog, schema, tableName, types, getSession());
    }

    /**
     * Run the statements on the database from now on, instead of writing them. Writers that were set are not
     * closed; see {@link #closeDDLWriter()}.
     */
    public void outputDDLToDatabase() {
        this.createSchemaWriter = null;
        this.dropSchemaWriter = null;
    }

    /**
     * Write the create and drop statements to a file instead of running them. The file is replaced.
     *
     * @param fileName a file name or a {@code file:} URL
     */
    public void outputDDLToFile(String fileName) {
        this.createSchemaWriter = getWriter(fileName);
    }

    /**
     * Write the create statements to a file instead of running them. The file is replaced. Drop statements go to
     * the same file unless a drop file or writer is set too.
     *
     * @param fileName a file name or a {@code file:} URL
     */
    public void outputCreateDDLToFile(String fileName) {
        this.createSchemaWriter = getWriter(fileName);
    }

    /**
     * Write the drop statements to a file instead of running them. The file is replaced. Set a create file or
     * writer too: without one, create statements still run on the database.
     *
     * @param fileName a file name or a {@code file:} URL
     */
    public void outputDropDDLToFile(String fileName) {
        this.dropSchemaWriter = getWriter(fileName);
    }

    protected Writer getWriter(String fileName) {
        try {
            return new FileWriter(fileName);
        } catch (IOException ioException) {
            // Try a url next, otherwise throw the existing error.
            try {
                URL url = new URL(fileName);
                return new FileWriter(url.getFile());
            } catch (Exception e) {
                // MalformedURLException and IOException
                throw ValidationException.fileError(ioException);
            }
        }
    }

    /**
     * Write the create and drop statements to a writer instead of running them.
     *
     * @param schemaWriter the writer
     */
    public void outputDDLToWriter(Writer schemaWriter) {
        this.createSchemaWriter = schemaWriter;
    }

    /**
     * Write the create statements to a writer instead of running them. Drop statements go to the same writer
     * unless a drop writer or file is set too.
     *
     * @param createWriter the writer
     */
    public void outputCreateDDLToWriter(Writer createWriter) {
        this.createSchemaWriter = createWriter;
    }

    /**
     * Write the drop statements to a writer instead of running them. Set a create writer or file too: without
     * one, create statements still run on the database.
     *
     * @param dropWriter the writer
     */
    public void outputDropDDLToWriter(Writer dropWriter) {
        this.dropSchemaWriter = dropWriter;
    }

    /**
     * Drop one database object and create it again. A failure to drop it, for example because it does not exist
     * yet, is ignored. A table loses its rows. With {@link #FAST_TABLE_CREATOR} set, a table is emptied with
     * {@code DELETE FROM} on the database instead, even when a writer is set.
     *
     * @param databaseDefinition the object to replace
     * @throws EclipseLinkException if creating the object fails
     * @see #FAST_TABLE_CREATOR
     */
    public void replaceObject(DatabaseObjectDefinition databaseDefinition) throws EclipseLinkException {
        // PERF: Allow a special "fast" flag to be set on the session causes a delete from the table instead of a replace.
        boolean fast = FAST_TABLE_CREATOR;
        if (fast && (databaseDefinition instanceof TableDefinition)) {
            session.executeNonSelectingSQL("DELETE FROM " + databaseDefinition.getName());
        } else if (fast && (databaseDefinition instanceof StoredProcedureDefinition)) {
            // do nothing
        } else {
            // CR 3870467, do not log stack
            boolean shouldLogExceptionStackTrace = getSession().getSessionLog().shouldLogExceptionStackTrace();

            if (shouldLogExceptionStackTrace) {
                getSession().getSessionLog().setShouldLogExceptionStackTrace(false);
            }
            inOperation(() -> {
                try {
                    dropObject(databaseDefinition);
                } catch (DatabaseException exception) {
                    session.log(SessionLog.FINEST, SessionLog.DDL, "schema_drop_object_failed", exception.getLocalizedMessage());
                } finally {
                    if (shouldLogExceptionStackTrace) {
                        getSession().getSessionLog().setShouldLogExceptionStackTrace(true);
                    }
                }

                createObject(databaseDefinition);
            });
        }
    }

    /**
     * Construct the default TableCreator.
     * If the default TableCreator is already created, just returns it.
     */
    protected TableCreator getDefaultTableCreator(boolean generateFKConstraints) {
        if(defaultTableCreator == null) {
            defaultTableCreator = new DefaultTableGenerator(session.getProject(),generateFKConstraints).generateDefaultTableCreator();
            defaultTableCreator.setIgnoreDatabaseException(true);
        }
        return defaultTableCreator;
    }

    /**
     * Create the tables, constraints and sequences that the session's project maps. Tables that already exist are
     * kept with their rows; see {@link TableCreator#createTables(DatabaseSession)}. Failures are logged at
     * {@code FINEST} instead of thrown.
     *
     * @param generateFKConstraints whether to generate foreign key constraints from the mappings
     */
    public void createDefaultTables(boolean generateFKConstraints) {
        //Create each table w/o throwing exception and/or exit if some of them are already existed in the db.
        //If a table is already existed, skip the creation.

        boolean shouldLogExceptionStackTrace = getSession().getSessionLog().shouldLogExceptionStackTrace();
        getSession().getSessionLog().setShouldLogExceptionStackTrace(false);

        try {
            TableCreator tableCreator = getDefaultTableCreator(generateFKConstraints);
            inOperation(() -> tableCreator.createTables(this.session, this));
        } catch (DatabaseException exception) {
            session.log(SessionLog.FINEST, SessionLog.DDL, "schema_default_create_tables_failed", exception.getLocalizedMessage());
        } finally {
            getSession().getSessionLog().setShouldLogExceptionStackTrace(shouldLogExceptionStackTrace);
        }
        // Reset database change events to new tables.
        if (this.session.getDatabaseEventListener() != null) {
            this.session.getDatabaseEventListener().remove(this.session);
            this.session.getDatabaseEventListener().register(this.session);
        }
    }

    // Whether the schema still holds objects, checked on SQL Server before DROP SCHEMA, which only runs
    // outside a transaction (see isSQLServerTransactionOpen()); a refused drop (error 3729) is then
    // handled like any other, but is not attempted when the catalog already shows why it would be.
    // Elsewhere the database refuses to drop a schema that is not empty, and that refusal is handled
    // (MySQL and MariaDB databases are never dropped, see dropDatabaseSchemas()).
    // Whenever the check cannot establish that the schema is empty (the catalog cannot find the schema
    // by its name, the login may not see everything in it, or a query fails), the schema is kept.
    private boolean schemaHoldsObjects(DatabaseObjectDefinition databaseObjectDefinition) {
        String schema = catalogSchemaName(databaseObjectDefinition);
        String[] queries;
        if (getSession().getPlatform().isSQLServer()) {
            // The login sees only the objects it has some permission on; VIEW DEFINITION on the schema
            // (implied by CONTROL, which DROP SCHEMA needs) covers everything in it. A schema the catalog
            // cannot find by this name gives NULL, and is kept.
            if (!isOne("SELECT HAS_PERMS_BY_NAME(QUOTENAME(#SCHEMA_NAME), 'SCHEMA', 'VIEW DEFINITION')", schema)) {
                return true;
            }
            queries = new String[] {
                    "SELECT COUNT(*) FROM sys.objects WHERE schema_id = SCHEMA_ID(#SCHEMA_NAME)",
                    "SELECT COUNT(*) FROM sys.types WHERE schema_id = SCHEMA_ID(#SCHEMA_NAME)",
                    "SELECT COUNT(*) FROM sys.xml_schema_collections WHERE schema_id = SCHEMA_ID(#SCHEMA_NAME)"};
        } else {
            return false;
        }
        for (String sql : queries) {
            Object count = queryCatalog(sql, schema);
            if (!(count instanceof Number number) || number.longValue() > 0) {
                return true;
            }
        }
        return false;
    }

    // On SQL Server a refused DROP SCHEMA (error 3729) with XACT_ABORT ON rolls back the whole transaction it
    // runs in, and a catalog check cannot prove a schema empty: an object-level DENY VIEW DEFINITION hides a
    // table even when VIEW DEFINITION on the schema is effective. So a schema is never dropped inside a
    // transaction: the session's own, an external one, or one opened on the connection the session does not
    // know about (BEGIN TRANSACTION, or IMPLICIT_TRANSACTIONS ON). If that cannot be checked, it is assumed.
    // A session that does not run every statement on one connection is only known to be in a transaction when it
    // is in its own or an external one; otherwise the connection is read once per operation (see decideGuard()).
    private boolean isSQLServerTransactionOpen() {
        if (isInTransaction()) {
            return true;
        }
        if (!runsOnCallersConnection()) {
            return false;
        }
        if (sqlServerTransactionOpen == null) {
            sqlServerTransactionOpen = !(queryCatalog("SELECT CASE WHEN @@TRANCOUNT > 0 OR (@@OPTIONS & 2) <> 0 THEN 1 ELSE 0 END", null)
                    instanceof Number open && open.intValue() == 0);
        }
        return sqlServerTransactionOpen;
    }

    // SQL Server rolls back the whole transaction when it refuses TRUNCATE TABLE, whatever XACT_ABORT is, so in a
    // transaction the table is emptied with DELETE from the start.
    boolean refusedTruncateEndsTransaction() {
        return getSession().getPlatform().isSQLServer() && isSQLServerTransactionOpen();
    }

    private boolean isOne(String sql, String schema) {
        return queryCatalog(sql, schema) instanceof Number number && number.longValue() == 1;
    }

    // Runs a catalog query about the schema, bound to its name as the catalog holds it. A query that fails
    // answers null, which the callers read as "cannot tell".
    private Object queryCatalog(String sql, String schema) {
        ValueReadQuery query = new ValueReadQuery(sql);
        if (schema != null) {
            query.addArgument("SCHEMA_NAME");
        }
        try {
            return getSession().executeQuery(query, schema == null ? List.of() : List.of(schema));
        } catch (DatabaseException exception) {
            getSession().log(SessionLog.FINEST, SessionLog.DDL, "schema_drop_database_schema_check_failed",
                    schema, exception.getLocalizedMessage());
            return null;
        }
    }

    // The schema's name as the catalog holds it. Inside delimiters a doubled end delimiter stands for one
    // character: [a]]b] and "a""b" name a]b and a"b. A qualifier keeps the delimiters it was written with, unless
    // the mapping parsed them off (a delimited table); either way the text inside them is still escaped.
    private String catalogSchemaName(DatabaseObjectDefinition databaseObjectDefinition) {
        String schema = databaseObjectDefinition.getDatabaseSchema();
        String start = getSession().getPlatform().getStartDelimiter();
        String end = getSession().getPlatform().getEndDelimiter();
        if (schema.length() > start.length() + end.length() && schema.startsWith(start) && schema.endsWith(end)) {
            return schema.substring(start.length(), schema.length() - end.length()).replace(end + end, end);
        }
        if (databaseObjectDefinition instanceof TableDefinition tableDefinition && tableDefinition.getTable() != null
                && tableDefinition.getTable().shouldUseDelimiters()) {
            return schema.replace(end + end, end);
        }
        // PostgreSQL stores an undelimited name folded to lower case (ASCII letters only).
        return getSession().getPlatform().isPostgreSQL() ? foldAsciiToLowerCase(schema) : schema;
    }

    private static String foldAsciiToLowerCase(String name) {
        StringBuilder folded = new StringBuilder(name.length());
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            folded.append(c >= 'A' && c <= 'Z' ? (char) (c + ('a' - 'A')) : c);
        }
        return folded.toString();
    }

    private static final String SAVEPOINT = "ECLIPSELINK_SCHEMA_MANAGER";

    private boolean isSchemaADatabase() {
        return getSession().getPlatform().isMySQL() || getSession().getPlatform().isMariaDB();
    }

    // A statement the schema manager may see fail must not take a caller's transaction with it, so that its
    // failure is the statement's alone, as on most databases, and is handled as before.
    // - On PostgreSQL a failed statement aborts the whole transaction, and the caller's commit then rolls back
    //   its earlier work. Inside the session's transaction each such statement runs in a savepoint, which is
    //   rolled back to when it fails and released on both paths: ROLLBACK TO keeps it, and PostgreSQL resolves a
    //   savepoint name to the newest one, so a caller's savepoint of the same name would otherwise resolve to
    //   this one.
    // - On SQL Server with XACT_ABORT ON a failed statement rolls back the whole transaction, and with implicit
    //   transactions (as the JDBC driver uses outside autocommit) the next statement silently starts a new one.
    //   Inside a transaction the operation runs with XACT_ABORT OFF, and the caller's setting is restored.
    // The guard is decided once, when an operation starts (see inOperation()), and only where the guard and the
    // DDL are certain to run on the connection of the caller's transaction (see runsOnCallersConnection()).
    // Everywhere else the DDL runs exactly as it did before: no savepoint, no SET, and no extra query.
    private enum Guard { NONE, SAVEPOINT, XACT_ABORT_OFF }

    // State of the outermost operation running, if any: how deeply operations nest, the guard decided when the
    // outermost one started, and whether a SQL Server transaction is open on the connection (null: not read yet).
    private int operationDepth;
    private Guard operationGuard;
    private Boolean sqlServerTransactionOpen;

    // Runs work as one operation. The outermost operation decides the guard once, so the connection state is
    // read once rather than for each statement, and on SQL Server suspends XACT_ABORT for the whole operation;
    // operations it calls in turn use that decision. A failure to restore the caller's setting is added to the
    // operation's own failure, which stays the one thrown.
    private <T> T inOperation(Supplier<T> work) {
        if (operationDepth > 0) {
            operationDepth++;
            try {
                return work.get();
            } finally {
                operationDepth--;
            }
        }
        operationDepth = 1;
        Throwable failure = null;
        try {
            operationGuard = shouldWriteToDatabase() ? decideGuard() : Guard.NONE;
            if (operationGuard == Guard.XACT_ABORT_OFF) {
                setXactAbort("OFF");
            }
            return work.get();
        } catch (RuntimeException | Error thrown) {
            failure = thrown;
            throw thrown;
        } finally {
            try {
                if (operationGuard == Guard.XACT_ABORT_OFF) {
                    setXactAbort("ON");
                }
            } catch (RuntimeException cleanup) {
                if (failure == null) {
                    throw cleanup;
                }
                failure.addSuppressed(cleanup);
            } finally {
                operationDepth = 0;
                operationGuard = null;
                sqlServerTransactionOpen = null;
            }
        }
    }

    private void inOperation(Runnable work) {
        inOperation(() -> {
            work.run();
            return null;
        });
    }

    private Guard decideGuard() {
        if (!runsOnCallersConnection()) {
            return Guard.NONE;
        }
        if (getSession().getPlatform().isPostgreSQL()) {
            return getSession().isInTransaction() ? Guard.SAVEPOINT : Guard.NONE;
        }
        if (getSession().getPlatform().isSQLServer()) {
            // One read: whether a transaction is open (the session's, or one it does not know about: BEGIN
            // TRANSACTION, or IMPLICIT_TRANSACTIONS ON), and whether XACT_ABORT is ON.
            Object state = queryCatalog("SELECT CASE WHEN @@TRANCOUNT > 0 OR (@@OPTIONS & 2) <> 0 THEN 1 ELSE 0 END"
                    + " + CASE WHEN (@@OPTIONS & 16384) <> 0 THEN 2 ELSE 0 END", null);
            if (!(state instanceof Number number)) {
                // Cannot tell: a schema is then kept (see isSQLServerTransactionOpen()), and nothing is suspended.
                sqlServerTransactionOpen = Boolean.TRUE;
                return Guard.NONE;
            }
            int bits = number.intValue();
            sqlServerTransactionOpen = (bits & 1) != 0;
            return bits == 3 ? Guard.XACT_ABORT_OFF : Guard.NONE;
        }
        return Guard.NONE;
    }

    // Whether every statement of the operation runs on the one connection the caller's transaction is on. A server
    // session (or a session broker) runs each statement on a connection of its own from a pool, even inside an
    // external (JTA) transaction, so a savepoint or a SET could land on a different connection than the DDL. A
    // session using external connection pooling acquires a connection for each statement outside its own
    // transaction. Neither is guarded: they run the DDL as before.
    private boolean runsOnCallersConnection() {
        AbstractSession session = getSession();
        if (session.isServerSession() || session.isBroker() || session.isRemoteSession()) {
            return false;
        }
        if (session.isInTransaction()) {
            return true;
        }
        return session.getLogin() == null || !session.getLogin().shouldUseExternalConnectionPooling();
    }

    // The guard each statement of the current operation runs in: a savepoint of its own on PostgreSQL inside the
    // session's transaction; none otherwise (on SQL Server XACT_ABORT is suspended for the whole operation).
    private Guard statementGuard() {
        return operationDepth > 0 && operationGuard == Guard.SAVEPOINT ? Guard.SAVEPOINT : Guard.NONE;
    }

    private boolean guardsEachStatement() {
        return statementGuard() == Guard.SAVEPOINT;
    }

    private Guard openGuard() {
        Guard guard = statementGuard();
        if (guard == Guard.SAVEPOINT) {
            getSession().priviledgedExecuteNonSelectingCall(new SQLCall("SAVEPOINT " + SAVEPOINT));
        }
        return guard;
    }

    private void closeGuard(Guard guard, boolean failed) {
        if (guard == Guard.SAVEPOINT) {
            if (failed) {
                getSession().priviledgedExecuteNonSelectingCall(new SQLCall("ROLLBACK TO SAVEPOINT " + SAVEPOINT));
            }
            getSession().priviledgedExecuteNonSelectingCall(new SQLCall("RELEASE SAVEPOINT " + SAVEPOINT));
        }
    }

    // Closes the guard after the statement failed. The statement's failure stays the one thrown; a failure to
    // close the guard is added to it.
    private void closeGuardAfter(Guard guard, Throwable failure) {
        try {
            closeGuard(guard, true);
        } catch (RuntimeException cleanup) {
            failure.addSuppressed(cleanup);
        }
    }

    // Unbound, so that it runs as a plain statement: a SET in a prepared statement runs inside sp_prepexec, and
    // SQL Server restores the option when that call returns.
    private void setXactAbort(String value) {
        SQLCall call = new SQLCall("SET XACT_ABORT " + value);
        call.setUsesBinding(false);
        getSession().priviledgedExecuteNonSelectingCall(call);
    }

    // Runs DDL that may fail inside the guard; the failure is still thrown.
    private void guarded(Runnable ddl) {
        Guard guard = openGuard();
        try {
            ddl.run();
        } catch (RuntimeException | Error failure) {
            closeGuardAfter(guard, failure);
            throw failure;
        }
        closeGuard(guard, false);
    }

    // Runs an existence check that fails when the object is missing inside the guard, rolled back to when the
    // object is missing.
    private boolean guardedCheck(BooleanSupplier check) {
        Guard guard = openGuard();
        boolean exists;
        try {
            exists = check.getAsBoolean();
        } catch (RuntimeException | Error failure) {
            closeGuardAfter(guard, failure);
            throw failure;
        }
        closeGuard(guard, !exists);
        return exists;
    }

    void executeGuarded(String sql) {
        guarded(() -> getSession().priviledgedExecuteNonSelectingCall(new SQLCall(sql)));
    }

    // Whether the definition's class, or a superclass below base, overrides the named public method, so that the
    // statements the schema manager would build itself might not be the ones the subclass runs.
    private static boolean overrides(Object definition, Class<?> base, String method) {
        try {
            return definition.getClass().getMethod(method, AbstractSession.class).getDeclaringClass() != base;
        } catch (NoSuchMethodException exception) {
            return false;
        }
    }

    // Constraints are created and dropped by TableDefinition, as before, unless each statement needs a guard of its
    // own (PostgreSQL inside the session's transaction), or a SQL Server transaction is open, where a constraint
    // the catalog does not show is not dropped. Then the schema manager runs the statements TableDefinition would,
    // each in a guard of its own: a statement that fails then undoes only itself, as it does outside a
    // transaction. Creation stops at the first failure, and drop goes on past failures (the constraint may not
    // exist), as in TableDefinition. A subclass overriding the public TableDefinition method still has it called,
    // in one guard.
    private void createConstraintsOnDatabase(TableDefinition tableDefinition) {
        if (!guardsEachStatement()) {
            tableDefinition.createConstraintsOnDatabase(getSession());
        } else if (overrides(tableDefinition, TableDefinition.class, "createConstraintsOnDatabase")) {
            guarded(() -> tableDefinition.createConstraintsOnDatabase(getSession()));
        } else {
            createUniqueConstraintsGuarded(tableDefinition);
            createForeignConstraintsGuarded(tableDefinition);
        }
    }

    private void createUniqueConstraintsOnDatabase(TableDefinition tableDefinition) {
        if (guardsEachStatement()) {
            createUniqueConstraintsGuarded(tableDefinition);
        } else {
            tableDefinition.createUniqueConstraintsOnDatabase(getSession());
        }
    }

    private void createForeignConstraintsOnDatabase(TableDefinition tableDefinition) {
        if (guardsEachStatement()) {
            createForeignConstraintsGuarded(tableDefinition);
        } else {
            tableDefinition.createForeignConstraintsOnDatabase(getSession());
        }
    }

    private void dropConstraintsOnDatabase(TableDefinition tableDefinition) {
        boolean skipMissing = getSession().getPlatform().isSQLServer() && isSQLServerTransactionOpen();
        if (!guardsEachStatement() && !skipMissing) {
            tableDefinition.dropConstraintsOnDatabase(getSession());
        } else if (overrides(tableDefinition, TableDefinition.class, "dropConstraintsOnDatabase")) {
            guarded(() -> tableDefinition.dropConstraintsOnDatabase(getSession()));
        } else {
            dropConstraintsGuarded(tableDefinition, skipMissing);
        }
    }

    private void createUniqueConstraintsGuarded(TableDefinition tableDefinition) {
        if (!getSession().getPlatform().supportsUniqueKeyConstraints()
                || getSession().getPlatform().requiresUniqueConstraintCreationOnTableCreate()) {
            return;
        }
        for (UniqueKeyConstraint uniqueKey : tableDefinition.getUniqueKeys()) {
            executeGuarded(tableDefinition.buildUniqueConstraintCreationWriter(getSession(), uniqueKey, new StringWriter()).toString());
        }
    }

    private void createForeignConstraintsGuarded(TableDefinition tableDefinition) {
        if (!getSession().getPlatform().supportsForeignKeyConstraints()) {
            return;
        }
        for (ForeignKeyConstraint foreignKey : tableDefinition.getForeignKeyMap().values()) {
            if (!foreignKey.disableForeignKey()) {
                executeGuarded(tableDefinition.buildConstraintCreationWriter(getSession(), foreignKey, new StringWriter()).toString());
            }
        }
    }

    private void dropConstraintsGuarded(TableDefinition tableDefinition, boolean skipMissing) {
        if (getSession().getPlatform().supportsForeignKeyConstraints()) {
            for (ForeignKeyConstraint foreignKey : tableDefinition.getForeignKeyMap().values()) {
                if (skipMissing && sqlServerConstraintMissing(tableDefinition, foreignKey.getName())) {
                    continue;
                }
                try {
                    executeGuarded(tableDefinition.buildConstraintDeletionWriter(getSession(), foreignKey, new StringWriter()).toString());
                } catch (DatabaseException ignored) {
                    // The constraint may not exist.
                }
            }
        }
        if (getSession().getPlatform().supportsUniqueKeyConstraints()
                && !getSession().getPlatform().requiresUniqueConstraintCreationOnTableCreate()) {
            for (UniqueKeyConstraint uniqueKey : tableDefinition.getUniqueKeys()) {
                if (skipMissing && sqlServerConstraintMissing(tableDefinition, uniqueKey.getName())) {
                    continue;
                }
                try {
                    executeGuarded(tableDefinition.buildUniqueConstraintDeletionWriter(getSession(), uniqueKey, new StringWriter()).toString());
                } catch (DatabaseException ignored) {
                    // The constraint may not exist.
                }
            }
        }
    }

    // On SQL Server a failed ALTER TABLE ... DROP CONSTRAINT (3728, or 4902 for a missing table) rolls back the
    // caller's transaction even with XACT_ABORT OFF, so inside a transaction a constraint the catalog does not
    // show on the table is not dropped. When the check cannot run, the drop is attempted, as before.
    private boolean sqlServerConstraintMissing(TableDefinition tableDefinition, String constraint) {
        String start = getSession().getPlatform().getStartDelimiter();
        String end = getSession().getPlatform().getEndDelimiter();
        String name = constraint;
        if (name.length() > start.length() + end.length() && name.startsWith(start) && name.endsWith(end)) {
            name = name.substring(start.length(), name.length() - end.length()).replace(end + end, end);
        }
        ValueReadQuery query = new ValueReadQuery("SELECT COUNT(*) FROM sys.objects"
                + " WHERE parent_object_id = OBJECT_ID(#TABLE_NAME) AND name = #CONSTRAINT_NAME");
        query.addArgument("TABLE_NAME");
        query.addArgument("CONSTRAINT_NAME");
        try {
            Object count = getSession().executeQuery(query, List.of(tableDefinition.getFullName(), name));
            return count instanceof Number number && number.longValue() == 0;
        } catch (DatabaseException exception) {
            return false;
        }
    }

    // SequenceDefinition.createOnDatabase creates the sequence, as before, unless each statement needs a guard of its
    // own. Then the schema manager does what it does, with the existence check and the DDL each in a guard of its
    // own. The check fails when the sequence object or the sequence table is missing (a sequence object is checked
    // by selecting its next value), and inside a caller's transaction on PostgreSQL that failure would otherwise
    // abort the transaction before the sequence is created. A subclass overriding createOnDatabase still has it
    // called, in one guard.
    private void createSequenceOnDatabase(SequenceDefinition sequenceDefinition) {
        final AbstractSession session = getSession();
        if (!guardsEachStatement()) {
            sequenceDefinition.createOnDatabase(session);
            return;
        }
        if (overrides(sequenceDefinition, SequenceDefinition.class, "createOnDatabase")) {
            guarded(() -> sequenceDefinition.createOnDatabase(session));
            return;
        }
        final boolean loggingOff = session.isLoggingOff();
        boolean exists;
        try {
            exists = guardedCheck(() -> session.getPlatform().checkSequenceExists(session, sequenceDefinition, true));
        } finally {
            session.setLoggingOff(loggingOff);
        }
        if (exists) {
            if (sequenceDefinition.isAlterSupported(session)) {
                guarded(() -> sequenceDefinition.alterOnDatabase(session));
            }
        } else {
            guarded(() -> {
                session.priviledgedExecuteNonSelectingCall(new SQLCall(sequenceDefinition.buildCreationWriter(session, new StringWriter()).toString()));
                if (sequenceDefinition.shouldCreateVPDCalls(session)) {
                    session.priviledgedExecuteNonSelectingCall(new SQLCall(sequenceDefinition.buildVPDCreationPolicyWriter(session, new StringWriter()).toString()));
                    session.priviledgedExecuteNonSelectingCall(new SQLCall(sequenceDefinition.buildVPDCreationFunctionWriter(session, new StringWriter()).toString()));
                }
            });
        }
    }

    // Creating the schema is only an attempt: if it fails, the object is still created, and that fails if the
    // schema is really missing. A schema the catalog already shows is not created again: on PostgreSQL CREATE
    // SCHEMA IF NOT EXISTS still needs the database-level privilege to create schemas, which the owner of an
    // existing schema may not have, and on SQL Server CREATE SCHEMA fails for an existing schema. An existing
    // schema the account cannot use is not created either, since that cannot make it usable; creating the
    // object then reports the missing privilege.
    private void createDatabaseSchemaOnDatabase(DatabaseObjectDefinition databaseObjectDefinition) {
        try {
            guarded(() -> {
                if (databaseSchemaExists(databaseObjectDefinition)) {
                    getSession().log(SessionLog.FINEST, SessionLog.DDL, "schema_create_database_schema_exists",
                            databaseObjectDefinition.getDatabaseSchema());
                    // Record the schema as created, as an attempt would, by building its DDL without running it.
                    databaseObjectDefinition.createDatabaseSchema(getSession(), new StringWriter(), createdDatabaseSchemasOnDatabase);
                } else {
                    databaseObjectDefinition.createDatabaseSchemaOnDatabase(getSession(), createdDatabaseSchemasOnDatabase);
                }
            });
        } catch (DatabaseException exception) {
            getSession().log(SessionLog.FINEST, SessionLog.DDL, "schema_create_database_schema_failed",
                    databaseObjectDefinition.getDatabaseSchema(), exception.getLocalizedMessage());
        }
    }

    // Whether the catalog shows the schema. A database without a check here, or a check that fails, answers
    // false, and the schema is created as before.
    private boolean databaseSchemaExists(DatabaseObjectDefinition databaseObjectDefinition) {
        if (getSession().getPlatform().isPostgreSQL()) {
            // pg_namespace lists every schema to every account.
            return isOne("SELECT COUNT(*) FROM pg_catalog.pg_namespace WHERE nspname = #SCHEMA_NAME",
                    catalogSchemaName(databaseObjectDefinition));
        }
        if (getSession().getPlatform().isSQLServer()) {
            // A refused CREATE SCHEMA with XACT_ABORT ON rolls back a caller's transaction. A schema the
            // login cannot see answers NULL, and is still created.
            return isOne("SELECT CASE WHEN SCHEMA_ID(#SCHEMA_NAME) IS NULL THEN 0 ELSE 1 END",
                    catalogSchemaName(databaseObjectDefinition));
        }
        return false;
    }

    private void dropDatabaseSchemaOnDatabase(DatabaseObjectDefinition databaseObjectDefinition) {
        guarded(() -> databaseObjectDefinition.dropDatabaseSchemaOnDatabase(getSession()));
    }

    // Whether the DDL runs inside a transaction: the session's own, or an active external (JTA) one. It never
    // throws: when the external transaction cannot be looked up, the session is taken to be outside one, and the
    // DDL runs as before.
    private boolean isInTransaction() {
        if (getSession().isInTransaction()) {
            return true;
        }
        if (getSession().getExternalTransactionController() instanceof AbstractTransactionController controller) {
            try {
                return controller.getTransaction() != null;
            } catch (RuntimeException exception) {
                getSession().log(SessionLog.FINEST, SessionLog.DDL, "schema_transaction_check_failed",
                        exception.getLocalizedMessage());
            }
        }
        return false;
    }

    /**
     * Drop the database schemas that earlier drops collected while {@link #setCreateDatabaseSchemas(boolean)
     * setCreateDatabaseSchemas(true)} was set. A schema that still holds objects is kept, and so is any MySQL or
     * MariaDB database; see the class comment. Failures are logged instead of thrown.
     */
    public void dropDatabaseSchemas() {
        inOperation(this::dropDatabaseSchemasInOperation);
    }

    private void dropDatabaseSchemasInOperation() {
        for (DatabaseObjectDefinition dod : dropDatabaseSchemas.values()) {
            if (isSchemaADatabase()) {
                // On MySQL and MariaDB a schema is a database, and DROP SCHEMA drops everything in it.
                // information_schema shows an account only the objects it has privileges on, so it cannot
                // prove a database empty, and a script cannot check the database when it runs. Neither
                // drops the database.
                getSession().log(SessionLog.FINE, SessionLog.DDL, shouldWriteToDatabase()
                        ? "schema_drop_database_schema_not_dropped" : "schema_drop_database_schema_not_scripted",
                        dod.getDatabaseSchema());
            } else if (shouldWriteToDatabase()) {
                // A schema that still holds other objects is kept: most databases refuse to drop it,
                // and one failure must not stop the other schemas from being dropped.
                try {
                    if (getSession().getPlatform().isSQLServer() && isSQLServerTransactionOpen()) {
                        getSession().log(SessionLog.INFO, SessionLog.DDL, "schema_drop_database_schema_kept_in_transaction",
                                dod.getDatabaseSchema());
                    } else if (schemaHoldsObjects(dod)) {
                        getSession().log(SessionLog.FINEST, SessionLog.DDL, "schema_drop_database_schema_kept",
                                dod.getDatabaseSchema());
                    } else {
                        dropDatabaseSchemaOnDatabase(dod);
                    }
                } catch (DatabaseException exception) {
                    getSession().log(SessionLog.FINEST, SessionLog.DDL, "schema_drop_database_schema_failed",
                            dod.getDatabaseSchema(), exception.getLocalizedMessage());
                }
            } else {
                dod.dropDatabaseSchema(getSession(), getDropSchemaWriter());
                appendToDDLWriter(getDropSchemaWriter(), "\n");
            }
        }
    }

    /**
     * Drop the constraints, tables and sequences that the session's project maps, and then, with
     * {@link #setCreateDatabaseSchemas(boolean) setCreateDatabaseSchemas(true)}, their database schemas. For a
     * table sequence in the default sequence table, or in a table it does not name explicitly, only its own row is
     * deleted and the table is kept. A sequence table that a sequence names explicitly is dropped, with the rows of
     * every sequence in it; see "Sequence tables" in the class comment. Failures are logged at {@code FINEST}
     * instead of thrown.
     */
    public void dropDefaultTables() {
        // Drop each table w/o throwing exception and/or exit if some don't exist.
        boolean shouldLogExceptionStackTrace = getSession().getSessionLog().shouldLogExceptionStackTrace();
        getSession().getSessionLog().setShouldLogExceptionStackTrace(false);

        try {
            inOperation(() -> {
                // Drop the tables.
                TableCreator tableCreator = getDefaultTableCreator(true);
                tableCreator.dropTables(this.session, this);

                // Drop the sequences.
                dropSequences();

                // Drop all the database schemas now if set to do so. This must be
                // called after all the constraints, tables etc. are dropped.
                dropDatabaseSchemas();
            });
        } catch (DatabaseException exception) {
            session.log(SessionLog.FINEST, SessionLog.DDL, "schema_default_drop_tables_failed", exception.getLocalizedMessage());
        } finally {
            getSession().getSessionLog().setShouldLogExceptionStackTrace(shouldLogExceptionStackTrace);
        }
        // Reset database change events to new tables.
        if (this.session.getDatabaseEventListener() != null) {
            this.session.getDatabaseEventListener().remove(this.session);
            this.session.getDatabaseEventListener().register(this.session);
        }
    }

    /**
     * Drop and create the tables and constraints that the session's project maps, with foreign key constraints.
     * All rows are lost. Missing sequences are created. Existing counters survive unless their table is
     * itself replaced as a mapped table. See "Sequence tables" in the class comment. Failures are logged at
     * {@code FINEST} instead of thrown.
     */
    public void replaceDefaultTables() throws EclipseLinkException {
        replaceDefaultTables(true, true, true);
    }

    /**
     * Drop and create the tables and constraints that the session's project maps. Sequences are dropped and
     * created again. For the effect on generator rows and tables, see
     * {@link #replaceDefaultTables(boolean, boolean, boolean)}.
     *
     * @param createSequenceTables {@code true} to create missing sequence tables without first replacing them,
     *                             {@code false} to drop and create them again, which loses every row in them,
     *                             also the counters of other applications in a shared table
     * @param generateFKConstraints whether to generate foreign key constraints from the mappings
     */
    public void replaceDefaultTables(boolean createSequenceTables, boolean generateFKConstraints) throws EclipseLinkException {
        replaceDefaultTables(createSequenceTables, false, generateFKConstraints);
    }

    /**
     * Drop and create the tables and constraints that the session's project maps. All rows are lost. With
     * {@link #setCreateDatabaseSchemas(boolean) setCreateDatabaseSchemas(true)}, the collected database schemas are
     * then dropped where possible. Failures are logged at {@code FINEST} instead of thrown.
     *
     * @param createSequenceTables {@code true} to create missing sequence tables without first replacing them,
     *                             {@code false} to drop and create them again, which loses every row in them,
     *                             also the counters of other applications in a shared table
     * @param createSequences {@code true} to create missing sequences or {@code false} to reset them.
     *                        For the effect on generator tables, see "Sequence tables" in
     *                        the class comment.
     * @param generateFKConstraints whether to generate foreign key constraints from the mappings
     */
    public void replaceDefaultTables(boolean createSequenceTables, boolean createSequences, boolean generateFKConstraints) throws EclipseLinkException {
        boolean shouldLogExceptionStackTrace = getSession().getSessionLog().shouldLogExceptionStackTrace();
        this.session.getSessionLog().setShouldLogExceptionStackTrace(false);

        try {
            inOperation(() -> {
                TableCreator tableCreator = getDefaultTableCreator(generateFKConstraints);
                tableCreator.replaceTables(this.session, this, createSequenceTables, createSequences);

                // Drop all the database schemas now if set to do so. This must be
                // called after all the constraints, tables etc. are dropped.
                dropDatabaseSchemas();
            });
        } catch (DatabaseException exception) {
            session.log(SessionLog.FINEST, SessionLog.DDL, "schema_default_replace_tables_failed", exception.getLocalizedMessage());
        } finally {
            this.session.getSessionLog().setShouldLogExceptionStackTrace(shouldLogExceptionStackTrace);
        }
        // Reset database change events to new tables.
        if (this.session.getDatabaseEventListener() != null) {
            this.session.getDatabaseEventListener().remove(this.session);
            this.session.getDatabaseEventListener().register(this.session);
        }
    }

    /**
     * Empty all tables that the project this session is associated with maps, each in its mapped schema.
     * <p>
     * Tables that do not exist are skipped. A table that holds, or may hold, the counters of a table generator in
     * use is not emptied, even if a descriptor also maps it. The foreign key constraints that the project maps
     * are dropped first and created again afterwards. If the database refuses {@code TRUNCATE TABLE},
     * {@code DELETE FROM} is used instead; a table that cannot be emptied either keeps its rows, and the failure is
     * logged at {@code FINEST}.
     * <p>
     * This always runs on the database. Call it on a schema manager without a DDL writer or file: with one, the
     * constraint statements go to the writer while the tables are emptied on the database.
     *
     * @param generateFKConstraints attempt to create fk constraints when {@code true}
     */
    public void truncateDefaultTables(boolean generateFKConstraints) {
        boolean shouldLogExceptionStackTrace = getSession().getSessionLog().shouldLogExceptionStackTrace();
        session.getSessionLog().setShouldLogExceptionStackTrace(false);

        try {
            TableCreator tableCreator = getDefaultTableCreator(generateFKConstraints);
            inOperation(() -> tableCreator.truncateTables(session, this, generateFKConstraints));
        } catch (DatabaseException exception) {
            session.log(SessionLog.FINEST, SessionLog.DDL, "schema_default_truncate_tables_failed", exception.getLocalizedMessage());
        } finally {
            session.getSessionLog().setShouldLogExceptionStackTrace(shouldLogExceptionStackTrace);
        }
    }

    /**
     * Compare the tables that the session's project maps with the database. This always reads the database.
     * @param onFailed optional {@link Consumer} to accept {@link List} of {@link TableValidationException}
     *                 containing validation failures. Consumer is called <b>only</b> when validation failed
     *                 and {@code onFailed} is not null
     * @param generateFKConstraints attempt to create fk constraints when {@code true}
     * @param full {@code true} to also compare the type and nullability of each column, {@code false} to only
     *             compare which tables and columns exist
     * @return {@code true} when validation passed, {@code false} otherwise
     * @see TableCreator#validateTables(DatabaseSession, SchemaManager, Consumer, boolean)
     */
    public boolean validateDefaultTables(Consumer<List<TableValidationException>> onFailed, boolean generateFKConstraints, boolean full) {
        TableCreator tableCreator = getDefaultTableCreator(generateFKConstraints);
        return tableCreator.validateTables(session, this, onFailed, full);
    }

    public void setSession(DatabaseSessionImpl session) {
        this.session = session;
    }

    /**
     * INTERNAL:
     * Returns true if a database schema should be created during ddl generation
     * for the given databaseObjectDefinition.
     */
    protected boolean shouldCreateDatabaseSchema(DatabaseObjectDefinition databaseObjectDefinition, Set<String> createdDatabaseSchemas) {
        return (createDatabaseSchemas && databaseObjectDefinition.shouldCreateDatabaseSchema(createdDatabaseSchemas));
    }

    /**
     * Return whether statements run on the database, which is the case while no create or drop writer or file is
     * set.
     */
    public boolean shouldWriteToDatabase() {
        return ((this.createSchemaWriter == null) && (this.dropSchemaWriter == null));
    }

    /**
     * Use the definition to alter sequence.
     */
    public void alterSequence(SequenceDefinition sequenceDefinition) throws EclipseLinkException {
        if (!sequenceDefinition.isAlterSupported(getSession())) {
            return;
        }

        boolean usesBatchWriting = false;

        if (getSession().getPlatform().usesBatchWriting()) {
            usesBatchWriting = true;
            getSession().getPlatform().setUsesBatchWriting(false);
        }

        try {
            if (shouldWriteToDatabase()) {
                inOperation(() -> guarded(() -> sequenceDefinition.alterOnDatabase(getSession())));
            } else {
                sequenceDefinition.alter(getSession(), createSchemaWriter);
            }
        } finally {
            if (usesBatchWriting) {
                getSession().getPlatform().setUsesBatchWriting(true);
            }
        }
    }

    /**
     * Create the tables that the session's project maps and the database lacks, add missing columns to existing
     * tables, and create constraints and sequences. Columns are never removed or changed. See
     * {@link TableCreator#extendTables(DatabaseSession, SchemaManager)}. Failures are logged at {@code FINEST}
     * instead of thrown. With a writer set the database is not read, so the script creates every table instead
     * of adding the missing columns.
     *
     * @param generateFKConstraints whether to generate foreign key constraints from the mappings
     */
    public void extendDefaultTables(boolean generateFKConstraints) throws EclipseLinkException {
        boolean shouldLogExceptionStackTrace = getSession().getSessionLog().shouldLogExceptionStackTrace();
        this.session.getSessionLog().setShouldLogExceptionStackTrace(false);

        try {
            TableCreator tableCreator = getDefaultTableCreator(generateFKConstraints);
            inOperation(() -> tableCreator.extendTables(this.session, this));
        } catch (DatabaseException exception) {
            session.log(SessionLog.FINEST, SessionLog.DDL, "schema_default_extend_tables_failed", exception.getLocalizedMessage());
        } finally {
            this.session.getSessionLog().setShouldLogExceptionStackTrace(shouldLogExceptionStackTrace);
        }
        // Reset database change events to new tables.
        if (this.session.getDatabaseEventListener() != null) {
            this.session.getDatabaseEventListener().remove(this.session);
            this.session.getDatabaseEventListener().register(this.session);
        }
    }

    /**
     * Return copies of the check constraints of a sequence table, with their names. They are named together with the
     * constraints of all other tables of the project, so that a generated name is used only once.
     */
    private List<CheckConstraint> getNamedCheckConstraints(DatabaseTable table) {
        if (!table.hasCheckConstraints()) {
            return List.of();
        }
        DefaultTableGenerator generator = new DefaultTableGenerator(getSession().getProject());
        generator.addSequenceTable(table);
        generator.generateDefaultTableCreator();
        return generator.getSequenceCheckConstraints(table);
    }

    private Sequence getDefaultSequenceOrNull(Sequence s) {
        return s instanceof DefaultSequence ? ((DefaultSequence)s).getDefaultSequence() : null;
    }

    private <T extends SequenceDefinition> T initSequenceDefinition(T sequenceDefinition, Sequence sequence) {
        sequenceDefinition.setQualifier(sequence.getQualifier());
        sequenceDefinition.setPreallocationSize(sequence.getPreallocationSize());
        sequenceDefinition.setInitialValue(sequence.getInitialValue());
        return sequenceDefinition;
    }

}
