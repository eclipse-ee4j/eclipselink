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
package org.eclipse.persistence.queries;

import java.util.List;

import org.eclipse.persistence.sessions.DatabaseRecord;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ResultSetMappingQueryTest {

    /** PostgreSQL has rows without columns, such as SELECT FROM (VALUES (1)) AS t(i). */
    @Test
    void rowWithoutColumnsIsAnEmptyArray() {
        for (Class<?> type : List.of(Object.class, Object[].class)) {
            ResultSetMappingQuery query = new ResultSetMappingQuery();
            query.setResultClass(type);
            List<Object> rows = query.buildObjectsFromRecords(List.of(new DatabaseRecord()));
            assertEquals(1, rows.size());
            assertArrayEquals(new Object[0], (Object[]) rows.get(0));
        }
    }

    @Test
    void mappingAddedToCloneIsNotShared() {
        ResultSetMappingQuery query = new ResultSetMappingQuery();
        ((ResultSetMappingQuery) query.clone()).addSQLResultSetMapping(new SQLResultSetMapping("added"));
        assertTrue(query.getSQLResultSetMappings().isEmpty());
        assertTrue(query.getSQLResultSetMappingNames().isEmpty());
    }
}
