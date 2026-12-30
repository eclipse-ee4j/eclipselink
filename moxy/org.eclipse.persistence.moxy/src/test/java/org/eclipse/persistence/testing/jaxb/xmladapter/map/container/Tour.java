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
package org.eclipse.persistence.testing.jaxb.xmladapter.map.container;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import jakarta.xml.bind.annotation.XmlRootElement;
import jakarta.xml.bind.annotation.XmlType;

@XmlRootElement(name = "tour")
@XmlType(propOrder = {"tags", "sizes", "routes", "titles", "alternatives", "photos"})
public class Tour {

    public Map<Tags, String> tags = new HashMap<>();

    public Map<String, Size> sizes = new HashMap<>();

    public Map<String, Route> routes = new HashMap<>();

    public Map<String, Titles> titles = new HashMap<>();

    public Map<String, List<Route>> alternatives = new HashMap<>();

    public Map<String, Size[]> photos = new HashMap<>();

    private List<Object> getValues() {
        List<Object> sizesOfPhotos = new ArrayList<>();
        photos.forEach((key, value) -> sizesOfPhotos.add(List.of(key, Arrays.asList(value))));
        return List.of(tags, sizes, routes, titles, alternatives, sizesOfPhotos);
    }

    @Override
    public boolean equals(Object obj) {
        return obj instanceof Tour other && getValues().equals(other.getValues());
    }

    @Override
    public int hashCode() {
        return Objects.hash(getValues());
    }
}
