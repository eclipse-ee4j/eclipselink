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

import java.util.Map;

import jakarta.xml.bind.annotation.adapters.XmlAdapter;
import jakarta.xml.bind.annotation.adapters.XmlJavaTypeAdapter;

/**
 * Converted to a map.
 */
@XmlJavaTypeAdapter(Titles.Adapter.class)
public record Titles(Map<String, String> translations) {

    public static class Adapter extends XmlAdapter<Map<String, String>, Titles> {

        @Override
        public Titles unmarshal(Map<String, String> value) {
            return value == null ? null : new Titles(value);
        }

        @Override
        public Map<String, String> marshal(Titles value) {
            return value == null ? null : value.translations;
        }
    }
}
