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

import jakarta.persistence.*;
import org.eclipse.persistence.annotations.BatchFetchType;
import org.eclipse.persistence.config.CascadePolicy;
import org.eclipse.persistence.config.PersistenceUnitProperties;
import org.eclipse.persistence.config.QueryHints;
import org.eclipse.persistence.config.ReferenceMode;
import org.eclipse.persistence.queries.FetchGroup;
import org.eclipse.persistence.sessions.SessionEvent;
import org.eclipse.persistence.sessions.SessionEventAdapter;
import org.eclipse.persistence.sessions.UnitOfWork;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import static org.junit.Assert.*;

/**
 * Reading a lazy relationship of a detached entity detaches only the objects of that relationship.
 */
@SuppressWarnings("removal")
@RunWith(EmfRunner.class)
public class TestDetachedLoadScope {
    @Emf(createTables = DDLGen.DROP_CREATE, classes = {Purchase.class, Buyer.class, Line.class})
    private EntityManagerFactory emf;

    @Entity(name = "ProbePurchase")
    public static class Purchase {
        @Id private int id;
        @ManyToOne(fetch = FetchType.LAZY, cascade = CascadeType.DETACH)
        private Buyer buyer;
        @OneToMany(cascade = {CascadeType.PERSIST, CascadeType.DETACH})
        @JoinColumn(name = "PURCHASE_ID")
        @OrderBy("id")
        private List<Line> lines = new ArrayList<>();
        public Buyer getBuyer() { return buyer; }
        public List<Line> getLines() { return lines; }
    }

    @Entity(name = "ProbeLine")
    public static class Line {
        @Id private int id;
        private String name;
        public String getName() { return name; }
        public void setName(String name) { this.name = name; }
    }

    @Entity(name = "ProbeBuyer")
    public static class Buyer {
        @Id private int id;
        private String name;
        public int getId() { return id; }
        public String getName() { return name; }
        public void setName(String name) { this.name = name; }
    }

    @Before
    public void seed() {
        try (EntityManager em = emf.createEntityManager()) {
            em.getTransaction().begin();
            em.createQuery("DELETE FROM ProbeLine").executeUpdate();
            em.createQuery("DELETE FROM ProbePurchase").executeUpdate();
            em.createQuery("DELETE FROM ProbeBuyer").executeUpdate();
            for (int i = 1; i <= 2; i++) {
                Buyer b = new Buyer();
                b.id = i;
                b.name = "before";
                em.persist(b);
                Purchase p = new Purchase();
                p.id = i;
                p.buyer = b;
                Line line = new Line();
                line.id = i;
                line.name = "before";
                p.lines.add(line);
                em.persist(p);
            }
            em.getTransaction().commit();
        }
        emf.getCache().evictAll();
    }

    @Test public void siblingExists() { sibling(BatchFetchType.EXISTS, true, true); }
    @Test public void siblingJoin()   { sibling(BatchFetchType.JOIN, true, true); }
    @Test public void siblingIn()     { sibling(BatchFetchType.IN, true, true); }
    @Test public void noPriorWrite()  { sibling(BatchFetchType.EXISTS, false, true); }
    @Test public void managedFirst()  { sibling(BatchFetchType.EXISTS, true, false); }
    @Test public void noBatch()       { sibling(null, true, true); }
    @Test public void independentFindInListener() { listener(false, Map.of()); }
    @Test public void flushInListener() { listener(true, Map.of()); }

    /** The objects of a batch of collections belong to their owners, too. */
    @Test
    public void siblingCollection() {
        forEachBatchType((em, type) -> {
            insert(em);
            List<Purchase> owners = batchQuery(em, type, "p.lines").getResultList();
            em.detach(owners.get(0));
            Line detached = owners.get(0).getLines().get(0);
            Line managed = owners.get(1).getLines().get(0);
            assertFalse(type.name(), em.contains(detached));
            assertTrue(type.name(), em.contains(managed));
            detached.setName("changed");
            managed.setName("changed");
            em.getTransaction().commit();
            assertEquals(type.name(), List.of("before", "changed"),
                    em.createNativeQuery("SELECT NAME FROM PROBELINE ORDER BY ID").getResultList());
        });
    }

    /** The batch keeps an object that is detached after it was read. */
    @Test
    public void detachedAfterBatch() {
        forEachBatchType((em, type) -> {
            insert(em);
            List<Purchase> owners = purchases(em, type);
            assertEquals(1, owners.get(0).getBuyer().getId());
            em.detach(em.find(Buyer.class, 2));
            Buyer buyer = owners.get(1).getBuyer();
            buyer.setName("changed");
            commitAndCheck(em, buyer);
        });
    }

