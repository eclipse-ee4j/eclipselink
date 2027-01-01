/*
 * Copyright (c) 2026, 2027 Contributors to the Eclipse Foundation.
 * Copyright (c) 1998, 2026 Oracle and/or its affiliates. All rights reserved.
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
package org.eclipse.persistence.internal.sessions;

import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.descriptors.changetracking.CollectionChangeEvent;
import org.eclipse.persistence.exceptions.ValidationException;
import org.eclipse.persistence.internal.queries.ContainerPolicy;

import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.Serial;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * <p>
 * <b>Purpose</b>: This class holds the record of the changes made to a collection attribute of
 * an object.
 * <p>
 * <b>Description</b>: Collections must be compared to each other and added and removed objects must
 * be recorded separately.
 */
public class CollectionChangeRecord extends DeferrableChangeRecord implements org.eclipse.persistence.sessions.changesets.CollectionChangeRecord {

    @Serial
    private static final long serialVersionUID = -7223084834715491232L;

    /**
     * Contains the added values to the collection and their corresponding ChangeSets.
     */
    protected Map<ObjectChangeSet, ObjectChangeSet> addObjectList;

    /**
     * Contains the added values to the collection and their corresponding ChangeSets in order.
     */
    protected List<ObjectChangeSet> orderedAddObjects;

    /**
     * Contains the added values index to the collection.
     */
    protected Map<ObjectChangeSet, Integer> orderedAddObjectIndices;

    /**
     * Contains OrderedChangeObjects representing each change made to the collection.
     */
    protected List<OrderedChangeObject> orderedChangeObjectList;

    /**
     * Contains the removed values to the collection and their corresponding ChangeSets.
     */
    protected Map<Integer, ObjectChangeSet> orderedRemoveObjects;

    /**
     * Contains the removed values index to the collection.
     */
    protected transient List<Integer> orderedRemoveObjectIndices;

    /**
     * Contains a list of extra adds.  These extra adds are used by attribute change tracking
     * to replicate behavior when someone adds the same object to a list and removes it once.
     * In this case the object should still appear once in the change set.
     */
     protected transient List<ObjectChangeSet> addOverFlow;

    /**
     * Contains the removed values from the collection and their corresponding ChangeSets.
     */
    protected Map<ObjectChangeSet, ObjectChangeSet> removeObjectList;

    /**
     * Contains the map keys of the added values, a value can have several keys. The key in the ObjectChangeSet is not
     * enough: all collections share it, and it is lost when the changes of several flushes are merged.
     */
    protected Map<ObjectChangeSet, List<Object>> addObjectKeys;

    /**
     * Contains the map keys of the removed values.
     */
    protected Map<ObjectChangeSet, List<Object>> removeObjectKeys;

    /**
     * Indicates whether IndirectList's order has been repaired.
     */
    protected boolean orderHasBeenRepaired;

    /**
     * This default constructor.
     */
    public CollectionChangeRecord() {
        super();
    }

    /**
     * Constructor for the ChangeRecord representing a collection mapping
     * @param owner the changeSet that uses this record
     */
    public CollectionChangeRecord(ObjectChangeSet owner) {
        this.owner = owner;
    }

    /** Restore the derived removal order omitted by default serialization. */
    private void readObject(ObjectInputStream stream) throws IOException, ClassNotFoundException {
        stream.defaultReadObject();
        if (this.orderedRemoveObjects != null) {
            this.orderedRemoveObjectIndices = new ArrayList<>(this.orderedRemoveObjects.keySet());
            this.orderedRemoveObjectIndices.sort(null);
        }
    }

    @Override
    protected void copyMutableState(UnitOfWorkChangeSet mergeTo, UnitOfWorkChangeSet mergeFrom) {
        super.copyMutableState(mergeTo, mergeFrom);
        if (addObjectList != null) {
            addObjectList = new IdentityHashMap<>(addObjectList);
        }
        if (removeObjectList != null) {
            removeObjectList = new IdentityHashMap<>(removeObjectList);
        }
        addObjectKeys = copyObjectKeys(addObjectKeys);
        removeObjectKeys = copyObjectKeys(removeObjectKeys);
        if (orderedAddObjects != null) {
            orderedAddObjects = new ArrayList<>(orderedAddObjects);
        }
        if (orderedAddObjectIndices != null) {
            orderedAddObjectIndices = new IdentityHashMap<>(orderedAddObjectIndices);
        }
        if (orderedRemoveObjects != null) {
            orderedRemoveObjects = new HashMap<>(orderedRemoveObjects);
        }
        if (orderedRemoveObjectIndices != null) {
            orderedRemoveObjectIndices = new ArrayList<>(orderedRemoveObjectIndices);
        }
        if (addOverFlow != null) {
            addOverFlow = copyChangeSetList(addOverFlow, mergeTo, mergeFrom);
        }
        if (orderedChangeObjectList != null) {
            List<OrderedChangeObject> copies = new ArrayList<>(orderedChangeObjectList.size());
            for (OrderedChangeObject change : orderedChangeObjectList) {
                copies.add(new OrderedChangeObject(change.getChangeType(), change.getIndex(),
                        mergeTo.findOrIntegrateObjectChangeSet(change.getChangeSet(), mergeFrom), change.getAddedOrRemovedObject()));
            }
            orderedChangeObjectList = copies;
        }
    }

