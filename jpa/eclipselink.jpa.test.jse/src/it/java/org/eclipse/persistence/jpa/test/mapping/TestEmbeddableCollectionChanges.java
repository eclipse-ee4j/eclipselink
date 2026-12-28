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

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Supplier;

import jakarta.persistence.Access;
import jakarta.persistence.AccessType;
import jakarta.persistence.AssociationOverride;
import jakarta.persistence.CascadeType;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Id;
import jakarta.persistence.JoinTable;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderColumn;

import org.eclipse.persistence.config.PersistenceUnitProperties;
import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.internal.weaving.PersistenceWeaved;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.jpa.test.framework.Property;
import org.eclipse.persistence.sessions.coordination.Command;
import org.eclipse.persistence.sessions.coordination.CommandManager;
import org.eclipse.persistence.sessions.server.ServerSession;
import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertEquals;
import static org.junit.Assume.assumeTrue;

/**
 * Changes of collections in an embeddable have to be saved if a woven entity tracks its changes.
 */
@RunWith(EmfRunner.class)
public class TestEmbeddableCollectionChanges {

    @Entity(name = "EmbColItem")
    @Access(AccessType.FIELD)
    public static class Item {
        @Id
        private String id;

        public Item() {
        }

        Item(String id) {
            this.id = id;
        }

        @Override
        public String toString() {
            return id;
        }
    }

    /** Changes are only tracked in methods of the entity and of the embeddable. */
    @Embeddable
    @Access(AccessType.FIELD)
    public static class Inner {
        private String text = "text";
        @ElementCollection
        private List<String> list = new ArrayList<>();
        @ElementCollection
        @OrderColumn
        private List<String> ordered = new ArrayList<>();
        @ElementCollection
        private Set<String> distinctValues = new HashSet<>();
        @ElementCollection
        private Map<String, String> map = new HashMap<>();
        @OneToMany(cascade = CascadeType.ALL)
        private List<Item> items = new ArrayList<>();

        static Inner of(String... values) {
            Inner inner = new Inner();
            for (String value : values) {
                inner.add(value);
            }
            return inner;
        }

        /** A new embeddable with the collections of another one. */
        static Inner sharing(Inner other) {
            Inner inner = new Inner();
            inner.list = other.list;
            inner.ordered = other.ordered;
            inner.distinctValues = other.distinctValues;
            inner.map = other.map;
            inner.items = other.items;
            return inner;
        }

        void add(String value) {
            ordered.add(value);
            addUnordered(value);
        }

        void addUnordered(String value) {
            addUnordered(value, new Item(value));
        }

        /** Adds an item that exists, or a new one if it is null. */
        void addValue(String value, Item item) {
            ordered.add(value);
            addUnordered(value, item == null ? new Item(value) : item);
        }

        private void addUnordered(String value, Item item) {
            list.add(value);
            distinctValues.add(value);
            map.put(value, value);
            items.add(item);
        }

        void remove(String value) {
            ordered.remove(value);
            removeUnordered(value);
        }

        void removeUnordered(String value) {
            list.remove(value);
            distinctValues.remove(value);
            map.remove(value);
            items.removeIf(item -> item.id.equals(value));
        }

        void clear() {
            list.clear();
            ordered.clear();
            distinctValues.clear();
            map.clear();
            items.clear();
        }

        void replace(String... values) {
            Inner other = of(values);
            list = other.list;
            ordered = other.ordered;
            distinctValues = other.distinctValues;
            map = other.map;
            items = other.items;
        }

        void setToNull() {
            list = null;
            ordered = null;
            distinctValues = null;
            map = null;
            items = null;
        }

        void setText(String value) {
            text = value;
        }

        @Override
        public String toString() {
            return text + " " + new TreeSet<>(list) + new ArrayList<>(ordered) + new TreeSet<>(distinctValues) + new TreeMap<>(map) + new TreeSet<>(items.stream().map(Item::toString).toList());
        }
    }

    @Embeddable
    @Access(AccessType.FIELD)
    public static class Outer {
        @Embedded
        private Inner inner = new Inner();

        void setInner(Inner value) {
            inner = value;
        }
    }

    public interface Owner {
        Inner getInner();

        void setInner(Inner inner);
    }

