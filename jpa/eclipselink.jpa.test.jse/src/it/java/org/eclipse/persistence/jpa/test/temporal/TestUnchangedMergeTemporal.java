/*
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

package org.eclipse.persistence.jpa.test.temporal;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.function.ToLongFunction;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.Convert;
import jakarta.persistence.Converter;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.MapKeyColumn;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.Table;
import jakarta.persistence.Temporal;
import jakarta.persistence.TemporalType;
import jakarta.persistence.Version;

import org.eclipse.persistence.annotations.ChangeTracking;
import org.eclipse.persistence.annotations.ChangeTrackingType;
import org.eclipse.persistence.annotations.Mutable;
import org.eclipse.persistence.config.PersistenceUnitProperties;
import org.eclipse.persistence.internal.sessions.UnitOfWorkImpl;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.jpa.test.framework.Property;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * An unchanged merge must leave a non-mutable date shared with its backup.
 * An in-place edit then stays out of the database. A different field still updates.
 */
@RunWith(EmfRunner.class)
public class TestUnchangedMergeTemporal {

    private static final long ORIGINAL = 1_700_000_000_000L;
    private static final long EDITED = ORIGINAL + 20_000L;

    @Emf(name = "unchanged-merge-temporal", createTables = DDLGen.DROP_CREATE,
            classes = { AuditEntry.class, LogEntry.class, Part.class, Stamp.class, BytesAsText.class,
                    MapLog.class, CalLog.class, CalStamp.class },
            properties = @Property(name = PersistenceUnitProperties.WEAVING, value = "false"))
    private EntityManagerFactory emf;

    @Emf(name = "unchanged-merge-temporal-mutable", createTables = DDLGen.DROP_CREATE,
            classes = { MutableAudit.class },
            properties = {
                    @Property(name = PersistenceUnitProperties.WEAVING, value = "false"),
                    @Property(name = PersistenceUnitProperties.TEMPORAL_MUTABLE, value = "true") })
    private EntityManagerFactory mutableEmf;

    @Test
    public void inPlaceEditAfterUnchangedMerge() {
        AuditEntry detached = storeAudit();
        try (EntityManager em = emf.createEntityManager()) {
            em.getTransaction().begin();
            try {
                AuditEntry managed = em.merge(detached);
                AuditEntry backup = (AuditEntry) em.unwrap(UnitOfWorkImpl.class).getBackupClone(managed);
                assertNotSame(detached.stamp, managed.stamp);
                assertSame(managed.stamp, backup.stamp);
                managed.stamp.setTime(EDITED);
                em.getTransaction().commit();
            } finally {
                if (em.getTransaction().isActive()) {
                    em.getTransaction().rollback();
                }
            }
        }
        AuditEntry fresh = reread(emf, AuditEntry.class, 1);
        assertEquals(ORIGINAL, fresh.stamp.getTime());
        assertEquals(1, fresh.version);
    }

    @Test
    public void mutableInPlaceEditIsStored() {
        MutableAudit detached = storeMutable();
        try (EntityManager em = mutableEmf.createEntityManager()) {
            em.getTransaction().begin();
            try {
                MutableAudit managed = em.merge(detached);
                MutableAudit backup = (MutableAudit) em.unwrap(UnitOfWorkImpl.class).getBackupClone(managed);
                assertNotSame(detached.stamp, managed.stamp);
                assertNotSame(managed.stamp, backup.stamp);
                managed.stamp.setTime(EDITED);
                em.getTransaction().commit();
            } finally {
                if (em.getTransaction().isActive()) {
                    em.getTransaction().rollback();
                }
            }
        }
        MutableAudit fresh = reread(mutableEmf, MutableAudit.class, 1);
        assertEquals(EDITED, fresh.stamp.getTime());
        assertEquals(2, fresh.version);
    }

    @Test
    public void replacedDateIsStored() {
        LogEntry detached = storeLog(2);
        merge(detached, managed -> managed.created = new Date(EDITED));
        LogEntry fresh = rereadLog(2);
        assertEquals(EDITED, fresh.created.getTime());
        assertEquals(2, fresh.version);
        assertEquals("first", fresh.label);
    }

