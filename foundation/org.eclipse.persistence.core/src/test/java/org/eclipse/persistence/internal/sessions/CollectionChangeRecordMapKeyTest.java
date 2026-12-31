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

package org.eclipse.persistence.internal.sessions;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import org.eclipse.persistence.descriptors.RelationalDescriptor;
import org.eclipse.persistence.internal.queries.MappedKeyMapContainerPolicy;
import org.eclipse.persistence.mappings.ManyToManyMapping;
import org.eclipse.persistence.sessions.DatabaseLogin;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/** The changes of a map with entity values keep the keys when the changes of several flushes are merged. */
class CollectionChangeRecordMapKeyTest {

    private final AbstractSession session = new DatabaseSessionImpl(new DatabaseLogin());
    private final RelationalDescriptor descriptor = new RelationalDescriptor();

    CollectionChangeRecordMapKeyTest() {
        descriptor.setJavaClass(Object.class);
    }

    @Test
    void lastAddedValueWins() {
        assertChanges(Map.of(), Map.of("a", "2"), merge(
                changes(Map.of(), Map.of("a", "1")), changes(Map.of("a", "1"), Map.of("a", "2"))));
    }

    @Test
    void replacedValueKeepsFirstRemoval() {
        assertChanges(Map.of("a", "0"), Map.of("a", "2"), merge(
                changes(Map.of("a", "0"), Map.of("a", "1")), changes(Map.of("a", "1"), Map.of("a", "2"))));
    }

    @Test
    void additionAfterRemovalIsKept() {
        assertChanges(Map.of("a", "0"), Map.of("a", "1"), merge(
                changes(Map.of("a", "0"), Map.of()), changes(Map.of(), Map.of("a", "1"))));
    }

    @Test
    void oppositeChangesCancelEachOther() {
        assertFalse(merge(changes(Map.of(), Map.of("a", "1")), changes(Map.of("a", "1"), Map.of())).hasChanges());
        assertFalse(merge(changes(Map.of("a", "1"), Map.of()), changes(Map.of(), Map.of("a", "1"))).hasChanges());
    }

    @Test
    void valueGetsAnotherKey() {
        assertChanges(Map.of("a", "1"), Map.of("b", "1"), merge(
                changes(Map.of("a", "1"), Map.of()), changes(Map.of(), Map.of("b", "1"))));
    }

    /** A value that gets another key and is removed afterwards has to be removed with its original key. */
    @Test
    void valueGetsAnotherKeyAndIsRemoved() {
        assertChanges(Map.of("a", "1"), Map.of(), merge(changes(Map.of("a", "1"), Map.of()),
                changes(Map.of(), Map.of("b", "1")), changes(Map.of("b", "1"), Map.of())));
    }

    /** The value was put with the new key before it was removed with the original one. */
    @Test
    void removalKeepsAdditionWithAnotherKey() {
        assertChanges(Map.of("b", "1"), Map.of("a", "1"), merge(
                changes(Map.of(), Map.of("a", "1")), changes(Map.of("b", "1"), Map.of())));
    }

    @Test
    void valueHasSeveralKeys() {
        assertChanges(Map.of(), Map.of("a", "1", "b", "1"), merge(
                changes(Map.of(), Map.of("a", "1")), changes(Map.of(), Map.of("b", "1", "c", "1")), changes(Map.of("c", "1"), Map.of())));
        assertChanges(Map.of("a", "1", "b", "1"), Map.of(), merge(
                changes(Map.of("a", "1", "c", "1"), Map.of()), changes(Map.of("b", "1"), Map.of("c", "1"))));
    }

    /** A managed and a detached instance of an entity become one value. */
    @Test
    void replacementKeepsItsOwnKeys() {
        CollectionChangeRecord record = changes(Map.of("c", "1"), Map.of("a", "1", "b", "2", "c", "2"));
        ObjectChangeSet replacement = record.getRemoveObjectList().keySet().iterator().next();
        ObjectChangeSet replaced = record.getAddObjectList().keySet().stream().filter(change -> change != replacement).findFirst().orElseThrow();
        record.replaceAddition(replaced, replacement);
        assertChanges(Map.of(), Map.of("a", "1", "b", "1"), record);
    }

    /** The key of a removal that was cancelled must not be used again. */
    @Test
    void valueIsRemovedWithAnotherKeyAfterCancelledRemoval() {
        assertChanges(Map.of("b", "1"), Map.of(), merge(changes(Map.of("a", "1"), Map.of()),
                changes(Map.of(), Map.of("a", "1")), changes(Map.of("b", "1"), Map.of())));
    }

    /** The relationship maintenance does not know the key. */
    @Test
    void changeWithoutKeyMatchesEachKey() {
        CollectionChangeRecord added = changes(Map.of(), Map.of("a", "1", "b", "1"));
        added.recordMapRemoval(added.getAddObjectList().keySet().iterator().next(), null);
        assertFalse(added.hasChanges());
        CollectionChangeRecord removed = changes(Map.of("a", "1"), Map.of());
        removed.recordMapAddition(removed.getRemoveObjectList().keySet().iterator().next(), null);
        assertFalse(removed.hasChanges());
    }