    /** The provider calls the setter for a new embeddable, too. */
    @Embeddable
    @Access(AccessType.PROPERTY)
    public static class Group {
        private List<Item> items = new ArrayList<>();

        static Group of(String... ids) {
            Group group = new Group();
            for (String id : ids) {
                group.add(id);
            }
            return group;
        }

        @OneToMany(cascade = CascadeType.ALL)
        public List<Item> getItems() {
            return items;
        }

        public void setItems(List<Item> value) {
            items = value;
        }

        void add(String id) {
            getItems().add(new Item(id));
        }
    }

    @Embeddable
    @Access(AccessType.FIELD)
    public static class GroupHolder {
        @Embedded
        @AssociationOverride(name = "items", joinTable = @JoinTable(name = "EMBCOL_NESTED"))
        private Group group = new Group();

        Group getGroup() {
            return group;
        }

        void setGroup(Group value) {
            group = value;
        }
    }

    /** Three embeddables of the same type, one of them in another embeddable. */
    @Entity(name = "EmbColPair")
    @Access(AccessType.FIELD)
    public static class Pair {
        @Id
        private long id = 1;
        @Embedded
        @AssociationOverride(name = "items", joinTable = @JoinTable(name = "EMBCOL_FIRST"))
        private Group first = new Group();
        @Embedded
        @AssociationOverride(name = "items", joinTable = @JoinTable(name = "EMBCOL_SECOND"))
        private Group second = new Group();
        @Embedded
        private GroupHolder holder = new GroupHolder();

        Group getFirst() {
            return first;
        }

        void setFirst(Group value) {
            first = value;
        }

        void swap() {
            Group previous = first;
            first = second;
            second = previous;
        }

        void swapWithNested() {
            Group previous = first;
            first = holder.getGroup();
            holder.setGroup(previous);
        }

        /** Sets the nested embeddable first. */
        void swapBackWithNested() {
            Group previous = holder.getGroup();
            holder.setGroup(first);
            first = previous;
        }

        @Override
        public String toString() {
            return toString(first) + " " + toString(second) + " " + toString(holder.getGroup());
        }

        private static String toString(Group group) {
            return new TreeSet<>(group.getItems().stream().map(Item::toString).toList()).toString();
        }
    }

    @Entity(name = "EmbColDirect")
    @Access(AccessType.FIELD)
    public static class Direct implements Owner {
        @Id
        private long id;
        @Embedded
        private Inner inner = new Inner();
        @ElementCollection
        private Map<String, String> own = new HashMap<>();
        @ElementCollection
        private List<String> tags = new ArrayList<>();

        public Direct() {
            this(1);
        }

        Direct(long id) {
            this.id = id;
        }

        @Override
        public Inner getInner() {
            return inner;
        }

        @Override
        public void setInner(Inner value) {
            inner = value;
        }

        void setOwn(Map<String, String> value) {
            own = value;
        }

        int ownSize() {
            return own.size();
        }

        List<String> getTags() {
            return tags;
        }

        void setTags(List<String> value) {
            tags = value;
        }
    }

    /** A record can't track its changes. */
    @Embeddable
    public record Codes(String code, @ElementCollection List<String> codeValues, @Embedded MoreCodes more) {
        static Codes of(String... values) {
            return new Codes(values[0], new ArrayList<>(List.of(values)), new MoreCodes(values[0], new ArrayList<>(List.of(values))));
        }
    }

    @Embeddable
    public record MoreCodes(String moreCode, @ElementCollection List<String> moreValues) {
    }

    @Embeddable
    @Access(AccessType.FIELD)
    public static class CodesHolder {
        @Embedded
        private Codes codes;

        static CodesHolder of(String... values) {
            CodesHolder holder = new CodesHolder();
            holder.codes = Codes.of(values);
            return holder;
        }

        @Override
        public String toString() {
            return codes.code() + new TreeSet<>(codes.codeValues()) + codes.more().moreCode() + new TreeSet<>(codes.more().moreValues());
        }
    }

    @Embeddable
    public record Amount(String amount) {
    }

    /** The setter does not accept null. */
    @Embeddable
    @Access(AccessType.PROPERTY)
    public static class Price {
        private Amount amount;

        static Price of(Amount amount) {
            Price price = new Price();
            price.amount = amount;
            return price;
        }

