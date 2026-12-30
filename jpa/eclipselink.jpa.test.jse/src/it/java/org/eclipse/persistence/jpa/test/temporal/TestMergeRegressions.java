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
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.CascadeType;
import jakarta.persistence.CollectionTable;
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
import jakarta.persistence.ManyToOne;
import jakarta.persistence.MapKeyColumn;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.Table;
import jakarta.persistence.Temporal;
import jakarta.persistence.TemporalType;
import jakarta.persistence.Version;

import org.eclipse.persistence.annotations.Mutable;
import org.eclipse.persistence.config.PersistenceUnitProperties;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.jpa.test.framework.Property;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * Equality reuse during merge is only for an unchanged non-mutable temporal
 * on an initialized working copy. Insert still copies. A converter must not
 * see the uninitialized target. A map key change and a cascade MERGE still
 * apply.
 */
@RunWith(EmfRunner.class)
public class TestMergeRegressions {

    private static final long ORIGINAL = 1_700_000_000_000L;
    private static final long EDITED = ORIGINAL + 20_000L;

    @Emf(name = "merge-reg-converter", createTables = DDLGen.DROP_CREATE,
            classes = { TextEntry.class, MergeRegUpper.class },
            properties = @Property(name = PersistenceUnitProperties.WEAVING, value = "false"))
    private EntityManagerFactory converterEmf;

    @Emf(name = "merge-reg-collections", createTables = DDLGen.DROP_CREATE,
            classes = { Parent.class, Item.class, Link.class, Child.class },
            properties = @Property(name = PersistenceUnitProperties.WEAVING, value = "false"))
    private EntityManagerFactory collectionEmf;

    @Emf(name = "merge-reg-cache-mutable", createTables = DDLGen.DROP_CREATE,
            classes = { Snapshot.class, Stamp.class, SnapshotItem.class, WhenClass.class },
            properties = {
                    @Property(name = PersistenceUnitProperties.WEAVING, value = "false"),
                    @Property(name = PersistenceUnitProperties.TEMPORAL_MUTABLE, value = "true") })
    private EntityManagerFactory mutableCacheEmf;

    @Emf(name = "merge-reg-cache", createTables = DDLGen.DROP_CREATE,
            classes = { ByteHolder.class },
            properties = {
                    @Property(name = PersistenceUnitProperties.WEAVING, value = "false"),
                    @Property(name = PersistenceUnitProperties.TEMPORAL_MUTABLE, value = "false") })
    private EntityManagerFactory cacheEmf;

    @Test
    public void populatedConverter() {
        converterEmf.runInTransaction(em -> {
            TextEntry entry = new TextEntry();
            entry.id = 1;
            entry.label = "hello";
            em.persist(entry);
        });
        converterEmf.getCache().evictAll();
        try (EntityManager em = converterEmf.createEntityManager()) {
            assertEquals("HELLO", em.find(TextEntry.class, 1).label);
        }
    }

    @Test
    public void populatedConverterEmptyString() {
        converterEmf.runInTransaction(em -> {
            TextEntry entry = new TextEntry();
            entry.id = 2;
            entry.label = "";
            em.persist(entry);
        });
        converterEmf.getCache().evictAll();
        try (EntityManager em = converterEmf.createEntityManager()) {
            assertEquals("", em.find(TextEntry.class, 2).label);
        }
    }

    @Test
    public void convertedUpdate() {
        converterEmf.runInTransaction(em -> {
            TextEntry entry = new TextEntry();
            entry.id = 3;
            entry.label = "hello";
            em.persist(entry);
        });
        converterEmf.getCache().evictAll();
        TextEntry detached;
        try (EntityManager em = converterEmf.createEntityManager()) {
            detached = em.find(TextEntry.class, 3);
        }
        detached.label = "bye";
        converterEmf.callInTransaction(em -> em.merge(detached));
        converterEmf.getCache().evictAll();
        try (EntityManager em = converterEmf.createEntityManager()) {
            assertEquals("BYE", em.find(TextEntry.class, 3).label);
        }
    }

