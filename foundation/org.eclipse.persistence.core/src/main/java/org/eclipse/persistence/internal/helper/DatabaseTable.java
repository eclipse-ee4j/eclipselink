/*
 * Copyright (c) 2026, 2027 Contributors to the Eclipse Foundation. All rights reserved.
 * Copyright (c) 1998, 2024 Oracle and/or its affiliates. All rights reserved.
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
//     tware - added handling of database delimiters
//     11/19/2012-2.5 Guy Pelletier
//       - 389090: JPA 2.1 DDL Generation Support (foreign key metadata support)
//     11/22/2012-2.5 Guy Pelletier
//       - 389090: JPA 2.1 DDL Generation Support (index metadata support)
//     12/07/2012-2.5 Guy Pelletier
//       - 389090: JPA 2.1 DDL Generation Support (foreign key metadata support)
package org.eclipse.persistence.internal.helper;

import org.eclipse.persistence.internal.core.helper.CoreTable;
import org.eclipse.persistence.internal.databaseaccess.DatabasePlatform;
import org.eclipse.persistence.internal.databaseaccess.DatasourcePlatform;
import org.eclipse.persistence.internal.expressions.ExpressionSQLPrinter;
import org.eclipse.persistence.tools.schemaframework.CheckConstraint;
import org.eclipse.persistence.tools.schemaframework.ForeignKeyConstraint;
import org.eclipse.persistence.tools.schemaframework.IndexDefinition;

import java.io.IOException;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * INTERNAL:
 * <p> <b>Purpose</b>:
 * Define a fully qualified table name.<p>
 * <b>Responsibilities</b>:    <ul>
 *    <li> Allow specification of a qualifier to the table, i.e. creator or database.
 *    </ul>
 *@see DatabaseField
 */
public class DatabaseTable implements CoreTable, Cloneable, Serializable {
    private static final long serialVersionUID = -8641737975960112973L;

    /** JOINED inheritance constraint from this table to its parent table. */
    private ForeignKeyConstraint primaryKeyForeignKey;

    protected String name;
    protected String tableQualifier;
    protected String qualifiedName;

    /** JPA 2.1 Foreign key specification data */
    protected Map<String, ForeignKeyConstraint> foreignKeyConstraints;

    /**
     * Contains the user specified unique constraints. JPA 2.0 introduced
     * the name element, therefore, if specified we will use that name
     * to create the constraint. Constraints with no name will be added to the
     * map under the null key and generated with a default name.
     * Therefore, when a name is given the list size should only ever be
     * 1. We will validate. The null key could have multiples however they will
     * have their names defaulted (as we did before).
     */
    protected Map<String, List<List<String>>> uniqueConstraints;

    /** Options of the unique constraints, by their name followed by their columns */
    private Map<List<String>, String> uniqueConstraintOptions;

    protected Map<String, CheckConstraint> checkConstraints;

    /**
     * Store the set of indexes defined through meta-data for the table.
     */
    protected List<IndexDefinition> indexes;

    protected boolean useDelimiters = false;

    private String creationType;

    protected String creationSuffix;

    protected String comment;

    /**
     * Initialize the newly allocated instance of this class.
     * By default their is no qualifier.
     */
    public DatabaseTable() {
        name = "";
        tableQualifier = "";
    }

    public DatabaseTable(String possiblyQualifiedName) {
        this(possiblyQualifiedName, null, null);
    }

    public DatabaseTable(String possiblyQualifiedName, String startDelimiter, String endDelimiter) {
        setPossiblyQualifiedName(possiblyQualifiedName, startDelimiter, endDelimiter);
    }

    public DatabaseTable(String tableName, String qualifier) {
        this(tableName, qualifier, false, null, null);
    }

    public DatabaseTable(String tableName, String qualifier, boolean useDelimiters, String startDelimiter, String endDelimiter) {
        setName(tableName, startDelimiter, endDelimiter);
        this.tableQualifier = qualifier;
        this.useDelimiters = useDelimiters;
    }

    /**
     * Add a check constraint. Used for DDL generation. An unnamed constraint gets its name only during schema generation,
     * and a second one with the same name is kept too, so that the database can refuse it.
     */
    public void addCheckConstraint(CheckConstraint checkConstraint) {
        if (checkConstraints == null) {
            checkConstraints = new LinkedHashMap<>();
        }
        String key = checkConstraint.getName();
        for (int i = 2; checkConstraints.containsKey(key); i++) {
            key = checkConstraint.getName() + " (" + i + ")";
        }
        checkConstraints.put(key, checkConstraint);
    }

