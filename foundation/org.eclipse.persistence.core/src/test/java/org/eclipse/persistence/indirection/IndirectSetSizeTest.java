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

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.ObjectStreamClass;
import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.Set;
import java.util.TreeSet;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The size of an IndirectSet is only stored if it is not the default. It is still used and serialized. */
public class IndirectSetSizeTest {

    @Test
    public void sizeIsUsedForTheDelegate() {
        // The value is only checked when the set is created.
        assertThrows(IllegalArgumentException.class, new IndirectSet<>(-1)::size);
        assertThrows(IllegalArgumentException.class, new IndirectSet<>(10, -1f)::size);
        assertEquals(0, new IndirectSet<>(0).size());
        assertEquals(0, new IndirectSet<>(20, 0.5f).size());
    }

    @Test
    public void sizeSurvivesSerializationAndClear() throws Exception {
        assertThrows(IllegalArgumentException.class, copy(new IndirectSet<>(-1))::size);
        assertThrows(IllegalArgumentException.class, copy(new IndirectSet<>(10, -1f))::size);

        IndirectSet<String> set = new IndirectSet<>(-1);
        set.clearDeferredChanges();
        assertThrows(IllegalArgumentException.class, set::size);
    }

    @Test
    public void serializedFormDoesNotChange() throws Exception {
        ObjectStreamClass form = ObjectStreamClass.lookup(IndirectSet.class);
        assertEquals(-4035736605972207133L, form.getSerialVersionUID());
        Set<String> names = new TreeSet<>();
        Arrays.stream(form.getFields()).forEach(field -> names.add(field.getName() + " " + field.getTypeCode()));
        assertEquals(new TreeSet<>(Set.of("delegate L", "valueHolder L", "initialCapacity I", "loadFactor F", "useLazyInstantiation Z")), names);

        IndirectSet<String> set = new IndirectSet<>(20);
        set.add("a");
        set.setUseLazyInstantiation(true);
        IndirectSet<String> copy = copy(set);
        assertEquals(Set.of("a"), copy);
        assertTrue(copy.shouldUseLazyInstantiation());
        assertTrue(copy.add("b"));
        assertEquals(1, set.size());
    }

    @Test
    public void laterDeferredChangesDoNotReachTheClone() {
        for (IndirectSet<String> set : Arrays.asList(new IndirectSet<String>(), new IndirectSet<String>(20))) {
            set.add("a");
            @SuppressWarnings("unchecked")
            IndirectSet<String> clone = (IndirectSet<String>) set.clone();

            set.getAddedElements().add("b");
            set.getRemovedElements().add("a");

            assertTrue(set.hasDeferredChanges());
            assertFalse(clone.hasDeferredChanges());
            assertEquals(Set.of("a"), clone);
        }
    }

    @Test
    public void detailsAreOnlyKeptWhileTheyAreNeeded() throws Exception {
        IndirectSet<String> set = new IndirectSet<>();
        assertNull(details(set));
        set.add("a");
        assertNull(details(set));
        assertNull(details((IndirectSet<?>) set.clone()));

        // Copies of loaded sets are created with the number of elements.
        IndirectSet<String> sized = new IndirectSet<>(20);
        assertNotNull(details(sized));
        assertNull(details((IndirectSet<?>) sized.clone()));
        assertNull(details(sized));
    }

    @Test
    public void deferredChangesAreKeptAndClearedPerSet() {
        IndirectSet<String> set = new IndirectSet<>();
        set.add("a");
        set.getAddedElements().add("b");
        set.getRemovedElements().add("a");
        @SuppressWarnings("unchecked")
        IndirectSet<String> clone = (IndirectSet<String>) set.clone();

        set.clearDeferredChanges();

        assertFalse(set.hasDeferredChanges());
        assertEquals(Set.of("b"), clone.getAddedElements());
        assertEquals(Set.of("a"), clone.getRemovedElements());
    }

    private static Object details(IndirectSet<?> set) throws Exception {
        Field field = IndirectSet.class.getDeclaredField("details");
        field.setAccessible(true);
        return field.get(set);
    }

    @SuppressWarnings("unchecked")
    private static <T> T copy(T object) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ObjectOutputStream out = new ObjectOutputStream(bytes)) {
            out.writeObject(object);
        }
        try (ObjectInputStream in = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
            return (T) in.readObject();
        }
    }
}
