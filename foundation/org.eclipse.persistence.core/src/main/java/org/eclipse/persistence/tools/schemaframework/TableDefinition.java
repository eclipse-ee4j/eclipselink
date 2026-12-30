/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation. All rights reserved.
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
//     Dies Koper - avoid generating constraints on platforms that do not support constraint generation
//     Dies Koper - add support for creating indices on tables
//     09/09/2011-2.3.1 Guy Pelletier
//       - 356197: Add new VPD type to MultitenantType
//     09/14/2011-2.3.1 Guy Pelletier
//       - 357533: Allow DDL queries to execute even when Multitenant entities are part of the PU
//     12/07/2012-2.5 Guy Pelletier
//       - 389090: JPA 2.1 DDL Generation Support (foreign key metadata support)
//     02/04/2013-2.5 Guy Pelletier
//       - 389090: JPA 2.1 DDL Generation Support
//     12/05/2023: Tomas Kraus
//       - New Jakarta Persistence 3.2 Features
//     12/03/2026: Doug Clarke
//       - #3076: delimit the schema name in CREATE/DROP SCHEMA as runtime SQL does;
//         track created schemas by that name
//         (with Claude Code (Anthropic) AI assistance)
//     12/29/2026: Doug Clarke
//       - #3495: document the class and its public methods, replacing the removed user guide page
//         (with Claude Code (Anthropic) AI assistance)
package org.eclipse.persistence.tools.schemaframework;

import java.io.IOException;
import java.io.StringWriter;
import java.io.Writer;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.eclipse.persistence.exceptions.DatabaseException;
import org.eclipse.persistence.exceptions.EclipseLinkException;
import org.eclipse.persistence.exceptions.ValidationException;
import org.eclipse.persistence.internal.databaseaccess.DatabaseAccessor;
import org.eclipse.persistence.internal.helper.DatabaseTable;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.logging.SessionLog;
import org.eclipse.persistence.queries.SQLCall;

/**
 * <p>
 * <b>Purpose</b>: Describe a database table in a database-independent way, so that the same definition creates
 * the table on any supported database.
 * </p>
 * <p>
 * A table definition has a name ({@link #setName(String)}), an optional schema or other qualifier
 * ({@link #setQualifier(String)}), its columns ({@link FieldDefinition}), and its primary key, unique, foreign key
 * and check constraints and indexes. Column types are given as Java classes, such as {@code String.class},
 * {@code Long.class} or {@code java.time.LocalDate.class}. When the table is created, the session's database
 * platform turns each class into a column type of that database, for example {@code String} into
 * {@code VARCHAR2} on Oracle and {@code VARCHAR} elsewhere, and {@code Boolean} into {@code BOOLEAN} on H2 and
 * PostgreSQL and {@code SMALLINT} on Derby. To use a database type directly, give its name with
 * {@link #addField(String, String)} or {@link FieldDefinition#setTypeDefinition(String)}.
 * </p>
 * <p>
 * Names are written into the DDL as given, so a name that needs delimiting (quoting) must be given with the
 * database's delimiters. Sizes are optional: a column without a size gets the platform's default, for example
 * {@code VARCHAR(255)} for a {@code String} on Derby and PostgreSQL.
 * </p>
 * <p>
 * Create the table with {@link SchemaManager#createObject(DatabaseObjectDefinition)}, or add the definition to a
 * {@link TableCreator} to create several tables and the constraints between them in the right order.
 * {@link DefaultTableGenerator} builds table definitions from the mappings of a project.
 * </p>
 * <p>
 * <b>Example</b>:
 * </p>
 * <pre>{@code
 * TableDefinition table = new TableDefinition("PRODUCT");
 * table.addPrimaryKeyField("ID", Long.class);
 * table.addField("NAME", String.class, 80);
 * table.addField("PRICE", java.math.BigDecimal.class, 10, 2);   // NUMERIC(10,2) or DECIMAL(10,2)
 * table.addField("CREATED", java.time.LocalDateTime.class);
 *
 * FieldDefinition code = new FieldDefinition("CODE", String.class, 8);
 * code.setShouldAllowNull(false);
 * code.setUnique(true);
 * table.addField(code);
 *
 * table.addField("CATEGORY_ID", Long.class);
 * table.addForeignKeyConstraint("FK_PRODUCT_CATEGORY", "CATEGORY_ID", "ID", "CATEGORY");
 *
 * new SchemaManager(session).createObject(table);
 * }</pre>
 * <p>
 * A foreign key is only created by {@link TableCreator} or {@link SchemaManager#createConstraints(TableDefinition)},
 * after the tables exist; {@code createObject} creates the table without it.
 * </p>
 *
 * @see FieldDefinition
 * @see TableCreator
 * @see SchemaManager
 */
public class TableDefinition extends DatabaseObjectDefinition {

    // The value computed before the check constraints were added.
    private static final long serialVersionUID = -8138938812115559759L;

    protected List<FieldDefinition> fields; //FieldDefinitions
    protected Map<String, ForeignKeyConstraint> foreignKeyMap; //key is the name of ForeignKeyConstraint
    protected List<UniqueKeyConstraint> uniqueKeys;
    protected List<CheckConstraint> checkConstraints;
    protected List<IndexDefinition> indexes;
    protected String creationPrefix;
    protected String creationSuffix;
    protected String comment;
    private boolean createSQLFiles;
    private boolean createVPDCalls;
    private String tenantFieldName;

    @Deprecated(forRemoval = true, since = "4.0.9")
    //holds onto the name and delimiting info.
    protected DatabaseTable table;
    protected boolean hasUserDefinedForeignKeyConstraints;

    /**
     * Create a table definition without a name. Set one with {@link #setName(String)} before using it.
     */
    public TableDefinition() {
        this("");
    }

    /**
     * Create a table definition.
     *
     * @param name the table name, without a qualifier; written into the DDL as given
     */
    public TableDefinition(String name) {
        super(name);
        createVPDCalls = false;
        hasUserDefinedForeignKeyConstraints = false;
        fields = new ArrayList<>();
        indexes = new ArrayList<>();
        foreignKeyMap = new HashMap<>();
        uniqueKeys = new ArrayList<>();
        checkConstraints = new ArrayList<>();
        creationPrefix = "CREATE TABLE ";
        creationSuffix = "";
        comment = "";
    }

    /**
     * Add a nullable column whose database type the platform chooses for the Java type, with the platform's default
     * size.
     *
     * @param fieldName the column name
     * @param type the Java type of the values, such as {@code String.class} or {@code Integer.class}
     */
    public void addField(String fieldName, Class<?> type) {
        this.addField(new FieldDefinition(fieldName, type));
    }

    /**
     * Add a nullable column with a size, such as the length of a {@code VARCHAR} or the precision of a number.
     *
     * @param fieldName the column name
     * @param type the Java type of the values
     * @param fieldSize the size; ignored by types that take none
     */
    public void addField(String fieldName, Class<?> type, int fieldSize) {
        this.addField(new FieldDefinition(fieldName, type, fieldSize));
    }

