/*
 * Copyright (c) 2026, 2027 Contributors to the Eclipse Foundation. All rights reserved.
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
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;

import jakarta.persistence.CascadeType;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.OrderColumn;

import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * removeAll of a list must remove all equal elements, also from the database and the shared cache.
 */
@RunWith(EmfRunner.class)
public class TestListRemoveAll {

    @Entity(name = "RemoveAllItem")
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

        /** Different items can be equal. */
        @Override
        public boolean equals(Object object) {
            return object instanceof Item item && this.name.equals(item.name);
        }

        @Override
        public int hashCode() {
            return this.name.hashCode();
        }
    }

    @Entity(name = "RemoveAllOwner")
    public static class Owner {
        @Id
        private int id;

        @ElementCollection
        private List<String> tags = new ArrayList<>();

        @ElementCollection
        @OrderColumn(name = "POS")
        private List<String> orderedTags = new ArrayList<>();

        @ManyToMany(cascade = CascadeType.PERSIST)
        private List<Item> items = new ArrayList<>();
    }

    @Emf(name = "listRemoveAllEMF", createTables = DDLGen.DROP_CREATE, classes = { Owner.class, Item.class })
    private EntityManagerFactory emf;

    @Test
    public void testRemoveAll() {
        check(1, owner -> owner.tags, true);
    }

    @Test
    public void testRemoveAllOfUnreadList() {
        check(2, owner -> owner.tags, false);
    }

    @Test
    public void testRemoveAllWithOrderColumn() {
        check(3, owner -> owner.orderedTags, true);
    }

    @Test
    public void testRemoveAllOfUnreadListWithOrderColumn() {
        check(4, owner -> owner.orderedTags, false);
    }

    @Test
    public void testRemoveAllAddedToUnreadList() {
        persist(5, owner -> owner.tags.addAll(List.of("a", "b", "a")));
        try (EntityManager em = emf.createEntityManager()) {
            em.getTransaction().begin();
            Owner owner = em.find(Owner.class, 5);
            owner.tags.add("a");
            assertEquals(List.of("a", "a", "a", "b"), sorted(owner.tags));
            assertTrue(owner.tags.removeAll(List.of("a")));
            assertEquals(List.of("b"), owner.tags);
            em.getTransaction().commit();
        }
        assertEquals("shared cache", List.of("b"), read(5, owner -> owner.tags));
        emf.getCache().evictAll();
        assertEquals("database", List.of("b"), read(5, owner -> owner.tags));
    }

    /**
     * Only the elements of the list tell that they are equal to the given one, they have other ids.
     */
    @Test
    public void testRemoveAllEqualEntitiesOfUnreadList() {
        persist(6, owner -> owner.items.addAll(List.of(new Item(1, "a"), new Item(2, "a"), new Item(3, "b"))));
        try (EntityManager em = emf.createEntityManager()) {
            em.getTransaction().begin();
            Owner owner = em.find(Owner.class, 6);
            assertTrue(owner.items.removeAll(List.of(em.find(Item.class, 1))));
            assertEquals(List.of(3), itemIds(owner));
            em.getTransaction().commit();
        }
        for (String source : List.of("shared cache", "database")) {
            try (EntityManager em = emf.createEntityManager()) {
                assertEquals(source, List.of(3), itemIds(em.find(Owner.class, 6)));
            }
            emf.getCache().evictAll();
        }
    }

    /** The list is not read before the change, so the added items are applied when it is read. */
    @Test
    public void testEqualEntitiesAddedToUnreadList() {
        checkAdded(20, items -> items.removeAll(List.of(new Item(0, "a"))), List.of(1));
        checkAdded(30, items -> items.removeIf(item -> item.name.equals("a")), List.of(1));
        checkAdded(40, List::clear, List.of());
        checkAdded(50, List::size, List.of(0, 1, 2, 3));
    }

    /** Another copy of an item that is already in the database is not a second item. */
    @Test
    public void testCopyAddedToUnreadListOfDetachedOwner() {
        persist(60, owner -> owner.items.add(new Item(60, "a")));
        Item copy;
        try (EntityManager em = emf.createEntityManager()) {
            copy = em.find(Item.class, 60);
        }
        emf.getCache().evictAll();
        Owner detached;
        try (EntityManager em = emf.createEntityManager()) {
            detached = em.find(Owner.class, 60);
        }
        assertFalse(emf.getPersistenceUnitUtil().isLoaded(detached, "items"));
        detached.items.add(copy);
        emf.runInTransaction(em -> assertEquals(List.of(60), itemIds(em.merge(detached))));
        emf.getCache().evictAll();
        try (EntityManager em = emf.createEntityManager()) {
            assertEquals(List.of(60), itemIds(em.find(Owner.class, 60)));
        }
    }

    @SuppressWarnings("removal")
    private void checkAdded(int id, Consumer<List<Item>> change, List<Integer> expected) {
        List<Integer> ids = expected.stream().map(index -> id + index).toList();
        persist(id, owner -> owner.items.addAll(List.of(new Item(id, "a"), new Item(id + 1, "b"))));
        try (EntityManager em = emf.createEntityManager()) {
            em.getTransaction().begin();
            em.persist(new Item(id + 2, "a"));
            em.persist(new Item(id + 3, "a"));
            em.getTransaction().commit();
        }
        try (EntityManager em = emf.createEntityManager()) {
            em.getTransaction().begin();
            Owner owner = em.find(Owner.class, id);
            List<Item> added = List.of(em.find(Item.class, id + 2), em.find(Item.class, id + 3));
            assertFalse(emf.getPersistenceUnitUtil().isLoaded(owner, "items"));
            owner.items.addAll(added);
            change.accept(owner.items);
            assertEquals(ids, itemIds(owner));
            em.getTransaction().commit();
        }
        try (EntityManager em = emf.createEntityManager()) {
            assertEquals("rows", ids.toString(), em.createNativeQuery(
                    "SELECT items_ID FROM REMOVEALLOWNER_REMOVEALLITEM WHERE RemoveAllOwner_ID = " + id + " ORDER BY items_ID").getResultList().toString());
        }
        for (String source : List.of("shared cache", "database")) {
            try (EntityManager em = emf.createEntityManager()) {
                assertEquals(source, ids, itemIds(em.find(Owner.class, id)));
            }
            emf.getCache().evictAll();
        }
    }

    private static List<Integer> itemIds(Owner owner) {
        return owner.items.stream().map(item -> item.id).sorted().toList();
    }

    private void persist(int id, Consumer<Owner> values) {
        try (EntityManager em = emf.createEntityManager()) {
            em.getTransaction().begin();
            Owner owner = new Owner();
            owner.id = id;
            values.accept(owner);
            em.persist(owner);
            em.getTransaction().commit();
        }
        emf.getCache().evictAll();
    }

    private void check(int id, Function<Owner, List<String>> attribute, boolean read) {
        persist(id, owner -> attribute.apply(owner).addAll(List.of("a", "b", "a", "c", "a")));
        try (EntityManager em = emf.createEntityManager()) {
            em.getTransaction().begin();
            List<String> list = attribute.apply(em.find(Owner.class, id));
            if (read) {
                assertEquals(5, list.size());
            }
            assertTrue(list.removeAll(List.of("a", "x")));
            assertEquals(List.of("b", "c"), sorted(list));
            em.getTransaction().commit();
        }
        assertEquals("shared cache", List.of("b", "c"), read(id, attribute));
        emf.getCache().evictAll();
        assertEquals("database", List.of("b", "c"), read(id, attribute));
    }

    private List<String> read(int id, Function<Owner, List<String>> attribute) {
        try (EntityManager em = emf.createEntityManager()) {
            return sorted(attribute.apply(em.find(Owner.class, id)));
        }
    }

    private static List<String> sorted(List<String> list) {
        return list.stream().sorted().toList();
    }
}