    /**
     * Copy a list of change-set references using the destination's canonical identities.
     */
    private static List<ObjectChangeSet> copyChangeSetList(List<ObjectChangeSet> changes, UnitOfWorkChangeSet mergeTo, UnitOfWorkChangeSet mergeFrom) {
        List<ObjectChangeSet> copies = new ArrayList<>(changes.size());
        for (ObjectChangeSet change : changes) {
            copies.add(mergeTo.findOrIntegrateObjectChangeSet(change, mergeFrom));
        }
        return copies;
    }

    /**
     * Copy EIS entries, which may be change sets or simple application values.
     */
    protected static List<Object> copyMixedChangeSetList(List<?> entries, UnitOfWorkChangeSet mergeTo, UnitOfWorkChangeSet mergeFrom) {
        if (entries == null) {
            return null;
        }
        List<Object> copies = new ArrayList<>(entries.size());
        for (Object entry : entries) {
            if (entry instanceof ObjectChangeSet change) {
                entry = change.isAggregate() ? mergeTo.mergeObjectChanges(change, mergeFrom)
                        : mergeTo.findOrIntegrateObjectChangeSet(change, mergeFrom);
            }
            copies.add(entry);
        }
        return copies;
    }

    /**
     * This method takes a Map of objects, converts these into ObjectChangeSets.
     */
    public void addAdditionChange(Map objectChanges, ContainerPolicy cp, UnitOfWorkChangeSet changeSet, AbstractSession session) {
        Iterator enumtr = objectChanges.values().iterator();
        while (enumtr.hasNext()) {
            Object object = cp.unwrapElement(enumtr.next());
            ObjectChangeSet change = session.getDescriptor(object.getClass()).getObjectBuilder().createObjectChangeSet(object, changeSet, session);
            if (change.hasKeys()){
                // if change set has keys this is a map comparison.  Maps are
                // not supported in change tracking so do not need to prevent duplicates
                // when map support is added this will have to be refactored
                getAddObjectList().put(change, change);
                if (cp.isMapPolicy()) {
                    this.addObjectKeys = putObjectKey(this.addObjectKeys, change, change.getNewKey());
                }
            } else {
                if (getRemoveObjectList().containsKey(change)) {
                    getRemoveObjectList().remove(change);
                } else {
                    getAddObjectList().put(change, change);
                }
            }
        }
    }

    /**
     * This method takes a list of objects and converts them into
     * ObjectChangeSets. This method should only be called from a
     * ListContainerPolicy. Additions to the list are made by index, hence,
     * the second Map of objectChangesIndices.
     */
    public void addOrderedAdditionChange(List<Object> orderedObjectsToAdd, Map<Object, Integer> objectChangesIndices, UnitOfWorkChangeSet changeSet, AbstractSession session) {
        for (Object object : orderedObjectsToAdd) {
            ObjectChangeSet change = session.getDescriptor(object.getClass()).getObjectBuilder().createObjectChangeSet(object, changeSet, session);
            getOrderedAddObjects().add(change);
            getOrderedAddObjectIndices().put(change, objectChangesIndices.get(object));
        }
    }

    /**
     * This method takes a map of objects and converts them into
     * ObjectChangeSets. This method should only be called from a
     * ListContainerPolicy. Deletions from the list is made by index, hence,
     * the second Vector of indicesToRemove.
     */
    public void addOrderedRemoveChange(List<Integer> indicesToRemove, Map objectChanges, UnitOfWorkChangeSet changeSet, AbstractSession session) {
        this.orderedRemoveObjectIndices = indicesToRemove;

        for (Integer index : indicesToRemove) {
            Object object = objectChanges.get(index);
            ObjectChangeSet change = session.getDescriptor(object.getClass()).getObjectBuilder().createObjectChangeSet(object, changeSet, session);
            getOrderedRemoveObjects().put(index, change);
        }
    }

