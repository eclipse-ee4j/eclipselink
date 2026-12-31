/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation. All rights reserved.
 * Copyright (c) 1998, 2026 Oracle and/or its affiliates. All rights reserved.
 * Copyright (c) 1998, 2026 IBM Corporation. All rights reserved.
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
//      //     30/05/2012-2.4 Guy Pelletier
//       - 354678: Temp classloader is still being used during metadata processing
//     09 Jan 2013-2.5 Gordon Yorke
//       - 397772: JPA 2.1 Entity Graph Support
//     08/07/2016-2.7 Dalia Abo Sheasha
//       - 499335: Multiple embeddable fields can't reference same object
//     03/19/2018-2.7.2 Lukas Jungmann
//       - 413120: Nested Embeddable Null pointer
package org.eclipse.persistence.mappings;

import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.descriptors.DescriptorEventManager;
import org.eclipse.persistence.descriptors.DescriptorQueryManager;
import org.eclipse.persistence.descriptors.changetracking.ChangeTracker;
import org.eclipse.persistence.descriptors.changetracking.CollectionChangeTracker;
import org.eclipse.persistence.descriptors.copying.RecordCopyPolicy;
import org.eclipse.persistence.exceptions.DatabaseException;
import org.eclipse.persistence.exceptions.DescriptorException;
import org.eclipse.persistence.exceptions.OptimisticLockException;
import org.eclipse.persistence.exceptions.ValidationException;
import org.eclipse.persistence.expressions.Expression;
import org.eclipse.persistence.indirection.IndirectContainer;
import org.eclipse.persistence.internal.descriptors.DescriptorHelper;
import org.eclipse.persistence.internal.descriptors.DescriptorIterator;
import org.eclipse.persistence.internal.descriptors.ObjectBuilder;
import org.eclipse.persistence.internal.descriptors.OptimisticLockingPolicy;
import org.eclipse.persistence.internal.descriptors.changetracking.AggregateAttributeChangeListener;
import org.eclipse.persistence.internal.descriptors.changetracking.AttributeChangeListener;
import org.eclipse.persistence.internal.descriptors.changetracking.ObjectChangeListener;
import org.eclipse.persistence.internal.helper.IdentityHashSet;
import org.eclipse.persistence.internal.helper.TemporalValueCopy;
import org.eclipse.persistence.internal.identitymaps.CacheKey;
import org.eclipse.persistence.internal.indirection.UnitOfWorkValueHolder;
import org.eclipse.persistence.internal.queries.AttributeItem;
import org.eclipse.persistence.internal.queries.JoinedAttributeManager;
import org.eclipse.persistence.internal.security.PrivilegedAccessHelper;
import org.eclipse.persistence.internal.security.PrivilegedClassForName;
import org.eclipse.persistence.internal.sessions.AbstractRecord;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.internal.sessions.AggregateChangeRecord;
import org.eclipse.persistence.internal.sessions.ChangeRecord;
import org.eclipse.persistence.internal.sessions.DeferrableChangeRecord;
import org.eclipse.persistence.internal.sessions.MergeManager;
import org.eclipse.persistence.internal.sessions.DirectCollectionChangeRecord;
import org.eclipse.persistence.internal.sessions.ObjectChangeSet;
import org.eclipse.persistence.internal.sessions.RepeatableWriteUnitOfWork;
import org.eclipse.persistence.internal.sessions.UnitOfWorkChangeSet;
import org.eclipse.persistence.internal.sessions.UnitOfWorkImpl;
import org.eclipse.persistence.internal.sessions.remote.ObjectDescriptor;
import org.eclipse.persistence.mappings.foundation.AbstractDirectMapping;
import org.eclipse.persistence.queries.DeleteObjectQuery;
import org.eclipse.persistence.queries.FetchGroup;
import org.eclipse.persistence.queries.FetchGroupTracker;
import org.eclipse.persistence.queries.ObjectBuildingQuery;
import org.eclipse.persistence.queries.ObjectLevelModifyQuery;
import org.eclipse.persistence.queries.ObjectLevelReadQuery;
import org.eclipse.persistence.queries.QueryByExamplePolicy;
import org.eclipse.persistence.queries.WriteObjectQuery;
import org.eclipse.persistence.sessions.CopyGroup;
import org.eclipse.persistence.sessions.remote.DistributedSession;

import java.io.Serial;
import java.security.AccessController;
import java.security.PrivilegedActionException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * <b>Purpose</b>: Two objects can be considered to be related by aggregation if there is a strict
 * 1:1 relationship between the objects. This means that if the source (parent)object exists, then
 * the target (child or owned) object must exist. This class implements the behavior common to the
 * aggregate object and structure mappings.
 *
 * @author Sati
 * @since TopLink for Java 1.0
 */
public abstract class AggregateMapping extends DatabaseMapping {

    @Serial
    private static final long serialVersionUID = 8039303549072596186L;

    /** Stores a reference class */
    protected Class<?> referenceClass;
    protected String referenceClassName;

    /** The descriptor of the reference class */
    protected ClassDescriptor referenceDescriptor;

    /**
     * Indicates whether the mapping (or at least one of its nested mappings, at any nested depth)
     * references an entity.
     * To return true the mapping (or nested mapping) should be ForeignReferenceMapping with non-null and non-aggregate reference descriptor.
     * Lazily initialized.
     */
    protected Boolean hasNestedIdentityReference;

    /**
     * Default constructor.
     */
    protected AggregateMapping() {
        super();
        this.setWeight(WEIGHT_AGGREGATE);
    }

    /**
     * Make a copy of the sourceQuery for the attribute.
     */
    protected DeleteObjectQuery buildAggregateDeleteQuery(DeleteObjectQuery sourceQuery, Object sourceAttributeValue) {
        DeleteObjectQuery aggregateQuery = new DeleteObjectQuery();
        buildAggregateModifyQuery(sourceQuery, aggregateQuery, sourceAttributeValue);
        return aggregateQuery;
    }

    /**
     * Initialize the aggregate query with the settings from the source query.
     */
    protected void buildAggregateModifyQuery(ObjectLevelModifyQuery sourceQuery, ObjectLevelModifyQuery aggregateQuery, Object sourceAttributeValue) {
        // If we are map key mapping we can't build a backupAttributeValue
        // from a back up clone since a map key mapping does not map a field
        // on the source queries backup clone.
        if (sourceQuery.getSession().isUnitOfWork() && ! isMapKeyMapping()) {
            Object backupClone = sourceQuery.getBackupClone();
            Object backupAttributeValue = backupClone == null ? null : getAttributeValueFromBackupClone(backupClone);
            if (backupAttributeValue == null) {
                backupAttributeValue = getObjectBuilder(sourceAttributeValue, sourceQuery.getSession()).buildNewInstance();
            }

            aggregateQuery.setBackupClone(backupAttributeValue);
        }
        aggregateQuery.setCascadePolicy(sourceQuery.getCascadePolicy());
        aggregateQuery.setObject(sourceAttributeValue);
        aggregateQuery.setTranslationRow(sourceQuery.getTranslationRow());
        aggregateQuery.setSession(sourceQuery.getSession());
        aggregateQuery.setProperties(sourceQuery.getProperties());
    }

    /**
     * Make a copy of the sourceQuery for the attribute.
     */
    protected WriteObjectQuery buildAggregateWriteQuery(WriteObjectQuery sourceQuery, Object sourceAttributeValue) {
        WriteObjectQuery aggregateQuery = new WriteObjectQuery();
        buildAggregateModifyQuery(sourceQuery, aggregateQuery, sourceAttributeValue);
        return aggregateQuery;
    }

    /**
     * INTERNAL:
     * Clone the attribute from the clone and assign it to the backup.
     */
    @Override
    public void buildBackupClone(Object clone, Object backup, UnitOfWorkImpl unitOfWork) {
        Object attributeValue = getAttributeValueFromObject(clone);
        setAttributeValueInObject(backup, buildBackupClonePart(attributeValue, unitOfWork));
    }

    /**
     * INTERNAL:
     * Build and return a backup clone of the attribute.
     */
    protected Object buildBackupClonePart(Object attributeValue, UnitOfWorkImpl unitOfWork) {
        if (attributeValue == null) {
            return null;
        } else  if (attributeValue instanceof Record) {
            // Merge stays on buildClone. Backup shares non-mutable Date and Calendar components.
            return referenceDescriptor.getCopyPolicy().buildBackupClone(attributeValue, unitOfWork);
        }
        return getObjectBuilder(attributeValue, unitOfWork).buildBackupClone(attributeValue, unitOfWork);
    }

    /**
     * INTERNAL:
     * Clone the attribute from the original and assign it to the clone.
     */
    @Override
    public void buildClone(Object original, CacheKey cacheKey, Object clone, Integer refreshCascade, AbstractSession cloningSession) {
        Object attributeValue = getAttributeValueFromObject(original);
        setAttributeValueInObject(clone, buildClonePart(original, clone, cacheKey, attributeValue, refreshCascade, cloningSession));
    }

    /**
     * INTERNAL:
     * A combination of readFromRowIntoObject and buildClone.
     * <p>
     * buildClone assumes the attribute value exists on the original and can
     * simply be copied.
     * <p>
     * readFromRowIntoObject assumes that one is building an original.
     * <p>
     * Both of the above assumptions are false in this method, and actually
     * attempts to do both at the same time.
     * <p>
     * Extract value from the row and set the attribute to this value in the
     * working copy clone.
     * In order to bypass the shared cache when in transaction a UnitOfWork must
     * be able to populate working copies directly from the row.
     */
    @Override
    public void buildCloneFromRow(AbstractRecord databaseRow, JoinedAttributeManager joinManager, Object clone, CacheKey sharedCacheKey, ObjectBuildingQuery sourceQuery, UnitOfWorkImpl unitOfWork, AbstractSession executionSession) {
        // automatically returns a uow result from scratch that doesn't need cloning
        Object cloneAttributeValue = valueFromRow(databaseRow, joinManager, sourceQuery, sharedCacheKey, executionSession, true, null);
        setAttributeValueInObject(clone, cloneAttributeValue);
    }

