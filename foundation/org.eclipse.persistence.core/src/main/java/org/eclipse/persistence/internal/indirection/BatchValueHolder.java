/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation.
 * Copyright (c) 1998, 2023 Oracle and/or its affiliates. All rights reserved.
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
package org.eclipse.persistence.internal.indirection;

import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.exceptions.EclipseLinkException;
import org.eclipse.persistence.internal.helper.Helper;
import org.eclipse.persistence.internal.identitymaps.CacheKey;
import org.eclipse.persistence.internal.queries.ContainerPolicy;
import org.eclipse.persistence.internal.sessions.AbstractRecord;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.internal.sessions.UnitOfWorkImpl;
import org.eclipse.persistence.mappings.ForeignReferenceMapping;
import org.eclipse.persistence.queries.BatchFetchPolicy;
import org.eclipse.persistence.queries.ObjectLevelReadQuery;
import org.eclipse.persistence.queries.ReadQuery;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * BatchValueHolder is used by the mappings that use indirection when using query optimization (batch reading).
 * This value holder is different from QueryBasedValueHolder in that its value must be extracted from one of the
 * results return by the query, not the entire result.
 * The query is also shared by all other value holders within the batch and it must be ensured that the query is only
 * executed once.  Concurrency must also be maintained across all of the value holders in the batch.
 */
public class BatchValueHolder<T> extends QueryBasedValueHolder<T> {
    private static final long serialVersionUID = -4955294616212586177L;
    private static final String IN_BATCH_STATE_PROPERTY = BatchValueHolder.class.getName() + ".inBatchState";
    /** Set on batch queries, so that the nested batches know which query they belong to, and their place in it. */
    private static final String BATCH_PATH_PROPERTY = BatchValueHolder.class.getName() + ".batchPath";

    protected transient ForeignReferenceMapping mapping;
    protected transient ObjectLevelReadQuery originalQuery;
    protected transient CacheKey parentCacheKey;
    private transient BatchReads.Path batchPath;

    /**
     * Initialize the query-based value holder.
     * @param query The query that returns the object when executed.
     * @param row The row representation of the object.
     * @param mapping The mapping that is uses batch reading.
     */
    public BatchValueHolder(ReadQuery query, AbstractRecord row, ForeignReferenceMapping mapping, ObjectLevelReadQuery originalQuery, CacheKey parentCacheKey) {
        super(query, row, originalQuery.getSession());
        this.mapping = mapping;
        this.originalQuery = originalQuery;
        this.parentCacheKey = parentCacheKey;
        this.batchPath = originalQuery.getProperty(BATCH_PATH_PROPERTY) instanceof BatchReads.Path parent
                ? parent.append(mapping) : new BatchReads.Path(originalQuery.getQueryId(), List.of(mapping));
    }

    protected ForeignReferenceMapping getMapping() {
        return mapping;
    }

    @Override
    public ReadQuery getQueryForIndependentInstantiation() {
        return mapping.getSelectionQuery();
    }

    /**
     * Instantiate the object by having the mapping extract its value from the query.
     * Concurrency must be maintained across all of the value holders,
     * since they all share the same query, the extractResultFromBatchQuery method must be synchronized.
     */
    @Override
    @SuppressWarnings({"unchecked"})
    protected T instantiate(AbstractSession session) throws EclipseLinkException {
        return (T) this.mapping.extractResultFromBatchQuery(this.query, this.parentCacheKey, this.row, session, this.originalQuery);
    }

