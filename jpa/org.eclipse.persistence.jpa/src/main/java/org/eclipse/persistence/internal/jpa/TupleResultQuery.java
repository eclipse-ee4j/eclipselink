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

import java.io.Serial;

import org.eclipse.persistence.queries.ResultSetMappingQuery;
import org.eclipse.persistence.queries.SQLResultSetMapping;
import org.eclipse.persistence.sessions.DatabaseRecord;

/** A native query with the result class {@link Tuple}. The core can't refer to it, the API is optional there. */
final class TupleResultQuery extends ResultSetMappingQuery {

    @Serial
    private static final long serialVersionUID = 1L;

    @Override
    protected SQLResultSetMapping buildResultSetMappingForResultClass(DatabaseRecord row) {
        return TupleColumnsResult.createMapping();
    }
}