    /**
     * INTERNAL:
     * Build and return a clone of the attribute.
     */
    protected Object buildClonePart(Object original, Object clone, CacheKey cacheKey, Object attributeValue, Integer refreshCascade, AbstractSession cloningSession) {
        return buildClonePart(attributeValue, clone, cacheKey, refreshCascade, cloningSession, cloningSession.isUnitOfWork() && ((UnitOfWorkImpl)cloningSession).isOriginalNewObject(original));
    }

    /**
     * INTERNAL:     * Build and return a clone of the attribute.
     */
    protected Object buildClonePart(Object attributeValue, Object clone, CacheKey parentCacheKey, Integer refreshCascade, AbstractSession cloningSession, boolean isNewObject) {
        if (attributeValue == null) {
            return null;
        }
        if (cloningSession.isUnitOfWork() && isNewObject) { // only true if cloningSession is UOW as this signature only exists in this mapping.
            ((UnitOfWorkImpl)cloningSession).addNewAggregate(attributeValue);
        }

        // Do not clone for read-only.
        if (cloningSession.isUnitOfWork() && cloningSession.isClassReadOnly(attributeValue.getClass())){
            return attributeValue;
        }

        return cloneAggregate(attributeValue, clone, parentCacheKey, refreshCascade, cloningSession);
    }

    Object cloneAggregate(Object attributeValue, Object clone, CacheKey parentCacheKey, Integer refreshCascade, AbstractSession cloningSession) {
        ObjectBuilder aggregateObjectBuilder = getObjectBuilder(attributeValue, cloningSession);

        // bug 2612602 as we are building the working copy make sure that we call to correct clone method.
        Object clonedAttributeValue = aggregateObjectBuilder.instantiateWorkingCopyClone(attributeValue, cloningSession);
        if (!(clonedAttributeValue instanceof Record)) {
            aggregateObjectBuilder.populateAttributesForClone(attributeValue, parentCacheKey, clonedAttributeValue, refreshCascade, cloningSession);
        }
        //also clone the fetch group reference if applied
        if (aggregateObjectBuilder.getDescriptor().hasFetchGroupManager()) {
            aggregateObjectBuilder.getDescriptor().getFetchGroupManager().copyAggregateFetchGroupInto(attributeValue, clonedAttributeValue, clone, cloningSession);
        }

        return clonedAttributeValue;
    }

    /**
     * INTERNAL:
     * Copy of the attribute of the object.
     * This is NOT used for unit of work but for templatizing an object.
     */
    @Override
    public void buildCopy(Object copy, Object original, CopyGroup group) {
        Object attributeValue = getAttributeValueFromObject(original);
        setAttributeValueInObject(copy, buildCopyOfAttributeValue(attributeValue, group));
    }

    /**
     * Copy of the attribute of the object.
     * This is NOT used for unit of work but for templatizing an object.
     */
    protected Object buildCopyOfAttributeValue(Object attributeValue, CopyGroup group) {
        if (attributeValue == null) {
            return null;
        }
        return getObjectBuilder(attributeValue, group.getSession()).copyObject(attributeValue, group);
    }

    /**
     * INTERNAL:
     * In case Query By Example is used, this method generates an expression from a attribute value pair.  Since
     * this is an Aggregate mapping, a recursive call is made to the buildExpressionFromExample method of
     * ObjectBuilder.
     */
    @Override
    public Expression buildExpression(Object queryObject, QueryByExamplePolicy policy, Expression expressionBuilder, Map processedObjects, AbstractSession session) {
        String attributeName = this.getAttributeName();
        Object attributeValue = this.getRealAttributeValueFromObject(queryObject, session);

        if (!policy.shouldIncludeInQuery(queryObject.getClass(), attributeName, attributeValue)) {
            //the attribute name and value pair is not to be included in the query.
            return null;
        }

        if (attributeValue == null) {
            //even though it is null, it is to be always included in the query
            Expression expression = expressionBuilder.get(attributeName);
            return policy.completeExpressionForNull(expression);
        }

        ObjectBuilder objectBuilder = getReferenceDescriptor().getObjectBuilder();
        return objectBuilder.buildExpressionFromExample(attributeValue, policy, expressionBuilder.get(attributeName), processedObjects, session);
    }

    /**
     * INTERNAL:
     * Build and return a new instance of the specified attribute.
     * This will be populated by a merge.
     */
    protected Object buildNewMergeInstanceOf(Object sourceAttributeValue, AbstractSession session) {
        return getObjectBuilder(sourceAttributeValue, session).buildNewInstance();
    }

    /*
     * INTERNAL:
     * Cascade perform delete through mappings that require the cascade
     */
//    public void cascadePerformDeleteIfRequired(Object object, UnitOfWork uow, Map visitedObjects){
        //objects referenced by this mapping are not registered as they have
        // no identity, this is a no-op.
//    }

    /*
     * INTERNAL:
     * Cascade registerNew for Create through mappings that require the cascade
     */
//    public void cascadeRegisterNewIfRequired(Object object, UnitOfWork uow, Map visitedObjects){
        //aggregate objects are not registered as they have no identity, this is a no-op.
//    }

    /**
     * INTERNAL:
     * Compare the attributes. Return true if they are alike.
     */
    protected boolean compareAttributeValues(Object attributeValue1, Object attributeValue2, AbstractSession session) {
        if ((attributeValue1 == null) && (attributeValue2 == null)) {
            return true;
        }
        if ((attributeValue1 == null) || (attributeValue2 == null)) {
            return false;
        }
        if (attributeValue1.getClass() != attributeValue2.getClass()) {
            return false;
        }
        return getObjectBuilder(attributeValue1, session).compareObjects(attributeValue1, attributeValue2, session);
    }

    /**
     * INTERNAL:
     * Compare the changes between two aggregates.
     * Return a change record holding the changes.
     */
    @Override
    public ChangeRecord compareForChange(Object clone, Object backup, ObjectChangeSet owner, AbstractSession session) {
        return compareAttributeValuesForChange(getAttributeValueFromObject(clone), owner.isNew() ? null : getAttributeValueFromObject(backup), owner, session);
    }

    private ChangeRecord compareAttributeValuesForChange(Object cloneAttribute, Object backupAttribute, ObjectChangeSet owner, AbstractSession session) {
        if (!owner.isNew()) {
            if ((cloneAttribute == null) && (backupAttribute == null)) {
                return null;// no change
            }
            if ((cloneAttribute != null) && (backupAttribute != null) && (!cloneAttribute.getClass().equals(backupAttribute.getClass()))) {
                backupAttribute = null;
            }
        }

        AggregateChangeRecord changeRecord = new AggregateChangeRecord(owner);
        changeRecord.setAttribute(getAttributeName());
        changeRecord.setMapping(this);
        changeRecord.setOldValue(backupAttribute);

        if (cloneAttribute == null) {// the attribute was set to null
            changeRecord.setChangedObject(null);
            return changeRecord;
        }

        ObjectBuilder builder = getObjectBuilder(cloneAttribute, session);

        //if the owner is new then the backup will be null, if the owner is new then the aggregate is new
        //if the backup is null but the owner is not new then this aggregate is new
        ObjectChangeSet initialChanges = builder.createObjectChangeSet(cloneAttribute, (UnitOfWorkChangeSet)owner.getUOWChangeSet(), (backupAttribute == null), session);
        ObjectChangeSet changeSet = builder.compareForChange(cloneAttribute, backupAttribute, (UnitOfWorkChangeSet)owner.getUOWChangeSet(), session);
        if (changeSet == null) {
            if (initialChanges.isNew()) {
                // This happens if original aggregate is of class A, the new aggregate
                // is of class B (B inherits from A) - and neither A nor B has any mapped attributes.
                // CR3664
                changeSet = initialChanges;
            } else {
                return null;// no change
            }
        }
        changeRecord.setChangedObject(changeSet);
        return changeRecord;
    }

    /**
     * INTERNAL:
     * Compare the attributes belonging to this mapping for the objects.
     */
    @Override
    public boolean compareObjects(Object firstObject, Object secondObject, AbstractSession session) {
        return compareAttributeValues(getAttributeValueFromObject(firstObject), getAttributeValueFromObject(secondObject), session);
    }

    /**
     * INTERNAL:
     * Convert all the class-name-based settings in this mapping to actual class-based
     * settings. This method is used when converting a project that has been built
     * with class names to a project with classes.
     */
    @Override
    public void convertClassNamesToClasses(ClassLoader classLoader) {
        super.convertClassNamesToClasses(classLoader);

        if (getReferenceClassName() != null) {
            try {
                if (PrivilegedAccessHelper.shouldUsePrivilegedAccess()) {
                    try {
                        setReferenceClass(AccessController.doPrivileged(new PrivilegedClassForName<>(getReferenceClassName(), true, classLoader)));
                    } catch (PrivilegedActionException exception) {
                        throw ValidationException.classNotFoundWhileConvertingClassNames(getReferenceClassName(), exception.getException());
                    }
                } else {
                    setReferenceClass(org.eclipse.persistence.internal.security.PrivilegedAccessHelper.getClassForName(getReferenceClassName(), true, classLoader));
                }
            } catch (ClassNotFoundException exc) {
                throw ValidationException.classNotFoundWhileConvertingClassNames(getReferenceClassName(), exc);
            }
        }
    }

    /**
     * INTERNAL:
     * Execute a descriptor event for the specified event code.
     */
    protected void executeEvent(int eventCode, ObjectLevelModifyQuery query) {
        ClassDescriptor referenceDescriptor = getReferenceDescriptor(query.getObject(), query.getSession());

        // PERF: Avoid events if no listeners.
        if (referenceDescriptor.getEventManager().hasAnyEventListeners()) {
            referenceDescriptor.getEventManager().executeEvent(new org.eclipse.persistence.descriptors.DescriptorEvent(eventCode, query));
        }
    }

