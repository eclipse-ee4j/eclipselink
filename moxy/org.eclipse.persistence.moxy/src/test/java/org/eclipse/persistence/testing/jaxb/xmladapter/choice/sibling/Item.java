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
package org.eclipse.persistence.testing.jaxb.xmladapter.choice.sibling;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import jakarta.xml.bind.annotation.XmlElement;
import jakarta.xml.bind.annotation.XmlElements;
import jakarta.xml.bind.annotation.XmlRootElement;
import jakarta.xml.bind.annotation.XmlType;

@XmlRootElement
@XmlType(propOrder = {"first", "second", "adapterFirst", "adapterLast"})
public class Item {

    @XmlElements({
        @XmlElement(name = "first-code", type = Code.class),
        @XmlElement(name = "first-text", type = String.class)
    })
    public Object first;

    @XmlElements({
        @XmlElement(name = "second-code", type = Code.class),
        @XmlElement(name = "second-text", type = String.class)
    })
    public Object second;

    @XmlElements({
        @XmlElement(name = "a-code", type = Code.class),
        @XmlElement(name = "a-text", type = String.class)
    })
    public List<Object> adapterFirst = new ArrayList<>();

    @XmlElements({
        @XmlElement(name = "b-text", type = String.class),
        @XmlElement(name = "b-code", type = Code.class)
    })
    public List<Object> adapterLast = new ArrayList<>();

    @Override
    public boolean equals(Object obj) {
        return obj instanceof Item other && Objects.equals(first, other.first) && Objects.equals(second, other.second)
                && adapterFirst.equals(other.adapterFirst) && adapterLast.equals(other.adapterLast);
    }

    @Override
    public int hashCode() {
        return Objects.hash(first, second, adapterFirst, adapterLast);
    }
}
