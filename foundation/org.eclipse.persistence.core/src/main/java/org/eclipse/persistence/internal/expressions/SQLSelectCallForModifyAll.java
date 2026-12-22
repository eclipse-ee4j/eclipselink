/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License v. 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0,
 * or the Eclipse Distribution License v. 1.0 which is available at
 * http://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: EPL-2.0 OR BSD-3-Clause
 */
package org.eclipse.persistence.internal.expressions;

import java.io.IOException;
import java.io.Serializable;
import java.io.Writer;
import java.util.Collection;
import java.util.Iterator;

import org.eclipse.persistence.internal.databaseaccess.DatasourcePlatform;
import org.eclipse.persistence.internal.helper.DatabaseField;
import org.eclipse.persistence.internal.helper.DatabaseTable;
import org.eclipse.persistence.queries.SQLCall;

/**
 * INTERNAL:
 * A SELECT that is used in a DELETE or UPDATE statement, together with the position of its own WHERE clause.
 * <p>
 * The SQL is never searched for the clause: names, literals and sub-selects may contain the keyword too, and a clause
 * that isn't found would make the statement modify all rows. An instance can't be created if the position isn't known.
 *
 * @param call the call that selects the rows
 * @param whereIndex the index of " WHERE " in the SQL of the call, or {@link #NO_WHERE_CLAUSE}
 * @see SQLSelectStatement#buildCallForModifyAll
 */
public record SQLSelectCallForModifyAll(SQLCall call, int whereIndex) implements Serializable {

    /** The index for SQL that has no WHERE clause. */
    public static final int NO_WHERE_CLAUSE = -1;

    static final String WHERE = " WHERE ";

    /**
     * @throws IllegalStateException if there is no WHERE clause at the index
     */
    public SQLSelectCallForModifyAll {
        if (whereIndex != NO_WHERE_CLAUSE && (whereIndex <= 0 || !call.getSQLString().startsWith(WHERE, whereIndex))) {
            throw new IllegalStateException("The position of the WHERE clause is not known, the query could modify all rows: " + call.getSQLString());
        }
    }

    public boolean hasWhereClause() {
        return whereIndex != NO_WHERE_CLAUSE;
    }

    /**
     * Print only the WHERE clause, and add its parameters to the target call.
     * @return false if there is no WHERE clause
     */
    boolean writeWhere(Writer writer, SQLCall target) throws IOException {
        if (!hasWhereClause()) {
            return false;
        }
        writer.write(call.getSQLString().substring(whereIndex));
        addParametersTo(target);
        return true;
    }

    /**
     * Print the whole SELECT, joined to the table being modified, and add its parameters to the target call.
     * Examples:
     *   table alias provided: AND t0.EMP_ID = EMPLOYEE.EMP_ID
     *   table alias not provided: AND EMP_ID = EMPLOYEE.EMP_ID
     * @param tableAlias alias of the selected table, may be null
     * @param selectedFields fields of the selected table
     * @param tableFields fields of the table being modified, each corresponds to a selected field
     */
    void writeSelect(Writer writer, String tableAlias, Collection<DatabaseField> selectedFields, DatabaseTable table,
                     Collection<DatabaseField> tableFields, SQLCall target, DatasourcePlatform platform) throws IOException {
        writer.write(call.getSQLString());

        String separator = hasWhereClause() ? " AND " : WHERE;
        Iterator<DatabaseField> selected = selectedFields.iterator();
        for (DatabaseField tableField : tableFields) {
            writer.write(separator);
            separator = " AND ";
            if (tableAlias != null) {
                writer.write(tableAlias);
                writer.write('.');
            }
            writer.write(selected.next().getNameDelimited(platform));
            writer.write(" = ");
            writer.write(table.getQualifiedNameDelimited(platform));
            writer.write('.');
            writer.write(tableField.getNameDelimited(platform));
        }

        addParametersTo(target);
    }

    private void addParametersTo(SQLCall target) {
        target.getParameters().addAll(call.getParameters());
        target.getParameterTypes().addAll(call.getParameterTypes());
        target.getParameterBindings().addAll(call.getParameterBindings());
    }
}