        @Embedded
        public Amount getAmount() {
            return amount;
        }

        public void setAmount(Amount value) {
            amount = Objects.requireNonNull(value);
        }
    }

    @Entity(name = "EmbColCoded")
    @Access(AccessType.FIELD)
    public static class Coded {
        @Id
        private long id;
        @Embedded
        private CodesHolder holder = CodesHolder.of("a", "b");
        @Embedded
        private Price price;

        public Coded() {
            this(1);
        }

        Coded(long id) {
            this.id = id;
        }

        CodesHolder getHolder() {
            return holder;
        }

        void setHolder(CodesHolder value) {
            holder = value;
        }

        Price getPrice() {
            return price;
        }

        void setPrice(Price value) {
            price = value;
        }
    }

    @Entity(name = "EmbColNested")
    @Access(AccessType.FIELD)
    public static class Nested implements Owner {
        @Id
        private long id;
        @Embedded
        private Outer outer = new Outer();

        public Nested() {
            this(1);
        }

        Nested(long id) {
            this.id = id;
        }

        @Override
        public Inner getInner() {
            return outer.inner;
        }

        /** Replaces only the nested embeddable. */
        void setNestedInner(Inner value) {
            outer.setInner(value);
        }

        /** Replaces both embeddables. */
        @Override
        public void setInner(Inner value) {
            Outer replacement = new Outer();
            replacement.inner = value;
            outer = replacement;
        }
    }

    @Emf(name = "directEmf", createTables = DDLGen.DROP_CREATE, classes = {Direct.class, Inner.class, Item.class})
    private EntityManagerFactory directEmf;

    @Emf(name = "nestedEmf", createTables = DDLGen.DROP_CREATE, classes = {Nested.class, Outer.class, Inner.class, Item.class})
    private EntityManagerFactory nestedEmf;

    @Emf(name = "pairEmf", createTables = DDLGen.DROP_CREATE, classes = {Pair.class, Group.class, GroupHolder.class, Item.class})
    private EntityManagerFactory pairEmf;

    @Emf(name = "codedEmf", createTables = DDLGen.DROP_CREATE, classes = {Coded.class, CodesHolder.class, Codes.class, MoreCodes.class, Price.class, Amount.class})
    private EntityManagerFactory codedEmf;

    /** Another server with the same database. */
    @Emf(name = "otherServerEmf", createTables = DDLGen.NONE, classes = {Direct.class, Inner.class, Item.class},
            properties = @Property(name = PersistenceUnitProperties.SESSION_NAME, value = "embColOtherServer"))
    private EntityManagerFactory otherServerEmf;

    @Test
    public void testAdd() {
        verify(inner -> inner.add("c"), "text", "a", "b", "c");
    }

    @Test
    public void testRemove() {
        verify(inner -> inner.remove("a"), "text", "b");
    }

    @Test
    public void testClear() {
        verify(Inner::clear, "text");
    }

    @Test
    public void testReplaceCollections() {
        verify(inner -> inner.replace("c", "d"), "text", "c", "d");
    }

    @Test
    public void testChangeReplacedCollections() {
        verify(inner -> {
            inner.replace("c", "d");
            inner.add("e");
        }, "text", "c", "d", "e");
    }

    @Test
    public void testSetCollectionsToNull() {
        verify(Inner::setToNull, "text");
    }

    @Test
    public void testChangeTogetherWithText() {
        verify(inner -> {
            inner.setText("changed");
            inner.add("c");
        }, "changed", "a", "b", "c");
    }

    @Test
    public void testChangeAfterFlush() {
        // An ordered list that changes between flushes gets wrong values in the shared cache, also without an embeddable.
        Inner expected = Inner.of("a", "b");
        expected.removeUnordered("a");
        expected.addUnordered("c");
        expected.addUnordered("d");
        verifyOwner((em, owner) -> {
            owner.getInner().addUnordered("c");
            em.flush();
            owner.getInner().removeUnordered("a");
            em.flush();
            owner.getInner().addUnordered("d");
        }, expected);
    }

    @Test
    public void testChangeAfterRefresh() {
        verifyOwner((em, owner) -> {
            owner.getInner().setText("discarded");
            owner.getInner().remove("a");
            em.refresh(owner);
            owner.getInner().add("c");
        }, "text", "a", "b", "c");
    }