    @Test
    public void unchangedDate() {
        assertUnchanged(3, managed -> managed.created.setTime(EDITED), fresh -> fresh.created.getTime());
    }

    @Test
    public void unchangedCalendar() {
        assertUnchanged(4, managed -> managed.modified.setTimeInMillis(EDITED),
                fresh -> fresh.modified.getTimeInMillis());
    }

    @Test
    public void unchangedEmbeddedClass() {
        assertUnchanged(5, managed -> managed.part.stamp.setTime(EDITED), fresh -> fresh.part.stamp.getTime());
    }

    @Test
    public void unchangedEmbeddedRecord() {
        assertUnchanged(6, managed -> managed.detail.recorded().setTime(EDITED),
                fresh -> fresh.detail.recorded().getTime());
    }

    @Test
    public void unchangedClassCollection() {
        assertUnchanged(7, managed -> managed.parts.get(0).stamp.setTime(EDITED),
                fresh -> fresh.parts.get(0).stamp.getTime());
    }

    @Test
    public void unchangedRecordCollection() {
        assertUnchanged(8, managed -> managed.stamps.get(0).recorded().setTime(EDITED),
                fresh -> fresh.stamps.get(0).recorded().getTime());
    }

    @Test
    public void unchangedRecordWithBinarySibling() {
        LogEntry detached = storeLog(12, () -> new Stamp(new Date(ORIGINAL), new byte[] {1, 2}, null));
        assertRecordedDatesUnchanged(detached);
    }

    @Test
    public void unchangedRecordWithMutableSibling() {
        LogEntry detached = storeLog(13, () -> new Stamp(new Date(ORIGINAL), null, new Date(ORIGINAL)));
        assertRecordedDatesUnchanged(detached);
    }

    private void assertRecordedDatesUnchanged(LogEntry detached) {
        merge(detached, managed -> {
            managed.detail.recorded().setTime(EDITED);
            managed.stamps.get(0).recorded().setTime(EDITED);
        });
        LogEntry fresh = rereadLog(detached.id);
        assertEquals(ORIGINAL, fresh.detail.recorded().getTime());
        assertEquals(ORIGINAL, fresh.stamps.get(0).recorded().getTime());
        assertEquals(1, fresh.version);
    }

    @Test
    public void changedRecordSiblingsAreStored() {
        LogEntry detached = storeLog(14, () -> new Stamp(new Date(ORIGINAL), null, new Date(ORIGINAL)));
        detached.detail = new Stamp(new Date(ORIGINAL), new byte[] {3, 4}, new Date(ORIGINAL));
        merge(detached, managed -> managed.stamps.get(0).reviewed().setTime(EDITED));
        LogEntry fresh = rereadLog(14);
        assertArrayEquals(new byte[] {3, 4}, fresh.detail.payload());
        assertEquals(EDITED, fresh.stamps.get(0).reviewed().getTime());
        assertEquals(2, fresh.version);
    }

    @Test
    public void changedBinaryIsStored() {
        LogEntry detached = storeLog(15, () -> new Stamp(new Date(ORIGINAL), new byte[] {1, 2}, null));
        detached.detail = new Stamp(new Date(ORIGINAL), new byte[] {3, 4}, null);
        detached.stamps.set(0, new Stamp(new Date(ORIGINAL), new byte[] {5, 6}, null));
        merge(detached, managed -> assertEquals(ORIGINAL, managed.detail.recorded().getTime()));
        LogEntry fresh = rereadLog(15);
        assertArrayEquals(new byte[] {3, 4}, fresh.detail.payload());
        assertArrayEquals(new byte[] {5, 6}, fresh.stamps.get(0).payload());
        assertEquals(2, fresh.version);
    }

