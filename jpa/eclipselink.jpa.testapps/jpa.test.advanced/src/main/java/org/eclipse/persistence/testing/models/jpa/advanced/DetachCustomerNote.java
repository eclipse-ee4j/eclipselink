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

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

/**
 * Element of the lazy orphanRemoval collection of {@link DetachCustomer} (#3038).
 */
@Entity
@Table(name = "DETACH_CUSTOMER_NOTE")
public class DetachCustomerNote {

    @Id
    @Column(name = "ID")
    private Long id;

    @Column(name = "NOTE_TEXT")
    private String text;

    @ManyToOne(fetch = FetchType.EAGER)
    @JoinColumn(name = "CUSTOMER_ID")
    private DetachCustomer customer;

    public DetachCustomerNote() {
    }

    public DetachCustomerNote(Long id, String text, DetachCustomer customer) {
        this.id = id;
        this.text = text;
        this.customer = customer;
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getText() {
        return text;
    }

    public void setText(String text) {
        this.text = text;
    }

    public DetachCustomer getCustomer() {
        return customer;
    }

    public void setCustomer(DetachCustomer customer) {
        this.customer = customer;
    }
}
