/*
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
//     07/16/2009-2.0 Guy Pelletier
//       - 277039: JPA 2.0 Cache Usage Settings
package org.eclipse.persistence.queries;

import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.exceptions.DatabaseException;
import org.eclipse.persistence.exceptions.OptimisticLockException;
import org.eclipse.persistence.exceptions.ValidationException;
import org.eclipse.persistence.expressions.Expression;
import org.eclipse.persistence.expressions.ExpressionBuilder;
import org.eclipse.persistence.expressions.ExpressionOperator;
import org.eclipse.persistence.internal.expressions.ExpressionIterator;
import org.eclipse.persistence.internal.expressions.FieldExpression;
import org.eclipse.persistence.internal.expressions.QueryKeyExpression;
import org.eclipse.persistence.internal.expressions.RelationExpression;
import org.eclipse.persistence.internal.helper.DatabaseField;
import org.eclipse.persistence.internal.queries.DatabaseQueryMechanism;
import org.eclipse.persistence.internal.queries.ExpressionQueryMechanism;
import org.eclipse.persistence.internal.sessions.AbstractRecord;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.internal.sessions.UnitOfWorkImpl;
import org.eclipse.persistence.mappings.DatabaseMapping;
import org.eclipse.persistence.mappings.OneToOneMapping;
import org.eclipse.persistence.mappings.querykeys.DirectQueryKey;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * PUBLIC:
 * Query used to perform a bulk delete using the expression framework.
 *
 * @author Andrei Ilitchev
 * @since August 18, 2005
 */
public abstract class ModifyAllQuery extends ModifyQuery {

    /**
     * Owner ids read before the statement runs, while its bindings still name the rows it will change.
     * Commit must not ask the cache again: the caller may have reused the parameter list, and a delete
     * has already removed the rows.
     */
    private transient Expression invalidationById;
    private transient Set<Object> affectedOwnerIds;
    private transient String affectedOwnerAttribute;
    private transient boolean affectedOwnersRead;

    /** Cache usage flags */
    public static final int NO_CACHE = 0;
    public static final int INVALIDATE_CACHE = 1;

    private int m_cacheUsage = INVALIDATE_CACHE;

    protected Class<?> referenceClass;
    protected String referenceClassName;

    /** Number of modified objects */
    protected transient Integer result;

    /** Indicates whether execution should be deferred in UOW */
    private boolean shouldDeferExecutionInUOW;

    /** Provide a default builder so that it's easier to be consistent */
    protected ExpressionBuilder defaultBuilder;

    /** Indicates whether the query was prepared so that it will execute using temp storage */
    protected boolean isPreparedUsingTempStorage;

    /**
     * PUBLIC:
     */
    protected ModifyAllQuery() {
        super();
        shouldDeferExecutionInUOW = true;
    }

    /**
     * PUBLIC:
     * Create a new update all query for the class specified.
     */
    protected ModifyAllQuery(Class<?> referenceClass) {
        this();
        setReferenceClass(referenceClass);
    }

    /**
     * PUBLIC:
     * Create a new update all query for the class and the selection criteria
     * specified.
     */
    protected ModifyAllQuery(Class<?> referenceClass, Expression selectionCriteria) {
        this();
        setReferenceClass(referenceClass);
        setSelectionCriteria(selectionCriteria);
    }

    /**
     * PUBLIC:
     * Return true if this is a modify all query.
     */
    @Override
    public boolean isModifyAllQuery() {
        return true;
    }

    /**
     * INTERNAL:
     */
    public void setIsPreparedUsingTempStorage(boolean isPreparedUsingTempStorage) {
        this.isPreparedUsingTempStorage = isPreparedUsingTempStorage;
    }

    /**
     * INTERNAL:
     */
    public boolean isPreparedUsingTempStorage() {
        return isPreparedUsingTempStorage;
    }

    /**
     * INTERNAL
     * Used to give the subclasses opportunity to copy aspects of the cloned query
     * to the original query.  The clones of all the ModifyAllQueries will be added to modifyAllQueries for validation.
     */
    @Override
    protected void clonedQueryExecutionComplete(DatabaseQuery query, AbstractSession session) {
        super.clonedQueryExecutionComplete(query, session);

        if (session.isUnitOfWork()) {
            ((UnitOfWorkImpl)session).storeModifyAllQuery(query);
        }
    }