    /**
     * Add a nullable column with a size and a sub-size, such as the precision and scale of a decimal number.
     * The sub-size is only written for types and databases that take one.
     *
     * @param fieldName the column name
     * @param type the Java type of the values
     * @param fieldSize the size, or precision
     * @param fieldSubSize the sub-size, or scale
     */
    public void addField(String fieldName, Class<?> type, int fieldSize, int fieldSubSize) {
        this.addField(new FieldDefinition(fieldName, type, fieldSize, fieldSubSize));
    }

    /**
     * Add a nullable column whose type is given by its database name, such as {@code "CLOB"} or the name of a
     * user-defined type. A type name that the platform knows may be written as that platform's type instead, for
     * example {@code "VARCHAR2"} as {@code VARCHAR} on H2; a name it does not know is written into the DDL as
     * given. Either way the result depends on the database, so prefer a Java type where one fits.
     *
     * @param fieldName the column name
     * @param typeName the database type name
     */
    public void addField(String fieldName, String typeName) {
        addField(new FieldDefinition(fieldName, typeName));
    }

    /**
     * Add a column defined in full, for example one that is not nullable, unique, or has a column constraint.
     *
     * @param field the column definition
     */
    public void addField(FieldDefinition field) {
        getFields().add(field);
    }

    /**
     * INTERNAL:
     * Execute the SQL alter table to add the field to the table.
     */
    @Deprecated(forRemoval = true, since = "4.0.9")
    public void addFieldOnDatabase(final AbstractSession session, FieldDefinition field){
        session.priviledgedExecuteNonSelectingCall(
                new SQLCall( buildAddFieldWriter(session, field, new StringWriter()).toString() ) );
    }

    /**
     * INTERNAL:
     * Return the SQL alter table that adds a check constraint.
     */
    String buildAddCheckConstraint(AbstractSession session, CheckConstraint constraint) {
        StringWriter writer = new StringWriter();
        writer.write("ALTER TABLE " + getFullName() + " ADD ");
        if (session.getPlatform().shouldPrintConstraintNameAfter()) {
            writer.write("CONSTRAINT ");
        }
        constraint.appendDBString(writer, session);
        return writer.toString();
    }

    /**
     * INTERNAL:
     * Return the alter table statement to add a field to the table.
     */
    @Deprecated(forRemoval = true, since = "4.0.9")
    public Writer buildAddFieldWriter(AbstractSession session, FieldDefinition field, Writer writer) throws ValidationException {
        try {
            writer.write("ALTER TABLE " + getFullName() + " ");
            session.getPlatform().writeAddColumnClause(writer, session, this, field);
            writer.write(" ");
        } catch (IOException ioException) {
            throw ValidationException.fileError(ioException);
        }
        return writer;
    }

    /**
     * INTERNAL:
     * Execute the SQL alter table to drop the field from the table.
     *
     * @param session current database session
     * @param fieldName name of the field to drop
     */
    public void dropFieldOnDatabase(final AbstractSession session, String fieldName) {
        session.priviledgedExecuteNonSelectingCall(
                new SQLCall(buildDropFieldWriter(session, fieldName, new StringWriter()).toString()));
    }

    /**
     * INTERNAL:
     * Return the alter table statement to drop the field from the table.
     *
     * @param session current database session
     * @param fieldName name of the field to drop
     * @param writer target character stream writer
     */
    public Writer buildDropFieldWriter(AbstractSession session, String fieldName, Writer writer) throws ValidationException {
        try {
            writer.write("ALTER TABLE " + getFullName() + " ");
            session.getPlatform().writeDropColumnClause(writer, session, this, fieldName);
            writer.write(" ");
        } catch (IOException ioException) {
            throw ValidationException.fileError(ioException);
        }
        return writer;
    }

    /**
     * Add a single-column foreign key constraint. It is created with the other constraints, after the tables (see
     * {@link TableCreator#createTables(org.eclipse.persistence.sessions.DatabaseSession)}), and is dropped before the tables. If the table already has
     * a foreign key of that name, or its foreign keys were set with
     * {@link #setUserDefinedForeignKeyConstraints(Map)}, nothing is added.
     *
     * @param name the constraint name
     * @param sourceField the column of this table
     * @param targetField the column it refers to, normally the primary key of the target table
     * @param targetTable the table it refers to, qualified with its schema if it has one
     */
    public void addForeignKeyConstraint(String name, String sourceField, String targetField, String targetTable) {
        ForeignKeyConstraint foreignKey = new ForeignKeyConstraint(name, sourceField, targetField, targetTable);
        addForeignKeyConstraint(foreignKey);
    }

    /**
     * Add a single-column unique constraint. It is created with the other constraints, after the tables, or
     * within {@code CREATE TABLE} on databases that require that.
     *
     * @param name the constraint name
     * @param sourceField the column
     */
    public void addUniqueKeyConstraint(String name, String sourceField) {
        UniqueKeyConstraint uniqueKey = new UniqueKeyConstraint(name, sourceField);
        addUniqueKeyConstraint(uniqueKey);
    }

    /**
     * Add a unique constraint on several columns. See {@link #addUniqueKeyConstraint(String, String)}.
     *
     * @param name the constraint name
     * @param sourceFields the columns, in order
     */
    public void addUniqueKeyConstraint(String name, String[] sourceFields) {
        UniqueKeyConstraint uniqueKey = new UniqueKeyConstraint(name, sourceFields);
        addUniqueKeyConstraint(uniqueKey);
    }

    /**
     * Add a foreign key constraint, which may have several columns or an {@code ON DELETE} action. See
     * {@link #addForeignKeyConstraint(String, String, String, String)}.
     *
     * @param foreignKey the constraint
     */
    public void addForeignKeyConstraint(ForeignKeyConstraint foreignKey) {
        if (! hasUserDefinedForeignKeyConstraints) {
            if (!foreignKeyMap.containsKey(foreignKey.getName())) {
                foreignKeyMap.put(foreignKey.getName(), foreignKey);
            }
        }
    }

    /**
     * Add a unique constraint. See {@link #addUniqueKeyConstraint(String, String)}.
     *
     * @param uniqueKey the constraint
     */
    public void addUniqueKeyConstraint(UniqueKeyConstraint uniqueKey) {
        getUniqueKeys().add(uniqueKey);
    }

    /**
     * Add a check constraint, which is written into {@code CREATE TABLE}.
     *
     * @param checkConstraint the constraint
     */
    public void addCheckConstraint(CheckConstraint checkConstraint) {
        getCheckConstraints().add(checkConstraint);
    }

    public List<CheckConstraint> getCheckConstraints() {
        return checkConstraints;
    }

