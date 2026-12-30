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

import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.descriptors.FetchGroupManager;
import org.eclipse.persistence.descriptors.copying.CopyPolicy;
import org.eclipse.persistence.descriptors.copying.RecordCopyPolicy;
import org.eclipse.persistence.internal.indirection.DatabaseValueHolder;
import org.eclipse.persistence.internal.queries.ContainerPolicy;
import org.eclipse.persistence.internal.queries.MappedKeyMapContainerPolicy;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.internal.sessions.MergeManager;
import org.eclipse.persistence.internal.sessions.ObjectChangeSet;
import org.eclipse.persistence.internal.sessions.UnitOfWorkImpl;
import org.eclipse.persistence.mappings.foundation.AbstractDirectMapping;
import org.eclipse.persistence.mappings.foundation.MapKeyMapping;

/**
 * Merges an embedded record into the unit of work. A record cannot be changed, so this builds a new one. Its relationships
 * refer to managed entities afterwards, cascaded merges reach the related entities, and what the detached record has not
 * loaded is taken from the managed one.
 * <p>
 * A relationship without a cascade can refer to a new entity. Another relationship that is merged later can still cascade
 * to it, so the first merge ignores the entity, and the record is merged again after the whole graph. Then the record
 * refers to the managed entity, or to the new one. The application can still persist it, otherwise the flush fails, as it
 * does if the application sets the record itself.
 */
final class RecordMerger {
    private final Object source;
    private final MergeManager mergeManager;
    private final AbstractSession targetSession;
    private final Runnable repeat;
    private final boolean isTracked;
    private final boolean keepsNewEntities;
    /** The components of the managed record and of its nested records. Every nested record has its own mappings. */
    private final Map<DatabaseMapping, Object> managedComponents = new IdentityHashMap<>();

    private RecordMerger(Object source, MergeManager mergeManager, AbstractSession targetSession, Runnable repeat,
            boolean isTracked) {
        this.source = source;
        this.mergeManager = mergeManager;
        this.targetSession = targetSession;
        this.repeat = repeat;
        this.isTracked = isTracked;
        // The repeated merge keeps new entities, there is no other relationship left that could cascade to them.
        this.keepsNewEntities = repeat == null;
    }

    /**
     * @param source the object that has the record
     * @param managed the record that is replaced, or null
     * @param repeat merges the record again after the whole graph, or null if this is the repeated merge
     * @param isTracked whether the entity tracks its changes
     */
    static Object merge(Record record, Object managed, ClassDescriptor descriptor, Object source, MergeManager mergeManager,
            AbstractSession targetSession, Runnable repeat, boolean isTracked) {
        CopyPolicy copyPolicy = descriptor.getCopyPolicy();
        // A subclass can copy records in its own way.
        if (copyPolicy.getClass() != RecordCopyPolicy.class || ((RecordCopyPolicy) copyPolicy).isImmutable()) {
            return copyPolicy.buildClone(record, targetSession);
        }
        RecordMerger merger = new RecordMerger(source, mergeManager, targetSession, repeat, isTracked);
        if (managed instanceof Record) {
            merger.collectComponents(managed, descriptor);
        }
        return ((RecordCopyPolicy) copyPolicy).buildDetachedClone(record, targetSession, merger::mergeComponent);
    }

    /**
     * Compare a merged value with the replaced one, without loading what both have in common.
     *
     * @param isSame whether the relationships have to refer to the same instances. Otherwise, entities are compared by
     *        primary key, new ones that have none yet by instance. Then the keys of maps are ignored, the change tracking
     *        does not save an entry of which only the key changed.
     */
    static boolean isEqual(AggregateMapping aggregateMapping, Object replaced, Object value, AbstractSession session, boolean isSame) {
        if (replaced == null || value == null || replaced.getClass() != value.getClass()) {
            return replaced == value;
        }
        for (DatabaseMapping mapping : aggregateMapping.getReferenceDescriptor(value, session).getMappings()) {
            Object replacedAttribute = mapping.getAttributeValueFromObject(replaced);
            Object attribute = mapping.getAttributeValueFromObject(value);
            boolean isEqual;
            if (replacedAttribute == attribute || isSameHolder(replacedAttribute, attribute)) {
                isEqual = true;
            } else if (mapping instanceof AggregateMapping nested) {
                isEqual = isEqual(nested, replacedAttribute, attribute, session, isSame);
            } else if (isMergedRelationship(mapping)) {
                // A reference that was not loaded yet cannot be a detached entity.
                boolean isSameEntity = isSame && (!(mapping instanceof ObjectReferenceMapping reference) || isLoaded(reference, replacedAttribute));
                isEqual = isEqualRelationship(mapping, mapping.getRealAttributeValueFromObject(replaced, session),
                        mapping.getRealAttributeValueFromObject(value, session), session, isSameEntity);
            } else {
                isEqual = mapping.compareObjects(replaced, value, session);
            }
            if (!isEqual) {
                return false;
            }
        }
        return true;
    }

