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

import jakarta.persistence.CascadeType;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.EntityTransaction;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import org.eclipse.persistence.annotations.BatchFetchType;
import org.eclipse.persistence.config.QueryHints;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.sessions.SessionEventAdapter;
import org.eclipse.persistence.sessions.UnitOfWork;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * Detaching an entity must not discard changes of entities that stay managed (#289).
 */
@SuppressWarnings("removal")
@RunWith(EmfRunner.class)
public class TestDetachManagedChanges {
    @Emf(name = "detach-changes", createTables = DDLGen.DROP_CREATE, classes = {Purchase.class, Buyer.class, Links.class, Folder.class, Page.class})
    private EntityManagerFactory emf;
    private final List<EntityTransaction> transactions = new ArrayList<>();

    @Entity(name = "D76Purchase")
    @Table(name = "D76_PURCHASE")
    public static class Purchase {
        @Id int id;
        @ManyToOne(fetch = FetchType.LAZY, cascade = {CascadeType.DETACH, CascadeType.REFRESH})
        Buyer buyer;
        @Embedded Links links;
        public Buyer getBuyer() { return buyer; }
    }

    @Entity(name = "D76Buyer")
    @Table(name = "D76_BUYER")
    public static class Buyer {
        @Id int id;
        String name;
        public int getId() { return id; }
        public String getName() { return name; }
        public void setName(String value) { name = value; }
    }

    @Entity(name = "D76Folder")
    @Table(name = "D76_FOLDER")
    public static class Folder {
        @Id int id;
        @OneToMany(cascade = CascadeType.ALL, orphanRemoval = true)
        @JoinColumn(name = "FOLDER_ID")
        List<Page> pages = new ArrayList<>();
        public List<Page> getPages() { return pages; }
    }

    @Entity(name = "D76Page")
    @Table(name = "D76_PAGE")
    public static class Page {
        @Id int id;
        @ManyToOne(cascade = CascadeType.DETACH)
        Buyer buyer;
    }

    @Embeddable
    public static class Links {
        @ManyToOne(fetch = FetchType.LAZY, cascade = CascadeType.DETACH)
        @JoinColumn(name = "LINKED_ID")
        Buyer linked;
    }

    @Test public void detachNewOwnerWithEmbeddedReference() {
        try (var em = emf.createEntityManager()) {
            begin(em);
            Buyer b = em.find(Buyer.class, 2);
            b.setName("changed");
            Purchase p = new Purchase();
            p.id = 77;
            p.links = new Links();
            p.links.linked = b;
            assertFalse(em.contains(p));
            em.detach(p);
            commitAndCheck(em, b);
        }
    }

    @Before public void seed() {
        emf.runInTransaction(em -> {
            em.createQuery("DELETE FROM D76Purchase").executeUpdate();
            em.createQuery("DELETE FROM D76Buyer").executeUpdate();
            for (int i = 1; i <= 2; i++) {
                Buyer b = new Buyer();
                b.id = i;
                b.name = "before";
                em.persist(b);
                Purchase p = new Purchase();
                p.id = i;
                p.buyer = b;
                em.persist(p);
            }
        });
        emf.getCache().evictAll();
    }

    @After
    public void rollback() {
        // A failed test must not keep its locks.
        for (EntityTransaction transaction : transactions) {
            if (transaction.isActive()) {
                transaction.rollback();
            }
        }
    }

    private void begin(EntityManager em) {
        EntityTransaction transaction = em.getTransaction();
        transaction.begin();
        transactions.add(transaction);
    }

    private static void commitAndCheck(EntityManager em, Buyer buyer) {
        boolean managed = em.contains(buyer);
        String beforeCommit = buyer.getName();
        em.getTransaction().commit();
        Object stored = em.createNativeQuery("SELECT NAME FROM D76_BUYER WHERE ID = 2").getSingleResult();
        assertEquals("managed=" + managed + ", name before commit=" + beforeCommit, "changed", stored);
        assertTrue(managed);
    }

    @Test public void persistedRemovedBeforeFlush() { detachRemoved(true, false); }
    @Test public void persistedRemovedAfterFlush() { detachRemoved(true, true); }
    @Test public void existingRemoved() { detachRemoved(false, false); }
    private void detachRemoved(boolean persist, boolean flush) {
        try (var em = emf.createEntityManager()) {
            begin(em);
            Buyer b = em.find(Buyer.class, 2);
            Purchase p;
            if (persist) {
                p = new Purchase();
                p.id = 45;
                p.buyer = b;
                em.persist(p);
                if (flush) em.flush();
            } else {
                p = em.find(Purchase.class, 2);
                assertSame(b, p.getBuyer());
            }
            em.remove(p);
            assertFalse(em.contains(p));
            assertTrue(em.contains(b));
            em.detach(p);
            assertFalse("detach of removed parent must still cascade", em.contains(b));
            em.getTransaction().rollback();
        }
    }

    @Test public void singleDetach() { repeat(false, false); }
    @Test public void repeatedDetach() { repeat(false, true); }
    @Test public void detachAfterClear() { repeat(true, true); }

    private void repeat(boolean clear, boolean repeat) {
        try (var em = emf.createEntityManager()) {
            begin(em);
            Purchase p = em.find(Purchase.class, 2);
            if (clear) em.clear();
            else em.detach(p);
            assertFalse(em.contains(p));
            Buyer b = em.find(Buyer.class, 2);
            b.setName("changed");
            assertFalse(emf.getPersistenceUnitUtil().isLoaded(p, "buyer"));
            if (repeat) em.detach(p);
            commitAndCheck(em, b);
        }
    }

    @Test public void detachWithoutAccessJOIN() { detachOnly(BatchFetchType.JOIN, true); }
    @Test public void plainBatchControlJOIN() { detachOnly(BatchFetchType.JOIN, false); }
    @Test public void listenerThenReadJOIN() { readBoth(BatchFetchType.JOIN, true); }
    @Test public void readWithoutListenerControlJOIN() { readBoth(BatchFetchType.JOIN, false); }
    @Test public void detachWithoutAccessEXISTS() { detachOnly(BatchFetchType.EXISTS, true); }
    @Test public void plainBatchControlEXISTS() { detachOnly(BatchFetchType.EXISTS, false); }
    @Test public void listenerThenReadEXISTS() { readBoth(BatchFetchType.EXISTS, true); }
    @Test public void readWithoutListenerControlEXISTS() { readBoth(BatchFetchType.EXISTS, false); }
    @Test public void detachWithoutAccessIN() { detachOnly(BatchFetchType.IN, true); }
    @Test public void plainBatchControlIN() { detachOnly(BatchFetchType.IN, false); }
    @Test public void listenerThenReadIN() { readBoth(BatchFetchType.IN, true); }
    @Test public void readWithoutListenerControlIN() { readBoth(BatchFetchType.IN, false); }

    // Ensure the batch is executed in a UnitOfWork that has already written.
    private static void writeAndFlush(EntityManager em) {
        Buyer extra = new Buyer();
        extra.id = 3;
        extra.name = "extra";
        em.persist(extra);
        em.flush();
    }

    private List<Purchase> queryOwners(EntityManager em, BatchFetchType type, boolean refresh) {
        var query = em.createQuery("SELECT p FROM D76Purchase p ORDER BY p.id", Purchase.class);
        query.setHint(QueryHints.BATCH, "p.buyer").setHint(QueryHints.BATCH_TYPE, type);
        if (refresh) query.setHint(QueryHints.REFRESH, true);
        List<Purchase> owners = query.getResultList();
        assertEquals(2, owners.size());
        assertFalse(emf.getPersistenceUnitUtil().isLoaded(owners.get(0), "buyer"));
        assertFalse(emf.getPersistenceUnitUtil().isLoaded(owners.get(1), "buyer"));
        return owners;
    }

    // No listener, no getBuyer() call. Only purchase 1 is detached.
    private void detachOnly(BatchFetchType type, boolean refresh) {
        try (var em = emf.createEntityManager()) {
            begin(em);
            writeAndFlush(em);
            Buyer first = em.find(Buyer.class, 1);
            Buyer second = em.find(Buyer.class, 2);
            List<Purchase> owners = queryOwners(em, type, refresh);
            assertTrue(em.contains(first));
            second.setName("changed");
            assertEquals("changed", second.getName());
            em.detach(owners.get(0));
            assertTrue(em.contains(owners.get(1)));
            commitAndCheck(em, second);
        }
    }

    // Check the separate listener case described in the PR and its listener-free control.
    private void readBoth(BatchFetchType type, boolean listener) {
        try (var em = emf.createEntityManager()) {
            begin(em);
            writeAndFlush(em);
            Buyer second = em.find(Buyer.class, 2);
            List<Purchase> owners = queryOwners(em, type, true);
            if (listener) em.unwrap(UnitOfWork.class).getEventManager().addListener(new SessionEventAdapter() {});
            em.detach(owners.get(0));
            assertEquals(1, owners.get(0).getBuyer().getId());
            second.setName("changed");
            assertEquals("changed", second.getName());
            assertSame(second, owners.get(1).getBuyer());
            assertTrue(em.contains(owners.get(1)));
            commitAndCheck(em, second);
        }
    }

    // A removed owner is not managed any more after the flush, but the detach still cascades, once.
    @Test public void removedAndFlushed() {
        try (var em = emf.createEntityManager()) {
            begin(em);
            Purchase p = em.find(Purchase.class, 2);
            assertEquals(2, p.getBuyer().getId());
            Buyer b = p.getBuyer();
            em.remove(p);
            em.flush();
            em.detach(p);
            assertFalse(em.contains(b));
            Buyer found = em.find(Buyer.class, 2);
            assertNotSame(b, found);
            p.buyer = found;
            em.detach(p);
            assertTrue("the owner was detached already", em.contains(found));
            em.getTransaction().rollback();
        }
    }

    // A new orphan is removed by the flush without being written.
    @Test public void newOrphan() {
        try (var em = emf.createEntityManager()) {
            begin(em);
            Folder folder = new Folder();
            folder.id = 1;
            Page page = new Page();
            page.id = 1;
            page.buyer = em.find(Buyer.class, 2);
            folder.getPages().add(page);
            em.persist(folder);
            assertTrue(em.contains(page));
            folder.getPages().remove(page);
            em.flush();
            assertFalse(em.contains(page));
            em.detach(page);
            assertFalse("detach of an orphan must still cascade", em.contains(page.buyer));
            em.getTransaction().rollback();
        }
    }

    // The same instance is not removed any more after clear.
    @Test public void removedAndCleared() {
        try (var em = emf.createEntityManager()) {
            begin(em);
            Purchase p = em.find(Purchase.class, 2);
            assertEquals(2, p.getBuyer().getId());
            em.remove(p);
            em.flush();
            em.clear();
            Buyer found = em.find(Buyer.class, 2);
            p.buyer = found;
            em.detach(p);
            assertTrue(em.contains(found));
            em.getTransaction().rollback();
        }
    }

    // The managed target is the value of the detached owner, without a query.
    @Test public void registeredTargetIsValue() {
        try (var em = emf.createEntityManager()) {
            begin(em);
            Buyer b = em.find(Buyer.class, 2);
            Purchase p = em.find(Purchase.class, 2);
            b.setName("changed");
            em.detach(p);
            assertFalse(em.contains(b));
            assertSame(b, p.getBuyer());
            assertEquals("changed", p.getBuyer().getName());
            em.getTransaction().rollback();
        }
    }

    // Objects without changes are still refreshed when a managed owner is read after a detached one.
    @Test public void listenerThenReadStillRefreshes() {
        try (var em = emf.createEntityManager()) {
            begin(em);
            writeAndFlush(em);
            Buyer second = em.find(Buyer.class, 2);
            List<Purchase> owners = queryOwners(em, BatchFetchType.JOIN, true);
            em.unwrap(UnitOfWork.class).getEventManager().addListener(new SessionEventAdapter() {});
            em.detach(owners.get(0));
            assertEquals(1, owners.get(0).getBuyer().getId());
            em.createNativeQuery("UPDATE D76_BUYER SET NAME = 'native' WHERE ID = 2").executeUpdate();
            assertSame(second, owners.get(1).getBuyer());
            assertEquals("native", second.getName());
            em.getTransaction().rollback();
        }
    }
}