    @Test
    public void changedMutableSiblingIsStored() {
        LogEntry detached = storeLog(16, () -> new Stamp(new Date(ORIGINAL), null, new Date(ORIGINAL)));
        merge(detached, managed -> {
            managed.detail.reviewed().setTime(EDITED);
            managed.stamps.get(0).reviewed().setTime(EDITED);
        });
        LogEntry fresh = rereadLog(16);
        assertEquals(EDITED, fresh.detail.reviewed().getTime());
        assertEquals(EDITED, fresh.stamps.get(0).reviewed().getTime());
        assertEquals(2, fresh.version);
    }

    @Test
    public void unchangedMapRecordWithBinary() {
        MapLog detached = storeMap();
        try (EntityManager em = emf.createEntityManager()) {
            em.getTransaction().begin();
            try {
                MapLog managed = em.merge(detached);
                managed.stamps.get("a").recorded().setTime(EDITED);
                em.getTransaction().commit();
            } finally {
                if (em.getTransaction().isActive()) {
                    em.getTransaction().rollback();
                }
            }
        }
        MapLog fresh = reread(emf, MapLog.class, 1);
        assertEquals(ORIGINAL, fresh.stamps.get("a").recorded().getTime());
        assertArrayEquals(new byte[] {1, 2}, fresh.stamps.get("a").payload());
        assertEquals(1, fresh.version);
    }

    @Test
    public void unchangedCalendarWithBinary() {
        CalLog detached = storeCal();
        try (EntityManager em = emf.createEntityManager()) {
            em.getTransaction().begin();
            try {
                CalLog managed = em.merge(detached);
                managed.detail.recorded().setTimeInMillis(EDITED);
                managed.stamps.get(0).recorded().setTimeInMillis(EDITED);
                em.getTransaction().commit();
            } finally {
                if (em.getTransaction().isActive()) {
                    em.getTransaction().rollback();
                }
            }
        }
        CalLog fresh = reread(emf, CalLog.class, 1);
        assertEquals(ORIGINAL, fresh.detail.recorded().getTimeInMillis());
        assertEquals(ORIGINAL, fresh.stamps.get(0).recorded().getTimeInMillis());
        assertEquals(1, fresh.version);
    }

    @Test
    public void nextTransactionKeepsOriginalDate() {
        LogEntry detached = storeLog(10);
        try (EntityManager em = emf.createEntityManager()) {
            em.getTransaction().begin();
            try {
                LogEntry managed = em.merge(detached);
                em.getTransaction().commit();
                em.getTransaction().begin();
                managed.created.setTime(EDITED);
                em.getTransaction().commit();
            } finally {
                if (em.getTransaction().isActive()) {
                    em.getTransaction().rollback();
                }
            }
        }
        LogEntry fresh = rereadLog(10);
        assertEquals(ORIGINAL, fresh.created.getTime());
        assertEquals(1, fresh.version);
    }

    @Test
    public void coldMergeKeepsOriginalDate() {
        LogEntry detached = storeLog(11);
        emf.getCache().evictAll();
        merge(detached, managed -> managed.created.setTime(EDITED));
        LogEntry fresh = rereadLog(11);
        assertEquals(ORIGINAL, fresh.created.getTime());
        assertEquals(1, fresh.version);
    }

    @Test
    public void labelChangeKeepsOriginalDate() {
        LogEntry detached = storeLog(9);
        detached.label = "second";
        merge(detached, managed -> managed.created.setTime(EDITED));
        LogEntry fresh = rereadLog(9);
        assertEquals(ORIGINAL, fresh.created.getTime());
        assertEquals("second", fresh.label);
        assertEquals(2, fresh.version);
    }

    private void assertUnchanged(int id, Consumer<LogEntry> edit, ToLongFunction<LogEntry> time) {
        LogEntry detached = storeLog(id);
        merge(detached, edit);
        LogEntry fresh = rereadLog(id);
        assertEquals(ORIGINAL, time.applyAsLong(fresh));
        assertEquals(1, fresh.version);
        assertEquals("first", fresh.label);
    }

    private void merge(LogEntry detached, Consumer<LogEntry> edit) {
        try (EntityManager em = emf.createEntityManager()) {
            em.getTransaction().begin();
            try {
                LogEntry managed = em.merge(detached);
                edit.accept(managed);
                em.getTransaction().commit();
            } finally {
                if (em.getTransaction().isActive()) {
                    em.getTransaction().rollback();
                }
            }
        }
    }