    @Test
    public void afterCommit() {
        Snapshot detached;
        try (EntityManager em = mutableCacheEmf.createEntityManager()) {
            em.getTransaction().begin();
            Snapshot snapshot = new Snapshot();
            snapshot.id = 1;
            snapshot.stamp = new Date(ORIGINAL);
            snapshot.cal = calendar(ORIGINAL);
            snapshot.picture = new byte[] { 1, 2 };
            snapshot.moment = new Stamp(new Date(ORIGINAL));
            snapshot.when = new WhenClass(ORIGINAL);
            SnapshotItem item = new SnapshotItem();
            item.changed = new Date(ORIGINAL);
            snapshot.items.add(item);
            em.persist(snapshot);
            em.getTransaction().commit();
            detached = snapshot;
        }
        assertTrue(mutableCacheEmf.getCache().contains(Snapshot.class, 1));
        detached.stamp.setTime(EDITED);
        detached.cal.setTimeInMillis(EDITED);
        detached.picture[0] = 9;
        detached.moment.created().setTime(EDITED);
        detached.when.stamp.setTime(EDITED);
        detached.items.get(0).changed.setTime(EDITED);
        try (EntityManager em = mutableCacheEmf.createEntityManager()) {
            Snapshot snapshot = em.find(Snapshot.class, 1);
            assertEquals(1, snapshot.picture[0]);
            assertEquals(ORIGINAL, snapshot.stamp.getTime());
            assertEquals(ORIGINAL, snapshot.cal.getTimeInMillis());
            assertEquals(ORIGINAL, snapshot.moment.created().getTime());
            assertEquals(ORIGINAL, snapshot.when.stamp.getTime());
            assertEquals(ORIGINAL, snapshot.items.get(0).changed.getTime());
        }
    }

    @Test
    public void afterCommitMutableByteArray() {
        ByteHolder detached;
        try (EntityManager em = cacheEmf.createEntityManager()) {
            em.getTransaction().begin();
            ByteHolder holder = new ByteHolder();
            holder.id = 1;
            holder.picture = new byte[] { 1, 2 };
            em.persist(holder);
            em.getTransaction().commit();
            detached = holder;
        }
        assertTrue(cacheEmf.getCache().contains(ByteHolder.class, 1));
        detached.picture[0] = 9;
        try (EntityManager em = cacheEmf.createEntityManager()) {
            assertEquals(1, em.find(ByteHolder.class, 1).picture[0]);
        }
    }

    @Test
    public void renameKey() {
        collectionEmf.runInTransaction(em -> {
            Parent parent = new Parent();
            parent.id = 1;
            Item item = new Item();
            item.label = "unchanged";
            parent.items.put("old", item);
            em.persist(parent);
        });
        collectionEmf.getCache().evictAll();
        Parent detached = loadParent(1);
        detached.items.put("new", detached.items.remove("old"));
        Parent merged = collectionEmf.callInTransaction(em -> em.merge(detached));
        collectionEmf.getCache().evictAll();
        Parent fresh = loadParent(1);
        assertEquals(Set.of("new"), fresh.items.keySet());
        assertEquals(Set.of("new"), merged.items.keySet());
    }

    @Test
    public void renameOneOfTwoKeys() {
        collectionEmf.runInTransaction(em -> {
            Parent parent = new Parent();
            parent.id = 2;
            Item first = new Item();
            first.label = "keep-me";
            Item second = new Item();
            second.label = "move-me";
            parent.items.put("keep", first);
            parent.items.put("old", second);
            em.persist(parent);
        });
        collectionEmf.getCache().evictAll();
        Parent detached = loadParent(2);
        detached.items.put("new", detached.items.remove("old"));
        collectionEmf.callInTransaction(em -> em.merge(detached));
        collectionEmf.getCache().evictAll();
        Parent fresh = loadParent(2);
        assertEquals(Set.of("keep", "new"), fresh.items.keySet());
        assertEquals("keep-me", fresh.items.get("keep").label);
        assertEquals("move-me", fresh.items.get("new").label);
    }

    @Test
    public void sameKeyLabelChange() {
        collectionEmf.runInTransaction(em -> {
            Parent parent = new Parent();
            parent.id = 3;
            Item item = new Item();
            item.label = "before";
            parent.items.put("same", item);
            em.persist(parent);
        });
        collectionEmf.getCache().evictAll();
        Parent detached = loadParent(3);
        detached.items.get("same").label = "after";
        collectionEmf.callInTransaction(em -> em.merge(detached));
        collectionEmf.getCache().evictAll();
        assertEquals("after", loadParent(3).items.get("same").label);
    }

    @Test
    public void cascadeMerge() {
        collectionEmf.runInTransaction(em -> {
            Child child = new Child();
            child.id = 2;
            child.label = "before";
            em.persist(child);
            Parent parent = new Parent();
            parent.id = 4;
            Link link = new Link();
            link.child = child;
            parent.links.add(link);
            em.persist(parent);
        });
        collectionEmf.getCache().evictAll();
        Parent detached = loadParent(4);
        detached.links.get(0).child.label = "after";
        Parent merged = collectionEmf.callInTransaction(em -> em.merge(detached));
        collectionEmf.getCache().evictAll();
        Parent fresh = loadParent(4);
        assertEquals("after", fresh.links.get(0).child.label);
        assertEquals("after", merged.links.get(0).child.label);
    }