    /**
     * INTERNAL:
     * An object has been serialized from the server to the remote client.
     * Replace the transient attributes of the remote value holders
     * with client-side objects.
     */
    protected void fixAttributeValue(Object attributeValue, Map<Object, ObjectDescriptor> objectDescriptors, Map<Object, Object> processedObjects, ObjectLevelReadQuery query, DistributedSession session) {
        if (attributeValue == null) {
            return;
        }
        getObjectBuilder(attributeValue, query.getSession()).fixObjectReferences(attributeValue, objectDescriptors, processedObjects, query, session);
    }

    /**
     * INTERNAL:
     * An object has been serialized from the server to the remote client.
     * Replace the transient attributes of the remote value holders
     * with client-side objects.
     */
    @Override
    public void fixObjectReferences(Object object, Map<Object, ObjectDescriptor> objectDescriptors, Map<Object, Object> processedObjects, ObjectLevelReadQuery query, DistributedSession session) {
        Object attributeValue = getAttributeValueFromObject(object);
        fixAttributeValue(attributeValue, objectDescriptors, processedObjects, query, session);
    }

    /**
     * Return the appropriate attribute value.
     * This method is a hack to allow the aggregate collection
     * subclass to override....
     */
    protected Object getAttributeValueFromBackupClone(Object backupClone) {
        return getAttributeValueFromObject(backupClone);
    }

    /**
     * Convenience method
     */
    protected ObjectBuilder getObjectBuilderForClass(Class<?> javaClass, AbstractSession session) {
        return getReferenceDescriptor(javaClass, session).getObjectBuilder();
    }

    /**
     * Convenience method
     */
    protected ObjectBuilder getObjectBuilder(Object attributeValue, AbstractSession session) {
        return getReferenceDescriptor(attributeValue, session).getObjectBuilder();
    }

    /**
     * Convenience method
     */
    protected DescriptorQueryManager getQueryManager(Object attributeValue, AbstractSession session) {
        return getReferenceDescriptor(attributeValue, session).getQueryManager();
    }

    /**
     * PUBLIC:
     * Returns the reference class
     */
    public Class<?> getReferenceClass() {
        return referenceClass;
    }

    /**
     * INTERNAL:
     * Used by MW.
     */
    public String getReferenceClassName() {
        if ((referenceClassName == null) && (referenceClass != null)) {
            referenceClassName = referenceClass.getName();
        }
        return referenceClassName;
    }

    /**
     * INTERNAL:
     * Return the referenceDescriptor. This is a descriptor which is associated with the reference class.
     * NOTE: If you are looking for the descriptor for a specific aggregate object, use
     * #getReferenceDescriptor(Object). This will ensure you get the right descriptor if the object's
     * descriptor is part of an inheritance tree.
     */
    @Override
    public ClassDescriptor getReferenceDescriptor() {
        return referenceDescriptor;
    }

    /**
     * INTERNAL:
     * For inheritance purposes.
     */
    protected ClassDescriptor getReferenceDescriptor(Class<?> theClass, AbstractSession session) {
        if (this.referenceDescriptor.getJavaClass() == theClass) {
            return this.referenceDescriptor;
        }

        ClassDescriptor subDescriptor = session.getDescriptor(theClass);
        if (subDescriptor == null) {
            throw DescriptorException.noSubClassMatch(theClass, this);
        } else {
            return subDescriptor;
        }
    }

    /**
     * Convenience method
     */
    protected ClassDescriptor getReferenceDescriptor(Object attributeValue, AbstractSession session) {
        if (attributeValue == null) {
            return this.referenceDescriptor;
        } else {
            return getReferenceDescriptor(attributeValue.getClass(), session);
        }
    }

    /**
     * INTERNAL:
     * Indicates whether the mapping (or at least one of its nested mappings, at any nested depth)
     * references an entity.
     * To return true the mapping (or nested mapping) should be ForeignReferenceMapping with non-null and non-aggregate reference descriptor.
     */
    @Override
    public boolean hasNestedIdentityReference() {
        if (hasNestedIdentityReference == null) {
            hasNestedIdentityReference = getReferenceDescriptor().hasNestedIdentityReference(true);
        }
        return hasNestedIdentityReference;
    }

    /**
     * INTERNAL:
     * Initialize the reference descriptor.
     */
    @Override
    public void initialize(AbstractSession session) throws DescriptorException {
        super.initialize(session);

        if (getReferenceClass() == null) {
            throw DescriptorException.referenceClassNotSpecified(this);
        }

        setReferenceDescriptor(session.getDescriptor(getReferenceClass()));

        ClassDescriptor refDescriptor = this.getReferenceDescriptor();
        if (refDescriptor == null) {
            session.getIntegrityChecker().handleError(DescriptorException.descriptorIsMissing(getReferenceClass().getName(), this));
            return;
        }
        if (refDescriptor.isDescriptorTypeAggregate()) {
            refDescriptor.checkInheritanceTreeAggregateSettings(session, this);
        } else {
            session.getIntegrityChecker().handleError(DescriptorException.referenceDescriptorIsNotAggregate(getReferenceClass().getName(), this));
        }
    }

    /**
     * INTERNAL:
     * Related mapping should implement this method to return true.
     */
    @Override
    public boolean isAggregateMapping() {
        return true;
    }

    /**
     * INTERNAL:
     * Iterate on the appropriate attribute value.
     */
    @Override
    public void iterate(DescriptorIterator iterator) {
        iterateOnAttributeValue(iterator, getAttributeValueFromObject(iterator.getVisitedParent()));
    }

    /**
     * Iterate on the specified attribute value.
     */
    protected void iterateOnAttributeValue(DescriptorIterator iterator, Object attributeValue) {
        iterator.iterateForAggregateMapping(attributeValue, this, getReferenceDescriptor(attributeValue, iterator.getSession()));
    }

    /**
     * Force instantiation of the load group.
     */
    @Override
    public void load(final Object object, AttributeItem item, final AbstractSession session, final boolean fromFetchGroup) {
        if (item.getGroup() != null) {
            Object value = getAttributeValueFromObject(object);
            if (value != null) {
                getObjectBuilder(value, session).load(value, item.getGroup(), session, fromFetchGroup);
            }
        }
    }

    /**
     * Force instantiation of all indirections.
     */
    @Override
    public void loadAll(Object object, AbstractSession session, IdentityHashSet loaded) {
        Object value = getAttributeValueFromObject(object);
        if (value != null) {
            getObjectBuilder(value, session).loadAll(value, session);
        }
    }

    /**
     * Merge the attribute values.
     */
    protected void mergeAttributeValue(Object targetAttributeValue, boolean isTargetUnInitialized, Object sourceAttributeValue, MergeManager mergeManager, AbstractSession targetSession) {
        // don't merge read-only attributes
        if (mergeManager.getSession().isClassReadOnly(sourceAttributeValue.getClass())) {
            return;
        }
        if (mergeManager.getSession().isClassReadOnly(targetAttributeValue.getClass())) {
            return;
        }

        // Toggle change tracking during the merge.
        ClassDescriptor descriptor = getReferenceDescriptor(sourceAttributeValue, mergeManager.getSession());
        descriptor.getObjectChangePolicy().dissableEventProcessing(targetAttributeValue);
        try {
            descriptor.getObjectBuilder().mergeIntoObject(targetAttributeValue, isTargetUnInitialized, sourceAttributeValue, mergeManager, targetSession);
        } finally {
            descriptor.getObjectChangePolicy().enableEventProcessing(targetAttributeValue);
        }
    }

    /**
     * INTERNAL:
     * Merge changes from the source to the target object.
     * With aggregates the merge must cascade to the object changes for the aggregate object
     * because aggregate objects have no identity outside of themselves.
     * The actual aggregate object does not need to be replaced, because even if the clone references
     * another aggregate it appears the same to TopLink
     */
    @Override
    public void mergeChangesIntoObject(Object target, ChangeRecord changeRecord, Object source, MergeManager mergeManager, AbstractSession targetSession) {
        ObjectChangeSet aggregateChangeSet = (ObjectChangeSet)((AggregateChangeRecord)changeRecord).getChangedObject();
        if (aggregateChangeSet == null) {// the change was to set the value to null
            setAttributeValueInObject(target, null);
            return;
        }

        Object sourceAggregate = null;
        if (source != null) {
            sourceAggregate = getAttributeValueFromObject(source);
            if (sourceAggregate == null) {
                // A merge has set the attribute to null without an event, but the changes are written.
                sourceAggregate = aggregateChangeSet.getUnitOfWorkClone();
            }
        }
        // Records are immutable, so the aggregate cannot be updated field-by-field.
        // Replace it with a clone of the source aggregate instead.
        if (sourceAggregate instanceof Record) {
            setAttributeValueInObject(target, referenceDescriptor.getCopyPolicy().buildClone(sourceAggregate, targetSession));
            return;
        }
        ObjectBuilder objectBuilder = getObjectBuilderForClass(aggregateChangeSet.getClassType(mergeManager.getSession()), mergeManager.getSession());
        //Bug#4719341  Always obtain aggregate attribute value from the target object regardless of new or not
        Object targetAggregate = getAttributeValueFromObject(target);
        boolean wasOriginalNull = false;
        if (targetAggregate == null || targetAggregate == sourceAggregate) {
            targetAggregate = objectBuilder.buildNewInstance();
            wasOriginalNull = true;
        } else {
            //bug 205939 - use the type from the changeset to determine if a new aggregate instance
            //is needed because of a class change.  The old way of using the sourceAggregate will not
            //work on a remote system after cache sync because the sourceAggregate will not be available
            if (aggregateChangeSet.getClassType(mergeManager.getSession()) != targetAggregate.getClass()) {
                Object previousAggregate = targetAggregate;
                targetAggregate = objectBuilder.buildNewInstance();
                wasOriginalNull = true;
                moveCollections(previousAggregate, targetAggregate, mergeManager.getSession());
            }
        }
        objectBuilder.mergeChangesIntoObject(targetAggregate, aggregateChangeSet, sourceAggregate, mergeManager, targetSession,false, wasOriginalNull);
        setAttributeValueInObject(target, targetAggregate);
    }

