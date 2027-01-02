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
package org.eclipse.persistence.jpa.test.query;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Tuple;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Root;

import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.jpa.test.framework.Property;
import org.eclipse.persistence.jpa.test.query.model.LazyBasicPayment;
import org.eclipse.persistence.jpa.test.query.model.LazyBasicPayment.Card;
import org.eclipse.persistence.jpa.test.query.model.LazyBasicPayment.Label;
import org.eclipse.persistence.jpa.test.query.model.LazyBasicPayment.Method;
import org.eclipse.persistence.jpa.test.query.model.LazyBasicPayment.Owner;
import org.eclipse.persistence.jpa.test.query.model.LazyBasicPayment.Slot;
import org.eclipse.persistence.jpa.test.query.model.LazyBasicPayment.Store;
import org.eclipse.persistence.queries.FetchGroupTracker;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

/** Fetch joins of woven entities which have a lazy basic attribute and so a default fetch group. */
@RunWith(EmfRunner.class)
public class TestFetchJoinLazyBasic {

    @Emf(name = "fetch-join-lazy-basic", createTables = DDLGen.DROP_CREATE,
            classes = {LazyBasicPayment.class, Owner.class, Label.class, Method.class, Card.class,
                    Store.class, Slot.class},
            properties = @Property(name = "jakarta.persistence.sharedCache.mode", value = "NONE"))
    private EntityManagerFactory emf;

    @Before
    public void seed() {
        // The bug needs fetch groups.
        assertTrue(FetchGroupTracker.class.isAssignableFrom(Owner.class));
        emf.runInTransaction(em -> {
            if (em.find(LazyBasicPayment.class, 1) != null) {
                return;
            }
            Label first = new Label(1, "first");
            Label second = new Label(2, "second");
            Label third = new Label(3, "third");
            Owner owner = new Owner(1, "owner name", "owner memo", first);
            Card card = new Card(1, "card memo", "brand");
            LazyBasicPayment payment = new LazyBasicPayment(1, "payment note", 77, owner, card);
            payment.getLabels().addAll(List.of(third, first, second));
            payment.getKeyedLabels().putAll(Map.of("a", second, "b", third));
            Owner keeper = new Owner(2, "keeper name", "keeper memo", second);
            Store store = new Store(1, "store note", 11, keeper, owner);
            store.getLabelsBySlot().putAll(Map.of(new Slot("s", 1), first, new Slot("s", 2), second));
            store.getLabelsByOwner().putAll(Map.of(owner, second, keeper, third));
            for (Object entity : List.of(first, second, third, owner, keeper, card, payment, store,
                    new LazyBasicPayment(2, "other note", 5, null, null))) {
                em.persist(entity);
            }
        });
    }

    @Test
    public void valuesAfterFetchedEntity() {
        try (EntityManager em = emf.createEntityManager()) {
            Object[] row = em.createQuery("SELECT p, p.note, p.amount FROM LazyBasicPayment p JOIN FETCH p.owner",
                    Object[].class).getSingleResult();
            assertValues(row);
            assertOwner(((LazyBasicPayment) row[0]).getOwner());
        }
    }

    @Test
    public void valuesAfterOuterJoinedEntity() {
        try (EntityManager em = emf.createEntityManager()) {
            List<Object[]> rows = em.createQuery(
                    "SELECT p, p.note, p.amount FROM LazyBasicPayment p LEFT JOIN FETCH p.owner ORDER BY p.id",
                    Object[].class).getResultList();
            assertEquals(2, rows.size());
            assertValues(rows.get(0));
            assertOwner(((LazyBasicPayment) rows.get(0)[0]).getOwner());
            assertArrayEquals(new Object[] {"other note", 5}, Arrays.copyOfRange(rows.get(1), 1, 3));
            assertNull(((LazyBasicPayment) rows.get(1)[0]).getOwner());
        }
    }

    @Test
    public void entityAfterFetchedEntity() {
        try (EntityManager em = emf.createEntityManager()) {
            Object[] row = em.createQuery("SELECT p, q, p.note FROM LazyBasicPayment p JOIN FETCH p.owner,"
                    + " LazyBasicPayment q WHERE q.id = 2", Object[].class).getSingleResult();
            assertEquals(2, emf.getPersistenceUnitUtil().getIdentifier(row[1]));
            assertEquals("payment note", row[2]);
            assertOwner(((LazyBasicPayment) row[0]).getOwner());
        }
    }

    @Test
    public void valuesAfterFetchedSubclass() {
        try (EntityManager em = emf.createEntityManager()) {
            Object[] row = em.createQuery("SELECT p, p.note, p.amount FROM LazyBasicPayment p JOIN FETCH p.method",
                    Object[].class).getSingleResult();
            assertValues(row);
            assertEquals("brand", ((Card) ((LazyBasicPayment) row[0]).getMethod()).getBrand());
        }
    }

    @Test
    public void valuesAfterNestedFetchJoins() {
        try (EntityManager em = emf.createEntityManager()) {
            CriteriaBuilder builder = em.getCriteriaBuilder();
            CriteriaQuery<Tuple> query = builder.createTupleQuery();
            Root<LazyBasicPayment> payment = query.from(LazyBasicPayment.class);
            payment.fetch("owner").fetch("label");
            query.multiselect(payment, payment.get("note"), payment.get("amount"));
            Object[] row = em.createQuery(query).getSingleResult().toArray();
            assertValues(row);
            Owner owner = ((LazyBasicPayment) row[0]).getOwner();
            assertTrue(emf.getPersistenceUnitUtil().isLoaded(owner, "label"));
            assertEquals("first", owner.getLabel().getName());
            assertOwner(owner);
        }
    }

