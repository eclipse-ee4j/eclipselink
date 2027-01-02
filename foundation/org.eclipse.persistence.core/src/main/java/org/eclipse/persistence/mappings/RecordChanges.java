/*
 * Copyright (c) 2026, 2027 Contributors to the Eclipse Foundation. All rights reserved.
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

import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;

import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.descriptors.FetchGroupManager;
import org.eclipse.persistence.descriptors.changetracking.CollectionChangeTracker;
import org.eclipse.persistence.descriptors.copying.RecordCopyPolicy;
import org.eclipse.persistence.indirection.IndirectContainer;
import org.eclipse.persistence.indirection.ValueHolderInterface;
import org.eclipse.persistence.internal.descriptors.changetracking.AttributeChangeListener;
import org.eclipse.persistence.internal.indirection.UnitOfWorkValueHolder;
import org.eclipse.persistence.internal.sessions.AggregateChangeRecord;
import org.eclipse.persistence.internal.sessions.DeferrableChangeRecord;
import org.eclipse.persistence.internal.sessions.ObjectChangeSet;
import org.eclipse.persistence.internal.sessions.UnitOfWorkChangeSet;
import org.eclipse.persistence.internal.sessions.UnitOfWorkImpl;
import org.eclipse.persistence.mappings.foundation.AbstractDirectMapping;
import org.eclipse.persistence.sessions.changesets.ChangeRecord;

/**
 * The changes of a record that is replaced more than once in a transaction. They are the difference to the original record,
 * but its collections and class embeddables can change in place, before it is replaced and also later, and then be reused.
 */
final class RecordChanges {

    private RecordChanges() {
    }

    /**
     * Copy a record with the collections that the database has. Any other value is returned itself.
     *
     * @param owner the changes that have the ones of the collections, or null
     */
    static Object copyOriginal(Object value, ClassDescriptor descriptor, ObjectChangeSet owner, UnitOfWorkImpl uow) {
        if (!(value instanceof Record original) || !(descriptor.getCopyPolicy() instanceof RecordCopyPolicy copyPolicy) || copyPolicy.isImmutable()) {
            return value;
        }
        Map<Object, Object> copies = new IdentityHashMap<>();
        collectCopies(original, null, descriptor, copies, owner == null ? null : (UnitOfWorkChangeSet) owner.getUOWChangeSet(), uow);
        return copyPolicy.buildDetachedClone(original, uow, (mapping, component) -> copies.getOrDefault(component, component));
    }

    /**
     * @param original the copy that exists already, or null
     */
    private static void collectCopies(Object record, Object original, ClassDescriptor descriptor, Map<Object, Object> copies, UnitOfWorkChangeSet changes, UnitOfWorkImpl uow) {
        ObjectChangeSet tracked = changes == null ? null : (ObjectChangeSet) changes.getObjectChangeSetForClone(record);
        for (DatabaseMapping mapping : descriptor.getMappings()) {
            Object component = mapping.getAttributeValueFromObject(record);
            if (component == null) {
                continue;
            }
            Object change = tracked == null ? null : tracked.getChangesForAttributeNamed(mapping.getAttributeName());
            Object copy = original == null ? null : mapping.getAttributeValueFromObject(original);
            if (component instanceof Record && mapping.isAggregateObjectMapping()) {
                collectCopies(component, copy, mapping.getReferenceDescriptor(), copies, changes, uow);
            } else {
                copies.put(component, copy != null ? copy : copyComponent(mapping, component, change, uow));
            }
        }
    }

