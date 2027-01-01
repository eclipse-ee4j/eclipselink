/*
 * Copyright (c) 2026, 2027 Contributors to the Eclipse Foundation. All rights reserved.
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

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.ListIterator;
import java.util.Vector;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.IntStream;

import jakarta.persistence.CascadeType;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderColumn;

import org.eclipse.persistence.annotations.Customizer;
import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.descriptors.DescriptorCustomizer;
import org.eclipse.persistence.history.HistoryPolicy;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.mappings.DirectCollectionMapping;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertEquals;

/**
 * Changes of a list with an order column must be written to the database and merged into the shared cache.
 */
@RunWith(EmfRunner.class)
public class TestOrderedListChanges {

    @Entity(name = "OrderedItem")
    public static class Item {
        @Id
        private int id;
        private String name;

        public Item() {
        }

        Item(int id, String name) {
            this.id = id;
            this.name = name;
        }

        /** Different items can be equal, the tests look at the id. */
        @Override
        public boolean equals(Object object) {
            return object instanceof Item item && this.name.equals(item.name);
        }

        @Override
        public int hashCode() {
            return this.name.hashCode();
        }

        @Override
        public String toString() {
            return this.name + this.id;
        }
    }

    @Entity(name = "OrderedOwner")
    public static class Owner {
        @Id
        private int id;

        @ManyToMany
        @OrderColumn(name = "POS")
        @JoinTable(name = "ORDERED_OWNER_ITEMS", joinColumns = @JoinColumn(name = "OWNER_ID"))
        private List<Item> items = new ArrayList<>();

        @OneToMany(cascade = CascadeType.ALL, orphanRemoval = true)
        @OrderColumn(name = "POS")
        @JoinTable(name = "ORDERED_OWNER_PARTS", joinColumns = @JoinColumn(name = "OWNER_ID"))
        private List<Item> parts = new ArrayList<>();

        @ElementCollection
        @OrderColumn(name = "POS")
        @CollectionTable(name = "OrderedOwner_TAGS", joinColumns = @JoinColumn(name = "OWNER_ID"))
        private List<String> tags = new ArrayList<>();

        @ElementCollection
        private List<String> plainTags = new ArrayList<>();

        @ManyToMany
        @JoinTable(name = "ORDERED_OWNER_PLAIN")
        private List<Item> plain = new ArrayList<>();
    }

    @Entity(name = "OrderedHistory")
    @Customizer(TagHistory.class)
    public static class HistoryOwner {
        @Id
        private int id;

        @ElementCollection
        @OrderColumn(name = "POS")
        @CollectionTable(name = "ORDERED_HISTORY_TAGS", joinColumns = @JoinColumn(name = "OWNER_ID"))
        private List<String> tags = new ArrayList<>();
    }

    public static class TagHistory implements DescriptorCustomizer {
        @Override
        public void customize(ClassDescriptor descriptor) {
            HistoryPolicy policy = new HistoryPolicy();
            policy.addHistoryTableName("ORDERED_HISTORY_TAGS", "ORDERED_HISTORY_TAGS_HIST");
            policy.addStartFieldName("ROW_START");
            policy.addEndFieldName("ROW_END");
            ((DirectCollectionMapping) descriptor.getMappingForAttributeName("tags")).setHistoryPolicy(policy);
        }
    }

    @Emf(name = "orderedListEMF", createTables = DDLGen.DROP_CREATE, classes = { Item.class, Owner.class, HistoryOwner.class })
    private EntityManagerFactory emf;

    @Test
    public void testSetOnIterator() {
        // Replace the first element, the iterator of the reversed list reaches it with previous()
        check(list -> {
            Object last = list.remove(2);
            ListIterator<Object> iterator = list.reversed().listIterator();
            iterator.next();
            iterator.next();
            iterator.set(last);
        });
        check(list -> {
            Object last = list.remove(2);
            ListIterator<Object> iterator = list.listIterator(2);
            iterator.previous();
            iterator.set(last);
        });
    }

