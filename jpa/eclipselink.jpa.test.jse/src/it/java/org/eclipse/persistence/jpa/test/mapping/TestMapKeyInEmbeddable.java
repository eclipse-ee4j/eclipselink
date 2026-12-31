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

package org.eclipse.persistence.jpa.test.mapping;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Function;

import jakarta.persistence.Access;
import jakarta.persistence.AccessType;
import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.MapKeyJoinColumn;
import jakarta.persistence.OneToMany;

import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertEquals;

/**
 * Maps of entities in an embeddable are read with the keys that were saved.
 */
@RunWith(EmfRunner.class)
public class TestMapKeyInEmbeddable {

    @Emf(createTables = DDLGen.DROP_CREATE, classes = { Item.class, Part.class, Label.class, Maps.class,
            InnerMaps.class, NestedMaps.class, RecordMaps.class, LabelMaps.class, ClassOwner.class, NestedOwner.class,
            RecordOwner.class, LabelOwner.class })
    private EntityManagerFactory emf;

    @Test
    public void testClass() {
        saveItems(10);
        emf.runInTransaction(em -> {
            ClassOwner owner = new ClassOwner();
            owner.id = 10;
            for (long i = 15; i < 17; i++) {
                owner.maps.items.put(em.find(Item.class, i), em.find(Item.class, i - 3));
                owner.maps.parts.put(em.find(Item.class, i), em.find(Part.class, i - 3));
            }
            em.persist(owner);
        });

        assertEquals(Map.of(15L, 12L, 16L, 13L), read(ClassOwner.class, 10, owner -> itemIds(owner.maps.items)));
        assertEquals(Map.of(15L, 12L, 16L, 13L), read(ClassOwner.class, 10, owner -> partIds(owner.maps.parts)));
    }

    @Test
    public void testNested() {
        saveItems(20);
        emf.runInTransaction(em -> {
            NestedOwner owner = new NestedOwner();
            owner.id = 20;
            for (long i = 25; i < 27; i++) {
                owner.nested.maps.items.put(em.find(Item.class, i), em.find(Item.class, i - 3));
            }
            em.persist(owner);
        });

        assertEquals(Map.of(25L, 22L, 26L, 23L), read(NestedOwner.class, 20, owner -> itemIds(owner.nested.maps.items)));
    }

    @Test
    public void testRecord() {
        saveItems(30);
        emf.runInTransaction(em -> {
            RecordOwner owner = new RecordOwner();
            owner.id = 30;
            Map<Item, Item> items = new HashMap<>();
            for (long i = 35; i < 37; i++) {
                items.put(em.find(Item.class, i), em.find(Item.class, i - 3));
            }
            owner.maps = new RecordMaps(items);
            em.persist(owner);
        });

        assertEquals(Map.of(35L, 32L, 36L, 33L), read(RecordOwner.class, 30, owner -> itemIds(owner.maps.items())));
    }

    /**
     * The other entry has to survive, the read keys decide which row is deleted.
     */
    @Test
    public void testRemoveEntry() {
        saveItems(40);
        emf.runInTransaction(em -> {
            ClassOwner owner = new ClassOwner();
            owner.id = 40;
            owner.maps.items.put(em.find(Item.class, 45L), em.find(Item.class, 42L));
            owner.maps.items.put(em.find(Item.class, 46L), em.find(Item.class, 43L));
            em.persist(owner);
        });
        emf.getCache().evictAll();
        emf.runInTransaction(em -> em.find(ClassOwner.class, 40L).maps.items.remove(em.find(Item.class, 45L)));

        assertEquals(Map.of(46L, 43L), read(ClassOwner.class, 40, owner -> itemIds(owner.maps.items)));
    }

    @Test
    public void testEmbeddedKey() {
        saveItems(50);
        emf.runInTransaction(em -> {
            LabelOwner owner = new LabelOwner();
            owner.id = 50;
            owner.maps.labels.put(new Label("a", em.find(Item.class, 55L)), em.find(Item.class, 52L));
            owner.maps.labels.put(new Label("b", em.find(Item.class, 56L)), em.find(Item.class, 53L));
            em.persist(owner);
        });

        Map<String, Long> labels = read(LabelOwner.class, 50, owner -> {
            Map<String, Long> result = new HashMap<>();
            owner.maps.labels.forEach((label, item) -> result.put(label.name + label.item.id, item.id));
            return result;
        });
        assertEquals(Map.of("a55", 52L, "b56", 53L), labels);
    }