    /**
     * This method takes a Map of objects, converts these into ObjectChangeSets.
     */
    public void addRemoveChange(Map objectChanges, ContainerPolicy cp, UnitOfWorkChangeSet changeSet, AbstractSession session) {
        // There is no need to keep track of removed new objects because it will not be in the backup,
        // It will not be in the backup because it is new.
        if(objectChanges.isEmpty()) {
            return;
        }
        ClassDescriptor descriptor = this.mapping.getReferenceDescriptor();
        boolean hasChildren = (descriptor.hasInheritance() && descriptor.getInheritancePolicy().hasChildren())
                || descriptor.hasTablePerClassPolicy();
        Iterator enumtr = cp.getChangeValuesFrom(objectChanges);
        while (enumtr.hasNext()) {
            Object entry = enumtr.next();
            Object object = cp.unwrapElement(entry);
            if (hasChildren) {
                descriptor = getReferenceDescriptor(object, session);
            }
            ObjectChangeSet change = descriptor.getObjectBuilder().createObjectChangeSet(object, changeSet, session);
            if (change.hasKeys()) {
                // if change set has keys this is a map comparison.  Maps are
                // not support in change tracking so do not need to prevent duplicates
                // when map support is added this will have to be refactored
                getRemoveObjectList().put(change, change);
            } else {
                if (getAddObjectList().containsKey(change)) {
                    getAddObjectList().remove(change);
                } else {
                    getRemoveObjectList().put(change, change);
                }
            }
            if (cp.isMapPolicy() && entry instanceof Map.Entry<?, ?> mapEntry && getRemoveObjectList().containsKey(change)) {
                this.removeObjectKeys = putObjectKey(this.removeObjectKeys, change, mapEntry.getKey());
            }
        }
    }

    /**
     * ADVANCED:
     * This method returns the collection of ChangeSets that were added to the collection.
     */
    @Override
    public Map<ObjectChangeSet, ObjectChangeSet> getAddObjectList() {
        if (addObjectList == null) {
            addObjectList = new IdentityHashMap(10);
        }
        return addObjectList;
    }

    /**
     * INTERNAL:
     * Return the keys of a value that was added to a map. The key is null if it is not known.
     */
    public List<Object> getAddObjectKeys(ObjectChangeSet change) {
        List<Object> keys = this.addObjectKeys == null ? null : this.addObjectKeys.get(change);
        return keys == null ? Collections.singletonList(change.getNewKey()) : keys;
    }

    /**
     * INTERNAL:
     * Return the keys of a value that was removed from a map. The key is null if it is not known.
     */
    public List<Object> getRemoveObjectKeys(ObjectChangeSet change) {
        List<Object> keys = this.removeObjectKeys == null ? null : this.removeObjectKeys.get(change);
        return keys == null ? Collections.singletonList(change.getOldKey()) : keys;
    }

    /**
     * INTERNAL:
     * Record that a value was added to a map. This cancels its removal only if the key is the same, otherwise the
     * value was moved to another key, and it is in both lists.
     */
    public void recordMapAddition(ObjectChangeSet change, Object key) {
        if (!cancelMapChange(getRemoveObjectList(), this.removeObjectKeys, change, key)) {
            getAddObjectList().put(change, change);
            if (key != null && !hasSeveralKeysPerValue() && this.addObjectKeys != null) {
                this.addObjectKeys.remove(change);
            }
            this.addObjectKeys = putObjectKey(this.addObjectKeys, change, key);
        }
    }

    /**
     * INTERNAL:
     * Record that a value was removed from a map. This cancels its addition only if the key is the same, otherwise
     * the value was added with another key before, and it was moved.
     */
    public void recordMapRemoval(ObjectChangeSet change, Object key) {
        if (!cancelMapChange(getAddObjectList(), this.addObjectKeys, change, key)) {
            getRemoveObjectList().put(change, change);
            if (hasSeveralKeysPerValue() || this.removeObjectKeys == null || !this.removeObjectKeys.containsKey(change)) {
                this.removeObjectKeys = putObjectKey(this.removeObjectKeys, change, key);
            }
        }
    }

    /**
     * Return false if the key is an attribute of the value. The last added and the first removed key count then: the
     * attribute can change several times.
     */
    private boolean hasSeveralKeysPerValue() {
        return getMapping().getContainerPolicy().isMappedKeyMapPolicy();
    }

    /** Take a key out of the opposite list. A change without a key matches each key. */
    private static boolean cancelMapChange(Map<ObjectChangeSet, ObjectChangeSet> list, Map<ObjectChangeSet, List<Object>> objectKeys,
                                           ObjectChangeSet change, Object key) {
        if (!list.containsKey(change)) {
            return false;
        }
        List<Object> keys = objectKeys == null ? null : objectKeys.get(change);
        if (keys != null && key != null) {
            if (!keys.remove(key)) {
                return false;
            }
            if (!keys.isEmpty()) {
                return true;
            }
        }
        list.remove(change);
        if (objectKeys != null) {
            objectKeys.remove(change);
        }
        return true;
    }

    /**
     * INTERNAL:
     * Replace the change set of an added value. The replacement gets its keys in addition to its own ones, a map can have
     * a managed and a detached instance of the same entity.
     */
    public void replaceAddition(ObjectChangeSet change, ObjectChangeSet replacement) {
        getAddObjectList().remove(change);
        List<Object> keys = this.addObjectKeys == null ? null : this.addObjectKeys.remove(change);
        if (keys == null) {
            getAddObjectList().put(replacement, replacement);
        } else {
            for (Object key : keys) {
                recordMapAddition(replacement, key);
            }
        }
    }

