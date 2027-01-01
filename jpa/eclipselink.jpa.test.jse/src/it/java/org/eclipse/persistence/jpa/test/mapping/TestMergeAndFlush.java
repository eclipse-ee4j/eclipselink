/*
 * Copyright (c) 2027 Contributors to the Eclipse Foundation. All rights reserved.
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
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

import jakarta.persistence.Entity;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Id;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.MapKeyColumn;

import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertEquals;

/**
 * Merges an entity and changes its collections after a flush of the same transaction. The shared cache has to hold the same
 * elements as the database afterwards.
 */
@RunWith(EmfRunner.class)
public class TestMergeAndFlush {

    @Entity(name = "MergeFlushItem")
    public static class Item {
        @Id
        private int id;

        public Item() {
        }

        Item(int id) {
            this.id = id;
        }
    }

    @Entity(name = "MergeFlushOwner")
    public static class Owner {
        @Id
        private int id;

        @ManyToMany
        @JoinTable(name = "MERGE_FLUSH_ITEMS")
        private List<Item> items = new ArrayList<>();

        @ManyToMany
        @JoinTable(name = "MERGE_FLUSH_SET")
        private Set<Item> itemSet = new HashSet<>();

        @ManyToMany
        @JoinTable(name = "MERGE_FLUSH_MAP")
        @MapKeyColumn(name = "NAME")
        private Map<String, Item> itemMap = new HashMap<>();

        List<Integer> itemIds() {
            return this.items.stream().map(item -> item.id).sorted().toList();
        }
    }

    @Emf(name = "mergeAndFlushEMF", createTables = DDLGen.DROP_CREATE, classes = { Owner.class, Item.class })
    private EntityManagerFactory emf;

    /** The merge has no changes, the entity is changed after the flush. */
    @Test
    public void testAddAfterMergeAndFlush() {
        create(1);
        inTransaction(em -> {
            Owner owner = mergeUnchanged(em, 1);
            em.flush();
            owner.items.add(em.find(Item.class, 12));
        });
        assertState(1, List.of(11, 12));
    }

    @Test
    public void testAddInSeveralFlushesAfterMerge() {
        create(2);
        inTransaction(em -> {
            Owner owner = mergeUnchanged(em, 2);
            em.flush();
            owner.items.add(em.find(Item.class, 22));
            em.flush();
            owner.items.add(em.find(Item.class, 23));
        });
        assertState(2, List.of(21, 22, 23));
    }

    @Test
    public void testRemoveAfterMergeAndFlush() {
        create(3);
        inTransaction(em -> {
            Owner owner = mergeUnchanged(em, 3);
            em.flush();
            owner.items.clear();
        });
        assertState(3, List.of());
    }

    /** The set and the map must not keep an element that was added and removed again. */
    @Test
    public void testSetAndMapAfterMergeAndFlush() {
        create(4);
        inTransaction(em -> {
            Owner owner = mergeUnchanged(em, 4);
            em.flush();
            Item item = em.find(Item.class, 42);
            owner.itemSet.add(item);
            owner.itemMap.put("b", item);
            em.flush();
            owner.itemSet.remove(item);
            owner.itemMap.remove("b");
        });
        assertSetAndMap("shared cache");
        this.emf.getCache().evictAll();
        assertSetAndMap("database");
    }

    private void assertSetAndMap(String source) {
        inTransaction(em -> {
            Owner owner = em.find(Owner.class, 4);
            assertEquals(source, List.of(41), owner.itemSet.stream().map(item -> item.id).sorted().toList());
            assertEquals(source, Set.of("a"), Set.copyOf(owner.itemMap.keySet()));
        });
    }

    private Owner mergeUnchanged(EntityManager em, int id) {
        Owner owner = em.find(Owner.class, id);
        owner.itemIds();
        owner.itemSet.size();
        owner.itemMap.size();
        em.detach(owner);
        return em.merge(owner);
    }

    /** Creates an owner with the first of three items. It is not in the shared cache. */
    private void create(int id) {
        inTransaction(em -> {
            Owner owner = new Owner();
            owner.id = id;
            for (int i = 1; i <= 3; i++) {
                Item item = new Item(id * 10 + i);
                em.persist(item);
                if (i == 1) {
                    owner.items.add(item);
                    owner.itemSet.add(item);
                    owner.itemMap.put("a", item);
                }
            }
            em.persist(owner);
        });
        this.emf.getCache().evictAll();
    }

    private void assertState(int id, List<Integer> expected) {
        assertEquals("shared cache", expected, read(id));
        this.emf.getCache().evictAll();
        assertEquals("database", expected, read(id));
    }

    private List<Integer> read(int id) {
        EntityManager em = this.emf.createEntityManager();
        try {
            return em.find(Owner.class, id).itemIds();
        } finally {
            em.close();
        }
    }

    private void inTransaction(Consumer<EntityManager> work) {
        EntityManager em = this.emf.createEntityManager();
        try {
            em.getTransaction().begin();
            work.accept(em);
            em.getTransaction().commit();
        } finally {
            if (em.getTransaction().isActive()) {
                em.getTransaction().rollback();
            }
            em.close();
        }
    }
}
