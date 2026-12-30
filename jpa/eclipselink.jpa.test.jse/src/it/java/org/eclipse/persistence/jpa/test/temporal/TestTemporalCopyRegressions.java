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

package org.eclipse.persistence.jpa.test.temporal;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.TimeZone;
import java.util.concurrent.atomic.AtomicInteger;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Column;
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
import jakarta.persistence.OrderColumn;
import jakarta.persistence.Temporal;
import jakarta.persistence.TemporalType;
import jakarta.persistence.TypedQuery;
import jakarta.persistence.Version;

import org.eclipse.persistence.annotations.Cache;
import org.eclipse.persistence.annotations.ChangeTracking;
import org.eclipse.persistence.annotations.ChangeTrackingType;
import org.eclipse.persistence.annotations.CopyPolicy;
import org.eclipse.persistence.config.PersistenceUnitProperties;
import org.eclipse.persistence.config.QueryHints;
import org.eclipse.persistence.descriptors.copying.RecordCopyPolicy;
import org.eclipse.persistence.jpa.JpaEntityManagerFactory;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.jpa.test.framework.Property;
import org.eclipse.persistence.queries.FetchGroup;
import org.eclipse.persistence.sessions.Session;
import org.eclipse.persistence.sessions.server.ServerSession;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * A later edit of a detached date must not follow the managed instance into the
 * shared cache or the row. An expanded fetch group and a custom record copy
 * policy keep the same value the working copy already has. A policy that only
 * delegates {@code buildClone} does too. An embedded date, an element collection
 * of embeddables, and an always-refresh direct date do too.
 */
@RunWith(EmfRunner.class)
public class TestTemporalCopyRegressions {

    private static final long START = 1_700_000_000_000L;
    private static final long REPLACED = START + 10_000L;
    private static final long LATER = START + 20_000L;
    private static boolean stored;

    @Emf(name = "temporal-copy-regressions", createTables = DDLGen.DROP_CREATE,
            classes = { Tracked.class, Deferred.class, PolicyOwner.class, Detail.class, TitleConverter.class,
                    EmbeddedClass.class, WhenClass.class, EmbeddedRecord.class, WhenRecord.class, AlwaysRefresh.class,
                    DelegatingRecord.class, DelegatingStamp.class,
                    CollectionClass.class, CollectionDetail.class, CollectionRecord.class, CollectionStamp.class },
            properties = @Property(name = PersistenceUnitProperties.TEMPORAL_MUTABLE, value = "false"))
    private EntityManagerFactory emf;

    @Before
    public void setUp() {
        if (!stored) {
            emf.runInTransaction(em -> {
                Tracked tracked = new Tracked();
                tracked.id = 1;
                tracked.stamp = new Date(START);
                em.persist(tracked);
                for (int id = 1; id <= 3; id++) {
                    Deferred entry = new Deferred();
                    entry.id = id;
                    entry.stamp = new Date(START);
                    entry.label = "entry";
                    em.persist(entry);
                }
                PolicyOwner owner = new PolicyOwner();
                owner.id = 1;
                owner.detail = new Detail(new Title("First"));
                em.persist(owner);
                Calendar calendar = Calendar.getInstance(TimeZone.getTimeZone("UTC"));
                calendar.setTimeInMillis(START);
                EmbeddedClass embeddedClass = new EmbeddedClass();
                embeddedClass.id = 1;
                embeddedClass.label = "class";
                embeddedClass.stamp = new WhenClass();
                embeddedClass.stamp.stamp = new Date(START);
                embeddedClass.stamp.calendar = (Calendar) calendar.clone();
                em.persist(embeddedClass);
                EmbeddedRecord embeddedRecord = new EmbeddedRecord();
                embeddedRecord.id = 1;
                embeddedRecord.label = "record";
                embeddedRecord.stamp = new WhenRecord(new Date(START), (Calendar) calendar.clone());
                em.persist(embeddedRecord);
                for (int id = 1; id <= 3; id++) {
                    DelegatingRecord delegating = new DelegatingRecord();
                    delegating.id = id;
                    delegating.label = "delegating";
                    delegating.stamp = new DelegatingStamp(new Date(START));
                    em.persist(delegating);
                }
                AlwaysRefresh always = new AlwaysRefresh();
                always.id = 1;
                always.label = "always";
                always.stamp = new Date(START);
                always.calendar = (Calendar) calendar.clone();
                em.persist(always);
                CollectionDetail detail = new CollectionDetail();
                detail.stamp = new Date(START);
                CollectionClass byClass = new CollectionClass();
                byClass.id = 1;
                byClass.label = "class";
                byClass.stamp.add(detail);
                em.persist(byClass);
                CollectionRecord byRecord = new CollectionRecord();
                byRecord.id = 1;
                byRecord.label = "record";
                byRecord.stamp.add(new CollectionStamp(new Date(START)));
                em.persist(byRecord);
            });
            stored = true;
        }
        clearCache();
    }

