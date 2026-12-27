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
//     12/14/2026: Doug Clarke
//       - #3162, #3147: Read a to-many fetch join apart from a hierarchical or paginated query (developed with AI assistance)
package org.eclipse.persistence.jpa.test.query.model;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import jakarta.persistence.CascadeType;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.Table;

import org.eclipse.persistence.annotations.JoinFetch;
import org.eclipse.persistence.annotations.JoinFetchType;

/** Declares an outer and an inner fetch join of a collection, so a query joins both without asking for them. */
@Entity
@Table(name = "JOIN_FETCH_PARENT")
public class JoinFetchParent {

    @Id
    private long id;

    private String name;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "PARENT_ID")
    private JoinFetchParent parent;

    @OneToMany(cascade = CascadeType.ALL)
    @JoinColumn(name = "FETCH_PARENT_ID")
    @OrderColumn(name = "POSITION_INDEX")
    @JoinFetch(JoinFetchType.OUTER)
    private List<JoinFetchChild> children = new ArrayList<>();

    @ElementCollection
    @CollectionTable(name = "JOIN_FETCH_TAG", joinColumns = @JoinColumn(name = "FETCH_PARENT_ID"))
    @Column(name = "TAG")
    @JoinFetch(JoinFetchType.INNER)
    private Set<String> tags = new HashSet<>();

    public JoinFetchParent() {
    }

    public JoinFetchParent(long id, String name, JoinFetchParent parent) {
        this.id = id;
        this.name = name;
        this.parent = parent;
    }

    public long getId() {
        return id;
    }

    public List<JoinFetchChild> getChildren() {
        return children;
    }

    public Set<String> getTags() {
        return tags;
    }
}
