/*
 * Copyright (c) 2026, 2027 Contributors to the Eclipse Foundation.
 * Copyright (c) 1998, 2025 Oracle and/or its affiliates. All rights reserved.
 * Copyright (c) 1998, 2024 Sei Syvalta. All rights reserved.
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
//     Sei Syvalta  - Bug 330237 - Tables are created in unspecified order (DDL creation)
//     01/06/2011-2.3 Guy Pelletier
//       - 312244: can't map optional one-to-one relationship using @PrimaryKeyJoinColumn
//     04/05/2011-2.3 Guy Pelletier
//       - 337323: Multi-tenant with shared schema support (part 3)
//     09/09/2011-2.3.1 Guy Pelletier
//       - 356197: Add new VPD type to MultitenantType
//     11/10/2011-2.4 Guy Pelletier
//       - 357474: Address primaryKey option from tenant discriminator column
//     14/05/2012-2.4 Guy Pelletier
//       - 376603: Provide for table per tenant support for multitenant applications
//     31/05/2012-2.4 Guy Pelletier
//       - 381196: Multitenant persistence units with a dedicated emf should allow for DDL generation.
//     12/07/2012-2.5 Guy Pelletier
//       - 389090: JPA 2.1 DDL Generation Support (foreign key metadata support)
//     04/04/2013-2.4.3 Guy Pelletier
//       - 388564: Generated DDL does not match annotation
//     12/03/2026: Doug Clarke
//       - #3076: delimit the table qualifier in DDL as runtime SQL does
//         (with Claude Code (Anthropic) AI assistance)
//     12/29/2026: Doug Clarke
//       - #3495: document the class and its public methods, replacing the removed user guide page
//         (with Claude Code (Anthropic) AI assistance)
package org.eclipse.persistence.tools.schemaframework;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.exceptions.DatabaseException;
import org.eclipse.persistence.exceptions.ValidationException;
import org.eclipse.persistence.internal.core.helper.CoreClassConstants;
import org.eclipse.persistence.internal.databaseaccess.DatasourcePlatform;
import org.eclipse.persistence.internal.descriptors.FieldTransformation;
import org.eclipse.persistence.internal.descriptors.MethodBasedFieldTransformation;
import org.eclipse.persistence.internal.descriptors.TransformerBasedFieldTransformation;
import org.eclipse.persistence.internal.helper.ConversionManager;
import org.eclipse.persistence.internal.helper.DatabaseField;
import org.eclipse.persistence.internal.helper.DatabaseTable;
import org.eclipse.persistence.internal.helper.Helper;
import org.eclipse.persistence.internal.queries.ContainerPolicy;
import org.eclipse.persistence.internal.queries.MappedKeyMapContainerPolicy;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.logging.AbstractSessionLog;
import org.eclipse.persistence.logging.SessionLog;
import org.eclipse.persistence.mappings.AggregateCollectionMapping;
import org.eclipse.persistence.mappings.DatabaseMapping;
import org.eclipse.persistence.mappings.DirectCollectionMapping;
import org.eclipse.persistence.mappings.DirectMapMapping;
import org.eclipse.persistence.mappings.DirectToFieldMapping;
import org.eclipse.persistence.mappings.ForeignReferenceMapping;
import org.eclipse.persistence.mappings.ManyToManyMapping;
import org.eclipse.persistence.mappings.OneToManyMapping;
import org.eclipse.persistence.mappings.OneToOneMapping;
import org.eclipse.persistence.mappings.RelationTableMechanism;
import org.eclipse.persistence.mappings.TransformationMapping;
import org.eclipse.persistence.mappings.UnidirectionalOneToManyMapping;
import org.eclipse.persistence.mappings.converters.Converter;
import org.eclipse.persistence.mappings.converters.SerializedObjectConverter;
import org.eclipse.persistence.mappings.converters.TypeConversionConverter;
import org.eclipse.persistence.platform.database.DatabasePlatform;
import org.eclipse.persistence.sequencing.DefaultSequence;
import org.eclipse.persistence.sequencing.NativeSequence;
import org.eclipse.persistence.sequencing.Sequence;
import org.eclipse.persistence.sequencing.TableSequence;
import org.eclipse.persistence.sessions.DatabaseLogin;
import org.eclipse.persistence.sessions.Project;
import org.eclipse.persistence.sessions.Session;
import org.eclipse.persistence.sessions.server.ServerSession;

/**
 * Build the {@link TableDefinition}s for the tables that a project's relational descriptors map, and return them
 * in a {@link TableCreator}.
 * <p>
 * The generator covers direct and relationship mappings, join tables, element collection (direct collection and
 * map) tables, inheritance, secondary tables, version and timestamp locking columns, multitenant columns, and
 * large object columns. Column types come from the Java types of the mapped attributes, or from the column
 * definitions and sizes in the mappings; the database platform of the session that later runs the table creator
 * turns them into that database's types. Foreign key constraints are inferred from the mappings when the
 * platform supports them, unless {@code generateFKConstraints} is {@code false}. That flag only controls the
 * inferred constraints: foreign keys declared on a table, for example with {@code @ForeignKey} in Jakarta
 * Persistence, are still added.
 * <p>
 * Only relational projects are supported. If the project has an XML, EIS or object-relational data type
 * descriptor, a warning is logged and the returned table creator is empty, with no table definitions at all.
 * <p>
 * {@link SchemaManager} uses this class for its {@code ...DefaultTables} methods, which is the simplest way to
 * create the tables of a project:
 * <pre>{@code
 * new SchemaManager(session).createDefaultTables(true);
 * }</pre>
 * Use the generator directly to look at or change the table definitions before they are created, or to write
 * them out:
 * <pre>{@code
 * TableCreator tables = new DefaultTableGenerator(session.getProject(), true).generateDefaultTableCreator();
 * tables.getTableDefinitions().forEach(table -> table.setComment("Generated"));
 * tables.createTables(session);
 * }</pre>
 * Jakarta Persistence schema generation uses the same generator, configured with persistence unit properties
 * instead.
 *
 * @see TableCreator
 * @see SchemaManager
 * @author King Wang
 * @since Oracle TopLink 10.1.3
 */
public class DefaultTableGenerator {

    /** The project object used to generate the default data schema. */
    Project project;

    /** the target database platform. */
    protected DatabasePlatform databasePlatform;

    /**
     * Used to track the table definition: keyed by the table name, and valued
     * by the table definition object.
     */
    protected Map<String, TableDefinition> tableMap;

    /**
     * Used to track the field definition: keyed by the database field object, and
     * valued by the field definition.
     */
    protected Map<DatabaseField, FieldDefinition> fieldMap;

    /** DatabaseField pool (synchronized with above 'fieldMap') */
    protected Map<DatabaseField, DatabaseField> databaseFields;

    /** Enabled foreign keys declared without name. They get their name once all other foreign keys of the schema are known. */
    private final Map<TableDefinition, List<ForeignKeyConstraint>> unnamedForeignKeys = new LinkedHashMap<>();

    /** Foreign keys declared on further tables with the name of a table definition, such as a join table of two entities. */
    private final Map<TableDefinition, Map<DatabaseTable, List<ForeignKeyConstraint>>> furtherForeignKeys = new HashMap<>();

    /** Foreign keys of mappings without declaration. They are added once all declared ones are known. */
    private final Map<TableDefinition, List<ForeignKeyConstraint>> inferredForeignKeys = new LinkedHashMap<>();

    /** Unique constraints declared without name, with their table. Their generated name gives way to a declared one. */
    private final Map<UniqueKeyConstraint, TableDefinition> unnamedUniqueKeys = new LinkedHashMap<>();

