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

import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.jpa.test.record.model.customer.Customer;
import org.eclipse.persistence.jpa.test.record.model.customer.Order;
import org.eclipse.persistence.jpa.test.record.model.customer.OrderHistory;
import org.eclipse.persistence.jpa.test.record.model.customer.OrderItem;
import org.eclipse.persistence.jpa.test.record.model.customer.Product;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.math.BigDecimal;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;

/**
 * Customer / order model from the Jakarta EE sandbox persistence module ({@code CustomerIT}).
 * <p>
 * {@code OrderItem} is a record {@code @Embeddable} stored in an {@code @ElementCollection}
 * and holding a {@code @ManyToOne}. {@code OrderHistory} is a record {@code @Embeddable}
 * holding the inverse {@code @OneToMany}, initialized with {@link java.util.Collections#emptyList()}.
 * Like Hibernate, EclipseLink must replace that immutable list with a managed mutable
 * collection so {@code orders().add(order)} succeeds on the managed customer.
 */
@RunWith(EmfRunner.class)
public class TestCustomerRecordEmbeddable {

    @Emf(createTables = DDLGen.DROP_CREATE, classes = {
            Customer.class, Product.class, Order.class, OrderItem.class, OrderHistory.class })
    private EntityManagerFactory emf;

    @Test
    public void testPersistOrderWithRecordElementCollection() {
        EntityManager em = emf.createEntityManager();
        try {
            em.getTransaction().begin();
            Product laptop = new Product("Laptop", new BigDecimal("1200.00"));
            Product mouse = new Product("Mouse", new BigDecimal("25.00"));
            Customer customer = new Customer("John Doe", "john.doe@example.com");
            em.persist(laptop);
            em.persist(mouse);
            em.persist(customer);
            em.getTransaction().commit();

            em.getTransaction().begin();
            Customer savedCustomer = em.find(Customer.class, customer.getId());
            assertNotNull(savedCustomer);
            Order order = new Order(savedCustomer);
            order.addItem(em.find(Product.class, laptop.getId()), 1);
            order.addItem(em.find(Product.class, mouse.getId()), 2);
            em.persist(order);
            // Same call site as the sandbox CustomerIT: add into the record's OneToMany list.
            savedCustomer.getOrderHistory().orders().add(order);
            em.getTransaction().commit();
            em.clear();

            Order savedOrder = em.find(Order.class, order.getId());
            assertNotNull(savedOrder);
            assertEquals(0, new BigDecimal("1250.00").compareTo(savedOrder.getAmount()));
            assertEquals(2, savedOrder.getOrderItems().size());

            OrderItem first = savedOrder.getOrderItems().get(0);
            OrderItem second = savedOrder.getOrderItems().get(1);
            assertEquals(laptop.getId(), first.product().getId());
            assertEquals(1, first.quantity());
            assertEquals(mouse.getId(), second.product().getId());
            assertEquals(2, second.quantity());

            Customer verified = em.find(Customer.class, customer.getId());
            assertNotNull(verified.getOrderHistory());
            assertNotNull(verified.getOrderHistory().orders());
            assertFalse(verified.getOrderHistory().orders().isEmpty());
            assertEquals(1, verified.getOrderHistory().orders().size());
            assertEquals(savedOrder.getId(), verified.getOrderHistory().orders().get(0).getId());
            assertEquals(2, verified.getOrderHistory().orders().get(0).getOrderItems().size());
        } finally {
            if (em.getTransaction().isActive()) {
                em.getTransaction().rollback();
            }
            em.close();
        }
    }
}