    /**
     * Triggers UnitOfWork valueholders directly without triggering the wrapped
     * valueholder (this).
     * <p>
     * When in transaction and/or for pessimistic locking the
     * UnitOfWorkValueHolder needs to be triggered directly without triggering
     * the wrapped valueholder. However only the wrapped valueholder knows how
     * to trigger the indirection, i.e. it may be a batchValueHolder, and it
     * stores all the info like the row and the query. Note: This method is not
     * thread-safe. It must be used in a synchronized manner.
     * The batch value holder must use a batch query relative to the unit of work,
     * as the batch is local to the unit of work.
     */
    @Override
    @SuppressWarnings({"unchecked"})
    public T instantiateForUnitOfWorkValueHolder(UnitOfWorkValueHolder<T> unitOfWorkValueHolder) {
        UnitOfWorkImpl unitOfWork = unitOfWorkValueHolder.getUnitOfWork();
        // Detached owners have a batch of their own, because the objects it reads are detached.
        boolean detached = unitOfWorkValueHolder.isDetachedOnInstantiation();
        Map<ReadQuery, ReadQuery> batchQueries = detached ? unitOfWork.getDetachedBatchQueries() : unitOfWork.getBatchQueries();
        ReadQuery localQuery = batchQueries.get(this.query);
        if (localQuery == null) {
            localQuery = (ReadQuery)this.query.clone();
            // Query cloning retains the batch results, but those objects belong to the original session.
            localQuery.setBatchObjects(null);
            if (this.originalQuery.getBatchFetchPolicy().isIN()) {
                localQuery.setProperty(IN_BATCH_STATE_PROPERTY, new INBatchState(this.originalQuery));
            }
            localQuery.setProperty(BATCH_PATH_PROPERTY, this.batchPath);
            batchQueries.put(this.query, localQuery);
        }
        BatchReads batchReads = unitOfWork.getBatchReads(this.batchPath.queryId());
        batchReads.prepare(localQuery, this.batchPath, detached, unitOfWork);
        boolean separate = detached && unitOfWork.hasEventManager() && unitOfWork.getEventManager().hasListeners();
        if (batchReads.hasSeparateRefresh() && (separate || !isBatchRead(localQuery, unitOfWork))) {
            // The separate read did not refresh the objects of the other owners. This read does, but it must not
            // discard changes that were made since then.
            unitOfWork.keepPendingChanges(localQuery);
        }
        if (separate) {
            // A listener can find objects of managed owners while the batch is read. They must stay managed.
            T value = instantiateIndependently(unitOfWork, localQuery);
            if (UnitOfWorkImpl.isRefreshing(localQuery)) {
                batchReads.addSeparateRefresh();
                unitOfWork.setHasSeparateRefresh();
            }
            return value;
        }
        ObjectLevelReadQuery localOriginalQuery = this.originalQuery;
        if (this.originalQuery.getBatchFetchPolicy().isIN()) {
            INBatchState state = (INBatchState)localQuery.getProperty(IN_BATCH_STATE_PROPERTY);
            state.update(this.originalQuery.getBatchFetchPolicy(), this.mapping);
            localOriginalQuery = state.originalQuery;
        }
        if (detached) {
            return instantiateDetached(localQuery, unitOfWork, localOriginalQuery);
        }
        T result = (T) this.mapping.extractResultFromBatchQuery(localQuery, this.parentCacheKey, this.row, unitOfWork, localOriginalQuery);
        // The batch keeps objects that were detached after it was read.
        return hasDetachedObject(result, unitOfWork) ? instantiateIndependently(unitOfWork, localQuery) : result;
    }

    /**
     * Return whether a read of this value does not execute the batch query.
     */
    private boolean isBatchRead(ReadQuery localQuery, UnitOfWorkImpl unitOfWork) {
        Map<Object, Object> batchObjects = localQuery.getBatchObjects();
        if (batchObjects == null || !this.originalQuery.getBatchFetchPolicy().isIN()) {
            return batchObjects != null;
        }
        Object key = this.mapping.getBatchKey(this.row, unitOfWork);
        return key == null || batchObjects.containsKey(key);
    }

    /**
     * Read the batch of the detached owners and detach everything it returns, not only the value of this owner.
     */
    @SuppressWarnings({"unchecked"})
    private T instantiateDetached(ReadQuery batchQuery, UnitOfWorkImpl unitOfWork, ObjectLevelReadQuery batchOriginalQuery) {
        return unitOfWork.loadDetached(this.mapping,
                () -> (T) this.mapping.extractResultFromBatchQuery(batchQuery, this.parentCacheKey, this.row, unitOfWork, batchOriginalQuery),
                value -> {
                    Map<Object, Object> batchObjects = batchQuery.getBatchObjects();
                    if (batchObjects == null) {
                        return Collections.singletonList(value);
                    }
                    List<Object> values = new ArrayList<>(batchObjects.values());
                    values.removeIf(each -> each == Helper.NULL_VALUE);
                    return values;
                });
    }