    /** The declared names of check constraints, with the qualifiers of the tables that declare them. */
    private final Map<String, Set<String>> checkNames = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);

    /**
     * The check constraints of the tables of table sequences, by table name. {@link SchemaManager} creates these tables, but
     * their constraints are named together with those of the other tables.
     */
    private final Map<String, TableDefinition> sequenceTables = new TreeMap<>();

    /** When this flag is 'false' EclipseLink will not attempt to create fk constraints. */
    protected boolean generateFKConstraints;

    /**
     * Create a generator for the project. Foreign key constraints are generated if the project login's database
     * platform supports them.
     *
     * @param project the project whose descriptors map the tables
     */
    public DefaultTableGenerator(Project project) {
        this.project = project;
        if (project.getDatasourceLogin().getDatasourcePlatform() instanceof DatabasePlatform dbPlatform){
            this.databasePlatform = dbPlatform;
            this.generateFKConstraints = dbPlatform.supportsForeignKeyConstraints();
        }
        this.tableMap = new LinkedHashMap<>();
        this.fieldMap = new LinkedHashMap<>();
        this.databaseFields = new LinkedHashMap<>();
    }

    /**
     * Create a generator for the project.
     *
     * @param project the project whose descriptors map the tables
     * @param generateFKConstraints whether to generate foreign key constraints from the mappings
     */
    public DefaultTableGenerator(Project project, boolean generateFKConstraints){
        this(project);
        this.generateFKConstraints = generateFKConstraints;
    }

    /**
     * Build a table creator holding a definition for each table that the project maps. The database is not read.
     *
     * @return a new table creator
     */
    public TableCreator generateDefaultTableCreator() {
        TableCreator tblCreator = new TableCreator();

        //go through each descriptor and build the table/field definitions out of mappings
        for (ClassDescriptor descriptor : this.project.getOrderedDescriptors()) {

            if ((descriptor.isXMLDescriptor()) || (descriptor.isEISDescriptor()) || (descriptor.isObjectRelationalDataTypeDescriptor())) {
                //default table generator does not support ox, eis and object-relational descriptor
                AbstractSessionLog.getLog().log(SessionLog.WARNING, SessionLog.DDL, "relational_descriptor_support_only", null, true);
                nameConstraints();

                return tblCreator;
            }

            // Aggregate descriptors do not contain table/field data and are
            // processed through their owning entities. Aggregate descriptors
            // can not exist on their own.
            // Table per tenant descriptors will not be initialized.
            if (!descriptor.isDescriptorTypeAggregate() && ! (descriptor.hasTablePerMultitenantPolicy() && ! project.allowTablePerMultitenantDDLGeneration())) {
                initTableSchema(descriptor);
            }
        }

        //Post init the schema for relation table and direct collection/map tables, and several special mapping handlings.
        for (ClassDescriptor descriptor : this.project.getOrderedDescriptors()) {
            // Aggregate descriptors do not contain table/field data and are
            // processed through their owning entities. Aggregate descriptors
            // can not exist on their own.
            // Table per tenant descriptors will not be initialized.
            if (!descriptor.isAggregateDescriptor() && !descriptor.isAggregateCollectionDescriptor() && ! (descriptor.hasTablePerMultitenantPolicy() && ! project.allowTablePerMultitenantDDLGeneration())) {
                postInitTableSchema(descriptor);

                // If VPD descriptor we need to generate some DDL for its default table.
                if (descriptor.hasMultitenantPolicy()) {
                    descriptor.getMultitenantPolicy().addToTableDefinition(getTableDefFromDBTable(descriptor.getDefaultTable()));
                }
            }
        }

        nameConstraints();
        tblCreator.addTableDefinitions(tableMap.values());

        return tblCreator;
    }

    /**
     * Build a table creator as {@link #generateDefaultTableCreator()} does, then leave out the tables that the
     * database already has.
     * <p>
     * Existing tables are found with JDBC metadata, in the schema whose name is the connection's user name
     * ({@code DatabaseMetaData.getUserName()}), and are compared by their unqualified name, as given, with the
     * full name of each definition. On a database whose default schema has another name, or with tables that
     * have a schema, nothing is left out. {@link TableCreator#createTables(org.eclipse.persistence.sessions.DatabaseSession)}, which checks each
     * table on the database, is usually the better choice.
     *
     * @param session a logged in database or server session
     * @return a new table creator
     * @throws DatabaseException if the metadata cannot be read
     */
    public TableCreator generateFilteredDefaultTableCreator(AbstractSession session) throws DatabaseException {
        TableCreator tblCreator = generateDefaultTableCreator();

        try {
            //table existence check.
            Connection conn = null;
            if (session.isServerSession()) {
                //acquire a connection from the pool
                conn = ((ServerSession)session).getDefaultConnectionPool().acquireConnection().getConnection();
            } else if (session.isDatabaseSession()) {
                conn = session.getAccessor().getConnection();
            }
            if (conn == null) {
                //TODO: this is not pretty, connection is not obtained for some reason.
                return tblCreator;
            }
            DatabaseMetaData dbMetaData = conn.getMetaData();
            ResultSet resultSet = dbMetaData.getTables(null, dbMetaData.getUserName(), null, new String[] { "TABLE" });
            List<String> tablesInDatabase = new ArrayList<>();

            while (resultSet.next()) {
                //save all tables from the database
                tablesInDatabase.add(resultSet.getString("TABLE_NAME"));
            }

            resultSet.close();

            List<TableDefinition> existedTables = new ArrayList<>();
            List<String> existedTableNames = new ArrayList<>();
            Iterator<TableDefinition> tblDefIter = tblCreator.getTableDefinitions().iterator();

            while (tblDefIter.hasNext()) {
                TableDefinition tblDef = tblDefIter.next();

                //check if the to-be-created table is already in the database
                if (tablesInDatabase.contains(tblDef.getFullName())) {
                    existedTables.add(tblDef);
                    existedTableNames.add(tblDef.getFullName());
                }
            }

            if (!existedTableNames.isEmpty()) {
                session.getSessionLog().log(SessionLog.FINEST, SessionLog.DDL, "skip_create_existing_tables", existedTableNames);

                //remove the existed tables, won't create them.
                tblCreator.getTableDefinitions().removeAll(existedTables);
            }
        } catch (SQLException sqlEx) {
            throw DatabaseException.errorRetrieveDbMetadataThroughJDBCConnection();
        }

        return tblCreator;
    }

    /**
     * Build tables/fields information into the table creator object from a EclipseLink descriptor.
     * This should handle most of the direct/relational mappings except many-to-many and direct
     * collection/map mappings, which must be down in postInit method.
     */
    protected void initTableSchema(ClassDescriptor descriptor) {
        TableDefinition tableDefinition = null;
        if (descriptor.hasTablePerClassPolicy() && descriptor.isAbstract()) {
            return;
        }

        //create a table definition for each mapped database table
        for (DatabaseTable table : descriptor.getTables()) {
            tableDefinition = getTableDefFromDBTable(table);
        }

        //build each field definition and figure out which table it goes
        for (DatabaseField dbField : descriptor.getFields()) {
            if (dbField.isCreatable()) {
                boolean isPKField = false;

                //first check if the field is a pk field in the default table.
                isPKField = descriptor.getPrimaryKeyFields().contains(dbField);

                //then check if the field is a pk field in the secondary table(s), this is only applied to the multiple tables case.
                Map<DatabaseField, DatabaseField> secondaryKeyMap = descriptor.getAdditionalTablePrimaryKeyFields().get(dbField.getTable());

                if (secondaryKeyMap != null) {
                    isPKField = isPKField || secondaryKeyMap.containsValue(dbField);
                }

                // Now check if it is a tenant discriminator column primary key field.
                isPKField = isPKField || dbField.isPrimaryKey();

                //build or retrieve the field definition.
                FieldDefinition fieldDef = getFieldDefFromDBField(dbField);
                if (isPKField) {
                    fieldDef.setIsPrimaryKey(true);
                    // Check if the generation strategy is IDENTITY
                    String sequenceName = descriptor.getSequenceNumberName();
                    DatabaseLogin login = this.project.getLogin();
                    Sequence seq = login.getSequence(sequenceName);
                    if(seq instanceof DefaultSequence) {
                        seq = login.getDefaultSequence();
                    }
                    //The native sequence whose value should be acquired after insert is identity sequence
                    boolean isIdentity = seq instanceof NativeSequence && seq.shouldAcquireValueAfterInsert();
                    fieldDef.setIsIdentity(isIdentity);
                }

                //find the table the field belongs to, and add it to the table, only if not already added.
                tableDefinition = this.tableMap.get(dbField.getTableName());

                if ((tableDefinition != null) && !tableDefinition.getFields().contains(fieldDef)) {
                    tableDefinition.addField(fieldDef);
                }
            }
        }
    }

    /**
     * Build additional table/field definitions for the descriptor, like relation table
     * and direct-collection, direct-map table, as well as reset LOB type for serialized
     * object mapping and type conversion mapping for LOB usage
     */
    protected void postInitTableSchema(ClassDescriptor descriptor) {
        for (DatabaseMapping mapping : descriptor.getMappings()) {
            if (descriptor.isChildDescriptor() && descriptor.getInheritancePolicy().getParentDescriptor().getMappingForAttributeName(mapping.getAttributeName()) != null) {
                // If we are an inheritance subclass, do nothing. That is, don't
                // generate mappings that will be generated by our parent,
                // otherwise the fields for that mapping will be generated n
                // times for the same table.
                continue;
            } else if (mapping.isManyToManyMapping()) {
                buildRelationTableDefinition((ManyToManyMapping)mapping, ((ManyToManyMapping)mapping).getRelationTableMechanism(), ((ManyToManyMapping)mapping).getListOrderField(), mapping.getContainerPolicy());
            } else if (mapping.isDirectCollectionMapping()) {
                buildDirectCollectionTableDefinition((DirectCollectionMapping) mapping, descriptor);
            } else if (mapping.isDirectToFieldMapping()) {
                Converter converter = ((DirectToFieldMapping)mapping).getConverter();
                if (converter != null) {
                    if (converter instanceof TypeConversionConverter) {
                        resetFieldTypeForLOB((DirectToFieldMapping)mapping);
                    }

                    if (converter instanceof SerializedObjectConverter) {
                        //serialized object mapping field should be BLOB/IMAGE
                        getFieldDefFromDBField(mapping.getField()).setType(((SerializedObjectConverter)converter).getSerializer().getType());
                    }
                }
            } else if (mapping.isAggregateCollectionMapping()) {
                //need to figure out the target foreign key field and add it into the aggregate target table
                createAggregateTargetTable((AggregateCollectionMapping) mapping);
            } else if (mapping.isForeignReferenceMapping()) {
                if (mapping.isOneToOneMapping()) {
                    RelationTableMechanism relationTableMechanism = ((OneToOneMapping)mapping).getRelationTableMechanism();
                    if(relationTableMechanism == null) {
                        addForeignKeyFieldToSourceTargetTable((OneToOneMapping) mapping);
                    } else {
                        buildRelationTableDefinition((OneToOneMapping)mapping, relationTableMechanism, null, null);
                    }
                } else if (mapping.isOneToManyMapping()) {
                    addForeignKeyFieldToSourceTargetTable((OneToManyMapping) mapping);
                    TableDefinition targTblDef = getTableDefFromDBTable(mapping.getReferenceDescriptor().getDefaultTable());
                    addFieldsForMappedKeyMapContainerPolicy(mapping.getContainerPolicy(), targTblDef);
                    allowNullForMapKeyWrittenAfterInsert(mapping.getContainerPolicy());
                }
            } else if (mapping.isTransformationMapping()) {
                resetTransformedFieldType((TransformationMapping) mapping);
            } else if (mapping.isAggregateObjectMapping()){
                postInitTableSchema(mapping.getReferenceDescriptor());
            }
        }

        processAdditionalTablePkFields(descriptor);
    }


    /**
     * The ContainerPolicy may contain some additional fields that should be added to the table
     *
     * @see MappedKeyMapContainerPolicy
     */
    protected void addFieldsForMappedKeyMapContainerPolicy(ContainerPolicy cp, TableDefinition table){
        if (cp.isMappedKeyMapPolicy()){
            List<DatabaseField> keyFields = cp.getIdentityFieldsForMapKey();
            Iterator<DatabaseField> i = keyFields.iterator();
            while (i.hasNext()){
                DatabaseField foreignKey = i.next();
                FieldDefinition fieldDef = getFieldDefFromDBField(foreignKey);
                if (!table.getFields().contains(fieldDef)) {
                    table.addField(fieldDef);
                }
            }
            Map<DatabaseField, DatabaseField> foreignKeys = ((MappedKeyMapContainerPolicy)cp).getForeignKeyFieldsForMapKey();
            if (foreignKeys != null){
                addForeignMappingFkConstraint(foreignKeys, false);
            }
        }
    }

    /**
     * Let the key column of a Map mapped by a one to many hold null, whatever the mapping says.
     *
     * <p>
     * Such a key lives in the target's own table. There is nothing writing that table that knows about 
     * it:
     * 
     * The target's row is inserted by the target's descriptor, which has no mapping for the key,
     * and the key is filled in afterwards by the update
     * {@link org.eclipse.persistence.mappings.OneToManyMapping#updateTargetRowPostInsertSource}
     * issues. A column filled in after the insert cannot be NOT NULL. The insert comes first and
     * would fail. So, {@code @MapKeyColumn(nullable = false)} cannot be honoured here and is
     * dropped rather than generating a schema the provider itself cannot write to. Other
     * implementations seem to make the same choice.
     *
     * <p>
     * Only the null constraint is relaxed. A unique constraint is left in place, and remains
     * satisfiable: the databases that enforce it treat nulls as distinct.
     *
     * <p>
     * The key columns of the other two kinds of map - a relation table and a collection table -
     * are written by the insert that creates the row, so they keep whatever the mapping asks for.
     */
    protected void allowNullForMapKeyWrittenAfterInsert(ContainerPolicy containerPolicy) {
        if (!containerPolicy.isMappedKeyMapPolicy()) {
            return;
        }

        List<DatabaseField> mapKeyFields = containerPolicy.getIdentityFieldsForMapKey();

        if (mapKeyFields == null) {
            return;
        }

        for (DatabaseField mapKeyField : mapKeyFields) {
            getFieldDefFromDBField(mapKeyField).setShouldAllowNull(true);
        }
    }

    /**
     * Build relation table definitions for all many-to-many relationships in a EclipseLink descriptor.
     */
    protected void buildRelationTableDefinition(ForeignReferenceMapping mapping, RelationTableMechanism relationTableMechanism, DatabaseField listOrderField, ContainerPolicy cp) {
        //first create relation table
        TableDefinition table = getTableDefFromDBTable(relationTableMechanism.getRelationTable());

        //add source foreign key fields into the relation table
        List<DatabaseField> srcFkFields = relationTableMechanism.getSourceRelationKeyFields();
        List<DatabaseField> srcKeyFields = relationTableMechanism.getSourceKeyFields();

        buildRelationTableFields(mapping, table, srcFkFields, srcKeyFields);

        //add target foreign key fields into the relation table
        List<DatabaseField> targFkFields = relationTableMechanism.getTargetRelationKeyFields();
        List<DatabaseField> targKeyFields = relationTableMechanism.getTargetKeyFields();

        buildRelationTableFields(mapping, table, targFkFields, targKeyFields);

        if (cp != null){
            addFieldsForMappedKeyMapContainerPolicy(cp, table);
            useMapKeyAsRelationTablePrimaryKey(relationTableMechanism.getRelationTable(), targFkFields, cp, table);
        }

        if (listOrderField != null) {
            FieldDefinition fieldDef = getFieldDefFromDBField(listOrderField);
            if (!table.getFields().contains(fieldDef)) {
                table.addField(fieldDef);
            }
        }
    }

    /**
     * Make the map key, rather than the target foreign key, the part of a relation table's primary
     * key that tells one entry from another.
     * <p>
     * A relation table for a collection is keyed by the source and target foreign keys together,
     * because what it records is that the two are related and the pair occurs at most once. A
     * {@link java.util.Map} is not like that: it holds one entry per key, and the key is what may
     * not repeat. A {@code Map<Course, Semester>} keyed by a map key join column is free to relate
     * one student to the same semester several times over - once per course - and keying the table
     * by the target would refuse the second of them with a duplicate key.
     * <p>
     * So the target foreign key gives up its place in the primary key to the map key, which is the
     * same choice the reference implementation makes. The target keeps its foreign key constraint;
     * only its part in the primary key changes.
     * <p>
     * A map key that is an attribute of the target entity - {@code @MapKey(name = "...")} rather
     * than a map key column - has no column in the relation table to key it by, and there the
     * target foreign key remains the right choice. Such a key is recognised by its field belonging
     * to a table other than the relation table.
     *
     * @param relationTable the relation table being built
     * @param targetFkFields the foreign key to the target of the mapping
     * @param cp the container policy of the mapping, which holds the map key when there is one
     * @param table the definition of {@code relationTable}
     */
    protected void useMapKeyAsRelationTablePrimaryKey(DatabaseTable relationTable, List<DatabaseField> targetFkFields, ContainerPolicy cp, TableDefinition table) {
        if (!cp.isMappedKeyMapPolicy()) {
            return;
        }

        List<DatabaseField> mapKeyFields = cp.getIdentityFieldsForMapKey();

        if ((mapKeyFields == null) || mapKeyFields.isEmpty()) {
            return;
        }

        for (DatabaseField mapKeyField : mapKeyFields) {
            if (!relationTable.equals(mapKeyField.getTable())) {
                return;
            }
        }

        for (DatabaseField targetFkField : targetFkFields) {
            getFieldDefFromDBField(targetFkField).setIsPrimaryKey(false);
        }

        for (DatabaseField mapKeyField : mapKeyFields) {
            FieldDefinition mapKeyFieldDef = getFieldDefFromDBField(mapKeyField);
            mapKeyFieldDef.setIsPrimaryKey(true);
            // A map key is never absent, and a primary key column cannot be null in any case
            mapKeyFieldDef.setShouldAllowNull(false);
        }
    }

    /**
     * Build field definitions and foreign key constraints for all many-to-many relation table.
     */
    protected void buildRelationTableFields(ForeignReferenceMapping mapping, TableDefinition table, List<DatabaseField> fkFields, List<DatabaseField> targetFields) {
        assert !fkFields.isEmpty() && fkFields.size() == targetFields.size();

        DatabaseField fkField = null;
        DatabaseField targetField = null;
        List<String> fkFieldNames = new ArrayList<>();
        List<String> targetFieldNames = new ArrayList<>();

        for (int index = 0; index < fkFields.size(); index++) {
            fkField = fkFields.get(index);
            targetField = targetFields.get(index);
            fkFieldNames.add(fkField.getNameDelimited(databasePlatform));
            targetFieldNames.add(targetField.getNameDelimited(databasePlatform));

            fkField = resolveDatabaseField(fkField, targetField);
            setFieldToRelationTable(fkField, table);
        }

        // add a foreign key constraint from fk field to target field
        DatabaseTable targetTable = targetField.getTable();
        TableDefinition targetTblDef = getTableDefFromDBTable(targetTable);

        if (mapping.getDescriptor().hasTablePerClassPolicy()) {
            return;
        }
        if (mapping.getReferenceDescriptor().hasTablePerClassPolicy()
                && mapping.getReferenceDescriptor().getTablePerClassPolicy().hasChild()) {
            return;
        }
        addForeignKeyConstraint(table, targetTblDef, fkFieldNames, targetFieldNames, mapping.isCascadeOnDeleteSetOnDatabase());
    }

    /**
     * Build direct collection table definitions in a EclipseLink descriptor
     */
    protected void buildDirectCollectionTableDefinition(DirectCollectionMapping mapping, ClassDescriptor descriptor) {
        //first create direct collection table
        TableDefinition table = getTableDefFromDBTable(mapping.getReferenceTable());

        DatabaseField dbField = null;
        DatabaseField targetField = null;
        List<String> fkFieldNames = new ArrayList<>();
        List<String> targetFieldNames = new ArrayList<>();
        List<DatabaseField> fkFields = mapping.getReferenceKeyFields();
        List<DatabaseField> targetFields = mapping.getSourceKeyFields();
        for (int index = 0; index < fkFields.size(); index++) {
            DatabaseField fkField = fkFields.get(index);
            targetField = targetFields.get(index);
            fkFieldNames.add(fkField.getNameDelimited(databasePlatform));
            targetFieldNames.add(targetField.getNameDelimited(databasePlatform));

            fkField = resolveDatabaseField(fkField, targetField);
            FieldDefinition fieldDef = getFieldDefFromDBField(fkField);
            // Avoid adding fields twice for table per class.
            if (!table.getFields().contains(fieldDef)) {
                table.addField(fieldDef);
            }
        }

        // add a foreign key constraint from fk field to target field
        DatabaseTable targetTable = targetField.getTable();
        TableDefinition targetTblDef = getTableDefFromDBTable(targetTable);

        //add the direct collection field to the table.
        FieldDefinition fieldDef = getFieldDefFromDBField(mapping.getDirectField());
        if (!table.getFields().contains(fieldDef)) {
            table.addField(fieldDef);
        }

        //if the mapping is direct-map field, add the direct key field to the table as well.
        // TODO: avoid generating DDL for map key mappings for the time being.
        // Bug: 270814
        if (mapping.isDirectMapMapping() && ! mapping.getContainerPolicy().isMappedKeyMapPolicy() ) {
            dbField = ((DirectMapMapping) mapping).getDirectKeyField();
            fieldDef = getFieldDefFromDBField(dbField);
            if (!table.getFields().contains(fieldDef)) {
                table.addField(fieldDef);
            }
        } else {
            addFieldsForMappedKeyMapContainerPolicy(mapping.getContainerPolicy(), table);

            if (mapping.getListOrderField() != null) {
                fieldDef = getFieldDefFromDBField(mapping.getListOrderField());
                if (!table.getFields().contains(fieldDef)) {
                    table.addField(fieldDef);
                }
            }
        }
        if (mapping.getDescriptor().hasTablePerClassPolicy()) {
            return;
        }
        addForeignKeyConstraint(table, targetTblDef, fkFieldNames, targetFieldNames, mapping.isCascadeOnDeleteSetOnDatabase());
    }

    /**
     * Reset field type to use BLOB/CLOB with type conversion mapping fix for 4k oracle thin driver bug.
     */
    protected void resetFieldTypeForLOB(DirectToFieldMapping mapping) {
        if (mapping.getFieldClassification().getName().equals("java.sql.Blob")) {
            //allow the platform to figure out what database field type gonna be used.
            //For example, Oracle9 will generate BLOB type, SQL Server generates IMAGE.
            getFieldDefFromDBField(mapping.getField()).setType(Byte[].class);
        } else if (mapping.getFieldClassification().getName().equals("java.sql.Clob")) {
            //allow the platform to figure out what database field type gonna be used.
            //For example, Oracle9 will generate CLOB type. SQL Server generates TEXT.
            getFieldDefFromDBField(mapping.getField()).setType(Character[].class);
        }
    }

    /**
     * Reset the transformation mapping field types
     */
    protected void resetTransformedFieldType(TransformationMapping mapping) {
        Iterator<FieldTransformation> transIter = mapping.getFieldTransformations().iterator();
        while (transIter.hasNext()) {
            FieldTransformation transformation = transIter.next();

            if (transformation instanceof MethodBasedFieldTransformation methodTransformation) {
                try {
                    Class<?> returnType = Helper.getDeclaredMethod(mapping.getDescriptor().getJavaClass(), methodTransformation.getMethodName(), null).getReturnType();
                    getFieldDefFromDBField(methodTransformation.getField()).setType(returnType);
                } catch (NoSuchMethodException ex) {
                    // For some reason, the method type could not be retrieved,
                    // use the default java.lang.String type
                }
            } else {
                // Must be a TransformerBasedFieldTransformation
                TransformerBasedFieldTransformation classTransformation = (TransformerBasedFieldTransformation) transformation;
                String methodName = "buildFieldValue";
                Class<?>[] params = new Class<?>[] {Object.class, String.class, Session.class};

                try {
                    Class<?> returnType = Helper.getDeclaredMethod(classTransformation.getTransformerClass(), methodName, params).getReturnType();

                    if (returnType.equals(Object.class)) {
                        // User needs to be more specific with their class
                        // transformer return type if they are using DDL. Throw
                        // an exception.
                        throw ValidationException.missingFieldTypeForDDLGenerationOfClassTransformation(mapping.getDescriptor(), mapping.getAttributeName(), methodName);
                    }

                    getFieldDefFromDBField(classTransformation.getField()).setType(returnType);
                } catch (NoSuchMethodException ex) {
                    // For some reason, the method type could not be retrieved.
                    // Did the interface method change? Throw an exception.
                    throw ValidationException.missingTransformerMethodForDDLGenerationOfClassTransformation(mapping.getDescriptor(), mapping.getAttributeName(), methodName);
                }
            }
        }
    }

    /**
     * Add the foreign key to the aggregate collection mapping target table.
     * Also add listOrderField if specified.
     */
    protected void createAggregateTargetTable(AggregateCollectionMapping mapping) {
        TableDefinition targetTable = getTableDefFromDBTable(mapping.getReferenceDescriptor().getDefaultTable());
        addFieldsForMappedKeyMapContainerPolicy(mapping.getContainerPolicy(), targetTable);

        Iterator<DatabaseField> aggregateFieldIterator = mapping.getReferenceDescriptor().getFields().iterator();
        while (aggregateFieldIterator.hasNext()) {
            DatabaseField dbField = aggregateFieldIterator.next();
            //add the target definition to the table definition
            FieldDefinition fieldDef = getFieldDefFromDBField(dbField);
            if (!targetTable.getFields().contains(fieldDef)) {
                targetTable.addField(fieldDef);
            }
        }

        //unlike normal one-to-many mapping, aggregate collection mapping does not have 1:1 back reference
        //mapping, so the target foreign key fields are not stored in the target descriptor.
        List<String> fkFieldNames = new ArrayList<>();
        List<String> targetFieldNames = new ArrayList<>();
        List<DatabaseField> fkFields = mapping.getTargetForeignKeyFields();
        List<DatabaseField> targetFields = mapping.getSourceKeyFields();
        DatabaseField targetField = null;
        for (int index = 0; index < fkFields.size(); index++) {
            DatabaseField fkField = fkFields.get(index);
            targetField = targetFields.get(index);
            fkFieldNames.add(fkField.getNameDelimited(databasePlatform));
            targetFieldNames.add(targetField.getNameDelimited(databasePlatform));

            fkField = resolveDatabaseField(fkField, targetField);
            FieldDefinition fieldDef = getFieldDefFromDBField(fkField);
            if (!targetTable.getFields().contains(fieldDef)) {
                targetTable.addField(fieldDef);
            }
        }

        // add a foreign key constraint from fk field to target field
        DatabaseTable sourceDatabaseTable = targetField.getTable();
        TableDefinition sourceTable = getTableDefFromDBTable(sourceDatabaseTable);

        if (mapping.getListOrderField() != null) {
            FieldDefinition fieldDef = getFieldDefFromDBField(mapping.getListOrderField());
            TableDefinition table = getTableDefFromDBTable(mapping.getListOrderField().getTable());
            if (!table.getFields().contains(fieldDef)) {
                table.addField(fieldDef);
            }
        }
        if (mapping.getDescriptor().hasTablePerClassPolicy()) {
            return;
        }
        addForeignKeyConstraint(targetTable, sourceTable, fkFieldNames, targetFieldNames, mapping.isCascadeOnDeleteSetOnDatabase());
    }

    protected void addForeignKeyFieldToSourceTargetTable(OneToOneMapping mapping) {
        if (!mapping.isForeignKeyRelationship()
                || (mapping.getReferenceDescriptor().hasTablePerClassPolicy()
                        && mapping.getReferenceDescriptor().getTablePerClassPolicy().hasChild())) {
            return;
        }
        boolean cascadeDelete = false;
        // Find mappedBy target mapping to check constraint cascade.
        for (DatabaseField foreignKey : mapping.getSourceToTargetKeyFields().values()) {
            DatabaseMapping mappedBy = mapping.getReferenceDescriptor().getObjectBuilder().getMappingForField(foreignKey);
            if (mappedBy != null && mappedBy.isOneToOneMapping()) {
                cascadeDelete = ((OneToOneMapping)mappedBy).isCascadeOnDeleteSetOnDatabase();
            } else {
                List<DatabaseMapping> readOnlyMappings = mapping.getReferenceDescriptor().getObjectBuilder().getReadOnlyMappingsForField(foreignKey);
                if (readOnlyMappings != null) {
                    for (DatabaseMapping mappedByPK : readOnlyMappings) {
                        if (mappedByPK.isOneToOneMapping()) {
                            cascadeDelete = ((OneToOneMapping)mappedByPK).isCascadeOnDeleteSetOnDatabase();
                            if (cascadeDelete) {
                                break;
                            }
                        }
                    }
                }
            }
            if (cascadeDelete) {
                break;
            }
        }

        // If the mapping is optional and uses primary key join columns, don't
        // generate foreign key constraints which would require the target to
        // always be set.
        if (! mapping.isOptional() || ! mapping.isOneToOnePrimaryKeyRelationship()) {
            addForeignMappingFkConstraint(mapping.getSourceToTargetKeyFields(), cascadeDelete);
        }
    }

    protected void addForeignKeyFieldToSourceTargetTable(OneToManyMapping mapping) {
        if (mapping.getDescriptor().hasTablePerClassPolicy()) {
            return;
        }
        if (mapping instanceof UnidirectionalOneToManyMapping unidirectional && unidirectional.getForeignKeyConstraint() != null) {
            addJoinColumnsFkConstraint(mapping.getTargetForeignKeyFields(), mapping.getSourceKeyFields(),
                    mapping.isCascadeOnDeleteSetOnDatabase(), unidirectional.getForeignKeyConstraint());
        } else {
            addForeignMappingFkConstraint(mapping.getTargetForeignKeysToSourceKeys(), mapping.isCascadeOnDeleteSetOnDatabase());
        }
        if (mapping.getListOrderField() != null) {
            FieldDefinition fieldDef = getFieldDefFromDBField(mapping.getListOrderField());
            TableDefinition table = getTableDefFromDBTable(mapping.getListOrderField().getTable());
            if (!table.getFields().contains(fieldDef)) {
                table.addField(fieldDef);
            }
        }
    }

    protected void addForeignMappingFkConstraint(final Map<DatabaseField, DatabaseField> srcFields, boolean cascadeOnDelete) {
        // srcFields map from the foreign key field to the target key field

        if(srcFields.isEmpty()) {
            return;
        }

        List<DatabaseField> fkFields = new ArrayList<>();
        List<DatabaseField> targetFields = new ArrayList<>();

        for (Map.Entry<DatabaseField, DatabaseField> field : srcFields.entrySet()) {
            fkFields.add(field.getKey());
            targetFields.add(field.getValue());
        }
        addJoinColumnsFkConstraint(fkFields, targetFields, cascadeOnDelete);
    }

    /**
     * Build a table definition object from a database table object
     */
    protected TableDefinition getTableDefFromDBTable(DatabaseTable databaseTable) {
        TableDefinition tableDefinition = this.tableMap.get(databaseTable.getName());

        if (tableDefinition == null) {
            //table not built yet, simply built it
            tableDefinition = new TableDefinition();
            tableDefinition.setTable(databaseTable);
            tableDefinition.setName(databaseTable.getNameDelimited(databasePlatform));
            // Delimit the qualifier as runtime SQL does, so DDL targets the same schema as queries.
            tableDefinition.setQualifier(databaseTable.getTableQualifierDelimited(databasePlatform));
            if (databaseTable.hasUniqueConstraints()) {
                addUniqueKeyConstraints(tableDefinition, databaseTable.getUniqueConstraints());
            }
            if (databaseTable.hasIndexes()) {
                tableDefinition.getIndexes().addAll(databaseTable.getIndexes());
            }
            if (databaseTable.getCreationType() != null && !databaseTable.getCreationType().isBlank()) {
                tableDefinition.setCreationPrefix("CREATE " + databaseTable.getCreationType().strip() + " TABLE ");
            }
            if (databaseTable.getCreationSuffix() !=null){
                tableDefinition.setCreationSuffix(databaseTable.getCreationSuffix());
            }

            if (databaseTable.getComment() !=null){
                tableDefinition.setComment(databaseTable.getComment());
            }

            // The descriptor outlives this generator, so a generated name goes on a copy.
            if (databaseTable.hasCheckConstraints()) {
                for (CheckConstraint constraint : databaseTable.getCheckConstraints().values()) {
                    tableDefinition.addCheckConstraint((CheckConstraint) constraint.clone());
                }
            }

            // Add the foreign key constraints that were set on the table.
            if (databaseTable.hasForeignKeyConstraints()) {
                addForeignKeyDeclarations(tableDefinition, databaseTable);
            }

            tableMap.put(databaseTable.getName(), tableDefinition);
        } else if (databaseTable != tableDefinition.getTable() && databaseTable.hasForeignKeyConstraints()) {
            addFurtherForeignKeyDeclarations(tableDefinition, databaseTable);
        }

        return tableDefinition;
    }

    /**
     * Resolve the foreign key database field metadata in relation table or direct collection/map table.
     * Those metadata includes type, and maybe dbtype/size/subsize if DatabaseField carries those info.
     */
    protected DatabaseField resolveDatabaseField(DatabaseField childField, DatabaseField parentField) {
        //set through the type from the source table key field to the relation or direct collection table key field.
        DatabaseField resolvedDatabaseField = new DatabaseField();
        // find original field in the parent table, which contains actual type definitions
        // if 'resolvedParentField' is null, there is no corresponding field definition (typo?)
        DatabaseField resolvedParentField = databaseFields.get(parentField);

        resolvedDatabaseField.setName(childField.getName());
        //Table should be set, otherwise other same name field will be used wrongly because equals() is true.
        //Fix for GF#1392 the same name column for the entity and many-to-many table cause wrong pk constraint.
        resolvedDatabaseField.setTable(childField.getTable());

        // type definitions from parent field definition
        if(resolvedParentField != null) {
            resolvedDatabaseField.setType(resolvedParentField.getType());
            resolvedDatabaseField.setScale(resolvedParentField.getScale());
            resolvedDatabaseField.setLength(resolvedParentField.getLength());
            resolvedDatabaseField.setPrecision(resolvedParentField.getPrecision());
        }

        // these are defined in childField definition(see @JoinColumn)
        resolvedDatabaseField.setUnique(childField.isUnique());
        resolvedDatabaseField.setNullable(childField.isNullable());
        resolvedDatabaseField.setUpdatable(childField.isUpdatable());
        resolvedDatabaseField.setInsertable(childField.isInsertable());
        resolvedDatabaseField.setUseDelimiters(childField.shouldUseDelimiters());
        resolvedDatabaseField.useUpperCaseForComparisons(childField.getUseUpperCaseForComparisons());
        resolvedDatabaseField.setNameForComparisons(childField.getNameForComparisons());

        resolvedDatabaseField.setCheckConstraints(childField.getCheckConstraints());
        resolvedDatabaseField.setComment(childField.getComment());
        resolvedDatabaseField.setOptionalSuffix(childField.getOptionalSuffix());

        String columnDef = childField.getColumnDefinition();
        if(columnDef == null || columnDef.trim().isEmpty()) {
            // if childField has no column definition, follow the definition of the parent field
            if(resolvedParentField != null) {
                resolvedDatabaseField.setColumnDefinition(resolvedParentField.getColumnDefinition());
            }
        } else {
            resolvedDatabaseField.setColumnDefinition(columnDef);
        }

        return resolvedDatabaseField;
    }

    /**
     * Build a field definition object from a database field.
     */
    protected FieldDefinition getFieldDefFromDBField(DatabaseField dbField) {
        FieldDefinition fieldDef = this.fieldMap.get(dbField);

        if (fieldDef == null) {
            //not built yet, build one
            fieldDef = new FieldDefinition();
            fieldDef.setName(dbField.getNameDelimited(databasePlatform));
            //added for extending tables where the field needs to be looked up
            fieldDef.setDatabaseField(dbField);

            if (dbField.getColumnDefinition() != null && !dbField.getColumnDefinition().isEmpty()) {
                // This column definition would include the complete definition of the
                // column like type, size,  "NULL/NOT NULL" clause, unique key clause
                fieldDef.setTypeDefinition(dbField.getColumnDefinition());
            } else {
                Class<?> fieldType = dbField.getType();
                FieldDefinition.DatabaseType fieldTypeDef = (fieldType == null) ? null : databasePlatform.getDatabaseType(fieldType);

                // Check if the user field is a String and only then allow the length specified
                // in the @Column annotation to be set on the field.
                if (fieldType != null) {
                    // If a length has been specified, set it, otherwise let the
                    // field def from individual platforms handle it.
                    if (dbField.getLength() > 0) {
                        fieldDef.setSize(dbField.getLength());
                    } else if (dbField.getPrecision() > 0) {
                        fieldDef.setSize(dbField.getPrecision());
                        fieldDef.setSubSize(dbField.getScale());
                    // @Column(secondPrecision = <precision>), default value is -1 (not set)
                    // Support of this feature must be explicitly turned on in specific DDLPlatform
                    } else if (dbField.getSecondPrecision() >= 0 && databasePlatform.supportsFractionalTime()) {
                        fieldDef.setSize(dbField.getSecondPrecision());
                    }
                }

                if ((fieldType == null) || (!fieldType.isPrimitive() && (fieldTypeDef  == null))) {
                    //TODO: log a warning for inaccessible type or not convertable type.
                    AbstractSessionLog.getLog().log(SessionLog.CONFIG, SessionLog.METADATA, "field_type_set_to_java_lang_string", dbField.getQualifiedName(), fieldType);

                    //set the default type (lang.String) to all un-resolved java type, like null, Number, util.Date, NChar/NType, Calendar
                    //sql.Blob/Clob, Object, or unknown type). Please refer to bug 4352820.
                    fieldDef.setType(CoreClassConstants.STRING);
                } else {
                    //need to convert the primitive type if applied.
                    fieldDef.setType(ConversionManager.getObjectClass(fieldType));
                }

                fieldDef.setShouldAllowNull(dbField.isNullable());
                fieldDef.setUnique(dbField.isUnique());
                if (!isEmpty(dbField.getOptionalSuffix())) {
                    fieldDef.setAdditional(dbField.getOptionalSuffix());
                }
            }
            if (!isEmpty(dbField.getComment())) {
                fieldDef.setComment(dbField.getComment());
            }
            this.fieldMap.put(dbField, fieldDef);
            this.databaseFields.put(dbField, dbField);
        }

        // Several mappings can share the column, and each of them can declare constraints.
        for (CheckConstraint constraint : dbField.getCheckConstraints()) {
            if (fieldDef.getCheckConstraints().stream().noneMatch(constraint::hasSameDeclaration)) {
                fieldDef.addCheckConstraint((CheckConstraint) constraint.clone());
            }
        }

        return fieldDef;
    }

    /**
     * Build and add a field definition object to relation table
     */
    protected void setFieldToRelationTable(DatabaseField dbField, TableDefinition table) {
        FieldDefinition fieldDef = getFieldDefFromDBField(dbField);

        if (!table.getFields().contains(fieldDef)) {
            //only add the field once, to avoid add twice if m:m is bi-directional.
            table.addField(getFieldDefFromDBField(dbField));
            fieldDef.setIsPrimaryKey(true); // make this a PK as we will be creating constrains later
        }
    }

    protected void processAdditionalTablePkFields(ClassDescriptor descriptor) {
        // only if there are additional tables
        if (!descriptor.hasMultipleTables()) {
            return;
        }

        DatabaseTable databaseTable = null;
        Iterator<DatabaseTable> dbTblIter = descriptor.getTables().iterator();
        while (dbTblIter.hasNext()) {
            databaseTable = dbTblIter.next();
            Map<DatabaseField, DatabaseField> srcFields = descriptor.getAdditionalTablePrimaryKeyFields().get(databaseTable);
            if ((null != srcFields) && !srcFields.isEmpty()) {
                // srcFields is from the secondary field to the primary key field
                // Let's make fk constraint from the secondary field to the primary key field
                List<DatabaseField> fkFields = new ArrayList<>();
                List<DatabaseField> pkFields = new ArrayList<>();

                for (Map.Entry<DatabaseField, DatabaseField> field : srcFields.entrySet()) {
                    pkFields.add(field.getKey());
                    fkFields.add(field.getValue());
                }
                boolean cascade = descriptor.isCascadeOnDeleteSetOnDatabaseOnSecondaryTables();
                ForeignKeyConstraint declaration = databaseTable.getPrimaryKeyForeignKey();
                if (declaration == null) {
                    addJoinColumnsFkConstraint(fkFields, pkFields, cascade);
                } else {
                    addJoinColumnsFkConstraint(fkFields, pkFields, cascade, declaration);
                }
            }
        }
    }

    protected void addJoinColumnsFkConstraint(List<DatabaseField> fkFields, List<DatabaseField> targetFields, boolean cascadeOnDelete) {
        addJoinColumnsFkConstraint(fkFields, targetFields, cascadeOnDelete, null);
    }

    private void addJoinColumnsFkConstraint(List<DatabaseField> fkFields, List<DatabaseField> targetFields,
            boolean cascadeOnDelete, ForeignKeyConstraint declaration) {
        assert fkFields.size() == targetFields.size();

        if (fkFields.isEmpty()) {
            return;
        }

        DatabaseField fkField = null;
        DatabaseField targetField = null;
        List<String> fkFieldNames = new ArrayList<>();
        List<String> targetFieldNames = new ArrayList<>();

        DatabaseTable sourceTable = fkFields.get(0).getTable();
        TableDefinition sourceTableDef = getTableDefFromDBTable(sourceTable);

        for (int i=0; i < fkFields.size(); i++) {
            fkField = fkFields.get(i);
            targetField = targetFields.get(i);
            fkFieldNames.add(fkField.getNameDelimited(this.databasePlatform));
            targetFieldNames.add(targetField.getNameDelimited(this.databasePlatform));

            FieldDefinition fkFieldDef = fieldMap.get(fkField);
            FieldDefinition targetFieldDef = fieldMap.get(targetField);

            if (targetFieldDef != null) {
                // UnidirectionalOneToOneMapping case
                if (fkFieldDef == null) {
                    fkFieldDef = getFieldDefFromDBField(fkField);
                    if (!sourceTableDef.getFields().contains(fkFieldDef)) {
                        sourceTableDef.addField(fkFieldDef);
                    }
                }

                // Set the fkFieldDef type definition to the that of the target if one is not set.
                if (fkFieldDef.getTypeDefinition() == null || fkFieldDef.getTypeDefinition().trim().isEmpty()) {
                    fkFieldDef.setTypeDefinition(targetFieldDef.getTypeDefinition());
                }

                // Also ensure that the type, size and subsize of the foreign key field is
                // same as that of the original field.
                fkFieldDef.setType(targetFieldDef.getType());
                fkFieldDef.setSize(targetFieldDef.getSize());
                fkFieldDef.setSubSize(targetFieldDef.getSubSize());
            }
        }

        // add a foreign key constraint
        DatabaseTable targetTable = targetField.getTable();
        TableDefinition targetTableDef = getTableDefFromDBTable(targetTable);

        if (declaration == null) {
            addForeignKeyConstraint(sourceTableDef, targetTableDef, fkFieldNames, targetFieldNames, cascadeOnDelete);
        } else {
            addForeignKeyConstraint(sourceTableDef, targetTableDef, fkFieldNames, targetFieldNames, cascadeOnDelete, declaration);
        }
    }

    /**
     * Add a foreign key constraint to the source table.
     */
    protected void addForeignKeyConstraint(TableDefinition sourceTableDef, TableDefinition targetTableDef,
        List<String> fkFields, List<String> targetFields, boolean cascadeOnDelete) {
        addForeignKeyConstraint(sourceTableDef, targetTableDef, fkFields, targetFields, cascadeOnDelete, null);
    }

    private void addForeignKeyConstraint(TableDefinition sourceTableDef, TableDefinition targetTableDef,
            List<String> fkFields, List<String> targetFields, boolean cascadeOnDelete, ForeignKeyConstraint declaration) {
        if (!generateFKConstraints || (declaration != null && declaration.disableForeignKey())) {
            return;
        }
        assert !fkFields.isEmpty() && fkFields.size() == targetFields.size();

        // target keys could be primary keys or candidate(unique) keys of the target table

        List<String> fkFieldNames = fkFields;
        List<String> targetFieldNames = targetFields;

        if (fkFields.size() > 1) {
            // if composite key, we should consider the order of keys.
            // Foreign Key constraint should follow the primary/unique key order of the target table.
            // e.g. if the primary key constraint of the target table is (p2, p1),
            // foreign key constraint should be "(f2, f1) REFERENCES TARGET (p2, p1)".

            // we try to reorder keys using primary keys or unique keys order of the target table,
            // but if we might not resolve it due to incorrect field name, then let it as it is.
            // This will trigger underlying database exception so users can recognize errors.

            boolean resolved = false;
            boolean error = false;

            Map<String, String> targetToFkField = new LinkedHashMap<>();
            for (int index = 0; index < fkFields.size(); index++) {
                String targetField = targetFields.get(index);
                if (targetToFkField.containsKey(targetField)) {
                    //target key column appears more than once
                    error = true;
                    break;
                }
                targetToFkField.put(targetField, fkFields.get(index));
            }

            List<String> orderedFkFields = new ArrayList<>(fkFields.size());
            List<String> orderedTargetFields = new ArrayList<>(targetFields.size());

            if (!error) {
                // if target fields are primary keys
                resolved = true;
                for (String pkField : targetTableDef.getPrimaryKeyFieldNames()) {
                    String fkField = targetToFkField.get(pkField);
                    if (fkField == null) {
                        //primary key column not found
                        resolved = false;
                        break;
                    }
                    orderedFkFields.add(fkField);
                    orderedTargetFields.add(pkField);
                }
            }

            if (!error && !resolved) {
                // if target fields are unique keys
                for (UniqueKeyConstraint uniqueConstraint : targetTableDef.getUniqueKeys()) {
                    orderedFkFields.clear();
                    orderedTargetFields.clear();

                    resolved = true;
                    for (String ukField : uniqueConstraint.getSourceFields()) {
                        String fkField = targetToFkField.get(ukField);
                        if (fkField == null) {
                            //unique key column not found
                            resolved = false;
                            break;
                        }
                        orderedFkFields.add(fkField);
                        orderedTargetFields.add(ukField);
                    }
                    if (resolved) {
                        break;
                    }
                }
            }

            if (resolved) {
                fkFieldNames = orderedFkFields;
                targetFieldNames = orderedTargetFields;
            }
        }

        // For bidirectional relationships both side of mapping will make the same FK constraint twice.
        // TableDefinition.addForeignKeyConstraint() will ignore the same FK constraint.

        ForeignKeyConstraint constraint = sourceTableDef.buildForeignKeyConstraint(fkFieldNames, targetFieldNames,
            targetTableDef, this.databasePlatform);
        constraint.setShouldCascadeOnDelete(cascadeOnDelete);
        if (declaration != null) {
            addDeclaredForeignKeyConstraint(sourceTableDef, constraint, declaration);
        } else {
            inferredForeignKeys.computeIfAbsent(sourceTableDef, key -> new ArrayList<>()).add(constraint);
        }
    }

    private void addDeclaredForeignKeyConstraint(TableDefinition tableDefinition, ForeignKeyConstraint constraint, ForeignKeyConstraint declaration) {
        constraint.setOptions(declaration.getOptions());
        if (!isEmpty(declaration.getForeignKeyDefinition())) {
            constraint.setForeignKeyDefinition(declaration.getForeignKeyDefinition());
        }
        if (isUnnamed(declaration)) {
            addUnnamedForeignKey(tableDefinition, constraint);
        } else {
            constraint.setName(declaration.getName());
            tableDefinition.getForeignKeyMap().putIfAbsent(constraint.getName(), constraint);
        }
    }

    /**
     * Add the foreign keys declared on the join columns of the table. They replace the inferred ones of their columns, or all
     * inferred ones when the columns of a declaration are not known, such as those of one with a definition.
     */
    private void addForeignKeyDeclarations(TableDefinition tableDefinition, DatabaseTable databaseTable) {
        // The inheritance declaration is resolved separately against its join columns.
        ForeignKeyConstraint inheritanceKey = databaseTable.getPrimaryKeyForeignKey();
        List<ForeignKeyConstraint> declarations = databaseTable.getForeignKeyConstraints().values().stream()
                .filter(constraint -> constraint != inheritanceKey).toList();
        Map<String, ForeignKeyConstraint> named = new LinkedHashMap<>();
        for (ForeignKeyConstraint declaration : declarations) {
            if (!isUnnamed(declaration)) {
                named.put(declaration.getName(), declaration);
            } else if (!isWithoutContent(declaration)) {
                // The descriptor outlives this generator, so a generated name goes on a copy.
                addUnnamedForeignKey(tableDefinition, (ForeignKeyConstraint) declaration.clone());
            }
        }
        boolean inferOthers = !declarations.isEmpty()
                && declarations.stream().allMatch(declaration -> isWithoutContent(declaration) || !declaration.getSourceFields().isEmpty());
        if (inferOthers) {
            tableDefinition.setForeignKeyMap(named);
        } else if (inheritanceKey == null || !declarations.isEmpty()) {
            tableDefinition.setUserDefinedForeignKeyConstraints(named);
        }
    }

    /**
     * Add the foreign keys declared for another mapping to the same table, as far as their columns are known.
     */
    private void addFurtherForeignKeyDeclarations(TableDefinition tableDefinition, DatabaseTable databaseTable) {
        Map<DatabaseTable, List<ForeignKeyConstraint>> further = furtherForeignKeys.computeIfAbsent(tableDefinition, key -> new IdentityHashMap<>());
        if (tableDefinition.hasUserDefinedForeignKeyConstraints || further.containsKey(databaseTable)) {
            return;
        }
        ForeignKeyConstraint inheritanceKey = databaseTable.getPrimaryKeyForeignKey();
        List<ForeignKeyConstraint> declarations = databaseTable.getForeignKeyConstraints().values().stream()
                .filter(constraint -> constraint != inheritanceKey && !constraint.getSourceFields().isEmpty()).toList();
        further.put(databaseTable, declarations);
        for (ForeignKeyConstraint declaration : declarations) {
            if (isUnnamed(declaration)) {
                // One column can't refer to the tables of two entities, so that the first one wins, as without a declaration.
                if (!hasUnnamedKeyToOtherTable(tableDefinition, declaration)) {
                    addUnnamedForeignKey(tableDefinition, (ForeignKeyConstraint) declaration.clone());
                }
            } else {
                tableDefinition.getForeignKeyMap().putIfAbsent(declaration.getName(), declaration);
            }
        }
    }

    private boolean hasUnnamedKeyToOtherTable(TableDefinition tableDefinition, ForeignKeyConstraint declaration) {
        Set<String> columns = getUndelimitedFieldPairs(declaration).keySet();
        return unnamedForeignKeys.getOrDefault(tableDefinition, List.of()).stream()
                .anyMatch(existing -> getUndelimitedFieldPairs(existing).keySet().equals(columns)
                        && (isEmpty(existing.getTargetTable()) || !isSameForeignKey(existing, declaration)));
    }

    private void addUnnamedForeignKey(TableDefinition tableDefinition, ForeignKeyConstraint constraint) {
        if (!constraint.disableForeignKey()) {
            unnamedForeignKeys.computeIfAbsent(tableDefinition, key -> new ArrayList<>()).add(constraint);
        }
    }

    /**
     * Add the foreign keys whose name depends on the other ones. A generated name is unique among all tables, as some
     * databases require.
     */
    private void addDeferredForeignKeys() {
        Set<String> reservedNames = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        tableMap.values().forEach(tableDefinition -> {
            reserveForeignKeyNames(tableDefinition, reservedNames);
            // Some platforms shorten both kinds of names to the same one, which matters once a declared name moves a key.
            if (!checkNames.isEmpty()) {
                tableDefinition.getUniqueKeys().forEach(uniqueKey -> reservedNames.add(removeDelimiters(uniqueKey.getName())));
            }
        });
        inferredForeignKeys.forEach((tableDefinition, constraints) -> addInferredForeignKeys(tableDefinition, constraints, reservedNames));
        inferredForeignKeys.keySet().forEach(tableDefinition -> reserveForeignKeyNames(tableDefinition, reservedNames));
        unnamedForeignKeys.forEach((tableDefinition, constraints) -> addUnnamedForeignKeys(tableDefinition, constraints, reservedNames));
        inferredForeignKeys.clear();
        unnamedForeignKeys.clear();
        furtherForeignKeys.clear();
    }

    private void reserveForeignKeyNames(TableDefinition tableDefinition, Set<String> reservedNames) {
        tableDefinition.getForeignKeyMap().keySet().forEach(name -> reservedNames.add(removeDelimiters(name)));
    }

    private void addInferredForeignKeys(TableDefinition tableDefinition, List<ForeignKeyConstraint> constraints, Set<String> reservedNames) {
        Map<String, ForeignKeyConstraint> declared = new LinkedHashMap<>(tableDefinition.getForeignKeyMap());
        List<ForeignKeyConstraint> unnamed = unnamedForeignKeys.getOrDefault(tableDefinition, List.of());
        for (ForeignKeyConstraint constraint : constraints) {
            ForeignKeyConstraint unnamedKey = findSameForeignKey(unnamed, constraint);
            if (unnamedKey != null) {
                if (isEmpty(unnamedKey.getTargetTable())) {
                    unnamedKey.setTargetTable(constraint.getTargetTable());
                }
                complementDeclaration(unnamedKey, constraint);
                continue;
            }
            if (isDeclaredInDescriptor(tableDefinition, constraint)) {
                completeNamedForeignKey(tableDefinition, constraint);
                continue;
            }
            ForeignKeyConstraint namesake = declared.get(constraint.getName());
            if ((namesake != null && !isSameForeignKey(namesake, constraint)) || isCheckName(constraint.getName(), tableDefinition)) {
                // The other side of a bidirectional relationship may have added it under another name already.
                if (findSameForeignKey(tableDefinition.getForeignKeyMap().values(), constraint) != null) {
                    continue;
                }
                constraint.setName(buildUniqueForeignKeyName(tableDefinition, constraint.getSourceFields(), reservedNames));
            }
            tableDefinition.addForeignKeyConstraint(constraint);
        }
    }

    /**
     * Replace the named declaration of the inferred foreign key by one with the identifiers, the column order and the delete
     * action of the inferred one. The declaration itself has only plain names and stays as it is in the descriptor.
     */
    private void completeNamedForeignKey(TableDefinition tableDefinition, ForeignKeyConstraint inferred) {
        for (Map.Entry<String, ForeignKeyConstraint> entry : tableDefinition.getForeignKeyMap().entrySet()) {
            ForeignKeyConstraint declaration = entry.getValue();
            if (declaration.disableForeignKey() || !isEmpty(declaration.getForeignKeyDefinition()) || !isSameForeignKey(declaration, inferred)) {
                continue;
            }
            boolean cascade = declaration.shouldCascadeOnDelete()
                    || (inferred.shouldCascadeOnDelete() && !hasDeleteAction(declaration.getOptions()));
            if (cascade != declaration.shouldCascadeOnDelete() || !declaration.getSourceFields().equals(inferred.getSourceFields())
                    || !declaration.getTargetFields().equals(inferred.getTargetFields())
                    || !declaration.getTargetTable().equals(inferred.getTargetTable())) {
                ForeignKeyConstraint completed = (ForeignKeyConstraint) declaration.clone();
                completed.setSourceFields(inferred.getSourceFields());
                completed.setTargetFields(inferred.getTargetFields());
                completed.setTargetTable(inferred.getTargetTable());
                completed.setShouldCascadeOnDelete(cascade);
                entry.setValue(completed);
            }
        }
    }

    private boolean isDeclaredInDescriptor(TableDefinition tableDefinition, ForeignKeyConstraint constraint) {
        DatabaseTable databaseTable = tableDefinition.getTable();
        return (databaseTable.hasForeignKeyConstraints() && databaseTable.getForeignKeyConstraints().values().stream()
                .anyMatch(declaration -> isSameForeignKey(declaration, constraint)))
                || furtherForeignKeys.getOrDefault(tableDefinition, Map.of()).values().stream().flatMap(List::stream)
                .anyMatch(declaration -> isSameForeignKey(declaration, constraint));
    }

    /**
     * Add the foreign keys declared without name under a generated one. When both sides of a bidirectional relationship
     * declare the same foreign key, it is added once.
     */
    private void addUnnamedForeignKeys(TableDefinition tableDefinition, List<ForeignKeyConstraint> constraints, Set<String> reservedNames) {
        Map<String, ForeignKeyConstraint> foreignKeyMap = tableDefinition.getForeignKeyMap();
        for (ForeignKeyConstraint constraint : constraints) {
            ForeignKeyConstraint existing = findSameForeignKey(foreignKeyMap.values(), constraint);
            if (existing == null) {
                resolveIdentifiers(tableDefinition, constraint);
                constraint.setName(buildUniqueForeignKeyName(tableDefinition, constraint.getSourceFields(), reservedNames));
                foreignKeyMap.put(constraint.getName(), constraint);
            } else if (constraints.contains(existing)) {
                complementDeclaration(existing, constraint);
            }
        }
    }

    /**
     * Give the constraint the configuration of the declaration on the other side of the relationship, as far as it has none.
     */
    private static void complementDeclaration(ForeignKeyConstraint constraint, ForeignKeyConstraint otherSide) {
        if (!isEmpty(constraint.getForeignKeyDefinition())) {
            return;
        }
        if (isEmpty(constraint.getOptions()) && !constraint.shouldCascadeOnDelete()) {
            constraint.setForeignKeyDefinition(otherSide.getForeignKeyDefinition());
            constraint.setOptions(otherSide.getOptions());
        }
        if (otherSide.shouldCascadeOnDelete() && !hasDeleteAction(constraint.getOptions())) {
            constraint.setShouldCascadeOnDelete(true);
        }
    }

    private static boolean hasDeleteAction(String options) {
        return options != null && options.toUpperCase(Locale.ROOT).contains("ON DELETE");
    }

    /**
     * Give the constraint the identifiers of the generated tables. A declaration on a join column has them without delimiters.
     */
    private void resolveIdentifiers(TableDefinition tableDefinition, ForeignKeyConstraint constraint) {
        constraint.setSourceFields(resolveFieldNames(tableDefinition, constraint.getSourceFields()));
        TableDefinition targetTable = tableMap.get(constraint.getTargetTable());
        if (targetTable != null) {
            constraint.setTargetFields(resolveFieldNames(targetTable, constraint.getTargetFields()));
            constraint.setTargetTable(targetTable.getFullName());
        }
    }

    private List<String> resolveFieldNames(TableDefinition tableDefinition, List<String> fieldNames) {
        List<String> resolvedNames = new ArrayList<>(fieldNames.size());
        for (String fieldName : fieldNames) {
            String delimitedName = databasePlatform.getStartDelimiter() + fieldName + databasePlatform.getEndDelimiter();
            boolean delimited = tableDefinition.getField(fieldName) == null && tableDefinition.getField(delimitedName) != null;
            resolvedNames.add(delimited ? delimitedName : fieldName);
        }
        return resolvedNames;
    }

    private ForeignKeyConstraint findSameForeignKey(Collection<ForeignKeyConstraint> constraints, ForeignKeyConstraint constraint) {
        return constraints.stream()
                .filter(existing -> !existing.disableForeignKey() && isSameForeignKey(existing, constraint))
                .findFirst().orElse(null);
    }

    /**
     * Returns whether both are on the same columns and refer to the same table. A declaration in a mapped superclass doesn't know
     * the table of the entity, so that it only has the columns.
     */
    private boolean isSameForeignKey(ForeignKeyConstraint constraint, ForeignKeyConstraint other) {
        Map<String, String> fieldPairs = getUndelimitedFieldPairs(constraint);
        return !fieldPairs.isEmpty() && fieldPairs.equals(getUndelimitedFieldPairs(other))
                && (isEmpty(constraint.getTargetTable()) || isEmpty(other.getTargetTable())
                || getUndelimitedTargetTable(constraint).equals(getUndelimitedTargetTable(other)));
    }

    /**
     * Returns the target field by source field, or an empty map when the constraint doesn't tell them, such as one with only a
     * definition.
     */
    private Map<String, String> getUndelimitedFieldPairs(ForeignKeyConstraint constraint) {
        List<String> sourceFields = constraint.getSourceFields();
        List<String> targetFields = constraint.getTargetFields();
        if (sourceFields.size() != targetFields.size()) {
            return Map.of();
        }
        Map<String, String> fieldPairs = new LinkedHashMap<>();
        for (int i = 0; i < sourceFields.size(); i++) {
            fieldPairs.put(removeDelimiters(sourceFields.get(i)), removeDelimiters(targetFields.get(i)));
        }
        return fieldPairs;
    }

    private String getUndelimitedTargetTable(ForeignKeyConstraint constraint) {
        TableDefinition targetTable = tableMap.get(constraint.getTargetTable());
        return removeDelimiters(targetTable == null ? constraint.getTargetTable() : targetTable.getFullName());
    }

    private String removeDelimiters(String name) {
        return FrameworkHelper.removeDelimiters(databasePlatform, name);
    }

    private static boolean isUnnamed(ForeignKeyConstraint constraint) {
        return isEmpty(constraint.getName());
    }

    /**
     * Returns whether the constraint is a mere declaration that there is a foreign key, such as the one of a join table, whose
     * columns are those of the mapping.
     */
    private static boolean isWithoutContent(ForeignKeyConstraint constraint) {
        return isUnnamed(constraint) && !constraint.disableForeignKey() && constraint.getSourceFields().isEmpty()
                && isEmpty(constraint.getForeignKeyDefinition());
    }

    private static boolean isEmpty(String string) {
        return string == null || string.isEmpty();
    }

    /**
     * Build a constraint name from the first source field, or a numbered one when there is no source field or when the name is
     * reserved already, and reserve it.
     */
    private String buildUniqueForeignKeyName(TableDefinition tableDefinition, List<String> sourceFields, Set<String> reservedNames) {
        int serialNumber = 0;
        String name = buildForeignKeyName(tableDefinition, sourceFields.isEmpty() ? String.valueOf(serialNumber++) : sourceFields.get(0));

        while (isCheckName(name, tableDefinition) || !reservedNames.add(removeDelimiters(name))) {
            name = buildForeignKeyName(tableDefinition, String.valueOf(serialNumber++));
        }

        return name;
    }

    private String buildForeignKeyName(TableDefinition tableDefinition, String suffix) {
        return FrameworkHelper.buildConstraintName(tableDefinition.getName(), suffix, "FK_",
                databasePlatform.getStartDelimiter(), databasePlatform.getEndDelimiter(), databasePlatform.getMaxForeignKeyNameSize());
    }

    /**
     * Add the foreign keys and generate the constraint names that depend on the other names of the schema. The declared names of
     * check constraints come first, so that no generated name is one of them.
     */
    private void nameConstraints() {
        addSequenceTables();
        for (TableDefinition tableDefinition : tablesWithCheckConstraints()) {
            for (CheckConstraint constraint : allCheckConstraints(tableDefinition)) {
                if (!isEmpty(constraint.getName())) {
                    String name = removeDelimiters(FrameworkHelper.useDelimitersOf(databasePlatform, constraint.getName()));
                    checkNames.computeIfAbsent(name, key -> new HashSet<>()).add(tableDefinition.getQualifier());
                }
            }
        }
        renameUniqueKeys();
        addDeferredForeignKeys();
        nameCheckConstraints();
    }

    // Constraints of different schemas can have the same name. A table without qualifier can be in any of them.
    private boolean mayBeInSameSchema(String qualifier, String otherQualifier) {
        if (isEmpty(qualifier) || isEmpty(otherQualifier)) {
            return true;
        }
        // "catalog.schema" and "schema" can be the same schema.
        String name = "." + removeQualifierDelimiters(qualifier);
        String otherName = "." + removeQualifierDelimiters(otherQualifier);
        return name.endsWith(otherName) || otherName.endsWith(name);
    }

    private String removeQualifierDelimiters(String qualifier) {
        String name = qualifier.toUpperCase(Locale.ROOT);
        for (String delimiter : new String[] {databasePlatform.getStartDelimiter(), databasePlatform.getEndDelimiter(), "\""}) {
            if (!delimiter.isEmpty()) {
                name = name.replace(delimiter, "");
            }
        }
        return name;
    }

    // Whether a check constraint that can be in the schema of the table declares the name.
    private boolean isCheckName(String name, TableDefinition tableDefinition) {
        return checkNames.getOrDefault(removeDelimiters(name), Set.of()).stream()
                .anyMatch(qualifier -> mayBeInSameSchema(qualifier, tableDefinition.getQualifier()));
    }

    private List<TableDefinition> tablesWithCheckConstraints() {
        List<TableDefinition> tables = new ArrayList<>(tableMap.values());
        tables.addAll(sequenceTables.values());
        return tables;
    }

    private void renameUniqueKeys() {
        Set<String> reservedNames = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        tableMap.values().forEach(tableDefinition -> tableDefinition.getUniqueKeys()
                .forEach(uniqueKey -> reservedNames.add(removeDelimiters(uniqueKey.getName()))));
        tableMap.values().forEach(tableDefinition -> reserveForeignKeyNames(tableDefinition, reservedNames));
        inferredForeignKeys.values().forEach(constraints -> constraints
                .forEach(constraint -> reservedNames.add(removeDelimiters(constraint.getName()))));
        unnamedUniqueKeys.forEach((uniqueKey, tableDefinition) -> {
            if (isCheckName(uniqueKey.getName(), tableDefinition)) {
                int serialNumber = 0;
                String name;
                do {
                    name = FrameworkHelper.buildConstraintName(tableDefinition.getName(), String.valueOf(serialNumber++), "UNQ_",
                            databasePlatform.getStartDelimiter(), databasePlatform.getEndDelimiter(),
                            databasePlatform.getMaxUniqueKeyNameSize());
                } while (isCheckName(name, tableDefinition) || !reservedNames.add(removeDelimiters(name)));
                uniqueKey.setName(name);
            }
        });
        unnamedUniqueKeys.clear();
    }

    /**
     * Return the named check constraints of the table of a table sequence.
     */
    List<CheckConstraint> getSequenceCheckConstraints(DatabaseTable table) {
        TableDefinition tableDefinition = sequenceTables.get(table.getQualifiedName());
        return tableDefinition == null ? List.of() : tableDefinition.getCheckConstraints();
    }

    /**
     * Add the table of a table sequence that is created, whether or not a descriptor of the project uses it.
     */
    void addSequenceTable(DatabaseTable table) {
        if (table.hasCheckConstraints()) {
            sequenceTables.computeIfAbsent(table.getQualifiedName(), name -> {
                TableDefinition tableDefinition = new TableDefinition();
                tableDefinition.setName(table.getName());
                tableDefinition.setQualifier(table.getTableQualifier());
                table.getCheckConstraints().values()
                        .forEach(constraint -> tableDefinition.addCheckConstraint((CheckConstraint) constraint.clone()));
                return tableDefinition;
            });
        }
    }

    private void addSequenceTables() {
        DatasourcePlatform platform = (DatasourcePlatform) project.getDatasourceLogin().getDatasourcePlatform();
        for (ClassDescriptor descriptor : project.getOrderedDescriptors()) {
            if (descriptor.usesSequenceNumbers()) {
                String name = descriptor.getSequenceNumberName();
                Sequence sequence = name == null ? platform.getDefaultSequence() : platform.getSequence(name);
                if (sequence instanceof DefaultSequence defaultSequence) {
                    sequence = defaultSequence.getDefaultSequence();
                }
                if (sequence instanceof NativeSequence nativeSequence && nativeSequence.hasDelegateSequence()) {
                    sequence = nativeSequence.getDelegateSequence();
                }
                if (sequence instanceof TableSequence tableSequence) {
                    addSequenceTable(tableSequence.getTable());
                }
            }
        }
    }

    /**
     * Name the check constraints declared without name. Some databases require names that are unique among all tables, so a
     * constraint that several tables get from one declaration, such as a column of a mapped superclass, has a generated name in
     * each of them. The names then do not depend on the order of the tables or on tables that are added later.
     */
    private void nameCheckConstraints() {
        Set<String> reservedNames = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        Map<String, Map<CheckConstraint, String>> declared = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (TableDefinition tableDefinition : tablesWithCheckConstraints()) {
            reserveForeignKeyNames(tableDefinition, reservedNames);
            tableDefinition.getUniqueKeys().forEach(uniqueKey -> reservedNames.add(removeDelimiters(uniqueKey.getName())));
            for (CheckConstraint constraint : allCheckConstraints(tableDefinition)) {
                if (!isEmpty(constraint.getName())) {
                    constraint.setName(FrameworkHelper.useDelimitersOf(databasePlatform, constraint.getName()));
                    declared.computeIfAbsent(removeDelimiters(constraint.getName()), name -> new IdentityHashMap<>())
                            .put(constraint, tableDefinition.getQualifier());
                }
            }
        }
        declared.values().forEach(this::clearRepeatedNames);
        reservedNames.addAll(declared.keySet());
        for (TableDefinition tableDefinition : tablesWithCheckConstraints()) {
            tableDefinition.getCheckConstraints().forEach(constraint ->
                    nameCheckConstraint(constraint, tableDefinition, "1", reservedNames));
            tableDefinition.getFields().forEach(field -> field.getCheckConstraints().forEach(constraint ->
                    nameCheckConstraint(constraint, tableDefinition, field.getName(), reservedNames)));
        }
    }

    private static List<CheckConstraint> allCheckConstraints(TableDefinition tableDefinition) {
        List<CheckConstraint> constraints = new ArrayList<>(tableDefinition.getCheckConstraints());
        tableDefinition.getFields().forEach(field -> constraints.addAll(field.getCheckConstraints()));
        return constraints;
    }

    // Different constraints with the same name keep it, so that the database can refuse them.
    private void clearRepeatedNames(Map<CheckConstraint, String> constraints) {
        List<CheckConstraint> repeated = constraints.keySet().stream()
                .filter(constraint -> constraints.entrySet().stream().anyMatch(other -> other.getKey() != constraint
                        && mayBeInSameSchema(constraints.get(constraint), other.getValue())
                        && isSameDeclaration(constraint, other.getKey())))
                .toList();
        if (!repeated.isEmpty()) {
            AbstractSessionLog.getLog().log(SessionLog.FINE, SessionLog.DDL, "check_constraint_name_not_used", repeated.get(0).getName());
            repeated.forEach(constraint -> constraint.setName(""));
        }
    }

    // The database does not distinguish the case of names that are not delimited.
    private boolean isSameDeclaration(CheckConstraint constraint, CheckConstraint other) {
        String start = databasePlatform.getStartDelimiter();
        boolean delimited = !start.isEmpty() && (constraint.getName().startsWith(start) || other.getName().startsWith(start));
        boolean sameName = delimited ? constraint.getName().equals(other.getName())
                : constraint.getName().equalsIgnoreCase(other.getName());
        return sameName && Objects.equals(constraint.getConstraint(), other.getConstraint())
                && Objects.equals(constraint.getOptions(), other.getOptions());
    }

    private void nameCheckConstraint(CheckConstraint constraint, TableDefinition tableDefinition, String suffix, Set<String> reservedNames) {
        if (!isEmpty(constraint.getName())) {
            return;
        }
        int serialNumber = 1;
        String name = FrameworkHelper.buildCheckConstraintName(tableDefinition.getName(), suffix, databasePlatform);
        while (!reservedNames.add(removeDelimiters(name))) {
            name = FrameworkHelper.buildCheckConstraintName(tableDefinition.getName(), String.valueOf(serialNumber++), databasePlatform);
        }
        constraint.setName(name);
    }

    protected void addUniqueKeyConstraints(TableDefinition sourceTableDef, Map<String, List<List<String>>> uniqueConstraintsMap) {
        int serialNumber = -1;

        for (String name : uniqueConstraintsMap.keySet()) {
            List<List<String>> uniqueConstraints = uniqueConstraintsMap.get(name);

            for (List<String> uniqueConstraint : uniqueConstraints) {
                if (uniqueConstraint != null) {
                    // To keep the serialNumber consecutive, increment it only
                    // if the name is not specified.
                    if (name == null || name.isEmpty()) {
                        serialNumber++;
                    }

                    UniqueKeyConstraint uniqueKey =
                            sourceTableDef.buildUniqueKeyConstraint(name, uniqueConstraint, serialNumber, databasePlatform);
                    if (sourceTableDef.getTable() != null) {
                        uniqueKey.setOptions(sourceTableDef.getTable().getUniqueConstraintOptions(name, uniqueConstraint));
                    }
                    if (name == null || name.isEmpty()) {
                        unnamedUniqueKeys.put(uniqueKey, sourceTableDef);
                    }
                    sourceTableDef.addUniqueKeyConstraint(uniqueKey);
                }
            }
        }
    }
}