    /** The change set of the value can have the key of another map. */
    @Test
    void keysAreCleared() {
        CollectionChangeRecord record = changes(Map.of("a", "0"), Map.of("b", "1"));
        ObjectChangeSet removed = record.getRemoveObjectList().keySet().iterator().next();
        ObjectChangeSet added = record.getAddObjectList().keySet().iterator().next();
        record.clearChanges();
        assertFalse(record.hasChanges());
        assertEquals(Collections.singletonList(null), record.getRemoveObjectKeys(removed));
        assertEquals(Collections.singletonList(null), record.getAddObjectKeys(added));
    }

    @Test
    void firstChangesAreMergedIntoEmptyChangeSet() {
        assertChanges(Map.of("a", "0"), Map.of("b", "1"), merge(changes(Map.of("a", "0"), Map.of("b", "1"))));
    }

    /** The change set of a deleted object is sent without its keys. */
    @Test
    void keysAreSentToOtherServers() throws Exception {
        CollectionChangeRecord record = changes(Map.of("a", "0"), Map.of("b", "1"));
        record.getRemoveObjectList().keySet().forEach(change -> change.setShouldBeDeleted(true));
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ObjectOutputStream stream = new ObjectOutputStream(bytes)) {
            stream.writeObject(record);
        }
        try (ObjectInputStream stream = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
            assertChanges(Map.of("a", "0"), Map.of("b", "1"), (CollectionChangeRecord) stream.readObject());
        }
    }

    @Test
    void originalCollectionHasReplacedValue() {
        CollectionChangeRecord record = changes(Map.of("a", "0", "b", "2"), Map.of("a", "1", "c", "3"));
        Map<String, String> map = new HashMap<>(Map.of("a", "1", "c", "3", "d", "4"));
        record.internalRecreateOriginalCollection(map, session);
        assertEquals(Map.of("a", "0", "b", "2", "d", "4"), map);
    }

    @Test
    void originalCollectionHasValueWithSeveralKeys() {
        CollectionChangeRecord record = changes(Map.of("a", "0", "b", "0"), Map.of("c", "1", "d", "1"));
        Map<String, String> map = new HashMap<>(Map.of("c", "1", "d", "1", "e", "1"));
        record.internalRecreateOriginalCollection(map, session);
        assertEquals(Map.of("a", "0", "b", "0", "e", "1"), map);
    }

    /** Changes of the copy must not have an effect on the original record. */
    @Test
    void copyHasItsOwnKeys() {
        CollectionChangeRecord record = changes(Map.of("a", "0"), Map.of("b", "1"));
        UnitOfWorkChangeSet changes = (UnitOfWorkChangeSet) record.getOwner().getUOWChangeSet();
        CollectionChangeRecord copy = (CollectionChangeRecord) record.copyForMerge((ObjectChangeSet) record.getOwner(), changes, changes);
        copy.recordMapRemoval(copy.getRemoveObjectList().keySet().iterator().next(), "c");
        copy.recordMapAddition(copy.getAddObjectList().keySet().iterator().next(), "d");
        assertChanges(Map.of("a", "0", "c", "0"), Map.of("b", "1", "d", "1"), copy);
        assertChanges(Map.of("a", "0"), Map.of("b", "1"), record);
    }

    /** One flush. All collections share the change set of a value, so the keys of the value there are of no use. */
    private CollectionChangeRecord changes(Map<String, String> removed, Map<String, String> added) {
        UnitOfWorkChangeSet changes = new UnitOfWorkChangeSet(session);
        CollectionChangeRecord record = new CollectionChangeRecord(new ObjectChangeSet("owner", descriptor, this, changes, false));
        ManyToManyMapping mapping = new ManyToManyMapping();
        mapping.setContainerPolicy(new MappedKeyMapContainerPolicy(HashMap.class));
        record.setMapping(mapping);
        removed.forEach((key, value) -> {
            ObjectChangeSet change = identity(value, changes);
            record.recordMapRemoval(change, key);
        });
        added.forEach((key, value) -> {
            ObjectChangeSet change = identity(value, changes);
            record.recordMapAddition(change, key);
        });
        return record;
    }

    private ObjectChangeSet identity(String value, UnitOfWorkChangeSet changes) {
        String clone = value.intern();
        ObjectChangeSet change = (ObjectChangeSet) changes.getObjectChangeSetForClone(clone);
        if (change == null) {
            change = new ObjectChangeSet(clone, descriptor, clone, changes, false);
            changes.addObjectChangeSetForIdentity(change, clone);
        }
        return change;
    }

    private CollectionChangeRecord merge(CollectionChangeRecord... flushes) {
        UnitOfWorkChangeSet all = new UnitOfWorkChangeSet(session);
        CollectionChangeRecord result = null;
        for (CollectionChangeRecord flush : flushes) {
            UnitOfWorkChangeSet source = (UnitOfWorkChangeSet) flush.getOwner().getUOWChangeSet();
            if (result == null) {
                result = flush;
                result.updateReferences(all, source);
            } else {
                result.mergeRecord(flush, all, source);
            }
        }
        return result;
    }

    private static void assertChanges(Map<String, String> removed, Map<String, String> added, CollectionChangeRecord record) {
        Map<Object, Object> actual = new HashMap<>();
        record.getRemoveObjectList().keySet().forEach(change -> record.getRemoveObjectKeys(change).forEach(key -> actual.put(key, change.getId())));
        assertEquals(removed, actual);
        actual.clear();
        record.getAddObjectList().keySet().forEach(change -> record.getAddObjectKeys(change).forEach(key -> actual.put(key, change.getId())));
        assertEquals(added, actual);
    }
}
