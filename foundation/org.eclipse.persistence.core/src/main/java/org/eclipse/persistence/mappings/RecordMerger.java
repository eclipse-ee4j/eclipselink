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

package org.eclipse.persistence.mappings;

import java.util.IdentityHashMap;
import java.util.Map;

import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.descriptors.FetchGroupManager;
import org.eclipse.persistence.descriptors.copying.CopyPolicy;
import org.eclipse.persistence.descriptors.copying.RecordCopyPolicy;
import org.eclipse.persistence.internal.queries.ContainerPolicy;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.internal.sessions.MergeManager;
import org.eclipse.persistence.internal.sessions.ObjectChangeSet;
import org.eclipse.persistence.internal.sessions.UnitOfWorkImpl;

/**
 * Merges an embedded record into the unit of work. A record cannot be changed, so this builds a new one. Its relationships
 * refer to managed entities afterwards, cascaded merges reach the related entities, and what the detached record has not
 * loaded is taken from the managed one.
 * <p>
 * A relationship without a cascade can refer to a new entity. Another relationship that is merged later can still cascade
 * to it, so the first merge ignores the entity, and the record is merged again after the whole graph. Then the record
 * refers to the managed entity, or to the new one. The application can still persist it, otherwise the flush fails. The
 * flush does not check class embeddables. There the entity stays ignored, it would get into the shared cache without a row.
 */
final class RecordMerger {
    private final Object source;
    private final MergeManager mergeManager;
    private final AbstractSession targetSession;
    private final Runnable repeat;
    private final boolean keepsNewEntities;
    /** The components of the managed record and of its nested records. Every nested record has its own mappings. */
    private final Map<DatabaseMapping, Object> managedComponents = new IdentityHashMap<>();

    private RecordMerger(Object source, MergeManager mergeManager, AbstractSession targetSession, Runnable repeat, boolean keepsNewEntities) {
        this.source = source;
        this.mergeManager = mergeManager;
        this.targetSession = targetSession;
        this.repeat = repeat;
        this.keepsNewEntities = keepsNewEntities;
    }

    /**
     * @param source the object that has the record
     * @param managed the record that is replaced, or null
     * @param repeat merges the record again after the whole graph, or null if this is the repeated merge
     * @param keepsNewEntities whether the record refers to a new entity itself, false to ignore the entity
     */
    static Object merge(Record record, Object managed, ClassDescriptor descriptor, Object source, MergeManager mergeManager,
            AbstractSession targetSession, Runnable repeat, boolean keepsNewEntities) {
        CopyPolicy copyPolicy = descriptor.getCopyPolicy();
        // A subclass can copy records in its own way.
        if (copyPolicy.getClass() != RecordCopyPolicy.class || ((RecordCopyPolicy) copyPolicy).isImmutable()) {
            return copyPolicy.buildClone(record, targetSession);
        }
        RecordMerger merger = new RecordMerger(source, mergeManager, targetSession, repeat, keepsNewEntities);
        if (managed instanceof Record) {
            merger.collectComponents(managed, descriptor);
        }
        return ((RecordCopyPolicy) copyPolicy).buildDetachedClone(record, targetSession, merger::mergeComponent);
    }

    /**
     * Compare a merged value with the replaced one, without loading what both have in common.
     */
    static boolean isEqual(AggregateMapping aggregateMapping, Object replaced, Object value, AbstractSession session) {
        if (replaced == null || value == null || replaced.getClass() != value.getClass()) {
            return replaced == value;
        }
        for (DatabaseMapping mapping : aggregateMapping.getReferenceDescriptor(value, session).getMappings()) {
            Object replacedAttribute = mapping.getAttributeValueFromObject(replaced);
            Object attribute = mapping.getAttributeValueFromObject(value);
            boolean isEqual = replacedAttribute == attribute
                    || (mapping instanceof AggregateMapping nested ? isEqual(nested, replacedAttribute, attribute, session)
                            : isEqual(mapping, replaced, value, session));
            if (!isEqual) {
                return false;
            }
        }
        return true;
    }

    /**
     * Entities are compared by primary key. New ones that have none yet are equal only if they are the same instance.
     */
    private static boolean isEqual(DatabaseMapping mapping, Object replaced, Object value, AbstractSession session) {
        if (isMergedRelationship(mapping) && (hasEntityWithoutKey(mapping, replaced, session) || hasEntityWithoutKey(mapping, value, session))) {
            return mapping instanceof ObjectReferenceMapping
                    && mapping.getRealAttributeValueFromObject(replaced, session) == mapping.getRealAttributeValueFromObject(value, session);
        }
        return mapping.compareObjects(replaced, value, session);
    }

