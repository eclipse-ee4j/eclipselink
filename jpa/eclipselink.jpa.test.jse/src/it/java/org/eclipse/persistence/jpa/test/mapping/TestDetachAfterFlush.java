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
import java.util.Collections;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

import jakarta.persistence.CascadeType;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.Inheritance;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OneToOne;
import jakarta.persistence.OptimisticLockException;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.Version;

import org.eclipse.persistence.annotations.ChangeTracking;
import org.eclipse.persistence.annotations.ChangeTrackingType;
import org.eclipse.persistence.config.FlushClearCache;
import org.eclipse.persistence.config.PersistenceUnitProperties;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.jpa.test.framework.Property;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;

/**
 * Detaches an entity after its changes were flushed. The shared cache does not have these changes until the commit, so
 * find and merge in the same transaction must not use it.
 */
@RunWith(EmfRunner.class)
public class TestDetachAfterFlush {

    private static final BiConsumer<EntityManager, Owner> DETACH = EntityManager::detach;
    private static final BiConsumer<EntityManager, Owner> CLEAR = (em, owner) -> em.clear();

    private static final String OLD = "old [a] [a] [1] [1]";
    private static final String NEW = "new [a, z] [a, z] [1, 2] [1, 2]";

    @Entity(name = "DetachFlushItem")
    public static class Item {
        @Id
        private int id;

        public Item() {
        }

        Item(int id) {
            this.id = id;
        }
    }

    @Entity(name = "DetachFlushOwner")
    @Inheritance
    public static class Owner {
        @Id
        private int id;

        @Version
        private int version;

        private String name = "old";

        @ElementCollection
        private List<String> tags = new ArrayList<>();

        @ElementCollection
        @OrderColumn(name = "POS")
        private List<String> orderedTags = new ArrayList<>();

        @ManyToMany
        @JoinTable(name = "DETACH_FLUSH_ITEMS")
        private List<Item> items = new ArrayList<>();

        @ManyToMany
        @OrderColumn(name = "POS")
        @JoinTable(name = "DETACH_FLUSH_ORDERED")
        private List<Item> orderedItems = new ArrayList<>();

        /** Changes of the field outside of the woven class are not noticed. */
        void setName(String name) {
            this.name = name;
        }

        void change(EntityManager em, String newName, String tag, int item) {
            this.name = newName;
            this.tags.add(tag);
            this.orderedTags.add(tag);
            this.items.add(em.find(Item.class, this.id * 10 + item));
            this.orderedItems.add(em.find(Item.class, this.id * 10 + item));
        }

        String state() {
            return this.name + ' ' + this.tags.stream().sorted().toList() + ' ' + List.copyOf(this.orderedTags)
                    + ' ' + this.items.stream().map(item -> item.id % 10).sorted().toList()
                    + ' ' + this.orderedItems.stream().map(item -> item.id % 10).toList();
        }
    }

    @Entity(name = "DetachFlushChild")
    public static class Child extends Owner {
    }

    /** Its changes are found by a comparison, as without weaving. */
    @Entity(name = "DetachFlushCompared")
    @ChangeTracking(ChangeTrackingType.DEFERRED)
    public static class Compared extends Owner {
    }

    /** References an owner without changes of its own, once lazily and once eagerly. */
    @Entity(name = "DetachFlushParent")
    public static class Parent {
        @Id
        private int id;

        @OneToOne(fetch = FetchType.LAZY, cascade = CascadeType.ALL)
        private Owner lazyOwner;

        @ManyToOne(fetch = FetchType.EAGER, cascade = CascadeType.ALL)
        private Owner eagerOwner;

        @OneToMany(fetch = FetchType.LAZY, cascade = CascadeType.ALL)
        @JoinTable(name = "DETACH_FLUSH_LAZY")
        private List<Owner> lazyOwners = new ArrayList<>();

        @OneToMany(fetch = FetchType.EAGER, cascade = CascadeType.ALL)
        @JoinTable(name = "DETACH_FLUSH_EAGER")
        private List<Owner> eagerOwners = new ArrayList<>();

        List<Owner> owners() {
            return List.of(this.lazyOwner, this.eagerOwner, this.lazyOwners.get(0), this.eagerOwners.get(0));
        }

        List<String> states() {
            return owners().stream().map(Owner::state).toList();
        }
    }

