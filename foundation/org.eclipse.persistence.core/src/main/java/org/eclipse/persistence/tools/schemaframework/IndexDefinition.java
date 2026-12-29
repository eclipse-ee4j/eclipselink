/*
 * Copyright (c) 2011, 2026 Oracle and/or its affiliates. All rights reserved.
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
//     Oracle - initial API and implementation
package org.eclipse.persistence.tools.schemaframework;

import java.io.IOException;
import java.io.Writer;
import java.util.ArrayList;
import java.util.List;

import org.eclipse.persistence.exceptions.ValidationException;
import org.eclipse.persistence.internal.databaseaccess.DatabasePlatform;
import org.eclipse.persistence.internal.helper.DatabaseTable;
import org.eclipse.persistence.internal.helper.Helper;
import org.eclipse.persistence.internal.sessions.AbstractSession;

/**
 * <p>
 * <b>Purpose</b>: Allow for indexes to be created.
 * </p>
 * @author James Sutherland
 * @since EclipseLink 2.2
 */
public class IndexDefinition extends DatabaseObjectDefinition {
    private static final long serialVersionUID = 6846465912396139383L;

    private DatabaseTable targetDatabaseTable;
    private DatabaseTable indexQualifier;
    protected String targetTable;
    protected List<String> fields;
    protected boolean isUnique;

    public IndexDefinition() {
        this("");
    }

    public IndexDefinition(String name) {
        super(name);
        this.fields = new ArrayList<>();
    }

    public boolean isUnique() {
        return isUnique;
    }

    public void setIsUnique(boolean isUnique) {
        this.isUnique = isUnique;
    }

    public String getTargetTable() {
        return targetTable;
    }

    /**
     * set qualified table name.
     */
    public void setTargetTable(String targetTable) {
        this.targetTable = targetTable;
        this.targetDatabaseTable = null;
        this.indexQualifier = null;
    }

    /**
     * Keep the mapped table so the DDL writer can use the platform's delimiters.
     */
    public void setTargetDatabaseTable(DatabaseTable table) {
        setTargetTable(table.getQualifiedName());
        this.targetDatabaseTable = table;
    }

    /**
     * Set the index name's qualifier to the mapped table's qualifier.
     */
    public void setIndexQualifierFromTable(DatabaseTable table) {
        super.setQualifier(table.getTableQualifier());
        this.indexQualifier = table;
    }

    @Override
    public void setQualifier(String qualifier) {
        super.setQualifier(qualifier);
        this.indexQualifier = null;
        if (targetDatabaseTable != null && qualifier != null && !qualifier.isEmpty()) {
            // An explicit index schema or catalog can have its own delimiters.
            this.indexQualifier = new DatabaseTable();
            this.indexQualifier.setTableQualifier(qualifier, Helper.getDefaultStartDatabaseDelimiter(),
                    Helper.getDefaultEndDatabaseDelimiter());
        }
    }

    private String getTargetTableDelimited(DatabasePlatform platform) {
        return targetDatabaseTable == null ? getTargetTable() : targetDatabaseTable.getQualifiedNameDelimited(platform);
    }

    private String getQualifierDelimited(DatabasePlatform platform, boolean inheritFromTarget) {
        if (indexQualifier != null) {
            return indexQualifier.getTableQualifierDelimited(platform);
        }
        if (inheritFromTarget && targetDatabaseTable != null && "".equals(getQualifier())) {
            return targetDatabaseTable.getTableQualifierDelimited(platform);
        }
        return getQualifier();
    }

    /**
     * Add the field to the index.
     */
    public void addField(String fieldName) {
        this.fields.add(fieldName);
    }

    /**
     * INTERNAL:
     * Return the create type statement.
     */
    @Override
    @Deprecated(forRemoval = true, since = "4.0.9")
    public Writer buildCreationWriter(AbstractSession session, Writer writer) throws ValidationException {
        try {
            DatabasePlatform platform = session.getPlatform();
            // PostgreSQL infers the schema from ON when the index name has no qualifier.
            String qualifier = getQualifierDelimited(platform, !platform.isPostgreSQL());
            writer.write(platform.buildCreateIndex(getTargetTableDelimited(platform), getName(),
                    qualifier, isUnique(), this.fields.toArray(new String[0])));
        } catch (IOException ioException) {
            throw ValidationException.fileError(ioException);
        }
        return writer;
    }

    /**
     * INTERNAL:
     * Return the drop type statement.
     */
    @Override
    @Deprecated(forRemoval = true, since = "4.0.9")
    public Writer buildDeletionWriter(AbstractSession session, Writer writer) throws ValidationException {
        try {
            DatabasePlatform platform = session.getPlatform();
            writer.write(platform.buildDropIndex(getTargetTableDelimited(platform), getName(), getQualifierDelimited(platform, true)));
        } catch (IOException ioException) {
            throw ValidationException.fileError(ioException);
        }
        return writer;
    }

    public List<String> getFields() {
        return fields;
    }

    public void setFields(List<String> fields) {
        this.fields = fields;
    }
}