    /**
     * Add an index. Indexes are created right after the table and dropped before it.
     *
     * @param index the index
     */
    public void addIndex(IndexDefinition index) {
        getIndexes().add(index);
    }

    /**
     * Add a primary key column that the database may fill in on insert (an identity or auto-increment column),
     * with the platform's default size. The type must be a whole number type.
     * <p>
     * The identity clause (such as {@code GENERATED BY DEFAULT AS IDENTITY} or {@code AUTO_INCREMENT}) is only
     * written when the platform supports identity columns and a descriptor of the session's project uses native
     * sequencing that reads the value after insert for this column. Otherwise this adds a plain primary key column.
     *
     * @param fieldName the column name
     * @param type the Java type of the values, such as {@code Long.class}
     */
    public void addIdentityField(String fieldName, Class<?> type) {
        FieldDefinition fieldDef = new FieldDefinition(fieldName, type);
        fieldDef.setIsIdentity(true);
        fieldDef.setIsPrimaryKey(true);
        addField(fieldDef);
    }

    /**
     * Add a primary key column that the database may fill in on insert, with a size.
     * See {@link #addIdentityField(String, Class)}.
     *
     * @param fieldName the column name
     * @param type the Java type of the values, such as {@code Long.class}
     * @param fieldSize the size, or precision
     */
    public void addIdentityField(String fieldName, Class<?> type, int fieldSize) {
        FieldDefinition fieldDef = new FieldDefinition(fieldName, type, fieldSize);
        fieldDef.setIsIdentity(true);
        fieldDef.setIsPrimaryKey(true);
        addField(fieldDef);
    }

    /**
     * Add a primary key column, which is not nullable, with the platform's default size. Call this once for each
     * column of a composite primary key; the columns form the key in the order they were added.
     *
     * @param fieldName the column name
     * @param type the Java type of the values
     */
    public void addPrimaryKeyField(String fieldName, Class<?> type) {
        FieldDefinition fieldDef = new FieldDefinition(fieldName, type);
        fieldDef.setIsPrimaryKey(true);
        addField(fieldDef);
    }

    /**
     * Add a primary key column with a size. See {@link #addPrimaryKeyField(String, Class)}.
     *
     * @param fieldName the column name
     * @param type the Java type of the values
     * @param fieldSize the size, such as the length of a {@code VARCHAR}
     */
    public void addPrimaryKeyField(String fieldName, Class<?> type, int fieldSize) {
        FieldDefinition fieldDef = new FieldDefinition(fieldName, type, fieldSize);
        fieldDef.setIsPrimaryKey(true);
        addField(fieldDef);
    }

    /**
     * INTERNAL:
     * Return the alter table statement to add the constraints.
     * This is done separately from the create because of dependencies.
     */
    @Deprecated(forRemoval = true, since = "4.0.9")
    public Writer buildConstraintCreationWriter(AbstractSession session, ForeignKeyConstraint foreignKey, Writer writer) throws ValidationException {
        try {
            writer.write("ALTER TABLE " + getFullName());
            writer.write(" ADD CONSTRAINT ");
            if (!session.getPlatform().shouldPrintConstraintNameAfter()) {
                writer.write(foreignKey.getName() + " ");
            }
            foreignKey.appendDBString(writer, session);
            if (session.getPlatform().shouldPrintConstraintNameAfter()) {
                writer.write(" CONSTRAINT " + foreignKey.getName());
            }
        } catch (IOException ioException) {
            throw ValidationException.fileError(ioException);
        }

        return writer;
    }

    /**
     * INTERNAL:
     * Return the alter table statement to drop the constraints.
     * This is done separately to allow constraints to be dropped before the tables.
     */
    @Deprecated(forRemoval = true, since = "4.0.9")
    public Writer buildConstraintDeletionWriter(AbstractSession session, ForeignKeyConstraint foreignKey, Writer writer) throws ValidationException {
        try {
            writer.write("ALTER TABLE " + getFullName());
            writer.write(session.getPlatform().getConstraintDeletionString() + foreignKey.getName());
        } catch (IOException ioException) {
            throw ValidationException.fileError(ioException);
        }
        return writer;
    }

    /**
     * INTERNAL:
     * Return the alter table statement to add the constraints.
     * This is done separately from the create because of dependencies.
     */
    @Deprecated(forRemoval = true, since = "4.0.9")
    public Writer buildUniqueConstraintCreationWriter(AbstractSession session, UniqueKeyConstraint uniqueKey, Writer writer) throws ValidationException {
        try {
            writer.write("ALTER TABLE " + getFullName());
            writer.write(" ADD CONSTRAINT ");
            if (!session.getPlatform().shouldPrintConstraintNameAfter()) {
                writer.write(uniqueKey.getName() + " ");
            }
            uniqueKey.appendDBString(writer, session);
            if (session.getPlatform().shouldPrintConstraintNameAfter()) {
                writer.write(" CONSTRAINT " + uniqueKey.getName());
            }
        } catch (IOException ioException) {
            throw ValidationException.fileError(ioException);
        }
        return writer;
    }

    /**
     * INTERNAL:
     * Return the alter table statement to drop the constraints.
     * This is done separately to allow constraints to be dropped before the tables.
     */
    @Deprecated(forRemoval = true, since = "4.0.9")
    public Writer buildUniqueConstraintDeletionWriter(AbstractSession session, UniqueKeyConstraint uniqueKey, Writer writer) throws ValidationException {
        try {
            writer.write("ALTER TABLE " + getFullName());
            writer.write(session.getPlatform().getUniqueConstraintDeletionString() + uniqueKey.getName());
        } catch (IOException ioException) {
            throw ValidationException.fileError(ioException);
        }
        return writer;
    }

    /**
     * INTERNAL:
     * Return the index creation statement.
     */
    @Deprecated(forRemoval = true, since = "4.0.9")
    public IndexDefinition buildIndex(AbstractSession session, String key, List<String> columnNames, boolean isUniqueSetOnField) {
        DDLPlatform platform = session.getPlatform();
        String indexName = FrameworkHelper.buildConstraintName(getName(), key, session.getPlatform().getIndexNamePrefix(isUniqueSetOnField),
                platform.getStartDelimiter(), platform.getEndDelimiter(), platform.getMaxIndexNameSize());
        IndexDefinition index = new IndexDefinition();
        index.setName(indexName);
        index.setTargetTable(getFullName());
        index.getFields().addAll(columnNames);
        return index;
    }

    /**
     * INTERNAL:
     * Return the index drop statement.
     */
    @Deprecated(forRemoval = true, since = "4.0.9")
    public Writer buildIndexDeletionWriter(AbstractSession session, String key, Writer writer, boolean isUniqueSetOnField) {
        DDLPlatform platform = session.getPlatform();
        String indexName = FrameworkHelper.buildConstraintName(getName(), key, session.getPlatform().getIndexNamePrefix(isUniqueSetOnField),
                platform.getStartDelimiter(), platform.getEndDelimiter(), platform.getMaxIndexNameSize());
        IndexDefinition index = new IndexDefinition();
        index.setName(indexName);
        index.setTargetTable(getFullName());
        index.buildDeletionWriter(session, writer);
        return writer;
    }


