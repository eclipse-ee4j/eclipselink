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

package org.eclipse.persistence.jpa.test.record.model;

import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

@Entity
@Table(name = "record_customer_orders")
public class RecordCustomerOrder {

    @Id
    @GeneratedValue(strategy = GenerationType.AUTO)
    private Long id;

    private BigDecimal amount;

    @ManyToOne
    private RecordCustomer customer;

    @ElementCollection
    private List<RecordOrderItem> orderItems = new ArrayList<>();

    protected RecordCustomerOrder() {
    }

    public RecordCustomerOrder(RecordCustomer customer) {
        this.customer = customer;
    }

    public void addItem(RecordProduct product, int quantity) {
        orderItems.add(new RecordOrderItem(product, quantity));
    }

    @PrePersist
    @PreUpdate
    public void calculateAmount() {
        this.amount = orderItems.stream()
                .map(item -> item.product().getPrice().multiply(new BigDecimal(item.quantity())))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    public Long getId() {
        return id;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public RecordCustomer getCustomer() {
        return customer;
    }

    public List<RecordOrderItem> getOrderItems() {
        return orderItems;
    }
}
