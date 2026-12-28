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

import java.util.HashMap;
import java.util.Map;

import org.eclipse.persistence.descriptors.RelationalDescriptor;
import org.eclipse.persistence.internal.queries.MappedKeyMapContainerPolicy;
import org.eclipse.persistence.mappings.DirectMapMapping;
import org.eclipse.persistence.sessions.DatabaseLogin;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/** A replaced value is recorded as a removal and an addition of the same key. */
class DirectMapChangeRecordTest {

    @Test
    void lastAddedValueWins() {
        DirectMapChangeRecord record = record(Map.of(), Map.of("a", "1"));
        merge(record, record(Map.of("a", "1"), Map.of("a", "2")));
        assertChanges(Map.of(), Map.of("a", "2"), record);
    }

    @Test
    void replacedValueKeepsFirstRemoval() {
        DirectMapChangeRecord record = record(Map.of("a", "0"), Map.of("a", "1"));
        merge(record, record(Map.of("a", "1"), Map.of("a", "2")));
        assertChanges(Map.of("a", "0"), Map.of("a", "2"), record);
    }

    @Test
    void additionAfterRemovalIsKept() {
        DirectMapChangeRecord record = record(Map.of("a", "0"), Map.of());
        merge(record, record(Map.of(), Map.of("a", "1")));
        assertChanges(Map.of("a", "0"), Map.of("a", "1"), record);
    }

    @Test
    void removalCancelsAddition() {
        DirectMapChangeRecord record = record(Map.of(), Map.of("a", "1"));
        merge(record, record(Map.of("a", "1"), Map.of()));
        assertChanges(Map.of(), Map.of(), record);
        assertFalse(record.hasChanges());
    }

    @Test
    void removalAfterReplacementRemovesOriginal() {
        DirectMapChangeRecord record = record(Map.of("a", "0"), Map.of("a", "1"));
        merge(record, record(Map.of("a", "1"), Map.of()));
        assertChanges(Map.of("a", "0"), Map.of(), record);
    }

    @Test
    void otherKeysAreMerged() {
        DirectMapChangeRecord record = record(Map.of("a", "0"), Map.of("b", "1"));
        merge(record, record(Map.of("c", "0"), Map.of("d", "2")));
        assertChanges(Map.of("a", "0", "c", "0"), Map.of("b", "1", "d", "2"), record);
    }

    @Test
    void originalCollectionHasReplacedValue() {
        DirectMapChangeRecord record = record(Map.of("a", "0", "b", "0"), Map.of("a", "1", "c", "1"));
        DirectMapMapping mapping = new DirectMapMapping();
        mapping.setContainerPolicy(new MappedKeyMapContainerPolicy(HashMap.class));
        record.setMapping(mapping);
        Map<String, String> map = new HashMap<>(Map.of("a", "1", "c", "1", "d", "0"));
        record.internalRecreateOriginalCollection(map, null);
        assertEquals(Map.of("a", "0", "b", "0", "d", "0"), map);
    }

    /** Another key has the added value already. */
    @Test
    void valueOfAnotherKeyIsAddedToDistributedCache() {
        assertEquals(Map.of("a", "1", "c", "1"), mergeIntoDistributedCache(Map.of("c", "1"), record(Map.of(), Map.of("a", "1"))));
    }

    /** The key is removed and the same value is put again in the next flush. */
    @Test
    void sameValueIsPutBackIntoDistributedCache() {
        DirectMapChangeRecord record = record(Map.of("a", "1"), Map.of());
        merge(record, record(Map.of(), Map.of("a", "1")));
        assertEquals(Map.of("a", "1", "c", "1"), mergeIntoDistributedCache(Map.of("a", "1", "c", "1"), record));
    }

    static class MapOwner {
        Map<String, String> values;
    }

    private static Map<String, String> mergeIntoDistributedCache(Map<String, String> cached, DirectMapChangeRecord record) {
        DirectMapMapping mapping = new DirectMapMapping();
        mapping.setDescriptor(new RelationalDescriptor());
        mapping.dontUseIndirection();
        mapping.setContainerPolicy(new MappedKeyMapContainerPolicy(HashMap.class));
        mapping.setAttributeName("values");
        mapping.getAttributeAccessor().initializeAttributes(MapOwner.class);
        AbstractSession session = new DatabaseSessionImpl(new DatabaseLogin());
        MergeManager manager = new MergeManager(session);
        manager.mergeIntoDistributedCache();
        MapOwner target = new MapOwner();
        target.values = new HashMap<>(cached);
        mapping.mergeChangesIntoObject(target, record, null, manager, session);
        return target.values;
    }

    private static DirectMapChangeRecord record(Map<String, String> removed, Map<String, String> added) {
        DirectMapChangeRecord record = new DirectMapChangeRecord(new ObjectChangeSet());
        record.setRemoveObjects(new HashMap<>(removed));
        record.setAddObjects(new HashMap<>(added));
        return record;
    }

    private static void merge(DirectMapChangeRecord record, DirectMapChangeRecord later) {
        record.mergeRecord(later, new UnitOfWorkChangeSet(), new UnitOfWorkChangeSet());
    }

    private static void assertChanges(Map<String, String> removed, Map<String, String> added, DirectMapChangeRecord record) {
        assertEquals(removed, record.getRemoveObjects());
        assertEquals(added, record.getAddObjects());
    }
}