    /**
     * INTERNAL:
     * Return the object that has the collection.
     */
    public Object getOwnerClone() {
        return ((ObjectChangeSet)getOwner()).getUnitOfWorkClone();
    }

    /** Only maps have keys, other collections do not need the additional map. */
    private static Map<ObjectChangeSet, List<Object>> putObjectKey(Map<ObjectChangeSet, List<Object>> objectKeys, ObjectChangeSet change, Object key) {
        if (key == null) {
            return objectKeys;
        }
        Map<ObjectChangeSet, List<Object>> result = objectKeys == null ? new IdentityHashMap<>() : objectKeys;
        List<Object> keys = result.computeIfAbsent(change, unused -> new ArrayList<>(1));
        if (!keys.contains(key)) {
            keys.add(key);
        }
        return result;
    }

    private static Map<ObjectChangeSet, List<Object>> copyObjectKeys(Map<ObjectChangeSet, List<Object>> objectKeys) {
        if (objectKeys == null) {
            return null;
        }
        Map<ObjectChangeSet, List<Object>> copy = new IdentityHashMap<>(objectKeys);
        copy.replaceAll((change, keys) -> new ArrayList<>(keys));
        return copy;
    }

    /**
     * Returns a list of extra adds.
     * These extra adds are used by attribute change tracking
     * to replicate behavior when someone adds the same object to a list and removes it once.
     * In this case the object should still appear once in the change set.
     */
    public List<ObjectChangeSet> getAddOverFlow() {
        if (addOverFlow == null) {
            addOverFlow = new ArrayList();
        }
        return addOverFlow;
    }

    /**
     * Returns descriptor corresponding to the object.
     */
    ClassDescriptor getReferenceDescriptor(Object object, AbstractSession session) {
        return session.getClassDescriptor(object);
    }

    /**
     * PUBLIC:
     * This method returns the Map that contains the removed values from the collection
     * and their corresponding ChangeSets.
     */
    @Override
    public Map<ObjectChangeSet, ObjectChangeSet> getRemoveObjectList() {
        if (removeObjectList == null) {
            removeObjectList = new IdentityHashMap();
        }
        return removeObjectList;
    }

    /**
     * PUBLIC:
     * Returns true if the change set has changes.
     */
    @Override
    public boolean hasChanges() {
        return (!(  (this.addObjectList == null || this.addObjectList.isEmpty()) &&
                    (this.removeObjectList == null || this.removeObjectList.isEmpty()) &&
                    (this.orderedAddObjects == null || this.orderedAddObjects.isEmpty()) &&
                    (this.orderedRemoveObjects == null || this.orderedRemoveObjects.isEmpty()) &&
                    (this.orderedChangeObjectList == null || this.orderedChangeObjectList.isEmpty())))
                || getOwner().isNew();
    }

    /**
     * This method will be used to merge one record into another.
     */
    @Override
    public void mergeRecord(ChangeRecord mergeFromRecord, UnitOfWorkChangeSet mergeToChangeSet, UnitOfWorkChangeSet mergeFromChangeSet) {
        if (((DeferrableChangeRecord)mergeFromRecord).isDeferred()){
            if (this.hasChanges()){
                //merging into existing change record need to combine changes
                mergeFromRecord.getMapping().calculateDeferredChanges(mergeFromRecord, mergeToChangeSet.getSession());
            }else{
                if (! this.isDeferred){
                    this.originalCollection = ((DeferrableChangeRecord)mergeFromRecord).originalCollection;
                }
                this.isDeferred = true;
                this.latestCollection = ((DeferrableChangeRecord)mergeFromRecord).latestCollection;
                return;
            }
        }
        if (hasObjectKeys() || ((CollectionChangeRecord)mergeFromRecord).hasObjectKeys()) {
            mergeMapChanges((CollectionChangeRecord)mergeFromRecord, mergeToChangeSet, mergeFromChangeSet);
            return;
        }
        Map<ObjectChangeSet, ObjectChangeSet> changeSets = new HashMap<>();
        Iterator<ObjectChangeSet> addEnum = ((CollectionChangeRecord)mergeFromRecord).getAddObjectList().keySet().iterator();
        while (addEnum.hasNext()) {
            ObjectChangeSet mergingObject = addEnum.next();
            ObjectChangeSet localChangeSet = mergeToChangeSet.findOrIntegrateObjectChangeSet(mergingObject, mergeFromChangeSet);
            if (getRemoveObjectList().containsKey(localChangeSet)) {
                getRemoveObjectList().remove(localChangeSet);
            } else {
                changeSets.put(localChangeSet, localChangeSet);
            }
        }
        getAddObjectList().putAll(changeSets);
        changeSets = new HashMap<>();
        Iterator<ObjectChangeSet> removeEnum = ((CollectionChangeRecord)mergeFromRecord).getRemoveObjectList().keySet().iterator();
        while (removeEnum.hasNext()) {
            ObjectChangeSet mergingObject = removeEnum.next();
            ObjectChangeSet localChangeSet = mergeToChangeSet.findOrIntegrateObjectChangeSet(mergingObject, mergeFromChangeSet);
            if (getAddObjectList().containsKey(localChangeSet)) {
                getAddObjectList().remove(localChangeSet);
            } else {
                changeSets.put(localChangeSet, localChangeSet);
            }
        }
        getRemoveObjectList().putAll(changeSets);
        CollectionChangeRecord incoming = (CollectionChangeRecord)mergeFromRecord;
        if (getOrderedChangeObjectList().isEmpty() && incoming.getOrderedChangeObjectList().isEmpty()) {
            mergeOrderedChanges(incoming, mergeToChangeSet, mergeFromChangeSet);
        }
        this.orderHasBeenRepaired |= incoming.orderHasBeenRepaired;
        // Merge ordered attribute change tracking events in their original order.
        List<OrderedChangeObject> orderedChangeSets = new ArrayList<>();
        Iterator<OrderedChangeObject> orderedChangeObjectEnum = ((CollectionChangeRecord)mergeFromRecord).getOrderedChangeObjectList().iterator();
        while (orderedChangeObjectEnum.hasNext()) {
            OrderedChangeObject changeObject = orderedChangeObjectEnum.next();
            ObjectChangeSet mergingObject = changeObject.getChangeSet();
            ObjectChangeSet localChangeSet = mergeToChangeSet.findOrIntegrateObjectChangeSet(mergingObject, mergeFromChangeSet);

            OrderedChangeObject orderedChangeObject = new OrderedChangeObject(changeObject.getChangeType(), changeObject.getIndex(), localChangeSet);
            orderedChangeSets.add(orderedChangeObject);
        }
        getOrderedChangeObjectList().addAll(orderedChangeSets);
    }