    private static boolean isEqualRelationship(DatabaseMapping mapping, Object replaced, Object value, AbstractSession session, boolean isSame) {
        if (replaced == null || value == null || mapping instanceof ObjectReferenceMapping) {
            return isEqualEntity(replaced, value, session, isSame);
        }
        ContainerPolicy containerPolicy = mapping.getContainerPolicy();
        if (containerPolicy.sizeFor(replaced) != containerPolicy.sizeFor(value)) {
            return false;
        }
        boolean isOrdered = replaced instanceof List && (isSame || ((CollectionMapping) mapping).getListOrderField() != null);
        Map<Object, List<Object>> remaining = new HashMap<>();
        int index = 0;
        for (Object iterator = containerPolicy.iteratorFor(replaced); containerPolicy.hasNext(iterator); index++) {
            Object element = containerPolicy.nextEntry(iterator, session);
            Object identity = getIdentity(containerPolicy.unwrapIteratorResult(element), session, isSame);
            remaining.computeIfAbsent(isOrdered ? List.of(index, identity) : identity, key -> new ArrayList<>(1)).add(element);
        }
        index = 0;
        for (Object iterator = containerPolicy.iteratorFor(value); containerPolicy.hasNext(iterator); index++) {
            Object element = containerPolicy.nextEntry(iterator, session);
            Object identity = getIdentity(containerPolicy.unwrapIteratorResult(element), session, isSame);
            List<Object> elements = remaining.get(isOrdered ? List.of(index, identity) : identity);
            if (elements == null || !removeWithEqualKey(elements, element, containerPolicy, session, isSame)) {
                return false;
            }
        }
        return true;
    }

    private static boolean removeWithEqualKey(List<Object> elements, Object element, ContainerPolicy containerPolicy, AbstractSession session, boolean isSame) {
        for (Iterator<Object> iterator = elements.iterator(); iterator.hasNext();) {
            if (!(iterator.next() instanceof Map.Entry<?, ?> replaced) || !(element instanceof Map.Entry<?, ?> entry)
                    || !isSame || isSameKey(containerPolicy, replaced.getKey(), entry.getKey(), session)) {
                iterator.remove();
                return true;
            }
        }
        return false;
    }

    private static boolean isSameKey(ContainerPolicy containerPolicy, Object replaced, Object value, AbstractSession session) {
        if (containerPolicy.isMappedKeyMapPolicy()) {
            Object keyMapping = ((MappedKeyMapContainerPolicy) containerPolicy).getKeyMapping();
            if (keyMapping instanceof AggregateMapping aggregateMapping) {
                return isEqual(aggregateMapping, replaced, value, session, true);
            }
            if (keyMapping instanceof ObjectReferenceMapping) {
                return replaced == value;
            }
        }
        return Objects.equals(replaced, value);
    }

    private static boolean isEqualEntity(Object replaced, Object value, AbstractSession session, boolean isSame) {
        return replaced == value || !isSame && getIdentity(replaced, session, false).equals(getIdentity(value, session, false));
    }

    /**
     * Return what makes an entity equal to another one.
     */
    private static Object getIdentity(Object entity, AbstractSession session, boolean isSame) {
        Object primaryKey = isSame || entity == null ? null
                : session.getDescriptor(entity.getClass()).getObjectBuilder().extractPrimaryKeyFromObject(entity, session, true);
        return primaryKey == null ? new Instance(entity) : primaryKey;
    }

    private record Instance(Object entity) {
        @Override
        public boolean equals(Object other) {
            return other instanceof Instance instance && instance.entity == entity;
        }

