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
package org.eclipse.persistence.testing.jaxb.xmladapter.map.packagelevel;

import jakarta.xml.bind.annotation.adapters.XmlAdapter;

public class RoomAdapter extends XmlAdapter<RoomType, Room> {

    @Override
    public Room unmarshal(RoomType type) {
        return type == null ? null : new Room(type.number);
    }

    @Override
    public RoomType marshal(Room room) {
        if (room == null) {
            return null;
        }
        RoomType type = new RoomType();
        type.number = room.number();
        return type;
    }
}
