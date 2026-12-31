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

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.ListIterator;
import java.util.Vector;
import java.util.function.Consumer;

import jakarta.persistence.CascadeType;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Id;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderColumn;

import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertEquals;

/**
 * Changes of a list with an order column must be written to the database and merged into the shared cache.
 */
@RunWith(EmfRunner.class)
public class TestOrderedListChanges {

    @Entity(name = "OrderedItem")
    public static class Item {
        @Id
        private int id;
        private String name;

        public Item() {
        }

        Item(int id, String name) {
            this.id = id;
            this.name = name;
        }

        @Override
        public String toString() {
            return this.name;
        }
    }

    @Entity(name = "OrderedOwner")
    public static class Owner {
        @Id
        private int id;

        @ManyToMany
        @OrderColumn(name = "POS")
        @JoinTable(name = "ORDERED_OWNER_ITEMS")
        private List<Item> items = new ArrayList<>();

        @OneToMany(cascade = CascadeType.ALL, orphanRemoval = true)
        @OrderColumn(name = "POS")
        @JoinTable(name = "ORDERED_OWNER_PARTS")
        private List<Item> parts = new ArrayList<>();

        @ElementCollection
        @OrderColumn(name = "POS")
        private List<String> tags = new ArrayList<>();

        @ManyToMany
        @JoinTable(name = "ORDERED_OWNER_PLAIN")
        private List<Item> plain = new ArrayList<>();
    }

    @Emf(name = "orderedListEMF", createTables = DDLGen.DROP_CREATE, classes = { Item.class, Owner.class })
    private EntityManagerFactory emf;

    @Test
    public void testSetOnIterator() {
        // Replace the first element, the iterator of the reversed list reaches it with previous()
        check(list -> {
            Object last = list.remove(2);
            ListIterator<Object> iterator = list.reversed().listIterator();
            iterator.next();
            iterator.next();
            iterator.set(last);
        });
        check(list -> {
            Object last = list.remove(2);
            ListIterator<Object> iterator = list.listIterator(2);
            iterator.previous();
            iterator.set(last);
        });
    }

    @Test
    public void testSort() {
        check(list -> list.sort(Comparator.comparing(Object::toString).reversed()));
        check(list -> list.reversed().sort(Comparator.comparing(Object::toString)));
        check(Collections::reverse);
        check(list -> list.subList(1, 3).sort(Comparator.comparing(Object::toString).reversed()));
    }

    @Test
    public void testSubList() {
        check(list -> list.subList(0, 1).clear());
        check(list -> list.reversed().subList(0, 2).clear());
        check(list -> list.subList(1, 3).remove(0));
    }

    @Test
    public void testSetSize() {
        check(list -> ((Vector<?>) list).setSize(1));
    }

    @Test
    public void testRetainAll() {
        check(list -> list.retainAll(List.of(list.get(0), list.get(2))));
        check(list -> list.retainAll(List.of(list.get(2))));
    }

    /**
     * Without an order column a new order of the same elements is not a change.
     */
    @Test
    public void testWithoutOrderColumn() {
        create();
        try (EntityManager em = emf.createEntityManager()) {
            em.getTransaction().begin();
            Owner owner = em.find(Owner.class, 1);
            owner.plain.size();
            owner.plain.sort(Comparator.comparing((Item item) -> item.name).reversed());
            owner.plain.subList(0, 1).clear();
            em.getTransaction().commit();
        }
        assertEquals("[a, b]", read(owner -> owner.plain).stream().map(String::valueOf).sorted().toList().toString());
        emf.getCache().evictAll();
        assertEquals("[a, b]", read(owner -> owner.plain).stream().map(String::valueOf).sorted().toList().toString());
    }

    @SuppressWarnings("unchecked")
    private void check(Consumer<List<Object>> change) {
        List<java.util.function.Function<Owner, List<?>>> attributes = List.of(owner -> owner.items, owner -> owner.parts, owner -> owner.tags);
        for (var attribute : attributes) {
            create();
            String expected;
            try (EntityManager em = emf.createEntityManager()) {
                em.getTransaction().begin();
                List<Object> list = (List<Object>) attribute.apply(em.find(Owner.class, 1));
                list.size();
                change.accept(list);
                expected = new ArrayList<>(list).toString();
                em.getTransaction().commit();
            }
            assertEquals("shared cache", expected, read(attribute).toString());
            emf.getCache().evictAll();
            assertEquals("database", expected, read(attribute).toString());
        }
    }

    private List<?> read(java.util.function.Function<Owner, List<?>> attribute) {
        try (EntityManager em = emf.createEntityManager()) {
            return new ArrayList<>(attribute.apply(em.find(Owner.class, 1)));
        }
    }

    private void create() {
        try (EntityManager em = emf.createEntityManager()) {
            em.getTransaction().begin();
            Owner old = em.find(Owner.class, 1);
            if (old != null) {
                old.items.clear();
                old.plain.clear();
                em.remove(old);
                em.flush();
            }
            em.createQuery("DELETE FROM OrderedItem i").executeUpdate();
            Owner owner = new Owner();
            owner.id = 1;
            String[] names = { "a", "b", "c" };
            for (int i = 0; i < names.length; i++) {
                Item item = new Item(i + 1, names[i]);
                em.persist(item);
                owner.items.add(item);
                owner.plain.add(item);
                owner.parts.add(new Item(i + 11, names[i]));
                owner.tags.add(names[i]);
            }
            em.persist(owner);
            em.getTransaction().commit();
        }
        emf.getCache().evictAll();
    }
}
