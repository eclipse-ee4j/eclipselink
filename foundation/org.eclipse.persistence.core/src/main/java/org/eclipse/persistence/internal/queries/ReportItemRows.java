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

package org.eclipse.persistence.internal.queries;

import org.eclipse.persistence.internal.helper.DatabaseField;
import org.eclipse.persistence.internal.helper.NonSynchronizedSubVector;
import org.eclipse.persistence.internal.sessions.AbstractRecord;
import org.eclipse.persistence.sessions.DatabaseRecord;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Vector;

/**
 * INTERNAL:
 * The rows of a report query, each limited to the fields of one report item.
 * <p>
 * IN batch fetching reads the foreign keys of an item from all rows of the query. The rows are limited to the fields
 * of the item here, so this has to be done only once per item and not once per row (n vs n^2).
 */
public final class ReportItemRows {

    /** The rows of the report query. */
    private final List<AbstractRecord> parentRows;

    /** The rows limited to the fields of the item, in the order of the rows of the report query. */
    private final List<AbstractRecord> rows;

    /** The rows limited to the fields of the item, by the row of the report query they are limited from. */
    private final Map<AbstractRecord, AbstractRecord> rowsByParentRow;

    /**
     * Limit each of the rows to the fields from the start index (inclusive) to the end index (exclusive).
     */
    public ReportItemRows(List<AbstractRecord> parentRows, int startIndex, int endIndex) {
        this.parentRows = parentRows;
        this.rows = new ArrayList<>(parentRows.size());
        this.rowsByParentRow = new IdentityHashMap<>(parentRows.size());
        for (AbstractRecord parentRow : parentRows) {
            Vector<DatabaseField> trimmedFields = new NonSynchronizedSubVector<>(parentRow.getFields(), startIndex, endIndex);
            Vector<Object> trimmedValues = new NonSynchronizedSubVector<>(parentRow.getValues(), startIndex, endIndex);
            AbstractRecord row = new DatabaseRecord(trimmedFields, trimmedValues);
            this.rows.add(row);
            this.rowsByParentRow.put(parentRow, row);
        }
    }

    /**
     * Return the rows of the report query the limited rows were built from.
     */
    public List<AbstractRecord> getParentRows() {
        return this.parentRows;
    }

    /**
     * Return the limited rows, in the order of the rows of the report query.
     */
    public List<AbstractRecord> getRows() {
        return this.rows;
    }

    /**
     * Return the portion of this parent row selected by the report item.
     */
    public AbstractRecord getRow(AbstractRecord parentRow) {
        return this.rowsByParentRow.get(parentRow);
    }
}