    @Test
    public void testChangeNewEmbeddable() {
        verifyOwner((em, owner) -> {
            owner.setInner(Inner.of("c", "d"));
            owner.getInner().remove("c");
            owner.getInner().add("e");
        }, "text", "d", "e");
    }

    @Test
    public void testChangeNewEmbeddableTwice() {
        verifyOwner((em, owner) -> {
            owner.getInner().add("c");
            owner.setInner(Inner.of("c", "d"));
            owner.getInner().add("e");
            owner.setInner(Inner.of("d", "e"));
        }, "text", "d", "e");
    }

    @Test
    public void testChangeSharedCollections() {
        verifyOwner((em, owner) -> {
            owner.getInner().add("c");
            owner.setInner(Inner.sharing(owner.getInner()));
            owner.getInner().add("d");
            owner.getInner().remove("a");
        }, "text", "b", "c", "d");
    }

    @Test
    public void testChangeSharedCollectionsOfNewEmbeddable() {
        verifyOwner((em, owner) -> {
            owner.setInner(Inner.of("c", "d"));
            owner.setInner(Inner.sharing(owner.getInner()));
            owner.getInner().add("e");
        }, "text", "c", "d", "e");
    }

    @Test
    public void testClearSharedCollections() {
        verifyOwner((em, owner) -> {
            owner.setInner(Inner.sharing(owner.getInner()));
            owner.getInner().clear();
        }, "text");
    }

    @Test
    public void testSetPreviousEmbeddableAgain() {
        verifyOwner((em, owner) -> {
            Inner previous = owner.getInner();
            owner.setInner(Inner.of("c"));
            previous.remove("a");
            previous.setText("changed");
            owner.setInner(previous);
            previous.add("d");
        }, "changed", "b", "d");
    }

    @Test
    public void testSetEmbeddableToNullAndNewOne() {
        verifyOwner((em, owner) -> {
            owner.setInner(null);
            owner.setInner(Inner.of("c", "d"));
        }, "text", "c", "d");
    }

    @Test
    public void testSetNestedEmbeddableToNullAndNewOne() {
        verify(nestedEmf, Nested::new, (em, owner) -> {
            Nested nested = (Nested) owner;
            nested.setInner(null);
            nested.setNestedInner(Inner.of("c", "d"));
        }, Inner.of("c", "d").toString());
    }

    @Test
    public void testChangeTextOfSharedNestedEmbeddable() {
        verifyOwner((em, owner) -> {
            Inner inner = owner.getInner();
            owner.setInner(inner);
            inner.setText("changed");
        }, "changed", "a", "b");
    }

    @Test
    public void testSwapEmbeddables() {
        verifySwap(1, "changed [b, c, e][b, c, e][b, c, e]{b=b, c=c, e=e}[b, c, e]", "text [a, b, d][a, b, d][a, b, d]{a=a, b=b, d=d}[a, b, d]");
    }

    @Test
    public void testSwapEmbeddablesTwice() {
        verifySwap(2, "changed [a, b, e][a, b, e][a, b, e]{a=a, b=b, e=e}[a, b, e]", "text [b, c, d][b, c, d][b, c, d]{b=b, c=c, d=d}[b, c, d]");
    }

    @Test
    public void testSwapNestedEmbeddables() {
        assumeTrue(new Nested() instanceof PersistenceWeaved);
        deleteAll();
        inTransaction(nestedEmf, em -> {
            for (long id = 1; id <= 2; id++) {
                Nested nested = new Nested(id);
                nested.setInner(id == 1 ? Inner.of("a", "b") : Inner.of("c"));
                em.persist(nested);
            }
        });
        inTransaction(nestedEmf, em -> {
            Nested first = em.find(Nested.class, 1L);
            Nested second = em.find(Nested.class, 2L);
            Inner previous = first.getInner();
            first.setNestedInner(second.getInner());
            second.setNestedInner(previous);
            // Then the first entity gets a new outer embeddable with the same inner one.
            first.setInner(first.getInner());
        });
        nestedEmf.getCache().evictAll();
        inTransaction(nestedEmf, em -> {
            assertEquals(Inner.of("c").toString(), em.find(Nested.class, 1L).getInner().toString());
            assertEquals(Inner.of("a", "b").toString(), em.find(Nested.class, 2L).getInner().toString());
        });
    }

