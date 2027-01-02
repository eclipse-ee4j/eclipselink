/*
 * Copyright (c) 2026, 2027 Contributors to the Eclipse Foundation. All rights reserved.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License v. 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0,
 * or the Eclipse Distribution License v. 1.0 which is available at
 * http://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: EPL-2.0 OR BSD-3-Clause
 */
package org.eclipse.persistence.testing.models.jpa.batchfetch;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;

/** An entity with an id derived from a lazy relationship, and a unique column that {@link Visit} references. */
@Entity
@Table(name = "BATCH_IN_CACHE_TICKET")
public class Ticket {
    @Id
    @OneToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "PARENT_ID")
    private Parent parent;

    @Column(name = "CODE", unique = true)
    private String code;

    public Ticket() {
    }

    public Ticket(Parent parent, String code) {
        this.parent = parent;
        this.code = code;
    }

    public Parent getParent() {
        return parent;
    }

    public String getCode() {
        return code;
    }

    // Both need the parent, which has the id.
    @Override
    public boolean equals(Object other) {
        return this == other || other instanceof Ticket ticket && getParent().getId() == ticket.getParent().getId();
    }

    @Override
    public int hashCode() {
        return Long.hashCode(getParent().getId());
    }
}