    /**
     * Read the value of this owner only, with the settings that the batch query took over from the original query.
     */
    @SuppressWarnings({"unchecked"})
    private T instantiateIndependently(UnitOfWorkImpl unitOfWork, ReadQuery localQuery) {
        if (this.mapping.isObjectReferenceMapping() && this.mapping.getBatchKey(this.row, unitOfWork) == null) {
            return null;
        }
        ReadQuery independentQuery = getQueryForIndependentInstantiation();
        if (independentQuery.shouldPrepare()) {
            independentQuery.checkPrepare(unitOfWork, this.row);
        }
        independentQuery = (ReadQuery) independentQuery.clone();
        independentQuery.setIsExecutionClone(true);
        // Objects that were read since the batch are not refreshed again, they can have pending changes.
        independentQuery.setQueryId(localQuery.getQueryId());
        independentQuery.setProperty(BATCH_PATH_PROPERTY, this.batchPath);
        if (independentQuery instanceof ObjectLevelReadQuery target && this.query instanceof ObjectLevelReadQuery batch) {
            target.setShouldRefreshIdentityMapResult(batch.shouldRefreshIdentityMapResult());
            target.setCascadePolicy(batch.getCascadePolicy());
            if (target.shouldMaintainCache()) {
                target.setShouldMaintainCache(batch.shouldMaintainCache());
            }
            if (batch.hasAsOfClause()) {
                target.setSelectionCriteria(target.getSelectionCriteria().clone());
                target.setAsOfClause(batch.getAsOfClause());
            }
            if (batch.getFetchGroup() != null) {
                target.setFetchGroup(batch.getFetchGroup());
            }
        }
        return (T) unitOfWork.executeQuery(independentQuery, this.row);
    }

    private boolean hasDetachedObject(Object result, UnitOfWorkImpl unitOfWork) {
        ClassDescriptor descriptor = this.mapping.getReferenceDescriptor();
        if (result == null || descriptor == null || descriptor.isAggregateDescriptor() || descriptor.isAggregateCollectionDescriptor()) {
            return false;
        }
        if (!this.mapping.isCollectionMapping()) {
            return isDetached(result, descriptor, unitOfWork);
        }
        ContainerPolicy containerPolicy = this.mapping.getContainerPolicy();
        for (Object iterator = containerPolicy.iteratorFor(result); containerPolicy.hasNext(iterator);) {
            if (isDetached(containerPolicy.next(iterator, unitOfWork), descriptor, unitOfWork)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isDetached(Object object, ClassDescriptor descriptor, UnitOfWorkImpl unitOfWork) {
        if (object == null) {
            return false;
        }
        Object implementation = descriptor.getObjectBuilder().unwrapObject(object, unitOfWork);
        return !unitOfWork.getCloneMapping().containsKey(implementation) && !unitOfWork.isClassReadOnly(implementation.getClass());
    }

    /** Keeps row consumption local while allowing a cursor to supply more source rows. */
    private static class INBatchState implements Serializable {
        private static final long serialVersionUID = 1L;

        private final ObjectLevelReadQuery originalQuery;
        private int rowCount;

        INBatchState(ObjectLevelReadQuery originalQuery) {
            this.originalQuery = (ObjectLevelReadQuery)originalQuery.clone();
            this.originalQuery.getBatchFetchPolicy().setDataResults(new ArrayList<>());
        }

        void update(BatchFetchPolicy sourcePolicy, ForeignReferenceMapping mapping) {
            List<AbstractRecord> rows = sourcePolicy.getAllDataResults(mapping);
            int size = rows.size();
            if (size > this.rowCount) {
                // Complete source rows retain the mapping's layout even after the original
                // session consumes a batch. Only append rows not yet seen by this UnitOfWork.
                this.originalQuery.getBatchFetchPolicy().getDataResults(mapping)
                        .addAll(rows.subList(this.rowCount, size));
                this.rowCount = size;
            }
        }
    }

    /**
     * INTERNAL:
     * Answers if this valueholder is easy to instantiate.
     * @return true if getValue() won't trigger a database read.
     */
    @Override
    public boolean isEasilyInstantiated() {
        return this.isInstantiated;
    }

    /**
     * Reset all the fields that are not needed after instantiation.
     */
    @Override
    protected void resetFields() {
        super.resetFields();
        this.mapping = null;
        this.originalQuery = null;
        this.batchPath = null;
    }

    protected void setMapping(ForeignReferenceMapping mapping) {
        this.mapping = mapping;
    }
}
