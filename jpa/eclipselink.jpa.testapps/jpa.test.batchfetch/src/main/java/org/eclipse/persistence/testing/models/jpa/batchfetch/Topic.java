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

import jakarta.persistence.Access;
import jakarta.persistence.AccessType;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** An entity whose attributes are read by its methods, which load it if it is only a reference. */
@Entity
@Access(AccessType.PROPERTY)
@Table(name = "BATCH_IN_CACHE_TOPIC")
public class Topic implements Serializable {
    private static final long serialVersionUID = 1L;

    private long id;
    private String name;
    private List<Long> visitList = new ArrayList<>();
    private Set<Long> visitSet = new HashSet<>();
    private Set<Ticket> tickets = new HashSet<>();
    private Topic mainTopic;

    public Topic() {
    }

    public Topic(long id, String name, Ticket ticket) {
        this.id = id;
        this.name = name;
        this.visitList.add(id);
        this.visitSet.add(id);
        this.tickets.add(ticket);
    }

    @Id
    @Column(name = "ID")
    public long getId() {
        return id;
    }

    public void setId(long id) {
        this.id = id;
    }

    @Column(name = "NAME", unique = true)
    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    @ElementCollection
    @CollectionTable(name = "BATCH_IN_CACHE_TOPIC_LIST", joinColumns = @JoinColumn(name = "TOPIC_ID"))
    @Column(name = "VISIT_ID")
    public List<Long> getVisitList() {
        return visitList;
    }

    public void setVisitList(List<Long> visitList) {
        this.visitList = visitList;
    }

    @ElementCollection
    @CollectionTable(name = "BATCH_IN_CACHE_TOPIC_SET", joinColumns = @JoinColumn(name = "TOPIC_ID"))
    @Column(name = "VISIT_ID")
    public Set<Long> getVisitSet() {
        return visitSet;
    }

    public void setVisitSet(Set<Long> visitSet) {
        this.visitSet = visitSet;
    }

    @OneToMany
    @JoinColumn(name = "TOPIC_ID")
    public Set<Ticket> getTickets() {
        return tickets;
    }

    public void setTickets(Set<Ticket> tickets) {
        this.tickets = tickets;
    }

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "MAIN_TOPIC_NAME", referencedColumnName = "NAME")
    public Topic getMainTopic() {
        return mainTopic;
    }

    public void setMainTopic(Topic mainTopic) {
        this.mainTopic = mainTopic;
    }
}
