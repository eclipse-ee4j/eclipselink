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
package org.eclipse.persistence.testing.jaxb.xmladapter.map.packagelevel.annotated;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import jakarta.xml.bind.annotation.XmlRootElement;
import jakarta.xml.bind.annotation.XmlType;

import org.eclipse.persistence.testing.jaxb.xmladapter.map.classlevel.Sku;
import org.eclipse.persistence.testing.jaxb.xmladapter.map.packagelevel.Room;

@XmlRootElement(name = "plan")
@XmlType(propOrder = {"starts", "rooms", "breaks", "items"})
public class Plan {

    public Map<Room, Instant> starts = new HashMap<>();

    public Map<Instant, Room> rooms = new HashMap<>();

    public Map<String, List<Instant>> breaks = new HashMap<>();

    public Map<String, Sku> items = new HashMap<>();

    @Override
    public boolean equals(Object obj) {
        return obj instanceof Plan other
                && starts.equals(other.starts)
                && rooms.equals(other.rooms)
                && breaks.equals(other.breaks)
                && items.equals(other.items);
    }

    @Override
    public int hashCode() {
        return Objects.hash(starts, rooms, breaks, items);
    }
}