    /**
     * INTERNAL:
     * Override query execution where Session is a UnitOfWork.
     * <p>
     * If there are objects in the cache return the results of the cache lookup.
     *
     * @param unitOfWork - the session in which the receiver will be executed.
     * @param translationRow - the arguments
     * @exception  DatabaseException - an error has occurred on the database.
     * @exception  OptimisticLockException - an error has occurred using the optimistic lock feature.
     * @return An object, the result of executing the query.
     */
    @Override
    public Object executeInUnitOfWork(UnitOfWorkImpl unitOfWork, AbstractRecord translationRow) throws DatabaseException, OptimisticLockException {
        if (unitOfWork.isNestedUnitOfWork()) {
            throw ValidationException.nestedUOWNotSupportedForModifyAllQuery();
        }

        //Bug4607551  For UpdateAllQuery, if deferred, add the original query with a translation row to the deferredUpdateAllQueries for execution.
        //No action for non-deferred.  Later on the clones of all the UpdateAllQuery's will be added to modifyAllQueries for validation.
        if(shouldDeferExecutionInUOW()) {
            unitOfWork.storeDeferredModifyAllQuery(this, translationRow);
            result = null;
        } else {
            if(!unitOfWork.isInTransaction()) {
                unitOfWork.beginEarlyTransaction();
            }
            unitOfWork.setWasNonObjectLevelModifyQueryExecuted(true);
            result = (Integer)super.executeInUnitOfWork(unitOfWork, translationRow);
        }
        return result;
    }

    /**
     * PUBLIC:
     * Return the cache usage for this query.
     */
    public int getCacheUsage() {
        return m_cacheUsage;
    }

    /**
     * PUBLIC:
     * Get the expression builder which should be used for this query.
     * This expression builder should be used to build all expressions used by this query.
     */
    public ExpressionBuilder getExpressionBuilder() {
        if (defaultBuilder == null) {
            initializeDefaultBuilder();
        }

        return defaultBuilder;
    }

    /**
     * INTERNAL
     * Sets the default expression builder for this query.
     */
    public void setExpressionBuilder(ExpressionBuilder builder) {
        this.defaultBuilder = builder;
    }

    /**
     * INTERNAL:
     * Return the name of the reference class of the query.
     * Used by the Mapping Workbench to avoid classpath dependencies
     */
    @Override
    public String getReferenceClassName() {
        if ((referenceClassName == null) && (referenceClass != null)) {
            referenceClassName = referenceClass.getName();
        }
        return referenceClassName;
    }

    /**
     * PUBLIC:
     * Return the reference class for this query.
     */
    @Override
    public Class<?> getReferenceClass() {
        return referenceClass;
    }

    /**
     * Read the owner ids before the statement runs. A later delete no longer has those rows,
     * and the caller can replace a parameter list as soon as execute returns.
     * Leaves the ids unset when they cannot be established. Invalidation then keeps the old path.
     */
    void readAffectedOwnerIds() {
        if (affectedOwnersRead) {
            return;
        }
        affectedOwnersRead = true;
        if (!(getSession() instanceof UnitOfWorkImpl unitOfWork)) {
            return;
        }
        AbstractRecord translationRow = getTranslationRow();
        ClassDescriptor descriptor = unitOfWork.getDescriptor(getReferenceClass());
        if (descriptor == null || descriptor.getPrimaryKeyFields() == null
                || descriptor.getPrimaryKeyFields().size() != 1
                || !(getSelectionCriteria() instanceof RelationExpression relation)
                || !relation.getSecondChild().isValueExpression()) {
            return;
        }
        int selector = relation.getOperator() == null ? 0 : relation.getOperator().getSelector();
        if (selector != ExpressionOperator.Equal && selector != ExpressionOperator.In) {
            return;
        }
        if (!canRecheckAfterExecute(relation, descriptor)) {
            return;
        }
        if (this instanceof UpdateAllQuery update && !leavesPredicateUnchanged(update, descriptor, relation)) {
            return;
        }
        DatabaseField primaryKey = descriptor.getPrimaryKeyFields().get(0);
        DatabaseMapping id = descriptor.getObjectBuilder().getMappingForField(primaryKey);
        if (id == null || !id.isAbstractDirectMapping()) {
            return;
        }
        try {
            ReportQuery keys = new ReportQuery(getReferenceClass(), (Expression) getSelectionCriteria().clone());
            keys.retrievePrimaryKeys();
            keys.setShouldMaintainCache(false);
            keys.dontCheckCache();
            Object raw = unitOfWork.executeQuery(keys, translationRow);
            if (!(raw instanceof List<?> rows)) {
                return;
            }
            Set<Object> ids = new HashSet<>();
            for (Object row : rows) {
                if (!(row instanceof ReportQueryResult reportRow)) {
                    return;
                }
                Object value = singleId(reportRow.getId());
                if (value == null) {
                    return;
                }
                ids.add(value);
            }
            affectedOwnerIds = ids;
            affectedOwnerAttribute = id.getAttributeName();
        } catch (RuntimeException notSafe) {
            affectedOwnerIds = null;
            affectedOwnerAttribute = null;
        }
    }