    /** Detached owners share a batch, and all of its targets are detached. */
    @Test
    public void detachedOwnersShareBatch() {
        forEachBatchType((em, type) -> {
            insert(em);
            em.createNativeQuery("INSERT INTO PROBEPURCHASE (ID, BUYER_ID) VALUES (3, 2)").executeUpdate();
            List<Purchase> owners = purchases(em, type);
            owners.forEach(em::detach);
            Buyer first = owners.get(0).getBuyer();
            // Not seen by the second owner, because its target was read together with the first one.
            em.createNativeQuery("UPDATE PROBEBUYER SET NAME = 'later' WHERE ID = 2").executeUpdate();
            Buyer second = owners.get(1).getBuyer();
            assertEquals(type.name(), "before", second.getName());
            assertSame(type.name(), second, owners.get(2).getBuyer());
            assertFalse(type.name(), em.contains(first));
            assertFalse(type.name(), em.contains(second));
            second.setName("detached");
            Buyer found = em.find(Buyer.class, 2);
            assertNotSame(type.name(), second, found);
            found.setName("changed");
            commitAndCheck(em, found);
        });
    }

    @Test
    public void elementDetachedAfterBatch() {
        forEachBatchType((em, type) -> {
            insert(em);
            List<Purchase> owners = batchQuery(em, type, "p.lines").getResultList();
            assertEquals(1, owners.get(0).getLines().size());
            em.detach(em.find(Line.class, 2));
            Line line = owners.get(1).getLines().get(0);
            assertTrue(type.name(), em.contains(line));
            line.setName("changed");
            em.getTransaction().commit();
            assertEquals(type.name(), "changed",
                    em.createNativeQuery("SELECT NAME FROM PROBELINE WHERE ID = 2").getSingleResult());
        });
    }

    /** The batch of the detached owners refreshes like the one of the managed owners. */
    @Test
    public void refresh() {
        forEachBatchType((em, type) -> {
            em.find(Buyer.class, 1);
            em.clear();
            em.createNativeQuery("UPDATE PROBEBUYER SET NAME = 'fresh' WHERE ID = 1").executeUpdate();
            List<Purchase> owners = refreshing(batchQuery(em, type, "p.buyer")).getResultList();
            em.detach(owners.get(0));
            assertEquals(type.name(), "fresh", owners.get(0).getBuyer().getName());
            assertFalse(type.name(), em.contains(owners.get(0).getBuyer()));
        });
    }

    /** The batch of the detached owners does not refresh a target that a managed owner has read. */
    @Test
    public void refreshKeepsChangeOfSharedTarget() {
        forEachBatchType((em, type) -> {
            em.createNativeQuery("UPDATE PROBEPURCHASE SET BUYER_ID = 2 WHERE ID = 1").executeUpdate();
            List<Purchase> owners = refreshing(batchQuery(em, type, "p.buyer")).getResultList();
            em.detach(owners.get(0));
            Buyer buyer = owners.get(1).getBuyer();
            buyer.setName("changed");
            assertSame(type.name(), buyer, owners.get(0).getBuyer());
            commitAndCheck(em, buyer);
        });
    }

    /** The batch of the managed owners does not refresh a target again that the one of the detached owners has read. */
    @Test
    public void refreshKeepsChangeAfterDetachedRead() {
        forEachBatchType((em, type) -> {
            insert(em);
            Buyer buyer = em.find(Buyer.class, 2);
            List<Purchase> owners = refreshing(batchQuery(em, type, "p.buyer")).getResultList();
            em.detach(owners.get(0));
            owners.get(0).getBuyer();
            buyer.setName("changed");
            assertSame(type.name(), buyer, owners.get(1).getBuyer());
            commitAndCheck(em, buyer);
        });
    }

    /** The same if the managed owners have already read the first page of their batch. */
    @Test
    public void refreshKeepsChangeInNextPage() {
        forEachBatchType((em, type) -> {
            em.createNativeQuery("INSERT INTO PROBEPURCHASE (ID, BUYER_ID) VALUES (3, 2)").executeUpdate();
            List<Purchase> owners = refreshing(batchQuery(em, type, "p.buyer")).setHint(QueryHints.BATCH_SIZE, 1).getResultList();
            em.detach(owners.get(1));
            Buyer buyer = em.find(Buyer.class, 2);
            owners.get(0).getBuyer();
            owners.get(1).getBuyer();
            buyer.setName("changed");
            assertSame(type.name(), buyer, owners.get(2).getBuyer());
            commitAndCheck(em, buyer);
        });
    }

