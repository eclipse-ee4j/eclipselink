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
package org.eclipse.persistence.testing.jaxb.externalizedmetadata.xmladapter.builtin;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Currency;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import jakarta.xml.bind.annotation.XmlAttribute;
import jakarta.xml.bind.annotation.XmlElement;
import jakarta.xml.bind.annotation.XmlElements;
import jakarta.xml.bind.annotation.XmlRootElement;

@XmlRootElement(name = "payment")
public class Payment {

    @XmlAttribute
    public Instant booked;

    public Instant created;

    public List<Instant> changes = new ArrayList<>();

    public Currency currency;

    // the attribute is redefined in the bindings file
    public Instant due;

    @XmlElements({
            @XmlElement(name = "settled", type = Instant.class),
            @XmlElement(name = "reason", type = String.class)
    })
    public Object result;

    @XmlElements({
            @XmlElement(name = "event-time", type = Instant.class),
            @XmlElement(name = "event-name", type = String.class)
    })
    public List<Object> events = new ArrayList<>();

    public Map<Currency, Instant> updates = new HashMap<>();

    public Map<String, List<Instant>> reminders = new HashMap<>();

    @Override
    public boolean equals(Object obj) {
        return obj instanceof Payment other
                && Objects.equals(booked, other.booked)
                && Objects.equals(created, other.created)
                && Objects.equals(changes, other.changes)
                && Objects.equals(currency, other.currency)
                && Objects.equals(due, other.due)
                && Objects.equals(result, other.result)
                && Objects.equals(events, other.events)
                && Objects.equals(updates, other.updates)
                && Objects.equals(reminders, other.reminders);
    }

    @Override
    public int hashCode() {
        return Objects.hash(booked, created, changes, currency, due, result, events, updates, reminders);
    }
}
