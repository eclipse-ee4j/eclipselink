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
import java.util.List;
import java.util.function.Consumer;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;

import org.eclipse.persistence.internal.sessions.UnitOfWorkImpl;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.jpa.test.framework.SQLCallListener;
import org.eclipse.persistence.sessions.UnitOfWork;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * A lazy reference with cascade DETACH that is read after its owner was detached has to return a detached entity, but
 * must not detach entities that the application manages on its own.
 */
@RunWith(EmfRunner.class)
public class TestDetachLazyReference {

    @Emf(createTables = DDLGen.DROP_CREATE, classes = { Purchase.class, Buyer.class, Location.class, Region.class })
    private EntityManagerFactory emf;

    @SQLCallListener
    private List<String> sql;

    @Before
    public void createEntities() {
        inTransaction(em -> {
            em.createQuery("DELETE FROM DetachPurchase").executeUpdate();
            em.createQuery("DELETE FROM DetachBuyer").executeUpdate();
            em.createQuery("DELETE FROM DetachLocation").executeUpdate();
            em.createQuery("DELETE FROM DetachRegion").executeUpdate();
            Region region = new Region();
            region.id = 1;
            region.name = "region";
            em.persist(region);
            Location location = new Location();
            location.id = 1;
            location.name = "location";
            em.persist(location);
            for (int id = 1; id <= 2; id++) {
                Buyer buyer = new Buyer();
                buyer.id = id;
                buyer.name = "buyer";
                buyer.location = location;
                buyer.region = region;
                em.persist(buyer);
            }
            Purchase purchase = new Purchase();
            purchase.id = 1;
            purchase.buyer = em.find(Buyer.class, 1);
            purchase.agent = em.find(Buyer.class, 2);
            em.persist(purchase);
        });
        emf.getCache().evictAll();
    }

    @Test
    public void testReferenceIsDetached() {
        inTransaction(em -> assertReferenceIsDetached(em));
        assertBuyer("buyer");
    }

    @Test
    public void testReferenceIsDetachedWithSharedCache() {
        inTransaction(em -> em.createQuery("SELECT b FROM DetachBuyer b").getResultList());
        inTransaction(em -> assertReferenceIsDetached(em));
        assertBuyer("buyer");
    }

    @Test
    public void testReferenceIsDetachedAfterFlush() {
        inTransaction(em -> {
            em.createQuery("UPDATE DetachBuyer b SET b.name = 'updated'").executeUpdate();
            assertEquals("updated", assertReferenceIsDetached(em).oldName);
        });
        assertBuyer("updated");
    }

    @Test
    public void testNothingStaysManaged() {
        inTransaction(em -> {
            Purchase purchase = detachedPurchase(em);
            Buyer buyer = purchase.getBuyer();
            assertFalse(em.contains(buyer.getRegion()));
            assertFalse(em.contains(buyer.getLocation()));
            assertEquals("location", buyer.getLocation().getName());
            assertEquals(1, buyer.getPurchases().size());
            assertFalse(em.contains(buyer.getPurchases().get(0)));
            assertTrue(((UnitOfWorkImpl) em.unwrap(UnitOfWork.class)).getCloneMapping().isEmpty());
        });
    }

    @Test
    public void testManagedTargetStaysManaged() {
        inTransaction(em -> {
            Purchase purchase = detachedPurchase(em);
            Buyer buyer = em.find(Buyer.class, 1);
            buyer.setName("changed");
            assertEquals("changed", purchase.getBuyer().getName());
            assertTrue(em.contains(buyer));
        });
        assertBuyer("changed");
    }

    @Test
    public void testManagedTargetIsDetachedWithOwner() {
        inTransaction(em -> {
            Buyer buyer = em.find(Buyer.class, 1);
            Purchase purchase = em.find(Purchase.class, 1);
            assertFalse(emf.getPersistenceUnitUtil().isLoaded(purchase, "buyer"));
            assertTrue(sql.toString(), sql.stream().anyMatch(statement -> statement.contains("FROM DETACH_BUYER")));
            sql.clear();
            em.detach(purchase);
            assertFalse(em.contains(buyer));
            assertSame(buyer, purchase.getBuyer());
            assertTrue(sql.toString(), sql.stream().noneMatch(statement -> statement.contains("FROM DETACH_BUYER")));
            buyer.setName("lost");
        });
        assertBuyer("buyer");
    }