    /**
     * INTERNAL:
     * Return the beginning of the sql create statement - the part before the name.
     * Unless temp table is created should be "CREATE TABLE "
     */
    public String getCreationPrefix() {
        return creationPrefix;
    }

    /**
     * INTERNAL:
     * Set the beginning of the sql create statement - the part before the name.
     * Use to create temp. table.
     */
    public void setCreationPrefix(String  creationPrefix) {
        this.creationPrefix = creationPrefix;
    }

    /**
     * INTERNAL:
     * Return the end of the sql create statement - the part after the field list.
     * Unless temp table is created should be empty.
     */
    public String getCreationSuffix() {
        return creationSuffix;
    }

    /**
     * Return the schema associated with this table.
     */
    @Override
    public String getDatabaseSchema() {
        return getTable().getTableQualifier();
    }

    /**
     * INTERNAL:
     * Set the end of the sql create statement - the part after the field list.
     */
    public void setCreationSuffix(String  creationSuffix) {
        this.creationSuffix = creationSuffix;
    }

    public String getComment() {
        return comment;
    }

    /**
     * INTERNAL:
     * Return the create table statement.
     */
    @Override
    @Deprecated(forRemoval = true, since = "4.0.9")
    public Writer buildCreationWriter(AbstractSession session, Writer writer) throws ValidationException {
        try {
            if (comment != null && !comment.isEmpty()) {
                writer.write(" /* "+ comment + " */ ");
            }
            writer.write(getCreationPrefix() + getFullName() + " (");
            for (Iterator<FieldDefinition> itetrator = getFields().iterator(); itetrator.hasNext();) {
                FieldDefinition field = itetrator.next();
                field.appendDBString(writer, session, this);
                if (itetrator.hasNext()) {
                    writer.write(", ");
                }
            }
            List<String> keyFields = getPrimaryKeyFieldNames();
            if ((!keyFields.isEmpty()) && session.getPlatform().supportsPrimaryKeyConstraint()) {
                writer.write(", ");
                if (session.getPlatform().requiresNamedPrimaryKeyConstraints()) {
                    writer.write("CONSTRAINT " + getFullName() + "_PK ");
                }
                writer.write("PRIMARY KEY (");
                for (Iterator<String> iterator = keyFields.iterator(); iterator.hasNext();) {
                    writer.write(iterator.next());
                    if (iterator.hasNext()) {
                        writer.write(", ");
                    }
                }
                writer.write(")");
            }
            if (session.getPlatform().requiresUniqueConstraintCreationOnTableCreate()) {
                for (UniqueKeyConstraint constraint : getUniqueKeys()) {
                    writer.write(", ");
                    constraint.appendDBString(writer, session);
                }
            }
            List<CheckConstraint> allCheckConstraints = new ArrayList<>(getCheckConstraints());
            getFields().forEach(field -> allCheckConstraints.addAll(field.getCheckConstraints()));
            if (session.getPlatform().supportsCheckConstraints()) {
                for (CheckConstraint constraint : allCheckConstraints) {
                    writer.write(", ");
                    constraint.appendDBString(writer, session);
                }
            } else if (!allCheckConstraints.isEmpty()) {
                session.log(SessionLog.WARNING, SessionLog.DDL, "check_constraints_not_supported",
                        getFullName(), session.getPlatform().getClass().getSimpleName());
            }
            writer.write(")");
            //let the platform write out the CreationSuffix and the platform's default tableCreationSuffix
            session.getPlatform().writeTableCreationSuffix(writer, getCreationSuffix());
        } catch (IOException ioException) {
            throw ValidationException.fileError(ioException);
        }
        return writer;
    }

    /**
     * INTERNAL:
     * Return the drop table statement.
     */
    @Override
    @Deprecated(forRemoval = true, since = "4.0.9")
    public Writer buildDeletionWriter(AbstractSession session, Writer writer) throws ValidationException {
        try {
            writer.write("DROP TABLE " + getFullName() + session.getPlatform().getDropCascadeString());
        } catch (IOException ioException) {
            throw ValidationException.fileError(ioException);
        }
        return writer;
    }

    /**
     * INTERNAL:
     */
    @Override
    @Deprecated(forRemoval = true, since = "4.0.9")
    public Writer buildVPDCreationPolicyWriter(AbstractSession session, Writer writer) {
        try {
            writer.write(session.getPlatform().getVPDCreationPolicyString(getName(), session));
            return writer;
        } catch (IOException ioException) {
            throw ValidationException.fileError(ioException);
        }
    }

    /**
     * INTERNAL:
     */
    @Override
    @Deprecated(forRemoval = true, since = "4.0.9")
    public Writer buildVPDCreationFunctionWriter(AbstractSession session, Writer writer) {
        try {
            writer.write(session.getPlatform().getVPDCreationFunctionString(getName(), tenantFieldName));
        } catch (IOException ioException) {
            throw ValidationException.fileError(ioException);
        }

        return writer;
    }

    /**
     * INTERNAL:
     * Build the create schema DDL.
     */
    @Deprecated(forRemoval = true, since = "4.0.9")
    protected Writer buildDatabaseSchemaCreationWriter(AbstractSession session, Writer writer, Set<String> createdDatabaseSchemas) {
        try {
            writer.write(session.getPlatform().getCreateDatabaseSchemaString(getDatabaseSchemaDelimited(session)));
        } catch (IOException ioException) {
            throw ValidationException.fileError(ioException);
        }

        // Tag that we created a schema (to avoid creating it again)
        createdDatabaseSchemas.add(getDatabaseSchemaKey());
        return writer;
    }

    // The schema name as DDL must spell it: delimited when the table uses delimiters, as runtime SQL
    // does. getDatabaseSchema() stays undelimited, for comparison with database metadata.
    private String getDatabaseSchemaDelimited(AbstractSession session) {
        DatabaseTable table = getTable();
        return table == null ? getDatabaseSchema() : table.getTableQualifierDelimited(session.getPlatform());
    }

    // The key that tracks created schemas: the qualifier as the DDL spells it, so a delimited
    // "Mixed" and an undelimited Mixed, which are different schemas, are tracked separately. The schema of
    // a sequence table, which has no DatabaseTable, is spelled that way already, and its qualifier can name just the
    // catalog.
    private String getDatabaseSchemaKey() {
        String qualifier = getQualifier();
        return qualifier == null || qualifier.isEmpty() || getTable() == null ? getDatabaseSchema() : qualifier;
    }