    @Test
    public void detachedChangeAfterMergeKeepsReplacement() {
        Tracked detached;
        try (EntityManager em = emf.createEntityManager()) {
            detached = em.find(Tracked.class, 1);
        }
        detached.stamp = new Date(REPLACED);
        long managed;
        try (EntityManager em = emf.createEntityManager()) {
            em.getTransaction().begin();
            try {
                Tracked target = em.merge(detached);
                assertEquals(REPLACED, target.stamp.getTime());
                assertNotSame(detached.stamp, target.stamp);
                detached.stamp.setTime(LATER);
                managed = target.stamp.getTime();
                assertEquals(REPLACED, managed);
                em.getTransaction().commit();
            } finally {
                if (em.getTransaction().isActive()) {
                    em.getTransaction().rollback();
                }
            }
        }
        ServerSession session = emf.unwrap(JpaEntityManagerFactory.class).getServerSession();
        Tracked cached = (Tracked) session.getIdentityMapAccessor().getFromIdentityMap(1, Tracked.class);
        assertNotNull(cached);
        assertEquals(REPLACED, cached.stamp.getTime());
        assertNotSame(detached.stamp, cached.stamp);
        clearCache();
        try (EntityManager em = emf.createEntityManager()) {
            assertEquals(REPLACED, em.find(Tracked.class, 1).stamp.getTime());
        }
    }

    @Test
    public void expandFetchGroupLeavesVersionAtOne() {
        expand(1, false);
    }

    @Test
    public void refreshFetchGroupLeavesVersionAtOne() {
        expand(2, true);
    }

    @Test
    public void expandEmbeddedClassLeavesVersionAtOne() {
        expandUnfetched(EmbeddedClass.class, "TemporalEmbeddedClass", false);
    }

    @Test
    public void refreshEmbeddedClassLeavesVersionAtOne() {
        expandUnfetched(EmbeddedClass.class, "TemporalEmbeddedClass", false, true);
    }

    @Test
    public void expandEmbeddedRecordLeavesVersionAtOne() {
        expandUnfetched(EmbeddedRecord.class, "TemporalEmbeddedRecord", false);
    }

    @Test
    public void expandAlwaysRefreshLeavesVersionAtOne() {
        expandUnfetched(AlwaysRefresh.class, "TemporalAlways", true);
    }

    @Test
    public void expandByClass() {
        expandCollection(CollectionClass.class, "TemporalCollectionClass");
    }

    @Test
    public void expandByRecord() {
        expandCollection(CollectionRecord.class, "TemporalCollectionRecord");
    }

    @Test
    public void findDelegatingRecordLeavesVersionAtOne() {
        delegatingRecord(3, false, false);
    }

    @Test
    public void expandDelegatingRecordLeavesVersionAtOne() {
        delegatingRecord(1, true, false);
    }

    @Test
    public void refreshDelegatingRecordLeavesVersionAtOne() {
        delegatingRecord(2, true, true);
    }

    @Test
    public void customRecordCopyPolicyKeepsTheTitleUpdate() {
        try (EntityManager em = emf.createEntityManager()) {
            em.getTransaction().begin();
            try {
                PolicyOwner owner = em.find(PolicyOwner.class, 1);
                owner.detail.title().text = "Second";
                em.getTransaction().commit();
            } finally {
                if (em.getTransaction().isActive()) {
                    em.getTransaction().rollback();
                }
            }
        }
        clearCache();
        try (EntityManager em = emf.createEntityManager()) {
            assertEquals("Second", em.find(PolicyOwner.class, 1).detail.title().text);
        }
    }