    private boolean hasObjectKeys() {
        return this.addObjectKeys != null || this.removeObjectKeys != null;
    }

    /**
     * Merge later changes of a map. A replaced value is a removal and an addition of the same key, and removals are
     * applied before additions.
     */
    private void mergeMapChanges(CollectionChangeRecord incoming, UnitOfWorkChangeSet mergeTo, UnitOfWorkChangeSet mergeFrom) {
        if (incoming == this) {
            // An object that is merged again after a flush can still use the change set of the first flush.
            return;
        }
        for (ObjectChangeSet change : incoming.getRemoveObjectList().keySet()) {
            ObjectChangeSet localChange = mergeTo.findOrIntegrateObjectChangeSet(change, mergeFrom);
            for (Object key : incoming.getRemoveObjectKeys(change)) {
                recordMapRemoval(localChange, key);
            }
        }
        for (ObjectChangeSet change : incoming.getAddObjectList().keySet()) {
            ObjectChangeSet localChange = mergeTo.findOrIntegrateObjectChangeSet(change, mergeFrom);
            for (Object key : incoming.getAddObjectKeys(change)) {
                recordMapAddition(localChange, key);
            }
        }
    }

    /**
     * Compose deferred list changes. Removal indices refer to the list before
     * each calculation, while addition indices refer to the list after it.
     * Incoming removals must therefore be translated back to the original list,
     * and surviving additions forward to the final list.
     */
    private void mergeOrderedChanges(CollectionChangeRecord incoming, UnitOfWorkChangeSet mergeTo, UnitOfWorkChangeSet mergeFrom) {
        if ((incoming.orderedAddObjects == null || incoming.orderedAddObjects.isEmpty())
                && (incoming.orderedRemoveObjects == null || incoming.orderedRemoveObjects.isEmpty())) {
            return;
        }
        TreeMap<Integer, ObjectChangeSet> previousAdds = new TreeMap<>();
        for (ObjectChangeSet change : getOrderedAddObjects()) {
            previousAdds.put(getOrderedAddObjectIndex(change), change);
        }
        TreeMap<Integer, ObjectChangeSet> previousRemoves = new TreeMap<>(getOrderedRemoveObjects());
        TreeMap<Integer, ObjectChangeSet> incomingRemoves = new TreeMap<>(incoming.getOrderedRemoveObjects());
        TreeMap<Integer, ObjectChangeSet> incomingAdds = new TreeMap<>();
        for (ObjectChangeSet change : incoming.getOrderedAddObjects()) {
            incomingAdds.put(incoming.getOrderedAddObjectIndex(change), mergeTo.findOrIntegrateObjectChangeSet(change, mergeFrom));
        }

        for (Map.Entry<Integer, ObjectChangeSet> removal : incomingRemoves.entrySet()) {
            int index = removal.getKey();
            if (!previousAdds.containsKey(index)) {
                // Undo the first delta's insertions, then its removals. An
                // incoming removal of an earlier addition cancels that addition.
                int originalIndex = index - previousAdds.headMap(index).size();
                for (Integer removedIndex : previousRemoves.keySet()) {
                    if (removedIndex > originalIndex) {
                        break;
                    }
                    originalIndex++;
                }
                getOrderedRemoveObjects().put(originalIndex,
                        mergeTo.findOrIntegrateObjectChangeSet(removal.getValue(), mergeFrom));
            }
        }

        TreeMap<Integer, ObjectChangeSet> finalAdds = new TreeMap<>(incomingAdds);
        for (Map.Entry<Integer, ObjectChangeSet> addition : previousAdds.entrySet()) {
            int index = addition.getKey();
            if (!incomingRemoves.containsKey(index)) {
                index -= incomingRemoves.headMap(index).size();
                for (Integer addedIndex : incomingAdds.keySet()) {
                    if (addedIndex > index) {
                        break;
                    }
                    index++;
                }
                finalAdds.put(index, addition.getValue());
            }
        }
        this.orderedAddObjects = new ArrayList<>(finalAdds.values());
        this.orderedAddObjectIndices = new IdentityHashMap<>();
        for (Map.Entry<Integer, ObjectChangeSet> addition : finalAdds.entrySet()) {
            this.orderedAddObjectIndices.put(addition.getValue(), addition.getKey());
        }
        this.orderedRemoveObjectIndices = new ArrayList<>(getOrderedRemoveObjects().keySet());
        this.orderedRemoveObjectIndices.sort(null);
    }

