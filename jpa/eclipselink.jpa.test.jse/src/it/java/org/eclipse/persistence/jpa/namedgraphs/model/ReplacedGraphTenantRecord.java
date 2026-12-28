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

import org.eclipse.persistence.annotations.Multitenant;
import org.eclipse.persistence.annotations.MultitenantType;

@Entity
@Multitenant(MultitenantType.TABLE_PER_TENANT)
@Table(name = "JPA_RNG_TENANT")
@NamedEntityGraph(name = "Rng.tenant.graph", attributeNodes = @NamedAttributeNode("tags"))
@NamedQuery(name = "Rng.tenant.member", query = "select r from ReplacedGraphTenantRecord r", entityGraph = "Rng.tenant.graph")
@NamedQuery(name = "Rng.tenant.load", query = "select r from ReplacedGraphTenantRecord r",
        hints = @QueryHint(name = "jakarta.persistence.loadgraph", value = "Rng.tenant.graph"))
@NamedQuery(name = "Rng.tenant.fetch", query = "select r from ReplacedGraphTenantRecord r",
        hints = @QueryHint(name = "jakarta.persistence.fetchgraph", value = "Rng.tenant.graph"))
@NamedQuery(name = "Rng.tenant.cached.load", query = "select r from ReplacedGraphTenantRecord r",
        hints = {@QueryHint(name = "jakarta.persistence.loadgraph", value = "Rng.tenant.graph"),
                @QueryHint(name = "eclipselink.query-results-cache", value = "true"),
                @QueryHint(name = "eclipselink.read-only", value = "true")})
@NamedQuery(name = "Rng.tenant.cached.fetch", query = "select r from ReplacedGraphTenantRecord r where r.id = :id",
        hints = {@QueryHint(name = "jakarta.persistence.fetchgraph", value = "Rng.tenant.graph"),
                @QueryHint(name = "eclipselink.query-results-cache", value = "true"),
                @QueryHint(name = "eclipselink.read-only", value = "true")})
@NamedQuery(name = "Rng.tenant.plain", query = "select r from ReplacedGraphTenantRecord r")
public class ReplacedGraphTenantRecord {
    @Id
    private int id;
    @ElementCollection
    @CollectionTable(name = "JPA_RNG_TENANT_TAG")
    private List<String> tags = new ArrayList<>();
    @ElementCollection
    @CollectionTable(name = "JPA_RNG_TENANT_NOTE")
    private List<String> notes = new ArrayList<>();

    public ReplacedGraphTenantRecord() {
    }

    public ReplacedGraphTenantRecord(int id, String tag, String note) {
        this.id = id;
        tags.add(tag);
        notes.add(note);
    }
}
