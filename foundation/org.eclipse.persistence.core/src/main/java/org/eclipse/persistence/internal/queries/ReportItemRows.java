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
import org.eclipse.persistence.internal.helper.NonSynchronizedVector;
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
public class ReportItemRows {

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
            AbstractRecord row = limit(parentRow, startIndex, endIndex);
            this.rows.add(row);
            this.rowsByParentRow.put(parentRow, row);
        }
    }

    /**
     * Limit the row to the fields from the start index (inclusive) to the end index (exclusive).
     * A field which is not one of them is still read from the fields following them, as the key of the owner of an
     * aggregate selected after it. So the fields of the item can not be read from the equal fields of another item.
     */
    public static AbstractRecord limit(AbstractRecord parentRow, int startIndex, int endIndex) {
        Vector<DatabaseField> trimedFields = new NonSynchronizedSubVector<>(parentRow.getFields(), startIndex, endIndex);
        Vector trimedValues = new NonSynchronizedSubVector<>(parentRow.getValues(), startIndex, endIndex);
        if (endIndex == parentRow.size()) {
            return new DatabaseRecord(trimedFields, trimedValues);
        }
        return new LimitedRecord(trimedFields, trimedValues, parentRow, endIndex);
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
     * Return the limited row of the row of the report query.
     */
    public AbstractRecord getRow(AbstractRecord parentRow) {
        return this.rowsByParentRow.get(parentRow);
    }

    /**
     * A row limited to the fields of a report item, reading the other fields from the fields following them.
     */
    private static final class LimitedRecord extends DatabaseRecord {

        /** The row of the report query. */
        private final AbstractRecord parentRow;

        /** The index of the first field of the row of the report query following the fields of the item. */
        private final int endIndex;

        private LimitedRecord(Vector<DatabaseField> fields, Vector values, AbstractRecord parentRow, int endIndex) {
            super(fields, values);
            this.parentRow = parentRow;
            this.endIndex = endIndex;
        }

        @Override
        public Object getIndicatingNoEntry(DatabaseField key) {
            Object value = super.getIndicatingNoEntry(key);
            if (value == AbstractRecord.noEntry) {
                List<DatabaseField> parentFields = this.parentRow.getFields();
                for (int index = this.endIndex; index < parentFields.size(); index++) {
                    if (parentFields.get(index).equals(key)) {
                        return this.parentRow.getValues().get(index);
                    }
                }
            }
            return value;
        }

        @Override
        public Object get(DatabaseField key) {
            Object value = getIndicatingNoEntry(key);
            return (value == AbstractRecord.noEntry) ? null : value;
        }

        @Override
        public boolean containsKey(DatabaseField key) {
            return getIndicatingNoEntry(key) != AbstractRecord.noEntry;
        }

        /**
         * Serialize a DatabaseRecord in place of this row, as the versions before this class do not know it.
         * It has the fields of the item and the fields following them which this row reads the other fields from.
         */
        private Object writeReplace() {
            Vector<DatabaseField> fields = new NonSynchronizedVector<>(getFields());
            Vector values = new NonSynchronizedVector<>(getValues());
            List<DatabaseField> parentFields = this.parentRow.getFields();
            for (int index = this.endIndex; index < parentFields.size(); index++) {
                DatabaseField field = parentFields.get(index);
                // A field is read from the first of the equal fields, so only that one is kept.
                if (!fields.contains(field)) {
                    fields.add(field);
                    values.add(this.parentRow.getValues().get(index));
                }
            }
            return new DatabaseRecord(fields, values);
        }
    }
}