    /** The first entity changes the embeddable of the second one, before the second one gets another embeddable. */
    @Test
    public void testChangeMovedEmbeddable() {
        for (boolean twice : List.of(false, true)) {
            createTwo();
            inTransaction(directEmf, em -> em.find(Direct.class, 2L).getInner().setText("second"));
            inTransaction(directEmf, em -> {
                Direct first = em.find(Direct.class, 1L);
                Direct second = em.find(Direct.class, 2L);
                first.setInner(second.getInner());
                first.getInner().setText("text");
                second.setInner(Inner.of("d"));
                if (twice) {
                    second.setInner(Inner.of("e"));
                }
            });
            directEmf.getCache().evictAll();
            inTransaction(directEmf, em -> assertEquals(Inner.of(twice ? "e" : "d").toString(), em.find(Direct.class, 2L).getInner().toString()));
        }
    }

    @Test
    public void testSwapEmbeddablesOfOneEntity() {
        verifyPair((em, pair) -> {
            pair.swap();
            pair.getFirst().add("d");
        }, "[b, c, d] [a] [n]");
        verifyPair((em, pair) -> {
            pair.swap();
            pair.getFirst().add("d");
            pair.swap();
        }, "[a] [b, c, d] [n]");
    }

    @Test
    public void testSwapWithNestedEmbeddable() {
        verifyPair((em, pair) -> {
            pair.swapWithNested();
            pair.getFirst().add("d");
        }, "[d, n] [b, c] [a]");
        verifyPair((em, pair) -> {
            pair.swapWithNested();
            pair.swapBackWithNested();
            pair.getFirst().add("d");
            pair.holder.getGroup().add("e");
        }, "[a, d] [b, c] [e, n]");
    }

    @Test
    public void testNewEmbeddableWithPropertyAccess() {
        verifyPair((em, pair) -> {
            pair.setFirst(Group.of("d"));
            em.flush();
            pair.getFirst().add("e");
        }, "[d, e] [b, c] [n]");
    }

    @Test
    public void testChangeSharedNestedEmbeddable() {
        verifyOwner((em, owner) -> {
            Inner inner = owner.getInner();
            inner.add("c");
            // The nested entity gets a new outer embeddable with the same inner one.
            owner.setInner(inner);
            inner.add("d");
            inner.setText("changed");
        }, "changed", "a", "b", "c", "d");
    }

    @Test
    public void testSetOwnMapToNull() {
        create(directEmf, new Direct());
        inTransaction(directEmf, em -> em.find(Direct.class, 1L).setOwn(new HashMap<>(Map.of("a", "a"))));
        inTransaction(directEmf, em -> em.find(Direct.class, 1L).setOwn(null));
        directEmf.getCache().evictAll();
        inTransaction(directEmf, em -> assertEquals(0, em.find(Direct.class, 1L).ownSize()));
    }

    /** The other entity still has to save the changes of its own list. */
    @Test
    public void testEmbeddableWithListOfOtherEntity() {
        for (int flushes = 0; flushes < 3; flushes++) {
            int count = flushes;
            createTwo();
            inTransaction(directEmf, em -> em.find(Direct.class, 2L).getTags().add("a"));
            inTransaction(directEmf, em -> {
                Direct first = em.find(Direct.class, 1L);
                Direct second = em.find(Direct.class, 2L);
                first.setInner(innerWithList(second.getTags()));
                for (int i = 0; i < count; i++) {
                    em.flush();
                    if (i > 0) {
                        first.setInner(innerWithList(second.getTags()));
                    }
                }
                second.getTags().add("b");
            });
            directEmf.getCache().evictAll();
            inTransaction(directEmf, em -> assertEquals(count + " flushes", Set.of("a", "b"), new HashSet<>(em.find(Direct.class, 2L).getTags())));
        }
    }

    @Test
    public void testEmbeddableWithListOfOtherEmbeddable() {
        createTwo();
        inTransaction(directEmf, em -> {
            Direct first = em.find(Direct.class, 1L);
            Direct second = em.find(Direct.class, 2L);
            first.setInner(innerWithList(second.getInner().list));
            second.getInner().list.add("d");
        });
        directEmf.getCache().evictAll();
        inTransaction(directEmf, em -> {
            for (long id = 1; id <= 2; id++) {
                assertEquals(Set.of("b", "c", "d"), new HashSet<>(em.find(Direct.class, id).getInner().list));
            }
        });
    }

