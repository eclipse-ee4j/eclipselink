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
package org.eclipse.persistence.indirection;

import java.beans.PropertyChangeEvent;
import java.beans.PropertyChangeListener;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

import org.eclipse.persistence.descriptors.changetracking.MapChangeEvent;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The value holder of an indirect map can return another indirect map with the same change listener. */
class IndirectMapChangeEventTest {

    @Test
    void changesOfNestedMapsAreReportedOnce() {
        List<String> events = new ArrayList<>();
        PropertyChangeListener listener = event -> events.add(text(event));
        IndirectMap<String, String> map = track(new IndirectMap<>(Map.of("a", "1")), listener);
        for (int i = 0; i < 2; i++) {
            IndirectMap<String, String> outer = new IndirectMap<>();
            outer.setValueHolder(new ValueHolder<>(map));
            map = track(outer, listener);
        }

        map.put("a", "2");
        map.remove("a");
        map.put("b", "3");
        map.clear();

        assertEquals(List.of("remove a 1", "add a 2", "remove a 2", "add b 3", "remove b 3"), events);
        assertEquals(Map.of(), map);
    }

    @Test
    void retainedKeysReportTheRemovedValues() {
        List<String> events = new ArrayList<>();
        IndirectMap<String, String> map = track(new IndirectMap<>(Map.of("a", "1", "b", "2")), event -> events.add(text(event)));

        map.keySet().retainAll(Set.of("b"));

        assertEquals(List.of("remove a 1"), events);
        assertEquals(Map.of("b", "2"), map);
    }

    /** The argument can be equal to the value, but another object. */
    @Test
    void conditionalRemovalReportsTheRemovedValue() {
        List<Object> events = new ArrayList<>();
        Integer value = Integer.valueOf(1000);
        IndirectMap<String, Integer> map = new IndirectMap<>(Map.of("a", value));
        map.setTrackedAttributeName("map");
        map._persistence_setPropertyChangeListener(event -> events.add(event.getNewValue()));

        assertTrue(map.remove("a", Integer.valueOf(1000)));

        assertEquals(1, events.size());
        assertSame(value, events.get(0));
    }

    @Test
    void iteratorOfValuesReportsOnlyTheRemovedEntry() {
        List<String> events = new ArrayList<>();
        IndirectMap<String, String> map = track(new IndirectMap<>(Map.of("a", "1", "b", "1")), event -> events.add(text(event)));

        Iterator<String> values = map.values().iterator();
        values.next();
        values.remove();

        assertEquals(1, map.size());
        assertEquals(List.of("remove " + (map.containsKey("a") ? "b" : "a") + " 1"), events);
        assertThrows(IllegalStateException.class, values::remove);
        assertEquals(1, events.size());
    }

    /** In an embeddable, the outer map can have no listener. */
    @Test
    void nestedMapReportsChangesIfOnlyItHasListener() {
        List<String> events = new ArrayList<>();
        PropertyChangeListener listener = event -> events.add(text(event));
        IndirectMap<String, String> outer = new IndirectMap<>();
        outer.setValueHolder(new ValueHolder<>(track(new IndirectMap<>(Map.of("a", "1")), listener)));

        outer.put("b", "2");
        assertEquals(List.of("add b 2"), events);

        track(outer, listener).put("c", "3");
        assertEquals(List.of("add b 2", "add c 3"), events);
        assertEquals(Map.of("a", "1", "b", "2", "c", "3"), outer);
    }

    /** One map in two attributes of an entity: the outer map gets the name of the second one. */
    @Test
    void changesAreReportedForBothAttributes() {
        List<String> events = new ArrayList<>();
        PropertyChangeListener listener = event -> events.add(event.getPropertyName() + " " + text(event));
        IndirectMap<String, String> map = new IndirectMap<>();
        map.setValueHolder(new ValueHolder<>(track(new IndirectMap<>(Map.of("a", "1")), listener)));
        track(map, listener).put("b", "2");
        assertEquals(List.of("map add b 2"), events);

        events.clear();
        map.setTrackedAttributeName("other");
        map.put("c", "3");
        assertEquals(Set.of("map add c 3", "other add c 3"), Set.copyOf(events));
        assertEquals(2, events.size());
        assertEquals(Map.of("a", "1", "b", "2", "c", "3"), map);
    }

