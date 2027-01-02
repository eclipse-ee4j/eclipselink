/*
 * Copyright (c) 1998, 2024 Oracle and/or its affiliates. All rights reserved.
 * Copyright (c) 2026 Contributors to the Eclipse Foundation.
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
//     03/19/2018-2.7.2 Lukas Jungmann
//       - 496836: NullPointerException on ObjectChangeSet.mergeObjectChanges
package org.eclipse.persistence.internal.sessions;

import java.io.Serial;
import java.util.List;

import org.eclipse.persistence.mappings.AggregateMapping;

/**
 * This change Record is used to record the changes for AggregateObjectMapping.
 */
public class AggregateChangeRecord extends ChangeRecord implements org.eclipse.persistence.sessions.changesets.AggregateChangeRecord {
    @Serial
    private static final long serialVersionUID = 7204466280278446841L;

    protected org.eclipse.persistence.sessions.changesets.ObjectChangeSet changedObject;
    protected transient Object oldValue;
    // assign NULL to oldValue to indicate that it has been set to null.
    protected static final String NULL = "NULL";
    private transient boolean isRecordReplaced;
    private transient boolean isOldValueUnreliable;

    /**
     * This default constructor.
     */
    public AggregateChangeRecord() {
        super();
    }

    /**
     * This constructor returns an ChangeRecord representing an AggregateMapping.
     */
    public AggregateChangeRecord(ObjectChangeSet owner) {
        this.owner = owner;
    }

    @Override
    protected void copyMutableState(UnitOfWorkChangeSet mergeTo, UnitOfWorkChangeSet mergeFrom) {
        super.copyMutableState(mergeTo, mergeFrom);
        ObjectChangeSet original = (ObjectChangeSet)changedObject;
        if (changedObject != null) {
            changedObject = mergeTo.mergeObjectChanges(original, mergeFrom);
        }
        if (oldValue instanceof ObjectChangeSet oldChanges) {
            oldValue = oldChanges == original ? changedObject : mergeTo.mergeObjectChanges(oldChanges, mergeFrom);
        }
    }

    /**
     * ADVANCED:
     * This method is used to return the ObjectChangeSet representing the changed Aggregate.
     */
    @Override
    public org.eclipse.persistence.sessions.changesets.ObjectChangeSet getChangedObject() {
        return changedObject;
    }

    /**
     * INTERNAL:
     * This method will be used to merge one record into another
     */
    @Override
    public void mergeRecord(ChangeRecord mergeFromRecord, UnitOfWorkChangeSet mergeToChangeSet, UnitOfWorkChangeSet mergeFromChangeSet) {
        if (this.changedObject == null) {
            this.changedObject = ((AggregateChangeRecord)mergeFromRecord).getChangedObject();
            if(this.changedObject == null) {
                return;
            } else {
                mergeToChangeSet.addObjectChangeSetForIdentity((ObjectChangeSet)this.changedObject, mergeFromChangeSet.getUOWCloneForObjectChangeSet(this.changedObject));
                ((ObjectChangeSet)this.changedObject).updateReferences(mergeToChangeSet, mergeFromChangeSet);
                return;
            }
        }
        ObjectChangeSet change = (ObjectChangeSet)((AggregateChangeRecord)mergeFromRecord).getChangedObject();
        if (change == null) {
            // bug #496836 - incoming change is setting the aggregate to null
            this.changedObject = null;
        } else {
            useClassOf((ObjectChangeSet)this.changedObject, change);
            ((ObjectChangeSet)this.changedObject).mergeObjectChanges(change, mergeToChangeSet, mergeFromChangeSet);
        }
    }

    /**
     * The class of an aggregate can change between two flushes, then the changes are for the new class. This is not a
     * method of ObjectChangeSet, that would change its computed serialVersionUID.
     */
    private static void useClassOf(ObjectChangeSet changes, ObjectChangeSet laterChanges) {
        if (!changes.getClassName().equals(laterChanges.getClassName()) && laterChanges.descriptor != null) {
            changes.className = laterChanges.className;
            changes.classType = laterChanges.classType;
            changes.descriptor = laterChanges.descriptor;
            for (org.eclipse.persistence.sessions.changesets.ChangeRecord record : List.copyOf(changes.getChanges())) {
                if (changes.descriptor.getObjectBuilder().getMappingForAttributeName(record.getAttribute()) == null) {
                    changes.removeChange(record.getAttribute());
                }
            }
        }
    }

    /**
     * INTERNAL:
     * This method is used to set the changed value or values.
     */
    public void setChangedObject(org.eclipse.persistence.sessions.changesets.ObjectChangeSet newValue) {
        changedObject = newValue;
        if(this.oldValue == null) {
            this.oldValue = newValue;
        }
    }

    /**
     * INTERNAL:
     * This method will be used to update the objectsChangeSets references
     * If this is an aggregate change set then there is no need to update the
     * reference as the ChangeSet has no identity outside of this record
     * Check to see if it exists here already to prevent us from creating a little
     * extra garbage.
     */
    @Override
    public void updateReferences(UnitOfWorkChangeSet mergeToChangeSet, UnitOfWorkChangeSet mergeFromChangeSet) {
        Object localChangeSet = mergeToChangeSet.getUOWCloneForObjectChangeSet(this.changedObject);
        if (localChangeSet == null) {
            mergeToChangeSet.addObjectChangeSetForIdentity((ObjectChangeSet)this.changedObject, mergeFromChangeSet.getUOWCloneForObjectChangeSet(this.changedObject));
            // The change set of the aggregate can refer to other objects, for example in a collection.
            if (this.changedObject != null) {
                ((ObjectChangeSet)this.changedObject).updateReferences(mergeToChangeSet, mergeFromChangeSet);
            }
        }
    }

    /**
     * INTERNAL:
     * Return whether the attribute was set to another record. The previous record can still report changes of its
     * collections, they are not for this object any more.
     */
    public boolean isRecordReplaced() {
        return this.isRecordReplaced;
    }

    /**
     * INTERNAL:
     * Set whether the attribute was set to another record.
     */
    public void setRecordReplaced(boolean isRecordReplaced) {
        this.isRecordReplaced = isRecordReplaced;
    }

    /**
     * ADVANCED:
     * If the owning UnitOfWork has shouldChangeRecordKeepOldValue set to true,
     * then return the old value of the attribute represented by this ChangeRecord.
     */
    @Override
    public Object getOldValue() {
        if (oldValue == NULL) {
            return null;
        } else if (oldValue instanceof ObjectChangeSet changeSet) {
            if (changeSet.getUnitOfWorkClone() instanceof Record && this.mapping instanceof AggregateMapping aggregate) {
                return aggregate.getOriginalRecord(changeSet);
            }
            return changeSet.getOldValue();
        } else {
            return this.oldValue;
        }
    }

    /**
     * INTERNAL:
     * Set the old value of the attribute represented by this ChangeRecord.
     */
    public void setOldValue(Object oldValue) {
        if (oldValue == null) {
            this.oldValue = NULL;
        } else {
            this.oldValue = oldValue;
        }
    }

    /**
     * INTERNAL:
     * The old value is not known, or it was set in another object and can have changed there. So it must not be compared
     * with a new value.
     */
    public void setOldValueUnreliable() {
        this.isOldValueUnreliable = true;
    }

    /**
     * INTERNAL:
     * Return whether the old value must not be compared with a new value.
     */
    public boolean isOldValueUnreliable() {
        return this.isOldValueUnreliable;
    }
}