    @Test
    public void testSort() {
        check(list -> list.sort(Comparator.comparing(Object::toString).reversed()));
        check(list -> list.reversed().sort(Comparator.comparing(Object::toString)));
        check(Collections::reverse);
        check(list -> list.subList(1, 3).sort(Comparator.comparing(Object::toString).reversed()));
    }

    @Test
    public void testSubList() {
        check(list -> list.subList(0, 1).clear());
        check(list -> list.reversed().subList(0, 2).clear());
        check(list -> list.subList(1, 3).remove(0));
    }

    @Test
    public void testSetSize() {
        check(list -> ((Vector<?>) list).setSize(1));
    }

    @Test
    public void testRetainAll() {
        check(list -> list.retainAll(List.of(list.get(0), list.get(2))));
        check(list -> list.retainAll(List.of(list.get(2))));
    }

    @Test
    public void testRemoveDuplicateFromEnd() {
        check("aba", (list, em) -> ((Vector<?>) list).setSize(2));
        check("aba", (list, em) -> list.subList(2, 3).clear());
        check("aba", (list, em) -> list.remove(2));
        check("abbac", (list, em) -> list.subList(2, 5).clear());
    }

    @Test
    public void testAddEqual() {
        check("abc", (list, em) -> list.add(list.remove(0)));
        check("baa", (list, em) -> list.add(0, list.remove(2)));
    }

    @Test
    public void testSortEqual() {
        // The sort is stable, so the equal elements keep their order
        check("baa", (list, em) -> list.sort(Comparator.comparing(TestOrderedListChanges::label)));
        check("cbabca", (list, em) -> list.sort(Comparator.comparing(TestOrderedListChanges::label)));
    }

    @Test
    public void testChangesAfterFlush() {
        check("cba", (list, em) -> {
            list.remove(0);
            em.flush();
            list.sort(Comparator.comparing(TestOrderedListChanges::label));
        });
        // The second change reverts the first one, a removed orphan cannot be added again
        BiConsumer<List<Object>, EntityManager> revert = (list, em) -> {
            Object first = list.remove(0);
            em.flush();
            list.add(0, first);
            em.flush();
            list.remove(2);
        };
        check("ORDERED_OWNER_ITEMS", owner -> owner.items, "abacb", revert);
        check("OrderedOwner_TAGS", owner -> owner.tags, "abacb", revert);
        check("aab", (list, em) -> {
            list.sort(Comparator.comparing(TestOrderedListChanges::label).reversed());
            em.flush();
            list.sort(Comparator.comparing(TestOrderedListChanges::label));
        });
    }

    @Test
    public void testSortedSubListStaysValid() {
        check("dcba", (list, em) -> {
            List<Object> outer = list.subList(1, 4);
            List<Object> view = outer.subList(0, 2);
            view.sort(Comparator.comparing(TestOrderedListChanges::label));
            assertEquals("[b, c]", view.stream().map(TestOrderedListChanges::label).toList().toString());
            assertEquals(3, outer.size());
            view.remove(0);
            assertEquals("[c, a]", outer.stream().map(TestOrderedListChanges::label).toList().toString());
        });
    }

    @Test
    public void testChangesAfterMerge() {
        checkMerged(owner -> owner.tags.sort(null), "[a, b, c]", "[a, b, c]");
        checkMerged(owner -> owner.tags.add("d"), "[c, b, a, d]", "[a, b, c]");
        checkMerged(owner -> owner.plainTags.sort(null), "[c, b, a]", "[a, b, c]");
        checkMerged(owner -> owner.plainTags.add("d"), "[c, b, a]", "[a, b, c, d]");
    }

    /** The first merge without a change must not hide the changes that follow in the same transaction. */
    @Test
    public void testChangesAfterSecondMerge() {
        checkMergedTwice(tags -> tags.add("d"), "[c, b, a, d]");
        checkMergedTwice(tags -> tags.remove(0), "[b, a]");
        checkMergedTwice(tags -> tags.set(0, "d"), "[d, b, a]");
        checkMergedTwice(List::clear, "[]");
    }