    public void addForeignKeyConstraint(ForeignKeyConstraint foreignKeyConstraint) {
        String name = foreignKeyConstraint.getName();
        boolean unnamed = name == null || name.isEmpty();
        boolean available = foreignKeyConstraints == null || !foreignKeyConstraints.containsKey(name);
        putForeignKeyConstraint(unnamed && !available ? getUnnamedForeignKeyConstraintKey(foreignKeyConstraint) : name, foreignKeyConstraint);
    }

    private void putForeignKeyConstraint(String key, ForeignKeyConstraint foreignKeyConstraint) {
        if (foreignKeyConstraints == null) {
            foreignKeyConstraints = new HashMap<>();
        }

        foreignKeyConstraints.put(key, foreignKeyConstraint);
    }

    /**
     * Returns the key of an unnamed constraint next to another unnamed one. An unnamed constraint gets its name only during
     * schema generation.
     */
    private static String getUnnamedForeignKeyConstraintKey(ForeignKeyConstraint foreignKeyConstraint) {
        return foreignKeyConstraint.getSourceFields() + " -> " + foreignKeyConstraint.getTargetTable() + foreignKeyConstraint.getTargetFields()
                + " " + foreignKeyConstraint.getForeignKeyDefinition() + (foreignKeyConstraint.disableForeignKey() ? " disabled" : "");
    }

    /**
     * Add an index definition to this table.
     */
    public void addIndex(IndexDefinition index) {
        getIndexes().add(index);
    }

    /**
     * Add the unique constraint for the columns names. Used for DDL generation.
     * For now we just add all the unique constraints as we would have before
     * when we didn't have a name.
     */
    public void addUniqueConstraints(String name, List<String> columnNames) {
        if (getUniqueConstraints().containsKey(name)) {
            getUniqueConstraints().get(name).add(columnNames);
        } else {
            List<List<String>> value = new ArrayList<>();
            value.add(columnNames);
            getUniqueConstraints().put(name, value);
        }
    }

    /**
     * Add a unique constraint with the SQL fragment appended to its definition.
     */
    public void addUniqueConstraints(String name, List<String> columnNames, String options) {
        addUniqueConstraints(name, columnNames);
        if (options != null && !options.isEmpty()) {
            if (uniqueConstraintOptions == null) {
                uniqueConstraintOptions = new HashMap<>();
            }
            uniqueConstraintOptions.put(uniqueConstraintKey(name, columnNames), options);
        }
    }

    /**
     * Return the SQL fragment appended to the definition of a unique constraint, or null if it has none.
     */
    public String getUniqueConstraintOptions(String name, List<String> columnNames) {
        return uniqueConstraintOptions == null ? null : uniqueConstraintOptions.get(uniqueConstraintKey(name, columnNames));
    }

    private static List<String> uniqueConstraintKey(String name, List<String> columnNames) {
        List<String> key = new ArrayList<>(columnNames);
        key.add(0, name == null ? "" : name);
        return key;
    }

    /**
     * Return a shallow copy of the receiver.
     */
    @Override
    public DatabaseTable clone() {
        try {
            return (DatabaseTable)super.clone();
        } catch (CloneNotSupportedException exception) {
            throw new InternalError(exception.getMessage());
        }
    }

    /**
     * Two tables are equal if their names and tables are equal,
     * or their names are equal and one does not have a qualifier assigned.
     * This allows an unqualified table to equal the same fully qualified one.
     */
    @Override
    public boolean equals(Object object) {
        if (object instanceof DatabaseTable) {
            return equals((DatabaseTable)object);
        }
        return false;
    }

    /**
     * Two tables are equal if their names and tables are equal,
     * or their names are equal and one does not have a qualifier assigned.
     * This allows an unqualified table to equal the same fully qualified one.
     */
    public boolean equals(DatabaseTable table) {
        if (this == table) {
            return true;
        }
        if (table == null) {
            return false;
        }
        if (DatabasePlatform.shouldIgnoreCaseOnFieldComparisons) {
            if (this.name.equalsIgnoreCase(table.name)) {
                if ((this.tableQualifier.isEmpty()) || (table.tableQualifier.isEmpty()) || (this.tableQualifier.equalsIgnoreCase(table.tableQualifier))) {
                    return true;
                }
            }
        } else {
            if (this.name.equals(table.name)) {
                if ((this.tableQualifier.isEmpty()) || (table.tableQualifier.isEmpty()) || (this.tableQualifier.equals(table.tableQualifier))) {
                    return true;
                }
            }
        }

        return false;
    }