    private MapLog storeMap() {
        emf.runInTransaction(em -> {
            MapLog entry = new MapLog();
            entry.id = 1;
            entry.stamps.put("a", new Stamp(new Date(ORIGINAL), new byte[] {1, 2}, null));
            em.persist(entry);
        });
        emf.getCache().evictAll();
        try (EntityManager em = emf.createEntityManager()) {
            MapLog detached = em.find(MapLog.class, 1);
            assertEquals(1, detached.version);
            assertTrue(emf.getCache().contains(MapLog.class, 1));
            return detached;
        }
    }

    private CalLog storeCal() {
        emf.runInTransaction(em -> {
            CalLog entry = new CalLog();
            entry.id = 1;
            entry.detail = new CalStamp(calendar(ORIGINAL), new byte[] {1, 2});
            entry.stamps.add(new CalStamp(calendar(ORIGINAL), new byte[] {1, 2}));
            em.persist(entry);
        });
        emf.getCache().evictAll();
        try (EntityManager em = emf.createEntityManager()) {
            CalLog detached = em.find(CalLog.class, 1);
            assertEquals(1, detached.version);
            assertTrue(emf.getCache().contains(CalLog.class, 1));
            return detached;
        }
    }

    private LogEntry storeLog(int id) {
        return storeLog(id, () -> new Stamp(new Date(ORIGINAL), null, null));
    }

    private LogEntry storeLog(int id, Supplier<Stamp> stamp) {
        emf.runInTransaction(em -> {
            LogEntry entry = new LogEntry();
            entry.id = id;
            entry.label = "first";
            entry.created = new Date(ORIGINAL);
            entry.modified = calendar(ORIGINAL);
            entry.part = new Part(ORIGINAL);
            entry.detail = stamp.get();
            entry.parts.add(new Part(ORIGINAL));
            entry.stamps.add(stamp.get());
            em.persist(entry);
        });
        emf.getCache().evictAll();
        try (EntityManager em = emf.createEntityManager()) {
            LogEntry detached = em.find(LogEntry.class, id);
            assertEquals(ORIGINAL, detached.created.getTime());
            assertEquals(1, detached.version);
            assertTrue(emf.getCache().contains(LogEntry.class, id));
            return detached;
        }
    }

    private LogEntry rereadLog(int id) {
        return reread(emf, LogEntry.class, id);
    }

    private AuditEntry storeAudit() {
        emf.runInTransaction(em -> {
            AuditEntry entry = new AuditEntry();
            entry.id = 1;
            entry.stamp = new Date(ORIGINAL);
            em.persist(entry);
        });
        emf.getCache().evictAll();
        try (EntityManager em = emf.createEntityManager()) {
            AuditEntry detached = em.find(AuditEntry.class, 1);
            assertEquals(ORIGINAL, detached.stamp.getTime());
            assertEquals(1, detached.version);
            assertTrue(emf.getCache().contains(AuditEntry.class, 1));
            return detached;
        }
    }

    private MutableAudit storeMutable() {
        mutableEmf.runInTransaction(em -> {
            MutableAudit entry = new MutableAudit();
            entry.id = 1;
            entry.stamp = new Date(ORIGINAL);
            em.persist(entry);
        });
        mutableEmf.getCache().evictAll();
        try (EntityManager em = mutableEmf.createEntityManager()) {
            MutableAudit detached = em.find(MutableAudit.class, 1);
            assertEquals(ORIGINAL, detached.stamp.getTime());
            assertEquals(1, detached.version);
            assertTrue(mutableEmf.getCache().contains(MutableAudit.class, 1));
            return detached;
        }
    }

    private <T> T reread(EntityManagerFactory factory, Class<T> type, int id) {
        factory.getCache().evictAll();
        try (EntityManager em = factory.createEntityManager()) {
            return em.find(type, id);
        }
    }