    /**
     * Reuse a working aggregate only to preserve an unchanged temporal backup.
     * Relationships must still cascade, even if the referenced identifiers match.
     */
    static boolean canReuseTemporalAggregate(Object existing, Object source, ClassDescriptor descriptor) {
        if (existing == null || existing.getClass() != source.getClass() || descriptor.getEventManager().hasAnyEventListeners()) {
            return false;
        }
        boolean temporal = false;
        for (DatabaseMapping mapping : descriptor.getMappings()) {
            if (!(mapping instanceof AbstractDirectMapping direct)) {
                return false;
            }
            Object value = direct.getAttributeValueFromObject(source);
            Object current = direct.getAttributeValueFromObject(existing);
            if (value == null && current == null) {
                continue;
            }
            if (value == null || current == null || value.getClass() != current.getClass()) {
                return false;
            }
            // A copied sibling can be equal without sharing the working instance.
            boolean date = TemporalValueCopy.isSharedMutableTemporal(value);
            boolean array = value instanceof byte[] || value instanceof Byte[]
                    || value instanceof char[] || value instanceof Character[];
            if (direct.isMutable() && !date && !array) {
                return false;
            }
            if (!(array ? Objects.deepEquals(current, value) : current.equals(value))) {
                return false;
            }
            temporal |= date && !direct.isMutable();
        }
        return temporal;
    }

    /**
     * The changes of the collections are the difference to the previous aggregate, also if that is of another class.
     */
    private void moveCollections(Object previousAggregate, Object newAggregate, AbstractSession session) {
        ObjectBuilder previousBuilder = getReferenceDescriptor(previousAggregate, session).getObjectBuilder();
        for (DatabaseMapping mapping : getReferenceDescriptor(newAggregate, session).getMappings()) {
            if (mapping.isCollectionMapping() || mapping.isAggregateObjectMapping()) {
                DatabaseMapping previousMapping = previousBuilder.getMappingForAttributeName(mapping.getAttributeName());
                if (previousMapping != null) {
                    mapping.setAttributeValueInObject(newAggregate, previousMapping.getAttributeValueFromObject(previousAggregate));
                }
            }
        }
    }

    /**
     * INTERNAL:
     * Merge changes from the source to the target object. This merge is only called when a changeSet for the target
     * does not exist or the target is uninitialized
     */
    @Override
    public void mergeIntoObject(Object target, boolean isTargetUnInitialized, Object source, MergeManager mergeManager, AbstractSession targetSession) {
        Object sourceAttributeValue = getAttributeValueFromObject(source);
        if (sourceAttributeValue == null) {
            // The event keeps the collections that the database has.
            replaceAttributeValueInObject(target, getAttributeValueFromObject(target), null, mergeManager);
            return;
        }
        if (sourceAttributeValue instanceof Record sourceRecord && isMergeIntoWorkingCopy(mergeManager)) {
            mergeRecordIntoObject(target, sourceRecord, source, mergeManager, targetSession);
            return;
        }

        Object targetAttributeValue = null;
        boolean originalWasNull = false;
        if (sourceAttributeValue instanceof Record) {
            targetAttributeValue = referenceDescriptor.getCopyPolicy().buildClone(sourceAttributeValue, targetSession);
        } else {
            targetAttributeValue = getAttributeValueFromObject(target);
            originalWasNull = targetAttributeValue == null;
            if (targetAttributeValue == null || targetAttributeValue == sourceAttributeValue || !targetAttributeValue.getClass().equals(sourceAttributeValue.getClass())) {
                // avoid null-pointer/nothing to merge to - create a new instance
                // (a new clone cannot be used as all changes must be merged)
                targetAttributeValue = buildNewMergeInstanceOf(sourceAttributeValue, mergeManager.getSession());
                mergeAttributeValue(targetAttributeValue, true, sourceAttributeValue, mergeManager, targetSession);
                // setting new instance so fire event as if set was called by user.
                // this call will eventually get passed to updateChangeRecord which will
                //ensure this new aggregates is fully initialized with listeners.
                // If merge into the unit of work, must only merge and raise the event is the value changed.
                if ((mergeManager.shouldMergeCloneIntoWorkingCopy() || mergeManager.shouldMergeCloneWithReferencesIntoWorkingCopy()) && !mergeManager.isForRefresh()) {
                    this.descriptor.getObjectChangePolicy().raiseInternalPropertyChangeEvent(target, getAttributeName(), getAttributeValueFromObject(target), targetAttributeValue);
                }

            } else {
                mergeAttributeValue(targetAttributeValue, isTargetUnInitialized, sourceAttributeValue, mergeManager, targetSession);
            }
        }
        if(this.descriptor.hasFetchGroupManager()) {
            FetchGroup sourceFetchGroup = this.descriptor.getFetchGroupManager().getObjectFetchGroup(source);
            FetchGroup targetFetchGroup = this.descriptor.getFetchGroupManager().getObjectFetchGroup(target);
            if(targetFetchGroup != null) {
                if(!targetFetchGroup.isSupersetOf(sourceFetchGroup)) {
                    targetFetchGroup.onUnfetchedAttribute((FetchGroupTracker)target, null);
                }
            } else if (originalWasNull && sourceFetchGroup != null){
                    this.descriptor.getFetchGroupManager().setObjectFetchGroup(target, sourceFetchGroup, targetSession);
            }
        }

        // Must re-set variable to allow for set method to re-morph changes.
        setAttributeValueInObject(target, targetAttributeValue);
    }

    private void mergeRecordIntoObject(Object target, Record sourceRecord, Object source, MergeManager mergeManager, AbstractSession targetSession) {
        Object replaced = getAttributeValueFromObject(target);
        if (canReuseTemporalAggregate(replaced, sourceRecord, getReferenceDescriptor())) {
            // Unchanged record: keep the working instance so its backup still shares it.
            setAttributeValueInObject(target, replaced);
            return;
        }
        boolean isTracked = getDescriptor().getObjectChangePolicy().isObjectChangeTrackingPolicy();
        Runnable repeat = () -> replaceAttributeValueInObject(target, replaced,
                RecordMerger.merge(sourceRecord, replaced, getReferenceDescriptor(), source, mergeManager, targetSession, null, isTracked), mergeManager);
        Object merged = RecordMerger.merge(sourceRecord, replaced, getReferenceDescriptor(), source, mergeManager, targetSession, repeat, isTracked);
        if (mergeManager.isMergeRepeated(repeat)) {
            // Something is missing in this one, so only the last one is a change.
            setAttributeValueInObject(target, merged);
        } else {
            replaceAttributeValueInObject(target, replaced, merged, mergeManager);
        }
    }

    private static boolean isMergeIntoWorkingCopy(MergeManager mergeManager) {
        return (mergeManager.shouldMergeCloneIntoWorkingCopy() || mergeManager.shouldMergeCloneWithReferencesIntoWorkingCopy()) && !mergeManager.isForRefresh();
    }

    /**
     * Set null or a record, which cannot be merged attribute by attribute. Events of the target are disabled during a
     * merge, so a merge into the unit of work has to report the change to the change tracking itself.
     */
    private void replaceAttributeValueInObject(Object target, Object replaced, Object value, MergeManager mergeManager) {
        if (!isMergeIntoWorkingCopy(mergeManager)) {
            setAttributeValueInObject(target, value);
            return;
        }
        AbstractSession session = mergeManager.getSession();
        // Keep the same record, changes that are already recorded belong to this instance.
        if ((value == null || this.descriptor.getObjectChangePolicy().isObjectChangeTrackingPolicy()) && RecordMerger.isEqual(this, replaced, value, session, true)) {
            setAttributeValueInObject(target, replaced);
            return;
        }
        // Set the value first, the change set may be created directly from the target.
        setAttributeValueInObject(target, value);
        if (!this.descriptor.isDescriptorTypeAggregate() && !this.descriptor.getObjectChangePolicy().isAttributeChangeTrackingPolicy()) {
            // Other instances of the same entities are no change, for example because one was detached. The backup copy gets its
            // own arrays and holders, so that a later change in the working copy is found.
            Object backup = ((UnitOfWorkImpl)session).getBackupClone(target, this.descriptor);
            Object original = getAttributeValueFromObject(backup);
            if (original instanceof Record && getReferenceDescriptor().getCopyPolicy() instanceof RecordCopyPolicy
                    && RecordMerger.isEqual(this, original, value, session, false)) {
                setAttributeValueInObject(backup, RecordChanges.copyOriginal(value, getReferenceDescriptor(), null, (UnitOfWorkImpl)session));
            }
        }
        if (this.descriptor.getObjectChangePolicy().isObjectChangeTrackingPolicy()
                && ((ChangeTracker)target)._persistence_getPropertyChangeListener() instanceof ObjectChangeListener listener) {
            if (!listener.hasChanges() && RecordMerger.isEqual(this, replaced, value, session, false)) {
                setChangeListener(target, listener, (UnitOfWorkImpl)session);
            } else {
                this.descriptor.getObjectChangePolicy().raiseInternalPropertyChangeEvent(target, getAttributeName(), replaced, value);
            }
        }
    }

    /**
     * INTERNAL:
     * The message is passed to its reference class descriptor.
     */
    @Override
    public void postDelete(DeleteObjectQuery query) throws DatabaseException, OptimisticLockException {
        if (!isReadOnly()) {
            postDeleteAttributeValue(query, getAttributeValueFromObject(query.getObject()));
        }
    }

