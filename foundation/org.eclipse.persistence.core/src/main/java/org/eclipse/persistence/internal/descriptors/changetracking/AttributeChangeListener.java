/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation. All rights reserved.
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
package org.eclipse.persistence.internal.descriptors.changetracking;

import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.descriptors.changetracking.ChangeTracker;
import org.eclipse.persistence.descriptors.changetracking.CollectionChangeEvent;
import org.eclipse.persistence.descriptors.changetracking.CollectionChangeTracker;
import org.eclipse.persistence.exceptions.ValidationException;
import org.eclipse.persistence.indirection.IndirectCollection;
import org.eclipse.persistence.indirection.IndirectMap;
import org.eclipse.persistence.internal.helper.ClassConstants;
import org.eclipse.persistence.internal.sessions.AggregateChangeRecord;
import org.eclipse.persistence.internal.sessions.ObjectChangeSet;
import org.eclipse.persistence.internal.sessions.UnitOfWorkChangeSet;
import org.eclipse.persistence.internal.sessions.UnitOfWorkImpl;
import org.eclipse.persistence.mappings.DatabaseMapping;
import org.eclipse.persistence.sessions.changesets.ChangeRecord;

import java.beans.PropertyChangeEvent;
import java.beans.PropertyChangeListener;
import java.io.Serial;
import java.util.HashMap;
import java.util.Map;

/**
 * <p>
 * <b>Purpose</b>: Define a listener for attribute change tracking.
 * <p>
 * <b>Description</b>: Listener is notified on a PropertyChangeEvent from the object it belongs to.
 * <p>
 * <b>Responsibilities</b>: Set the flag to true and build ObjectChangeSet that includes the
 * ChangeRecords for the changed attributes.
 */
public class AttributeChangeListener extends ObjectChangeListener {
    @Serial
    private static final long serialVersionUID = 7358995121625717946L;

    protected transient ClassDescriptor descriptor;
    protected transient UnitOfWorkImpl uow;
    protected org.eclipse.persistence.internal.sessions.ObjectChangeSet objectChangeSet;
    protected Object owner;
    /** The collections that the database has for aggregates which are not in this object any more, by attribute name. */
    private transient Map<String, Map<String, Object>> originalCollections;

    /**
     * INTERNAL:
     * Create a AttributeChangeListener with a descriptor and unit of work
     */
    public AttributeChangeListener(ClassDescriptor descriptor, UnitOfWorkImpl uow, Object owner) {
        super();
        this.descriptor = descriptor;
        this.uow = uow;
        this.owner = owner;
    }

    /**
     * INTERNAL:
     * Return the object change set associated with this listener
     */
    public org.eclipse.persistence.internal.sessions.ObjectChangeSet getObjectChangeSet() {
        return objectChangeSet;
    }

    /**
     * INTERNAL:
     * Return the object change set associated with this listener
     */
    public void setObjectChangeSet(org.eclipse.persistence.internal.sessions.ObjectChangeSet changeSet) {
        this.objectChangeSet = changeSet;
    }

    /**
     * INTERNAL:
     * Return the descriptor associated with this listener
     */
    public ClassDescriptor getDescriptor() {
        return descriptor;
    }

    /**
     * INTERNAL:
     * Set the descriptor associated with this listener
     */
    public void setDescriptor(ClassDescriptor descriptor) {
        this.descriptor = descriptor;
    }

    /**
     * INTERNAL:
     * Return the unit of work associated with this listener
     */
    public UnitOfWorkImpl getUnitOfWork() {
        return uow;
    }

    /**
     * INTERNAL:
     * Set the unit of work associated with this listener
     */
    public void setUnitOfWork(UnitOfWorkImpl uow) {
        this.uow = uow;
    }

    /**
     * INTERNAL:
     * Return true if the owner still has this listener, and the value in the attribute.
     */
    public boolean isAttributeValue(String attributeName, Object value) {
        if (!(this.owner instanceof ChangeTracker tracker) || tracker._persistence_getPropertyChangeListener() != this) {
            return false;
        }
        DatabaseMapping mapping = this.descriptor.getObjectBuilder().getMappingForAttributeName(attributeName);
        return mapping != null && mapping.getAttributeValueFromObject(this.owner) == value;
    }

    /**
     * PUBLIC:
     * This method creates the object change set if necessary.  It also creates/updates
     * the change record based on the new value.  Object should check the if newValue and
     * oldValue are identical.  If they are identical, do not create PropertyChangeEvent
     * and call this method.
     */
    @Override
    public void propertyChange(PropertyChangeEvent evt) {
        if (this.ignoreEvents){
            return;
        }
        internalPropertyChange(evt);
    }