    public CheckConstraint getCheckConstraint(String name) {
        return checkConstraints.get(name);
    }

    public Map<String, CheckConstraint> getCheckConstraints() {
        return checkConstraints;
    }

    /**
     * returns the suffix applied to the CREATE table statement on this field for DDL generation.
     */
    public String getCreationSuffix() {
        return creationSuffix;
    }

    /**
     * Return the SQL fragment inserted before the TABLE keyword of the CREATE TABLE statement.
     */
    public String getCreationType() {
        return creationType;
    }

    public ForeignKeyConstraint getPrimaryKeyForeignKey() {
        // A descriptor customizer can replace or remove the declaration through the live constraint map.
        return primaryKeyForeignKey != null && foreignKeyConstraints.containsValue(primaryKeyForeignKey)
                ? primaryKeyForeignKey : null;
    }

    public void setPrimaryKeyForeignKey(ForeignKeyConstraint constraint) {
        if (primaryKeyForeignKey != null) {
            foreignKeyConstraints.values().remove(primaryKeyForeignKey);
        }
        primaryKeyForeignKey = constraint;
        if (constraint != null) {
            // A descriptor customizer finds this declaration by its name, also when that is empty.
            String name = constraint.getName();
            ForeignKeyConstraint replaced = foreignKeyConstraints == null ? null : foreignKeyConstraints.get(name);
            putForeignKeyConstraint(name, constraint);
            if (replaced != null && (name == null || name.isEmpty())) {
                addForeignKeyConstraint(replaced);
            }
        }
    }

    public ForeignKeyConstraint getForeignKeyConstraint(String name) {
        return foreignKeyConstraints.get(name);
    }

    public Map<String, ForeignKeyConstraint> getForeignKeyConstraints() {
        return foreignKeyConstraints;
    }

    /**
     * Return a list of index definitions.
     * Used for DDL generation.
     */
    public List<IndexDefinition> getIndexes() {
        if (this.indexes == null) {
            this.indexes = new ArrayList<>();
        }
        return this.indexes;
    }

    /**
     * Get method for table name.
     */
    public String getName() {
        return name;
    }

    /**
     * Get method for table name.
     */
    public String getNameDelimited(DatasourcePlatform platform) {
        if (useDelimiters){
            return platform.getStartDelimiter() + name + platform.getEndDelimiter();
        }
        return name;
    }

    public String getQualifiedName() {
        if (qualifiedName == null) {
            if (tableQualifier.isEmpty()) {
                qualifiedName = getName();
            } else {
                qualifiedName = getTableQualifier() + "." + getName();
            }
        }

        return qualifiedName;
    }

    public String getQualifiedNameDelimited(DatasourcePlatform platform) {
        if (tableQualifier.isEmpty()) {
            if (useDelimiters){
                return platform.getStartDelimiter() + getName() + platform.getEndDelimiter();
            } else {
                return getName();
            }
        } else {
            if (useDelimiters){
                return platform.getStartDelimiter() + getTableQualifier() + platform.getEndDelimiter() + "."
                  + platform.getStartDelimiter() + getName() + platform.getEndDelimiter();
            } else {
                return getTableQualifier() + "." + getName();
            }
        }
    }

    /**
     * Print the table's SQL from clause.
     */
    public void printSQL(ExpressionSQLPrinter printer) throws IOException {
        printer.getWriter().write(getQualifiedNameDelimited(printer.getPlatform()));
    }

    public String getTableQualifierDelimited(DatasourcePlatform platform) {
        if (useDelimiters && tableQualifier != null && !tableQualifier.isEmpty()){
            return platform.getStartDelimiter() + tableQualifier + platform.getEndDelimiter();
        }
        return tableQualifier;
    }

    public String getTableQualifier() {
        return tableQualifier;
    }

    public boolean hasUniqueConstraints() {
        return (this.uniqueConstraints != null) && (!this.uniqueConstraints.isEmpty());
    }

    public boolean hasForeignKeyConstraints() {
        return foreignKeyConstraints != null;
    }

    /**
     * Return the hashcode of the name, because it is fairly unique.
     */
    @Override
    public int hashCode() {
        return getName().hashCode();
    }

    public boolean hasCheckConstraints() {
        return checkConstraints != null && !checkConstraints.isEmpty();
    }

    public boolean hasIndexes() {
        return (this.indexes != null) && (!this.indexes.isEmpty());
    }

