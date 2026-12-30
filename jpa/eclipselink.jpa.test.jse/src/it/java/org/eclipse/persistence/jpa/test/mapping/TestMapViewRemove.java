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
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Consumer;

import jakarta.persistence.CascadeType;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Id;
import jakarta.persistence.JoinTable;
import jakarta.persistence.MapKeyColumn;
import jakarta.persistence.OneToMany;

import org.eclipse.persistence.annotations.ChangeTracking;
import org.eclipse.persistence.annotations.ChangeTrackingType;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Changes a managed map with its entry set, key set and values. The shared cache and the database have to hold the
 * same entries as a plain map after the same change.
 */
@RunWith(EmfRunner.class)
public class TestMapViewRemove {

    /** An owner of a map with basic values and of a map with entity values. */
    interface Owner {
        void init(long id);

        Map<Integer, Integer> numbers();

        Map<Integer, Item> items();

        void replaceItems(Map<Integer, Item> items);
    }

    @Entity(name = "MapViewItem")
    public static class Item {
        @Id
        private long id;

        public Item() {
        }

        Item(long id) {
            this.id = id;
        }
    }

    /** Woven, the maps report their changes. */
    @Entity(name = "MapViewTracked")
    public static class Tracked implements Owner {
        @Id
        private long id;
        @ElementCollection
        @CollectionTable(name = "MAP_VIEW_TRACKED_NUMBERS")
        private Map<Integer, Integer> numbers = new HashMap<>();
        @OneToMany(cascade = CascadeType.PERSIST)
        @JoinTable(name = "MAP_VIEW_TRACKED_ITEMS")
        @MapKeyColumn(name = "POS")
        private Map<Integer, Item> items = new HashMap<>();

        @Override
        public void init(long id) {
            this.id = id;
        }

        @Override
        public Map<Integer, Integer> numbers() {
            return numbers;
        }

        @Override
        public Map<Integer, Item> items() {
            return items;
        }

        @Override
        public void replaceItems(Map<Integer, Item> items) {
            this.items = items;
        }
    }

    /** The maps are compared with their backup, as without weaving. */
    @Entity(name = "MapViewCompared")
    @ChangeTracking(ChangeTrackingType.DEFERRED)
    public static class Compared implements Owner {
        @Id
        private long id;
        @ElementCollection
        @CollectionTable(name = "MAP_VIEW_COMPARED_NUMBERS")
        private Map<Integer, Integer> numbers = new HashMap<>();
        @OneToMany(cascade = CascadeType.PERSIST)
        @JoinTable(name = "MAP_VIEW_COMPARED_ITEMS")
        @MapKeyColumn(name = "POS")
        private Map<Integer, Item> items = new HashMap<>();

        @Override
        public void init(long id) {
            this.id = id;
        }

        @Override
        public Map<Integer, Integer> numbers() {
            return numbers;
        }

        @Override
        public Map<Integer, Item> items() {
            return items;
        }

        @Override
        public void replaceItems(Map<Integer, Item> items) {
            this.items = items;
        }
    }

    @Emf(name = "mapViewRemove", createTables = DDLGen.DROP_CREATE, classes = {Item.class, Tracked.class, Compared.class})
    private EntityManagerFactory emf;

    private static long lastId;

    @Test
    public void testEntrySetRemoveOtherValue() {
        check(Map.of(1, 1, 2, 2), owner -> {
            assertFalse(owner.numbers().entrySet().remove(Map.entry(1, 7)));
            assertFalse(owner.items().entrySet().remove(Map.entry(1, owner.items().get(2))));
        });
    }

    @Test
    public void testEntrySetRemove() {
        check(Map.of(2, 2), owner -> {
            assertTrue(owner.numbers().entrySet().remove(Map.entry(1, 1)));
            assertTrue(owner.items().entrySet().remove(Map.entry(1, owner.items().get(1))));
        });
    }

    @Test
    public void testEntrySetRemoveAll() {
        check(Map.of(1, 1), owner -> {
            assertTrue(owner.numbers().entrySet().removeAll(Set.of(Map.entry(1, 7), Map.entry(2, 2))));
            Item second = owner.items().get(2);
            assertTrue(owner.items().entrySet().removeAll(Set.of(Map.entry(1, second), Map.entry(2, second))));
        });
    }