    /**
     * INTERNAL:
     * Build the drop schema DDL.
     */
    @Deprecated(forRemoval = true, since = "4.0.9")
    protected Writer buildDatabaseSchemaDeletionWriter(AbstractSession session, Writer writer) {
        try {
            writer.write(session.getPlatform().getDropDatabaseSchemaString(getDatabaseSchemaDelimited(session)));
        } catch (IOException ioException) {
            throw ValidationException.fileError(ioException);
        }

        return writer;
    }

    /**
     * INTERNAL:
     */
    @Override
    @Deprecated(forRemoval = true, since = "4.0.9")
    public Writer buildVPDDeletionWriter(AbstractSession session, Writer writer) {
        try {
            writer.write(session.getPlatform().getVPDDeletionString(getName(), session));
        } catch (IOException ioException) {
            throw ValidationException.fileError(ioException);
        }

        return writer;
    }

    /**
     * INTERNAL:
     * Build the foreign key constraints.
     */
    protected void buildFieldTypes(AbstractSession session) {
        // The ForeignKeyConstraint object is the newer way of doing things.
        // We support FieldDefinition.getForeignKeyFieldName() due to backwards compatibility
        // by converting it. To allow mixing both ways, we just add converted one to foreignKeys list.
        for (FieldDefinition field : getFields()) {
            if (field.getForeignKeyFieldName() != null) {
                addForeignKeyConstraint(buildForeignKeyConstraint(field, session.getPlatform()));
            }
        }
    }

    /**
     * Build a foreign key constraint using FieldDefinition.getForeignKeyFieldName().
     */
    @Deprecated(forRemoval = true, since = "4.0.9")
    protected ForeignKeyConstraint buildForeignKeyConstraint(FieldDefinition field, DDLPlatform platform) {
        List<String> sourceFields = new ArrayList<>();
        List<String> targetFields = new ArrayList<>();
        ForeignKeyConstraint fkConstraint = new ForeignKeyConstraint();

        String fkQualifiedName = field.getForeignKeyFieldName();

        int index = fkQualifiedName.lastIndexOf('.');
        String targetTableName = fkQualifiedName.substring(0, index);

        sourceFields.add(field.getName());
        targetFields.add(fkQualifiedName.substring(index + 1));

        fkConstraint.setSourceFields(sourceFields);
        fkConstraint.setTargetFields(targetFields);
        fkConstraint.setTargetTable(targetTableName);
        String tempName = FrameworkHelper.buildConstraintName(this.getName(), field.getName(), "FK_",
                platform.getStartDelimiter(), platform.getEndDelimiter(), platform.getMaxForeignKeyNameSize());

        fkConstraint.setName(tempName);
        return fkConstraint;
    }

    /**
     * Build a foreign key constraint.
     */
    @Deprecated(forRemoval = true, since = "4.0.9")
    protected ForeignKeyConstraint buildForeignKeyConstraint(List<String> fkFieldNames, List<String> pkFieldNames, TableDefinition targetTable, DDLPlatform platform) {
        assert !fkFieldNames.isEmpty() && fkFieldNames.size() == pkFieldNames.size();

        ForeignKeyConstraint fkConstraint = new ForeignKeyConstraint();
        for(int i=0; i<fkFieldNames.size(); i++) {
            fkConstraint.getSourceFields().add(fkFieldNames.get(i));
            fkConstraint.getTargetFields().add(pkFieldNames.get(i));
        }

        fkConstraint.setTargetTable(targetTable.getFullName());
        String fkFieldName = fkFieldNames.get(0);
        String name = FrameworkHelper.buildConstraintName(this.getName(), fkFieldName, "FK_",
                platform.getStartDelimiter(), platform.getEndDelimiter(), platform.getMaxForeignKeyNameSize());

        fkConstraint.setName(name);
        return fkConstraint;
    }

    protected UniqueKeyConstraint buildUniqueKeyConstraint(String name, List<String> fieldNames, int serialNumber, DDLPlatform platform) {
        assert !fieldNames.isEmpty();

        UniqueKeyConstraint unqConstraint = new UniqueKeyConstraint();

        for (String fieldName : fieldNames) {
            unqConstraint.addSourceField(fieldName);
        }

        // If the name was not provided, default one, otherwise use the name provided.
        if (name == null || name.isEmpty()) {
            unqConstraint.setName(FrameworkHelper.buildConstraintName(getName(), String.valueOf(serialNumber), "UNQ_",
                    platform.getStartDelimiter(), platform.getEndDelimiter(), platform.getMaxUniqueKeyNameSize()));
        } else {
            // Hack if off if it exceeds the max size.
            if (name.length() > platform.getMaxUniqueKeyNameSize()) {
                unqConstraint.setName(name.substring(0, platform.getMaxUniqueKeyNameSize() - 1));
            } else {
                unqConstraint.setName(name);
            }
        }

        return unqConstraint;
    }

    /**
     * Performs a deep copy of this table definition.
     */
    @Override
    public Object clone() {
        TableDefinition clone = (TableDefinition)super.clone();
        if (fields != null) {
            clone.setFields(new ArrayList<>(fields.size()));
            for (FieldDefinition fieldDef : getFields()) {
                clone.addField((FieldDefinition)fieldDef.clone());
            }
        }
        if (foreignKeyMap != null) {
            clone.setForeignKeyMap(new HashMap<>(this.foreignKeyMap));
        }
        if (uniqueKeys != null) {
            clone.setUniqueKeys(new ArrayList<>(this.uniqueKeys));
        }
        if (checkConstraints != null) {
            clone.checkConstraints = new ArrayList<>(checkConstraints);
        }
        return clone;
    }

    /**
     * INTERNAL:
     * Execute the SQL alter table constraint creation string.
     */
    @Deprecated(forRemoval = true, since = "4.0.9")
    public void createConstraints(AbstractSession session, Writer schemaWriter) throws EclipseLinkException {
        createUniqueConstraints(session, schemaWriter);
        createForeignConstraints(session, schemaWriter);
    }

    @Deprecated(forRemoval = true, since = "4.0.9")
    void createUniqueConstraints(final AbstractSession session, final Writer schemaWriter) throws ValidationException {
        if (schemaWriter == null) {
            createUniqueConstraintsOnDatabase(session);
            return;
        }

        if ((!session.getPlatform().supportsUniqueKeyConstraints())
                || getUniqueKeys().isEmpty()
                || session.getPlatform().requiresUniqueConstraintCreationOnTableCreate()) {
            return;
        }
        for (UniqueKeyConstraint uniqueKey : getUniqueKeys()) {
            buildUniqueConstraintCreationWriter(session, uniqueKey, schemaWriter);
            writeLineSeperator(session, schemaWriter);
        }
    }

    @Deprecated(forRemoval = true, since = "4.0.9")
    void createForeignConstraints(final AbstractSession session, final Writer schemaWriter) throws ValidationException {
        if (schemaWriter == null) {
            createForeignConstraintsOnDatabase(session);
            return;
        }

        if (session.getPlatform().supportsForeignKeyConstraints()) {
            for (ForeignKeyConstraint foreignKey : getForeignKeyMap().values()) {
                if (! foreignKey.disableForeignKey()) {
                    buildConstraintCreationWriter(session, foreignKey, schemaWriter);
                    writeLineSeperator(session, schemaWriter);
                }
            }
        }
    }