        @Override
        public int hashCode() {
            return System.identityHashCode(entity);
        }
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
            return new RecordMerger(this.source, this.mergeManager, this.targetSession, this.repeat, this.isTracked)
                    .mergeEmbeddable(aggregateMapping, value, managed);
        }
        ForeignReferenceMapping reference = (ForeignReferenceMapping) mapping;
        if (!isLoaded(reference, value)) {
            // The backup copy has the same element collection, so the working copy needs its own.
            return managed == null || this.isTracked || !reference.isElementCollectionMapping() ? managed : reference.getContainerPolicy().cloneFor(managed);
        }
        if (reference.isDirectCollectionMapping()) {
            // Keep edits to the detached container after merge out of the managed copy.
            return reference.getContainerPolicy().cloneFor(value);
        }
        if (!isMergedRelationship(reference)) {
            return null;
        }
        if (keepsManaged(reference, value)) {
            if (this.repeat != null && reference.shouldMergeCascadeReference(this.mergeManager)) {
                // Keep the constructor arguments consistent until the second pass resolves the reference.
                return value;
            }
            return managed == null ? RecordCopyPolicy.NULL_COMPONENT : managed;
        }
        Object merged = mergeRelationship(reference, value);
        return refersToSame(reference, managed, merged) ? managed : merged;
    }

    /**
     * Return whether the managed value can be kept, because it is loaded and refers to the same instances as the merged one.
     */
    private boolean refersToSame(ForeignReferenceMapping mapping, Object managed, Object merged) {
        AbstractSession session = this.mergeManager.getSession();
        // Without change tracking, the managed holder can be the one of the backup copy.
        return this.isTracked && managed != null && merged != null && isLoaded(mapping, managed)
                && isEqualRelationship(mapping, mapping.getRealAttributeValueFromAttribute(managed, this.source, session), merged, session, true);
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

    private void repeatLater() {
        if (this.repeat != null) {
            this.mergeManager.repeatMerge(this.repeat);
        }
    }

    private Object mergeRelationship(ForeignReferenceMapping mapping, Object value) {
        return mapping instanceof ObjectReferenceMapping ? mergeEntity(mapping, value) : mergeCollection((CollectionMapping) mapping, value);
    }

    private static boolean isMergedRelationship(DatabaseMapping mapping) {
        return mapping instanceof ObjectReferenceMapping || mapping.isOneToManyMapping() || mapping.isManyToManyMapping();
    }

    private Object mergeEntity(ForeignReferenceMapping mapping, Object entity) {
        if (isNewWithPersistOnly(mapping, entity) || this.keepsNewEntities && isNewWithoutCascade(mapping, entity)) {
            return entity;
        }
        mergeCascaded(mapping, entity);
        return getManaged(mapping, entity);
    }

    private Object getManaged(ForeignReferenceMapping mapping, Object entity) {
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
            boolean isPersistOnly = isNewWithPersistOnly(mapping, entity);
            boolean isNew = isPersistOnly || isNewWithoutCascade(mapping, entity);
            if (!isNew) {
                mergeCascaded(mapping, entity);
            }
            // The cascade is for the values of a map, not for its keys.
            boolean hasNewKey = hasNewKey(containerPolicy, element);
            if ((isNew && !isPersistOnly || hasNewKey) && !this.keepsNewEntities) {
                repeatLater();
            } else if (hasNewKey) {
                containerPolicy.addInto(((Map.Entry<?, ?>) element).getKey(), isNew ? entity : getManaged(mapping, entity), container, session);
            } else if (isNew && containerPolicy.isMappedKeyMapPolicy()) {
                MapKeyMapping keyMapping = ((MappedKeyMapContainerPolicy) containerPolicy).getKeyMapping();
                Object key = keyMapping.getTargetVersionOfSourceObject(((Map.Entry<?, ?>) element).getKey(), this.source, this.mergeManager, this.targetSession);
                containerPolicy.addInto(keyMapping.wrapKey(key, session), entity, container, session);
            } else if (isNew) {
                containerPolicy.addInto(element, container, session);
            } else {
                containerPolicy.addInto(containerPolicy.createWrappedObjectFromExistingWrappedObject(element, this.source,
                        mapping.getReferenceDescriptor(), this.mergeManager, this.targetSession), container, session);
            }
        }
        return container;
    }

    private boolean hasNewKey(ContainerPolicy containerPolicy, Object element) {
        return containerPolicy.isMappedKeyMapPolicy() && ((MappedKeyMapContainerPolicy) containerPolicy).getKeyMapping() instanceof ObjectReferenceMapping
                && element instanceof Map.Entry<?, ?> entry && entry.getKey() != null && isNew(entry.getKey());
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
     * Return whether an entity is new and only PERSIST cascades to it. The merge must not register a copy, the record refers
     * to the entity itself until the flush. Another relationship that is merged later can still cascade MERGE to it.
     */
    private boolean isNewWithPersistOnly(ForeignReferenceMapping mapping, Object entity) {
        if (!mapping.isCascadePersist() || mapping.shouldMergeCascadeParts(this.mergeManager) || !isNew(entity)) {
            return false;
        }
        repeatLater();
        return true;
    }

    private boolean isNewWithoutCascade(ForeignReferenceMapping mapping, Object entity) {
        return !mapping.isCascadePersist() && !mapping.shouldMergeCascadeParts(this.mergeManager) && isNew(entity);
    }

    /**
     * Return whether an entity is new and not managed. A deleted entity with a version is
     * not new, this fails for it as every other merge does.
     */
    private boolean isNew(Object entity) {
        if (!(this.mergeManager.getSession() instanceof UnitOfWorkImpl unitOfWork)) {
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
                mapping.setAttributeValueInObject(merged, managedInstance == null ? mapping.getAttributeValueFromObject(value) : copyHolder(mapping, managedInstance));
            } else if (mapping instanceof AggregateMapping nested) {
                Object attribute = mapping.getAttributeValueFromObject(value);
                if (attribute instanceof Record nestedRecord) {
                    attribute = merge(nestedRecord, managedAttribute, nested.getReferenceDescriptor(), value,
                            this.mergeManager, this.targetSession, this.repeat, this.isTracked);
                } else if (attribute != null) {
                    attribute = mergeEmbeddable(nested, attribute, managedAttribute);
                }
                mapping.setAttributeValueInObject(merged, attribute);
            } else if (isMergedRelationship(mapping)) {
                ForeignReferenceMapping reference = (ForeignReferenceMapping) mapping;
                Object attribute = reference.getRealAttributeValueFromObject(value, session);
                boolean keepsManaged = attribute != null && keepsManaged(reference, attribute);
                attribute = attribute == null || keepsManaged ? null : mergeRelationship(reference, attribute);
                if (managedInstance != null && (keepsManaged || refersToSame(reference, managedAttribute, attribute))) {
                    mapping.setAttributeValueInObject(merged, copyHolder(mapping, managedInstance));
                } else {
                    reference.setRealAttributeValueInObject(merged, attribute);
                }
            } else if (mapping instanceof AbstractDirectMapping directMapping) {
                mapping.setAttributeValueInObject(merged, RecordCopyPolicy.cloneDirectValue(mapping.getAttributeValueFromObject(value), directMapping, session));
            } else {
                mapping.mergeIntoObject(merged, true, value, this.mergeManager, this.targetSession);
            }
        }
        return merged;
    }

    /**
     * Copy the holder of a lazy reference without loading it. The backup copy can have the same one, and a setter changes
     * the value in the holder.
     */
    private static Object copyHolder(DatabaseMapping mapping, Object instance) {
        return mapping instanceof ForeignReferenceMapping reference ? reference.getAttributeValueWithClonedValueHolders(instance)
                : mapping.getAttributeValueFromObject(instance);
    }

    /** Return whether nobody has loaded the references, and both are copies of the same one. */
    private static boolean isSameHolder(Object first, Object second) {
        return first instanceof DatabaseValueHolder<?> holder && second instanceof DatabaseValueHolder<?> other
                && !holder.isInstantiated() && !other.isInstantiated() && holder.getRow() != null && holder.getRow() == other.getRow();
    }

    static boolean isLoaded(ForeignReferenceMapping mapping, Object value) {
        return value == null || mapping.getIndirectionPolicy().objectIsInstantiatedOrChanged(value);
    }
}
