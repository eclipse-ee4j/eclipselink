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
//     12/12/2026: Doug Clarke
//       - #3161: Keep hierarchy order and valid SQL when paging a to-many fetch join (developed with AI assistance)
package org.eclipse.persistence.jpa.test.query.model;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

@Entity
@Table(name = "HIERARCHY_ITEM")
public class HierarchyItem {

    @Id
    private long id;

    @ManyToOne
    @JoinColumn(name = "NODE_ID")
    private HierarchyNode node;

    public HierarchyItem() {
    }

    public HierarchyItem(long id, HierarchyNode node) {
        this.id = id;
        this.node = node;
    }

    public long getId() {
        return id;
    }
}