    /**
     * INTERNAL:
     * Execute the SQL alter table constraint creation string.
     */
    @Deprecated(forRemoval = true, since = "4.0.9")
    public void createConstraintsOnDatabase(AbstractSession session) throws EclipseLinkException {
        createUniqueConstraintsOnDatabase(session);
        createForeignConstraintsOnDatabase(session);
    }

    /**
     * INTERNAL:
     * Execute the DDL to create the database schema for this object.
     */
    @Override
    @Deprecated(forRemoval = true, since = "4.0.9")
    public void createDatabaseSchema(AbstractSession session, Writer writer, Set<String> createdDatabaseSchemas) throws EclipseLinkException {
        buildDatabaseSchemaCreationWriter(session, writer, createdDatabaseSchemas);
    }

    /**
     * INTERNAL:
     * Execute the DDL to create the database schema for this object.
     */
    @Override
    @Deprecated(forRemoval = true, since = "4.0.9")
    public void createDatabaseSchemaOnDatabase(AbstractSession session, Set<String> createdDatabaseSchemas) throws EclipseLinkException {
        session.priviledgedExecuteNonSelectingCall(new SQLCall(buildDatabaseSchemaCreationWriter(session, new StringWriter(), createdDatabaseSchemas).toString()));
    }

    @Deprecated(forRemoval = true, since = "4.0.9")
    void createUniqueConstraintsOnDatabase(final AbstractSession session) throws ValidationException, DatabaseException {
        if ((!session.getPlatform().supportsUniqueKeyConstraints())
                || getUniqueKeys().isEmpty()
                || session.getPlatform().requiresUniqueConstraintCreationOnTableCreate()) {
            return;
        }

        for (UniqueKeyConstraint uniqueKey : getUniqueKeys()) {
            session.priviledgedExecuteNonSelectingCall(new SQLCall(buildUniqueConstraintCreationWriter(session, uniqueKey, new StringWriter()).toString()));
        }
    }

    @Deprecated(forRemoval = true, since = "4.0.9")
    void createForeignConstraintsOnDatabase(final AbstractSession session) throws ValidationException, DatabaseException {
        if ((!session.getPlatform().supportsForeignKeyConstraints()) || getForeignKeyMap().isEmpty()) {
            return;
        }

        for (ForeignKeyConstraint foreignKey : getForeignKeyMap().values()) {
            if (! foreignKey.disableForeignKey()) {
                session.priviledgedExecuteNonSelectingCall(new SQLCall(buildConstraintCreationWriter(session, foreignKey, new StringWriter()).toString()));
            }
        }
    }

    /**
     * INTERNAL:<br>
     * Write the SQL create index string to create index if
     * passed a writer, else delegate to a method that executes the string on
     * the database.
     *
     * @throws ValidationException wraps any IOException from the writer
     */
    @Deprecated(forRemoval = true, since = "4.0.9")
    public void createIndexes(AbstractSession session, Writer writer) {
        if (!session.getPlatform().supportsIndexes()) {
            return;
        }
        // Primary key
        if (session.getPlatform().shouldCreateIndicesForPrimaryKeys()) {
            List<String> primKeyList = getPrimaryKeyFieldNames();
            if (!primKeyList.isEmpty()) {
                IndexDefinition index = buildIndex(session, primKeyList.get(0), primKeyList, false);
                if (writer == null) {
                    index.createOnDatabase(session);
                } else {
                    index.buildCreationWriter(session, writer);
                    writeLineSeperator(session, writer);
                }
            }
        }
        // Unique keys
        if (session.getPlatform().shouldCreateIndicesOnUniqueKeys()) {
            // indices for columns in unique key constraint declarations
            for (UniqueKeyConstraint uniqueKey : getUniqueKeys()) {
                IndexDefinition index = buildIndex(session, uniqueKey.getName(), uniqueKey.getSourceFields(), false);
                if (writer == null) {
                    index.createOnDatabase(session);
                } else {
                    index.buildCreationWriter(session, writer);
                    writeLineSeperator(session, writer);
                }
            }

            // indices for columns with unique=true declarations
            for (FieldDefinition field : getFields()) {
                if (field.isUnique()) {
                    List<String> columnAsList = new ArrayList<>();
                    columnAsList.add(field.getName());
                    IndexDefinition index = buildIndex(session, field.getName(), columnAsList, true);
                    if (writer == null) {
                        index.createOnDatabase(session);
                    } else {
                        index.buildCreationWriter(session, writer);
                        writeLineSeperator(session, writer);
                    }
                }
            }
        }
        // Foreign keys
        if (session.getPlatform().shouldCreateIndicesOnForeignKeys()) {
            // indices for columns in foreign key constraint declarations
            for (ForeignKeyConstraint foreignKey : getForeignKeys()) {
                if (!foreignKey.isDisableForeignKey()) {
                    // Do not re-index pk.
                    boolean alreadyIndexed = false;
                    List<String> primaryKeys = getPrimaryKeyFieldNames();
                    if ((primaryKeys.size() == foreignKey.getSourceFields().size())
                            && primaryKeys.containsAll(foreignKey.getSourceFields())) {
                        alreadyIndexed = true;
                    }
                    // Also check unique fields.
                    if (foreignKey.getSourceFields().size() == 1) {
                        FieldDefinition field = getField(foreignKey.getSourceFields().get(0));
                        if ((field != null) && field.isUnique()) {
                            alreadyIndexed = true;
                        }
                    }
                    for (UniqueKeyConstraint uniqueConstraint : getUniqueKeys()) {
                        if ((uniqueConstraint.getSourceFields().size() == foreignKey.getSourceFields().size())
                                && uniqueConstraint.getSourceFields().containsAll(foreignKey.getSourceFields())) {
                            alreadyIndexed = true;
                            break;
                        }
                    }
                    if (!alreadyIndexed) {
                        IndexDefinition index = buildIndex(session, foreignKey.getName(), foreignKey.getSourceFields(), false);
                        if (writer == null) {
                            try {
                                index.createOnDatabase(session);
                            } catch (Exception failed) {
                                //ignore
                            }
                        } else {
                            index.buildCreationWriter(session, writer);
                            writeLineSeperator(session, writer);
                        }
                    }
                }
            }
        }
        // Indexes
        for (IndexDefinition index : getIndexes()) {
            if (writer == null) {
                index.createOnDatabase(session);
            } else {
                index.buildCreationWriter(session, writer);
                writeLineSeperator(session, writer);
            }
        }
    }