    /**
     * Keep the ids only when the statement changed exactly those owners.
     */
    void bindAffectedOwnerIds() {
        if (affectedOwnerIds == null || affectedOwnerAttribute == null || result == null
                || result.intValue() != affectedOwnerIds.size() || result.intValue() < 1) {
            return;
        }
        invalidationById = new ExpressionBuilder(getReferenceClass()).get(affectedOwnerAttribute).in(affectedOwnerIds);
    }

    private static Object singleId(Object id) {
        if (id instanceof org.eclipse.persistence.internal.identitymaps.CacheId cacheId
                && cacheId.getPrimaryKey() != null && cacheId.getPrimaryKey().length == 1) {
            return cacheId.getPrimaryKey()[0];
        }
        if (id instanceof List<?> values && values.size() == 1) {
            return values.get(0);
        }
        return id;
    }

    /** A relationship or an entity membership cannot be rechecked after execute returns. */
    private static boolean canRecheckAfterExecute(RelationExpression relation, ClassDescriptor descriptor) {
        if (relation.getFirstChild().isExpressionBuilder()) {
            return true;
        }
        if (!(relation.getFirstChild() instanceof QueryKeyExpression key)
                || key.getBaseExpression() == null || !key.getBaseExpression().isExpressionBuilder()) {
            return false;
        }
        if (descriptor.getQueryKeyNamed(key.getName()) instanceof DirectQueryKey direct
                && descriptor.getForeignKeyValuesForCaching() != null
                && descriptor.getForeignKeyValuesForCaching().contains(direct.getField())) {
            return true;
        }
        DatabaseMapping mapping = mappingFor(key, descriptor);
        return mapping != null && mapping.isForeignReferenceMapping();
    }

    private static boolean leavesPredicateUnchanged(UpdateAllQuery update, ClassDescriptor descriptor, RelationExpression relation) {
        if (update.getUpdateClauses() == null) {
            return false;
        }
        Set<DatabaseField> foreignKeys = descriptor.getForeignKeyValuesForCaching();
        for (Object assignment : update.getUpdateClauses().keySet()) {
            DatabaseMapping mapping = null;
            if (assignment instanceof String name) {
                mapping = descriptor.getObjectBuilder().getMappingForAttributeName(name);
            } else if (assignment instanceof QueryKeyExpression attribute
                    && attribute.getBaseExpression() != null && attribute.getBaseExpression().isExpressionBuilder()) {
                mapping = mappingFor(attribute, descriptor);
            }
            if (mapping == null || mapping.isPrimaryKeyMapping()
                    || (foreignKeys != null && mapping.getField() != null && foreignKeys.contains(mapping.getField()))) {
                return false;
            }
            if (relation.getFirstChild() instanceof QueryKeyExpression key && key.getName().equals(mapping.getAttributeName())) {
                return false;
            }
        }
        return true;
    }