    /** A listener finds the target of a managed owner of the same batch, or the detached owner has no target. */
    @Test
    public void independentFindInListenerBatch() {
        forEachBatchType((em, type) -> {
            em.createNativeQuery("INSERT INTO PROBEPURCHASE (ID, BUYER_ID) VALUES (3, NULL)").executeUpdate();
            List<Purchase> owners = purchases(em, type);
            em.detach(owners.get(0));
            em.detach(owners.get(2));
            Buyer[] other = new Buyer[1];
            em.unwrap(UnitOfWork.class).getEventManager().addListener(new SessionEventAdapter() {
                boolean entered;
                @Override public void postExecuteQuery(SessionEvent event) {
                    if (entered) return;
                    entered = true;
                    other[0] = em.find(Buyer.class, 2);
                }
            });
            assertFalse(type.name(), em.contains(owners.get(0).getBuyer()));
            assertNull(type.name(), owners.get(2).getBuyer());
            other[0].setName("changed");
            assertSame(type.name(), other[0], owners.get(1).getBuyer());
            commitAndCheck(em, other[0]);
        });
    }

    /** The separate read for a detached object of the batch does not refresh the instance that is managed now. */
    @Test
    public void refreshKeepsChangeOfFoundTarget() {
        forEachBatchType((em, type) -> {
            insert(em);
            List<Purchase> owners = refreshing(batchQuery(em, type, "p.buyer")).getResultList();
            owners.get(0).getBuyer();
            em.detach(em.find(Buyer.class, 2));
            Buyer buyer = em.find(Buyer.class, 2);
            buyer.setName("changed");
            assertSame(type.name(), buyer, owners.get(1).getBuyer());
            commitAndCheck(em, buyer);
        });
    }

    @Test
    public void nullReference() {
        forEachBatchType((em, type) -> {
            em.createNativeQuery("UPDATE PROBEPURCHASE SET BUYER_ID = NULL WHERE ID = 1").executeUpdate();
            List<Purchase> owners = purchases(em, type);
            em.detach(owners.get(0));
            assertNull(type.name(), owners.get(0).getBuyer());
            assertEquals(type.name(), 2, owners.get(1).getBuyer().getId());
        });
    }

    /** Both the batch of the detached owners and the separate read use the fetch group of the original query. */
    @Test
    public void fetchGroup() {
        forEachBatchType((em, type) -> {
            insert(em);
            FetchGroup group = new FetchGroup();
            group.addAttribute("buyer.id");
            List<Purchase> owners = batchQuery(em, type, "p.buyer").setHint(QueryHints.FETCH_GROUP, group).getResultList();
            em.detach(owners.get(0));
            Buyer buyer = owners.get(0).getBuyer();
            assertFalse(type.name(), emf.getPersistenceUnitUtil().isLoaded(buyer, "name"));

            em.clear();
            owners = batchQuery(em, type, "p.buyer").setHint(QueryHints.FETCH_GROUP, group).getResultList();
            owners.get(0).getBuyer();
            em.detach(em.find(Buyer.class, 2));
            buyer = owners.get(1).getBuyer();
            assertTrue(type.name(), em.contains(buyer));
            assertFalse(type.name(), emf.getPersistenceUnitUtil().isLoaded(buyer, "name"));
        });
    }

    /** The target stays managed if a new object refers to it. */
    @Test
    public void listenerPersistsReferrer() {
        inTransaction(em -> {
            em.createQuery("UPDATE ProbeBuyer b SET b.name = 'first' WHERE b.id = 2").executeUpdate();
            Purchase owner = em.find(Purchase.class, 2);
            em.detach(owner);
            Purchase referrer = new Purchase();
            referrer.id = 3;
            em.unwrap(UnitOfWork.class).getEventManager().addListener(new SessionEventAdapter() {
                boolean entered;
                @Override public void postExecuteQuery(SessionEvent event) {
                    if (entered) return;
                    entered = true;
                    referrer.buyer = em.find(Buyer.class, 2);
                    em.persist(referrer);
                }
            });
            Buyer buyer = owner.getBuyer();
            assertSame(buyer, referrer.getBuyer());
            assertTrue(em.contains(referrer));
            buyer.setName("changed");
            commitAndCheck(em, buyer);
        });
    }

    private void forEachBatchType(BiConsumer<EntityManager, BatchFetchType> test) {
        for (BatchFetchType type : BatchFetchType.values()) {
            seed();
            inTransaction(em -> test.accept(em, type));
        }
    }