    /**
     * Sets the Added objects list.
     */
    public void setAddObjectList(Map<ObjectChangeSet, ObjectChangeSet> objectChangesList) {
        this.addObjectList = objectChangesList;
    }

    /**
     * Sets the removed objects list.
     */
    public void setRemoveObjectList(Map<ObjectChangeSet, ObjectChangeSet> objectChangesList) {
        this.removeObjectList = objectChangesList;
    }

    /**
     * This method will be used to update the objectsChangeSets references.
     */
    @Override
    public void updateReferences(UnitOfWorkChangeSet mergeToChangeSet, UnitOfWorkChangeSet mergeFromChangeSet) {
        Map addList = new IdentityHashMap(this.getAddObjectList().size() + 1);
        Map removeList = new IdentityHashMap(this.getRemoveObjectList().size() + 1);
        // If we have ordered lists we need to iterate through those.
        if (!getOrderedAddObjects().isEmpty() || !getOrderedRemoveObjectIndices().isEmpty()) {
            // Do the ordered adds first ...
            List<ObjectChangeSet> orderedAddList = new ArrayList(getOrderedAddObjects().size());
            Map orderedAddListIndices = new IdentityHashMap(getOrderedAddObjectIndices().size());

            for (int i = 0; i < getOrderedAddObjects().size(); i++) {
                ObjectChangeSet changeSet = getOrderedAddObjects().get(i);
                ObjectChangeSet localChangeSet = mergeToChangeSet.findOrIntegrateObjectChangeSet(changeSet, mergeFromChangeSet);

                orderedAddList.add(localChangeSet);
                orderedAddListIndices.put(localChangeSet, getOrderedAddObjectIndices().get(changeSet));

                // Object was actually added and not moved.
                if (getAddObjectList().containsKey(changeSet)) {
                    addList.put(localChangeSet, localChangeSet);
                }
            }

            setOrderedAddObjects(orderedAddList);
            setOrderedAddObjectIndices(orderedAddListIndices);

            // Do the ordered removes now ...
            Map orderedRemoveList = new HashMap(getOrderedRemoveObjects().size());
            for (Object index : getOrderedRemoveObjects().keySet()) {
                ObjectChangeSet changeSet = getOrderedRemoveObjects().get(index);
                ObjectChangeSet localChangeSet = mergeToChangeSet.findOrIntegrateObjectChangeSet(changeSet, mergeFromChangeSet);

                orderedRemoveList.put(index, localChangeSet);

                // Object was actually removed and not moved.
                if (getRemoveObjectList().containsKey(changeSet)) {
                    removeList.put(localChangeSet, localChangeSet);
                }
            }

            setOrderedRemoveObjects(orderedRemoveList);
            // Don't need to worry about the vector of indices (Integer's), just leave them as is.
        } else {
            // Only the record of a map has keys. A value can be in a list as well, its change set has a key then.
            boolean hasKeys = hasObjectKeys();
            Map<ObjectChangeSet, List<Object>> addKeys = null;
            Iterator<ObjectChangeSet> changes = getAddObjectList().values().iterator();
            while (changes.hasNext()) {
                ObjectChangeSet changeSet = changes.next();
                ObjectChangeSet localChangeSet = mergeToChangeSet.findOrIntegrateObjectChangeSet(changeSet, mergeFromChangeSet);
                addList.put(localChangeSet, localChangeSet);
                if (hasKeys) {
                    for (Object key : getAddObjectKeys(changeSet)) {
                        addKeys = putObjectKey(addKeys, localChangeSet, key);
                    }
                }
            }

            Map<ObjectChangeSet, List<Object>> removeKeys = null;
            changes = getRemoveObjectList().values().iterator();
            while (changes.hasNext()) {
                ObjectChangeSet changeSet = changes.next();
                ObjectChangeSet localChangeSet = mergeToChangeSet.findOrIntegrateObjectChangeSet(changeSet, mergeFromChangeSet);
                removeList.put(localChangeSet, localChangeSet);
                if (hasKeys) {
                    for (Object key : getRemoveObjectKeys(changeSet)) {
                        removeKeys = putObjectKey(removeKeys, localChangeSet, key);
                    }
                }
            }
            this.addObjectKeys = addKeys;
            this.removeObjectKeys = removeKeys;
        }

        setAddObjectList(addList);
        setRemoveObjectList(removeList);

        // Attribute change tracking: the OrderedChangeObjects must reference the same
        // ObjectChangeSet instances as the add/remove lists, which are identity maps.
        if (this.orderedChangeObjectList != null && !this.orderedChangeObjectList.isEmpty()) {
            List<OrderedChangeObject> orderedChangeSets = new ArrayList<>(this.orderedChangeObjectList.size());
            for (OrderedChangeObject changeObject : this.orderedChangeObjectList) {
                ObjectChangeSet localChangeSet = mergeToChangeSet.findOrIntegrateObjectChangeSet(changeObject.getChangeSet(), mergeFromChangeSet);
                orderedChangeSets.add(new OrderedChangeObject(changeObject.getChangeType(), changeObject.getIndex(), localChangeSet, changeObject.getAddedOrRemovedObject()));
            }
            setOrderedChangeObjectList(orderedChangeSets);
        }
    }

