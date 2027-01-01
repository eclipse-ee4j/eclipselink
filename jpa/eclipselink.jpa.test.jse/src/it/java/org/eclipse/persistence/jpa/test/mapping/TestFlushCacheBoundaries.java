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

import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import jakarta.persistence.Basic;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.Inheritance;
import jakarta.persistence.InheritanceType;
import jakarta.persistence.OneToOne;
import jakarta.persistence.OptimisticLockException;
import jakarta.persistence.Version;
import org.eclipse.persistence.annotations.ChangeTracking;
import org.eclipse.persistence.annotations.ChangeTrackingType;
import org.eclipse.persistence.config.CacheUsage;
import org.eclipse.persistence.config.QueryHints;
import org.eclipse.persistence.jpa.JpaEntityManagerFactory;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.sessions.SessionEvent;
import org.eclipse.persistence.sessions.SessionEventAdapter;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Limits of what a flush followed by a detach or a clear may change: unwritten changes, other entities, cache-only queries.
 */
@RunWith(EmfRunner.class)
public class TestFlushCacheBoundaries {
    @Entity(name = "FlushProbeLazy")
    public static class LazyRow {
        @Id private int id;
        private String label;
        @Basic(fetch = FetchType.LAZY) private String details;
        public LazyRow() {}
        LazyRow(int id) { this.id = id; label = "old"; details = "detail"; }
        String getDetails() { return details; }
        String getLabel() { return label; }
        void setLabel(String value) { label = value; }
    }

    @Embeddable
    public static class Part {
        private String code;
        @Basic(fetch = FetchType.LAZY) private String text;
        public Part() {}
        Part(String code, String text) { this.code = code; this.text = text; }
        String getCode() { return code; }
        void setCode(String value) { code = value; }
        String getText() { return text; }
    }

    @Entity(name = "FlushProbeLazyDeferred")
    @ChangeTracking(ChangeTrackingType.DEFERRED)
    public static class LazyDeferred {
        @Id private int id;
        private String label;
        @Basic(fetch = FetchType.LAZY) private String details;
        @Embedded private Part part;
        public LazyDeferred() {}
        LazyDeferred(int id) { this.id = id; label = "old"; details = "detail"; part = new Part("old", "text"); }
        String getDetails() { return details; }
        String getLabel() { return label; }
        void setLabel(String value) { label = value; }
        Part getPart() { return part; }
    }

    @Entity(name = "FlushProbeItem")
    @ChangeTracking(ChangeTrackingType.DEFERRED)
    public static class Item {
        @Id private int id;
        private String label;
        private String other;
        public Item() {}
        Item(int id) { this.id = id; label = "old"; other = "original"; }
        void setLabel(String value) { label = value; }
        void setOther(String value) { other = value; }
        String state() { return label + "/" + other; }
    }

    @Entity(name = "FlushProbeBase")
    @Inheritance(strategy = InheritanceType.SINGLE_TABLE)
    public abstract static class Base {
        @Id int id;
        @Version int version;
        private String label;
        void setLabel(String value) { label = value; }
        String getLabel() { return label; }
    }

    @Entity(name = "FlushProbeA")
    public static class A extends Base {}

    @Entity(name = "FlushProbeB")
    public static class B extends Base {}

    @Entity(name = "FlushProbeParent")
    public static class Parent {
        @Id int id;
        @OneToOne(orphanRemoval = true, fetch = FetchType.EAGER) Child child;
    }

    @Entity(name = "FlushProbeChild")
    public static class Child {
        @Id int id;
        String label;
    }

    @Emf(name = "flushProbeEMF", createTables = DDLGen.DROP_CREATE,
         classes = {LazyRow.class, LazyDeferred.class, Part.class, Item.class, Base.class, A.class, B.class, Parent.class, Child.class})
    private EntityManagerFactory emf;

    @Test
    public void lazyBasicReadMustPreserveTheSecondEdit() {
        emf.runInTransaction(em -> em.persist(new LazyRow(1)));
        emf.runInTransaction(em -> {
            LazyRow original = em.find(LazyRow.class, 1);
            assertEquals("detail", original.getDetails());
            original.setLabel("first");
            em.flush();
            em.detach(original);
            LazyRow reloaded = em.find(LazyRow.class, 1);
            reloaded.setLabel("second");
            assertEquals("second", reloaded.getLabel());
            assertEquals("detail", reloaded.getDetails());
        });
        emf.getCache().evictAll();
        try (var em = emf.createEntityManager()) {
            assertEquals("second", em.find(LazyRow.class, 1).getLabel());
        }
    }

    @Test
    public void lazyReadMustPreserveTheEditsOfAnEmbeddable() {
        emf.runInTransaction(em -> em.persist(new LazyDeferred(1)));
        emf.runInTransaction(em -> {
            LazyDeferred original = em.find(LazyDeferred.class, 1);
            original.setLabel("first");
            em.flush();
            em.detach(original);
            LazyDeferred reloaded = em.find(LazyDeferred.class, 1);
            reloaded.setLabel("second");
            reloaded.getPart().setCode("changed");
            assertEquals("text", reloaded.getPart().getText());
            assertEquals("detail", reloaded.getDetails());
            assertEquals("second", reloaded.getLabel());
            assertEquals("changed", reloaded.getPart().getCode());
        });
        emf.getCache().evictAll();
        try (var em = emf.createEntityManager()) {
            LazyDeferred stored = em.find(LazyDeferred.class, 1);
            assertEquals("second", stored.getLabel());
            assertEquals("detail", stored.getDetails());
            assertEquals("changed", stored.getPart().getCode());
            assertEquals("text", stored.getPart().getText());
        }
    }