    /** References the parent eagerly, so an owner is two references away. */
    @Entity(name = "DetachFlushGrandparent")
    public static class Grandparent {
        @Id
        private int id;

        @ManyToOne(fetch = FetchType.EAGER, cascade = CascadeType.ALL)
        private Parent parent;
    }

    /** References an owner only lazily and only in an embeddable. */
    @Entity(name = "DetachFlushReference")
    public static class Reference {
        @Id
        private int id;

        @ManyToOne(fetch = FetchType.LAZY)
        private Owner lazyOwner;
    }

    @Embeddable
    public static class Part {
        @ManyToOne(fetch = FetchType.EAGER)
        private Owner partOwner;
    }

    @Entity(name = "DetachFlushEmbedding")
    public static class Embedding {
        @Id
        private int id;

        @Embedded
        private Part part = new Part();
    }

    @Emf(name = "detachAfterFlushEMF", createTables = DDLGen.DROP_CREATE,
            classes = { Owner.class, Child.class, Compared.class, Item.class, Parent.class, Grandparent.class,
            Reference.class, Embedding.class, Part.class })
    private EntityManagerFactory emf;

    @Emf(name = "detachAfterFlushMergeEMF", createTables = DDLGen.CREATE_UPDATE,
            classes = { Owner.class, Child.class, Compared.class, Item.class, Parent.class, Grandparent.class,
            Reference.class, Embedding.class, Part.class },
            properties = { @Property(name = PersistenceUnitProperties.FLUSH_CLEAR_CACHE, value = FlushClearCache.Merge) })
    private EntityManagerFactory mergeEmf;

    @Test
    public void testMergeAfterDetach() {
        checkMerge(this.emf, 1, DETACH);
    }

    @Test
    public void testMergeAfterClear() {
        checkMerge(this.emf, 2, CLEAR);
    }

    @Test
    public void testMergeAfterDetachWithFlushClearCacheMerge() {
        checkMerge(this.mergeEmf, 3, DETACH);
    }

    @Test
    public void testMergeAfterClearWithFlushClearCacheMerge() {
        checkMerge(this.mergeEmf, 4, CLEAR);
    }

    @Test
    public void testFindAfterDetach() {
        checkFind(5, DETACH);
    }

    @Test
    public void testFindAfterClear() {
        checkFind(6, CLEAR);
    }

    /** The entity is changed again after the merge, and its changes are flushed a second time. */
    @Test
    public void testChangeAfterMerge() {
        create(this.emf, 7, new Owner());
        inTransaction(this.emf, em -> {
            Owner owner = em.find(Owner.class, 7);
            owner.change(em, "new", "z", 2);
            em.flush();
            em.detach(owner);
            owner = em.merge(owner);
            owner.setName("newer");
            owner.items.add(em.find(Item.class, 73));
            em.flush();
            em.clear();
            assertEquals("newer [a, z] [a, z] [1, 2, 3] [1, 2]", em.merge(owner).state());
        });
        assertState(this.emf, 7, "newer [a, z] [a, z] [1, 2, 3] [1, 2]");
    }

    /** Changes that were not flushed before the detach are only written by a merge. */
    @Test
    public void testChangeOfDetached() {
        create(this.emf, 8, new Owner());
        inTransaction(this.emf, em -> {
            Owner owner = em.find(Owner.class, 8);
            owner.state();
            owner.setName("flushed");
            em.flush();
            em.detach(owner);
            owner.change(em, "new", "z", 2);
            assertEquals("flushed [a] [a] [1] [1]", em.find(Owner.class, 8).state());
            em.merge(owner);
        });
        assertState(this.emf, 8, NEW);
    }

    /** An entity that is removed and not detached must still not be merged. */
    @Test
    public void testMergeOfRemoved() {
        create(this.emf, 9, new Owner());
        inTransaction(this.emf, em -> {
            Owner owner = em.find(Owner.class, 9);
            owner.change(em, "new", "z", 2);
            em.flush();
            em.detach(owner);
            em.remove(em.find(Owner.class, 9));
            em.flush();
            assertThrows(IllegalArgumentException.class, () -> em.merge(owner));
            em.getTransaction().setRollbackOnly();
        });
    }

    /** Only the related entities are changed, the parent and the grandparent stay as they are. */
    @Test
    public void testRelatedAfterDetach() {
        checkRelated(this.emf, 100, false);
        checkRelated(this.mergeEmf, 200, false);
    }

