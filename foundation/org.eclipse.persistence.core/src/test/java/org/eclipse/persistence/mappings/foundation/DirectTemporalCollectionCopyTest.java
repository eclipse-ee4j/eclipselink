/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation. All rights reserved.
 * Copyright (c) 2026 Oracle and/or its affiliates. All rights reserved.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License v. 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0,
 * or the Eclipse Distribution License v. 1.0 which is available at
 * http://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: EPL-2.0 OR BSD-3-Clause
 */

package org.eclipse.persistence.mappings.foundation;

import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.GregorianCalendar;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;

import org.eclipse.persistence.annotations.CacheIsolationType;
import org.eclipse.persistence.config.ReferenceMode;
import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.internal.helper.DatabaseField;
import org.eclipse.persistence.internal.identitymaps.CacheKey;
import org.eclipse.persistence.internal.queries.CollectionContainerPolicy;
import org.eclipse.persistence.internal.queries.MappedKeyMapContainerPolicy;
import org.eclipse.persistence.internal.sessions.DatabaseSessionImpl;
import org.eclipse.persistence.internal.sessions.DirectCollectionChangeRecord;
import org.eclipse.persistence.internal.sessions.MergeManager;
import org.eclipse.persistence.internal.sessions.ObjectChangeSet;
import org.eclipse.persistence.internal.sessions.UnitOfWorkImpl;
import org.eclipse.persistence.mappings.DatabaseMapping;
import org.eclipse.persistence.mappings.DirectCollectionMapping;
import org.eclipse.persistence.mappings.DirectMapMapping;
import org.eclipse.persistence.mappings.DirectToFieldMapping;
import org.eclipse.persistence.mappings.converters.Converter;
import org.eclipse.persistence.mappings.structures.ArrayMapping;
import org.eclipse.persistence.queries.DataReadQuery;
import org.eclipse.persistence.queries.DirectReadQuery;
import org.eclipse.persistence.queries.ReadObjectQuery;
import org.eclipse.persistence.sessions.DatabaseLogin;
import org.eclipse.persistence.sessions.DatabaseRecord;
import org.eclipse.persistence.sessions.Session;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DirectTemporalCollectionCopyTest {

    private static final long ORIGINAL = 50L;
    private static final long EDITED = 90L;

    private DatabaseSessionImpl session;
    private UnitOfWorkImpl unitOfWork;

    @BeforeEach
    void setUp() {
        session = new DatabaseSessionImpl(new DatabaseLogin());
        unitOfWork = new UnitOfWorkImpl(session, ReferenceMode.HARD);
    }

    @Test
    void workingCopyDoesNotShareCacheElements() {
        DirectCollectionMapping mapping = collectionMapping();
        Date date = new Date(ORIGINAL);
        Timestamp timestamp = new Timestamp(ORIGINAL);
        timestamp.setNanos(123456789);
        long stampTime = timestamp.getTime();
        GregorianCalendar calendar = new GregorianCalendar(TimeZone.getTimeZone("Asia/Tokyo"));
        calendar.setTimeInMillis(ORIGINAL);
        String name = "kept";
        List<Object> cache = new ArrayList<>();
        cache.add(date);
        cache.add(name);
        cache.add(timestamp);
        cache.add(calendar);

        List<?> working = (List<?>) mapping.buildCloneForPartObject(cache, null, null, null, session, null, false, true);

        assertNotSame(cache, working);
        assertSame(name, working.get(1));
        Date workingDate = (Date) working.get(0);
        assertNotSame(date, workingDate);
        assertEquals(Date.class, workingDate.getClass());
        assertEquals(ORIGINAL, workingDate.getTime());
        Timestamp workingStamp = (Timestamp) working.get(2);
        assertNotSame(timestamp, workingStamp);
        assertEquals(Timestamp.class, workingStamp.getClass());
        assertEquals(123456789, workingStamp.getNanos());
        assertEquals(stampTime, workingStamp.getTime());
        Calendar workingCalendar = (Calendar) working.get(3);
        assertNotSame(calendar, workingCalendar);
        assertEquals(GregorianCalendar.class, workingCalendar.getClass());
        assertEquals(calendar.getTimeZone(), workingCalendar.getTimeZone());
        assertEquals(ORIGINAL, workingCalendar.getTimeInMillis());

        workingDate.setTime(EDITED);
        workingStamp.setTime(EDITED);
        workingCalendar.setTimeInMillis(EDITED);
        assertEquals(ORIGINAL, date.getTime());
        assertEquals(stampTime, timestamp.getTime());
        assertEquals(123456789, timestamp.getNanos());
        assertEquals(ORIGINAL, calendar.getTimeInMillis());
    }

    @Test
    void backupSharesWorkingElements() {
        DirectCollectionMapping mapping = collectionMapping();
        Date date = new Date(ORIGINAL);
        String name = "kept";
        List<Object> cache = new ArrayList<>();
        cache.add(date);
        cache.add(name);
        List<?> working = (List<?>) mapping.buildCloneForPartObject(cache, null, null, null, session, null, false, true);
        Date workingDate = (Date) working.get(0);

        Object backup = mapping.buildBackupCloneForPartObject(working, null, null, unitOfWork);

        List<?> backupValues = (List<?>) backup;
        assertNotSame(working, backupValues);
        assertSame(workingDate, backupValues.get(0));
        assertSame(name, working.get(1));
        assertSame(working.get(1), backupValues.get(1));
        workingDate.setTime(EDITED);
        assertEquals(EDITED, ((Date) backupValues.get(0)).getTime());
        assertEquals(ORIGINAL, date.getTime());
    }

    @Test
    void mergeIntoObjectCopiesElements() {
        DirectCollectionMapping mapping = collectionMapping();
        Date date = new Date(ORIGINAL);
        String name = "kept";
        Holder working = new Holder();
        working.values = new ArrayList<>();
        working.values.add(date);
        working.values.add(name);
        Holder cache = new Holder();
        cache.values = new ArrayList<>();

        mapping.mergeIntoObject(cache, false, working, new MergeManager(session), session);

        assertNotSame(working.values, cache.values);
        assertSame(name, cache.values.get(1));
        Date cachedDate = (Date) cache.values.get(0);
        assertNotSame(date, cachedDate);
        assertEquals(ORIGINAL, cachedDate.getTime());
        date.setTime(EDITED);
        assertEquals(ORIGINAL, cachedDate.getTime());
        assertEquals(EDITED, date.getTime());
    }

    @Test
    void orderedMergeCopiesTargetListAndKeepsChangeRecordKey() {
        DirectCollectionMapping mapping = collectionMapping();
        mapping.setListOrderField(new DatabaseField("ORDER"));
        Date date = new Date(ORIGINAL);
        String name = "kept";
        Holder cache = new Holder();
        cache.values = new ArrayList<>();
        cache.values.add(date);

        Map<Object, Set<?>[]> changedIndexes = new HashMap<>();
        Set<Integer> dateIndexes = new HashSet<>();
        dateIndexes.add(0);
        changedIndexes.put(date, new Set<?>[] {null, dateIndexes});
        Set<Integer> nameIndexes = new HashSet<>();
        nameIndexes.add(1);
        changedIndexes.put(name, new Set<?>[] {null, nameIndexes});
        DirectCollectionChangeRecord record = new DirectCollectionChangeRecord();
        record.setOwner(new ObjectChangeSet());
        record.setChangedIndexes(changedIndexes);
        record.setOldSize(1);
        record.setNewSize(2);

        mapping.mergeChangesIntoObject(cache, record, cache, new MergeManager(session), session);

        assertEquals(2, cache.values.size());
        Date cachedDate = (Date) cache.values.get(0);
        assertNotSame(date, cachedDate);
        assertEquals(ORIGINAL, cachedDate.getTime());
        assertSame(name, cache.values.get(1));
        assertEquals(2, changedIndexes.size());
        assertTrue(changedIndexes.containsKey(date));
        assertTrue(changedIndexes.containsKey(name));
        int dateKeys = 0;
        for (Object key : changedIndexes.keySet()) {
            if (key == date) {
                dateKeys++;
            }
        }
        assertEquals(1, dateKeys);
        date.setTime(EDITED);
        assertEquals(ORIGINAL, cachedDate.getTime());
        assertEquals(EDITED, date.getTime());
    }

    @Test
    void selectionQueryStoresCopiedTemporal() {
        Date date = new Date(ORIGINAL);
        String name = "kept";
        DirectCollectionMapping collection = collectionMapping();
        DirectReadQuery query = (DirectReadQuery) collection.getSelectionQuery();
        query.setSourceMapping(collection);
        DatabaseRecord dateRow = new DatabaseRecord();
        dateRow.put("COL", date);
        Date stored = (Date) query.buildObject(dateRow);
        assertNotSame(date, stored);
        assertEquals(Date.class, stored.getClass());
        assertEquals(ORIGINAL, stored.getTime());
        date.setTime(EDITED);
        assertEquals(ORIGINAL, stored.getTime());
        DatabaseRecord nameRow = new DatabaseRecord();
        nameRow.put("COL", name);
        assertSame(name, query.buildObject(nameRow));

        DirectReadQuery bare = new DirectReadQuery();
        Date bareDate = new Date(ORIGINAL);
        DatabaseRecord bareRow = new DatabaseRecord();
        bareRow.put("COL", bareDate);
        assertSame(bareDate, bare.buildObject(bareRow));
        bareRow.put("COL", name);
        assertSame(name, bare.buildObject(bareRow));

        DirectReadQuery mapQuery = new DirectReadQuery();
        mapQuery.setSourceMapping(collection);
        mapQuery.setResultType(DataReadQuery.MAP);
        DatabaseRecord mapRow = new DatabaseRecord();
        Date mapDate = new Date(ORIGINAL);
        mapRow.put("COL", mapDate);
        assertSame(mapRow, mapQuery.buildObject(mapRow));
        assertSame(mapDate, mapRow.get("COL"));

        Date cloned = (Date) collection.buildElementClone(stored, null, null, null, session, false, false);
        assertNotSame(stored, cloned);
        assertEquals(ORIGINAL, cloned.getTime());
        stored.setTime(EDITED);
        assertEquals(ORIGINAL, cloned.getTime());

        DirectMapMapping mapping = mapMapping();
        DatabaseField valueField = new DatabaseField("VALUE");
        mapping.setDirectField(valueField);
        DatabaseRecord valueRow = new DatabaseRecord();
        Date valueDate = new Date(ORIGINAL);
        valueRow.put(valueField, valueDate);
        Date storedValue = (Date) mapping.createMapComponentFromRow(valueRow, null, null, session, false);
        assertNotSame(valueDate, storedValue);
        assertEquals(ORIGINAL, storedValue.getTime());
        valueDate.setTime(EDITED);
        assertEquals(ORIGINAL, storedValue.getTime());
        valueRow.put(valueField, name);
        assertSame(name, mapping.createMapComponentFromRow(valueRow, null, null, session, false));
        Date valueClone = (Date) mapping.buildElementClone(storedValue, null, null, null, session, false, false);
        assertNotSame(storedValue, valueClone);
        assertEquals(ORIGINAL, valueClone.getTime());

        DirectToFieldMapping keyMapping = new DirectToFieldMapping();
        DatabaseField keyField = new DatabaseField("KEY");
        keyMapping.setField(keyField);
        DatabaseRecord keyRow = new DatabaseRecord();
        Date keyDate = new Date(ORIGINAL);
        keyRow.put(keyField, keyDate);
        Date storedKey = (Date) keyMapping.createMapComponentFromRow(keyRow, null, null, session, false);
        assertNotSame(keyDate, storedKey);
        assertEquals(ORIGINAL, storedKey.getTime());
        keyDate.setTime(EDITED);
        assertEquals(ORIGINAL, storedKey.getTime());
        keyRow.put(keyField, name);
        assertSame(name, keyMapping.createMapComponentFromRow(keyRow, null, null, session, false));
    }

    @Test
    void mergeIntoObjectCopiesMapValues() {
        DirectMapMapping mapping = mapMapping();
        Date date = new Date(ORIGINAL);
        String name = "kept";
        Holder working = new Holder();
        working.pairs = new HashMap<>();
        working.pairs.put("when", date);
        working.pairs.put("name", name);
        Holder cache = new Holder();
        cache.pairs = new HashMap<>();

        mapping.mergeIntoObject(cache, false, working, new MergeManager(session), session);

        assertNotSame(working.pairs, cache.pairs);
        assertSame("name", mapKey(cache.pairs, name));
        assertSame(name, cache.pairs.get("name"));
        Date cachedDate = (Date) cache.pairs.get("when");
        assertNotSame(date, cachedDate);
        assertEquals(ORIGINAL, cachedDate.getTime());
        date.setTime(EDITED);
        assertEquals(ORIGINAL, cachedDate.getTime());
    }

    @Test
    void mapCloneCopiesDateValueAndKeepsString() {
        DirectMapMapping mapping = mapMapping();
        Date key = new Date(10L);
        Date value = new Date(ORIGINAL);
        String name = "kept";
        Map<Object, Object> cache = new HashMap<>();
        cache.put(key, value);
        cache.put("name", name);

        Map<?, ?> working = (Map<?, ?>) mapping.buildCloneForPartObject(cache, null, null, null, session, null, false, true);

        assertNotSame(cache, working);
        assertSame("name", mapKey(working, name));
        assertSame(name, working.get("name"));
        Date workingValue = (Date) working.get(key);
        assertNotSame(value, workingValue);
        assertEquals(ORIGINAL, workingValue.getTime());
        Date workingKey = (Date) mapKey(working, workingValue);
        assertNotSame(key, workingKey);
        assertEquals(key.getTime(), workingKey.getTime());
        workingValue.setTime(EDITED);
        assertEquals(ORIGINAL, value.getTime());
    }

    @Test
    void protectedValueFromRowDoesNotReturnTheCacheCollection() {
        DirectCollectionMapping mapping = collectionMapping();
        mapping.getDescriptor().getCachePolicy().setCacheIsolation(CacheIsolationType.PROTECTED);
        Date date = new Date(ORIGINAL);
        String name = "kept";
        Holder cache = new Holder();
        cache.values = new ArrayList<>();
        cache.values.add(date);
        cache.values.add(name);
        Boolean[] wasCacheUsed = new Boolean[1];

        Object result = mapping.valueFromRow(new DatabaseRecord(), null, new ReadObjectQuery(), new CacheKey(1, cache, null), session, true, wasCacheUsed);

        assertEquals(Boolean.TRUE, wasCacheUsed[0]);
        assertNotSame(cache.values, result);
        List<?> isolated = (List<?>) result;
        assertSame(name, isolated.get(1));
        Date isolatedDate = (Date) isolated.get(0);
        assertNotSame(date, isolatedDate);
        assertEquals(ORIGINAL, isolatedDate.getTime());
        date.setTime(EDITED);
        assertEquals(ORIGINAL, isolatedDate.getTime());
    }

    @Test
    void sopValueFromRowCopiesElements() {
        DirectCollectionMapping mapping = collectionMapping();
        Date date = new Date(ORIGINAL);
        String name = "kept";
        Holder sop = new Holder();
        sop.values = new ArrayList<>();
        sop.values.add(date);
        sop.values.add(name);
        DatabaseRecord row = new DatabaseRecord();
        row.setSopObject(sop);

        Object result = mapping.valueFromRow(row, null, new ReadObjectQuery(), null, session, false, null);

        assertNotSame(sop.values, result);
        List<?> isolated = (List<?>) result;
        assertSame(name, isolated.get(1));
        Date isolatedDate = (Date) isolated.get(0);
        assertNotSame(date, isolatedDate);
        assertEquals(ORIGINAL, isolatedDate.getTime());
        date.setTime(EDITED);
        assertEquals(ORIGINAL, isolatedDate.getTime());
    }

    @Test
    void elementCloneCopiesDateAndKeepsConverterResult() {
        DirectCollectionMapping mapping = collectionMapping();
        Date date = new Date(ORIGINAL);
        String name = "kept";
        Date replacement = new Date(7L);

        mapping.setValueConverter(new RoundTripConverter(true, null));
        Object copied = mapping.buildElementClone(date, null, null, null, session, false, false);
        assertNotSame(date, copied);
        assertEquals(ORIGINAL, ((Date) copied).getTime());
        assertSame(name, mapping.buildElementClone(name, null, null, null, session, false, false));

        mapping.setValueConverter(new RoundTripConverter(true, replacement));
        assertSame(replacement, mapping.buildElementClone(date, null, null, null, session, false, false));
        assertSame(name, mapping.buildElementClone(name, null, null, null, session, false, false));

        mapping.setValueConverter(new RoundTripConverter(false, replacement));
        Object notConverted = mapping.buildElementClone(date, null, null, null, session, false, false);
        assertNotSame(date, notConverted);
        assertNotSame(replacement, notConverted);
        assertEquals(ORIGINAL, ((Date) notConverted).getTime());
        assertSame(name, mapping.buildElementClone(name, null, null, null, session, false, false));
    }

    @Test
    void compositeCloneCopiesAndBackupShares() {
        ArrayMapping mapping = new ArrayMapping();
        mapping.setContainerPolicy(new CollectionContainerPolicy(ArrayList.class));
        mapping.setAttributeName("values");
        mapping.getAttributeAccessor().initializeAttributes(Holder.class);
        Date date = new Date(ORIGINAL);
        String name = "kept";
        Holder cache = new Holder();
        cache.values = new ArrayList<>();
        cache.values.add(date);
        cache.values.add(name);
        Holder working = new Holder();

        mapping.buildClone(cache, null, working, null, session);

        assertNotSame(cache.values, working.values);
        assertSame(name, working.values.get(1));
        Date workingDate = (Date) working.values.get(0);
        assertNotSame(date, workingDate);
        assertEquals(ORIGINAL, workingDate.getTime());
        assertSame(name, mapping.buildElementFromElement(name, null, session));
        Date merged = (Date) mapping.buildElementFromElement(date, null, session);
        assertNotSame(date, merged);
        assertEquals(ORIGINAL, merged.getTime());

        Holder backup = new Holder();
        mapping.buildBackupClone(working, backup, unitOfWork);
        assertNotSame(working.values, backup.values);
        assertSame(workingDate, backup.values.get(0));
        assertSame(name, backup.values.get(1));
        workingDate.setTime(EDITED);
        assertEquals(EDITED, ((Date) backup.values.get(0)).getTime());
        assertEquals(ORIGINAL, date.getTime());

        mapping.setValueConverter(new CopyDateConverter());
        Holder mutableSource = new Holder();
        Date mutableDate = new Date(ORIGINAL);
        mutableSource.values = new ArrayList<>();
        mutableSource.values.add(mutableDate);
        mutableSource.values.add(name);
        Holder mutableClone = new Holder();
        mapping.buildClone(mutableSource, null, mutableClone, null, session);
        Date cloned = (Date) mutableClone.values.get(0);
        assertNotSame(mutableDate, cloned);
        assertEquals(ORIGINAL, cloned.getTime());
        assertSame(name, mutableClone.values.get(1));
        Holder mutableBackup = new Holder();
        mapping.buildBackupClone(mutableClone, mutableBackup, unitOfWork);
        Date backed = (Date) mutableBackup.values.get(0);
        assertNotSame(cloned, backed);
        assertEquals(ORIGINAL, backed.getTime());
        assertSame(name, mutableBackup.values.get(1));
        cloned.setTime(EDITED);
        assertEquals(ORIGINAL, backed.getTime());
        assertEquals(ORIGINAL, mutableDate.getTime());
    }

    private DirectCollectionMapping collectionMapping() {
        DirectCollectionMapping mapping = new DirectCollectionMapping();
        mapping.dontUseIndirection();
        mapping.setContainerPolicy(new CollectionContainerPolicy(ArrayList.class));
        mapping.setAttributeName("values");
        mapping.getAttributeAccessor().initializeAttributes(Holder.class);
        ClassDescriptor descriptor = new ClassDescriptor();
        descriptor.setJavaClass(Holder.class);
        mapping.setDescriptor(descriptor);
        return mapping;
    }

    private DirectMapMapping mapMapping() {
        DirectMapMapping mapping = new DirectMapMapping();
        mapping.dontUseIndirection();
        MappedKeyMapContainerPolicy policy = new MappedKeyMapContainerPolicy(HashMap.class);
        policy.setKeyMapping(new DirectToFieldMapping());
        mapping.setContainerPolicy(policy);
        mapping.setAttributeName("pairs");
        mapping.getAttributeAccessor().initializeAttributes(Holder.class);
        ClassDescriptor descriptor = new ClassDescriptor();
        descriptor.setJavaClass(Holder.class);
        mapping.setDescriptor(descriptor);
        return mapping;
    }

    private static Object mapKey(Map<?, ?> pairs, Object value) {
        for (Map.Entry<?, ?> entry : pairs.entrySet()) {
            if (entry.getValue() == value) {
                return entry.getKey();
            }
        }
        return null;
    }

    static final class Holder {
        public List<Object> values;
        public Map<Object, Object> pairs;
    }

    static final class RoundTripConverter implements Converter {
        private final boolean mutable;
        private final Date replacement;

        RoundTripConverter(boolean mutable, Date replacement) {
            this.mutable = mutable;
            this.replacement = replacement;
        }

        @Override
        public Object convertObjectValueToDataValue(Object objectValue, Session session) {
            return objectValue;
        }

        @Override
        public Object convertDataValueToObjectValue(Object dataValue, Session session) {
            if ((replacement != null) && (dataValue instanceof Date)) {
                return replacement;
            }
            return dataValue;
        }

        @Override
        public boolean isMutable() {
            return mutable;
        }

        @Override
        public void initialize(DatabaseMapping mapping, Session session) {
        }
    }

    static final class CopyDateConverter implements Converter {
        @Override
        public Object convertObjectValueToDataValue(Object objectValue, Session session) {
            if (objectValue instanceof Date date) {
                return new Date(date.getTime());
            }
            return objectValue;
        }

        @Override
        public Object convertDataValueToObjectValue(Object dataValue, Session session) {
            if (dataValue instanceof Date date) {
                return new Date(date.getTime());
            }
            return dataValue;
        }

        @Override
        public boolean isMutable() {
            return true;
        }

        @Override
        public void initialize(DatabaseMapping mapping, Session session) {
        }
    }
}
