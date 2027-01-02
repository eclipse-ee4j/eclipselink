/*
 * Copyright (c) 2027 Contributors to the Eclipse Foundation. All rights reserved.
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

import java.util.Set;

import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.descriptors.RelationalDescriptor;
import org.eclipse.persistence.internal.descriptors.ObjectBuilder;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.internal.sessions.DatabaseSessionImpl;
import org.eclipse.persistence.mappings.DatabaseMapping;
import org.eclipse.persistence.mappings.OneToOneMapping;
import org.eclipse.persistence.queries.LoadGroup;
import org.eclipse.persistence.sessions.DatabaseLogin;
import org.eclipse.persistence.sessions.Project;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

class LoadGroupMergeTest {

    /** Both groups contain themselves, the second one after two steps. */
    @Test
    void groupsThatContainThemselves() {
        LoadGroup first = new LoadGroup();
        first.addAttribute("next", first);
        first.addAttribute("first");
        LoadGroup second = new LoadGroup();
        LoadGroup nested = new LoadGroup();
        second.addAttribute("next", nested);
        nested.addAttribute("next", second);
        nested.addAttribute("nested");

        LoadGroup merged = merge(first, second);

        assertEquals(Set.of("next", "first"), merged.getAttributeNames());
        LoadGroup next = merged.getGroup("next");
        assertEquals(Set.of("next", "first", "nested"), next.getAttributeNames());
        LoadGroup afterNext = next.getGroup("next");
        assertEquals(Set.of("next", "first"), afterNext.getAttributeNames());
        assertSame(next, afterNext.getGroup("next"));
    }

    private static LoadGroup merge(LoadGroup first, LoadGroup second) {
        AbstractSession session = new DatabaseSessionImpl(new Project(new DatabaseLogin()));
        return LoadGroupMerge.merge(first, second, new NodeDescriptor(), session);
    }

    private static class Node {
    }

    /** The attribute next is a relationship to the same class. */
    private static class NodeDescriptor extends RelationalDescriptor {
        private static final long serialVersionUID = 1L;

        NodeDescriptor() {
            setJavaClass(Node.class);
            OneToOneMapping next = new OneToOneMapping() {
                @Override
                public ClassDescriptor getReferenceDescriptor() {
                    return NodeDescriptor.this;
                }
            };
            setObjectBuilder(new ObjectBuilder(this) {
                @Override
                public DatabaseMapping getMappingForAttributeName(String name) {
                    return name.equals("next") ? next : null;
                }
            });
        }
    }
}