    private static Object copyComponent(DatabaseMapping mapping, Object component, Object change, UnitOfWorkImpl uow) {
        if (mapping instanceof AggregateMapping aggregateMapping && mapping.isAggregateObjectMapping()) {
            ClassDescriptor descriptor = aggregateMapping.getReferenceDescriptor(component, uow);
            if (component instanceof Record) {
                return aggregateMapping.getReferenceDescriptor().getCopyPolicy().buildClone(component, uow);
            }
            Object copy = descriptor.getObjectBuilder().buildNewInstance();
            for (DatabaseMapping nested : descriptor.getMappings()) {
                Object value = nested.getAttributeValueFromObject(component);
                if (nested instanceof ObjectReferenceMapping reference && value != null && RecordMerger.isLoaded(reference, value)) {
                    // A setter changes the value in the same holder.
                    nested.setRealAttributeValueInObject(copy, nested.getRealAttributeValueFromAttribute(value, component, uow));
                } else if (nested instanceof ObjectReferenceMapping reference) {
                    nested.setAttributeValueInObject(copy, reference.getAttributeValueWithClonedValueHolders(component));
                } else {
                    nested.setAttributeValueInObject(copy, value == null ? null : copyComponent(nested, value, null, uow));
                }
            }
            return copy;
        }
        if (mapping instanceof AbstractDirectMapping directMapping) {
            return RecordCopyPolicy.cloneDirectValue(component, directMapping, uow);
        }
        // A change loads the original container itself, so the copy has to load its own.
        if (mapping instanceof ForeignReferenceMapping reference && mapping.isDirectCollectionMapping()
                && component instanceof IndirectContainer<?> container && !container.isInstantiated()) {
            return reference.getIndirectionPolicy().buildIndirectObject((ValueHolderInterface<?>) container.getValueHolder().clone());
        }
        if (!mapping.isCollectionMapping() || !((ForeignReferenceMapping) mapping).getIndirectionPolicy().objectIsInstantiated(component)) {
            return component;
        }
        DeferrableChangeRecord changeRecord = change instanceof DeferrableChangeRecord record ? record : null;
        if (changeRecord != null && changeRecord.getOriginalCollection() != null) {
            return mapping.getContainerPolicy().cloneFor(changeRecord.getOriginalCollection());
        }
        Object copy = mapping.getContainerPolicy().cloneFor(component);
        return changeRecord == null ? copy : changeRecord.getOldValue(copy, uow);
    }

    /**
     * Add what differs from the previous record, or was a change in it, to the changes of a record that is replaced again. A
     * class embeddable or an array can have changed before the original record was copied, then the comparison with the
     * original one does not find that.
     *
     * @param previous the value in the previous record, or null
     * @param previousChanges the result of getChangedAttributes for the previous record
     */
    @SuppressWarnings("unchecked")
    static void addPreviousChanges(Object value, Object previous, Map<String, Object> previousChanges, ObjectChangeSet changes, UnitOfWorkImpl uow) {
        Object comparable = previous != null && previous.getClass() == value.getClass() ? previous : null;
        FetchGroupManager fetchGroupManager = changes.getDescriptor().getFetchGroupManager();
        for (DatabaseMapping mapping : changes.getDescriptor().getMappings()) {
            if (fetchGroupManager != null && !fetchGroupManager.isAttributeFetched(value, mapping.getAttributeName())) {
                continue;
            }
            Object component = mapping.getAttributeValueFromObject(value);
            Object previousComponent = comparable == null ? null : mapping.getAttributeValueFromObject(comparable);
            Object record = changes.getChangesForAttributeNamed(mapping.getAttributeName());
            Object previousChange = previousChanges.get(mapping.getAttributeName());
            if (mapping.isAggregateObjectMapping()) {
                if (component != null && (component != previousComponent || previousChange != null)) {
                    addPreviousChanges(component, previousComponent, previousChange instanceof Map<?, ?> nested ? (Map<String, Object>) nested : Map.of(),
                            getNestedChanges((AggregateMapping) mapping, component, (AggregateChangeRecord) record, changes, uow), uow);
                }
            } else if (record == null && isWritten(mapping, component)
                    && (previousChange != null || comparable == null || component != previousComponent && !mapping.compareObjects(value, comparable, uow))) {
                changes.addChange(mapping.buildChangeRecord(value, changes, uow));
            }
        }
    }

    /**
     * Return the names of the changed attributes, with the same for each embeddable. A change set is reused if its object is
     * in the next record again, so this has to be called before the changes of that are calculated.
     */
    static Map<String, Object> getChangedAttributes(ObjectChangeSet changes) {
        Map<String, Object> attributes = new HashMap<>();
        if (changes != null) {
            for (ChangeRecord change : changes.getChanges()) {
                attributes.put(change.getAttribute(), change instanceof AggregateChangeRecord nested
                        ? getChangedAttributes((ObjectChangeSet) nested.getChangedObject()) : Boolean.TRUE);
            }
        }
        return attributes;
    }

    /**
     * Compare the collections of replaced records with the original ones, they can change after the record was set.
     */
    static void compareRecords(ObjectChangeSet changes, UnitOfWorkImpl uow) {
        for (ChangeRecord change : changes.getChanges()) {
            if (change instanceof AggregateChangeRecord record && record.getChangedObject() instanceof ObjectChangeSet nested) {
                Object value = nested.getUnitOfWorkClone();
                if (value instanceof Record && record.isRecordReplaced()) {
                    compareCollections(value, record.getOldValue(), nested, uow);
                } else {
                    compareRecords(nested, uow);
                }
            }
        }
    }