    /** The rows of a null value are found only with IS NULL. */
    @Test
    public void testNullValues() {
        Comparator<String> nullsLast = Comparator.nullsLast(Comparator.naturalOrder());
        checkValues(Arrays.asList("b", null, "a"), tags -> tags.sort(nullsLast));
        checkValues(Arrays.asList(null, "b", null), tags -> tags.sort(nullsLast));
        checkValues(Arrays.asList(null, "b", null), tags -> tags.set(2, "x"));
        checkValues(Arrays.asList(null, "b", null), tags -> tags.remove(2));
        checkValues(Arrays.asList(null, "b", null), tags -> tags.remove(0));
        checkValues(Arrays.asList("a", null, "b"), tags -> tags.add(0, null));
    }

    /** Only the removed one of several equal values ends in the history. */
    @Test
    @SuppressWarnings("removal")
    public void testHistoryOfEqualValues() {
        emf.runInTransaction(em -> em.createNativeQuery("CREATE TABLE ORDERED_HISTORY_TAGS_HIST (OWNER_ID INTEGER, TAGS VARCHAR(255), "
                + "POS INTEGER, ROW_START TIMESTAMP, ROW_END TIMESTAMP)").executeUpdate());
        try {
            emf.runInTransaction(em -> {
                HistoryOwner owner = new HistoryOwner();
                owner.id = 1;
                owner.tags.addAll(Arrays.asList("b", "c", null, "c", null));
                em.persist(owner);
            });
            emf.runInTransaction(em -> em.find(HistoryOwner.class, 1).tags.subList(3, 5).clear());
            try (EntityManager em = emf.createEntityManager()) {
                assertEquals("[3, 4]", em.createNativeQuery(
                        "SELECT POS FROM ORDERED_HISTORY_TAGS_HIST WHERE ROW_END IS NOT NULL ORDER BY POS").getResultList().toString());
            }
        } finally {
            emf.runInTransaction(em -> em.createNativeQuery("DROP TABLE ORDERED_HISTORY_TAGS_HIST").executeUpdate());
        }
    }

    @SuppressWarnings({"removal", "unchecked"})
    private void checkValues(List<String> values, Consumer<List<String>> change) {
        create("");
        emf.runInTransaction(em -> em.find(Owner.class, 1).tags.addAll(values));
        emf.getCache().evictAll();
        List<String> expected = new ArrayList<>(values);
        change.accept(expected);
        emf.runInTransaction(em -> change.accept(em.find(Owner.class, 1).tags));
        try (EntityManager em = emf.createEntityManager()) {
            List<Object[]> rows = em.createNativeQuery("SELECT TAGS, POS FROM OrderedOwner_TAGS WHERE OWNER_ID = 1 ORDER BY POS").getResultList();
            assertEquals("rows", IntStream.range(0, expected.size()).mapToObj(i -> expected.get(i) + "@" + i).toList().toString(),
                    rows.stream().map(row -> row[0] + "@" + row[1]).toList().toString());
        }
        assertEquals("shared cache", expected, read(owner -> owner.tags));
        emf.getCache().evictAll();
        assertEquals("database", expected, read(owner -> owner.tags));
    }

    private void checkMergedTwice(Consumer<List<String>> change, String expected) {
        create("cba");
        try (EntityManager em = emf.createEntityManager()) {
            em.getTransaction().begin();
            Owner owner = em.find(Owner.class, 1);
            for (int i = 0; i < 2; i++) {
                owner.tags.size();
                em.flush();
                em.detach(owner);
                owner = em.merge(owner);
            }
            change.accept(owner.tags);
            em.getTransaction().commit();
        }
        assertEquals("shared cache", expected, read(o -> o.tags).toString());
        emf.getCache().evictAll();
        assertEquals("database", expected, read(o -> o.tags).toString());
    }

    private void checkMerged(Consumer<Owner> change, String tags, String plainTags) {
        create("cba");
        try (EntityManager em = emf.createEntityManager()) {
            em.getTransaction().begin();
            Owner owner = em.find(Owner.class, 1);
            owner.tags.size();
            owner.plainTags.size();
            em.detach(owner);
            change.accept(em.merge(owner));
            em.getTransaction().commit();
        }
        for (int i = 0; i < 2; i++) {
            assertEquals(tags, read(owner -> owner.tags).toString());
            String actual = read(owner -> owner.plainTags).stream().map(String::valueOf).sorted().toList().toString();
            assertEquals(plainTags, actual);
            emf.getCache().evictAll();
        }
        assertPositions("OrderedOwner_TAGS", tags.split(",").length);
    }

