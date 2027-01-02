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
package org.eclipse.persistence.testing.jaxb.xmladapter.inheritance.override;

import java.util.Set;

import jakarta.xml.bind.annotation.XmlElement;
import jakarta.xml.bind.annotation.XmlRootElement;
import jakarta.xml.bind.annotation.XmlType;
import jakarta.xml.bind.annotation.adapters.XmlJavaTypeAdapter;

@XmlRootElement(name = "group")
@XmlType(propOrder = "room")
public class OrderedGroup extends GroupParent {

    private String room;

    @Override
    @XmlElement(name = "teachers")
    @XmlJavaTypeAdapter(TeachersAdapter.class)
    public Set<Teacher> getTeachers() {
        return super.getTeachers();
    }

    public String getRoom() {
        return room;
    }

    public void setRoom(String room) {
        this.room = room;
    }

    @Override
    public boolean equals(Object obj) {
        return super.equals(obj) && java.util.Objects.equals(room, ((OrderedGroup) obj).room);
    }

    @Override
    public int hashCode() {
        return super.hashCode();
    }
}
