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
package org.eclipse.persistence.internal.indirection;

import java.beans.PropertyChangeEvent;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

import org.eclipse.persistence.indirection.IndirectSet;
import org.eclipse.persistence.internal.descriptors.DescriptorIterator;
import org.eclipse.persistence.internal.descriptors.changetracking.AttributeChangeListener;
import org.eclipse.persistence.mappings.DatabaseMapping;
import org.eclipse.persistence.mappings.OneToManyMapping;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class IndirectSetTraversalTest {
    private static final class TrackingSet extends IndirectSet<String> {
        private int addedElementsReads;

        @Override
        public Collection<String> getAddedElements() {
            addedElementsReads++;
            return super.getAddedElements();
        }
    }

    @Test
    void traversalDoesNotRequestChangeStorageOnAnUntouchedSet() {
        TrackingSet children = lazySet();
        assertEquals(List.of(), visit(children));
        assertEquals(0, children.addedElementsReads);
        assertFalse(children.isInstantiated());
    }

    @Test
    void traversalVisitsPendingAdditionsWithoutLoadingTheSet() {
        TrackingSet children = lazySet();
        children.add("child");
        assertEquals(List.of("child"), visit(children));
        children.remove("child");
        assertEquals(List.of(), visit(children));
        assertFalse(children.isInstantiated());
    }

    private static TrackingSet lazySet() {
        TrackingSet children = new TrackingSet();
        children.setValueHolder(new QueryBasedValueHolder<>());
        children.setUseLazyInstantiation(true);
        children._persistence_setPropertyChangeListener(new AttributeChangeListener(null, null, null) {
            @Override
            public void propertyChange(PropertyChangeEvent event) {
                // Enable deferred changes without needing a session.
            }
        });
        return children;
    }

    private static List<Object> visit(TrackingSet children) {
        List<Object> visited = new ArrayList<>();
        DescriptorIterator iterator = new DescriptorIterator() {
            @Override
            protected void iterate(Object object) {
                visited.add(object);
            }

            @Override
            public void iterateReferenceObjectForMapping(Object object, DatabaseMapping mapping) {
                iterate(object);
            }
        };
        OneToManyMapping mapping = new OneToManyMapping();
        mapping.useTransparentSet();
        iterator.iterateIndirectContainerForMapping(children, mapping);
        return visited;
    }
}
