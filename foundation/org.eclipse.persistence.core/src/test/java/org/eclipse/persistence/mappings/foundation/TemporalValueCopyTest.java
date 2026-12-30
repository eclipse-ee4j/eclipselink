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

import java.sql.Time;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Calendar;
import java.util.Date;
import java.util.GregorianCalendar;
import java.util.TimeZone;

import org.eclipse.persistence.config.ReferenceMode;
import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.descriptors.changetracking.DeferredChangeDetectionPolicy;
import org.eclipse.persistence.descriptors.copying.AbstractCopyPolicy;
import org.eclipse.persistence.descriptors.copying.InstantiationCopyPolicy;
import org.eclipse.persistence.descriptors.copying.RecordCopyPolicy;
import org.eclipse.persistence.exceptions.DescriptorException;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.internal.sessions.DatabaseSessionImpl;
import org.eclipse.persistence.internal.sessions.MergeManager;
import org.eclipse.persistence.internal.sessions.UnitOfWorkImpl;
import org.eclipse.persistence.mappings.AggregateObjectMapping;
import org.eclipse.persistence.mappings.DatabaseMapping;
import org.eclipse.persistence.sessions.DatabaseLogin;
import org.eclipse.persistence.sessions.DatabaseRecord;
import org.eclipse.persistence.sessions.Project;
import org.eclipse.persistence.sessions.Session;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TemporalValueCopyTest {

    private DatabaseSessionImpl session;
    private UnitOfWorkImpl unitOfWork;

    @BeforeEach
    void setUp() {
        session = new DatabaseSessionImpl(new DatabaseLogin());
        unitOfWork = new UnitOfWorkImpl(session, ReferenceMode.HARD);
    }

    @Test
    void defaultIsNotMutableAndStillClones() {
        ClassDescriptor descriptor = holderDescriptor(new ShallowCopyPolicy());
        preInitialize(descriptor, session);

        for (String attribute : new String[] {"calendar", "date", "timestamp", "sqlDate", "sqlTime"}) {
            AbstractDirectMapping mapping = named(descriptor, attribute);
            assertFalse(mapping.isMutable(), attribute);
            assertTrue(mapping.isChangeTrackingSupported(session.getProject()), attribute);
            assertTrue(mapping.isCloningRequired(), attribute);
        }
        assertFalse(named(descriptor, "name").isCloningRequired());
        assertFalse(named(descriptor, "objectValue").isCloningRequired());
        assertFalse(named(descriptor, "bytes").isCloningRequired());
        assertFalse(named(descriptor, "instant").isCloningRequired());

        Date runtimeDate = new Date(99L);
        Object copied = named(descriptor, "objectValue").buildElementClone(
                runtimeDate, null, null, null, session, false, false);
        assertNotSame(runtimeDate, copied);
        assertEquals(runtimeDate, copied);
        assertEquals(Date.class, copied.getClass());

        ClassDescriptor instantiated = holderDescriptor(new InstantiationCopyPolicy());
        preInitialize(instantiated, session);
        assertTrue(named(instantiated, "name").isCloningRequired());
        assertTrue(named(instantiated, "objectValue").isCloningRequired());
    }

    @Test
    void workingCopyDoesNotShareTheCache() {
        ClassDescriptor descriptor = holderDescriptor(new ShallowCopyPolicy());
        preInitialize(descriptor, session);
        Holder cache = sample();
        long cacheMillis = cache.calendar.getTimeInMillis();
        long cacheDate = cache.date.getTime();
        long cacheStamp = cache.timestamp.getTime();
        int cacheNanos = cache.timestamp.getNanos();
        Holder working = workingCopy(descriptor, cache);

        assertNotSame(cache.calendar, working.calendar);
        assertEquals(GregorianCalendar.class, working.calendar.getClass());
        assertEquals(cache.calendar.getTimeZone(), working.calendar.getTimeZone());
        assertEquals(cache.calendar.isLenient(), working.calendar.isLenient());
        assertEquals(Calendar.MONDAY, working.calendar.getFirstDayOfWeek());
        assertEquals(cacheMillis, working.calendar.getTimeInMillis());

        assertNotSame(cache.date, working.date);
        assertInstanceOf(MarkedDate.class, working.date);
        assertEquals("marked", ((MarkedDate) working.date).mark);
        assertEquals(cacheDate, working.date.getTime());

        assertNotSame(cache.timestamp, working.timestamp);
        assertEquals(Timestamp.class, working.timestamp.getClass());
        assertEquals(cacheNanos, working.timestamp.getNanos());
        assertEquals(java.sql.Date.class, working.sqlDate.getClass());
        assertEquals(Time.class, working.sqlTime.getClass());
        assertNotSame(cache.sqlDate, working.sqlDate);
        assertNotSame(cache.sqlTime, working.sqlTime);

        assertSame(cache.bytes, working.bytes);
        assertSame(cache.instant, working.instant);
        assertSame(cache.name, working.name);
        assertSame(cache.objectValue, working.objectValue);

        working.calendar.add(Calendar.DAY_OF_MONTH, 1);
        working.date.setTime(cacheDate + 60_000L);
        working.timestamp.setTime(cacheStamp + 60_000L);
        working.sqlDate.setTime(cache.sqlDate.getTime() + 60_000L);
        working.sqlTime.setTime(cache.sqlTime.getTime() + 60_000L);
        assertEquals(cacheMillis, cache.calendar.getTimeInMillis());
        assertEquals(cacheDate, cache.date.getTime());
        assertEquals(cacheStamp, cache.timestamp.getTime());
        assertEquals(cacheNanos, cache.timestamp.getNanos());
        assertEquals(java.sql.Date.valueOf("2024-03-15").getTime(), cache.sqlDate.getTime());
        assertEquals(Time.valueOf("10:11:12").getTime(), cache.sqlTime.getTime());
    }

    @Test
    void backupSharesWhenNotMutable() {
        ClassDescriptor descriptor = holderDescriptor(new ShallowCopyPolicy());
        preInitialize(descriptor, session);
        Holder cache = sample();
        long cacheDate = cache.date.getTime();
        Holder working = workingCopy(descriptor, cache);
        Holder backup = (Holder) descriptor.getObjectBuilder().buildBackupClone(working, unitOfWork);

        assertSame(working.calendar, backup.calendar);
        assertSame(working.date, backup.date);
        assertSame(working.timestamp, backup.timestamp);
        assertSame(working.sqlDate, backup.sqlDate);
        assertSame(working.sqlTime, backup.sqlTime);
        assertNotSame(cache.date, backup.date);

        working.date.setTime(cacheDate + 5_000L);
        assertEquals(working.date.getTime(), backup.date.getTime());
        assertEquals(cacheDate, cache.date.getTime());
        assertTrue(named(descriptor, "date").compareObjects(backup, working, session));
    }

    @Test
    void backupSplitsWhenMutable() {
        ClassDescriptor descriptor = holderDescriptor(new ShallowCopyPolicy());
        named(descriptor, "date").setIsMutable(true);
        named(descriptor, "calendar").setIsMutable(true);
        preInitialize(descriptor, session);
        assertTrue(named(descriptor, "date").isMutable());
        Holder cache = sample();
        long cacheDate = cache.date.getTime();
        Holder working = workingCopy(descriptor, cache);
        Holder backup = (Holder) descriptor.getObjectBuilder().buildBackupClone(working, unitOfWork);

        assertNotSame(working.date, backup.date);
        assertNotSame(working.calendar, backup.calendar);
        long dateBefore = backup.date.getTime();
        long calendarBefore = backup.calendar.getTimeInMillis();
        working.date.setTime(dateBefore + 10_000L);
        working.calendar.add(Calendar.HOUR, 2);
        assertEquals(dateBefore, backup.date.getTime());
        assertEquals(calendarBefore, backup.calendar.getTimeInMillis());
        assertEquals(cacheDate, cache.date.getTime());
    }

    @Test
    void mergeIntoCacheCopies() {
        ClassDescriptor descriptor = holderDescriptor(new ShallowCopyPolicy());
        preInitialize(descriptor, session);
        Holder working = workingCopy(descriptor, sample());
        Holder cache = new Holder();
        MergeManager mergeManager = new MergeManager(session);
        named(descriptor, "date").mergeIntoObject(cache, false, working, mergeManager, session);
        named(descriptor, "calendar").mergeIntoObject(cache, false, working, mergeManager, session);
        named(descriptor, "timestamp").mergeIntoObject(cache, false, working, mergeManager, session);

        assertNotSame(working.date, cache.date);
        assertNotSame(working.calendar, cache.calendar);
        assertNotSame(working.timestamp, cache.timestamp);
        assertEquals(working.date, cache.date);
        assertEquals(working.timestamp, cache.timestamp);
        assertEquals(working.timestamp.getNanos(), cache.timestamp.getNanos());
        long cached = cache.date.getTime();
        working.date.setTime(cached + 8_000L);
        assertEquals(cached, cache.date.getTime());
    }

    @Test
    void mergeChangeEventKeepsTheClone() {
        ClassDescriptor descriptor = holderDescriptor(new ShallowCopyPolicy());
        preInitialize(descriptor, session);
        RecordingChangePolicy policy = new RecordingChangePolicy();
        descriptor.setObjectChangePolicy(policy);
        Holder source = sample();
        long replaced = source.date.getTime();
        Holder target = new Holder();
        target.date = new Date(replaced - 10_000L);
        MergeManager mergeManager = new MergeManager(session);
        mergeManager.mergeCloneIntoWorkingCopy();
        named(descriptor, "date").mergeIntoObject(target, false, source, mergeManager, session);

        assertNotSame(source.date, target.date);
        assertEquals(replaced, target.date.getTime());
        assertSame(target.date, policy.eventNewValue);
        source.date.setTime(replaced + 20_000L);
        assertEquals(replaced, target.date.getTime());
        assertEquals(replaced, ((Date) policy.eventNewValue).getTime());
    }

    @Test
    void rowValueIsNotStored() {
        ClassDescriptor descriptor = holderDescriptor(new ShallowCopyPolicy());
        preInitialize(descriptor, session);

        Timestamp timestamp = new Timestamp(1_700_000_000_000L);
        timestamp.setNanos(123456789);
        Object copiedStamp = fromRow(named(descriptor, "timestamp"), timestamp);
        assertNotSame(timestamp, copiedStamp);
        assertEquals(Timestamp.class, copiedStamp.getClass());
        assertEquals(123456789, ((Timestamp) copiedStamp).getNanos());
        assertEquals(123456789, timestamp.getNanos());

        GregorianCalendar calendar = new GregorianCalendar(TimeZone.getTimeZone("UTC"));
        calendar.setLenient(false);
        calendar.set(2024, Calendar.JANUARY, 2, 3, 4, 5);
        Object copiedCalendar = fromRow(named(descriptor, "calendar"), calendar);
        assertNotSame(calendar, copiedCalendar);
        assertEquals(GregorianCalendar.class, copiedCalendar.getClass());
        assertEquals(calendar.getTimeZone(), ((Calendar) copiedCalendar).getTimeZone());
        assertFalse(((Calendar) copiedCalendar).isLenient());

        java.sql.Date sqlDate = java.sql.Date.valueOf("2024-05-06");
        Object copiedSqlDate = fromRow(named(descriptor, "sqlDate"), sqlDate);
        assertNotSame(sqlDate, copiedSqlDate);
        assertEquals(java.sql.Date.class, copiedSqlDate.getClass());

        Time sqlTime = Time.valueOf("01:02:03");
        Object copiedTime = fromRow(named(descriptor, "sqlTime"), sqlTime);
        assertNotSame(sqlTime, copiedTime);
        assertEquals(Time.class, copiedTime.getClass());

        Date rowDate = new Date(77L);
        assertNotSame(rowDate, fromRow(named(descriptor, "date"), rowDate));

        MarkedDate sopDate = new MarkedDate(4_000L, "sop");
        Holder sop = new Holder();
        sop.date = sopDate;
        DatabaseRecord sopRow = new DatabaseRecord();
        sopRow.setSopObject(sop);
        Object sopValue = named(descriptor, "date").valueFromRow(
                sopRow, null, null, null, session, false, null);
        assertNotSame(sopDate, sopValue);
        assertInstanceOf(MarkedDate.class, sopValue);
        assertEquals("sop", ((MarkedDate) sopValue).mark);
        assertEquals(sopDate, sopValue);
    }

    @Test
    void byteArrayAndInstantStayShared() {
        ClassDescriptor descriptor = holderDescriptor(new ShallowCopyPolicy());
        preInitialize(descriptor, session);
        AbstractDirectMapping bytes = named(descriptor, "bytes");
        AbstractDirectMapping instant = named(descriptor, "instant");
        assertFalse(bytes.isMutable());
        assertFalse(bytes.isCloningRequired());
        assertFalse(instant.isCloningRequired());

        Holder original = sample();
        Holder clone = new Holder();
        bytes.buildCloneValue(original, clone, session);
        instant.buildCloneValue(original, clone, session);
        assertSame(original.bytes, clone.bytes);
        assertSame(original.instant, clone.instant);

        bytes.setIsMutable(true);
        Holder mutableCopy = new Holder();
        bytes.buildCloneValue(original, mutableCopy, session);
        assertNotSame(original.bytes, mutableCopy.bytes);
        assertArrayEquals(original.bytes, mutableCopy.bytes);
    }

    @Test
    void temporalMutablePropertyIsNotRequired() {
        assertFalse(session.getProject().getDefaultTemporalMutable());
        ClassDescriptor plain = holderDescriptor(new ShallowCopyPolicy());
        preInitialize(plain, session);
        Holder cache = sample();
        Holder working = workingCopy(plain, cache);
        assertFalse(named(plain, "date").isMutable());
        assertNotSame(cache.date, working.date);
        assertNotSame(cache.calendar, working.calendar);

        Project project = new Project(new DatabaseLogin());
        project.setDefaultTemporalMutable(true);
        DatabaseSessionImpl mutableSession = new DatabaseSessionImpl(project);
        ClassDescriptor mutable = holderDescriptor(new ShallowCopyPolicy());
        preInitialize(mutable, mutableSession);
        AbstractDirectMapping date = named(mutable, "date");
        assertTrue(date.isMutable());
        assertFalse(date.isChangeTrackingSupported(project));
        registerCloning(mutable);
        Holder source = sample();
        Holder copy = (Holder) mutable.getCopyPolicy().buildClone(source, mutableSession);
        mutable.getObjectBuilder().populateAttributesForClone(source, null, copy, null, mutableSession);
        Holder backup = (Holder) mutable.getObjectBuilder().buildBackupClone(
                copy, new UnitOfWorkImpl(mutableSession, ReferenceMode.HARD));
        assertNotSame(copy.date, backup.date);
        long before = backup.date.getTime();
        copy.date.setTime(before + 1_000L);
        assertEquals(before, backup.date.getTime());
    }

    @Test
    void embeddedRecordBackupSharesComponent() {
        ClassDescriptor nestedDescriptor = new ClassDescriptor();
        nestedDescriptor.setJavaClass(NestedWhen.class);
        nestedDescriptor.setCopyPolicy(new RecordCopyPolicy());
        addDirect(nestedDescriptor, "when", "NESTED_WHEN");

        ClassDescriptor stampDescriptor = new ClassDescriptor();
        stampDescriptor.setJavaClass(Stamp.class);
        stampDescriptor.setCopyPolicy(new ShallowCopyPolicy());
        addDirect(stampDescriptor, "when", "STAMP_WHEN");
        ReferenceAggregate stampNested = new ReferenceAggregate();
        stampNested.setAttributeName("nested");
        stampNested.setReference(nestedDescriptor);
        stampDescriptor.addMapping(stampNested);

        ClassDescriptor embeddedDescriptor = new ClassDescriptor();
        embeddedDescriptor.setJavaClass(EmbeddedWhen.class);
        embeddedDescriptor.setCopyPolicy(new RecordCopyPolicy());
        addDirect(embeddedDescriptor, "when", "WHEN");
        addDirect(embeddedDescriptor, "mutableWhen", "MUTABLE_WHEN");
        addDirect(embeddedDescriptor, "payload", "PAYLOAD");
        ReferenceAggregate nested = new ReferenceAggregate();
        nested.setAttributeName("nested");
        nested.setReference(nestedDescriptor);
        embeddedDescriptor.addMapping(nested);
        ReferenceAggregate stamp = new ReferenceAggregate();
        stamp.setAttributeName("stamp");
        stamp.setReference(stampDescriptor);
        embeddedDescriptor.addMapping(stamp);

        ClassDescriptor entityDescriptor = new ClassDescriptor();
        entityDescriptor.setJavaClass(Entity.class);
        entityDescriptor.setCopyPolicy(new ShallowCopyPolicy());
        ReferenceAggregate embedded = new ReferenceAggregate();
        embedded.setAttributeName("embedded");
        embedded.setReference(embeddedDescriptor);
        entityDescriptor.addMapping(embedded);

        preInitialize(nestedDescriptor, session);
        preInitialize(stampDescriptor, session);
        preInitialize(embeddedDescriptor, session);
        preInitialize(entityDescriptor, session);
        named(embeddedDescriptor, "mutableWhen").setIsMutable(true);

        Date when = new Date(1_700_000_000_000L);
        Date mutableWhen = new Date(1_700_000_010_000L);
        Date nestedWhen = new Date(1_700_000_100_000L);
        Date stampWhen = new Date(1_700_000_200_000L);
        Date stampNestedWhen = new Date(1_700_000_300_000L);
        byte[] payload = new byte[] {9, 8, 7};
        Stamp workingStamp = new Stamp();
        workingStamp.when = stampWhen;
        workingStamp.nested = new NestedWhen(stampNestedWhen);
        Entity working = new Entity();
        working.embedded = new EmbeddedWhen(when, mutableWhen, new NestedWhen(nestedWhen), workingStamp, payload);
        Entity backupHolder = new Entity();
        embedded.buildBackupClone(working, backupHolder, unitOfWork);
        EmbeddedWhen backup = backupHolder.embedded;

        assertNotSame(working.embedded, backup);
        assertNotSame(working.embedded.stamp(), backup.stamp());
        assertSame(working.embedded.when(), backup.when());
        assertSame(working.embedded.nested().when(), backup.nested().when());
        assertSame(working.embedded.stamp().when, backup.stamp().when);
        assertSame(working.embedded.stamp().nested.when(), backup.stamp().nested.when());
        assertNotSame(working.embedded.payload(), backup.payload());
        assertArrayEquals(payload, backup.payload());
        assertNotSame(working.embedded.mutableWhen(), backup.mutableWhen());

        working.embedded.when().setTime(when.getTime() + 4_000L);
        working.embedded.nested().when().setTime(nestedWhen.getTime() + 4_000L);
        working.embedded.stamp().when.setTime(stampWhen.getTime() + 4_000L);
        working.embedded.stamp().nested.when().setTime(stampNestedWhen.getTime() + 4_000L);
        assertEquals(working.embedded.when().getTime(), backup.when().getTime());
        assertEquals(working.embedded.nested().when().getTime(), backup.nested().when().getTime());
        assertEquals(working.embedded.stamp().when.getTime(), backup.stamp().when.getTime());
        assertEquals(working.embedded.stamp().nested.when().getTime(), backup.stamp().nested.when().getTime());
        long mutableBefore = backup.mutableWhen().getTime();
        working.embedded.mutableWhen().setTime(mutableBefore + 9_000L);
        assertEquals(mutableBefore, backup.mutableWhen().getTime());

        Entity merged = new Entity();
        embedded.mergeIntoObject(merged, false, working, new MergeManager(session), session);
        assertNotSame(working.embedded.when(), merged.embedded.when());
        assertEquals(working.embedded.when(), merged.embedded.when());
        assertNotSame(working.embedded.nested().when(), merged.embedded.nested().when());
        assertNotSame(working.embedded.stamp().when, merged.embedded.stamp().when);
        assertNotSame(working.embedded.stamp().nested.when(), merged.embedded.stamp().nested.when());
        assertNotSame(working.embedded.mutableWhen(), merged.embedded.mutableWhen());

        ClassDescriptor recordDescriptor = new ClassDescriptor();
        recordDescriptor.setJavaClass(RecordEntity.class);
        recordDescriptor.setCopyPolicy(new RecordCopyPolicy());
        addDirect(recordDescriptor, "when", "WHEN");
        addDirect(recordDescriptor, "payload", "PAYLOAD");
        preInitialize(recordDescriptor, session);
        Date recordWhen = new Date(1_800_000_000_000L);
        byte[] recordBytes = new byte[] {1, 2, 3, 4};
        RecordEntity recordWorking = new RecordEntity(recordWhen, recordBytes);
        RecordEntity recordBackup = (RecordEntity) recordDescriptor.getObjectBuilder()
                .buildBackupClone(recordWorking, unitOfWork);
        assertSame(recordWorking.when(), recordBackup.when());
        assertNotSame(recordWorking.payload(), recordBackup.payload());
        assertArrayEquals(recordBytes, recordBackup.payload());
        recordWorking.when().setTime(recordWhen.getTime() + 5_000L);
        assertEquals(recordWorking.when().getTime(), recordBackup.when().getTime());
    }

    @Test
    void subclassThatDoesNotOverrideBuildCloneSharesTemporal() {
        ClassDescriptor descriptor = new ClassDescriptor();
        descriptor.setJavaClass(WhenRecord.class);
        descriptor.setCopyPolicy(new StockRecordPolicy());
        addDirect(descriptor, "when", "WHEN");
        preInitialize(descriptor, session);
        WhenRecord working = new WhenRecord(new Date(1_800_000_000_000L));
        WhenRecord backup = (WhenRecord) descriptor.getObjectBuilder().buildBackupClone(working, unitOfWork);
        assertSame(working.when(), backup.when());
    }

    @Test
    void subclassThatOverridesBuildCloneCopiesTheBackup() {
        ClassDescriptor descriptor = new ClassDescriptor();
        descriptor.setJavaClass(TitledRecord.class);
        descriptor.setCopyPolicy(new DeepTitlePolicy());
        addDirect(descriptor, "title", "TITLE");
        preInitialize(descriptor, session);
        TitledRecord working = new TitledRecord(new TitleValue("First"));
        TitledRecord backup = (TitledRecord) descriptor.getObjectBuilder().buildBackupClone(working, unitOfWork);
        assertNotSame(working.title(), backup.title());
        assertEquals("First", backup.title().text);
        working.title().text = "Second";
        assertEquals("First", backup.title().text);
    }

    private Holder workingCopy(ClassDescriptor descriptor, Holder cache) {
        registerCloning(descriptor);
        Holder working = (Holder) descriptor.getCopyPolicy().buildClone(cache, session);
        descriptor.getObjectBuilder().populateAttributesForClone(cache, null, working, null, session);
        return working;
    }

    private Object fromRow(AbstractDirectMapping mapping, Object columnValue) {
        DatabaseRecord row = new DatabaseRecord();
        row.put(mapping.getField(), columnValue);
        return mapping.valueFromRow(row, null, null, null, session, false, null);
    }

    private static void registerCloning(ClassDescriptor descriptor) {
        descriptor.getObjectBuilder().getCloningMappings().clear();
        for (DatabaseMapping mapping : descriptor.getMappings()) {
            if (mapping.isCloningRequired()) {
                descriptor.getObjectBuilder().getCloningMappings().add(mapping);
            }
        }
    }

    private static void preInitialize(ClassDescriptor descriptor, AbstractSession session) {
        for (DatabaseMapping mapping : descriptor.getMappings()) {
            mapping.preInitialize(session);
        }
    }

    private static ClassDescriptor holderDescriptor(org.eclipse.persistence.descriptors.copying.CopyPolicy policy) {
        ClassDescriptor descriptor = new ClassDescriptor();
        descriptor.setJavaClass(Holder.class);
        descriptor.setCopyPolicy(policy);
        addDirect(descriptor, "calendar", "CALENDAR");
        addDirect(descriptor, "date", "UTIL_DATE");
        addDirect(descriptor, "timestamp", "TS");
        addDirect(descriptor, "sqlDate", "SQL_DATE");
        addDirect(descriptor, "sqlTime", "SQL_TIME");
        addDirect(descriptor, "bytes", "BYTES");
        addDirect(descriptor, "instant", "INSTANT");
        addDirect(descriptor, "name", "NAME");
        addDirect(descriptor, "objectValue", "OBJECT_VALUE");
        return descriptor;
    }

    private static AbstractDirectMapping addDirect(ClassDescriptor descriptor, String attribute, String column) {
        return (AbstractDirectMapping) descriptor.addDirectMapping(attribute, column);
    }

    private static AbstractDirectMapping named(ClassDescriptor descriptor, String attribute) {
        return (AbstractDirectMapping) descriptor.getMappingForAttributeName(attribute);
    }

    private static Holder sample() {
        Holder holder = new Holder();
        GregorianCalendar calendar = new GregorianCalendar(TimeZone.getTimeZone("Asia/Tokyo"));
        calendar.setLenient(false);
        calendar.setFirstDayOfWeek(Calendar.MONDAY);
        calendar.set(2024, Calendar.MARCH, 15, 10, 11, 12);
        calendar.set(Calendar.MILLISECOND, 13);
        calendar.getTimeInMillis();
        holder.calendar = calendar;
        holder.date = new MarkedDate(1_700_000_000_000L, "marked");
        Timestamp timestamp = new Timestamp(1_700_000_000_000L);
        timestamp.setNanos(123456789);
        holder.timestamp = timestamp;
        holder.sqlDate = java.sql.Date.valueOf("2024-03-15");
        holder.sqlTime = Time.valueOf("10:11:12");
        holder.bytes = new byte[] {1, 2, 3};
        holder.instant = Instant.parse("2024-03-15T10:11:12Z");
        holder.name = "same";
        holder.objectValue = new Date(42L);
        return holder;
    }

    static final class Holder {
        public Calendar calendar;
        public Date date;
        public Timestamp timestamp;
        public java.sql.Date sqlDate;
        public Time sqlTime;
        public byte[] bytes;
        public Instant instant;
        public String name;
        public Object objectValue;

        Holder copy() {
            Holder copy = new Holder();
            copy.calendar = calendar;
            copy.date = date;
            copy.timestamp = timestamp;
            copy.sqlDate = sqlDate;
            copy.sqlTime = sqlTime;
            copy.bytes = bytes;
            copy.instant = instant;
            copy.name = name;
            copy.objectValue = objectValue;
            return copy;
        }
    }

    static final class MarkedDate extends Date {
        final String mark;

        MarkedDate(long time, String mark) {
            super(time);
            this.mark = mark;
        }
    }

    static final class ShallowCopyPolicy extends AbstractCopyPolicy {
        @Override
        public Object buildClone(Object object, Session session) throws DescriptorException {
            if (object instanceof Holder holder) {
                return holder.copy();
            }
            if (object instanceof Stamp stamp) {
                Stamp copy = new Stamp();
                copy.when = stamp.when;
                copy.nested = stamp.nested;
                return copy;
            }
            throw new IllegalStateException(object.getClass().getName());
        }

        @Override
        public boolean buildsNewInstance() {
            return false;
        }
    }

    static final class ReferenceAggregate extends AggregateObjectMapping {
        void setReference(ClassDescriptor reference) {
            setReferenceDescriptor(reference);
        }
    }

    record NestedWhen(Date when) {
    }

    static final class Stamp {
        public Date when;
        public NestedWhen nested;
    }

    record EmbeddedWhen(Date when, Date mutableWhen, NestedWhen nested, Stamp stamp, byte[] payload) {
    }

    static final class Entity {
        public EmbeddedWhen embedded;
    }

    record RecordEntity(Date when, byte[] payload) {
    }

    record WhenRecord(Date when) {
    }

    static final class TitleValue {
        String text;

        TitleValue(String text) {
            this.text = text;
        }
    }

    record TitledRecord(TitleValue title) {
    }

    static final class StockRecordPolicy extends RecordCopyPolicy {
    }

    static final class DeepTitlePolicy extends RecordCopyPolicy {
        @Override
        public Object buildClone(Object original, Session session) throws DescriptorException {
            TitledRecord titled = (TitledRecord) original;
            return new TitledRecord(new TitleValue(titled.title().text));
        }
    }

    static final class RecordingChangePolicy extends DeferredChangeDetectionPolicy {
        Object eventNewValue;

        @Override
        public boolean isObjectChangeTrackingPolicy() {
            return true;
        }

        @Override
        public void raiseInternalPropertyChangeEvent(Object source, String propertyName, Object oldValue, Object newValue) {
            this.eventNewValue = newValue;
        }
    }
}