    private static ChangeRecord getTrackedChange(Object collection, String attributeName) {
        return collection instanceof CollectionChangeTracker tracker && tracker._persistence_getPropertyChangeListener() instanceof AttributeChangeListener listener
                && listener.getObjectChangeSet() != null ? listener.getObjectChangeSet().getChangesForAttributeNamed(attributeName) : null;
    }

    private static void compareCollections(Object value, Object original, ObjectChangeSet changes, UnitOfWorkImpl uow) {
        if (original != null) {
            // A change in place builds the changes of a nested record as if it was new.
            changes.setIsNew(false);
        }
        FetchGroupManager fetchGroupManager = changes.getDescriptor().getFetchGroupManager();
        for (DatabaseMapping mapping : changes.getDescriptor().getMappings()) {
            String attributeName = mapping.getAttributeName();
            if (!mapping.isAggregateObjectMapping() && !mapping.isCollectionMapping()
                    || fetchGroupManager != null && !fetchGroupManager.isAttributeFetched(value, attributeName)) {
                continue;
            }
            Object component = mapping.getAttributeValueFromObject(value);
            Object originalComponent = original == null ? null : mapping.getAttributeValueFromObject(original);
            if (component == null) {
                continue;
            }
            if (component == originalComponent) {
                // It was not loaded yet when the record was replaced, so it has reported its changes.
                ChangeRecord tracked = getTrackedChange(component, attributeName);
                if (tracked != null) {
                    changes.addChange((org.eclipse.persistence.internal.sessions.ChangeRecord) tracked);
                }
                continue;
            }
            AggregateChangeRecord existing = changes.getChangesForAttributeNamed(attributeName) instanceof AggregateChangeRecord record ? record : null;
            if (mapping.isCollectionMapping()) {
                if (!isSameUnloadedCollection(component, originalComponent)) {
                    // The record can come from another object, and a collection that is not loaded is not compared.
                    mapping.instantiateAttribute(value, uow);
                }
                ChangeRecord comparison = mapping.compareForChange(value, original, changes, uow);
                changes.removeChange(attributeName);
                changes.addChange((org.eclipse.persistence.internal.sessions.ChangeRecord) comparison);
            } else {
                ObjectChangeSet nested = getNestedChanges((AggregateMapping) mapping, component, existing, changes, uow);
                compareCollections(component, originalComponent, nested, uow);
                if (existing == null && nested.getChanges().isEmpty()) {
                    changes.removeChange(attributeName);
                }
            }
        }
    }

    /** The original has a copy of the value holder, but both load from the same one. */
    private static boolean isSameUnloadedCollection(Object collection, Object original) {
        return collection instanceof IndirectContainer<?> container && !container.isInstantiated()
                && original instanceof IndirectContainer<?> originalContainer
                && container.getValueHolder() instanceof UnitOfWorkValueHolder<?> holder
                && originalContainer.getValueHolder() instanceof UnitOfWorkValueHolder<?> originalHolder
                && holder.getWrappedValueHolder() != null && holder.getWrappedValueHolder() == originalHolder.getWrappedValueHolder();
    }

    /** Collections are only compared, and what is not loaded has not changed. */
    private static boolean isWritten(DatabaseMapping mapping, Object component) {
        return mapping.isAbstractDirectMapping() || mapping.isTransformationMapping()
                || mapping instanceof ObjectReferenceMapping reference && RecordMerger.isLoaded(reference, component);
    }

    private static ObjectChangeSet getNestedChanges(AggregateMapping mapping, Object component, AggregateChangeRecord record, ObjectChangeSet owner, UnitOfWorkImpl uow) {
        if (record != null) {
            return (ObjectChangeSet) record.getChangedObject();
        }
        AggregateChangeRecord nested = new AggregateChangeRecord(owner);
        nested.setAttribute(mapping.getAttributeName());
        nested.setMapping(mapping);
        nested.setOldValue(component);
        ObjectChangeSet changes = mapping.getReferenceDescriptor(component, uow).getObjectBuilder()
                .createObjectChangeSet(component, (UnitOfWorkChangeSet) owner.getUOWChangeSet(), false, uow);
        nested.setChangedObject(changes);
        owner.addChange(nested);
        return changes;
    }
}