    @Test
    public void testKeySetRetainAllNumbers() {
        check(Map.of(2, 2), Map.of(1, 1, 2, 2), owner -> assertTrue(owner.numbers().keySet().retainAll(Set.of(2))));
    }

    @Test
    public void testKeySetRetainAllItems() {
        check(Map.of(1, 1, 2, 2), Map.of(2, 2), owner -> assertTrue(owner.items().keySet().retainAll(Set.of(2))));
    }

    /** The removal is the only change of its transaction, the new map has to report it with the removed value. */
    @Test
    public void testKeySetRetainAllItemsOfReplacedMap() {
        check(Map.of(1, 1, 2, 2), Map.of(2, 2), owner -> owner.replaceItems(new HashMap<>(owner.items())),
                owner -> assertTrue(owner.items().keySet().retainAll(Set.of(2))));
    }

    @Test
    public void testEntrySetValue() {
        check(Map.of(1, 7, 2, 2), Map.of(1, 7, 2, 2), owner -> {
            for (Map.Entry<Integer, Integer> entry : owner.numbers().entrySet()) {
                if (entry.getKey() == 1) {
                    entry.setValue(7);
                }
            }
            for (Map.Entry<Integer, Item> entry : owner.items().entrySet()) {
                if (entry.getKey() == 1) {
                    entry.setValue(new Item(entry.getValue().id + 6));
                }
            }
        });
    }

    @Test
    public void testValuesRemoveAllEqualValues() {
        check(Map.of(2, 2), Map.of(1, 1, 2, 2), owner -> owner.numbers().put(3, 1),
                owner -> assertTrue(owner.numbers().values().removeAll(Set.of(1))));
    }

    /** One of two entries with an equal value is removed, the other one has to stay. */
    @Test
    public void testValuesIteratorRemoveEqualValue() {
        checkSaved(null, owner -> owner.numbers().put(3, 1), owner -> {
            Iterator<Integer> values = owner.numbers().values().iterator();
            while (values.next() != 1) {
                // Find the first of the two values.
            }
            values.remove();
            assertEquals(2, owner.numbers().size());
        });
    }

    private void check(Map<Integer, Integer> expected, Consumer<Owner> change) {
        check(expected, expected, change);
    }

    @SafeVarargs
    private void check(Map<Integer, Integer> numbers, Map<Integer, Integer> items, Consumer<Owner>... steps) {
        checkSaved(new TreeMap<>(numbers) + " " + new TreeMap<>(items), steps);
    }

    /**
     * The maps start with the keys 1 and 2. The value has the number of the key. Runs each step in a transaction
     * of its own with the same entity manager. The shared cache and the database have to hold the maps of the managed
     * entity, which are the expected ones if they are given.
     */
    @SafeVarargs
    private void checkSaved(String expectedMaps, Consumer<Owner>... steps) {
        for (Owner owner : List.of(new Tracked(), new Compared())) {
            Class<? extends Owner> type = owner.getClass();
            String name = type.getSimpleName();
            long id = ++lastId;
            owner.init(id);
            for (int i = 1; i <= 2; i++) {
                owner.numbers().put(i, i);
                owner.items().put(i, new Item(id * 10 + i));
            }
            emf.runInTransaction(em -> em.persist(owner));
            assertEquals(name, "{1=1, 2=2} {1=1, 2=2}", read(type, id));
            String expected;
            try (EntityManager em = emf.createEntityManager()) {
                Owner found = em.find(type, id);
                for (Consumer<Owner> step : steps) {
                    em.getTransaction().begin();
                    step.accept(found);
                    em.getTransaction().commit();
                }
                expected = toString(found);
            }
            if (expectedMaps != null) {
                assertEquals(name + ", managed entity", expectedMaps, expected);
            }
            assertEquals(name + ", shared cache", expected, read(type, id));
            emf.getCache().evictAll();
            assertEquals(name + ", database", expected, read(type, id));
        }
    }

    private String read(Class<? extends Owner> type, long id) {
        return emf.callInTransaction(em -> toString(em.find(type, id)));
    }

    private static String toString(Owner owner) {
        Map<Integer, Long> items = new TreeMap<>();
        owner.items().forEach((key, item) -> items.put(key, item.id % 10));
        return new TreeMap<>(owner.numbers()) + " " + items;
    }
}
