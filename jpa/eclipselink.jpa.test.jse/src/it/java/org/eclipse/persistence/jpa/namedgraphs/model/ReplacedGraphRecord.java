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
package org.eclipse.persistence.jpa.namedgraphs.model;

import java.util.ArrayList;
import java.util.List;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.NamedAttributeNode;
import jakarta.persistence.NamedEntityGraph;
import jakarta.persistence.NamedQuery;
import jakarta.persistence.QueryHint;
import jakarta.persistence.Table;

@Entity
@Table(name = "JPA_RNG_RECORD")
@NamedEntityGraph(name = "Rng.graph", attributeNodes = @NamedAttributeNode("tags"))
@NamedQuery(name = "Rng.member", query = "select r from ReplacedGraphRecord r", entityGraph = "Rng.graph")
@NamedQuery(name = "Rng.load", query = "select r from ReplacedGraphRecord r",
        hints = @QueryHint(name = "jakarta.persistence.loadgraph", value = "Rng.graph"))
@NamedQuery(name = "Rng.fetch", query = "select r from ReplacedGraphRecord r",
        hints = @QueryHint(name = "jakarta.persistence.fetchgraph", value = "Rng.graph"))
@NamedQuery(name = "Rng.plain", query = "select r from ReplacedGraphRecord r")
public class ReplacedGraphRecord {
    @Id
    private int id;
    private String text = "text";
    @ElementCollection
    @CollectionTable(name = "JPA_RNG_TAG")
    private List<String> tags = new ArrayList<>();
    @ElementCollection
    @CollectionTable(name = "JPA_RNG_NOTE")
    private List<String> notes = new ArrayList<>();

    public ReplacedGraphRecord() {
    }

    public ReplacedGraphRecord(int id, String tag, String note) {
        this.id = id;
        tags.add(tag);
        notes.add(note);
    }
}
