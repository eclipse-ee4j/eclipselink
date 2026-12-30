/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation. All rights reserved.
 * Copyright (c) 1998, 2025 Oracle and/or its affiliates. All rights reserved.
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
//     05/16/2008-1.0M8 Guy Pelletier
//       - 218084: Implement metadata merging functionality between mapping file
//     07/23/2010-2.2 Guy Pelletier
//       - 237902: DDL GEN doesn't qualify SEQUENCE table with persistence unit schema
//     03/24/2011-2.3 Guy Pelletier
//       - 337323: Multi-tenant with shared schema support (part 1)
package org.eclipse.persistence.internal.jpa.metadata.sequencing;

import java.util.List;
import java.util.Locale;

import org.eclipse.persistence.internal.helper.SQLIdentifiers;
import org.eclipse.persistence.internal.jpa.metadata.MetadataLogger;
import org.eclipse.persistence.internal.jpa.metadata.MetadataProject;

import org.eclipse.persistence.internal.jpa.metadata.accessors.MetadataAccessor;
import org.eclipse.persistence.internal.jpa.metadata.accessors.objects.MetadataAnnotation;
import org.eclipse.persistence.internal.jpa.metadata.tables.TableMetadata;
import org.eclipse.persistence.sequencing.TableSequence;
import org.eclipse.persistence.tools.schemaframework.IndexDefinition;

/**
 * A wrapper class to a table generator metadata.
 * <p>
 * Key notes:
 * - any metadata mapped from XML to this class must be compared in the
 *   equals method.
 * - when loading from annotations, the constructor accepts the metadata
 *   accessor this metadata was loaded from. Used it to look up any
 *   'companion' annotation needed for processing.
 * - methods should be preserved in alphabetical order.
 *
 * @author Guy Pelletier
 * @since EclipseLink 1.0
 */
public class TableGeneratorMetadata extends TableMetadata {
    private Integer m_allocationSize;
    private Integer m_initialValue;

    private String m_generatorName;
    private String m_options;
    private String m_pkColumnValue;
    private String m_pkColumnName;
    private String m_valueColumnName;
    private boolean m_keepsTableDelimiters;
    private boolean m_delimitsNames;

    /**
     * INTERNAL:
     * Used for XML loading.
     */
    public TableGeneratorMetadata() {
        super("<table-generator>");
    }

    /**
     * INTERNAL:
     * Used for annotation loading.
     */
    public TableGeneratorMetadata(MetadataAnnotation tableGenerator, MetadataAccessor accessor) {
        super(tableGenerator, accessor);

        // Table will process 'name', but 'name' here is the generator name and
        // the table name is 'table'. Set it correctly.
        m_allocationSize = tableGenerator.getAttributeInteger("allocationSize");
        m_initialValue = tableGenerator.getAttributeInteger("initialValue");
        m_generatorName = tableGenerator.getAttributeString("name");
        m_pkColumnName = tableGenerator.getAttributeString("pkColumnName");
        m_pkColumnValue = tableGenerator.getAttributeString("pkColumnValue");
        m_valueColumnName = tableGenerator.getAttributeString("valueColumnName");
        m_options = tableGenerator.getAttributeString("options");

        setName(tableGenerator.getAttributeString("table"));
    }

    /**
     * INTERNAL
     * This constructor is used to create a default table generator.
     * @see MetadataProject processSequencingAccesssors.
     */
    public TableGeneratorMetadata(String pkColumnValue) {
        m_pkColumnValue = pkColumnValue;
    }

    /**
     * INTERNAL:
     */
    @Override
    public boolean equals(Object objectToCompare) {
        if (super.equals(objectToCompare) && objectToCompare instanceof TableGeneratorMetadata generator) {

            if (! valuesMatch(m_allocationSize, generator.getAllocationSize())) {
                return false;
            }

            if (! valuesMatch(m_initialValue, generator.getInitialValue())) {
                return false;
            }

            if (! valuesMatch(m_generatorName, generator.getGeneratorName())) {
                return false;
            }

            if (! valuesMatch(m_options, generator.getOptions())) {
                return false;
            }

            if (! valuesMatch(m_pkColumnValue, generator.getPkColumnValue())) {
                return false;
            }

            if (! valuesMatch(m_pkColumnName, generator.getPkColumnName())) {
                return false;
            }

            return valuesMatch(m_valueColumnName, generator.getValueColumnName());
        }

        return false;
    }

    @Override
    public int hashCode() {
        int result = super.hashCode();
        result = 31 * result + (m_allocationSize != null ? m_allocationSize.hashCode() : 0);
        result = 31 * result + (m_initialValue != null ? m_initialValue.hashCode() : 0);
        result = 31 * result + (m_generatorName != null ? m_generatorName.hashCode() : 0);
        result = 31 * result + (m_options != null ? m_options.hashCode() : 0);
        result = 31 * result + (m_pkColumnValue != null ? m_pkColumnValue.hashCode() : 0);
        result = 31 * result + (m_pkColumnName != null ? m_pkColumnName.hashCode() : 0);
        result = 31 * result + (m_valueColumnName != null ? m_valueColumnName.hashCode() : 0);
        return result;
    }