    /**
     * INTERNAL:
     * This method marks the object as changed.  This method is only
     * called by EclipseLink
     */
    @Override
    public void internalPropertyChange(PropertyChangeEvent evt) {
        if (evt.getNewValue() == evt.getOldValue()) {
            return;
        }

        DatabaseMapping mapping = descriptor.getObjectBuilder().getMappingForAttributeName(evt.getPropertyName());
        //Bug#4127952 Throw an exception indicating there is no mapping for the property name.
        if (mapping == null) {
            throw ValidationException.wrongPropertyNameInChangeEvent(owner.getClass(), evt.getPropertyName());
        }
        if (mapping.isAbstractDirectMapping() || mapping.isTransformationMapping()) {
            //If both newValue and oldValue are null, or newValue is not null and newValue equals oldValue, don't build ChangeRecord
            if (((evt.getNewValue() == null) && (evt.getOldValue() == null)) || ((evt.getNewValue() != null) && (evt.getNewValue()).equals(evt.getOldValue()))) {
                return;
            }
        }

        super.internalPropertyChange(evt);

        if (uow.getUnitOfWorkChangeSet() == null) {
            uow.setUnitOfWorkChangeSet(new UnitOfWorkChangeSet(uow));
        }
        if (objectChangeSet == null) {//only null if new or if in a new UOW
            //add to tracker list to prevent GC of clone if using weak references
            //put it in here so that it only occurs on the 1st change for a particular UOW
            uow.addToChangeTrackedHardList(owner);
            objectChangeSet = getDescriptor().getObjectBuilder().createObjectChangeSet(owner, (UnitOfWorkChangeSet) uow.getUnitOfWorkChangeSet(), false, uow);
        }

        if (evt.getClass().equals(ClassConstants.PropertyChangeEvent_Class)) {
            mapping.updateChangeRecord(evt.getSource(), evt.getNewValue(), evt.getOldValue(), objectChangeSet, getUnitOfWork());
        } else if (evt.getClass().equals(ClassConstants.CollectionChangeEvent_Class) || (evt.getClass().equals(ClassConstants.MapChangeEvent_Class))) {
            mapping.updateCollectionChangeRecord((CollectionChangeEvent)evt, objectChangeSet, getUnitOfWork());
        } else {
            throw ValidationException.wrongChangeEvent(evt.getClass());
        }
    }

    /**
     * INTERNAL:
     * Clear the changes in this listener
     */
    @Override
    public void clearChanges(boolean forRefresh) {
        super.clearChanges(forRefresh);
        if (forRefresh && this.objectChangeSet != null){
            clearChangeSet(this.objectChangeSet);
        }
        this.objectChangeSet = null;
        clearOriginalCollections();
    }

    /**
     * INTERNAL:
     * Return whether an entity in the unit of work has the collection and gets its changes. An aggregate with the same
     * collection must not take them away.
     */
    public static boolean isTrackedByEntity(CollectionChangeTracker collection, UnitOfWorkImpl uow) {
        if (!(collection._persistence_getPropertyChangeListener() instanceof AttributeChangeListener listener)
                || listener.uow != uow || listener.descriptor.isAggregateDescriptor()) {
            return false;
        }
        DatabaseMapping mapping = listener.descriptor.getObjectBuilder().getMappingForAttributeName(collection.getTrackedAttributeName());
        return mapping != null && mapping.getAttributeValueFromObject(listener.owner) == collection;
    }

    /**
     * INTERNAL:
     * Let a collection in an aggregate report its changes.
     */
    public static void trackCollection(CollectionChangeTracker collection, String attributeName, PropertyChangeListener listener) {
        if (collection instanceof IndirectMap<?, ?> map && listener instanceof AttributeChangeListener newListener
                && map._persistence_getPropertyChangeListener() instanceof AttributeChangeListener previousListener
                && previousListener != newListener && previousListener.owner == newListener.owner) {
            // The aggregate has a new listener after a flush. The nested map must not report to the previous one, too.
            Object value = map.isInstantiated() ? map.getValueHolder().getValue() : null;
            while (value instanceof IndirectMap<?, ?> nested && nested._persistence_getPropertyChangeListener() == previousListener) {
                nested._persistence_setPropertyChangeListener(newListener);
                value = nested.isInstantiated() ? nested.getValueHolder().getValue() : null;
            }
        }
        collection.setTrackedAttributeName(attributeName);
        collection._persistence_setPropertyChangeListener(listener);
        if (collection instanceof IndirectCollection<?, ?> indirectCollection) {
            // Without loading it, a list would ignore an element that is in it already.
            indirectCollection.setUseLazyInstantiation(false);
        }
    }

    /**
     * INTERNAL:
     * Keep the collections that the database has for an aggregate. The aggregate leaves this object, and its own changes
     * can belong to another object from now on.
     */
    public void setOriginalCollections(String attributeName, Map<String, Object> collections) {
        if (this.originalCollections == null) {
            if (collections == null) {
                return;
            }
            this.originalCollections = new HashMap<>();
        }
        this.originalCollections.put(attributeName, collections);
    }

    /**
     * INTERNAL:
     * Return the collections that the database has for an aggregate that left this object, or null.
     */
    public Map<String, Object> getOriginalCollections(String attributeName) {
        return this.originalCollections == null ? null : this.originalCollections.get(attributeName);
    }

    /**
     * INTERNAL:
     * Forget the collections of all aggregates that left this object.
     */
    public void clearOriginalCollections() {
        this.originalCollections = null;
    }

    /**
     * Also remove the change sets of aggregates from the unit of work, it would use them again. They are not cleared,
     * another object can have the same record.
     */
    private static void clearChangeSet(ObjectChangeSet changes) {
        for (ChangeRecord record : changes.getChanges()) {
            if (record instanceof AggregateChangeRecord aggregateRecord
                    && aggregateRecord.getChangedObject() instanceof ObjectChangeSet aggregateChanges) {
                clearChangeSet(aggregateChanges);
            }
        }
        if (changes.isAggregate()) {
            ((UnitOfWorkChangeSet)changes.getUOWChangeSet()).getCloneToObjectChangeSet().remove(changes.getUnitOfWorkClone());
        } else {
            changes.clear(true);
        }
    }

    @Override
    public String toString() {
        return getClass().getSimpleName() + "(" + getObjectChangeSet() + ")";
    }
}