    /**
     * This method returns the collection of ChangeSets in the order they were
     * added to the collection. This list includes those objects that were
     * moved within the collection.
     */
    public List<ObjectChangeSet> getOrderedAddObjects() {
        if (orderedAddObjects == null) {
            orderedAddObjects = new ArrayList();
        }

        return orderedAddObjects;
    }

    /**
     * This method returns the index of an object added to the collection.
     */
    public Integer getOrderedAddObjectIndex(ObjectChangeSet changes) {
        return getOrderedAddObjectIndices().get(changes);
    }

    /**
     * This method returns the collection of ChangeSets that they were
     * added to the collection.
     */
    public Map<ObjectChangeSet, Integer> getOrderedAddObjectIndices() {
        if (orderedAddObjectIndices == null) {
            orderedAddObjectIndices = new IdentityHashMap();
        }

        return orderedAddObjectIndices;
    }

    /**
     * This method returns the Vector of OrderedChangeObjects. These objects represent
     * all changes made to the collection, and their order in the vector represents the order
     * they were performed.
     */
    public List<OrderedChangeObject> getOrderedChangeObjectList() {
        if (orderedChangeObjectList == null) {
            orderedChangeObjectList = new ArrayList();
        }

        return orderedChangeObjectList;
    }

    /**
     * This method returns the ordered list of indices to remove from the collection.
     */
    public List<Integer> getOrderedRemoveObjectIndices() {
        if (this.orderedRemoveObjectIndices == null) {
            this.orderedRemoveObjectIndices = new ArrayList();
        }

        return this.orderedRemoveObjectIndices;
    }

    /**
     * This method returns the index of an object removed from the collection.
     */
    public Object getOrderedRemoveObject(Integer index) {
        return getOrderedRemoveObjects().get(index);
    }

    /**
     * This method returns the collection of ChangeSets of objects removed from
     * the collection.
     */
    public Map<Integer, ObjectChangeSet> getOrderedRemoveObjects() {
        if (this.orderedRemoveObjects == null) {
            this.orderedRemoveObjects = new HashMap();
        }

        return this.orderedRemoveObjects;
    }

    /**
     * Sets collection of ChangeSets (and their respective index) that they
     * were added to the collection.
     */
    public void setOrderedAddObjectIndices(Map<ObjectChangeSet, Integer> orderedAddObjectIndices) {
        this.orderedAddObjectIndices = orderedAddObjectIndices;
    }

    /**
     * Sets collection of ChangeSets that they were added to the collection.
     */
    public void setOrderedAddObjects(List<ObjectChangeSet> orderedAddObjects) {
        this.orderedAddObjects = orderedAddObjects;
    }

    public void setOrderedChangeObjectList(List<OrderedChangeObject> orderedChangeObjectList) {
        this.orderedChangeObjectList = orderedChangeObjectList;
    }

    /**
     * Sets collection of ChangeSets that they were removed from the collection.
     */
    public void setOrderedRemoveObjects(Map<Integer, ObjectChangeSet> orderedRemoveObjects) {
        this.orderedRemoveObjects = orderedRemoveObjects;
    }