    /**
     * INTERNAL:
     * Used for OX mapping.
     */
    public Integer getAllocationSize() {
        return m_allocationSize;
    }

    /**
     * INTERNAL:
     */
    @Override
    public String getCatalogContext() {
        return MetadataLogger.TABLE_GENERATOR_CATALOG;
    }

    /**
     * INTERNAL:
     * Used for OX mapping.
     */
    public String getGeneratorName() {
        return m_generatorName;
    }

    /**
     * INTERNAL:
     * To satisfy the abstract getIdentifier() method from ORMetadata.
     */
    @Override
    public String getIdentifier() {
        return m_generatorName;
    }

    /**
     * INTERNAL:
     * Used for OX mapping.
     */
    public Integer getInitialValue() {
        return m_initialValue;
    }

    /**
     * INTERNAL:
     */
    @Override
    public String getNameContext() {
        return MetadataLogger.TABLE_GENERATOR_NAME;
    }

    /**
     * INTERNAL:
     * Used for OX mapping.
     */
    public String getOptions() {
        return m_options;
    }

    /**
     * INTERNAL:
     * Used for OX mapping.
     */
    public String getPkColumnName() {
        return m_pkColumnName;
    }

    /**
     * INTERNAL:
     * Used for OX mapping.
     */
    public String getPkColumnValue() {
        return m_pkColumnValue;
    }

    /**
     * INTERNAL:
     */
    @Override
    public String getSchemaContext() {
        return MetadataLogger.TABLE_GENERATOR_SCHEMA;
    }

    /**
     * INTERNAL:
     * Used for OX mapping.
     */
    public String getValueColumnName() {
        return m_valueColumnName;
    }

    /**
     * INTERNAL:
     */
    public TableSequence process(MetadataLogger logger, String generatedName) {
        TableSequence sequence = new TableSequence();
        String name = (m_generatorName != null && !m_generatorName.isEmpty()) ? m_generatorName : generatedName;

        // Process the sequence name.
        if (m_pkColumnValue == null || m_pkColumnValue.isEmpty()) {
            logger.logConfigMessage(MetadataLogger.TABLE_GENERATOR_PK_COLUMN_VALUE, name, getAccessibleObject(), getLocation());
            sequence.setName(name);
        } else {
            sequence.setName(m_pkColumnValue);
        }

        // Process the allocation size
        sequence.setPreallocationSize(m_allocationSize == null ? Integer.valueOf(50) : m_allocationSize);

        sequence.setInitialCounterValue(m_initialValue == null ? 0 : m_initialValue);

        // Get the database table from the table generator.
        sequence.setTable(getDatabaseTable());
        sequence.setTableDeclaredInSchema(getName() != null && !getName().isEmpty());

        // Without a qualifier of its own, the sequence uses the default schema
        // of the persistence unit, also if the table is in another schema.
        sequence.setQualifier(getDatabaseTable().getTableQualifier());

        // Process the pk column name
        if (m_pkColumnName != null && !m_pkColumnName.isEmpty()) {
            sequence.setNameFieldName(m_pkColumnName);
        }

        // Process the pk volumn column name
        if (m_valueColumnName != null && !m_valueColumnName.isEmpty()) {
            sequence.setCounterFieldName(m_valueColumnName);
        }

        if (m_delimitsNames) {
            sequence.setNameFieldName(delimitColumn(sequence.getNameFieldName(), m_pkColumnName));
            sequence.setCounterFieldName(delimitColumn(sequence.getCounterFieldName(), m_valueColumnName));
        }

        return sequence;
    }

    /**
     * The default columns of a table without a name of its own stay, because
     * the table of the platform is shared with other generators.
     */
    private String delimitColumn(String column, String declared) {
        boolean isShared = (declared == null || declared.isEmpty()) && (getName() == null || getName().isEmpty());
        return isShared ? column : SQLIdentifiers.quote(column);
    }

    /**
     * INTERNAL:
     * The columns of the indexes are delimited like the columns of the table.
     */
    @Override
    public void processIndexes() {
        super.processIndexes();

        if (m_delimitsNames) {
            for (IndexDefinition index : getDatabaseTable().getIndexes()) {
                index.getFields().replaceAll(field -> {
                    // The column can be followed by its order.
                    int order = field.toUpperCase(Locale.ROOT).endsWith(" DESC") ? field.length() - 5
                            : field.toUpperCase(Locale.ROOT).endsWith(" ASC") ? field.length() - 4 : field.length();
                    return SQLIdentifiers.quote(field.substring(0, order).trim()) + field.substring(order);
                });
            }
        }
    }

    /**
     * INTERNAL:
     * Used for OX mapping.
     */
    public void setAllocationSize(Integer allocationSize) {
        m_allocationSize = allocationSize;
    }