    @Test
    public void testMoveListOfEntityToEmbeddable() {
        // Without weaving, the change after the flush is not saved correctly.
        assumeTrue(new Direct() instanceof PersistenceWeaved);
        create(directEmf, new Direct());
        inTransaction(directEmf, em -> em.find(Direct.class, 1L).getTags().add("a"));
        inTransaction(directEmf, em -> {
            Direct direct = em.find(Direct.class, 1L);
            List<String> tags = direct.getTags();
            direct.setTags(new ArrayList<>());
            direct.setInner(innerWithList(tags));
            em.flush();
            tags.add("b");
        });
        directEmf.getCache().evictAll();
        inTransaction(directEmf, em -> {
            assertEquals(List.of(), new ArrayList<>(em.find(Direct.class, 1L).getTags()));
            assertEquals(Set.of("a", "b"), new HashSet<>(em.find(Direct.class, 1L).getInner().list));
        });
    }

    private static Inner innerWithList(List<String> list) {
        Inner inner = new Inner();
        inner.list = list;
        return inner;
    }

    @Test
    public void testSetPreviousEmbeddableWithRecordAgain() {
        verifyCoded((first, second) -> {
            CodesHolder previous = first.getHolder();
            first.setHolder(CodesHolder.of("c"));
            first.setHolder(previous);
        }, "a[a, b]a[a, b]", "a[a, b]a[a, b]");
        verifyCoded((first, second) -> {
            CodesHolder previous = first.getHolder();
            first.setHolder(null);
            first.setHolder(previous);
        }, "a[a, b]a[a, b]", "a[a, b]a[a, b]");
        verifyCoded((first, second) -> {
            first.setHolder(CodesHolder.of("c"));
            first.setHolder(CodesHolder.of("b", "d"));
        }, "b[b, d]b[b, d]", "a[a, b]a[a, b]");
    }

    /** An immutable value can be in several embeddables. */
    @Test
    public void testShareRecord() {
        verifyAmounts((em, first, second) -> {
            // The price of the first entity was null.
            first.setPrice(Price.of(second.getPrice().getAmount()));
            second.setPrice(Price.of(second.getPrice().getAmount()));
        }, "20", "20");
        verifyAmounts((em, first, second) -> {
            first.setPrice(Price.of(new Amount("10")));
            em.flush();
            Amount amount = new Amount("30");
            first.getPrice().setAmount(amount);
            second.getPrice().setAmount(amount);
            em.refresh(second);
        }, "30", "20");
    }

    private interface AmountChange {
        void accept(EntityManager em, Coded first, Coded second);
    }

    private void verifyAmounts(AmountChange change, String... expected) {
        create(codedEmf, new Coded());
        inTransaction(codedEmf, em -> {
            Coded second = new Coded(2);
            second.setPrice(Price.of(new Amount("20")));
            em.persist(second);
        });
        inTransaction(codedEmf, em -> change.accept(em, em.find(Coded.class, 1L), em.find(Coded.class, 2L)));
        codedEmf.getCache().evictAll();
        inTransaction(codedEmf, em -> {
            for (int i = 0; i < 2; i++) {
                assertEquals(new Amount(expected[i]), em.find(Coded.class, i + 1L).getPrice().getAmount());
            }
        });
    }

    /** The first flush does not change the list. The second one has to add the value to the shared cache, too. */
    @Test
    public void testReplaceOrderedListAfterFlush() {
        Inner expected = Inner.of("a", "b");
        expected.ordered.add("c");
        verifyOwner((em, owner) -> {
            for (List<String> values : List.of(List.of("a", "b"), List.of("a", "b", "c"))) {
                Inner replacement = Inner.sharing(owner.getInner());
                replacement.ordered = new ArrayList<>(values);
                owner.setInner(replacement);
                em.flush();
            }
        }, expected);
    }

