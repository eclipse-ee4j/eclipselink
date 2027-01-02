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
import jakarta.persistence.Entity;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import org.eclipse.persistence.annotations.BatchFetchType;
import org.eclipse.persistence.annotations.ChangeTracking;
import org.eclipse.persistence.annotations.ChangeTrackingType;
import org.eclipse.persistence.config.CascadePolicy;
import org.eclipse.persistence.config.QueryHints;
import org.eclipse.persistence.internal.sessions.UnitOfWorkImpl;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.queries.ReadQuery;
import org.eclipse.persistence.sessions.SessionEventAdapter;
import org.eclipse.persistence.sessions.UnitOfWork;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * Changes of managed entities below the target of a refreshing batch are kept if an owner of the batch is detached (#289).
 */
@SuppressWarnings("removal")
@RunWith(EmfRunner.class)
public class TestDetachNestedBatch {
    @Emf(name = "detach-nested-batch", createTables = DDLGen.DROP_CREATE, classes = {Shipment.class, Carrier.class, Region.class, Depot.class, Place.class})
    private EntityManagerFactory emf;

    @Entity(name = "DNBPlace")
    @Table(name = "DNB_PLACE")
    public static class Place {
        @Id int id;
        String name;
        @ManyToOne(fetch = FetchType.LAZY, cascade = CascadeType.DETACH)
        @JoinColumn(name = "PARENT_ID")
        Place parent;
        public Place getParent() { return parent; }
        public String getName() { return name; }
    }

    @Entity(name = "DNBShipment")
    @Table(name = "DNB_SHIPMENT")
    public static class Shipment implements Serializable {
        @Id int id;
        @ManyToOne(fetch = FetchType.LAZY, cascade = {CascadeType.DETACH, CascadeType.REFRESH})
        Carrier carrier;
        public Carrier getCarrier() { return carrier; }
    }

    @Entity(name = "DNBCarrier")
    @Table(name = "DNB_CARRIER")
    public static class Carrier implements Serializable {
        @Id int id;
        @ManyToOne(fetch = FetchType.LAZY, cascade = CascadeType.REFRESH)
        Region region;
        @ManyToOne(fetch = FetchType.EAGER, cascade = CascadeType.REFRESH)
        Depot depot;
        public Region getRegion() { return region; }
        public Depot getDepot() { return depot; }
    }

    @Entity(name = "DNBRegion")
    @Table(name = "DNB_REGION")
    public static class Region implements Serializable {
        @Id int id;
        String name;
        public String getName() { return name; }
        public void setName(String value) { name = value; }
    }

    @Entity(name = "DNBDepot")
    @Table(name = "DNB_DEPOT")
    @ChangeTracking(ChangeTrackingType.DEFERRED)
    public static class Depot implements Serializable {
        @Id int id;
        String name;
        public String getName() { return name; }
        public void setName(String value) { name = value; }
    }

    @Before
    public void seed() {
        emf.runInTransaction(em -> {
            for (String entity : List.of("DNBShipment", "DNBCarrier", "DNBRegion", "DNBDepot")) {
                em.createQuery("DELETE FROM " + entity).executeUpdate();
            }
            for (int i = 1; i <= 4; i++) {
                Region region = new Region();
                region.id = i;
                region.name = "before";
                em.persist(region);
                Depot depot = new Depot();
                depot.id = i;
                depot.name = "before";
                em.persist(depot);
                Carrier carrier = new Carrier();
                carrier.id = i;
                carrier.region = region;
                carrier.depot = depot;
                em.persist(carrier);
                Shipment shipment = new Shipment();
                shipment.id = i;
                shipment.carrier = carrier;
                em.persist(shipment);
            }
        });
        emf.getCache().evictAll();
    }

    /** Runs the test for each batch type, and releases the locks also if it fails. */
    private void forEachType(boolean listener, TestBody body) {
        for (BatchFetchType type : BatchFetchType.values()) {
            seed();
            try (EntityManager em = emf.createEntityManager()) {
                em.getTransaction().begin();
                try {
                    // The batch is executed in the unit of work only after a write.
                    em.createNativeQuery("UPDATE DNB_REGION SET NAME = 'none' WHERE ID = 0").executeUpdate();
                    body.run(em, type, () -> {
                        if (listener) {
                            em.unwrap(UnitOfWork.class).getEventManager().addListener(new SessionEventAdapter() {});
                        }
                    });
                } finally {
                    if (em.getTransaction().isActive()) {
                        em.getTransaction().rollback();
                    }
                }
            }
        }
    }

    private interface TestBody {
        void run(EntityManager em, BatchFetchType type, Runnable addListener);
    }

    private static List<Shipment> shipments(EntityManager em, BatchFetchType type) {
        return em.createQuery("SELECT s FROM DNBShipment s ORDER BY s.id", Shipment.class)
                .setHint(QueryHints.BATCH, "s.carrier").setHint(QueryHints.BATCH, "s.carrier.region")
                .setHint(QueryHints.BATCH_TYPE, type)
                .setHint(QueryHints.REFRESH, true).setHint(QueryHints.REFRESH_CASCADE, CascadePolicy.CascadeAllParts)
                .getResultList();
    }

    private static void commitAndCheck(EntityManager em, BatchFetchType type, String table) {
        em.getTransaction().commit();
        assertEquals(type.name(), "changed",
                em.createNativeQuery("SELECT NAME FROM " + table + " WHERE ID = 2").getSingleResult());
    }

    @Test public void nestedRead() { nestedRead(false, false, false); }
    @Test public void nestedReadWithListener() { nestedRead(true, false, false); }
    @Test public void nestedReadCarrierFirst() { nestedRead(false, false, true); }
    @Test public void nestedReadCarrierFirstWithListener() { nestedRead(true, false, true); }
    @Test public void nestedReadBothDetached() { nestedRead(false, true, false); }
    @Test public void nestedReadBothDetachedWithListener() { nestedRead(true, true, false); }
    @Test public void nestedReadBothDetachedCarrierFirst() { nestedRead(false, true, true); }
    @Test public void nestedReadBothDetachedCarrierFirstWithListener() { nestedRead(true, true, true); }

    /** The region is changed after the detached shipment has read its own one. */
    private void nestedRead(boolean listener, boolean bothDetached, boolean carrierFirst) {
        forEachType(listener, (em, type, addListener) -> {
            Region region = em.find(Region.class, 2);
            List<Shipment> shipments = shipments(em, type);
            addListener.run();
            em.detach(shipments.get(0));
            if (bothDetached) {
                em.detach(shipments.get(1));
            }
            assertEquals(1, shipments.get(0).getCarrier().getRegion().id);
            if (carrierFirst) {
                assertEquals(2, shipments.get(1).getCarrier().id);
            }
            region.setName("changed");
            assertSame(type.name(), region, shipments.get(1).getCarrier().getRegion());
            commitAndCheck(em, type, "DNB_REGION");
        });
    }

    @Test public void eagerTarget() { eagerTarget(false, false); }
    @Test public void eagerTargetWithListener() { eagerTarget(true, false); }
    @Test public void eagerTargetBothDetached() { eagerTarget(false, true); }
    @Test public void eagerTargetBothDetachedWithListener() { eagerTarget(true, true); }

    /** The depot is refreshed together with its carrier. It compares its state with a backup to find changes. */
    private void eagerTarget(boolean listener, boolean bothDetached) {
        forEachType(listener, (em, type, addListener) -> {
            Depot depot = em.find(Depot.class, 2);
            List<Shipment> shipments = shipments(em, type);
            addListener.run();
            em.detach(shipments.get(0));
            if (bothDetached) {
                em.detach(shipments.get(1));
            }
            assertEquals(1, shipments.get(0).getCarrier().id);
            depot.setName("changed");
            assertSame(type.name(), depot, shipments.get(1).getCarrier().getDepot());
            commitAndCheck(em, type, "DNB_DEPOT");
        });
    }

    /** With IN batches each page is read separately, and the detached owner is on the second one. */
    @Test
    public void laterPageWithListener() {
        forEachType(true, (em, type, addListener) -> {
            Depot depot = em.find(Depot.class, 4);
            List<Shipment> shipments = em.createQuery("SELECT s FROM DNBShipment s ORDER BY s.id", Shipment.class)
                    .setHint(QueryHints.BATCH, "s.carrier").setHint(QueryHints.BATCH_TYPE, type).setHint(QueryHints.BATCH_SIZE, 2)
                    .setHint(QueryHints.REFRESH, true).setHint(QueryHints.REFRESH_CASCADE, CascadePolicy.CascadeAllParts)
                    .getResultList();
            addListener.run();
            em.detach(shipments.get(2));
            assertEquals(1, shipments.get(0).getCarrier().id);
            assertEquals(3, shipments.get(2).getCarrier().id);
            depot.setName("changed");
            assertSame(type.name(), depot, shipments.get(3).getCarrier().getDepot());
            em.getTransaction().commit();
            assertEquals(type.name(), "changed",
                    em.createNativeQuery("SELECT NAME FROM DNB_DEPOT WHERE ID = 4").getSingleResult());
        });
    }

    @Test public void managedCarrierFirst() { managedCarrierFirst(false); }
    @Test public void managedCarrierFirstWithListener() { managedCarrierFirst(true); }

    /** The carrier of the managed shipment is read before the detached shipment reads anything. */
    private void managedCarrierFirst(boolean listener) {
        forEachType(listener, (em, type, addListener) -> {
            Region region = em.find(Region.class, 2);
            List<Shipment> shipments = shipments(em, type);
            addListener.run();
            em.detach(shipments.get(0));
            Carrier carrier = shipments.get(1).getCarrier();
            assertEquals(1, shipments.get(0).getCarrier().getRegion().id);
            region.setName("changed");
            assertSame(type.name(), region, carrier.getRegion());
            commitAndCheck(em, type, "DNB_REGION");
        });
    }

    @Test public void laterQueryRefreshes() { otherQueryRefreshes(false, false); }
    @Test public void laterQueryRefreshesWithListener() { otherQueryRefreshes(true, false); }
    @Test public void earlierQueryRefreshes() { otherQueryRefreshes(false, true); }
    @Test public void earlierQueryRefreshesWithListener() { otherQueryRefreshes(true, true); }

    /** The detached owner of one query has no influence on the refresh of another query. */
    private void otherQueryRefreshes(boolean listener, boolean queryFirst) {
        forEachType(listener, (em, type, addListener) -> {
            List<Shipment> shipments = em.createQuery("SELECT s FROM DNBShipment s WHERE s.id < 3 ORDER BY s.id", Shipment.class)
                    .setHint(QueryHints.BATCH, "s.carrier").setHint(QueryHints.BATCH_TYPE, type).getResultList();
            addListener.run();
            em.detach(shipments.get(0));
            if (!queryFirst) {
                assertEquals(1, shipments.get(0).getCarrier().id);
            }
            List<Shipment> others = em.createQuery("SELECT s FROM DNBShipment s WHERE s.id > 2 ORDER BY s.id", Shipment.class)
                    .setHint(QueryHints.BATCH, "s.carrier").setHint(QueryHints.BATCH_TYPE, type)
                    .setHint(QueryHints.REFRESH, true).setHint(QueryHints.REFRESH_CASCADE, CascadePolicy.CascadeAllParts)
                    .getResultList();
            Depot depot = em.find(Depot.class, 3);
            if (queryFirst) {
                assertEquals(1, shipments.get(0).getCarrier().id);
            }
            em.createNativeQuery("UPDATE DNB_DEPOT SET NAME = 'native' WHERE ID = 3").executeUpdate();
            assertSame(type.name(), depot, others.get(0).getCarrier().getDepot());
            assertEquals(type.name(), "native", depot.getName());
        });
    }

    /** An entity that is found after the query is refreshed by the first read of the batch, also by a detached owner. */
    @Test
    public void firstReadRefreshesFoundEntity() {
        forEachType(false, (em, type, addListener) -> {
            List<Shipment> shipments = shipments(em, type);
            Depot depot = em.find(Depot.class, 2);
            em.detach(shipments.get(0));
            em.createNativeQuery("UPDATE DNB_DEPOT SET NAME = 'native' WHERE ID = 2").executeUpdate();
            assertEquals(1, shipments.get(0).getCarrier().id);
            assertSame(type.name(), depot, shipments.get(1).getCarrier().getDepot());
            assertEquals(type.name(), "native", depot.getName());
        });
    }

    /** Both levels of the batch use the same mapping. */
    @Test
    public void sameMappingTwice() {
        forEachType(false, (em, type, addListener) -> {
            for (int i = 6; i > 0; i--) {
                em.createNativeQuery("INSERT INTO DNB_PLACE (ID, NAME, PARENT_ID) VALUES (?1, 'before', " + (i > 4 ? "NULL" : i + 2) + ")")
                        .setParameter(1, i).executeUpdate();
            }
            List<Place> places = em.createQuery("SELECT p FROM DNBPlace p WHERE p.id < 3 ORDER BY p.id", Place.class)
                    .setHint(QueryHints.BATCH, "p.parent").setHint(QueryHints.BATCH, "p.parent.parent")
                    .setHint(QueryHints.BATCH_TYPE, type)
                    .setHint(QueryHints.REFRESH, true).setHint(QueryHints.REFRESH_CASCADE, CascadePolicy.CascadeAllParts)
                    .getResultList();
            em.detach(places.get(0));
            assertEquals(3, places.get(0).getParent().id);
            Place parent = places.get(1).getParent();
            Place top = em.find(Place.class, 6);
            em.createNativeQuery("UPDATE DNB_PLACE SET NAME = 'native' WHERE ID = 6").executeUpdate();
            assertSame(type.name(), top, parent.getParent());
            assertEquals(type.name(), "native", top.getName());
        });
    }

    /** Without changes the later read still refreshes, with tracked and with compared changes. */
    @Test
    public void unchangedIsRefreshed() {
        forEachType(true, (em, type, addListener) -> {
            Region region = em.find(Region.class, 2);
            Depot depot = em.find(Depot.class, 2);
            List<Shipment> shipments = shipments(em, type);
            addListener.run();
            em.detach(shipments.get(0));
            assertEquals(1, shipments.get(0).getCarrier().getRegion().id);
            em.createNativeQuery("UPDATE DNB_REGION SET NAME = 'native' WHERE ID = 2").executeUpdate();
            em.createNativeQuery("UPDATE DNB_DEPOT SET NAME = 'native' WHERE ID = 2").executeUpdate();
            assertSame(type.name(), region, shipments.get(1).getCarrier().getRegion());
            assertEquals(type.name(), "native", region.getName());
            assertEquals(type.name(), "native", depot.getName());
        });
    }

    /** The batch queries of a unit of work are serializable, also the nested ones and the ones of detached owners. */
    @Test
    public void batchQueriesAreSerializable() {
        forEachType(false, (em, type, addListener) -> {
            List<Shipment> shipments = shipments(em, type);
            em.detach(shipments.get(0));
            assertEquals(1, shipments.get(0).getCarrier().getRegion().id);
            assertEquals(2, shipments.get(1).getCarrier().getRegion().id);
            UnitOfWorkImpl unitOfWork = em.unwrap(UnitOfWorkImpl.class);
            assertTrue(type.name(), unitOfWork.getBatchQueries().size() > 1);
            assertFalse(type.name(), unitOfWork.getDetachedBatchQueries().isEmpty());
            List<ReadQuery> queries = new ArrayList<>(unitOfWork.getBatchQueries().values());
            queries.addAll(unitOfWork.getDetachedBatchQueries().values());
            for (ReadQuery query : queries) {
                ReadQuery restored = (ReadQuery) serialize(query);
                assertEquals(type.name(), query.getReferenceClass(), restored.getReferenceClass());
            }
        });
    }

    @Test
    public void unitOfWorkIsSerializable() {
        forEachType(false, (em, type, addListener) -> {
            List<Shipment> shipments = shipments(em, type);
            em.detach(shipments.get(0));
            assertEquals(2, shipments.get(1).getCarrier().getRegion().id);
            serialize(em.unwrap(UnitOfWorkImpl.class));
        });
    }

    private static Object serialize(Object object) {
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (ObjectOutputStream output = new ObjectOutputStream(bytes)) {
                output.writeObject(object);
            }
            try (ObjectInputStream input = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
                return input.readObject();
            }
        } catch (IOException | ClassNotFoundException e) {
            throw new AssertionError("Not serializable", e);
        }
    }
}