    @Test
    public void testRelatedAfterClear() {
        checkRelated(this.emf, 300, true);
        checkRelated(this.mergeEmf, 400, true);
    }

    /** The shared object misses the first change, so the second one must not be merged into it at the commit. */
    @Test
    public void testRemoveFromOrderedAfterClear() {
        create(this.emf, 13, new Owner());
        inTransaction(this.emf, em -> {
            Owner owner = em.find(Owner.class, 13);
            owner.change(em, "new", "z", 2);
            em.flush();
            em.clear();
            owner = em.find(Owner.class, 13);
            owner.orderedTags.remove(0);
            owner.orderedItems.remove(0);
        });
        assertState(this.emf, 13, "new [a, z] [z] [1, 2] [2]");
    }

    /** After a clear the unit of work does not know the removed entity any more, as if it was never in the cache. */
    @Test
    public void testMergeOfRemovedAfterClear() {
        create(this.emf, 14, new Owner());
        inTransaction(this.emf, em -> {
            Owner owner = em.find(Owner.class, 14);
            owner.state();
            em.remove(owner);
            em.flush();
            em.clear();
            assertNull(em.find(Owner.class, 14));
            assertThrows(OptimisticLockException.class, () -> em.merge(owner));
            em.getTransaction().setRollbackOnly();
        });
        inTransaction(this.emf, em -> em.persist(new Item(15)));
        inTransaction(this.emf, em -> {
            Item item = em.find(Item.class, 15);
            em.remove(item);
            em.flush();
            em.clear();
            em.merge(item);
        });
        this.emf.getCache().evictAll();
        inTransaction(this.emf, em -> assertEquals(15, em.find(Item.class, 15).id));
    }

    /** The parent is taken from the shared cache, the owner behind its lazy reference must not be. */
    @Test
    public void testLazyReferenceAfterDetach() {
        checkReferences(16, DETACH);
    }

    @Test
    public void testLazyReferenceAfterClear() {
        checkReferences(17, CLEAR);
    }

    /** Without a flush: the shared cache gets the new state of an entity that somebody has evicted in between. */
    @Test
    public void testChangeOfEvicted() {
        createReferences(18);
        inTransaction(this.emf, em -> {
            Owner owner = em.find(Owner.class, 18);
            owner.state();
            this.emf.getCache().evict(Owner.class, 18);
            owner.change(em, "new", "z", 2);
        });
        inTransaction(this.emf, em -> assertEquals(NEW, em.find(Embedding.class, 18).part.partOwner.state()));
        assertState(this.emf, 18, NEW);
    }

    private void checkReferences(int id, BiConsumer<EntityManager, Owner> detach) {
        createReferences(id);
        inTransaction(this.emf, em -> {
            Owner owner = em.find(Owner.class, id);
            owner.change(em, "new", "z", 2);
            em.flush();
            detach.accept(em, owner);
            assertEquals("lazy", NEW, em.find(Reference.class, id).lazyOwner.state());
            em.clear();
            assertEquals("embedded", NEW, em.find(Embedding.class, id).part.partOwner.state());
        });
        assertState(this.emf, id, NEW);
    }

    /** Creates an owner and both references to it, all of them are in the shared cache. */
    private void createReferences(int id) {
        create(this.emf, id, new Owner());
        inTransaction(this.emf, em -> {
            Reference reference = new Reference();
            reference.id = id;
            reference.lazyOwner = em.find(Owner.class, id);
            em.persist(reference);
            Embedding embedding = new Embedding();
            embedding.id = id;
            embedding.part.partOwner = reference.lazyOwner;
            em.persist(embedding);
        });
        inTransaction(this.emf, em -> {
            assertEquals(OLD, em.find(Reference.class, id).lazyOwner.state());
            assertEquals(OLD, em.find(Embedding.class, id).part.partOwner.state());
        });
    }