    @Test
    public void orderColumn() {
        try (EntityManager em = emf.createEntityManager()) {
            LazyBasicPayment payment = em.createQuery("SELECT p FROM LazyBasicPayment p JOIN FETCH p.labels",
                    LazyBasicPayment.class).getResultList().get(0);
            assertEquals(List.of("third", "first", "second"), names(payment));
        }
        try (EntityManager em = emf.createEntityManager()) {
            Object[] row = em.createQuery("SELECT p, p.note, p.amount FROM LazyBasicPayment p JOIN FETCH p.labels"
                    + " JOIN FETCH p.owner", Object[].class).getResultList().get(0);
            assertValues(row);
            assertEquals(List.of("third", "first", "second"), names((LazyBasicPayment) row[0]));
            assertOwner(((LazyBasicPayment) row[0]).getOwner());
        }
    }

    @Test
    public void mapKeyColumn() {
        try (EntityManager em = emf.createEntityManager()) {
            LazyBasicPayment payment = em.createQuery("SELECT p FROM LazyBasicPayment p JOIN FETCH p.keyedLabels",
                    LazyBasicPayment.class).getResultList().get(0);
            assertEquals(Map.of("a", "second", "b", "third"), keyedNames(payment));
        }
        try (EntityManager em = emf.createEntityManager()) {
            Object[] row = em.createQuery("SELECT p, p.note, p.amount FROM LazyBasicPayment p JOIN FETCH p.keyedLabels"
                    + " JOIN FETCH p.owner", Object[].class).getResultList().get(0);
            assertValues(row);
            assertEquals(Map.of("a", "second", "b", "third"), keyedNames((LazyBasicPayment) row[0]));
            assertOwner(((LazyBasicPayment) row[0]).getOwner());
        }
    }

    @Test
    public void valuesAfterMappedJoin() {
        try (EntityManager em = emf.createEntityManager()) {
            Object[] row = em.createQuery("SELECT s, s.note, s.amount FROM LazyBasicStore s JOIN FETCH s.owner",
                    Object[].class).getSingleResult();
            assertArrayEquals(new Object[] {"store note", 11}, Arrays.copyOfRange(row, 1, 3));
            assertOwner(((Store) row[0]).getOwner());
            assertEquals("keeper name", ((Store) row[0]).getKeeper().getName());
        }
    }

    @Test
    public void embeddableMapKey() {
        Map<String, String> expected = Map.of("s1", "first", "s2", "second");
        try (EntityManager em = emf.createEntityManager()) {
            assertEquals(expected, slotNames(em.find(Store.class, 1)));
        }
        try (EntityManager em = emf.createEntityManager()) {
            assertEquals(expected, slotNames(em.createQuery(
                    "SELECT s FROM LazyBasicStore s JOIN FETCH s.labelsBySlot", Store.class).getResultList().get(0)));
        }
        try (EntityManager em = emf.createEntityManager()) {
            Object[] row = em.createQuery("SELECT s, s.note, s.amount FROM LazyBasicStore s"
                    + " JOIN FETCH s.labelsBySlot", Object[].class).getResultList().get(0);
            assertArrayEquals(new Object[] {"store note", 11}, Arrays.copyOfRange(row, 1, 3));
            assertEquals(expected, slotNames((Store) row[0]));
        }
    }

    @Test
    public void entityMapKey() {
        Map<String, String> expected = Map.of("owner name", "second", "keeper name", "third");
        try (EntityManager em = emf.createEntityManager()) {
            assertEquals(expected, ownerNames(em.createQuery(
                    "SELECT s FROM LazyBasicStore s JOIN FETCH s.labelsByOwner", Store.class).getResultList().get(0)));
        }
        try (EntityManager em = emf.createEntityManager()) {
            Object[] row = em.createQuery("SELECT s, s.note, s.amount FROM LazyBasicStore s"
                    + " JOIN FETCH s.labelsByOwner", Object[].class).getResultList().get(0);
            assertArrayEquals(new Object[] {"store note", 11}, Arrays.copyOfRange(row, 1, 3));
            assertEquals(expected, ownerNames((Store) row[0]));
        }
    }

    private static void assertValues(Object[] row) {
        assertArrayEquals(new Object[] {"payment note", 77}, Arrays.copyOfRange(row, 1, 3));
    }

    private void assertOwner(Owner owner) {
        assertFalse(emf.getPersistenceUnitUtil().isLoaded(owner, "memo"));
        assertEquals("owner name", owner.getName());
        assertEquals("owner memo", owner.getMemo());
    }

    private static List<String> names(LazyBasicPayment payment) {
        return payment.getLabels().stream().map(Label::getName).collect(Collectors.toList());
    }

    private static Map<String, String> keyedNames(LazyBasicPayment payment) {
        return payment.getKeyedLabels().entrySet().stream()
                .collect(Collectors.toMap(Map.Entry::getKey, entry -> entry.getValue().getName()));
    }

    private static Map<String, String> slotNames(Store store) {
        return store.getLabelsBySlot().entrySet().stream()
                .collect(Collectors.toMap(entry -> entry.getKey().toString(), entry -> entry.getValue().getName()));
    }

    private static Map<String, String> ownerNames(Store store) {
        return store.getLabelsByOwner().entrySet().stream()
                .collect(Collectors.toMap(entry -> entry.getKey().getName(), entry -> entry.getValue().getName()));
    }
}