    /** The cache of another server has to get the elements that both embeddables have, and items that are new after a flush. */
    @Test
    public void testOtherServer() {
        ServerSession session = directEmf.unwrap(ServerSession.class);
        AbstractSession otherSession = otherServerEmf.unwrap(ServerSession.class);
        createTwo();
        otherServerEmf.getCache().evictAll();
        inTransaction(otherServerEmf, em -> List.of(1L, 2L).forEach(id -> em.find(Direct.class, id).getInner().toString()));
        CommandManager previousManager = session.getCommandManager();
        Map<ClassDescriptor, Integer> previousTypes = new HashMap<>();
        for (ClassDescriptor descriptor : session.getDescriptors().values()) {
            previousTypes.put(descriptor, descriptor.getCacheSynchronizationType());
            descriptor.setCacheSynchronizationType(ClassDescriptor.SEND_OBJECT_CHANGES);
        }
        session.setCommandManager(sendTo(otherSession));
        session.setShouldPropagateChanges(true);
        try {
            swap(1);
            inTransaction(directEmf, em -> {
                Direct first = em.find(Direct.class, 1L);
                first.setOwn(new HashMap<>(Map.of("a", "a")));
                em.flush();
                first.getInner().add("f");
            });
        } finally {
            session.setShouldPropagateChanges(false);
            session.setCommandManager(previousManager);
            previousTypes.forEach(ClassDescriptor::setCacheSynchronizationType);
        }
        inTransaction(otherServerEmf, em -> {
            assertEquals("changed [b, c, e, f][b, c, e, f][b, c, e, f]{b=b, c=c, e=e, f=f}[b, c, e, f]", em.find(Direct.class, 1L).getInner().toString());
            assertEquals("text [a, b, d][a, b, d][a, b, d]{a=a, b=b, d=d}[a, b, d]", em.find(Direct.class, 2L).getInner().toString());
        });
    }

    /** Runs each command in the other session, after it was serialized. */
    private static CommandManager sendTo(AbstractSession otherSession) {
        return (CommandManager) Proxy.newProxyInstance(CommandManager.class.getClassLoader(), new Class<?>[] {CommandManager.class}, (proxy, method, arguments) -> {
            if (method.getName().equals("propagateCommand")) {
                ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                try (ObjectOutputStream out = new ObjectOutputStream(bytes)) {
                    out.writeObject(arguments[0]);
                }
                try (ObjectInputStream in = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
                    ((Command) in.readObject()).executeWithSession(otherSession);
                }
            }
            return null;
        });
    }

    private void createTwo() {
        // Without weaving, a swap is sometimes not detected.
        assumeTrue(new Direct() instanceof PersistenceWeaved);
        deleteAll();
        inTransaction(directEmf, em -> {
            Direct first = new Direct(1);
            Direct second = new Direct(2);
            em.persist(first);
            em.persist(second);
            for (String value : List.of("a", "b")) {
                first.getInner().add(value);
            }
            em.flush();
            for (String value : List.of("b", "c")) {
                second.getInner().addValue(value, em.find(Item.class, value));
            }
        });
    }

    /** Swaps the embeddables of both entities, and then changes them. */
    private void swap(int count) {
        inTransaction(directEmf, em -> {
            Direct first = em.find(Direct.class, 1L);
            Direct second = em.find(Direct.class, 2L);
            for (int i = 0; i < count; i++) {
                Inner previous = first.getInner();
                first.setInner(second.getInner());
                second.setInner(previous);
            }
            first.getInner().add("e");
            first.getInner().setText("changed");
            second.getInner().add("d");
        });
    }

    private void verifySwap(int count, String expectedFirst, String expectedSecond) {
        for (boolean cached : List.of(true, false)) {
            createTwo();
            if (!cached) {
                directEmf.getCache().evictAll();
            }
            swap(count);
            for (String place : List.of("cache", "database")) {
                inTransaction(directEmf, em -> {
                    assertEquals(place, expectedFirst, em.find(Direct.class, 1L).getInner().toString());
                    assertEquals(place, expectedSecond, em.find(Direct.class, 2L).getInner().toString());
                });
                directEmf.getCache().evictAll();
            }
        }
    }

    private void verifyPair(BiConsumer<EntityManager, Pair> change, String expected) {
        Pair created = new Pair();
        created.getFirst().add("a");
        created.second.add("b");
        created.second.add("c");
        created.holder.getGroup().add("n");
        create(pairEmf, created);
        inTransaction(pairEmf, em -> change.accept(em, em.find(Pair.class, 1L)));
        inTransaction(pairEmf, em -> assertEquals("cache", expected, em.find(Pair.class, 1L).toString()));
        pairEmf.getCache().evictAll();
        inTransaction(pairEmf, em -> assertEquals("database", expected, em.find(Pair.class, 1L).toString()));
    }