    private void checkRelated(EntityManagerFactory factory, int first, boolean clear) {
        for (int i = 0; i < 4; i++) {
            boolean merge = i % 2 == 0;
            boolean fromGrandparent = i > 1;
            int id = first + i * 10;
            inTransaction(factory, em -> {
                Parent parent = new Parent();
                parent.id = id;
                List<Owner> owners = new ArrayList<>();
                for (int j = 0; j < 4; j++) {
                    Owner owner = new Owner();
                    owner.id = id + j;
                    em.persist(new Item(owner.id * 10 + 1));
                    em.persist(new Item(owner.id * 10 + 2));
                    owner.change(em, "old", "a", 1);
                    owners.add(owner);
                }
                parent.lazyOwner = owners.get(0);
                parent.eagerOwner = owners.get(1);
                parent.lazyOwners.add(owners.get(2));
                parent.eagerOwners.add(owners.get(3));
                Grandparent grandparent = new Grandparent();
                grandparent.id = id;
                grandparent.parent = parent;
                em.persist(grandparent);
            });
            inTransaction(factory, em -> assertEquals(Collections.nCopies(4, OLD), em.find(Parent.class, id).states()));
            inTransaction(factory, em -> {
                Grandparent grandparent = em.find(Grandparent.class, id);
                grandparent.parent.owners().forEach(owner -> owner.change(em, "new", "z", 2));
                em.flush();
                if (clear) {
                    em.clear();
                } else {
                    em.detach(grandparent);
                }
                Parent parent;
                if (merge) {
                    parent = fromGrandparent ? em.merge(grandparent).parent : em.merge(grandparent.parent);
                } else {
                    parent = fromGrandparent ? em.find(Grandparent.class, id).parent : em.find(Parent.class, id);
                }
                assertEquals("merge " + merge + ", grandparent " + fromGrandparent, Collections.nCopies(4, NEW), parent.states());
            });
            for (int j = 0; j < 4; j++) {
                assertEquals("shared cache", NEW, read(factory, id + j));
            }
            factory.getCache().evictAll();
            for (int j = 0; j < 4; j++) {
                assertEquals("database", NEW, read(factory, id + j));
            }
        }
    }

    private void checkMerge(EntityManagerFactory factory, int number, BiConsumer<EntityManager, Owner> detach) {
        Owner[] owners = { new Owner(), new Child(), new Compared() };
        for (int i = 0; i < owners.length; i++) {
            int id = number * 10 + i;
            create(factory, id, owners[i]);
            inTransaction(factory, em -> {
                Owner owner = em.find(Owner.class, id);
                owner.change(em, "new", "z", 2);
                em.flush();
                detach.accept(em, owner);
                assertEquals(NEW, em.merge(owner).state());
            });
            assertState(factory, id, NEW);
        }
    }

    private void checkFind(int number, BiConsumer<EntityManager, Owner> detach) {
        Owner[] owners = { new Owner(), new Child(), new Compared() };
        for (int i = 0; i < owners.length; i++) {
            int id = number * 10 + i;
            create(this.emf, id, owners[i]);
            inTransaction(this.emf, em -> {
                Owner owner = em.find(Owner.class, id);
                owner.change(em, "new", "z", 2);
                em.flush();
                detach.accept(em, owner);
                assertEquals("find", NEW, em.find(Owner.class, id).state());
                detach.accept(em, em.find(Owner.class, id));
                assertEquals("query", NEW, em.createQuery("SELECT o FROM DetachFlushOwner o WHERE o.id = :id", Owner.class)
                        .setParameter("id", id).getSingleResult().state());
            });
            assertState(this.emf, id, NEW);
        }
    }

    /** Creates an entity with the first of three items. It is in the shared cache. */
    private static void create(EntityManagerFactory factory, int id, Owner owner) {
        inTransaction(factory, em -> {
            owner.id = id;
            for (int i = 1; i <= 3; i++) {
                em.persist(new Item(id * 10 + i));
            }
            owner.change(em, "old", "a", 1);
            em.persist(owner);
        });
        assertEquals(OLD, read(factory, id));
    }

    private static void assertState(EntityManagerFactory factory, int id, String expected) {
        assertEquals("shared cache", expected, read(factory, id));
        factory.getCache().evictAll();
        assertEquals("database", expected, read(factory, id));
    }

    private static String read(EntityManagerFactory factory, int id) {
        EntityManager em = factory.createEntityManager();
        try {
            return em.find(Owner.class, id).state();
        } finally {
            em.close();
        }
    }

    private static void inTransaction(EntityManagerFactory factory, Consumer<EntityManager> work) {
        EntityManager em = factory.createEntityManager();
        try {
            em.getTransaction().begin();
            work.accept(em);
            if (!em.getTransaction().getRollbackOnly()) {
                em.getTransaction().commit();
            }
        } finally {
            if (em.getTransaction().isActive()) {
                em.getTransaction().rollback();
            }
            em.close();
        }
    }
}