    @Test
    public void secondFlushIgnoresInPlaceEdit() {
        try (EntityManager em = emf.createEntityManager()) {
            em.getTransaction().begin();
            try {
                Deferred deferred = em.find(Deferred.class, 3);
                deferred.stamp = new Date(REPLACED);
                em.flush();
                deferred.stamp.setTime(LATER);
                em.getTransaction().commit();
            } finally {
                if (em.getTransaction().isActive()) {
                    em.getTransaction().rollback();
                }
            }
        }
        clearCache();
        try (EntityManager em = emf.createEntityManager()) {
            Deferred fresh = em.find(Deferred.class, 3);
            assertEquals(REPLACED, fresh.stamp.getTime());
            assertEquals(2, fresh.version);
        }
    }

    private void expand(int id, boolean refresh) {
        try (EntityManager em = emf.createEntityManager()) {
            FetchGroup labelOnly = new FetchGroup();
            labelOnly.addAttribute("label");
            Deferred partial = em.createQuery("select d from TemporalDeferred d where d.id = :id", Deferred.class)
                    .setParameter("id", id)
                    .setHint(QueryHints.FETCH_GROUP, labelOnly)
                    .getSingleResult();
            assertFalse(emf.getPersistenceUnitUtil().isLoaded(partial, "stamp"));
            FetchGroup withStamp = new FetchGroup();
            withStamp.addAttribute("label");
            withStamp.addAttribute("stamp");
            var query = em.createQuery("select d from TemporalDeferred d where d.id = :id", Deferred.class)
                    .setParameter("id", id)
                    .setHint(QueryHints.FETCH_GROUP, withStamp);
            if (refresh) {
                query.setHint(QueryHints.REFRESH, "true");
            }
            assertSame(partial, query.getSingleResult());
            assertTrue(emf.getPersistenceUnitUtil().isLoaded(partial, "stamp"));
            em.getTransaction().begin();
            try {
                partial.stamp.setTime(LATER);
                em.getTransaction().commit();
            } finally {
                if (em.getTransaction().isActive()) {
                    em.getTransaction().rollback();
                }
            }
        }
        Object cached = emf.unwrap(JpaEntityManagerFactory.class).getServerSession()
                .getIdentityMapAccessor().getFromIdentityMap(id, Deferred.class);
        assertNotNull(cached);
        Deferred shared = (Deferred) cached;
        assertEquals("Shared cache timestamp", START, shared.stamp.getTime());
        assertEquals("Shared cache version", 1, shared.version);
        clearCache();
        try (EntityManager em = emf.createEntityManager()) {
            Deferred fresh = em.find(Deferred.class, id);
            assertEquals(START, fresh.stamp.getTime());
            assertEquals(1, fresh.version);
        }
    }

    private <T> void expandUnfetched(Class<T> type, String entityName, boolean directCalendar) {
        expandUnfetched(type, entityName, directCalendar, false);
    }

    private <T> void expandUnfetched(Class<T> type, String entityName, boolean directCalendar, boolean refresh) {
        try (EntityManager em = emf.createEntityManager()) {
            FetchGroup labelOnly = new FetchGroup();
            labelOnly.addAttribute("label");
            T partial = em.createQuery("select e from " + entityName + " e where e.id = :id", type)
                    .setParameter("id", 1)
                    .setHint(QueryHints.FETCH_GROUP, labelOnly)
                    .getSingleResult();
            assertFalse(emf.getPersistenceUnitUtil().isLoaded(partial, "stamp"));
            if (directCalendar) {
                assertFalse(emf.getPersistenceUnitUtil().isLoaded(partial, "calendar"));
            }
            FetchGroup expanded = new FetchGroup();
            expanded.addAttribute("label");
            expanded.addAttribute("stamp");
            if (directCalendar) {
                expanded.addAttribute("calendar");
            }
            var query = em.createQuery("select e from " + entityName + " e where e.id = :id", type)
                    .setParameter("id", 1)
                    .setHint(QueryHints.FETCH_GROUP, expanded);
            if (refresh) {
                query.setHint(QueryHints.REFRESH, "true");
            }
            assertSame(partial, query.getSingleResult());
            assertTrue(emf.getPersistenceUnitUtil().isLoaded(partial, "stamp"));
            if (directCalendar) {
                assertTrue(emf.getPersistenceUnitUtil().isLoaded(partial, "calendar"));
            }
            assertEquals(START, dateOf(partial).getTime());
            assertEquals(START, calendarOf(partial).getTimeInMillis());
            em.getTransaction().begin();
            try {
                dateOf(partial).setTime(LATER);
                calendarOf(partial).setTimeInMillis(LATER);
                em.getTransaction().commit();
            } finally {
                if (em.getTransaction().isActive()) {
                    em.getTransaction().rollback();
                }
            }
            assertEquals("Managed version", 1, versionOf(partial));
            Object cached = emf.unwrap(JpaEntityManagerFactory.class).getServerSession()
                    .getIdentityMapAccessor().getFromIdentityMap(1, type);
            assertNotNull(cached);
            assertStored(cached, "Shared cache");
            em.refresh(partial);
            assertStored(partial, "Managed value");
        }
        clearCache();
        try (EntityManager em = emf.createEntityManager()) {
            assertStored(em.find(type, 1), "Database");
        }
    }

