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

import jakarta.xml.bind.annotation.adapters.XmlAdapter;
import jakarta.xml.bind.annotation.adapters.XmlJavaTypeAdapter;

/**
 * Converted to an array of a primitive type.
 */
@XmlJavaTypeAdapter(Size.Adapter.class)
public record Size(int width, int height) {

    public static class Adapter extends XmlAdapter<int[], Size> {

        @Override
        public Size unmarshal(int[] value) {
            return value == null ? null : new Size(value[0], value[1]);
        }

        @Override
        public int[] marshal(Size value) {
            return value == null ? null : new int[] {value.width, value.height};
        }
    }
}
