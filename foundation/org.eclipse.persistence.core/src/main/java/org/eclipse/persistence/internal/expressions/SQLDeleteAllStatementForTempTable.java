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
package org.eclipse.persistence.internal.expressions;

import org.eclipse.persistence.internal.helper.DatabaseField;
import org.eclipse.persistence.internal.helper.DatabaseTable;
import org.eclipse.persistence.internal.sessions.AbstractSession;

import java.io.IOException;
import java.io.Writer;
import java.util.ArrayList;
import java.util.List;

/**
 * @author Andrei Ilitchev
 * @since TOPLink/Java 1.0
 */
public class SQLDeleteAllStatementForTempTable extends SQLModifyAllStatementForTempTable {
    protected DatabaseTable targetTable;
    protected List<DatabaseField> targetPrimaryKeyFields;
    /** The table with the fields that the target table refers to, null if the temporary table has them. */
    private DatabaseTable sourceTable;
    private List<DatabaseField> sourcePrimaryKeyFields;
    private List<DatabaseField> sourceFields;

    public SQLDeleteAllStatementForTempTable() {
    }

    public void setTargetTable(DatabaseTable targetTable) {
        this.targetTable = targetTable;
    }
    public DatabaseTable getTargetTable() {
        return targetTable;
    }
    public void setTargetPrimaryKeyFields(List<DatabaseField> targetPrimaryKeyFields) {
        this.targetPrimaryKeyFields = targetPrimaryKeyFields;
    }
    public List<DatabaseField> getTargetPrimaryKeyFields() {
        return targetPrimaryKeyFields;
    }

    /**
     * Join the target table to this table of the deleted objects, and this one to the temporary table.
     */
    public void setSource(DatabaseTable sourceTable, List<DatabaseField> sourcePrimaryKeyFields, List<DatabaseField> sourceFields) {
        this.sourceTable = sourceTable;
        this.sourcePrimaryKeyFields = sourcePrimaryKeyFields;
        this.sourceFields = sourceFields;
    }
    public DatabaseTable getSourceTable() {
        return sourceTable;
    }

    @Override
    protected List<DatabaseField> getUsedFields() {
        return new ArrayList<>(getPrimaryKeyFields());
    }

    @Override
    protected void writeUpdateOriginalTable(AbstractSession session, Writer writer) throws IOException {
        if (sourceTable != null) {
            session.getPlatform().writeDeleteFromTargetTableUsingTempTableSql(writer, getTable(), getPrimaryKeyFields(),
                    sourceTable, sourcePrimaryKeyFields, sourceFields, getTargetTable(), getTargetPrimaryKeyFields());
            return;
        }
        session.getPlatform().writeDeleteFromTargetTableUsingTempTableSql(writer, getTable(), getTargetTable(),
                                                        getPrimaryKeyFields(),
                                                        getTargetPrimaryKeyFields(), session.getPlatform());
    }
}