    @Deprecated(forRemoval = true, since = "4.0.9")
    public void writeLineSeperator(AbstractSession session, Writer writer) {
        try {
            if (this.createSQLFiles) {
                writer.write(session.getPlatform().getStoredProcedureTerminationToken());
            }
            writer.write("\n");
        } catch (IOException exception) {
            throw ValidationException.fileError(exception);
        }
    }

    /**
     * INTERNAL:
     * Return the delete SQL string.
     */
    @Deprecated(forRemoval = true, since = "4.0.9")
    public String deletionStringFor(DatabaseAccessor accessor) {
        return "DROP TABLE " + this.getName();
    }

    /**
     * INTERNAL:
     * Execute the DDL to drop the database schema for this object.
     */
    @Override
    @Deprecated(forRemoval = true, since = "4.0.9")
    public void dropDatabaseSchema(AbstractSession session, Writer writer) throws EclipseLinkException {
        buildDatabaseSchemaDeletionWriter(session, writer);
    }

    /**
     * INTERNAL:
     * Execute the DDL to drop the database schema for this object.
     */
    @Override
    @Deprecated(forRemoval = true, since = "4.0.9")
    public void dropDatabaseSchemaOnDatabase(AbstractSession session) throws EclipseLinkException {
        session.priviledgedExecuteNonSelectingCall(new SQLCall(buildDatabaseSchemaDeletionWriter(session, new StringWriter()).toString()));
    }

    /**
     * INTERNAL:
     * Execute the SQL alter table constraint creation string.
     */
    @Deprecated(forRemoval = true, since = "4.0.9")
    public void dropConstraints(AbstractSession session, Writer schemaWriter) throws EclipseLinkException {
        if (schemaWriter == null) {
            dropConstraintsOnDatabase(session);
        } else {
            if (session.getPlatform().supportsForeignKeyConstraints()){
                for (ForeignKeyConstraint foreignKey : getForeignKeyMap().values()) {
                    buildConstraintDeletionWriter(session, foreignKey, schemaWriter);
                    writeLineSeperator(session, schemaWriter);
                }
            }
            if (session.getPlatform().supportsUniqueKeyConstraints()
                    && (!session.getPlatform().requiresUniqueConstraintCreationOnTableCreate())) {
                for (UniqueKeyConstraint uniqueKey : getUniqueKeys()) {
                    buildUniqueConstraintDeletionWriter(session, uniqueKey, schemaWriter);
                    writeLineSeperator(session, schemaWriter);
                }
            }
        }
    }

    /**
     * INTERNAL:
     * Execute the SQL alter table constraint creation string. Exceptions are caught and masked so that all
     * the foreign keys are dropped (even if they don't exist).
     */
    @Deprecated(forRemoval = true, since = "4.0.9")
    public void dropConstraintsOnDatabase(AbstractSession session) throws EclipseLinkException {
        dropForeignConstraintsOnDatabase(session);
        dropUniqueConstraintsOnDatabase(session);
    }

    private void dropUniqueConstraintsOnDatabase(final AbstractSession session) throws ValidationException {
        if ((!session.getPlatform().supportsUniqueKeyConstraints())
                || getUniqueKeys().isEmpty()
                || session.getPlatform().requiresUniqueConstraintCreationOnTableCreate()) {
            return;
        }

        for (UniqueKeyConstraint uniqueKey : getUniqueKeys()) {
            try {
                session.priviledgedExecuteNonSelectingCall(new SQLCall(buildUniqueConstraintDeletionWriter(session, uniqueKey, new StringWriter()).toString()));
            } catch (DatabaseException ex) {/* ignore */
            }
        }
    }

    private void dropForeignConstraintsOnDatabase(final AbstractSession session) throws ValidationException {
        if ((!session.getPlatform().supportsForeignKeyConstraints()) || getForeignKeyMap().isEmpty()) {
            return;
        }

        for (ForeignKeyConstraint foreignKey : getForeignKeyMap().values()) {
            try {
                session.priviledgedExecuteNonSelectingCall(new SQLCall(buildConstraintDeletionWriter(session, foreignKey, new StringWriter()).toString()));
            } catch (DatabaseException ex) {/* ignore */
            }
        }
    }

    /**
     * INTERNAL:<br>
     * Write the SQL drop index string to drop indexes if passed a writer,
     * else delegate to a method that executes the string on the database.
     * @throws ValidationException wraps any IOException from the writer
     */
    @Deprecated(forRemoval = true, since = "4.0.9")
    public void dropIndexes(AbstractSession session, Writer writer) {
        if (!session.getPlatform().supportsIndexes()) {
            return;
        }
        // Primary key
        if (session.getPlatform().shouldCreateIndicesForPrimaryKeys()) {
            List<String> primKeyList = getPrimaryKeyFieldNames();
            if (!primKeyList.isEmpty()) {
                IndexDefinition index = buildIndex(session, primKeyList.get(0), primKeyList, false);
                if (writer == null) {
                    try {
                        index.dropFromDatabase(session);
                    } catch (Exception notThere) {
                        //ignore
                    }
                } else {
                    index.buildDeletionWriter(session, writer);
                    writeLineSeperator(session, writer);
                }
            }
        }
        // Unique keys
        if (session.getPlatform().shouldCreateIndicesOnUniqueKeys()) {
            // indices for columns in unique key constraint declarations
            for (UniqueKeyConstraint uniqueKey : getUniqueKeys()) {
                IndexDefinition index = buildIndex(session, uniqueKey.getName(), uniqueKey.getSourceFields(), false);
                if (writer == null) {
                    try {
                        index.dropFromDatabase(session);
                    } catch (Exception notThere) {
                        //ignore
                    }
                } else {
                    index.buildDeletionWriter(session, writer);
                    writeLineSeperator(session, writer);
                }
            }

            // indices for columns with unique=true declarations
            for (FieldDefinition field : getFields()) {
                if (field.isUnique()) {
                    List<String> columnAsList = new ArrayList<>();
                    columnAsList.add(field.getName());
                    IndexDefinition index = buildIndex(session, field.getName(), columnAsList, true);
                    if (writer == null) {
                        try {
                            index.dropFromDatabase(session);
                        } catch (Exception notThere) {
                            //ignore
                        }
                    } else {
                        index.buildDeletionWriter(session, writer);
                        writeLineSeperator(session, writer);
                    }
                }
            }
        }
        // Foreign keys
        if (session.getPlatform().shouldCreateIndicesOnForeignKeys()) {
            // indices for columns in foreign key constraint declarations
            for (ForeignKeyConstraint foreignKey : getForeignKeys()) {
                if (!foreignKey.isDisableForeignKey()) {
                    // Do not re-index pk.
                    boolean alreadyIndexed = false;
                    List<String> primaryKeys = getPrimaryKeyFieldNames();
                    if ((primaryKeys.size() == foreignKey.getSourceFields().size())
                            && primaryKeys.containsAll(foreignKey.getSourceFields())) {
                        alreadyIndexed = true;
                    }
                    // Also check unique fields.
                    if (foreignKey.getSourceFields().size() == 1) {
                        FieldDefinition field = getField(foreignKey.getSourceFields().get(0));
                        if ((field != null) && field.isUnique()) {
                            alreadyIndexed = true;
                        }
                    }
                    for (UniqueKeyConstraint uniqueConstraint : getUniqueKeys()) {
                        if ((uniqueConstraint.getSourceFields().size() == foreignKey.getSourceFields().size())
                                && uniqueConstraint.getSourceFields().containsAll(foreignKey.getSourceFields())) {
                            alreadyIndexed = true;
                            break;
                        }
                    }
                    if (!alreadyIndexed) {
                        IndexDefinition index = buildIndex(session, foreignKey.getName(), foreignKey.getSourceFields(), false);
                        if (writer == null) {
                            try {
                                index.dropFromDatabase(session);
                            } catch (Exception notThere) {
                                //ignore
                            }
                        } else {
                            index.buildDeletionWriter(session, writer);
                            writeLineSeperator(session, writer);
                        }
                    }
                }
            }
        }
        // Indexes
        for (IndexDefinition index : getIndexes()) {
            if (writer == null) {
                try {
                    index.dropFromDatabase(session);
                } catch (Exception notThere) {
                    //ignore
                }
            } else {
                index.buildDeletionWriter(session, writer);
                writeLineSeperator(session, writer);
            }
        }
    }

