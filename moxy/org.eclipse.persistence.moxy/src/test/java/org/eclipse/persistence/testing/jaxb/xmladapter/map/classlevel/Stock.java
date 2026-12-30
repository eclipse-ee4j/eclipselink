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
package org.eclipse.persistence.testing.jaxb.xmladapter.map.classlevel;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import jakarta.xml.bind.annotation.XmlRootElement;
import jakarta.xml.bind.annotation.XmlType;

@XmlRootElement(name = "stock")
@XmlType(propOrder = {"prices", "cheapest", "groups", "history"})
public class Stock {

    public Map<Sku, Price> prices = new HashMap<>();

    public Map<Price, Sku> cheapest = new HashMap<>();

    public Map<String, List<Sku>> groups = new HashMap<>();

    public Map<String, List<Price>> history = new HashMap<>();

    @Override
    public boolean equals(Object obj) {
        return obj instanceof Stock other
                && prices.equals(other.prices)
                && cheapest.equals(other.cheapest)
                && groups.equals(other.groups)
                && history.equals(other.history);
    }

    @Override
    public int hashCode() {
        return Objects.hash(prices, cheapest, groups, history);
    }
}