    /**
     * INTERNAL:
     * The message is passed to its reference class descriptor.
     */
    public void postDeleteAttributeValue(DeleteObjectQuery query, Object attributeValue) throws DatabaseException, OptimisticLockException {
        if (attributeValue == null) {
            return;
        }
        // PERF: Avoid for simple aggregates.
        ClassDescriptor descriptor = getReferenceDescriptor(attributeValue, query.getSession());
        if (descriptor.getObjectBuilder().isSimple() && !descriptor.getEventManager().hasAnyEventListeners()) {
            return;
        }
        DeleteObjectQuery aggregateQuery = buildAggregateDeleteQuery(query, attributeValue);
        descriptor.getQueryManager().postDelete(aggregateQuery);
        executeEvent(DescriptorEventManager.PostDeleteEvent, aggregateQuery);
    }

    /**
     * INTERNAL:
     * The message is passed to its reference class descriptor.
     */
    @Override
    public void postInsert(WriteObjectQuery query) throws DatabaseException, OptimisticLockException {
        if (!isReadOnly()) {
            postInsertAttributeValue(query, getAttributeValueFromObject(query.getObject()));
        }
    }

    /**
     * INTERNAL:
     * The message is passed to its reference class descriptor.
     */
    public void postInsertAttributeValue(WriteObjectQuery query, Object attributeValue) throws DatabaseException, OptimisticLockException {
        if (attributeValue == null) {
            return;
        }
        // PERF: Avoid for simple aggregates.
        ClassDescriptor descriptor = getReferenceDescriptor(attributeValue, query.getSession());
        if (descriptor.getObjectBuilder().isSimple() && !descriptor.getEventManager().hasAnyEventListeners()) {
            return;
        }
        WriteObjectQuery aggregateQuery = buildAggregateWriteQuery(query, attributeValue);
        descriptor.getQueryManager().postInsert(aggregateQuery);
        executeEvent(DescriptorEventManager.PostInsertEvent, aggregateQuery);
        // aggregates do not actually use a query to write to the database so the post write must be called here
        executeEvent(DescriptorEventManager.PostWriteEvent, aggregateQuery);
    }

    /**
     * INTERNAL:
     * The message is passed to its reference class descriptor.
     */
    @Override
    public void postUpdate(WriteObjectQuery query) throws DatabaseException, OptimisticLockException {
        if (!isReadOnly()) {
            postUpdateAttributeValue(query, getAttributeValueFromObject(query.getObject()));
        }
    }

    /**
     * INTERNAL:
     * The message is passed to its reference class descriptor.
     */
    public void postUpdateAttributeValue(WriteObjectQuery query, Object attributeValue) throws DatabaseException, OptimisticLockException {
        if (attributeValue == null) {
            return;
        }
        // PERF: Avoid for simple aggregates.
        AbstractSession session = query.getSession();
        ClassDescriptor descriptor = getReferenceDescriptor(attributeValue, session);
        if (descriptor.getObjectBuilder().isSimple() && !descriptor.getEventManager().hasAnyEventListeners()) {
            return;
        }
        ObjectChangeSet changeSet = null;
        UnitOfWorkChangeSet uowChangeSet = null;
        if (session.isUnitOfWork() && (((UnitOfWorkImpl)session).getUnitOfWorkChangeSet() != null)) {
            uowChangeSet = (UnitOfWorkChangeSet)((UnitOfWorkImpl)session).getUnitOfWorkChangeSet();
            changeSet = (ObjectChangeSet)uowChangeSet.getObjectChangeSetForClone(attributeValue);
        }
        WriteObjectQuery aggregateQuery = buildAggregateWriteQuery(query, attributeValue);
        aggregateQuery.setObjectChangeSet(changeSet);
        descriptor.getQueryManager().postUpdate(aggregateQuery);
        executeEvent(DescriptorEventManager.PostUpdateEvent, aggregateQuery);
        // aggregates do not actually use a query to write to the database so the post write must be called here
        executeEvent(DescriptorEventManager.PostWriteEvent, aggregateQuery);
    }

    /**
     * INTERNAL:
     * The message is passed to its reference class descriptor.
     */
    @Override
    public void preDelete(DeleteObjectQuery query) throws DatabaseException, OptimisticLockException {
        if (!isReadOnly()) {
            preDeleteAttributeValue(query, getAttributeValueFromObject(query.getObject()));
        }
    }

    /**
     * INTERNAL:
     * The message is passed to its reference class descriptor.
     */
    public void preDeleteAttributeValue(DeleteObjectQuery query, Object attributeValue) throws DatabaseException, OptimisticLockException {
        if (attributeValue == null) {
            return;
        }
        // PERF: Avoid for simple aggregates.
        AbstractSession session = query.getSession();
        ClassDescriptor descriptor = getReferenceDescriptor(attributeValue, session);
        if (descriptor.getObjectBuilder().isSimple() && !descriptor.getEventManager().hasAnyEventListeners()) {
            return;
        }
        DeleteObjectQuery aggregateQuery = buildAggregateDeleteQuery(query, attributeValue);
        executeEvent(DescriptorEventManager.PreDeleteEvent, aggregateQuery);
        descriptor.getQueryManager().preDelete(aggregateQuery);
    }

    /**
     * INTERNAL:
     * The message is passed to its reference class descriptor.
     */
    @Override
    public void preInsert(WriteObjectQuery query) throws DatabaseException, OptimisticLockException {
        if (!isReadOnly()) {
            preInsertAttributeValue(query, getAttributeValueFromObject(query.getObject()));
        }
    }

    /**
     * INTERNAL:
     * The message is passed to its reference class descriptor.
     */
    public void preInsertAttributeValue(WriteObjectQuery query, Object attributeValue) throws DatabaseException, OptimisticLockException {
        if (attributeValue == null) {
            return;
        }
        // PERF: Avoid for simple aggregates.
        AbstractSession session = query.getSession();
        ClassDescriptor descriptor = getReferenceDescriptor(attributeValue, session);
        if (descriptor.getObjectBuilder().isSimple() && !descriptor.getEventManager().hasAnyEventListeners()) {
            return;
        }
        WriteObjectQuery aggregateQuery = buildAggregateWriteQuery(query, attributeValue);
        ObjectChangeSet changeSet = null;
        if (session.isUnitOfWork() && (((UnitOfWorkImpl)session).getUnitOfWorkChangeSet() != null)) {
            UnitOfWorkChangeSet uowChangeSet = (UnitOfWorkChangeSet)((UnitOfWorkImpl)session).getUnitOfWorkChangeSet();
            changeSet = (ObjectChangeSet)uowChangeSet.getObjectChangeSetForClone(aggregateQuery.getObject());
        }
        aggregateQuery.setObjectChangeSet(changeSet);
        // aggregates do not actually use a query to write to the database so the pre-write must be called here
        if (changeSet == null) {// then we didn't fire events at calculations
            executeEvent(DescriptorEventManager.PreWriteEvent, aggregateQuery);
            executeEvent(DescriptorEventManager.PreInsertEvent, aggregateQuery);
        }
        descriptor.getQueryManager().preInsert(aggregateQuery);
    }

    /**
     * INTERNAL:
     * The message is passed to its reference class descriptor.
     */
    @Override
    public void preUpdate(WriteObjectQuery query) throws DatabaseException, OptimisticLockException {
        if (!isReadOnly()) {
            preUpdateAttributeValue(query, getAttributeValueFromObject(query.getObject()));
        }
    }

    /**
     * INTERNAL:
     * The message is passed to its reference class descriptor.
     */
    public void preUpdateAttributeValue(WriteObjectQuery query, Object attributeValue) throws DatabaseException, OptimisticLockException {
        if (attributeValue == null) {
            return;
        }
        // PERF: Avoid for simple aggregates.
        AbstractSession session = query.getSession();
        ClassDescriptor descriptor = getReferenceDescriptor(attributeValue, session);
        if (descriptor.getObjectBuilder().isSimple() && !descriptor.getEventManager().hasAnyEventListeners()) {
            return;
        }
        WriteObjectQuery aggregateQuery = buildAggregateWriteQuery(query, attributeValue);
        ObjectChangeSet changeSet = null;
        UnitOfWorkChangeSet uowChangeSet = null;
        if (session.isUnitOfWork() && (((UnitOfWorkImpl)session).getUnitOfWorkChangeSet() != null)) {
            uowChangeSet = (UnitOfWorkChangeSet)((UnitOfWorkImpl)session).getUnitOfWorkChangeSet();
            changeSet = (ObjectChangeSet)uowChangeSet.getObjectChangeSetForClone(aggregateQuery.getObject());
        }

        aggregateQuery.setObjectChangeSet(changeSet);
        // aggregates do not actually use a query to write to the database so the pre-write must be called here
        if (changeSet == null) {// then we didn't fire events at calculations
            executeEvent(DescriptorEventManager.PreWriteEvent, aggregateQuery);
            executeEvent(DescriptorEventManager.PreUpdateEvent, aggregateQuery);
        }
        descriptor.getQueryManager().preUpdate(aggregateQuery);
    }

    /**
     * INTERNAL:
     * Once a descriptor is serialized to the remote session, all its mappings and reference descriptors are traversed.
     * Usually the mappings are initialized and the serialized reference descriptors are replaced with local descriptors
     * if they already exist in the remote session.
     */
    @Override
    public void remoteInitialization(DistributedSession session) {
        super.remoteInitialization(session);
        ClassDescriptor refDescriptor = getReferenceDescriptor();

        if (session.hasCorrespondingDescriptor(refDescriptor)) {
            ClassDescriptor correspondingDescriptor = session.getDescriptorCorrespondingTo(refDescriptor);
            setReferenceDescriptor(correspondingDescriptor);
        } else {
            session.privilegedAddDescriptor(refDescriptor);
            refDescriptor.remoteInitialization(session);
        }
    }

    /**
     * PUBLIC:
     * This is a reference class whose instances this mapping will store in the domain objects.
     */
    public void setReferenceClass(Class<?> aClass) {
        referenceClass = aClass;
    }

