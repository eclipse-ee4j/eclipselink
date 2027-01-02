/*
 * Copyright (c) 2027 Contributors to the Eclipse Foundation. All rights reserved.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License v. 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0,
 * or the Eclipse Distribution License v. 1.0 which is available at
 * http://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: EPL-2.0 OR BSD-3-Clause
 */
package org.eclipse.persistence.internal.indirection;

import org.eclipse.persistence.internal.sessions.UnitOfWorkImpl;
import org.eclipse.persistence.mappings.DatabaseMapping;
import org.eclipse.persistence.queries.ReadQuery;

import java.io.Serial;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * INTERNAL:
 * The batches that belong to one query of a unit of work, including the nested ones. Detached owners have batches of
 * their own, so a relationship can be read by more than one batch query. All of them return the same managed objects,
 * and only the first one may refresh them, because they can have pending changes afterwards.
 */
public final class BatchReads {
    /** The ids of the batch queries that were executed first. An object is not refreshed again by the same id. */
    private final Map<Path, Long> queryIds = new HashMap<>();
    private boolean hasDetachedOwner;
    private boolean hasSeparateRefresh;

    /**
     * Set the id of a batch query before its execution.
     */
    void prepare(ReadQuery batchQuery, Path path, boolean detached, UnitOfWorkImpl unitOfWork) {
        this.hasDetachedOwner |= detached;
        if (batchQuery.getQueryId() == 0) {
            batchQuery.setQueryId(unitOfWork.getNextQueryId());
        }
        Long firstId = this.queryIds.putIfAbsent(path, batchQuery.getQueryId());
        if (firstId != null && this.hasDetachedOwner) {
            batchQuery.setQueryId(firstId);
        }
    }

    boolean hasSeparateRefresh() {
        return this.hasSeparateRefresh;
    }

    /**
     * A detached owner was refreshed with its own query, so the objects of the other owners are not refreshed yet.
     */
    void addSeparateRefresh() {
        this.hasSeparateRefresh = true;
    }

    /**
     * The place of a batch.
     * @param queryId the id of the query that was executed by the application, also for a nested batch
     * @param mappings the relationships from the result of that query to the batch
     */
    record Path(long queryId, List<DatabaseMapping> mappings) implements Serializable {
        Path append(DatabaseMapping mapping) {
            List<DatabaseMapping> path = new ArrayList<>(this.mappings);
            path.add(mapping);
            return new Path(this.queryId, path);
        }

        /**
         * A path is a property of a batch query, which has to be serializable. It is only used in the unit of work that
         * executes the query, so the serialized query does not contain it.
         */
        @Serial
        private Object writeReplace() {
            return null;
        }
    }
}
