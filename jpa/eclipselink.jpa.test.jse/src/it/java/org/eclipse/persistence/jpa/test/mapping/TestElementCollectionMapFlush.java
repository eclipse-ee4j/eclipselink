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

package org.eclipse.persistence.jpa.test.mapping;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Id;

import org.eclipse.persistence.annotations.ChangeTracking;
import org.eclipse.persistence.annotations.ChangeTrackingType;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * Changes the same key of an element collection map several times in one transaction. The shared cache has to hold
 * the same map as the database after the commit.
 */
@RunWith(EmfRunner.class)
public class TestElementCollectionMapFlush {

    interface Owner {
        void init(long id, Map<String, String> values);

        Map<String, String> values();

        void replace(Map<String, String> values);
    }

    /** Woven, the map reports its changes. */
    @Entity(name = "MapFlushTracked")
    public static class Tracked implements Owner {
        @Id
        private long id;
        @ElementCollection
        @CollectionTable(name = "MAP_FLUSH_TRACKED_VALUES")
        private Map<String, String> entries = new HashMap<>();

        @Override
        public void init(long id, Map<String, String> values) {
            this.id = id;
            this.entries = values;
        }

        @Override
        public Map<String, String> values() {
            return entries;
        }

        @Override
        public void replace(Map<String, String> values) {
            this.entries = values;
        }
    }

    /** The map is compared with its backup, as without weaving. */
    @Entity(name = "MapFlushCompared")
    @ChangeTracking(ChangeTrackingType.DEFERRED)
    public static class Compared implements Owner {
        @Id
        private long id;
        @ElementCollection
        @CollectionTable(name = "MAP_FLUSH_COMPARED_VALUES")
        private Map<String, String> entries = new HashMap<>();

        @Override
        public void init(long id, Map<String, String> values) {
            this.id = id;
            this.entries = values;
        }

        @Override
        public Map<String, String> values() {
            return entries;
        }

        @Override
        public void replace(Map<String, String> values) {
            this.entries = values;
        }
    }

    @Emf(name = "elementCollectionMapFlush", createTables = DDLGen.DROP_CREATE, classes = {Tracked.class, Compared.class})
    private EntityManagerFactory emf;

    private static long lastId;

    @Test
    public void testPutNewKeyTwice() {
        check(Map.of(), Map.of("a", "2"), put("a", "1"), put("a", "2"));
    }

    @Test
    public void testReplaceValueTwice() {
        check(Map.of("a", "0"), Map.of("a", "2"), put("a", "1"), put("a", "2"));
    }

    @Test
    public void testReplaceValueThreeTimes() {
        check(Map.of("a", "0"), Map.of("a", "3"), put("a", "1"), put("a", "2"), put("a", "3"));
    }

    @Test
    public void testReplaceValueAndPutOldValueBack() {
        check(Map.of("a", "0"), Map.of("a", "0"), put("a", "1"), put("a", "0"));
    }

    @Test
    public void testRemoveAndPut() {
        check(Map.of("a", "0"), Map.of("a", "1"), remove("a"), put("a", "1"));
    }

    @Test
    public void testClearAndPut() {
        check(Map.of("a", "0", "b", "0"), Map.of("a", "1"), owner -> owner.values().clear(), put("a", "1"));
    }

    @Test
    public void testPutAndRemove() {
        check(Map.of("a", "0"), Map.of(), put("a", "1"), remove("a"));
        check(Map.of(), Map.of(), put("a", "1"), remove("a"));
    }

    @Test
    public void testReplaceMapAndPut() {
        check(Map.of("a", "0", "b", "0"), Map.of("a", "2"),
                owner -> owner.replace(new HashMap<>(Map.of("a", "1"))), put("a", "2"));
    }

    @Test
    public void testDifferentKeys() {
        check(Map.of("a", "0", "b", "0"), Map.of("a", "1", "c", "2"), put("a", "1"), remove("b"), put("c", "2"));
    }

    /** One flush only: the original map is calculated from the changes that were reported before the replacement. */
    @Test
    public void testPutThenReplaceMapThenRemove() {
        check(Map.of("a", "0"), Map.of(), owner -> {
            owner.values().put("a", "1");
            owner.replace(new HashMap<>(Map.of("a", "2")));
            owner.values().remove("a");
        });
    }

    private static Consumer<Owner> put(String key, String value) {
        return owner -> owner.values().put(key, value);
    }

    private static Consumer<Owner> remove(String key) {
        return owner -> owner.values().remove(key);
    }

    /** Runs the steps in one transaction with a flush after each of them. */
    @SafeVarargs
    private void check(Map<String, String> before, Map<String, String> after, Consumer<Owner>... steps) {
        for (Owner owner : List.of(new Tracked(), new Compared())) {
            Class<? extends Owner> type = owner.getClass();
            String name = type.getSimpleName();
            long id = ++lastId;
            owner.init(id, new HashMap<>(before));
            emf.runInTransaction(em -> em.persist(owner));
            assertEquals(name, before, read(type, id));
            emf.runInTransaction(em -> {
                Owner found = em.find(type, id);
                for (Consumer<Owner> step : steps) {
                    step.accept(found);
                    em.flush();
                }
            });
            assertTrue(name, emf.getCache().contains(type, id));
            assertEquals(name + ", shared cache", after, read(type, id));
            emf.getCache().evictAll();
            assertEquals(name + ", database", after, read(type, id));
        }
    }

    private Map<String, String> read(Class<? extends Owner> type, long id) {
        return emf.callInTransaction(em -> new HashMap<>(em.find(type, id).values()));
    }
}