    private void delegatingRecord(int id, boolean fetchGroup, boolean refresh) {
        try (EntityManager em = emf.createEntityManager()) {
            int copies = DelegatingPolicy.COPIES.get();
            DelegatingRecord item;
            if (!fetchGroup) {
                item = em.find(DelegatingRecord.class, id);
            } else {
                FetchGroup labelOnly = new FetchGroup();
                labelOnly.addAttribute("label");
                item = em.createQuery("select e from TemporalDelegatingRecord e where e.id = :id", DelegatingRecord.class)
                        .setParameter("id", id)
                        .setHint(QueryHints.FETCH_GROUP, labelOnly)
                        .getSingleResult();
                assertFalse(emf.getPersistenceUnitUtil().isLoaded(item, "stamp"));
                FetchGroup expanded = new FetchGroup();
                expanded.addAttribute("label");
                expanded.addAttribute("stamp");
                TypedQuery<DelegatingRecord> query = em.createQuery(
                        "select e from TemporalDelegatingRecord e where e.id = :id", DelegatingRecord.class)
                        .setParameter("id", id)
                        .setHint(QueryHints.FETCH_GROUP, expanded);
                if (refresh) {
                    query.setHint(QueryHints.REFRESH, "true");
                }
                assertSame(item, query.getSingleResult());
                assertTrue(emf.getPersistenceUnitUtil().isLoaded(item, "stamp"));
            }
            assertTrue(DelegatingPolicy.COPIES.get() > copies);
            assertEquals(START, item.stamp.stamp().getTime());
            assertEquals(1, item.version);
            em.getTransaction().begin();
            try {
                item.stamp.stamp().setTime(LATER);
                em.getTransaction().commit();
            } finally {
                if (em.getTransaction().isActive()) {
                    em.getTransaction().rollback();
                }
            }
            assertEquals("Managed version", 1, item.version);
            Object cached = emf.unwrap(JpaEntityManagerFactory.class).getServerSession()
                    .getIdentityMapAccessor().getFromIdentityMap(id, DelegatingRecord.class);
            assertNotNull(cached);
            DelegatingRecord cachedRecord = (DelegatingRecord) cached;
            assertEquals("Shared cache timestamp", START, cachedRecord.stamp.stamp().getTime());
            assertEquals("Shared cache version", 1, cachedRecord.version);
        }
        clearCache();
        try (EntityManager em = emf.createEntityManager()) {
            DelegatingRecord fresh = em.find(DelegatingRecord.class, id);
            assertEquals("Database timestamp", START, fresh.stamp.stamp().getTime());
            assertEquals("Database version", 1, fresh.version);
        }
    }

