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

import java.util.ArrayList;
import java.util.List;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;

@Entity
@Table(name = "HIERARCHY_NODE")
public class HierarchyNode {

    @Id
    private long id;

    private String name;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "PARENT_ID")
    private HierarchyNode parent;

    /** The top node of the hierarchy, null for the top node itself. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "TOP_ID")
    private HierarchyNode top;

    @OneToMany(mappedBy = "node", cascade = CascadeType.PERSIST)
    private List<HierarchyItem> items = new ArrayList<>();

    @OneToMany(mappedBy = "parent")
    private List<HierarchyNode> children = new ArrayList<>();

    public HierarchyNode() {
    }

    public HierarchyNode(long id, String name, HierarchyNode parent) {
        this.id = id;
        this.name = name;
        this.parent = parent;
        this.top = parent == null || parent.top == null ? parent : parent.top;
        this.items.add(new HierarchyItem(id * 10, this));
        this.items.add(new HierarchyItem(id * 10 + 1, this));
    }

    public long getId() {
        return id;
    }

    public HierarchyNode getTop() {
        return top;
    }

    public List<HierarchyNode> getChildren() {
        return children;
    }

    public List<HierarchyItem> getItems() {
        return items;
    }
}
