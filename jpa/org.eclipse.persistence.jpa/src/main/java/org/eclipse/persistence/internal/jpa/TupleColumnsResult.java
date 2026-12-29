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
package org.eclipse.persistence.internal.jpa;

import jakarta.persistence.Tuple;
import jakarta.persistence.TupleElement;

import java.io.Serial;
import java.util.List;

import org.eclipse.persistence.internal.helper.DatabaseField;
import org.eclipse.persistence.queries.ResultSetMappingQuery;
import org.eclipse.persistence.queries.SQLResult;
import org.eclipse.persistence.queries.SQLResultSetMapping;
import org.eclipse.persistence.sessions.DatabaseRecord;

/** Reads all columns of a row as a {@link Tuple}, the aliases are the labels of the columns. */
final class TupleColumnsResult extends SQLResult {

    @Serial
    private static final long serialVersionUID = 1L;

    /** The rows of a result share their elements. A stored procedure uses this object for all of its executions. */
    private transient volatile Columns columns;

    /** Create a mapping which reads every row as a tuple. */
    static SQLResultSetMapping createMapping() {
        SQLResultSetMapping mapping = new SQLResultSetMapping(Tuple.class.getName());
        mapping.addResult(new TupleColumnsResult());
        return mapping;
    }

    private record Columns(List<DatabaseField> fields, List<TupleElement<?>> elements) {
    }

    @Override
    public Object getValueFromRecord(DatabaseRecord record, ResultSetMappingQuery query) {
        List<DatabaseField> fields = record.getFields();
        Columns current = columns;
        if (current == null || current.fields() != fields) {
            // A label with a dot is parsed as a qualified name
            current = new Columns(fields, fields.stream()
                    .<TupleElement<?>>map(field -> new TupleResult.Element<>(Object.class, field.getQualifiedName())).toList());
            columns = current;
        }
        return new ColumnsTuple(current.elements(), record.getValues().toArray());
    }

    /** Databases change the case of a name which is not quoted, so it only matters if there are several matches. */
    private static final class ColumnsTuple extends TupleResult {

        @Serial
        private static final long serialVersionUID = 1L;

        ColumnsTuple(List<TupleElement<?>> elements, Object[] values) {
            super(elements, values);
        }

        @Override
        int indexOf(String alias) {
            int index = super.indexOf(alias);
            return index < 0 ? indexOf(alias::equalsIgnoreCase) : index;
        }
    }
}