    private <T> void expandCollection(Class<T> type, String entityName) {
        try (EntityManager em = emf.createEntityManager()) {
            FetchGroup labelOnly = new FetchGroup();
            labelOnly.addAttribute("label");
            T partial = em.createQuery("select e from " + entityName + " e where e.id = :id", type)
                    .setParameter("id", 1)
                    .setHint(QueryHints.FETCH_GROUP, labelOnly)
                    .getSingleResult();
            assertFalse(emf.getPersistenceUnitUtil().isLoaded(partial, "stamp"));
            FetchGroup expanded = new FetchGroup();
            expanded.addAttribute("label");
            expanded.addAttribute("stamp");
            assertSame(partial, em.createQuery("select e from " + entityName + " e where e.id = :id", type)
                    .setParameter("id", 1)
                    .setHint(QueryHints.FETCH_GROUP, expanded)
                    .getSingleResult());
            assertTrue(emf.getPersistenceUnitUtil().isLoaded(partial, "stamp"));
            assertEquals(START, collectionDate(partial).getTime());
            assertEquals(1, collectionVersion(partial));
            em.getTransaction().begin();
            try {
                collectionDate(partial).setTime(LATER);
                em.getTransaction().commit();
            } finally {
                if (em.getTransaction().isActive()) {
                    em.getTransaction().rollback();
                }
            }
            assertEquals("Managed version", 1, collectionVersion(partial));
            Object cached = emf.unwrap(JpaEntityManagerFactory.class).getServerSession()
                    .getIdentityMapAccessor().getFromIdentityMap(1, type);
            assertNotNull(cached);
            assertEquals("Shared cache timestamp", START, collectionDate(cached).getTime());
            assertEquals("Shared cache version", 1, collectionVersion(cached));
            em.refresh(partial);
            assertEquals("Managed value timestamp", START, collectionDate(partial).getTime());
            assertEquals("Managed value version", 1, collectionVersion(partial));
        }
        clearCache();
        try (EntityManager em = emf.createEntityManager()) {
            T fresh = em.find(type, 1);
            assertEquals("Database timestamp", START, collectionDate(fresh).getTime());
            assertEquals("Database version", 1, collectionVersion(fresh));
        }
    }

    private static Date collectionDate(Object entity) {
        if (entity instanceof CollectionClass row) {
            return row.stamp.get(0).stamp;
        }
        return ((CollectionRecord) entity).stamp.get(0).stamp();
    }

    private static int collectionVersion(Object entity) {
        if (entity instanceof CollectionClass row) {
            return row.version;
        }
        return ((CollectionRecord) entity).version;
    }

    private static void assertStored(Object entity, String where) {
        assertEquals(where + " timestamp", START, dateOf(entity).getTime());
        assertEquals(where + " calendar", START, calendarOf(entity).getTimeInMillis());
        assertEquals(where + " version", 1, versionOf(entity));
    }

    private static Date dateOf(Object entity) {
        if (entity instanceof EmbeddedClass row) {
            return row.stamp.stamp;
        }
        if (entity instanceof EmbeddedRecord row) {
            return row.stamp.stamp();
        }
        return ((AlwaysRefresh) entity).stamp;
    }

    private static Calendar calendarOf(Object entity) {
        if (entity instanceof EmbeddedClass row) {
            return row.stamp.calendar;
        }
        if (entity instanceof EmbeddedRecord row) {
            return row.stamp.calendar();
        }
        return ((AlwaysRefresh) entity).calendar;
    }

    private static int versionOf(Object entity) {
        if (entity instanceof EmbeddedClass row) {
            return row.version;
        }
        if (entity instanceof EmbeddedRecord row) {
            return row.version;
        }
        return ((AlwaysRefresh) entity).version;
    }

    private void clearCache() {
        emf.unwrap(JpaEntityManagerFactory.class).getServerSession()
                .getIdentityMapAccessor().initializeAllIdentityMaps();
    }

    @Entity(name = "TemporalTracked")
    @ChangeTracking(ChangeTrackingType.ATTRIBUTE)
    public static class Tracked {
        @Id
        public int id;
        @Temporal(TemporalType.TIMESTAMP)
        public Date stamp;
    }

    @Entity(name = "TemporalDeferred")
    @ChangeTracking(ChangeTrackingType.DEFERRED)
    public static class Deferred {
        @Id
        public int id;
        @Version
        public int version;
        public String label;
        @Temporal(TemporalType.TIMESTAMP)
        public Date stamp;
    }

    public static class Title {
        public String text;

        public Title(String text) {
            this.text = text;
        }
    }

