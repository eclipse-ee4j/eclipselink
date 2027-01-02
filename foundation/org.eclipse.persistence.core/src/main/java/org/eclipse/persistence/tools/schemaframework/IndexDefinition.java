/*
 * Copyright (c) 2027 Contributors to the Eclipse Foundation. All rights reserved.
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
import org.eclipse.persistence.internal.sessions.AbstractSession;

/**
 * <p>
 * <b>Purpose</b>: Allow for indexes to be created.
 * </p>
 * @author James Sutherland
 * @since EclipseLink 2.2
 */
public class IndexDefinition extends DatabaseObjectDefinition {

    // The value computed before the options were added.
    private static final long serialVersionUID = 6846465912396139383L;

    protected String targetTable;
    protected List<String> fields;
    protected boolean isUnique;
    private String type;
    private String using;
    private String options;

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
            writer.write(session.getPlatform().buildCreateIndex(this));
            if (options != null && !options.isEmpty()) {
                writer.write(" " + options);
            }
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
            writer.write(session.getPlatform().buildDropIndex(getTargetTable(), getName(), getQualifier()));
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

    /**
     * Return the SQL fragment appended to the statement that creates this index.
     */
    public String getOptions() {
        return options;
    }

    /**
     * Set the SQL fragment appended to the statement that creates this index.
     */
    public void setOptions(String options) {
        this.options = options;
    }

    /**
     * Return the SQL fragment inserted before the INDEX keyword of the statement that creates this index.
     */
    public String getType() {
        return type;
    }

    /**
     * Set the SQL fragment inserted before the INDEX keyword of the statement that creates this index, such as
     * {@code BITMAP}.
     */
    public void setType(String type) {
        this.type = type;
    }

    /**
     * Return the indexing method, the argument of the USING clause.
     */
    public String getUsing() {
        return using;
    }

    /**
     * Set the indexing method, the argument of the USING clause, such as {@code BTREE}.
     */
    public void setUsing(String using) {
        this.using = using;
    }
}