    private void verifyCoded(BiConsumer<Coded, Coded> change, String... expected) {
        create(codedEmf, new Coded());
        inTransaction(codedEmf, em -> em.persist(new Coded(2)));
        inTransaction(codedEmf, em -> change.accept(em.find(Coded.class, 1L), em.find(Coded.class, 2L)));
        for (String place : List.of("cache", "database")) {
            inTransaction(codedEmf, em -> {
                for (int i = 0; i < 2; i++) {
                    Coded coded = em.find(Coded.class, i + 1L);
                    assertEquals(place, expected[i], coded.getHolder().toString());
                }
            });
            codedEmf.getCache().evictAll();
        }
        inTransaction(codedEmf, em -> {
            for (String attribute : List.of("codeValues", "more.moreValues")) {
                List<?> rows = em.createQuery("SELECT e.id, v FROM EmbColCoded e JOIN e.holder.codes." + attribute + " v", Object[].class).getResultList().stream().map(List::of).toList();
                assertEquals("duplicate rows", new HashSet<>(rows).size(), rows.size());
            }
        });
    }

    private void verify(Consumer<Inner> change, String text, String... values) {
        verifyOwner((em, owner) -> change.accept(owner.getInner()), text, values);
    }

    private void verifyOwner(BiConsumer<EntityManager, Owner> change, String text, String... values) {
        Inner inner = Inner.of(values);
        inner.setText(text);
        verifyOwner(change, inner);
    }

    private void verifyOwner(BiConsumer<EntityManager, Owner> change, Inner expected) {
        verify(directEmf, Direct::new, change, expected.toString());
        verify(nestedEmf, Nested::new, change, expected.toString());
    }

    /** Changes an entity from the cache, one from the database and one that was persisted in the same transaction. */
    private <T extends Owner> void verify(EntityManagerFactory emf, Supplier<T> constructor,
            BiConsumer<EntityManager, Owner> change, String expected) {
        Class<?> type = constructor.get().getClass();
        for (String state : List.of("cached", "read", "persisted")) {
            T created = constructor.get();
            created.getInner().add("a");
            created.getInner().add("b");
            if (state.equals("persisted")) {
                deleteAll();
                inTransaction(emf, em -> {
                    em.persist(created);
                    em.flush();
                    change.accept(em, created);
                });
            } else {
                create(emf, created);
                if (state.equals("read")) {
                    emf.getCache().evictAll();
                }
                inTransaction(emf, em -> change.accept(em, (Owner) em.find(type, 1L)));
            }
            String message = type.getSimpleName() + ", " + state;
            inTransaction(emf, em -> assertEquals(message + ", cache", expected, ((Owner) em.find(type, 1L)).getInner().toString()));
            emf.getCache().evictAll();
            inTransaction(emf, em -> assertEquals(message + ", database", expected, ((Owner) em.find(type, 1L)).getInner().toString()));
        }
    }

    private void create(EntityManagerFactory emf, Object entity) {
        deleteAll();
        inTransaction(emf, em -> em.persist(entity));
    }

    /** All owners use the same items. */
    @After
    public void deleteAll() {
        delete(directEmf, "EmbColDirect");
        delete(nestedEmf, "EmbColNested");
        delete(pairEmf, "EmbColPair");
        delete(codedEmf, "EmbColCoded");
        // A failed test can leave items without an owner.
        delete(directEmf, "EmbColItem");
    }

    private static void delete(EntityManagerFactory emf, String entity) {
        inTransaction(emf, em -> em.createQuery("SELECT e FROM " + entity + " e", Object.class).getResultList().forEach(em::remove));
    }

    private static void inTransaction(EntityManagerFactory emf, Consumer<EntityManager> action) {
        EntityManager em = emf.createEntityManager();
        try {
            em.getTransaction().begin();
            action.accept(em);
            em.getTransaction().commit();
        } finally {
            if (em.getTransaction().isActive()) {
                em.getTransaction().rollback();
            }
            em.close();
        }
    }
}