    @Converter
    public static class TitleConverter implements AttributeConverter<Title, String> {
        @Override
        public String convertToDatabaseColumn(Title title) {
            return title == null ? null : title.text;
        }

        @Override
        public Title convertToEntityAttribute(String text) {
            return text == null ? null : new Title(text);
        }
    }

    @Embeddable
    @CopyPolicy(CustomPolicy.class)
    public record Detail(@Column(name = "TITLE") @Convert(converter = TitleConverter.class) Title title) {
    }

    public static class CustomPolicy extends RecordCopyPolicy {
        @Override
        public Object buildClone(Object original, Session session) {
            Detail detail = (Detail) original;
            return new Detail(new Title(detail.title().text));
        }
    }

    @Entity(name = "TemporalPolicyOwner")
    @ChangeTracking(ChangeTrackingType.DEFERRED)
    public static class PolicyOwner {
        @Id
        public int id;
        @Embedded
        public Detail detail;
    }

    @Embeddable
    public static class WhenClass {
        @Temporal(TemporalType.TIMESTAMP)
        public Date stamp;
        @Temporal(TemporalType.TIMESTAMP)
        public Calendar calendar;
    }

    @Entity(name = "TemporalEmbeddedClass")
    @ChangeTracking(ChangeTrackingType.DEFERRED)
    public static class EmbeddedClass {
        @Id
        public int id;
        @Version
        public int version;
        public String label;
        @Embedded
        public WhenClass stamp;
    }

    @Embeddable
    public record WhenRecord(
            @Temporal(TemporalType.TIMESTAMP) Date stamp,
            @Temporal(TemporalType.TIMESTAMP) Calendar calendar) {
    }

    @Entity(name = "TemporalEmbeddedRecord")
    @ChangeTracking(ChangeTrackingType.DEFERRED)
    public static class EmbeddedRecord {
        @Id
        public int id;
        @Version
        public int version;
        public String label;
        @Embedded
        public WhenRecord stamp;
    }

    @Embeddable
    @CopyPolicy(DelegatingPolicy.class)
    public record DelegatingStamp(@Temporal(TemporalType.TIMESTAMP) Date stamp) {
    }

    public static class DelegatingPolicy extends RecordCopyPolicy {
        private static final AtomicInteger COPIES = new AtomicInteger();

        @Override
        public Object buildClone(Object object, Session session) {
            COPIES.incrementAndGet();
            return super.buildClone(object, session);
        }
    }

    @Entity(name = "TemporalDelegatingRecord")
    @ChangeTracking(ChangeTrackingType.DEFERRED)
    public static class DelegatingRecord {
        @Id
        public int id;
        @Version
        public int version;
        public String label;
        @Embedded
        public DelegatingStamp stamp;
    }

    @Embeddable
    public static class CollectionDetail {
        @Temporal(TemporalType.TIMESTAMP)
        public Date stamp;
    }

    @Entity(name = "TemporalCollectionClass")
    @ChangeTracking(ChangeTrackingType.DEFERRED)
    public static class CollectionClass {
        @Id
        public int id;
        @Version
        public int version;
        public String label;
        @ElementCollection(fetch = FetchType.EAGER)
        @OrderColumn(name = "LIST_POS")
        public List<CollectionDetail> stamp = new ArrayList<>();
    }

    @Embeddable
    public record CollectionStamp(@Temporal(TemporalType.TIMESTAMP) Date stamp) {
    }

    @Entity(name = "TemporalCollectionRecord")
    @ChangeTracking(ChangeTrackingType.DEFERRED)
    public static class CollectionRecord {
        @Id
        public int id;
        @Version
        public int version;
        public String label;
        @ElementCollection(fetch = FetchType.EAGER)
        @OrderColumn(name = "LIST_POS")
        public List<CollectionStamp> stamp = new ArrayList<>();
    }

    @Entity(name = "TemporalAlways")
    @Cache(alwaysRefresh = true)
    @ChangeTracking(ChangeTrackingType.DEFERRED)
    public static class AlwaysRefresh {
        @Id
        public int id;
        @Version
        public int version;
        public String label;
        @Temporal(TemporalType.TIMESTAMP)
        public Date stamp;
        @Temporal(TemporalType.TIMESTAMP)
        public Calendar calendar;
    }
}