    @Test
    public void cascadeMergeOneOfTwoChildren() {
        collectionEmf.runInTransaction(em -> {
            Child first = new Child();
            first.id = 10;
            first.label = "left";
            Child second = new Child();
            second.id = 11;
            second.label = "right";
            em.persist(first);
            em.persist(second);
            Parent parent = new Parent();
            parent.id = 5;
            Link firstLink = new Link();
            firstLink.child = first;
            Link secondLink = new Link();
            secondLink.child = second;
            parent.links.add(firstLink);
            parent.links.add(secondLink);
            em.persist(parent);
        });
        collectionEmf.getCache().evictAll();
        Parent detached = loadParent(5);
        detached.links.get(1).child.label = "changed";
        collectionEmf.callInTransaction(em -> em.merge(detached));
        collectionEmf.getCache().evictAll();
        Parent fresh = loadParent(5);
        assertEquals("left", fresh.links.get(0).child.label);
        assertEquals("changed", fresh.links.get(1).child.label);
    }

    private Parent loadParent(int id) {
        try (EntityManager em = collectionEmf.createEntityManager()) {
            return em.find(Parent.class, id);
        }
    }

    private static Calendar calendar(long time) {
        Calendar value = Calendar.getInstance();
        value.setTimeInMillis(time);
        return value;
    }

    @Converter
    public static class MergeRegUpper implements AttributeConverter<String, String> {
        @Override
        public String convertToDatabaseColumn(String value) {
            return "!" + value.toUpperCase(Locale.ROOT);
        }

        @Override
        public String convertToEntityAttribute(String value) {
            return value == null ? null : value.substring(1);
        }
    }

    @Entity(name = "MergeRegText")
    @Table(name = "MERGE_REG_TEXT")
    public static class TextEntry {
        @Id
        public int id;
        @Convert(converter = MergeRegUpper.class)
        public String label;
    }

    @Entity(name = "MergeRegParent")
    @Table(name = "MERGE_REG_PARENT")
    public static class Parent {
        @Id
        public int id;
        @Version
        public int version;
        @ElementCollection(fetch = FetchType.EAGER)
        @CollectionTable(name = "MERGE_REG_ITEMS")
        @MapKeyColumn(name = "ITEM_KEY")
        public Map<String, Item> items = new HashMap<>();
        @ElementCollection(fetch = FetchType.EAGER)
        @CollectionTable(name = "MERGE_REG_LINKS")
        @OrderColumn(name = "POS")
        public List<Link> links = new ArrayList<>();
    }

    @Embeddable
    public static class Item {
        public String label;
    }

    @Entity(name = "MergeRegChild")
    @Table(name = "MERGE_REG_CHILD")
    public static class Child {
        @Id
        public int id;
        public String label;
    }

    @Embeddable
    public static class Link {
        @ManyToOne(fetch = FetchType.EAGER, cascade = CascadeType.MERGE)
        public Child child;
    }

    @Entity(name = "MergeRegSnapshot")
    @Table(name = "MERGE_REG_SNAP")
    public static class Snapshot {
        @Id
        public int id;
        @Temporal(TemporalType.TIMESTAMP)
        public Date stamp;
        @Temporal(TemporalType.TIMESTAMP)
        public Calendar cal;
        @Mutable
        public byte[] picture;
        @Embedded
        public Stamp moment;
        @Embedded
        public WhenClass when;
        @ElementCollection(fetch = FetchType.EAGER)
        @CollectionTable(name = "MERGE_REG_MORE")
        @OrderColumn(name = "POS")
        public List<SnapshotItem> items = new ArrayList<>();
    }

    @Embeddable
    public record Stamp(@Column(name = "EMBED_TIME") @Temporal(TemporalType.TIMESTAMP) Date created) {
    }

    @Embeddable
    public static class WhenClass {
        @Column(name = "CLASS_TIME")
        @Temporal(TemporalType.TIMESTAMP)
        public Date stamp;

        public WhenClass() {
        }

        WhenClass(long time) {
            stamp = new Date(time);
        }
    }

    @Embeddable
    public static class SnapshotItem {
        @Temporal(TemporalType.TIMESTAMP)
        public Date changed;
    }

    @Entity(name = "MergeRegBytes")
    @Table(name = "MERGE_REG_BYTES")
    public static class ByteHolder {
        @Id
        public int id;
        @Mutable
        public byte[] picture;
    }
}
