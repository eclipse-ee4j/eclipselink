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

import jakarta.persistence.AttributeOverride;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;

import java.util.ArrayList;
import java.util.List;

@Entity
public class RecordNestedTemporalOverrideOwner {

    @Id
    private Long id;

    @ElementCollection
    @CollectionTable(name = "RNTO_OVERRIDE_ITEMS", joinColumns = @JoinColumn(name = "OWNER_ID"))
    @AttributeOverride(name = "inner.occurred", column = @Column(name = "ACTUAL_TS"))
    private List<RecordNestedTemporalOuter> items = new ArrayList<>();

    protected RecordNestedTemporalOverrideOwner() {
    }

    public RecordNestedTemporalOverrideOwner(Long id, List<RecordNestedTemporalOuter> items) {
        this.id = id;
        this.items = items;
    }

    public Long getId() {
        return id;
    }

    public List<RecordNestedTemporalOuter> getItems() {
        return items;
    }
}