    private static Calendar calendar(long time) {
        Calendar value = Calendar.getInstance();
        value.setTimeInMillis(time);
        return value;
    }

    @Entity(name = "MergeAuditEntry")
    @Table(name = "MERGE_AUDIT_ENTRY")
    public static class AuditEntry {
        @Id
        public int id;
        @Version
        public int version;
        @Temporal(TemporalType.TIMESTAMP)
        public Date stamp;
    }

    @Entity(name = "MergeMutableAudit")
    @Table(name = "MERGE_MUTABLE_AUDIT")
    public static class MutableAudit {
        @Id
        public int id;
        @Version
        public int version;
        @Temporal(TemporalType.TIMESTAMP)
        public Date stamp;
    }

    @Embeddable
    public static class Part {
        @Temporal(TemporalType.TIMESTAMP)
        public Date stamp;

        public Part() {
        }

        Part(long time) {
            stamp = new Date(time);
        }
    }

    @Embeddable
    public record Stamp(@Temporal(TemporalType.TIMESTAMP) Date recorded,
                        @Convert(converter = BytesAsText.class) byte[] payload,
                        @Mutable @Temporal(TemporalType.TIMESTAMP) Date reviewed) {
    }

    /**
     * Derby cannot compare two BLOB values in the delete it builds when a collection
     * element is replaced. The attribute stays a byte array, so merge still compares
     * the bytes. The column is text on every database.
     */
    @Converter
    public static class BytesAsText implements AttributeConverter<byte[], String> {
        @Override
        public String convertToDatabaseColumn(byte[] value) {
            return value == null ? null : HexFormat.of().formatHex(value);
        }

        @Override
        public byte[] convertToEntityAttribute(String value) {
            return value == null ? null : HexFormat.of().parseHex(value);
        }
    }

    @Entity(name = "MergeLogEntry")
    @Table(name = "MERGE_LOG_ENTRY")
    @ChangeTracking(ChangeTrackingType.DEFERRED)
    public static class LogEntry {
        @Id
        public int id;
        @Version
        public int version;
        public String label;
        @Temporal(TemporalType.TIMESTAMP)
        public Date created;
        @Temporal(TemporalType.TIMESTAMP)
        public Calendar modified;
        @Embedded
        public Part part;
        @Embedded
        public Stamp detail;
        @ElementCollection(fetch = FetchType.EAGER)
        @CollectionTable(name = "MERGE_LOG_PARTS")
        @OrderColumn(name = "SEQ_NO")
        public List<Part> parts = new ArrayList<>();
        @ElementCollection(fetch = FetchType.EAGER)
        @CollectionTable(name = "MERGE_LOG_STAMPS")
        @OrderColumn(name = "SEQ_NO")
        public List<Stamp> stamps = new ArrayList<>();
    }

    @Entity(name = "MergeMapLog")
    @Table(name = "MERGE_MAP_LOG")
    @ChangeTracking(ChangeTrackingType.DEFERRED)
    public static class MapLog {
        @Id
        public int id;
        @Version
        public int version;
        @ElementCollection(fetch = FetchType.EAGER)
        @CollectionTable(name = "MERGE_MAP_STAMPS")
        @MapKeyColumn(name = "STAMP_KEY")
        public Map<String, Stamp> stamps = new HashMap<>();
    }

    @Embeddable
    public record CalStamp(@Temporal(TemporalType.TIMESTAMP) Calendar recorded,
                           @Convert(converter = BytesAsText.class) byte[] payload) {
    }

    @Entity(name = "MergeCalLog")
    @Table(name = "MERGE_CAL_LOG")
    @ChangeTracking(ChangeTrackingType.DEFERRED)
    public static class CalLog {
        @Id
        public int id;
        @Version
        public int version;
        @Embedded
        public CalStamp detail;
        @ElementCollection(fetch = FetchType.EAGER)
        @CollectionTable(name = "MERGE_CAL_STAMPS")
        @OrderColumn(name = "SEQ_NO")
        public List<CalStamp> stamps = new ArrayList<>();
    }
}
