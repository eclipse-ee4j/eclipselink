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

import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import org.eclipse.persistence.annotations.BatchFetch;
import org.eclipse.persistence.annotations.BatchFetchType;

/** Has lazy relationships whose batch queries repeat the criteria of the query, and so use its parameters. */
@Entity
@Table(name = "BATCH_IN_CACHE_VISIT")
public class Visit {
    @Id
    private long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "PARENT_ID")
    @BatchFetch(BatchFetchType.JOIN)
    private Parent parent;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "HOST_ID")
    @BatchFetch(BatchFetchType.EXISTS)
    private Parent host;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "PLACE_COUNTRY", referencedColumnName = "COUNTRY")
    @JoinColumn(name = "PLACE_NUM", referencedColumnName = "NUM")
    private Place place;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "TICKET_ID")
    private Ticket ticket;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "TICKET_CODE", referencedColumnName = "CODE")
    private Ticket ticketByCode;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "TOPIC_ID")
    private Topic topic;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "TOKEN_CODE", referencedColumnName = "CODE")
    private Token token;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "DESK_BADGE_OWNER_ID", referencedColumnName = "BADGE_OWNER_ID")
    private Desk desk;

    public Visit() {
    }

    public Visit(long id, Parent parent, Place place, Ticket ticket, Topic topic, Token token, Desk desk) {
        this.id = id;
        this.parent = parent;
        this.host = parent;
        this.place = place;
        this.ticket = ticket;
        this.ticketByCode = ticket;
        this.topic = topic;
        this.token = token;
        this.desk = desk;
    }

    public long getId() {
        return id;
    }

    public Parent getParent() {
        return parent;
    }

    public Parent getHost() {
        return host;
    }

    public Place getPlace() {
        return place;
    }

    public Ticket getTicket() {
        return ticket;
    }

    public Ticket getTicketByCode() {
        return ticketByCode;
    }

    public Topic getTopic() {
        return topic;
    }

    public Token getToken() {
        return token;
    }

    public Desk getDesk() {
        return desk;
    }
}