    /**
     * INTERNAL:
     * Used by MW.
     */
    public void setReferenceClassName(String aClassName) {
        referenceClassName = aClassName;
    }

    /**
     * INTERNAL:
     * Set the referenceDescriptor. This is a descriptor which is associated with
     * the reference class.
     */
    protected void setReferenceDescriptor(ClassDescriptor aDescriptor) {
        referenceDescriptor = aDescriptor;
    }

    /**
     * Return the change listener of an aggregate, or null.
     */
    private static AggregateAttributeChangeListener getAggregateListener(Object aggregate) {
        return aggregate instanceof ChangeTracker tracker
                && tracker._persistence_getPropertyChangeListener() instanceof AggregateAttributeChangeListener listener ? listener : null;
    }

    /**
     * Return the collections that the database has for this attribute, by attribute name. The value of a nested aggregate
     * is a map again, but one that does not track its changes is returned itself, for example a record. A collection or a
     * nested aggregate that has no changes and is also in the replacement is returned itself, too. All other collections
     * are copies, they can change and be set again.
     *
     * @param replacement the value that replaces the aggregate, or null if the aggregate can be used elsewhere
     */
    private Map<String, Object> getOriginalCollections(Object aggregate, Object replacement, UnitOfWorkImpl uow) {
        if (replacement != null && replacement.getClass() != aggregate.getClass()) {
            // It can have other attributes.
            replacement = null;
        }
        Map<String, Object> collections = new HashMap<>();
        AggregateAttributeChangeListener listener = getAggregateListener(aggregate);
        ObjectChangeSet changes = listener == null ? null : listener.getObjectChangeSet();
        for (DatabaseMapping mapping : getReferenceDescriptor(aggregate, uow).getMappings()) {
            String attributeName = mapping.getAttributeName();
            if (mapping.isCollectionMapping() && !mapping.isAggregateCollectionMapping()) {
                Object collection = mapping.getAttributeValueFromObject(aggregate);
                if (changes != null && changes.getChangesForAttributeNamed(attributeName) instanceof DeferrableChangeRecord record) {
                    if (record.isDeferred() || record.getOriginalCollection() != null) {
                        collection = record.getOriginalCollection();
                    } else {
                        collection = record.getOldValue(mapping.getContainerPolicy().cloneFor(collection), uow);
                    }
                } else if (replacement == null || collection != mapping.getAttributeValueFromObject(replacement)) {
                    collection = mapping.getContainerPolicy().cloneFor(collection);
                }
                collections.put(attributeName, collection);
            } else if (mapping.isAggregateObjectMapping()) {
                Object nested = mapping.getAttributeValueFromObject(aggregate);
                Object nestedReplacement = replacement == null ? null : mapping.getAttributeValueFromObject(replacement);
                Map<String, Object> nestedCollections = listener == null ? null : listener.getOriginalCollections(attributeName);
                if (nestedCollections != null) {
                    collections.put(attributeName, nestedCollections);
                } else if (isUntracked((AggregateMapping)mapping, nested, uow)
                        || nested == null && !mapping.getReferenceDescriptor().getObjectChangePolicy().isAttributeChangeTrackingPolicy()) {
                    // The database can still have the original value if this one is null.
                    boolean isReplaced = changes != null && changes.getChangesForAttributeNamed(attributeName) instanceof AggregateChangeRecord record
                            && !record.isOldValueUnreliable();
                    collections.put(attributeName, isReplaced ? changes.getChangesForAttributeNamed(attributeName).getOldValue() : nested);
                } else if (nested != null) {
                    AggregateAttributeChangeListener nestedListener = getAggregateListener(nested);
                    boolean isUnchanged = nested == nestedReplacement && nestedListener != null && nestedListener.getObjectChangeSet() == null;
                    collections.put(attributeName, isUnchanged ? nested : ((AggregateMapping)mapping).getOriginalCollections(nested, nestedReplacement, uow));
                }
            }
        }
        return collections;
    }

    /**
     * Return the collections and nested aggregates of an aggregate without changes, by attribute name.
     */
    private static Map<String, Object> getCurrentCollections(AggregateMapping mapping, Object aggregate, UnitOfWorkImpl uow) {
        Map<String, Object> collections = new HashMap<>();
        for (DatabaseMapping nested : mapping.getReferenceDescriptor(aggregate, uow).getMappings()) {
            if (nested.isCollectionMapping() || nested.isAggregateObjectMapping()) {
                collections.put(nested.getAttributeName(), nested.getAttributeValueFromObject(aggregate));
            }
        }
        return collections;
    }

    /**
     * The collections of a new aggregate can still change, and they often do not report it. So their changes are
     * calculated on commit, as for a collection that is replaced itself.
     *
     * @param originals the collections that the database has, see getOriginalCollections
     */
    private static void trackCollectionsOfNewValue(Object newValue, Map<String, Object> originals, ObjectChangeSet changes, UnitOfWorkImpl uow) {
        AggregateAttributeChangeListener listener = getAggregateListener(newValue);
        if (!originals.isEmpty()) {
            // The records contain only the differences. For a new object, another server would start with empty collections.
            changes.setIsNew(false);
        }
        for (DatabaseMapping mapping : changes.getDescriptor().getMappings()) {
            String attributeName = mapping.getAttributeName();
            if (mapping.isCollectionMapping() && !mapping.isAggregateCollectionMapping()) {
                Object collection = mapping.getAttributeValueFromObject(newValue);
                Object original = originals.get(attributeName);
                // The comparison with the previous value does not know what is in the database.
                changes.removeChange(attributeName);
                if (collection != original) {
                    mapping.updateChangeRecord(newValue, collection, original, changes, uow);
                } else if (collection instanceof CollectionChangeTracker tracker && !AttributeChangeListener.isTrackedByEntity(tracker, uow)) {
                    // The others are compared on commit. They can still report their changes to another object.
                    AttributeChangeListener.trackCollection(tracker, attributeName, listener);
                }
            } else if (mapping.isAggregateObjectMapping()) {
                trackNestedValue((AggregateMapping)mapping, newValue, originals.get(attributeName), changes, uow);
            }
        }
    }

    /**
     * Return whether an original or a current value is an aggregate that does not track its changes, such as a record.
     */
    private static boolean isUntracked(AggregateMapping mapping, Object value, UnitOfWorkImpl uow) {
        return value != null && !(value instanceof Map) && !(value instanceof ChangeTracker
                && mapping.getReferenceDescriptor(value, uow).getObjectChangePolicy().isAttributeChangeTrackingPolicy());
    }

    /**
     * Compare an aggregate that does not track its changes with the one that the database has.
     */
    private static void compareUntracked(AggregateMapping mapping, Object nested, Object original, ObjectChangeSet changes, UnitOfWorkImpl uow) {
        // The value of an aggregate that was new before is not in the database, but the previous change still has that one.
        if (nested != null && nested == original && changes.getChangesForAttributeNamed(mapping.getAttributeName()) instanceof AggregateChangeRecord record
                && !record.isOldValueUnreliable() && record.getOldValue() != null) {
            original = record.getOldValue();
        }
        changes.removeChange(mapping.getAttributeName());
        UnitOfWorkChangeSet uowChanges = (UnitOfWorkChangeSet)changes.getUOWChangeSet();
        // A class embeddable that was changed in place and is used again cannot be compared with itself.
        ObjectChangeSet pending = nested != null && nested == original && !(nested instanceof Record)
                ? (ObjectChangeSet)uowChanges.getObjectChangeSetForClone(nested) : null;
        if (pending != null && pending.getChanges().stream().anyMatch(AggregateMapping::isSingleValueChange)) {
            keepPendingChanges(mapping, original, pending, changes);
            addUnsavedElements(mapping, nested, changes, uow);
            return;
        }
        // The existing change sets have the differences to the previous value. Another object with the same value can use them.
        forgetChangeSets(mapping, nested, uowChanges, uow);
        if (nested instanceof Record && original != null && nested != original) {
            // Only this way the collections of the record are compared on commit, also if it is equal so far.
            mapping.updateChangeRecord(changes.getUnitOfWorkClone(), nested, original, changes, uow);
        } else {
            changes.addChange(mapping.compareAttributeValuesForChange(nested, original, changes, uow));
            if (nested != null && nested == original && !(nested instanceof Record)) {
                addUnsavedElements(mapping, nested, changes, uow);
            }
        }
    }

    /**
     * The collections of a class embeddable that is compared can have changed in place before it was used again. The unit
     * of work has no copy of them, so compare with the ones of the original object. That is not possible after a flush,
     * the original object does not have the changes that were written then.
     */
    private static void addUnsavedElements(AggregateMapping mapping, Object aggregate, ObjectChangeSet changes, UnitOfWorkImpl uow) {
        if (isFlushed(uow)) {
            return;
        }
        AggregateChangeRecord record = (AggregateChangeRecord)changes.getChangesForAttributeNamed(mapping.getAttributeName());
        boolean isNewRecord = record == null;
        if (isNewRecord) {
            record = new AggregateChangeRecord(changes);
            record.setAttribute(mapping.getAttributeName());
            record.setMapping(mapping);
            record.setOldValue(aggregate);
            record.setOldValueUnreliable();
            record.setChangedObject(mapping.getReferenceDescriptor(aggregate, uow).getObjectBuilder()
                    .createObjectChangeSet(aggregate, (UnitOfWorkChangeSet)changes.getUOWChangeSet(), false, uow));
        }
        ObjectChangeSet aggregateChanges = (ObjectChangeSet)record.getChangedObject();
        boolean hasUnsavedElements = false;
        for (DatabaseMapping nested : aggregateChanges.getDescriptor().getMappings()) {
            if (nested.isDirectCollectionMapping() && nested.getAttributeValueFromObject(aggregate) instanceof IndirectContainer<?> container
                    && container.getValueHolder() instanceof UnitOfWorkValueHolder<?> holder
                    && holder.getWrappedValueHolder() != null && holder.getWrappedValueHolder().isInstantiated()) {
                Object saved = holder.getWrappedValueHolder().getValue();
                if (!container.equals(saved)) {
                    nested.updateChangeRecord(aggregate, container, saved, aggregateChanges, uow);
                    hasUnsavedElements = true;
                }
            }
        }
        if (isNewRecord && hasUnsavedElements) {
            changes.addChange(record);
        }
    }

