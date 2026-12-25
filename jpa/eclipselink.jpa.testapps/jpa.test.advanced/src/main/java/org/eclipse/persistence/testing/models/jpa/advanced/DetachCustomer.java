/*
 * Copyright (c) 2026 Oracle and/or its affiliates. All rights reserved.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License v. 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0,
 * or the Eclipse Distribution License v. 1.0 which is available at
 * http://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: EPL-2.0 OR BSD-3-Clause
 */

// Contributors:
//     12/02/2026: Doug Clarke
//       - #3038: model for detach() followed by merge() with orphanRemoval
//         (with Claude Code (Anthropic) AI assistance)
package org.eclipse.persistence.testing.models.jpa.advanced;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;

import java.util.ArrayList;
import java.util.List;

/**
 * Parent with an eager and a lazy orphanRemoval collection whose elements
 * have an eager reference back to the parent (#3038).
 */
@Entity
@Table(name = "DETACH_CUSTOMER")
public class DetachCustomer {

    @Id
    @Column(name = "ID")
    private Long id;

    @Column(name = "NAME")
    private String name;

    @OneToMany(mappedBy = "customer", cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.EAGER)
    private List<DetachOrder> orders = new ArrayList<>();

    @OneToMany(mappedBy = "customer", cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.LAZY)
    private List<DetachCustomerNote> notes = new ArrayList<>();

    public DetachCustomer() {
    }

    public DetachCustomer(Long id, String name) {
        this.id = id;
        this.name = name;
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public List<DetachOrder> getOrders() {
        return orders;
    }

    public void setOrders(List<DetachOrder> orders) {
        this.orders = orders;
    }

    public List<DetachCustomerNote> getNotes() {
        return notes;
    }

    public void setNotes(List<DetachCustomerNote> notes) {
        this.notes = notes;
    }
}
