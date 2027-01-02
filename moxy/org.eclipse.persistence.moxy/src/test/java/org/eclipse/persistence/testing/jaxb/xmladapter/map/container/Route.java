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

import java.util.List;

import jakarta.xml.bind.annotation.adapters.XmlAdapter;
import jakarta.xml.bind.annotation.adapters.XmlJavaTypeAdapter;

/**
 * Converted to an interface of a collection.
 */
@XmlJavaTypeAdapter(Route.Adapter.class)
public record Route(List<String> stops) {

    public static class Adapter extends XmlAdapter<List<String>, Route> {

        @Override
        public Route unmarshal(List<String> value) {
            return value == null ? null : new Route(value);
        }

        @Override
        public List<String> marshal(Route value) {
            return value == null ? null : value.stops;
        }
    }
}
