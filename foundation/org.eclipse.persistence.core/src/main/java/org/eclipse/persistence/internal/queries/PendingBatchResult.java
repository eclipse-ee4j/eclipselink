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

// Contributors:
//     09/27/2026 - Andreas Lemmer
//       - 2885: build batch fetched objects on demand to avoid a StackOverflowError
package org.eclipse.persistence.internal.queries;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

import org.eclipse.persistence.internal.descriptors.ObjectBuilder;
import org.eclipse.persistence.internal.identitymaps.CacheKey;
import org.eclipse.persistence.internal.sessions.AbstractRecord;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.queries.ReadAllQuery;

/**
 * INTERNAL:
 * Rows selected by a batch fetch query whose objects have not been built yet.
 * <p>
 * Building every object of a batch as soon as it was selected made eager batch fetching
 * in both directions of a relationship recurse once per object: building the first object
 * of a batch fetched the next batch and built its first object, and so on, until the stack
 * overflowed. Objects are therefore only built when a source object asks for them.
 *
 * @see org.eclipse.persistence.mappings.ForeignReferenceMapping#extractResultFromBatchQuery
 */
public class PendingBatchResult {
    /** The executed query, it still holds the state (e.g. nested batch data results) needed to build the objects. */
    private final ReadAllQuery query;
    /** The session the query was executed on. */
    private final AbstractSession session;
    private final List<AbstractRecord> rows;
    private final CacheKey parentCacheKey;
    /** The objects built for the source objects by their row, shared by the results of all source objects. */
    private final Map<AbstractRecord, Object> builtObjects;
    /** Set when the execution of the query is done or has failed, see {@link #getObjects()}. */
    private volatile boolean isExecuted;

    public PendingBatchResult(ReadAllQuery query, AbstractSession session, List<AbstractRecord> rows, CacheKey parentCacheKey) {
        // A listener may read the objects on another thread.
        this(query, session, rows, parentCacheKey, Collections.synchronizedMap(new IdentityHashMap<>()));
    }

    private PendingBatchResult(ReadAllQuery query, AbstractSession session, List<AbstractRecord> rows, CacheKey parentCacheKey, Map<AbstractRecord, Object> builtObjects) {
        this.query = query;
        this.session = session;
        this.rows = rows;
        this.parentCacheKey = parentCacheKey;
        this.builtObjects = builtObjects;
    }

    /**
     * Return a pending result for a subset of the rows, e.g. the rows of one source object.
     */
    public PendingBatchResult forRows(List<AbstractRecord> rows, CacheKey parentCacheKey) {
        return new PendingBatchResult(this.query, this.session, rows, parentCacheKey, this.builtObjects);
    }

    /**
     * Build the object of a row for its source object. The query must have its session.
     */
    public Object buildObject(AbstractRecord row) {
        Object object = this.query.getDescriptor().getObjectBuilder().buildObject(this.query, row);
        this.builtObjects.put(row, object);
        return object;
    }

    /**
     * The execution of the query is done or has failed, the objects are only built for the source objects from now on.
     */
    public void setIsExecuted() {
        this.isExecuted = true;
    }

    /**
     * Return the objects of all rows in the order of the rows, for a listener reading the result of the query.
     * <p>
     * During the execution they are built the same way as without deferring them. Later the rows may be outdated,
     * building their objects must not put them into the cache any more. The objects built for the source objects
     * are returned then.
     */
    public Collection<Object> getObjects() {
        return this.isExecuted ? getObjectsAfterExecution() : buildAllObjects();
    }

    @SuppressWarnings("unchecked")
    private Collection<Object> buildAllObjects() {
        Object container = this.query.getContainerPolicy().containerInstance(this.rows.size());
        return (Collection<Object>)this.query.getDescriptor().getObjectBuilder().buildObjectsInto(this.query, this.rows, container);
    }

    private Collection<Object> getObjectsAfterExecution() {
        ObjectBuilder builder = this.query.getDescriptor().getObjectBuilder();
        List<Object> objects = new ArrayList<>(this.rows.size());
        ReadAllQuery uncachedQuery = null;
        for (AbstractRecord row : this.rows) {
            // Duplicate rows may have been replaced with null.
            if (row == null) {
                continue;
            }
            Object object = this.builtObjects.get(row);
            if (object == null) {
                // No source object asked for it, e.g. because the source object was cached already.
                object = this.session.getIdentityMapAccessorInstance().getFromIdentityMap(
                        builder.extractPrimaryKeyFromRow(row, this.session), this.query.getReferenceClass(), this.query.getDescriptor());
            }
            if (object == null) {
                if (uncachedQuery == null) {
                    uncachedQuery = buildUncachedQuery();
                }
                object = builder.buildObject(uncachedQuery, row);
            }
            objects.add(object);
        }
        return objects;
    }

    /**
     * Return a query to build objects that are not put into the cache. It doesn't have the results of nested batch
     * queries, they may be outdated as well.
     */
    private ReadAllQuery buildUncachedQuery() {
        ReadAllQuery uncachedQuery = (ReadAllQuery)this.query.clone();
        uncachedQuery.setIsExecutionClone(true);
        uncachedQuery.setSession(this.session);
        uncachedQuery.setProperties(null);
        uncachedQuery.setPrefetchedCacheKeys(null);
        uncachedQuery.dontMaintainCache();
        uncachedQuery.getBatchFetchPolicy().setDataResults(new ArrayList<>(this.rows));
        return uncachedQuery;
    }

    public ReadAllQuery getQuery() {
        return query;
    }

    public AbstractSession getSession() {
        return session;
    }

    public List<AbstractRecord> getRows() {
        return rows;
    }

    public CacheKey getParentCacheKey() {
        return parentCacheKey;
    }
}
