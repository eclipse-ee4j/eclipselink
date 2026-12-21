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

/**
 * INTERNAL:
 * Finds the WHERE clause of a generated SELECT statement.
 */
final class SQLWhereClauseFinder {

    private static final String WHERE = " WHERE ";

    private SQLWhereClauseFinder() {
    }

    /**
     * Return the index of " WHERE " of the statement itself, or -1 if it has none.
     * Sub-selects, for instance in the ON clause of a join, literals and delimited names are skipped.
     */
    static int indexOfWhere(String sql) {
        int depth = 0;
        for (int i = 0; i < sql.length(); i++) {
            char c = sql.charAt(i);
            if (c == '\'' || c == '"' || c == '`') {
                // A doubled quote inside is skipped as two adjacent quoted parts.
                int end = sql.indexOf(c, i + 1);
                if (end < 0) {
                    return -1;
                }
                i = end;
            } else if (c == '(') {
                depth++;
            } else if (c == ')') {
                depth--;
            } else if (c == ' ' && depth == 0 && sql.regionMatches(true, i, WHERE, 0, WHERE.length())) {
                return i;
            }
        }
        return -1;
    }
}