    /**
     * INTERNAL:
     * Invalid the cache, that is, those objects in the cache that were affected
     * by the query.
     */
    protected void invalidateCache() {
        if(result != null && result == 0) {
            // no rows modified in the db - nothing to invalidate
            return;
        }
        // The execution pass still has the unit of work as its session. Commit points the same
        // clone at the shared cache, which is the invalidation that must use the captured ids.
        if (invalidationById != null && getSession() != null && !getSession().isUnitOfWork()) {
            getSession().getIdentityMapAccessor().invalidateObjects(invalidationById, getReferenceClass(),
                    new org.eclipse.persistence.sessions.DatabaseRecord(), true);
            return;
        }
        if (selectionCriteriaUsesUncachedRelationship()) {
            // The protected shared copy does not store that relationship, so in-memory
            // conform sees a null reference and would leave the updated owner cached.
            getSession().getIdentityMapAccessor().invalidateObjects(null, getReferenceClass(), getTranslationRow(), true);
            return;
        }
        getSession().getIdentityMapAccessor().invalidateObjects(getSelectionCriteria(), getReferenceClass(), getTranslationRow(), true);
    }

    /**
     * True when this predicate navigates a relationship the protected cache does not keep on the entity.
     * Those foreign keys live on the cache key, not on the cached instance.
     */
    private boolean selectionCriteriaUsesUncachedRelationship() {
        Expression selectionCriteria = getSelectionCriteria();
        if (selectionCriteria == null || getSession() == null) {
            return false;
        }
        ClassDescriptor descriptor = getSession().getDescriptor(getReferenceClass());
        if (descriptor == null || !descriptor.isProtectedIsolation()) {
            return false;
        }
        ExpressionBuilder builder = selectionCriteria.getBuilder();
        if (builder != null && builder.getSession() == null) {
            builder.setSession(getSession().getRootSession(null));
            builder.setQueryClass(descriptor.getJavaClass());
        }
        final boolean[] navigates = { false };
        final Set<DatabaseField> foreignKeys = descriptor.getForeignKeyValuesForCaching();
        try {
            selectionCriteria.iterateOn(new ExpressionIterator<Void>() {
                @Override
                public void iterate(Expression each) {
                    if (navigates[0]) {
                        return;
                    }
                    if (each.isQueryKeyExpression()) {
                        QueryKeyExpression key = (QueryKeyExpression) each;
                        DatabaseMapping mapping = mappingFor(key, descriptor);
                        if (mapping != null && mapping.isForeignReferenceMapping() && !mapping.isCacheable()) {
                            // Only a top-level IN on that foreign key can be answered from the cache key.
                            if (!isDirectInOf(selectionCriteria, key) || !answersFromProtectedForeignKey(key, mapping)) {
                                navigates[0] = true;
                            }
                        }
                    } else if (each.isFieldExpression() && foreignKeys != null) {
                        DatabaseField field = ((FieldExpression) each).getField();
                        if (field != null && foreignKeys.contains(field)) {
                            DatabaseMapping mapping = descriptor.getObjectBuilder().getMappingForField(field);
                            navigates[0] = mapping == null || !mapping.isAbstractDirectMapping();
                        }
                    }
                }

                @Override
                public boolean shouldIterateOverSubSelects() {
                    return true;
                }
            });
        } catch (RuntimeException notQueryableInMemory) {
            // A relationship already found must not fall through to in-memory conform.
            // A walk that fails before that cannot be conformed either.
            return true;
        }
        return navigates[0];
    }

    private static DatabaseMapping mappingFor(QueryKeyExpression key, ClassDescriptor descriptor) {
        DatabaseMapping mapping = null;
        try {
            mapping = key.getMapping();
        } catch (RuntimeException unavailable) {
            mapping = null;
        }
        if (mapping == null) {
            Expression base = key.getBaseExpression();
            if (base != null && base.isExpressionBuilder()) {
                mapping = descriptor.getObjectBuilder().getMappingForAttributeName(key.getName());
            }
        }
        return mapping;
    }