    /** One map in two objects: the outer map gets the listener of the second one. */
    @Test
    void changesAreReportedToBothListeners() {
        List<String> events = new ArrayList<>();
        PropertyChangeListener first = event -> events.add("first " + text(event));
        PropertyChangeListener second = event -> events.add("second " + text(event));
        IndirectMap<String, String> map = new IndirectMap<>();
        map.setValueHolder(new ValueHolder<>(track(new IndirectMap<>(Map.of("a", "1")), first)));
        track(map, first).put("b", "2");
        assertEquals(List.of("first add b 2"), events);

        events.clear();
        track(map, second).put("c", "3");
        assertEquals(Set.of("first add c 3", "second add c 3"), Set.copyOf(events));
        assertEquals(2, events.size());
        assertEquals(Map.of("a", "1", "b", "2", "c", "3"), map);
    }

    /** The views are older than the second listener. */
    @Test
    void removalsWithOlderViewsAreReportedToBothListeners() {
        List<Consumer<Collection<?>>> removals = List.of(view -> view.removeIf(value -> true), view -> view.retainAll(Set.of()),
                Collection::clear, view -> view.remove(view.iterator().next()));
        for (Consumer<Collection<?>> removal : removals) {
            for (int view = 0; view < 3; view++) {
                List<String> events = new ArrayList<>();
                PropertyChangeListener first = event -> events.add("first " + text(event));
                PropertyChangeListener second = event -> events.add("second " + text(event));
                IndirectMap<String, String> map = new IndirectMap<>();
                map.setValueHolder(new ValueHolder<>(track(new IndirectMap<>(Map.of("a", "1")), first)));
                track(map, first);
                Collection<?> older = List.of(map.entrySet(), map.keySet(), map.values()).get(view);

                track(map, second);
                removal.accept(older);

                assertEquals(Map.of(), map);
                assertEquals(Set.of("first remove a 1", "second remove a 1"), Set.copyOf(events));
                assertEquals(2, events.size());
            }
        }
    }

    /** The iterators are older than the second listener. */
    @Test
    void removalsWithOlderIteratorsAreReportedToBothListeners() {
        for (int view = 0; view < 3; view++) {
            List<String> events = new ArrayList<>();
            PropertyChangeListener first = event -> events.add("first " + text(event));
            PropertyChangeListener second = event -> events.add("second " + text(event));
            IndirectMap<String, String> map = new IndirectMap<>();
            map.setValueHolder(new ValueHolder<>(track(new IndirectMap<>(Map.of("a", "1")), first)));
            track(map, first);
            Iterator<?> older = List.of(map.entrySet(), map.keySet(), map.values()).get(view).iterator();

            track(map, second);
            older.next();
            older.remove();

            assertEquals(Map.of(), map);
            assertEquals(Set.of("first remove a 1", "second remove a 1"), Set.copyOf(events));
            assertEquals(2, events.size());
        }
    }

    /** The iterator goes over a map that was replaced. */
    @Test
    void olderIteratorDoesNotReportToNewNestedMap() {
        List<String> events = new ArrayList<>();
        IndirectMap<String, String> map = track(new IndirectMap<>(Map.of("a", "1")), event -> { });
        Iterator<String> older = map.keySet().iterator();

        map.setValueHolder(new ValueHolder<>(track(new IndirectMap<>(Map.of("a", "1")), event -> events.add(text(event)))));
        older.next();
        older.remove();

        assertEquals(Map.of("a", "1"), map);
        assertEquals(List.of(), events);
    }

    private static IndirectMap<String, String> track(IndirectMap<String, String> map, PropertyChangeListener listener) {
        map.setTrackedAttributeName("map");
        map._persistence_setPropertyChangeListener(listener);
        return map;
    }

    private static String text(PropertyChangeEvent event) {
        MapChangeEvent change = (MapChangeEvent) event;
        return (change.getChangeType() == MapChangeEvent.ADD ? "add " : "remove ") + change.getKey() + " " + change.getNewValue();
    }
}