    /**
     * Saves items and parts with ten ids. The tests use the higher ones as keys, a query without a condition finds other items too.
     */
    private void saveItems(long first) {
        emf.runInTransaction(em -> {
            for (long i = first; i < first + 10; i++) {
                Item item = new Item();
                item.id = i;
                em.persist(item);
                Part part = new Part();
                part.id = i;
                em.persist(part);
            }
        });
    }

    private <T, R> R read(Class<T> type, long id, Function<T, R> values) {
        emf.getCache().evictAll();
        return emf.callInTransaction(em -> values.apply(em.find(type, id)));
    }

    private static Map<Long, Long> itemIds(Map<Item, Item> map) {
        Map<Long, Long> ids = new HashMap<>();
        map.forEach((key, value) -> ids.put(key.id, value.id));
        return ids;
    }

    private static Map<Long, Long> partIds(Map<Item, Part> map) {
        Map<Long, Long> ids = new HashMap<>();
        map.forEach((key, value) -> ids.put(key.id, value.id));
        return ids;
    }

    @Entity(name = "MapKeyItem")
    @Access(AccessType.FIELD)
    public static class Item {
        @Id
        private long id;
    }

    @Entity(name = "MapKeyPart")
    @Access(AccessType.FIELD)
    public static class Part {
        @Id
        private long id;
    }

    @Embeddable
    @Access(AccessType.FIELD)
    public static class Maps {
        @ManyToMany
        @JoinTable(name = "MAPKEY_ITEMS")
        @MapKeyJoinColumn(name = "KEY_ID")
        private Map<Item, Item> items = new HashMap<>();

        @OneToMany
        @JoinColumn(name = "OWNER_ID")
        @MapKeyJoinColumn(name = "KEY_ID")
        private Map<Item, Part> parts = new HashMap<>();
    }

    @Embeddable
    @Access(AccessType.FIELD)
    public static class InnerMaps {
        @ManyToMany
        @JoinTable(name = "MAPKEY_NESTED_ITEMS")
        @MapKeyJoinColumn(name = "KEY_ID")
        private Map<Item, Item> items = new HashMap<>();
    }

    @Embeddable
    @Access(AccessType.FIELD)
    public static class NestedMaps {
        @Embedded
        private InnerMaps maps = new InnerMaps();
    }

    @Embeddable
    public record RecordMaps(@ManyToMany @JoinTable(name = "MAPKEY_RECORD_ITEMS") @MapKeyJoinColumn(name = "KEY_ID") Map<Item, Item> items) {
    }

    @Entity(name = "MapKeyClassOwner")
    @Access(AccessType.FIELD)
    public static class ClassOwner {
        @Id
        private long id;

        @Embedded
        private Maps maps = new Maps();
    }

    @Entity(name = "MapKeyNestedOwner")
    @Access(AccessType.FIELD)
    public static class NestedOwner {
        @Id
        private long id;

        @Embedded
        private NestedMaps nested = new NestedMaps();
    }

    @Entity(name = "MapKeyRecordOwner")
    @Access(AccessType.FIELD)
    public static class RecordOwner {
        @Id
        private long id;

        @Embedded
        private RecordMaps maps;
    }

    @Embeddable
    @Access(AccessType.FIELD)
    public static class Label {
        @Column(name = "LABEL_NAME")
        private String name;

        @ManyToOne
        @JoinColumn(name = "LABEL_ITEM")
        private Item item;

        public Label() {
        }

        Label(String name, Item item) {
            this.name = name;
            this.item = item;
        }

        @Override
        public boolean equals(Object object) {
            return object instanceof Label label && this.name.equals(label.name);
        }

        @Override
        public int hashCode() {
            return this.name.hashCode();
        }
    }

    @Embeddable
    @Access(AccessType.FIELD)
    public static class LabelMaps {
        @ManyToMany
        @JoinTable(name = "MAPKEY_LABELS")
        private Map<Label, Item> labels = new HashMap<>();
    }

    @Entity(name = "MapKeyLabelOwner")
    @Access(AccessType.FIELD)
    public static class LabelOwner {
        @Id
        private long id;

        @Embedded
        private LabelMaps maps = new LabelMaps();
    }
}