    /**
     * Without an order column a new order of the same elements is not a change.
     */
    @Test
    public void testWithoutOrderColumn() {
        create("abc");
        try (EntityManager em = emf.createEntityManager()) {
            em.getTransaction().begin();
            Owner owner = em.find(Owner.class, 1);
            owner.plain.size();
            owner.plain.sort(Comparator.comparing((Item item) -> item.name).reversed());
            owner.plain.subList(0, 1).clear();
            em.getTransaction().commit();
        }
        assertEquals("[a1, b2]", read(owner -> owner.plain).stream().map(String::valueOf).sorted().toList().toString());
        emf.getCache().evictAll();
        assertEquals("[a1, b2]", read(owner -> owner.plain).stream().map(String::valueOf).sorted().toList().toString());
    }

    private void check(Consumer<List<Object>> change) {
        check("abc", (list, em) -> change.accept(list));
    }

    private void check(String names, BiConsumer<List<Object>, EntityManager> change) {
        check("ORDERED_OWNER_ITEMS", owner -> owner.items, names, change);
        check("ORDERED_OWNER_PARTS", owner -> owner.parts, names, change);
        check("OrderedOwner_TAGS", owner -> owner.tags, names, change);
    }

    @SuppressWarnings("unchecked")
    private void check(String table, Function<Owner, List<?>> attribute, String names, BiConsumer<List<Object>, EntityManager> change) {
        // The list is read either before the change or by it
        for (boolean read : new boolean[] { true, false }) {
            create(names);
            String expected;
            try (EntityManager em = emf.createEntityManager()) {
                em.getTransaction().begin();
                List<Object> list = (List<Object>) attribute.apply(em.find(Owner.class, 1));
                if (read) {
                    list.size();
                }
                try {
                    change.accept(list, em);
                    expected = new ArrayList<>(list).toString();
                    em.getTransaction().commit();
                } finally {
                    // The locks of a failed test would block the other ones
                    if (em.getTransaction().isActive()) {
                        em.getTransaction().rollback();
                    }
                }
            }
            assertEquals("shared cache", expected, read(attribute).toString());
            emf.getCache().evictAll();
            assertEquals("database", expected, read(attribute).toString());
            assertPositions(table, read(attribute).size());
        }
    }

    /** The order of the list that is read does not show gaps and positions that are used twice. */
    @SuppressWarnings("removal")
    private void assertPositions(String table, int size) {
        try (EntityManager em = emf.createEntityManager()) {
            List<?> positions = em.createNativeQuery("SELECT POS FROM " + table + " WHERE OWNER_ID = 1 ORDER BY POS").getResultList();
            assertEquals(table, IntStream.range(0, size).boxed().toList().toString(), positions.toString());
        }
    }

    private static String label(Object element) {
        return element.toString().substring(0, 1);
    }

    private List<?> read(Function<Owner, List<?>> attribute) {
        try (EntityManager em = emf.createEntityManager()) {
            return new ArrayList<>(attribute.apply(em.find(Owner.class, 1)));
        }
    }

    private void create(String names) {
        try (EntityManager em = emf.createEntityManager()) {
            em.getTransaction().begin();
            Owner old = em.find(Owner.class, 1);
            if (old != null) {
                old.items.clear();
                old.plain.clear();
                em.remove(old);
                em.flush();
            }
            em.createQuery("DELETE FROM OrderedItem i").executeUpdate();
            Owner owner = new Owner();
            owner.id = 1;
            for (int i = 0; i < names.length(); i++) {
                String name = names.substring(i, i + 1);
                Item item = new Item(i + 1, name);
                em.persist(item);
                owner.items.add(item);
                owner.plain.add(item);
                owner.parts.add(new Item(i + 11, name));
                owner.tags.add(name);
                owner.plainTags.add(name);
            }
            em.persist(owner);
            em.getTransaction().commit();
        }
        emf.getCache().evictAll();
    }
}