    private static boolean isSingleValueChange(org.eclipse.persistence.sessions.changesets.ChangeRecord record) {
        DatabaseMapping mapping = ((org.eclipse.persistence.internal.sessions.ChangeRecord)record).getMapping();
        return !mapping.isCollectionMapping() && !mapping.isAggregateObjectMapping();
    }

    /**
     * Keep the changes that an aggregate has reported. They can have all elements of its collections, which the database
     * has already.
     */
    private static void keepPendingChanges(AggregateMapping mapping, Object original, ObjectChangeSet pending, ObjectChangeSet changes) {
        for (org.eclipse.persistence.sessions.changesets.ChangeRecord record : List.copyOf(pending.getChanges())) {
            if (!isSingleValueChange(record)) {
                pending.removeChange(record.getAttribute());
            }
        }
        AggregateChangeRecord changeRecord = new AggregateChangeRecord(changes);
        changeRecord.setAttribute(mapping.getAttributeName());
        changeRecord.setMapping(mapping);
        changeRecord.setOldValue(original);
        changeRecord.setOldValueUnreliable();
        changeRecord.setChangedObject(pending);
        changes.addChange(changeRecord);
    }

    /**
     * Let the next comparison create new change sets for an aggregate and its nested aggregates.
     */
    private static void forgetChangeSets(AggregateMapping mapping, Object aggregate, UnitOfWorkChangeSet changes, UnitOfWorkImpl uow) {
        if (aggregate != null) {
            changes.getCloneToObjectChangeSet().remove(aggregate);
            for (DatabaseMapping nested : mapping.getReferenceDescriptor(aggregate, uow).getMappings()) {
                if (nested.isAggregateObjectMapping()) {
                    forgetChangeSets((AggregateMapping)nested, nested.getAttributeValueFromObject(aggregate), changes, uow);
                }
            }
        }
    }

    /**
     * Track the collections of an aggregate in a new aggregate.
     */
    @SuppressWarnings("unchecked")
    private static void trackNestedValue(AggregateMapping mapping, Object newValue, Object original, ObjectChangeSet changes, UnitOfWorkImpl uow) {
        String attributeName = mapping.getAttributeName();
        AggregateAttributeChangeListener listener = getAggregateListener(newValue);
        Object nested = mapping.getAttributeValueFromObject(newValue);
        if (isUntracked(mapping, nested, uow) || isUntracked(mapping, original, uow)) {
            compareUntracked(mapping, nested, original, changes, uow);
            if (nested instanceof ChangeTracker) {
                changes.getDescriptor().getObjectChangePolicy().setAggregateChangeListener(newValue, nested, uow, mapping.getReferenceDescriptor(nested, uow), attributeName);
                if (nested == original) {
                    getAggregateListener(nested).setStoredCollections(getCurrentCollections(mapping, nested, uow));
                }
            }
        } else if (nested == null) {
            if (original != null) {
                listener.setOriginalCollections(attributeName, (Map<String, Object>)original);
            }
        } else {
            if (nested == original && changes.getChangesForAttributeNamed(attributeName) != null) {
                // All values are written again, but the database has the collections already.
                original = getCurrentCollections(mapping, nested, uow);
            }
            if (nested != original) {
                if (changes.getChangesForAttributeNamed(attributeName) == null) {
                    mapping.updateChangeRecord(newValue, nested, null, changes, uow);
                }
                AggregateChangeRecord record = (AggregateChangeRecord)changes.getChangesForAttributeNamed(attributeName);
                trackCollectionsOfNewValue(nested, original == null ? Map.of() : (Map<String, Object>)original, (ObjectChangeSet)record.getChangedObject(), uow);
            }
            getAggregateListener(nested).setParent(listener, attributeName, mapping.getReferenceDescriptor(nested, uow));
        }
    }

    /**
     * The comparison of a new aggregate creates new changes for its nested aggregates. If they come from another object,
     * that one needs the collections of the database, and they can only be found in the previous changes.
     */
    private static void keepOriginalsOfNestedValues(Object aggregate, ClassDescriptor descriptor, UnitOfWorkImpl uow) {
        AggregateAttributeChangeListener listener = getAggregateListener(aggregate);
        for (DatabaseMapping mapping : descriptor.getMappings()) {
            if (mapping.isAggregateObjectMapping()) {
                Object nested = mapping.getAttributeValueFromObject(aggregate);
                AggregateAttributeChangeListener nestedListener = getAggregateListener(nested);
                if (nestedListener != null && nestedListener.isElsewhere(listener, mapping.getAttributeName())) {
                    nestedListener.keepOriginalCollectionsInParent(((AggregateMapping)mapping).getOriginalCollections(nested, null, uow));
                    nestedListener.clearOriginalCollections();
                    nestedListener.setParent(listener, mapping.getAttributeName(), ((AggregateMapping)mapping).getReferenceDescriptor(nested, uow));
                }
            }
        }
    }

    /**
     * Return whether the record has the original value, or whether it can be built from the changes.
     */
    private static boolean isOldValueKnown(AggregateChangeRecord changeRecord) {
        if (changeRecord.isOldValueUnreliable()) {
            return false;
        }
        if (changeRecord.getChangedObject() != null) {
            for (org.eclipse.persistence.sessions.changesets.ChangeRecord record : changeRecord.getChangedObject().getChanges()) {
                if (record instanceof AggregateChangeRecord nestedRecord && (nestedRecord.getOldValue() == null || !isOldValueKnown(nestedRecord))) {
                    return false;
                }
            }
        }
        return true;
    }

