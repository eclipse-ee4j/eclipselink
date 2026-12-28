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
package org.eclipse.persistence.internal.jpa;

import java.util.Map;

import org.eclipse.persistence.queries.AttributeGroup;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class EntityGraphImplTest {

    /** Another thread must not see the nodes until all of them are there. */
    @Test
    void nodesArePublishedWhenTheyAreComplete() {
        EntityGraphImpl<?>[] graph = new EntityGraphImpl<?>[1];
        AttributeGroup group = new AttributeGroup("graph") {
            @Override
            public Map<String, Map<Class<?>, Object>> getAttributeOptions() {
                // Read after the nodes for the attributes are created.
                assertNull(graph[0].attributeNodes);
                return super.getAttributeOptions();
            }
        };
        group.addAttribute("first");
        group.addAttribute("second");
        graph[0] = new EntityGraphImpl<>(group);
        assertEquals(2, graph[0].getAttributeNodes().size());
    }
}