    @Test
    public void staleSubtypeCannotOverwriteItsSibling() {
        A stale = new A();
        stale.id = 1;
        stale.setLabel("old");
        emf.runInTransaction(em -> {
            A other = new A();
            other.id = 2;
            other.setLabel("other");
            em.persist(other);
            em.persist(stale);
        });
        emf.runInTransaction(em -> em.remove(em.find(A.class, 1)));
        emf.runInTransaction(em -> {
            B replacement = new B();
            replacement.id = 1;
            replacement.setLabel("correct");
            em.persist(replacement);
        });
        emf.getCache().evictAll();
        stale.setLabel("from detached A");
        try (var em = emf.createEntityManager()) {
            em.getTransaction().begin();
            try {
                em.find(A.class, 2).setLabel("updated");
                em.flush();
                em.clear();
                assertEquals("correct", em.find(B.class, 1).getLabel());
                em.merge(stale);
                em.getTransaction().commit();
            } catch (OptimisticLockException expected) {
                if (em.getTransaction().isActive()) em.getTransaction().rollback();
            }
        }
        emf.getCache().evictAll();
        try (var em = emf.createEntityManager()) {
            assertEquals("correct", em.find(B.class, 1).getLabel());
        }
    }

    @Test
    public void mergingParentCannotCancelIndependentChildInsert() {
        emf.runInTransaction(em -> {
            Child old = new Child();
            old.id = 2;
            old.label = "old";
            em.persist(old);
            Parent parent = new Parent();
            parent.id = 1;
            parent.child = old;
            em.persist(parent);
        });
        emf.runInTransaction(em -> {
            em.remove(em.find(Parent.class, 1));
            em.flush();
            em.clear();
            Child replacement = new Child();
            replacement.id = 2;
            replacement.label = "replacement";
            em.persist(replacement);
            assertTrue(em.contains(replacement));
            Parent fresh = new Parent();
            fresh.id = 1;
            em.merge(fresh);
        });
        emf.getCache().evictAll();
        try (var em = emf.createEntityManager()) {
            Child child = em.find(Child.class, 2);
            assertNotNull("Separately persisted child was lost", child);
            assertEquals("replacement", child.label);
        }
    }

    @Test
    public void detachedEditsMustNotBePublished() {
        var policy = emf.unwrap(JpaEntityManagerFactory.class).getServerSession()
                .getDescriptor(Item.class).getCacheInvalidationPolicy();
        boolean previous = policy.shouldUpdateReadTimeOnUpdate();
        try {
            policy.setShouldUpdateReadTimeOnUpdate(true);
            emf.runInTransaction(em -> em.persist(new Item(10)));
            emf.runInTransaction(em -> {
                em.find(Item.class, 10).setLabel("first");
                em.flush();
                em.clear();
                Item current = em.find(Item.class, 10);
                current.setLabel("saved");
                em.flush();
                em.detach(current);
                current.setLabel("unsaved");
                current.setOther("not written");
            });
            String shared;
            try (var em = emf.createEntityManager()) {
                shared = em.find(Item.class, 10).state();
            }
            emf.getCache().evictAll();
            try (var em = emf.createEntityManager()) {
                String stored = em.find(Item.class, 10).state();
                assertEquals("saved/original", stored);
                assertEquals(stored, shared);
            }
        } finally {
            policy.setShouldUpdateReadTimeOnUpdate(previous);
        }
    }

    @Test
    public void cacheOnlyFindMustNotReadFlushedInsert() {
        checkCacheOnly(true);
    }

    @Test
    public void cacheOnlyPredicateMustNotRefreshStaleEntry() {
        checkCacheOnly(false);
    }

    private void checkCacheOnly(boolean insert) {
        if (!insert) {
            emf.runInTransaction(em -> em.persist(new Item(21)));
        }
        var calls = new AtomicInteger();
        var listener = new SessionEventAdapter() {
            @Override public void preExecuteCall(SessionEvent event) { calls.incrementAndGet(); }
        };
        var events = emf.unwrap(JpaEntityManagerFactory.class).getServerSession().getEventManager();
        events.addListener(listener);
        try (var em = emf.createEntityManager()) {
            em.getTransaction().begin();
            try {
                Item item;
                if (insert) {
                    item = new Item(20);
                    em.persist(item);
                } else {
                    item = em.find(Item.class, 21);
                    item.setLabel("changed");
                }
                em.flush();
                em.detach(item);
                if (insert) {
                    assertFalse(emf.getCache().contains(Item.class, 20));
                    calls.set(0);
                    Item result = em.find(Item.class, 20,
                            Map.of(QueryHints.CACHE_USAGE, CacheUsage.CheckCacheOnly));
                    assertEquals("Expected a cache miss with no SQL", 0, calls.get());
                    assertNull(result);
                } else {
                    assertTrue(emf.getCache().contains(Item.class, 21));
                    calls.set(0);
                    em.createQuery("select i from FlushProbeItem i where i.id = :id", Item.class)
                            .setParameter("id", 21)
                            .setHint(QueryHints.CACHE_USAGE, CacheUsage.CheckCacheOnly)
                            .getResultList();
                    assertEquals("A cache-only predicate must not go to the database", 0, calls.get());
                    var stale = em.createQuery("select i from FlushProbeItem i where i.label = 'old' and i.id = 21 or i.id = -1", Item.class)
                            .setHint(QueryHints.CACHE_USAGE, CacheUsage.CheckCacheOnly)
                            .getResultList();
                    assertEquals("A cache-only search must not go to the database", 0, calls.get());
                    assertTrue("The state before the flush was returned", stale.isEmpty());
                }
            } finally {
                em.getTransaction().rollback();
            }
        } finally {
            events.removeListener(listener);
        }
    }
}