    private static boolean hasEntityWithoutKey(DatabaseMapping mapping, Object owner, AbstractSession session) {
        // what is not loaded comes from the database and has a key
        if (!isLoaded((ForeignReferenceMapping) mapping, mapping.getAttributeValueFromObject(owner))) {
            return false;
        }
        Object value = mapping.getRealAttributeValueFromObject(owner, session);
        if (value == null) {
            return false;
        }
        if (mapping instanceof ObjectReferenceMapping) {
            return isWithoutKey(value, session);
        }
        ContainerPolicy containerPolicy = mapping.getContainerPolicy();
        for (Object iterator = containerPolicy.iteratorFor(value); containerPolicy.hasNext(iterator);) {
            Object entity = containerPolicy.unwrapIteratorResult(containerPolicy.nextEntry(iterator, session));
            if (entity != null && isWithoutKey(entity, session)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isWithoutKey(Object entity, AbstractSession session) {
        return session.getDescriptor(entity.getClass()).getObjectBuilder().extractPrimaryKeyFromObject(entity, session, true) == null;
    }

    private void collectComponents(Object managed, ClassDescriptor descriptor) {
        for (DatabaseMapping mapping : descriptor.getMappings()) {
            Object value = mapping.getAttributeValueFromObject(managed);
            if (value instanceof Record && mapping.isAggregateObjectMapping()) {
                collectComponents(value, mapping.getReferenceDescriptor());
            } else if (value != null) {
                this.managedComponents.put(mapping, value);
            }
        }
    }

    /**
     * Return the value for the new record, or null to let the copy policy copy it.
     */
    private Object mergeComponent(DatabaseMapping mapping, Object value) {
        Object managed = this.managedComponents.get(mapping);
        if (mapping instanceof AggregateMapping aggregateMapping) {
            return new RecordMerger(this.source, this.mergeManager, this.targetSession, this.repeat, false)
                    .mergeEmbeddable(aggregateMapping, value, managed);
        }
        ForeignReferenceMapping reference = (ForeignReferenceMapping) mapping;
        if (!isLoaded(reference, value)) {
            return managed;
        }
        if (!isMergedRelationship(reference)) {
            return null;
        }
        if (keepsManaged(reference, value)) {
            return managed == null ? RecordCopyPolicy.NULL_COMPONENT : managed;
        }
        return mergeRelationship(reference, value);
    }

    private boolean keepsManaged(ForeignReferenceMapping mapping, Object value) {
        if (!mapping.shouldMergeCascadeReference(this.mergeManager)) {
            return true;
        }
        if (this.keepsNewEntities || !(mapping instanceof ObjectReferenceMapping) || !isNewWithoutCascade(mapping, value)) {
            return false;
        }
        repeatLater();
        return true;
    }

    private Object mergeRelationship(ForeignReferenceMapping mapping, Object value) {
        return mapping instanceof ObjectReferenceMapping ? mergeEntity(mapping, value) : mergeCollection((CollectionMapping) mapping, value);
    }

    private static boolean isMergedRelationship(DatabaseMapping mapping) {
        return mapping instanceof ObjectReferenceMapping || mapping.isOneToManyMapping() || mapping.isManyToManyMapping();
    }

    private Object mergeEntity(ForeignReferenceMapping mapping, Object entity) {
        if (this.keepsNewEntities && isNewWithoutCascade(mapping, entity)) {
            return entity;
        }
        mergeCascaded(mapping, entity);
        ClassDescriptor descriptor = mapping.getReferenceDescriptor();
        return descriptor.getObjectBuilder().wrapObject(
                this.mergeManager.getTargetVersionOfSourceObject(entity, descriptor, this.targetSession), this.mergeManager.getSession());
    }

    private Object mergeCollection(CollectionMapping mapping, Object value) {
        AbstractSession session = this.mergeManager.getSession();
        ContainerPolicy containerPolicy = mapping.getContainerPolicy();
        Object container = containerPolicy.containerInstance(containerPolicy.sizeFor(value));
        for (Object iterator = containerPolicy.iteratorFor(value); containerPolicy.hasNext(iterator);) {
            Object element = containerPolicy.nextEntry(iterator, session);
            Object entity = containerPolicy.unwrapIteratorResult(element);
            if (entity == null) {
                continue;
            }
            if (!isNewWithoutCascade(mapping, entity)) {
                mergeCascaded(mapping, entity);
                containerPolicy.addInto(containerPolicy.createWrappedObjectFromExistingWrappedObject(element, this.source,
                        mapping.getReferenceDescriptor(), this.mergeManager, this.targetSession), container, session);
            } else if (this.keepsNewEntities) {
                containerPolicy.addInto(element, container, session);
            } else {
                repeatLater();
            }
        }
        return container;
    }

    private void mergeCascaded(ForeignReferenceMapping mapping, Object entity) {
        if (mapping.shouldMergeCascadeParts(this.mergeManager)) {
            ObjectChangeSet changes = null;
            if (this.mergeManager.getSession() instanceof UnitOfWorkImpl unitOfWork && unitOfWork.getUnitOfWorkChangeSet() != null) {
                changes = (ObjectChangeSet) unitOfWork.getUnitOfWorkChangeSet().getObjectChangeSetForClone(entity);
            }
            this.mergeManager.mergeChanges(this.mergeManager.getObjectToMerge(entity, mapping.getReferenceDescriptor(), this.targetSession),
                    changes, this.targetSession);
        }
    }

    /**
     * Return whether an entity is new and no cascade of this mapping makes it managed. A deleted entity with a version is
     * not new, this fails for it as every other merge does.
     */
    private boolean isNewWithoutCascade(ForeignReferenceMapping mapping, Object entity) {
        if (mapping.isCascadePersist() || mapping.shouldMergeCascadeParts(this.mergeManager)
                || !(this.mergeManager.getSession() instanceof UnitOfWorkImpl unitOfWork)) {
            return false;
        }
        ClassDescriptor descriptor = unitOfWork.getDescriptor(entity.getClass());
        if (unitOfWork.checkIfAlreadyRegistered(entity, descriptor) != null) {
            return false;
        }
        Object primaryKey = descriptor.getObjectBuilder().extractPrimaryKeyFromObject(entity, unitOfWork, true);
        if (primaryKey != null) {
            Object managed = unitOfWork.getIdentityMapAccessorInstance().getFromIdentityMap(primaryKey, null, descriptor.getJavaClass(), false, descriptor);
            if (managed != null || unitOfWork.readObject(entity) != null) {
                return false;
            }
            this.mergeManager.checkNewObjectLockVersion(entity, primaryKey, descriptor, unitOfWork);
        }
        return true;
    }

    private void repeatLater() {
        if (this.repeat != null) {
            this.mergeManager.repeatMerge(this.repeat);
        }
    }

    /**
     * Merge into a new instance, the managed one still has the values to compare with.
     */
    private Object mergeEmbeddable(AggregateMapping aggregateMapping, Object value, Object managed) {
        AbstractSession session = this.mergeManager.getSession();
        ClassDescriptor descriptor = aggregateMapping.getReferenceDescriptor(value, session);
        FetchGroupManager fetchGroupManager = descriptor.getFetchGroupManager();
        Object managedInstance = managed != null && managed.getClass() == value.getClass() ? managed : null;
        Object merged = aggregateMapping.buildNewMergeInstanceOf(value, session);
        for (DatabaseMapping mapping : descriptor.getMappings()) {
            Object managedAttribute = managedInstance == null ? null : mapping.getAttributeValueFromObject(managedInstance);
            if (fetchGroupManager != null && !fetchGroupManager.isAttributeFetched(value, mapping.getAttributeName())
                    || mapping instanceof ForeignReferenceMapping lazy && !isLoaded(lazy, mapping.getAttributeValueFromObject(value))) {
                mapping.setAttributeValueInObject(merged, managedInstance == null ? mapping.getAttributeValueFromObject(value) : managedAttribute);
            } else if (mapping instanceof AggregateMapping nested) {
                Object attribute = mapping.getAttributeValueFromObject(value);
                if (attribute instanceof Record nestedRecord) {
                    attribute = merge(nestedRecord, managedAttribute, nested.getReferenceDescriptor(), value,
                            this.mergeManager, this.targetSession, this.repeat, false);
                } else if (attribute != null) {
                    attribute = mergeEmbeddable(nested, attribute, managedAttribute);
                }
                mapping.setAttributeValueInObject(merged, attribute);
            } else if (isMergedRelationship(mapping)) {
                ForeignReferenceMapping reference = (ForeignReferenceMapping) mapping;
                Object attribute = reference.getRealAttributeValueFromObject(value, session);
                boolean keepsManaged = attribute != null && keepsManaged(reference, attribute);
                if (keepsManaged && managedInstance != null) {
                    mapping.setAttributeValueInObject(merged, managedAttribute);
                } else {
                    reference.setRealAttributeValueInObject(merged,
                            attribute == null || keepsManaged ? null : mergeRelationship(reference, attribute));
                }
            } else {
                mapping.mergeIntoObject(merged, true, value, this.mergeManager, this.targetSession);
            }
        }
        return merged;
    }

    private static boolean isLoaded(ForeignReferenceMapping mapping, Object value) {
        return value == null || mapping.getIndirectionPolicy().objectIsInstantiatedOrChanged(value);
    }
}