    @Test
    public void testManagedEntityBehindTargetStaysManaged() {
        inTransaction(em -> {
            Purchase purchase = detachedPurchase(em);
            Region region = em.find(Region.class, 1);
            Location location = em.find(Location.class, 1);
            region.setName("changed region");
            location.setName("changed location");
            Buyer buyer = purchase.getBuyer();
            assertFalse(em.contains(buyer));
            assertSame(region, buyer.getRegion());
            assertSame(location, buyer.getLocation());
            assertTrue(em.contains(region));
            assertTrue(em.contains(location));
        });
        inTransaction(em -> {
            assertEquals("changed region", em.find(Region.class, 1).getName());
            assertEquals("changed location", em.find(Location.class, 1).getName());
        });
    }

    @Test
    public void testReferenceWithoutCascadeStaysManaged() {
        inTransaction(em -> assertTrue(em.contains(detachedPurchase(em).getAgent())));
    }

    @Test
    public void testFindAfterAccess() {
        inTransaction(em -> {
            Buyer detached = detachedPurchase(em).getBuyer();
            Buyer managed = em.find(Buyer.class, 1);
            assertNotSame(detached, managed);
            managed.setName("changed");
            assertEquals("buyer", detached.getName());
        });
        assertBuyer("changed");
    }

    @Test
    public void testMerge() {
        inTransaction(em -> {
            Purchase purchase = detachedPurchase(em);
            // The merged purchase takes nothing over from the reference that was not read yet.
            Purchase merged = em.merge(purchase);
            assertTrue(em.contains(merged.getBuyer()));
        });
        inTransaction(em -> {
            Buyer buyer = detachedPurchase(em).getBuyer();
            buyer.setName("merged");
            assertTrue(em.contains(em.merge(buyer)));
        });
        assertBuyer("merged");
        inTransaction(em -> assertEquals(1, em.find(Buyer.class, 1).getPurchases().size()));
    }

    private Purchase detachedPurchase(EntityManager em) {
        Purchase purchase = em.find(Purchase.class, 1);
        assertFalse(emf.getPersistenceUnitUtil().isLoaded(purchase, "buyer"));
        em.detach(purchase);
        assertFalse(em.contains(purchase));
        assertFalse(emf.getPersistenceUnitUtil().isLoaded(purchase, "buyer"));
        return purchase;
    }

    private Buyer assertReferenceIsDetached(EntityManager em) {
        Buyer buyer = detachedPurchase(em).getBuyer();
        assertFalse(em.contains(buyer));
        buyer.oldName = buyer.getName();
        buyer.setName("lost");
        return buyer;
    }

    private void assertBuyer(String name) {
        inTransaction(em -> assertEquals(name,
                em.createNativeQuery("SELECT NAME FROM DETACH_BUYER WHERE ID = 1").getSingleResult()));
    }

    private void inTransaction(Consumer<EntityManager> work) {
        EntityManager em = emf.createEntityManager();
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

    @Entity(name = "DetachPurchase")
    @Table(name = "DETACH_PURCHASE")
    public static class Purchase {
        @Id
        private int id;
        @ManyToOne(fetch = FetchType.LAZY, cascade = CascadeType.DETACH)
        private Buyer buyer;
        @ManyToOne(fetch = FetchType.LAZY)
        private Buyer agent;

        public Buyer getBuyer() {
            return buyer;
        }

        public Buyer getAgent() {
            return agent;
        }
    }

    @Entity(name = "DetachBuyer")
    @Table(name = "DETACH_BUYER")
    public static class Buyer {
        @Id
        private int id;
        private String name;
        private transient String oldName;
        @ManyToOne(fetch = FetchType.LAZY, cascade = CascadeType.DETACH)
        private Location location;
        @ManyToOne(fetch = FetchType.EAGER)
        private Region region;
        @OneToMany(mappedBy = "buyer", cascade = CascadeType.DETACH)
        private List<Purchase> purchases = new ArrayList<>();

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }

        public Location getLocation() {
            return location;
        }

        public Region getRegion() {
            return region;
        }

        public List<Purchase> getPurchases() {
            return purchases;
        }
    }

    @Entity(name = "DetachLocation")
    @Table(name = "DETACH_LOCATION")
    public static class Location {
        @Id
        private int id;
        private String name;

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }
    }

    @Entity(name = "DetachRegion")
    @Table(name = "DETACH_REGION")
    public static class Region {
        @Id
        private int id;
        private String name;

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }
    }
}
