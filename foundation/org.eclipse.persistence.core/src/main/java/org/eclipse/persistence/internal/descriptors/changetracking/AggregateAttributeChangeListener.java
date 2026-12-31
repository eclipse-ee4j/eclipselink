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
import org.eclipse.persistence.internal.sessions.UnitOfWorkImpl;

import java.beans.PropertyChangeEvent;
import java.io.Serial;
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
public class AggregateAttributeChangeListener extends AttributeChangeListener {
    @Serial
    private static final long serialVersionUID = 4446996577070499378L;

    //Used when the current ChangeListener is within an Aggregate.
    protected AttributeChangeListener parentListener;
    protected String parentAttributeName;
    //Collections that the database has, in an aggregate that is compared and was put into another one.
    private transient Map<String, Object> storedCollections;

    /**
     * Create a AttributeChangeListener with a descriptor and unit of work
     */
    public AggregateAttributeChangeListener(ClassDescriptor descriptor, UnitOfWorkImpl uow, AttributeChangeListener parentListener, String parentAttribute, Object owner) {
        super(descriptor, uow, owner);
        this.parentListener = parentListener;
        this.parentAttributeName = parentAttribute;
    }

    /**
     * This method creates the object change set if necessary.  It also creates/updates
     * the change record based on the new value.  Object should check the if newValue and
     * oldValue are identical.  If they are identical, do not create PropertyChangeEvent
     * and call this method.
     */
    @Override
    public void internalPropertyChange(PropertyChangeEvent evt) {
        super.internalPropertyChange(evt);
        // Also need to raise the event in the parent, to create a change set for it.
        // Only raise the event in parent if something actually changed.
        if (this.objectChangeSet != null && this.parentListener != null) {
            if (evt.getSource() == owner){
                this.parentListener.internalPropertyChange(new PropertyChangeEvent(evt.getSource(), parentAttributeName, evt.getOldValue(), evt.getNewValue()));
            } else {
                // the event's source is not the owner of this change tracking policy - this is a nested aggregate change.
                this.parentListener.internalPropertyChange(new PropertyChangeEvent(owner, parentAttributeName, evt.getOldValue(), evt.getNewValue()));
            }
        }
    }
    /**
     * INTERNAL:
     * Remember the collections that the database has already, by attribute name.
     */
    public void setStoredCollections(Map<String, Object> collections) {
        this.storedCollections = collections;
    }

    /**
     * INTERNAL:
     * Remember the collections that the previous listener of the same aggregate has remembered.
     */
    public void takeStoredCollections(AggregateAttributeChangeListener previous) {
        this.storedCollections = previous.storedCollections;
    }

    /**
     * INTERNAL:
     * Return whether the database has this collection already.
     */
    public boolean isStoredCollection(String attributeName, Object collection) {
        return collection != null && storedCollections != null && storedCollections.get(attributeName) == collection;
    }

    /**
     * Used to control the parent listener;
     */
    public void setParentListener(AttributeChangeListener listener){
        this.parentListener = listener;
    }

    /**
     * INTERNAL:
     * Set the object and the attribute that the aggregate is in.
     *
     * @param descriptor the descriptor of this attribute, each attribute can have its own columns and tables
     */
    public void setParent(AttributeChangeListener listener, String attributeName, ClassDescriptor descriptor) {
        this.parentListener = listener;
        this.parentAttributeName = attributeName;
        this.descriptor = descriptor;
    }

    /**
     * INTERNAL:
     * Return whether the aggregate is in this attribute. The same aggregate can be set in another object, or in another
     * attribute.
     */
    public boolean isIn(AttributeChangeListener listener, String attributeName) {
        return this.parentListener == listener && this.parentAttributeName.equals(attributeName);
    }

    /**
     * INTERNAL:
     * Return whether the aggregate is in another object, or in another attribute.
     */
    public boolean isElsewhere(AttributeChangeListener listener, String attributeName) {
        return this.parentListener != null && !isIn(listener, attributeName);
    }

    /**
     * INTERNAL:
     * Let the parent keep the collections that the database has for its attribute, because the aggregate leaves it.
     */
    public void keepOriginalCollectionsInParent(Map<String, Object> collections) {
        this.parentListener.setOriginalCollections(this.parentAttributeName, collections);
    }
}