    private void inTransaction(Consumer<EntityManager> test) {
        try (EntityManager em = emf.createEntityManager()) {
            em.getTransaction().begin();
            try {
                test.accept(em);
            } finally {
                if (em.getTransaction().isActive()) em.getTransaction().rollback();
            }
        }
    }

    private static TypedQuery<Purchase> batchQuery(EntityManager em, BatchFetchType type, String attribute) {
        return em.createQuery("SELECT p FROM ProbePurchase p ORDER BY p.id", Purchase.class)
                .setHint(QueryHints.BATCH, attribute).setHint(QueryHints.BATCH_TYPE, type);
    }

    private static TypedQuery<Purchase> refreshing(TypedQuery<Purchase> query) {
        return query.setHint(QueryHints.REFRESH, true)
                .setHint(QueryHints.REFRESH_CASCADE, CascadePolicy.CascadeAllParts);
    }

    @Test public void independentFindInListenerWeak() { listener(false, WEAK); }
    @Test public void flushInListenerWeak() { listener(true, WEAK); }

    private static final Map<String, Object> WEAK = Map.of(
            PersistenceUnitProperties.PERSISTENCE_CONTEXT_REFERENCE_MODE, ReferenceMode.WEAK.name());

    private static void insert(EntityManager em) {
        Buyer extra = new Buyer();
        extra.id = 3;
        extra.name = "extra";
        em.persist(extra);
        em.flush();
    }

    private static List<Purchase> purchases(EntityManager em, BatchFetchType type) {
        TypedQuery<Purchase> query = em.createQuery("SELECT p FROM ProbePurchase p ORDER BY p.id", Purchase.class);
        if (type != null) {
            query.setHint(QueryHints.BATCH, "p.buyer").setHint(QueryHints.BATCH_TYPE, type);
        }
        return query.getResultList();
    }

    private void sibling(BatchFetchType type, boolean write, boolean detachedFirst) {
        try (EntityManager em = emf.createEntityManager()) {
            em.getTransaction().begin();
            try {
                if (write) {
                    insert(em);
                }
                List<Purchase> owners = purchases(em, type);
                assertEquals(2, owners.size());
                Purchase first = owners.get(0);
                Purchase second = owners.get(1);
                em.detach(first);
                assertFalse(em.contains(first));
                assertTrue(em.contains(second));
                assertFalse(emf.getPersistenceUnitUtil().isLoaded(first, "buyer"));
                assertFalse(emf.getPersistenceUnitUtil().isLoaded(second, "buyer"));
                if (detachedFirst) assertEquals(1, first.getBuyer().getId());
                Buyer other = second.getBuyer();
                assertEquals(2, other.getId());
                if (!detachedFirst) assertEquals(1, first.getBuyer().getId());
                assertTrue(em.contains(second));
                other.setName("changed");
                commitAndCheck(em, other);
            } finally {
                if (em.getTransaction().isActive()) em.getTransaction().rollback();
            }
        }
    }

    private void listener(boolean flush, Map<String, Object> properties) {
        try (EntityManager em = emf.createEntityManager(properties)) {
            em.getTransaction().begin();
            try {
                em.createQuery("UPDATE ProbeBuyer b SET b.name = 'first' WHERE b.id = 1").executeUpdate();
                Purchase first = em.find(Purchase.class, 1);
                em.detach(first);
                assertFalse(emf.getPersistenceUnitUtil().isLoaded(first, "buyer"));
                Buyer[] other = new Buyer[1];
                UnitOfWork uow = em.unwrap(UnitOfWork.class);
                SessionEventAdapter listener = new SessionEventAdapter() {
                    boolean entered;
                    @Override public void postExecuteQuery(SessionEvent event) {
                        if (entered) return;
                        entered = true;
                        other[0] = em.find(Buyer.class, 2);
                        other[0].setName("changed");
                        if (flush) em.flush();
                    }
                };
                uow.getEventManager().addListener(listener);
                try {
                    assertEquals(1, first.getBuyer().getId());
                } finally {
                    uow.getEventManager().removeListener(listener);
                }
                assertNotNull("Listener did not run", other[0]);
                commitAndCheck(em, other[0]);
            } finally {
                if (em.getTransaction().isActive()) em.getTransaction().rollback();
            }
        }
    }

    private void commitAndCheck(EntityManager em, Buyer buyer) {
        boolean managed = em.contains(buyer);
        boolean same = buyer == em.find(Buyer.class, 2);
        em.getTransaction().commit();
        Object value = em.createNativeQuery("SELECT NAME FROM PROBEBUYER WHERE ID = 2").getSingleResult();
        assertEquals("managed = " + managed + ", same instance = " + same, "changed", value);
        assertTrue(managed);
        assertTrue(same);
    }
}