    /**
     * Return a list of the unique constraints for this table.
     * Used for DDL generation.
     */
    public Map<String, List<List<String>>> getUniqueConstraints() {
        if (this.uniqueConstraints == null) {
            this.uniqueConstraints = new HashMap<>();
        }
        return this.uniqueConstraints;
    }

    /**
     * Determine whether the receiver has any identification information.
     * Return true if the name or qualifier of the receiver are nonempty.
     */
    public boolean hasName() {
        if ((getName().isEmpty()) && (getTableQualifier().isEmpty())) {
            return false;
        }

        return true;
    }

    /**
     * INTERNAL:
     * Is this decorated / has an AS OF (some past time) clause.
     * <b>Example:</b>
     * SELECT ... FROM EMPLOYEE AS OF TIMESTAMP (exp) t0 ...
     */
    public boolean isDecorated() {
        return false;
    }

    protected void resetQualifiedName() {
        this.qualifiedName = null;
    }

    public void setCreationSuffix(String creationSuffix) {
        this.creationSuffix = creationSuffix;
    }

    /**
     * Set the SQL fragment inserted before the TABLE keyword of the CREATE TABLE statement, such as
     * {@code GLOBAL TEMPORARY}.
     */
    public void setCreationType(String creationType) {
        this.creationType = creationType;
    }

    /**
     * Set the table name.
     * Used when aliasing table names.
     */
    public void setName(String name) {
        setName(name, null, null);
    }

    /**
     * Set the table name.
     * Used when aliasing table names.
     * <p>
     * If the name contains database delimiters, they will be stripped and a flag will be set to have them
     * added when the DatabaseTable is written to SQL
     *
     */
    public void setName(String name, String startDelimiter, String endDelimiter) {
        if (name != null && (startDelimiter != null) && (endDelimiter != null) && !startDelimiter.isEmpty() && !endDelimiter.isEmpty() && name.startsWith(startDelimiter) && name.endsWith(endDelimiter)){
            this.name = name.substring(startDelimiter.length(), name.length() - endDelimiter.length());
            useDelimiters = true;
        } else {
            this.name = name ;
        }
        resetQualifiedName();
    }

    /**
     * Used to map the project xml. Any time a string name is read from the
     * project xml, we must check if it is fully qualified and split the
     * actual name from the qualifier.
     *
     */
    public void setPossiblyQualifiedName(String possiblyQualifiedName) {
        setPossiblyQualifiedName(possiblyQualifiedName, null, null);
    }

    public void setPossiblyQualifiedName(String possiblyQualifiedName, String startDelimiter, String endDelimiter) {
        resetQualifiedName();

        int index = possiblyQualifiedName.lastIndexOf('.');

        if (index == -1) {
            setName(possiblyQualifiedName, startDelimiter, endDelimiter);
            this.tableQualifier = "";
        } else {
            setName(possiblyQualifiedName.substring(index + 1), startDelimiter, endDelimiter);
            setTableQualifier(possiblyQualifiedName.substring(0, index), startDelimiter, endDelimiter);

            if((startDelimiter != null) && possiblyQualifiedName.startsWith(startDelimiter) && (endDelimiter != null) && possiblyQualifiedName.endsWith(endDelimiter)) {
                // It's 'Qualifier.Name' - it should be treated as a single string.
                // Would that be 'Qualifier'.'Name' both setName and setTableQualifier methods would have set useDelimeters to true.
                if(!this.useDelimiters) {
                    setName(possiblyQualifiedName);
                    this.tableQualifier = "";
                }
            }
        }
    }

    public void setTableQualifier(String qualifier) {
        setTableQualifier(qualifier, null, null);
    }

    public void setTableQualifier(String qualifier, String startDelimiter, String endDelimiter) {
        if ((startDelimiter != null) && (endDelimiter != null) && !startDelimiter.isEmpty() && !endDelimiter.isEmpty() && qualifier.startsWith(startDelimiter) && qualifier.endsWith(endDelimiter)){
            this.tableQualifier = qualifier.substring(startDelimiter.length(), qualifier.length() - endDelimiter.length());
            useDelimiters = true;
        } else {
            this.tableQualifier = qualifier;
        }
        resetQualifiedName();
    }

    @Override
    public String toString() {
        return "DatabaseTable(" + getQualifiedName() + ")";
    }

    public void setUseDelimiters(boolean useDelimiters) {
        this.useDelimiters = useDelimiters;
    }

    public boolean shouldUseDelimiters() {
        return useDelimiters;
    }

    public void setComment(String comment) {
        this.comment = comment;
    }

    public String getComment() {
        return comment;
    }

}