    /**
     * True when the whole predicate is {@code key IN ...}. Equality, a range, and
     * {@code key.id} still go through class invalidation.
     */
    private static boolean isDirectInOf(Expression selectionCriteria, QueryKeyExpression key) {
        if (!(selectionCriteria instanceof RelationExpression relation) || relation.getFirstChild() != key) {
            return false;
        }
        ExpressionOperator operator = relation.getOperator();
        return operator != null && operator.getSelector() == ExpressionOperator.In;
    }

    /**
     * True only when the cache key holds the target's id for this root reference.
     */
    private static boolean answersFromProtectedForeignKey(QueryKeyExpression key, DatabaseMapping mapping) {
        Expression base = key.getBaseExpression();
        if (base == null || !base.isExpressionBuilder()) {
            return false;
        }
        if (!(mapping instanceof OneToOneMapping oneToOne) || !oneToOne.isForeignKeyRelationship()) {
            return false;
        }
        Map<DatabaseField, DatabaseField> sourceToTarget = oneToOne.getSourceToTargetKeyFields();
        if (sourceToTarget.size() != 1) {
            return false;
        }
        DatabaseField targetField = sourceToTarget.values().iterator().next();
        if (targetField == null || oneToOne.getReferenceDescriptor() == null) {
            return false;
        }
        List<DatabaseField> primaryKeys = oneToOne.getReferenceDescriptor().getPrimaryKeyFields();
        return primaryKeys != null && primaryKeys.size() == 1 && targetField.equals(primaryKeys.get(0));
    }

    /**
     * INTERNAL:
     * After execution we need to merge the changes into the shared cache,
     * unless the query has been tagged to bypass on the store.
     */
    public void mergeChangesIntoSharedCache() {
        if (shouldInvalidateCache() && ! shouldStoreBypassCache()) {
            invalidateCache();
        }
    }

    /**
     * PUBLIC:
     * Set the level of cache support for this query, either NONE or INVALIDATE.
     */
    public void setCacheUsage(int cacheUsage) {
        m_cacheUsage = cacheUsage;
    }

    /**
     * PUBLIC:
     * Set the reference class this query.
     */
    public void setReferenceClass(Class<?> referenceClass) {
        if (this.referenceClass != referenceClass) {
            setIsPrepared(false);
        }
        this.referenceClass = referenceClass;
    }

    /**
     * INTERNAL:
     * Set the class name of the reference class of this query.
     * Used by the Mapping Workbench to avoid classpath dependencies.
     */
    public void setReferenceClassName(String className) {
        referenceClassName = className;
    }

    /**
     * PUBLIC:
     * Set a flag indicating whether execution should be deferred in UOW until commit.
     */
    public void setShouldDeferExecutionInUOW(boolean shouldDeferExecutionInUOW) {
        this.shouldDeferExecutionInUOW = shouldDeferExecutionInUOW;
    }

    /**
     * PUBLIC:
     * Indicates whether execution should be deferred in UOW until commit.
     */
    public boolean shouldDeferExecutionInUOW() {
        return shouldDeferExecutionInUOW;
    }

    /**
     * INTERNAL:
     */
    protected boolean shouldInvalidateCache() {
        return m_cacheUsage == INVALIDATE_CACHE;
    }

    /**
     * INTERNAL:
     * Initialize the expression builder which should be used for this query. If
     * there is a where clause, use its expression builder, otherwise
     * generate one and cache it. This helps avoid unnecessary rebuilds.
     */
    protected void initializeDefaultBuilder() {
        initializeQuerySpecificDefaultBuilder();
        if(defaultBuilder == null) {
            defaultBuilder = new ExpressionBuilder();
        }
    }

    /**
     * INTERNAL:
     * Initialize the expression builder which should be used for this query. If
     * there is a where clause, use its expression builder.
     * If after this method defaultBuilder is still null,
     * then initializeDefaultBuilder method will generate and cache it.
     */
    protected void initializeQuerySpecificDefaultBuilder() {
        DatabaseQueryMechanism mech = getQueryMechanism();
        if (mech.isExpressionQueryMechanism() && ((ExpressionQueryMechanism)mech).getExpressionBuilder() != null) {
            this.defaultBuilder = ((ExpressionQueryMechanism)mech).getExpressionBuilder();
        }
    }
}
