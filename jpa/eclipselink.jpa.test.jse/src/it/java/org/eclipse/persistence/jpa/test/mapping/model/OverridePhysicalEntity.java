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

// Contributors:
//     12/19/2026: Doug Clarke
//       - #3184: an attribute override of an element collection does not apply to the columns of its collection table
//         (with Claude Code (Anthropic) AI assistance)
package org.eclipse.persistence.jpa.test.mapping.model;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import jakarta.persistence.AttributeOverride;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.MapKeyColumn;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.Table;

/** Columns of the collection tables have the delimited name of the column that the embeddable maps. */
@Entity
@Table(name = "OVERRIDE_PHYSICAL")
public class OverridePhysicalEntity {

    @Id
    private int id;

    @ElementCollection
    @CollectionTable(name = "CT_OVERRIDE_JOIN", joinColumns = @JoinColumn(name = "\"partValue\""))
    @AttributeOverride(name = "value", column = @Column(name = "ITEM_VALUE"))
    private List<OverridePhysicalEmbeddable> joined = new ArrayList<>();

    @ElementCollection
    @CollectionTable(name = "CT_OVERRIDE_ORDER", joinColumns = @JoinColumn(name = "OWNER_ID"))
    @OrderColumn(name = "\"partValue\"")
    @AttributeOverride(name = "value", column = @Column(name = "ITEM_VALUE"))
    private List<OverridePhysicalEmbeddable> ordered = new ArrayList<>();

    @ElementCollection
    @CollectionTable(name = "CT_OVERRIDE_KEY", joinColumns = @JoinColumn(name = "OWNER_ID"))
    @MapKeyColumn(name = "\"partValue\"")
    @AttributeOverride(name = "value", column = @Column(name = "ITEM_VALUE"))
    private Map<Integer, OverridePhysicalEmbeddable> keyed = new HashMap<>();

    public OverridePhysicalEntity() { }

    public OverridePhysicalEntity(int id) {
        this.id = id;
    }

    public List<OverridePhysicalEmbeddable> getJoined() {
        return joined;
    }

    public List<OverridePhysicalEmbeddable> getOrdered() {
        return ordered;
    }

    public Map<Integer, OverridePhysicalEmbeddable> getKeyed() {
        return keyed;
    }
}