    /**
     * INTERNAL:
     * Either create a new change record or update the change record with the new value.
     * This is used by attribute change tracking.
     */
    @Override
    public void updateChangeRecord(Object sourceClone, Object newValue, Object oldValue, ObjectChangeSet objectChangeSet, UnitOfWorkImpl uow) throws DescriptorException {
        //This method will be called when either the referenced aggregate has
        //been changed or a component of the referenced aggregate has been changed
        //this case is determined by the value of the sourceClone
        boolean isNewRecord = false;
        AggregateChangeRecord changeRecord = (AggregateChangeRecord)objectChangeSet.getChangesForAttributeNamed(this.getAttributeName());
        if (changeRecord == null){
            changeRecord = new AggregateChangeRecord(objectChangeSet);
            changeRecord.setAttribute(this.getAttributeName());
            changeRecord.setMapping(this);
            objectChangeSet.addChange(changeRecord);
            isNewRecord = true;
        }

        if ( sourceClone.getClass().equals(objectChangeSet.getClassType(uow)) ) {
            if (isNewRecord || oldValue instanceof Record && !changeRecord.isRecordReplaced()) {
                changeRecord.setOldValue(RecordChanges.copyOriginal(oldValue, getReferenceDescriptor(), objectChangeSet, uow));
            }
            changeRecord.setRecordReplaced(getReferenceDescriptor().getJavaClass().isRecord());
            // event was fired on the parent to the aggregate, the attribute value changed.
            ClassDescriptor referenceDescriptor = getReferenceDescriptor(newValue, uow);
            boolean isTracked = referenceDescriptor.getObjectChangePolicy().isAttributeChangeTrackingPolicy();
            AttributeChangeListener parentListener = isTracked ? (AttributeChangeListener)((ChangeTracker)sourceClone)._persistence_getPropertyChangeListener() : null;
            // The previous value can be in another object by now, then the collections were kept for this one.
            Map<String, Object> originals = isTracked ? parentListener.getOriginalCollections(getAttributeName()) : null;
            boolean wasMoved = originals != null;
            if (isTracked) {
                if (originals == null && oldValue != null) {
                    originals = getOriginalCollections(oldValue, newValue, uow);
                } else if (originals == null && changeRecord.getChangedObject() instanceof ObjectChangeSet previousChanges
                        && previousChanges.getUnitOfWorkClone() != null) {
                    // A merge has set the attribute to null without an event.
                    originals = getOriginalCollections(previousChanges.getUnitOfWorkClone(), null, uow);
                }
                AggregateAttributeChangeListener oldListener = getAggregateListener(oldValue);
                if (oldListener != null && oldListener.isIn(parentListener, getAttributeName())) {
                    //need to detach listener
                    oldListener.setParentListener(null);
                }
                // The old value cannot be used after a move, so the next value needs the originals again.
                parentListener.setOriginalCollections(getAttributeName(), newValue == null || wasMoved ? originals : null);
            }
            if ( newValue == null ) { // attribute set to null
                changeRecord.setChangedObject(null);
                return;
            }else{ // attribute set to new aggregate
                UnitOfWorkChangeSet uowChangeSet = (UnitOfWorkChangeSet)objectChangeSet.getUOWChangeSet();
                AggregateAttributeChangeListener newListener = isTracked ? getAggregateListener(newValue) : null;
                if (newListener != null) {
                    if (newListener.isElsewhere(parentListener, getAttributeName())) {
                        newListener.keepOriginalCollectionsInParent(getOriginalCollections(newValue, null, uow));
                    }
                    newListener.clearOriginalCollections();
                }
                Object previousValue = oldValue;
                Map<String, Object> previousChanges = newValue instanceof Record ? RecordChanges.getChangedAttributes((ObjectChangeSet)changeRecord.getChangedObject()) : null;
                //force comparison change detection to build changeset.
                ObjectChangeSet aggregateChangeSet = (ObjectChangeSet)uowChangeSet.getObjectChangeSetForClone(newValue);
                if (aggregateChangeSet != null && aggregateChangeSet.getDescriptor() == referenceDescriptor) {
                    aggregateChangeSet.clear(true); // old differences must be thrown away because difference is between old value and new value
                }
                //make sure the listener is initialized
                if (isTracked) {
                    //need to attach new listener.
                    if (newListener == null){
                        newListener = new AggregateAttributeChangeListener(referenceDescriptor, uow, parentListener, this.getAttributeName(), newValue);
                        ((ChangeTracker)newValue)._persistence_setPropertyChangeListener(newListener);
                    }
                    newListener.setParent(parentListener, getAttributeName(), referenceDescriptor);
                    keepOriginalsOfNestedValues(newValue, referenceDescriptor, uow);
                    if (wasMoved) {
                        // The previous value is in another object and can have changed there, so write all values.
                        oldValue = null;
                        changeRecord.setOldValueUnreliable();
                    } else if (changeRecord.getChangedObject() != null && changeRecord.getChangedObject().hasChanges()) {
                        // the oldValue has been already changed - get the original oldValue.
                        if (isOldValueKnown(changeRecord)) {
                            oldValue = changeRecord.getOldValue();
                            // It can be built from the changes of the previous value, and another object can use that now.
                            changeRecord.setOldValue(oldValue);
                        } else {
                            oldValue = null;
                            changeRecord.setOldValueUnreliable();
                        }
                    }
                    if (oldValue != null) {
                        if(oldValue == newValue || referenceDescriptor != getReferenceDescriptor(oldValue, uow)) {
                            // oldValue and newValue belong to different types - have to start from scratch.
                            // The same if the original value is set again, it can have changed in the meantime.
                            oldValue = null;
                        }
                    }
                } else if (!isNewRecord && !(newValue instanceof ChangeTracker)) {
                    // The database has the original value, not one that was set in the meantime.
                    oldValue = changeRecord.getOldValue();
                }
                //force comparison change detection to build changeset.
                changeRecord.setChangedObject(referenceDescriptor.getObjectChangePolicy().createObjectChangeSetThroughComparison(newValue,oldValue, uowChangeSet, (oldValue == null), uow, referenceDescriptor));
                // process nested aggregates
                for(DatabaseMapping mapping : referenceDescriptor.getMappings()) {
                    if(mapping.isAggregateObjectMapping()) {
                        Object nestedNewValue = mapping.getAttributeValueFromObject(newValue);
                        Object nestedOldValue = null;
                        if(oldValue != null) {
                            nestedOldValue = mapping.getAttributeValueFromObject(oldValue);
                        }
                        // bug #413120 - update nested change record only if the value is different
                        if (nestedNewValue != nestedOldValue) {
                            mapping.updateChangeRecord(newValue, nestedNewValue, nestedOldValue, (org.eclipse.persistence.internal.sessions.ObjectChangeSet)changeRecord.getChangedObject(), uow);
                        }
                    }
                }
                if (!isNewRecord && oldValue != null && newValue instanceof Record && !(sourceClone instanceof Record)) {
                    RecordChanges.addPreviousChanges(newValue, previousValue, previousChanges, (ObjectChangeSet)changeRecord.getChangedObject(), uow);
                }
                referenceDescriptor.getObjectChangePolicy().setChangeSetOnListener((ObjectChangeSet)changeRecord.getChangedObject(), newValue);
                if (isTracked) {
                    trackCollectionsOfNewValue(newValue, originals == null ? Map.of() : originals, (ObjectChangeSet)changeRecord.getChangedObject(), uow);
                }
            }
        } else if (changeRecord.isRecordReplaced()) {
            if (changeRecord.getChangedObject() instanceof ObjectChangeSet current && current.getUnitOfWorkClone() == sourceClone) {
                updateVersionOfRecordOwner(objectChangeSet, current);
            }
        } else {
            //a value was set on the aggregate but the aggregate was not changed.
            if (referenceDescriptor.getObjectChangePolicy().isAttributeChangeTrackingPolicy()){
                //The aggregate that is referenced is Attribute Change Tracked as well.
                changeRecord.setChangedObject(((AggregateAttributeChangeListener)((ChangeTracker)sourceClone)._persistence_getPropertyChangeListener()).getObjectChangeSet());
            } else {
                if (sourceClone instanceof Record) {
                    // The collections of the record have reported their changes to this change set.
                    changeRecord.setChangedObject(((UnitOfWorkChangeSet)objectChangeSet.getUOWChangeSet()).getObjectChangeSetForClone(sourceClone));
                    updateVersionOfRecordOwner(objectChangeSet, (ObjectChangeSet)changeRecord.getChangedObject());
                    return;
                }
                // not tracked at attribute level, lets force build a changeset then.
                if (isNewRecord) {
                    // It has all current values, but not the original ones.
                    changeRecord.setOldValueUnreliable();
                }
                // A flush has written the changes that were found before it.
                Map<String, org.eclipse.persistence.sessions.changesets.ChangeRecord> compared = isFlushed(uow) ? Map.of()
                        : getStoredCollectionChanges(sourceClone, referenceDescriptor, (UnitOfWorkChangeSet)objectChangeSet.getUOWChangeSet());
                changeRecord.setChangedObject(referenceDescriptor.getObjectChangePolicy().createObjectChangeSetThroughComparison(sourceClone, null, (UnitOfWorkChangeSet)objectChangeSet.getUOWChangeSet(), true, uow, referenceDescriptor));
                removeStoredCollections(sourceClone, referenceDescriptor, (ObjectChangeSet)changeRecord.getChangedObject(), compared);
            }
        }
    }

    private static boolean isFlushed(UnitOfWorkImpl uow) {
        return uow instanceof RepeatableWriteUnitOfWork repeatableWrite && repeatableWrite.getCumulativeUOWChangeSet() != null;
    }

    /** Return the changes of the collections that the database has, by attribute name. */
    private static Map<String, org.eclipse.persistence.sessions.changesets.ChangeRecord> getStoredCollectionChanges(Object aggregate,
            ClassDescriptor descriptor, UnitOfWorkChangeSet changes) {
        Map<String, org.eclipse.persistence.sessions.changesets.ChangeRecord> records = new HashMap<>();
        AggregateAttributeChangeListener listener = getAggregateListener(aggregate);
        ObjectChangeSet existing = listener == null ? null : (ObjectChangeSet)changes.getObjectChangeSetForClone(aggregate);
        if (existing != null) {
            for (DatabaseMapping mapping : descriptor.getMappings()) {
                String attributeName = mapping.getAttributeName();
                if (mapping.isCollectionMapping() && listener.isStoredCollection(attributeName, mapping.getAttributeValueFromObject(aggregate))) {
                    records.put(attributeName, existing.getChangesForAttributeNamed(attributeName));
                }
            }
        }
        return records;
    }

    /** The comparison adds all elements, also those of a collection that the database has already. */
    private static void removeStoredCollections(Object aggregate, ClassDescriptor descriptor, ObjectChangeSet changes,
            Map<String, org.eclipse.persistence.sessions.changesets.ChangeRecord> compared) {
        AggregateAttributeChangeListener listener = getAggregateListener(aggregate);
        if (listener != null) {
            for (DatabaseMapping mapping : descriptor.getMappings()) {
                String attributeName = mapping.getAttributeName();
                if (mapping.isCollectionMapping() && listener.isStoredCollection(attributeName, mapping.getAttributeValueFromObject(aggregate))) {
                    changes.removeChange(attributeName);
                    changes.addChange((org.eclipse.persistence.internal.sessions.ChangeRecord)compared.get(attributeName));
                    if (compared.get(attributeName) instanceof DirectCollectionChangeRecord elements && elements.isDeferred()) {
                        // Removing the change has removed this, too.
                        changes.deferredDetectionRequiredOn(attributeName);
                    }
                }
            }
        }
    }

    /**
     * No field of the entity changes, but the version does, as it does for a collection of the entity.
     * It is only checked if the record or what changed in it is excluded from versioning.
     */
    private void updateVersionOfRecordOwner(ObjectChangeSet changes, ObjectChangeSet recordChanges) {
        OptimisticLockingPolicy lockingPolicy = changes.getDescriptor().getOptimisticLockingPolicy();
        if (lockingPolicy != null && lockingPolicy.shouldUpdateVersionOnOwnedMappingChange()) {
            if (!DescriptorHelper.isExcludedFromVersioning(this)
                    && (recordChanges == null || recordChanges.getChanges().isEmpty()
                            || DescriptorHelper.hasVersionedChanges(recordChanges, getReferenceDescriptor()))) {
                changes.setShouldModifyVersionField(Boolean.TRUE);
            } else {
                changes.checkVersionField();
            }
        }
    }

    /**
     * INTERNAL:
     * Return a copy of a record that was not replaced, with the collections it had before they changed.
     */
    public Object getOriginalRecord(ObjectChangeSet changes) {
        return RecordChanges.copyOriginal(changes.getUnitOfWorkClone(), getReferenceDescriptor(), changes,
                (UnitOfWorkImpl)((UnitOfWorkChangeSet)changes.getUOWChangeSet()).getSession());
    }

    /**
     * INTERNAL:
     * Compare the collections of replaced records with the original ones. This is used by attribute change tracking.
     */
    public static void compareRecords(ObjectChangeSet changes, UnitOfWorkImpl uow) {
        RecordChanges.compareRecords(changes, uow);
    }

    /**
     * INTERNAL:
     * Return whether the specified object and all its components have been deleted.
     */
    @Override
    public boolean verifyDelete(Object object, AbstractSession session) throws DatabaseException {
        return verifyDeleteOfAttributeValue(getAttributeValueFromObject(object), session);
    }

    /**
     * INTERNAL:
     * Return whether the specified object and all its components have been deleted.
     */
    protected boolean verifyDeleteOfAttributeValue(Object attributeValue, AbstractSession session) throws DatabaseException {
        if (attributeValue == null) {
            return true;
        }
        for (DatabaseMapping mapping: getReferenceDescriptor(attributeValue, session).getMappings()) {
            if (!mapping.verifyDelete(attributeValue, session)) {
                return false;
            }
        }
        return true;
    }
}