    /**
     * The same size as original list,
     * at the i-th position holds the index of the i-th original object in the current list (-1 if the object was removed):
     * for example: {0, -1, 1, -1, 3} means that:
     *   previous(0) == current(0);
     *   previous(1) was removed;
     *   previous(2) == current(1);
     *   previous(3) was removed;
     *   previous(4) == current(3);
     */
    public List<Integer> getCurrentIndexesOfOriginalObjects(List newList) {
        int newSize = newList.size();
        List<Integer> currentIndexes = new ArrayList(newSize);
        for(int i=0; i < newSize; i++) {
            currentIndexes.add(i);
        }
        if(orderedChangeObjectList != null) {
            for (int i = this.orderedChangeObjectList.size() - 1; i>=0; i--) {
                OrderedChangeObject  orderedChange = orderedChangeObjectList.get(i);
                Object obj = orderedChange.getAddedOrRemovedObject();
                Integer index = orderedChange.getIndex();
                int changeType = orderedChange.getChangeType();
                if(changeType == CollectionChangeEvent.ADD) {
                    // the object was added - remove the corresponding index
                    if(index == null) {
                        currentIndexes.remove(currentIndexes.size()-1);
                    } else {
                        currentIndexes.remove(index.intValue());
                    }
                } else if(changeType == CollectionChangeEvent.REMOVE) {
                    // the object was removed - add its index in the new list
                    if(index == null) {
                        throw ValidationException.collectionRemoveEventWithNoIndex(getMapping());
                    } else {
                        currentIndexes.add(index, indexOf(newList, obj));
                    }
                }
            }
        }
        return currentIndexes;
    }

    /**
     * INTERNAL:
     * Return the index of the object in the list. Another object that is equal to it counts only if the list
     * does not have the object itself.
     */
    public static int indexOf(List<?> list, Object object) {
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i) == object) {
                return i;
            }
        }
        return list.indexOf(object);
    }

   /**
    * Recreates the original state of currentCollection.
    */
    @Override
   public void internalRecreateOriginalCollection(Object currentCollection, AbstractSession session) {
       ContainerPolicy cp = this.mapping.getContainerPolicy();
       if (cp.isMapPolicy()) {
           // A replaced value is in both lists: take out the new value before the old one is put back.
           for (ObjectChangeSet change : getAddObjectList().keySet()) {
               for (Object key : getAddObjectKeys(change)) {
                   cp.removeFrom(key, change.getUnitOfWorkClone(), currentCollection, session);
               }
           }
           for (ObjectChangeSet change : getRemoveObjectList().keySet()) {
               for (Object key : getRemoveObjectKeys(change)) {
                   cp.addInto(key, change.getUnitOfWorkClone(), currentCollection, session);
               }
           }
       } else if(orderedChangeObjectList == null || orderedChangeObjectList.isEmpty()) {
           // The added objects first, one of them can be equal to a removed object.
           if(this.addObjectList != null) {
               for (ObjectChangeSet changeSet : this.addObjectList.keySet()) {
                   cp.removeFrom(changeSet.getUnitOfWorkClone(), currentCollection, session);
               }
           }
           if(this.removeObjectList != null) {
               for (ObjectChangeSet changeSet : this.removeObjectList.keySet()) {
                   cp.addInto(changeSet.getUnitOfWorkClone(), currentCollection, session);
               }
           }
       } else {
           List originalList = (List)currentCollection;
           for (int i = this.orderedChangeObjectList.size() - 1; i>=0; i--) {
               OrderedChangeObject  orderedChange = this.orderedChangeObjectList.get(i);
               Object obj = orderedChange.getAddedOrRemovedObject();
               Integer index = orderedChange.getIndex();
               int changeType = orderedChange.getChangeType();
               if(changeType == CollectionChangeEvent.ADD) {
                   // the object was added - remove the corresponding index
                   if(index == null) {
                       originalList.remove(originalList.size()-1);
                   } else {
                       originalList.remove(index.intValue());
                   }
               } else if(changeType == CollectionChangeEvent.REMOVE) {
                   // the object was removed - add its index in the new list
                   if(index == null) {
                       throw ValidationException.collectionRemoveEventWithNoIndex(getMapping());
                   } else {
                       originalList.add(index, obj);
                   }
               }
           }
       }
   }

   public void setOrderHasBeenRepaired(boolean hasBeenRepaired) {
       this.orderHasBeenRepaired = hasBeenRepaired;
   }
   public boolean orderHasBeenRepaired() {
       return this.orderHasBeenRepaired;
   }

   /**
    * Clears info about added / removed objects set by change tracker.
    */
    @Override
   public void clearChanges() {
       if(orderedChangeObjectList != null) {
           this.orderedChangeObjectList.clear();
       }
       if(this.removeObjectList != null) {
           this.removeObjectList.clear();
       }
       if(this.addObjectList != null) {
           this.addObjectList.clear();
       }
       this.addObjectKeys = null;
       this.removeObjectKeys = null;
   }
}
