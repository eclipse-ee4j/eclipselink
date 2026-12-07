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

package org.eclipse.persistence.jpa.test.record;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;

import org.eclipse.persistence.config.PersistenceUnitProperties;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.jpa.test.framework.Property;
import org.eclipse.persistence.jpa.test.record.model.RecordCustomer;
import org.eclipse.persistence.jpa.test.record.model.RecordCustomerOrder;
import org.eclipse.persistence.jpa.test.record.model.RecordOrderHistory;
import org.eclipse.persistence.jpa.test.record.model.RecordOrderItem;
import org.eclipse.persistence.jpa.test.record.model.RecordProduct;
import org.eclipse.persistence.jpa.test.record.model.RecordTemporalItem;
import org.eclipse.persistence.jpa.test.record.model.RecordTemporalOwner;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.math.BigDecimal;
import java.util.Date;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;

/**
 * Record {@code @ElementCollection} values, and the sandbox CustomerIT shape:
 * a record {@code @Embeddable} {@code @OneToMany} started as {@link java.util.Collections#emptyList()}.
 * Also covers mutable {@code Date} components with {@code eclipselink.temporal.mutable=true}.
 */
@RunWith(EmfRunner.class)
public class TestRecordElementCollection {

    @Emf(createTables = DDLGen.DROP_CREATE, classes = {
            RecordCustomer.class, RecordProduct.class, RecordCustomerOrder.class,
            RecordOrderItem.class, RecordOrderHistory.class,
            RecordTemporalOwner.class, RecordTemporalItem.class },
            properties = @Property(name = PersistenceUnitProperties.TEMPORAL_MUTABLE, value = "true"))
    private EntityManagerFactory emf;

    /**
     * Mirrors the sandbox CustomerIT flow: products and customer with
     * {@link RecordOrderHistory#EMPTY}, then persist an order, {@code orders().add(order)},
     * and reload from the shared cache after clear.
     */
    @Test
    public void testCustomerAndOrderCrud() {
        EntityManager em = emf.createEntityManager();
        try {
            em.getTransaction().begin();
            RecordProduct laptop = new RecordProduct("Laptop", new BigDecimal("1200.00"));
            RecordProduct mouse = new RecordProduct("Mouse", new BigDecimal("25.00"));
            em.persist(laptop);
            em.persist(mouse);
            em.getTransaction().commit();
            assertNotNull(laptop.getId());
            assertNotNull(mouse.getId());

            em.getTransaction().begin();
            RecordCustomer customer = new RecordCustomer("John Doe", "john.doe@example.com");
            em.persist(customer);
            em.getTransaction().commit();
            assertNotNull(customer.getId());

            em.getTransaction().begin();
            RecordCustomer savedCustomer = em.find(RecordCustomer.class, customer.getId());
            assertNotNull(savedCustomer);
            assertEquals("John Doe", savedCustomer.getName());
            assertEquals("john.doe@example.com", savedCustomer.getEmail());

            RecordCustomerOrder order = new RecordCustomerOrder(savedCustomer);
            order.addItem(em.find(RecordProduct.class, laptop.getId()), 1);
            order.addItem(em.find(RecordProduct.class, mouse.getId()), 2);
            em.persist(order);
            savedCustomer.getOrderHistory().orders().add(order);
            em.getTransaction().commit();
            assertNotNull(order.getId());
            em.clear();

            em.getTransaction().begin();
            RecordCustomerOrder savedOrder = em.find(RecordCustomerOrder.class, order.getId());
            assertNotNull(savedOrder);
            assertEquals(0, new BigDecimal("1250.00").compareTo(savedOrder.getAmount()));
            assertEquals(2, savedOrder.getOrderItems().size());

            RecordOrderItem first = savedOrder.getOrderItems().get(0);
            RecordOrderItem second = savedOrder.getOrderItems().get(1);
            assertEquals(laptop.getId(), first.product().getId());
            assertEquals(1, first.quantity());
            assertEquals(mouse.getId(), second.product().getId());
            assertEquals(2, second.quantity());

            RecordCustomer verified = em.find(RecordCustomer.class, customer.getId());
            assertNotNull(verified.getOrderHistory());
            assertNotNull(verified.getOrderHistory().orders());
            assertFalse(verified.getOrderHistory().orders().isEmpty());
            assertEquals(1, verified.getOrderHistory().orders().size());

            RecordCustomerOrder customerOrder = verified.getOrderHistory().orders().get(0);
            assertNotNull(customerOrder);
            assertEquals(savedOrder.getId(), customerOrder.getId());
            assertEquals(0, savedOrder.getAmount().compareTo(customerOrder.getAmount()));
            assertEquals(2, customerOrder.getOrderItems().size());
            assertEquals(laptop.getId(), customerOrder.getOrderItems().get(0).product().getId());
            assertEquals(1, customerOrder.getOrderItems().get(0).quantity());
            assertEquals(mouse.getId(), customerOrder.getOrderItems().get(1).product().getId());
            assertEquals(2, customerOrder.getOrderItems().get(1).quantity());
            em.getTransaction().commit();
        } finally {
            close(em);
        }
    }

    @Test
    public void testMutableDateIsNotSharedAcrossPersistenceContexts() {
        long original = persistItem(1L);
        EntityManager first = emf.createEntityManager();
        EntityManager second = emf.createEntityManager();
        try {
            first.getTransaction().begin();
            second.getTransaction().begin();
            Date firstDate = first.find(RecordTemporalOwner.class, 1L).getItems().get(0).occurred();
            Date secondDate = second.find(RecordTemporalOwner.class, 1L).getItems().get(0).occurred();
            assertNotSame(firstDate, secondDate);
            firstDate.setTime(original + 3_600_000L);
            assertEquals(original, secondDate.getTime());
        } finally {
            close(first);
            close(second);
        }
    }

    @Test
    public void testRolledBackMutableDateIsNotCached() {
        long original = persistItem(2L);
        EntityManager writer = emf.createEntityManager();
        try {
            writer.getTransaction().begin();
            writer.find(RecordTemporalOwner.class, 2L).getItems().get(0).occurred().setTime(original + 3_600_000L);
            writer.getTransaction().rollback();
        } finally {
            close(writer);
        }

        EntityManager reader = emf.createEntityManager();
        try {
            assertEquals(original, reader.find(RecordTemporalOwner.class, 2L).getItems().get(0).occurred().getTime());
        } finally {
            reader.close();
        }
    }

    @Test
    public void testCommittedMutableDateIsStored() {
        long original = persistItem(3L);
        EntityManager writer = emf.createEntityManager();
        try {
            writer.getTransaction().begin();
            writer.find(RecordTemporalOwner.class, 3L).getItems().get(0).occurred().setTime(original + 7_200_000L);
            writer.getTransaction().commit();
            writer.clear();
            emf.getCache().evictAll();
            assertEquals(original + 7_200_000L,
                    writer.find(RecordTemporalOwner.class, 3L).getItems().get(0).occurred().getTime());
        } finally {
            close(writer);
        }
    }

    private long persistItem(long id) {
        long original = (System.currentTimeMillis() / 1000L) * 1000L;
        EntityManager setup = emf.createEntityManager();
        try {
            setup.getTransaction().begin();
            setup.persist(new RecordTemporalOwner(id, List.of(new RecordTemporalItem("item", new Date(original)))));
            setup.getTransaction().commit();
            return original;
        } finally {
            close(setup);
        }
    }

    private static void close(EntityManager em) {
        if (em.getTransaction().isActive()) {
            em.getTransaction().rollback();
        }
        em.close();
    }
}