    /**
     * INTERNAL:
     * The name of the table can contain its schema and catalog. These replace
     * the defaults, and don't need to be repeated.
     */
    @Override
    public String buildQualifiedName(String catalog, String schema, String name) {
        return super.buildQualifiedName(catalogInFrontOf(name, getCatalog(), getSchema(), catalog, schema),
                schemaInFrontOf(name, getSchema(), schema), name);
    }

    /** The schema to add in front of a name that can contain one. */
    static String schemaInFrontOf(String name, String declaredSchema, String schema) {
        List<String> identifiers = SQLIdentifiers.split(name);
        int count = identifiers.size();
        return count > 1 && isDefaultOrEqual(declaredSchema, identifiers.get(count - 2)) ? "" : schema;
    }

    /**
     * The catalog to add in front of a name that can contain one. A declared
     * catalog is only left out if the name contains it as its catalog.
     */
    static String catalogInFrontOf(String name, String declaredCatalog, String declaredSchema, String catalog, String schema) {
        List<String> identifiers = SQLIdentifiers.split(name);
        int count = identifiers.size();
        String remainingSchema = schemaInFrontOf(name, declaredSchema, schema);
        if (count > 2) {
            return isDefaultOrEqual(declaredCatalog, identifiers.get(count - 3)) ? "" : catalog;
        }
        if (count < 2 || declaredCatalog != null && !declaredCatalog.isEmpty()) {
            return catalog;
        }
        // A schema in front of a qualified name is the catalog. Databases
        // without schemas have the catalog in front of the name.
        return !remainingSchema.isEmpty() || isEqual(catalog, identifiers.get(0)) ? "" : catalog;
    }

    private static boolean isDefaultOrEqual(String declared, String identifier) {
        return declared == null || declared.isEmpty() || isEqual(declared, identifier);
    }

    private static boolean isEqual(String first, String second) {
        return SQLIdentifiers.withoutDelimiters(first).equals(SQLIdentifiers.withoutDelimiters(second))
                || first.equalsIgnoreCase(second) && !SQLIdentifiers.isDelimited(first);
    }

    /**
     * INTERNAL:
     * The sequence writes the names into its SQL, so they keep their delimiters.
     * The name of the table only keeps them if it needs them or if the generator
     * was ignored before. Otherwise, the counters of existing databases are in a
     * table whose name has no delimiters.
     */
    @Override
    public void setFullyQualifiedTableName(String fullyQualifiedTableName) {
        List<String> identifiers = SQLIdentifiers.split(fullyQualifiedTableName);
        int last = identifiers.size() - 1;
        String tableName = identifiers.get(last);
        if (!m_keepsTableDelimiters && tableName.startsWith("\"")) {
            String plainName = SQLIdentifiers.withoutDelimiters(tableName);
            if (plainName.chars().allMatch(Character::isJavaIdentifierPart)) {
                tableName = plainName;
            }
        }
        getDatabaseTable().setName(tableName);
        getDatabaseTable().setTableQualifier(String.join(".", identifiers.subList(0, last)));
    }

    /**
     * INTERNAL:
     * Used for OX mapping.
     */
    public void setGeneratorName(String generatorName) {
        m_generatorName = generatorName;
    }

    /**
     * INTERNAL:
     * Used for OX mapping.
     */
    public void setInitialValue(Integer initialValue) {
        m_initialValue = initialValue;
    }

    /**
     * INTERNAL:
     * Whether the name of the table always keeps its delimiters, and gets them
     * if the persistence unit uses delimited identifiers.
     */
    public void setKeepsTableDelimiters(boolean keepsTableDelimiters) {
        m_keepsTableDelimiters = keepsTableDelimiters;
    }

    /**
     * INTERNAL:
     * A sequence doesn't use this setting of its table, so add the delimiters
     * to the names. The other generators have never had them.
     */
    @Override
    public void setUseDelimiters(boolean useDelimiters) {
        super.setUseDelimiters(useDelimiters);
        m_delimitsNames = useDelimiters && m_keepsTableDelimiters;
        if (m_delimitsNames) {
            getDatabaseTable().setName(SQLIdentifiers.delimit(getDatabaseTable().getName()));
            getDatabaseTable().setTableQualifier(SQLIdentifiers.delimit(getDatabaseTable().getTableQualifier()));
        }
    }

    /**
     * INTERNAL:
     * Used for OX mapping.
     */
    public void setOptions(String options) {
        m_options = options;
    }

    /**
     * INTERNAL:
     * Used for OX mapping.
     */
    public void setPkColumnName(String pkColumnName) {
        m_pkColumnName = pkColumnName;
    }

    /**
     * INTERNAL:
     * Used for OX mapping.
     */
    public void setPkColumnValue(String pkColumnValue) {
        m_pkColumnValue = pkColumnValue;
    }

    /**
     * INTERNAL:
     * Used for OX mapping.
     */
    public void setValueColumnName(String valueColumnName) {
        m_valueColumnName = valueColumnName;
    }

    /**
     * INTERNAL:
     */
    @Override
    public String toString() {
        return "TableGenerator[" + m_generatorName + "]";
    }
}