    /**
     * INTERNAL:
     */
    public Map<String, ForeignKeyConstraint> getForeignKeyMap() {
        return foreignKeyMap;
    }

    /**
     * INTERNAL:
     */
    public void setForeignKeyMap(Map<String, ForeignKeyConstraint> foreignKeyMap) {
        this.foreignKeyMap = foreignKeyMap;
    }

    /**
     * Return the column with the given name, or {@code null}. The name must match exactly, including case.
     */
    public FieldDefinition getField(String fieldName) {
        for (FieldDefinition field : getFields()) {
            if (field.getName().equals(fieldName)) {
                return field;
            }
        }
        return null;
    }

    /**
     * Return the columns, in the order they are written. The list is live.
     */
    public List<FieldDefinition> getFields() {
        return fields;
    }

    /**
     * Returns the ForeignKeyConstraint list.
     */
    public Collection<ForeignKeyConstraint> getForeignKeys() {
        return this.foreignKeyMap.values();
    }

    /**
     * Return the unique constraints. The list is live.
     */
    public List<UniqueKeyConstraint> getUniqueKeys() {
        return uniqueKeys;
    }

    /**
     */
    public void setIndexes(List<IndexDefinition> indexes) {
        this.indexes = indexes;
    }

    /**
     */
    public void setCreateVPDCalls(boolean createVPDCalls, String tenantFieldName) {
        this.createVPDCalls = createVPDCalls;
        this.tenantFieldName = tenantFieldName;
    }

    /**
     * Return the indexes. The list is live.
     */
    public List<IndexDefinition> getIndexes() {
        return indexes;
    }

    /**
     * Return the names of the primary key columns, in key order.
     */
    public List<String> getPrimaryKeyFieldNames() {
        List<String> keyNames = new ArrayList<>();

        for (FieldDefinition field : getFields()) {
            if (field.isPrimaryKey()) {
                keyNames.add(field.getName());
            }
        }
        return keyNames;
    }


    /**
     * Execute any statements required after the creation of the object
     */
    @Override
    @Deprecated(forRemoval = true, since = "4.0.9")
    public void postCreateObject(AbstractSession session, Writer createSchemaWriter, boolean createSQLFiles){
        // create indices on table's primary and unique keys (if required)
        setCreateSQLFiles(createSQLFiles);
        createIndexes(session, createSchemaWriter);
    }

    /**
     * Execute any statements required before the deletion of the object
     */
    @Override
    @Deprecated(forRemoval = true, since = "4.0.9")
    public void preDropObject(AbstractSession session, Writer dropSchemaWriter, boolean createSQLFiles) {
        // drop indices on table's primary and unique keys (if required)
        setCreateSQLFiles(createSQLFiles);
        dropIndexes(session, dropSchemaWriter);
    }

    /**
     * Replace the columns. The list is used as it is, not copied.
     */
    public void setFields(List<FieldDefinition> fields) {
        this.fields = fields;
    }

    /**
     * Set the ForeignKeyConstraint list.
     * If the list contains the same name foreign key constraints, only the first one of that name will be added.
     */
    public void setForeignKeys(List<ForeignKeyConstraint> foreignKeys) {
        this.foreignKeyMap.clear();
        if (foreignKeys != null) {
            for( ForeignKeyConstraint foreignKey : foreignKeys) {
                this.foreignKeyMap.put(foreignKey.getName(), foreignKey);
            }
        }
    }

    /**
     * Replace the unique constraints. The list is used as it is, not copied.
     */
    public void setUniqueKeys(List<UniqueKeyConstraint> uniqueKeys) {
        this.uniqueKeys = uniqueKeys;
    }

    /**
     * Set the foreign key constraints for this table, replacing any it has. After this call,
     * {@code addForeignKeyConstraint} adds nothing, so foreign keys that would otherwise be derived from the
     * mappings are not added either.
     *
     * @param foreignKeyConstraints the constraints, keyed by name
     */
    public void setUserDefinedForeignKeyConstraints(Map<String, ForeignKeyConstraint> foreignKeyConstraints) {
        foreignKeyMap = foreignKeyConstraints;
        hasUserDefinedForeignKeyConstraints = true;
    }

    /**
     * If this table has a schema (and catalog specified) make sure it is
     * created.
     */
    @Override
    public boolean shouldCreateDatabaseSchema(Set<String> createdDatabaseSchemas) {
        return hasDatabaseSchema() && ! createdDatabaseSchemas.contains(getDatabaseSchemaKey());
    }

    /**
     * INTERNAL:
     * Subclasses who care should override this method.
     */
    @Override
    @Deprecated(forRemoval = true, since = "4.0.9")
    public boolean shouldCreateVPDCalls(AbstractSession session) {
        if (createVPDCalls) {
            if (! session.getPlatform().supportsVPD()) {
                throw ValidationException.vpdNotSupported(session.getPlatform().getClass().getName());
            }
        }

        return createVPDCalls;
    }

    /**
     */
    public void setCreateSQLFiles(boolean genFlag) {
        this.createSQLFiles = genFlag;
    }

    @Deprecated(forRemoval = true, since = "4.0.9")
    public DatabaseTable getTable() {
        return table;
    }

    @Deprecated(forRemoval = true, since = "4.0.9")
    public void setTable(DatabaseTable table) {
        this.table = table;
    }

    /**
     * Set a comment, which is written as an SQL comment before {@code CREATE TABLE}.
     *
     * @param comment the comment, without comment delimiters
     */
    public void setComment(String comment) {
        this.comment = comment;
    }
}
