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
import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.BiPredicate;
import java.util.function.Function;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.MapKey;
import jakarta.persistence.MapKeyColumn;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderColumn;

import org.eclipse.persistence.annotations.ChangeTracking;
import org.eclipse.persistence.annotations.ChangeTrackingType;
import org.eclipse.persistence.annotations.Customizer;
import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.descriptors.DescriptorCustomizer;
import org.eclipse.persistence.descriptors.WrapperPolicy;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.jpa.JpaHelper;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.jpa.test.framework.SQLCallListener;
import org.eclipse.persistence.queries.ReadObjectQuery;
import org.eclipse.persistence.sessions.UnitOfWork;
import org.eclipse.persistence.sessions.coordination.Command;
import org.eclipse.persistence.sessions.coordination.CommandManager;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Changes a map with entity values several times in one transaction. The commit has to succeed, and the shared cache
 * and the cache of another server have to hold the same map as the database afterwards.
 */
@RunWith(EmfRunner.class)
public class TestEntityMapFlush {

    interface Owner {
        void init(long id, Map<String, Item> items);

        Map<String, Item> items();

        void replace(Map<String, Item> items);
    }

    @Entity(name = "EntityMapFlushItem")
    public static class Item {
        @Id
        private long id;
        private String name;

        public Item() {
        }

        Item(long id) {
            this.id = id;
        }

        /** Changes of the field outside of the woven class are not noticed. */
        void setName(String name) {
            this.name = name;
        }
    }

    /** Woven, the map reports its changes. */
    @Entity(name = "EntityMapFlushManyToManyOwner")
    public static class ManyToManyOwner implements Owner {
        @Id
        private long id;
        @ManyToMany(cascade = CascadeType.MERGE)
        @JoinTable(name = "ENTITY_MAP_FLUSH_MM")
        @MapKeyColumn(name = "MAP_KEY")
        private Map<String, Item> items = new HashMap<>();

        @Override
        public void init(long id, Map<String, Item> items) {
            this.id = id;
            this.items = items;
        }

        @Override
        public Map<String, Item> items() {
            return items;
        }

        @Override
        public void replace(Map<String, Item> items) {
            this.items = items;
        }
    }

    /** The map is compared with its backup, as without weaving. */
    @Entity(name = "EntityMapFlushComparedOwner")
    @ChangeTracking(ChangeTrackingType.DEFERRED)
    public static class ComparedOwner implements Owner {
        @Id
        private long id;
        @ManyToMany
        @JoinTable(name = "ENTITY_MAP_FLUSH_CMP")
        @MapKeyColumn(name = "MAP_KEY")
        private Map<String, Item> items = new HashMap<>();

        @Override
        public void init(long id, Map<String, Item> items) {
            this.id = id;
            this.items = items;
        }

        @Override
        public Map<String, Item> items() {
            return items;
        }

        @Override
        public void replace(Map<String, Item> items) {
            this.items = items;
        }
    }

    /** @OneToMany with a join table. */
    @Entity(name = "EntityMapFlushJoinTableOwner")
    public static class JoinTableOwner implements Owner {
        @Id
        private long id;
        @OneToMany
        @JoinTable(name = "ENTITY_MAP_FLUSH_JT")
        @MapKeyColumn(name = "MAP_KEY")
        private Map<String, Item> items = new HashMap<>();

        @Override
        public void init(long id, Map<String, Item> items) {
            this.id = id;
            this.items = items;
        }

        @Override
        public Map<String, Item> items() {
            return items;
        }

        @Override
        public void replace(Map<String, Item> items) {
            this.items = items;
        }
    }

    /** @OneToMany with a foreign key in the table of the values. */
    @Entity(name = "EntityMapFlushForeignKeyOwner")
    public static class ForeignKeyOwner implements Owner {
        @Id
        private long id;
        @OneToMany
        @JoinColumn(name = "FK_OWNER_ID")
        @MapKeyColumn(name = "MAP_KEY")
        private Map<String, Item> items = new HashMap<>();

        @Override
        public void init(long id, Map<String, Item> items) {
            this.id = id;
            this.items = items;
        }

        @Override
        public Map<String, Item> items() {
            return items;
        }

        @Override
        public void replace(Map<String, Item> items) {
            this.items = items;
        }
    }

    /** The removed values are deleted. */
    @Entity(name = "EntityMapFlushOrphanRemovalOwner")
    public static class OrphanRemovalOwner implements Owner {
        @Id
        private long id;
        @OneToMany(orphanRemoval = true)
        @JoinColumn(name = "ORPHAN_OWNER_ID")
        @MapKeyColumn(name = "ORPHAN_MAP_KEY")
        private Map<String, Item> items = new HashMap<>();

        @Override
        public void init(long id, Map<String, Item> items) {
            this.id = id;
            this.items = items;
        }

        @Override
        public Map<String, Item> items() {
            return items;
        }

        @Override
        public void replace(Map<String, Item> items) {
            this.items = items;
        }
    }

    @Embeddable
    public static class Items {
        @ManyToMany
        @JoinTable(name = "ENTITY_MAP_FLUSH_EMB")
        @MapKeyColumn(name = "MAP_KEY")
        private Map<String, Item> map = new HashMap<>();
    }

    /** The map is in an embeddable. */
    @Entity(name = "EntityMapFlushEmbeddedOwner")
    public static class EmbeddedOwner implements Owner {
        @Id
        private long id;
        @Embedded
        private Items items = new Items();

        @Override
        public void init(long id, Map<String, Item> items) {
            this.id = id;
            this.items.map = items;
        }

        @Override
        public Map<String, Item> items() {
            return items.map;
        }

        @Override
        public void replace(Map<String, Item> items) {
            this.items.map = items;
        }
    }

    /** The values are in a map and in a list. */
    @Entity(name = "EntityMapFlushListOwner")
    @ChangeTracking(ChangeTrackingType.DEFERRED)
    public static class ListOwner {
        @Id
        private long id;
        @ManyToMany
        @JoinTable(name = "ENTITY_MAP_FLUSH_LM")
        @MapKeyColumn(name = "MAP_KEY")
        private Map<String, Item> items = new HashMap<>();
        @ManyToMany
        @JoinTable(name = "ENTITY_MAP_FLUSH_LL")
        @OrderColumn(name = "LIST_ORDER")
        private List<Item> list = new ArrayList<>();
    }

    /** The key is an attribute of the value. */
    @Entity(name = "EntityMapFlushNameOwner")
    public static class NameOwner implements Owner {
        @Id
        private long id;
        @ManyToMany
        @JoinTable(name = "ENTITY_MAP_FLUSH_NAME")
        @MapKey(name = "name")
        private Map<String, Item> items = new HashMap<>();

        @Override
        public void init(long id, Map<String, Item> items) {
            this.id = id;
            this.items = items;
        }

        @Override
        public Map<String, Item> items() {
            return items;
        }

        @Override
        public void replace(Map<String, Item> items) {
            this.items = items;
        }
    }

    /** The key is an attribute of the value, and the removed values are deleted. */
    @Entity(name = "EntityMapFlushNameOrphanOwner")
    public static class NameOrphanOwner {
        @Id
        private long id;
        @OneToMany(orphanRemoval = true)
        @JoinTable(name = "ENTITY_MAP_FLUSH_NAME_ORPHAN")
        @MapKey(name = "name")
        private Map<String, Item> items = new HashMap<>();
    }

    @Entity(name = "EntityMapFlushRequiredItem")
    public static class RequiredItem {
        @Id
        private long id;
    }

    /** The foreign key in the table of the values can't be null. */
    @Entity(name = "EntityMapFlushRequiredOwner")
    public static class RequiredOwner {
        @Id
        private long id;
        @OneToMany
        @JoinColumn(name = "FK_OWNER_ID", nullable = false)
        @MapKeyColumn(name = "MAP_KEY")
        private Map<String, RequiredItem> items = new HashMap<>();
    }

    /** Both attributes can have the same map. */
    @Entity(name = "EntityMapFlushTwoMapsOwner")
    public static class TwoMapsOwner {
        @Id
        private long id;
        @ManyToMany
        @JoinTable(name = "ENTITY_MAP_FLUSH_TWO1")
        @MapKeyColumn(name = "MAP_KEY1")
        private Map<String, Item> first = new HashMap<>();
        @ManyToMany
        @JoinTable(name = "ENTITY_MAP_FLUSH_TWO2")
        @MapKeyColumn(name = "MAP_KEY2")
        private Map<String, Item> second = new HashMap<>();

        void shareFirst() {
            second = first;
        }

        void setFirst(Map<String, Item> items) {
            first = items;
        }
    }

    /** Different entities can be equal. */
    @Entity(name = "EntityMapFlushCodeItem")
    public static class CodeItem {
        @Id
        private long id;
        private int code;

        public CodeItem() {
        }

        CodeItem(long id, int code) {
            this.id = id;
            this.code = code;
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof CodeItem item && item.code == code;
        }

        @Override
        public int hashCode() {
            return code;
        }
    }

    @Entity(name = "EntityMapFlushCodeOwner")
    public static class CodeOwner {
        @Id
        private long id;
        @ManyToMany
        @JoinTable(name = "ENTITY_MAP_FLUSH_CODE")
        @MapKeyColumn(name = "MAP_KEY")
        private Map<String, CodeItem> items = new HashMap<>();
        @OneToMany(orphanRemoval = true)
        @JoinColumn(name = "OWNER_ID")
        @MapKeyColumn(name = "ORPHAN_KEY")
        private Map<String, CodeItem> orphans = new HashMap<>();
    }

    /** The maps hold wrappers of these entities. */
    @Entity(name = "EntityMapFlushWrappedItem")
    @Customizer(ItemWrapperPolicy.class)
    public static class WrappedItem {
        @Id
        private long id;
    }

    @Entity(name = "EntityMapFlushWrappedOwner")
    public static class WrappedOwner {
        @Id
        private long id;
        @OneToMany(orphanRemoval = true)
        @JoinColumn(name = "OWNER_ID")
        @MapKeyColumn(name = "MAP_KEY")
        private Map<String, WrappedItem> items = new HashMap<>();

        void replace(Map<String, WrappedItem> items) {
            this.items = items;
        }
    }

    /** The session finds the descriptor through the superclass. */
    static class ItemWrapper extends WrappedItem {
        private final WrappedItem item;

        ItemWrapper(WrappedItem item) {
            this.item = item;
        }
    }

    public static class ItemWrapperPolicy implements WrapperPolicy, DescriptorCustomizer {
        @Override
        public void customize(ClassDescriptor descriptor) {
            descriptor.setWrapperPolicy(this);
        }

        @Override
        public void initialize(AbstractSession session) {
        }

        @Override
        public void setDescriptor(ClassDescriptor descriptor) {
        }

        @Override
        public boolean isTraversable() {
            return false;
        }

        @Override
        public boolean isWrapped(Object object) {
            return object instanceof ItemWrapper;
        }

        @Override
        public Object unwrapObject(Object object, AbstractSession session) {
            return object instanceof ItemWrapper wrapper ? wrapper.item : object;
        }

        @Override
        public Object wrapObject(Object object, AbstractSession session) {
            return object instanceof WrappedItem item && !isWrapped(object) ? new ItemWrapper(item) : object;
        }
    }

    @Emf(name = "entityMapFlush", createTables = DDLGen.DROP_CREATE, classes = {Item.class, ManyToManyOwner.class,
            ComparedOwner.class, JoinTableOwner.class, ForeignKeyOwner.class, OrphanRemovalOwner.class, ListOwner.class,
            NameOwner.class, NameOrphanOwner.class, EmbeddedOwner.class, RequiredItem.class, RequiredOwner.class,
            TwoMapsOwner.class, CodeItem.class, CodeOwner.class, WrappedItem.class, WrappedOwner.class})
    private EntityManagerFactory emf;

    @SQLCallListener(name = "entityMapFlush")
    private List<String> sql;

    /** Another server, it gets the changes of the first one. */
    @Emf(name = "entityMapFlushReceiver", createTables = DDLGen.NONE, classes = {Item.class, ManyToManyOwner.class,
            ComparedOwner.class, JoinTableOwner.class, ForeignKeyOwner.class, OrphanRemovalOwner.class, ListOwner.class,
            NameOwner.class, NameOrphanOwner.class, EmbeddedOwner.class, RequiredItem.class, RequiredOwner.class,
            TwoMapsOwner.class, CodeItem.class, CodeOwner.class, WrappedItem.class, WrappedOwner.class})
    private EntityManagerFactory receiver;

    private static long lastId;

    @Before
    public void coordinateCaches() {
        AbstractSession session = (AbstractSession) JpaHelper.getServerSession(emf);
        AbstractSession target = (AbstractSession) JpaHelper.getServerSession(receiver);
        session.setCommandManager((CommandManager) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[] {CommandManager.class}, (proxy, method, arguments) -> {
                    if (method.getName().equals("propagateCommand")) {
                        copy((Command) arguments[0]).executeWithSession(target);
                    }
                    Class<?> type = method.getReturnType();
                    return type == boolean.class ? (Object) false : type == int.class ? (Object) 0 : null;
                }));
        session.setShouldPropagateChanges(true);
    }

    private static Command copy(Command command) throws IOException, ClassNotFoundException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ObjectOutputStream stream = new ObjectOutputStream(bytes)) {
            stream.writeObject(command);
        }
        try (ObjectInputStream stream = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
            return (Command) stream.readObject();
        }
    }

    @Test
    public void testPutNewKeyTwice() {
        check(Map.of(), Map.of("a", 2), put("a", 1), put("a", 2));
    }

    @Test
    public void testReplaceValueTwice() {
        check(Map.of("a", 0), Map.of("a", 2), put("a", 1), put("a", 2));
    }

    @Test
    public void testPutDifferentKeys() {
        check(Map.of(), Map.of("a", 1, "b", 2), put("a", 1), put("b", 2));
    }

    @Test
    public void testPutAndRemoveDifferentKeys() {
        check(Map.of("a", 0), Map.of("b", 1), put("b", 1), remove("a"));
    }

    @Test
    public void testRemoveAndPut() {
        check(Map.of("a", 0), Map.of("a", 1), remove("a"), put("a", 1));
    }

    @Test
    public void testPutAndRemove() {
        check(Map.of(), Map.of(), put("a", 1), remove("a"));
    }

    @Test
    public void testClearAndPut() {
        check(Map.of("a", 0, "b", 1), Map.of("a", 2), (owner, items) -> owner.items().clear(), put("a", 2));
    }

    @Test
    public void testRetainKeys() {
        checkOneFlush(Map.of("a", 0, "b", 1), Map.of("b", 1), (owner, items) -> owner.items().keySet().retainAll(List.of("b")));
        check(Map.of("a", 0, "b", 1), Map.of("c", 2), (owner, items) -> owner.items().keySet().retainAll(List.of()), put("c", 2));
    }

    /** The argument is equal to the value in the map, but it is another entity. */
    @Test
    public void testRemoveEqualValue() {
        long id = nextIds();
        emf.runInTransaction(em -> {
            CodeOwner owner = new CodeOwner();
            owner.id = id;
            for (int i = 0; i < 4; i++) {
                em.persist(new CodeItem(id + i, i / 2));
            }
            owner.items.put("a", em.find(CodeItem.class, id));
            owner.orphans.put("a", em.find(CodeItem.class, id + 2));
            em.persist(owner);
        });
        emf.runInTransaction(em -> {
            CodeOwner owner = em.find(CodeOwner.class, id);
            assertTrue(owner.items.remove("a", em.find(CodeItem.class, id + 1)));
            assertTrue(owner.orphans.remove("a", em.find(CodeItem.class, id + 3)));
        });
        for (int i = 0; i < 2; i++) {
            emf.runInTransaction(em -> {
                CodeOwner owner = em.find(CodeOwner.class, id);
                assertEquals(Map.of(), owner.items);
                assertEquals(Map.of(), owner.orphans);
                assertNull("removed from the map with orphanRemoval", em.find(CodeItem.class, id + 2));
                for (long other : List.of(id, id + 1, id + 3)) {
                    assertNotNull(em.find(CodeItem.class, other));
                }
            });
            emf.getCache().evictAll();
        }
    }

    /** Only the current entry is removed, the value is still in the map with the other key. */
    @Test
    public void testRemoveOneOfTwoKeysWithIterator() {
        for (Owner owner : List.of(new ManyToManyOwner(), new ComparedOwner(), new JoinTableOwner())) {
            Map<String, Integer> after = new HashMap<>(Map.of("a", 0, "b", 0));
            check(List.of(owner), Map.of("a", 0, "b", 0), after, (found, items) -> {
                Iterator<Item> values = found.items().values().iterator();
                values.next();
                values.remove();
                after.keySet().retainAll(found.items().keySet());
                assertEquals(1, after.size());
            });
        }
    }

    @Test
    public void testReplaceMapAndPut() {
        check(Map.of("a", 0, "b", 1), Map.of("a", 3),
                (owner, items) -> owner.replace(new HashMap<>(Map.of("a", items.get(2)))), put("a", 3));
    }

    /** One flush only: the original map is calculated from the changes that were reported before the replacement. */
    @Test
    public void testPutThenReplaceMap() {
        check(Map.of("a", 0), Map.of("b", 2), (owner, items) -> {
            owner.items().put("a", items.get(1));
            owner.replace(new HashMap<>(Map.of("b", items.get(2))));
        });
    }

    /** The shared cache has the value with its original key. */
    @Test
    public void testMoveValueAndRemoveIt() {
        check(Map.of("a", 0), Map.of(), remove("a"), put("b", 0), remove("b"));
        checkOneFlush(Map.of("a", 0), Map.of(), remove("a"), put("b", 0), remove("b"));
    }

    @Test
    public void testMoveValue() {
        checkOneFlush(Map.of("a", 0), Map.of("b", 0), remove("a"), put("b", 0));
        checkOneFlush(Map.of("a", 0), Map.of("b", 0), put("b", 0), remove("a"));
        checkOneFlush(Map.of("a", 0), Map.of("b", 0), (owner, items) -> owner.replace(new HashMap<>(Map.of("b", items.get(0)))));
        checkOneFlush(Map.of("a", 0), Map.of("a", 0), remove("a"), put("b", 0), remove("b"), put("a", 0));
    }

    /** Not with orphanRemoval, the value is deleted by the first flush. */
    @Test
    public void testMoveValueInTwoFlushes() {
        check(List.of(new ManyToManyOwner(), new ComparedOwner(), new JoinTableOwner(), new ForeignKeyOwner()),
                Map.of("a", 0), Map.of("b", 0), remove("a"), put("b", 0));
    }

    /** The value has two keys at the first flush. The removal of one key must not delete the value or its other key. */
    @Test
    public void testMoveValueWithFlushBeforeRemove() {
        check(Map.of("a", 0), Map.of("b", 0), put("b", 0), remove("a"));
    }

    @Test
    public void testRemoveOneOfTwoKeys() {
        check(List.of(new ManyToManyOwner(), new ComparedOwner(), new JoinTableOwner()),
                Map.of("a", 0, "b", 0), Map.of("b", 0), remove("a"));
    }

    /** One entity under several keys. Only a join table can store them. */
    @Test
    public void testSeveralKeys() {
        List<Owner> owners = List.of(new ManyToManyOwner(), new ComparedOwner(), new JoinTableOwner());
        checkOneFlush(owners, Map.of(), Map.of("a", 0, "b", 0), put("a", 0), put("b", 0));
        checkOneFlush(owners, Map.of("a", 0), Map.of("a", 0, "b", 0, "c", 0), put("b", 0), put("c", 0));
        checkOneFlush(owners, Map.of("a", 0, "b", 0, "c", 0), Map.of("a", 0), remove("b"), remove("c"));
        checkOneFlush(owners, Map.of("a", 0, "b", 0), Map.of(), remove("a"), remove("b"));
        check(owners, Map.of("a", 0, "b", 0, "c", 0), Map.of("a", 0, "d", 0), remove("b"), put("d", 0), remove("c"));
    }

    /** One item gets the key of another one and keeps one of its own keys. */
    @Test
    public void testRemoveOneOfTwoKeysAndReplaceAnotherValue() {
        List<Owner> owners = List.of(new ManyToManyOwner(), new ComparedOwner(), new JoinTableOwner());
        checkOneFlush(owners, Map.of("a", 0, "b", 0, "c", 1), Map.of("b", 0, "c", 0, "d", 0), remove("a"), put("c", 0), put("d", 0));
    }

    @Test
    public void testMapInEmbeddable() {
        List<Owner> owners = List.of(new EmbeddedOwner());
        checkOneFlush(owners, Map.of("a", 0), Map.of("a", 1), put("a", 1));
        checkOneFlush(owners, Map.of("a", 0), Map.of("a", 0, "b", 1), put("b", 1));
        checkOneFlush(owners, Map.of("a", 0, "b", 1), Map.of("c", 0), put("c", 0), remove("a"), remove("b"));
    }

    @Test
    public void testSwapValues() {
        checkOneFlush(Map.of("a", 0, "b", 1), Map.of("a", 1, "b", 0), put("a", 1), put("b", 0));
        checkOneFlush(Map.of("a", 0), Map.of("a", 1, "b", 0), (owner, items) -> owner.items().clear(), put("b", 0), put("a", 1));
    }

    /** The second replacement removes the moved value, which has its original key in the shared cache. */
    @Test
    public void testMoveValueAndReplaceMap() {
        check(Map.of("a", 0, "b", 1), Map.of(), (owner, items) -> owner.replace(new HashMap<>(Map.of("c", items.get(0)))),
                (owner, items) -> owner.replace(new HashMap<>()));
    }

    /** The original map is calculated from the reported changes, so each change has to be reported once. */
    @Test
    public void testReplaceValueRemoveItAndReplaceMap() {
        checkOneFlush(Map.of("a", 0), Map.of("b", 2), put("a", 1), remove("a"),
                (owner, items) -> owner.replace(new HashMap<>(Map.of("b", items.get(2)))));
    }

    /** The key of the map is an attribute of the value. */
    @Test
    public void testRemoveAndPutValueWithKeyAttribute() {
        long base = nextIds();
        emf.runInTransaction(em -> {
            NameOwner owner = new NameOwner();
            owner.id = base;
            for (String name : List.of("a", "b")) {
                Item item = new Item(base + owner.items.size());
                item.setName(name);
                em.persist(item);
                owner.items.put(name, item);
            }
            em.persist(owner);
        });
        assertEquals(Map.of("a", 0, "b", 1), readNames(base));
        emf.runInTransaction(em -> {
            NameOwner owner = em.find(NameOwner.class, base);
            owner.items.put("a", owner.items.remove("a"));
            Item item = owner.items.remove("b");
            item.setName("c");
            owner.items.put("c", item);
        });
        assertEquals("shared cache", Map.of("a", 0, "c", 1), readNames(base));
        emf.getCache().evictAll();
        assertEquals("database", Map.of("a", 0, "c", 1), readNames(base));
    }

    /** The value is moved to the key of its new name, so it is not an orphan. */
    @Test
    public void testChangeKeyAttributeWithOrphanRemoval() {
        for (boolean removeFirst : new boolean[] {true, false}) {
            long base = nextIds();
            emf.runInTransaction(em -> {
                Item item = new Item(base);
                item.setName("a");
                em.persist(item);
                NameOrphanOwner owner = new NameOrphanOwner();
                owner.id = base;
                owner.items.put("a", item);
                em.persist(owner);
            });
            emf.runInTransaction(em -> {
                Map<String, Item> items = em.find(NameOrphanOwner.class, base).items;
                Item item = items.get("a");
                item.setName("b");
                if (removeFirst) {
                    items.remove("a");
                    items.put("b", item);
                } else {
                    items.put("b", item);
                    items.remove("a");
                }
            });
            assertEquals("shared cache", Set.of("b"), readOrphanNames(base));
            emf.getCache().evictAll();
            assertEquals("database", Set.of("b"), readOrphanNames(base));
        }
    }

    private Set<String> readOrphanNames(long base) {
        return emf.callInTransaction(em -> Set.copyOf(em.find(NameOrphanOwner.class, base).items.keySet()));
    }

    /** The row of a moved value is updated once, its foreign key is not set to null in between. */
    @Test
    public void testMoveValueWithRequiredForeignKey() {
        long base = nextIds();
        emf.runInTransaction(em -> {
            RequiredOwner owner = new RequiredOwner();
            owner.id = base;
            RequiredItem item = new RequiredItem();
            item.id = base;
            owner.items.put("a", item);
            em.persist(item);
            em.persist(owner);
        });
        sql.clear();
        emf.runInTransaction(em -> {
            RequiredOwner owner = em.find(RequiredOwner.class, base);
            owner.items.put("b", owner.items.remove("a"));
        });
        assertEquals(sql.toString(), 1, sql.stream().filter(call -> call.contains("UPDATE")).count());
        assertEquals("shared cache", Set.of("b"), emf.callInTransaction(em -> Set.copyOf(em.find(RequiredOwner.class, base).items.keySet())));
        emf.getCache().evictAll();
        assertEquals("database", Set.of("b"), emf.callInTransaction(em -> Set.copyOf(em.find(RequiredOwner.class, base).items.keySet())));
    }

    /** The same entity has another key in the map of each owner. */
    @Test
    public void testSameValueInTwoMaps() {
        for (Class<? extends Owner> type : List.of(ManyToManyOwner.class, ComparedOwner.class)) {
            long base = persistTwoOwners(type);
            emf.runInTransaction(em -> {
                Item item = em.find(Item.class, base);
                em.find(type, base).items().put("a", item);
                em.find(type, base + 1).items().put("b", item);
            });
            assertTwoOwners(type, base, Map.of("a", 0), Map.of("b", 0));
            emf.runInTransaction(em -> {
                em.find(type, base).items().remove("a");
                em.find(type, base + 1).items().remove("b");
            });
            assertTwoOwners(type, base, Map.of(), Map.of());
        }
    }

    @Test
    public void testMergeDetachedOwner() {
        checkMerge(Map.of("a", 0), Map.of("a", 0, "b", 1), put("b", 1));
        checkMerge(Map.of("a", 0, "b", 1), Map.of("b", 1), remove("a"));
        checkMerge(Map.of("a", 0), Map.of("a", 1), put("a", 1));
        checkMerge(Map.of("a", 0), Map.of("b", 0), put("b", 0), remove("a"));
        checkMerge(Map.of("a", 0, "b", 1), Map.of("a", 1, "b", 0), put("a", 1), put("b", 0));
        checkMerge(Map.of("a", 0), Map.of("a", 0));
    }

    /** Runs the steps with a detached owner and merges it. */
    private void checkMerge(Map<String, Integer> before, Map<String, Integer> after, Step... steps) {
        for (Owner owner : allOwners()) {
            Class<? extends Owner> type = owner.getClass();
            String name = type.getSimpleName();
            long id = nextIds();
            persist(owner, id, before);
            assertEquals(name, before, read(receiver, type, id, id));
            List<Item> items = new ArrayList<>();
            Owner detached = emf.callInTransaction(em -> {
                items.addAll(items(em, id));
                Owner found = em.find(type, id);
                assertEquals(before.size(), found.items().size());
                return found;
            });
            for (Step step : steps) {
                step.accept(detached, items);
            }
            emf.runInTransaction(em -> em.merge(detached));
            assertResult(type, id, after);
        }
    }

    /** The detached owner is merged, and merged again with a change after a flush. */
    @Test
    public void testMergeDetachedOwnerTwice() {
        for (Owner owner : allOwners()) {
            Class<? extends Owner> type = owner.getClass();
            for (Step step : List.of(put("c", 2), remove("b"))) {
                long id = nextIds();
                persist(newOwner(type), id, Map.of("a", 0, "b", 1));
                assertEquals(Map.of("a", 0, "b", 1), read(receiver, type, id, id));
                List<Item> items = new ArrayList<>();
                Owner detached = emf.callInTransaction(em -> {
                    items.addAll(items(em, id));
                    Owner found = em.find(type, id);
                    assertEquals(2, found.items().size());
                    return found;
                });
                emf.runInTransaction(em -> {
                    em.merge(detached);
                    em.flush();
                    step.accept(detached, items);
                    em.merge(detached);
                });
                Map<String, Integer> after = new HashMap<>();
                detached.items().forEach((key, item) -> after.put(key, items.indexOf(item)));
                assertResult(type, id, after);
            }
        }
    }

    /** The map is used in two attributes, its changes have to be saved for both. */
    @Test
    public void testSameMapInTwoAttributes() {
        long base = nextIds();
        emf.runInTransaction(em -> {
            TwoMapsOwner owner = new TwoMapsOwner();
            owner.id = base;
            for (int i = 0; i < 2; i++) {
                em.persist(new Item(base + i));
            }
            owner.first.put("a", em.find(Item.class, base));
            em.persist(owner);
        });
        emf.runInTransaction(em -> {
            TwoMapsOwner owner = em.find(TwoMapsOwner.class, base);
            assertEquals(1, owner.first.size());
            owner.shareFirst();
            em.flush();
            owner.first.put("b", em.find(Item.class, base + 1));
        });
        for (String name : List.of("shared cache", "database")) {
            emf.runInTransaction(em -> {
                TwoMapsOwner owner = em.find(TwoMapsOwner.class, base);
                assertEquals(name, Set.of("a", "b"), Set.copyOf(owner.first.keySet()));
                assertEquals(name, Set.of("a", "b"), Set.copyOf(owner.second.keySet()));
            });
            emf.getCache().evictAll();
        }
    }

    /** All attributes that still have the map get its changes. */
    @Test
    public void testSameMapInThreeAttributes() {
        for (boolean replace : new boolean[] {false, true}) {
            long base = nextIds();
            emf.runInTransaction(em -> {
                for (int i = 0; i < 2; i++) {
                    em.persist(new Item(base + i));
                    TwoMapsOwner owner = new TwoMapsOwner();
                    owner.id = base + i;
                    em.persist(owner);
                }
                em.find(TwoMapsOwner.class, base).first.put("a", em.find(Item.class, base));
            });
            emf.runInTransaction(em -> {
                TwoMapsOwner owner = em.find(TwoMapsOwner.class, base);
                TwoMapsOwner other = em.find(TwoMapsOwner.class, base + 1);
                assertEquals(1, owner.first.size() + other.first.size());
                owner.shareFirst();
                other.setFirst(owner.first);
                em.flush();
                owner.first.put("b", em.find(Item.class, base + 1));
                em.flush();
                if (replace) {
                    other.setFirst(new HashMap<>());
                    em.flush();
                }
                owner.first.remove("a");
            });
            for (String name : List.of("shared cache", "database")) {
                emf.runInTransaction(em -> {
                    TwoMapsOwner owner = em.find(TwoMapsOwner.class, base);
                    assertEquals(name, Set.of("b"), Set.copyOf(owner.first.keySet()));
                    assertEquals(name, Set.of("b"), Set.copyOf(owner.second.keySet()));
                    assertEquals(name, replace ? Set.of() : Set.of("b"), Set.copyOf(em.find(TwoMapsOwner.class, base + 1).first.keySet()));
                });
                emf.getCache().evictAll();
            }
        }
    }

    /** The view of the map and its iterator are older than its use in the second attribute. */
    @Test
    public void testRemoveWithOlderViewOfSharedMap() {
        checkOlderViews(true);
    }

    @Test
    public void testRemoveWithOlderView() {
        checkOlderViews(false);
    }

    /** An iterator can predate the use of the map in a second attribute. */
    @Test
    public void testSetValueWithOlderIteratorOfSharedMap() {
        checkSharedEntryReplacement("iterator");
    }

    @Test
    public void testSetValueWithOlderViewForEach() {
        checkSharedEntryReplacement("forEach");
    }

    @Test
    public void testSetValueWithOlderViewArray() {
        checkSharedEntryReplacement("array");
    }

    private void checkSharedEntryReplacement(String view) {
        long base = nextIds();
        emf.runInTransaction(em -> {
            TwoMapsOwner owner = new TwoMapsOwner();
            owner.id = base;
            em.persist(new Item(base));
            em.persist(new Item(base + 1));
            owner.first.put("a", em.find(Item.class, base));
            em.persist(owner);
        });
        emf.runInTransaction(em -> {
            TwoMapsOwner owner = em.find(TwoMapsOwner.class, base);
            Set<Map.Entry<String, Item>> entries = owner.first.entrySet();
            Iterator<Map.Entry<String, Item>> iterator = entries.iterator();
            owner.shareFirst();
            em.flush();
            Item replacement = em.find(Item.class, base + 1);
            switch (view) {
                case "iterator" -> iterator.next().setValue(replacement);
                case "forEach" -> entries.forEach(entry -> entry.setValue(replacement));
                case "array" -> {
                    @SuppressWarnings("unchecked")
                    Map.Entry<String, Item> entry = (Map.Entry<String, Item>) entries.toArray()[0];
                    entry.setValue(replacement);
                }
                default -> throw new AssertionError(view);
            }
            assertEquals(base + 1, owner.first.get("a").id);
            assertEquals(base + 1, owner.second.get("a").id);
        });
        List<Long> actual = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
            emf.runInTransaction(em -> {
                TwoMapsOwner owner = em.find(TwoMapsOwner.class, base);
                actual.add(owner.first.get("a").id);
                actual.add(owner.second.get("a").id);
            });
            emf.getCache().evictAll();
        }
        assertEquals("first and second from cache, then first and second from database",
                List.of(base + 1, base + 1, base + 1, base + 1), actual);
    }

    private void checkOlderViews(boolean share) {
        List<Function<Map<String, Item>, Collection<?>>> views = List.of(Map::entrySet, Map::keySet, Map::values);
        List<BiPredicate<Collection<?>, Iterator<?>>> removals = List.of(
                (view, iterator) -> view.removeIf(value -> true),
                (view, iterator) -> view.retainAll(Set.of()),
                (view, iterator) -> {
                    iterator.next();
                    iterator.remove();
                    return !iterator.hasNext();
                });
        for (Function<Map<String, Item>, Collection<?>> view : views) {
            for (BiPredicate<Collection<?>, Iterator<?>> removal : removals) {
                long id = nextIds();
                emf.runInTransaction(em -> {
                    TwoMapsOwner owner = new TwoMapsOwner();
                    owner.id = id;
                    em.persist(new Item(id));
                    owner.first.put("a", em.find(Item.class, id));
                    em.persist(owner);
                });
                emf.runInTransaction(em -> {
                    TwoMapsOwner owner = em.find(TwoMapsOwner.class, id);
                    Collection<?> older = view.apply(owner.first);
                    Iterator<?> olderIterator = older.iterator();
                    if (share) {
                        owner.shareFirst();
                    }
                    em.flush();
                    assertTrue(removal.test(older, olderIterator));
                    assertEquals(Map.of(), owner.first);
                    assertEquals(Map.of(), owner.second);
                });
                for (String name : List.of("shared cache", "database")) {
                    emf.runInTransaction(em -> {
                        TwoMapsOwner owner = em.find(TwoMapsOwner.class, id);
                        assertEquals(name, Set.of(), Set.copyOf(owner.first.keySet()));
                        assertEquals(name, Set.of(), Set.copyOf(owner.second.keySet()));
                    });
                    emf.getCache().evictAll();
                }
            }
        }
    }

    /** Two owners use the same map after a flush, its changes have to be saved for both. */
    @Test
    public void testSameMapInTwoOwners() {
        for (Class<? extends Owner> type : List.of(ManyToManyOwner.class, NameOwner.class)) {
            long base = nextIds();
            emf.runInTransaction(em -> {
                for (String name : List.of("a", "b")) {
                    Item item = new Item(base + (name.equals("a") ? 0 : 1));
                    item.setName(name);
                    em.persist(item);
                }
                for (long id = base; id < base + 2; id++) {
                    Owner owner = type == NameOwner.class ? new NameOwner() : new ManyToManyOwner();
                    owner.init(id, id == base ? new HashMap<>(Map.of("a", em.find(Item.class, base))) : new HashMap<>());
                    em.persist(owner);
                }
            });
            emf.runInTransaction(em -> {
                Owner first = em.find(type, base);
                Owner second = em.find(type, base + 1);
                assertEquals(1, first.items().size() + second.items().size());
                second.replace(first.items());
                em.flush();
                second.items().put("b", em.find(Item.class, base + 1));
            });
            for (String place : List.of(", shared cache", ", database")) {
                assertEquals(type.getSimpleName() + place, Map.of("a", 0, "b", 1), read(type, base, base));
                assertEquals(type.getSimpleName() + place, Map.of("a", 0, "b", 1), read(type, base + 1, base));
                emf.getCache().evictAll();
            }
        }
    }

    /**
     * A moved value is not an orphan, also if the map has a new wrapper for it. The entity manager does not support
     * wrappers, so this uses the unit of work.
     */
    @Test
    public void testWrappedValues() {
        for (boolean replaceMap : new boolean[] {false, true}) {
            long base = nextIds();
            emf.runInTransaction(em -> {
                WrappedOwner owner = new WrappedOwner();
                owner.id = base;
                for (String key : List.of("a", "b")) {
                    WrappedItem item = new WrappedItem();
                    item.id = base + owner.items.size();
                    em.persist(item);
                    owner.items.put(key, item);
                }
                em.persist(owner);
            });
            emf.getCache().evictAll();
            UnitOfWork unitOfWork = JpaHelper.getServerSession(emf).acquireUnitOfWork();
            WrappedOwner owner = findWrappedOwner(unitOfWork, base);
            WrappedItem first = new ItemWrapper(((ItemWrapper) owner.items.get("a")).item);
            WrappedItem second = new ItemWrapper(((ItemWrapper) owner.items.get("b")).item);
            if (replaceMap) {
                owner.replace(new HashMap<>(Map.of("c", first, "b", second)));
            } else {
                owner.items.remove("a");
                owner.items.put("c", first);
            }
            unitOfWork.commit();
            for (String name : List.of("shared cache", "database")) {
                Map<String, Long> result = new HashMap<>();
                findWrappedOwner(JpaHelper.getServerSession(emf).acquireUnitOfWork(), base).items
                        .forEach((key, item) -> result.put(key, ((ItemWrapper) item).item.id - base));
                assertEquals(name, Map.of("b", 1L, "c", 0L), result);
                emf.getCache().evictAll();
            }
        }
    }

    private static WrappedOwner findWrappedOwner(UnitOfWork unitOfWork, long id) {
        ReadObjectQuery query = new ReadObjectQuery(WrappedOwner.class);
        query.setSelectionId(id);
        return (WrappedOwner) unitOfWork.executeQuery(query);
    }

    /** The managed owners are merged into themselves, the detached value is replaced by the managed one. */
    @Test
    public void testMergeDetachedValueInTwoMaps() {
        Class<ManyToManyOwner> type = ManyToManyOwner.class;
        long base = persistTwoOwners(type);
        Item detached = emf.callInTransaction(em -> em.find(Item.class, base));
        emf.runInTransaction(em -> {
            ManyToManyOwner first = em.find(type, base);
            ManyToManyOwner second = em.find(type, base + 1);
            first.items().put("a", detached);
            second.items().put("b", detached);
            em.merge(first);
            em.merge(second);
        });
        assertTwoOwners(type, base, Map.of("a", 0), Map.of("b", 0));
    }

    /** The merge replaces the detached item, the managed one gets its key too. */
    @Test
    public void testMergeManagedAndDetachedValue() {
        Class<ManyToManyOwner> type = ManyToManyOwner.class;
        long id = nextIds();
        persist(new ManyToManyOwner(), id, Map.of());
        assertEquals(Map.of(), read(receiver, type, id, id));
        Item detached = emf.callInTransaction(em -> em.find(Item.class, id));
        emf.runInTransaction(em -> {
            ManyToManyOwner owner = em.find(type, id);
            owner.items().put("a", em.find(Item.class, id));
            owner.items().put("b", detached);
            em.merge(owner);
        });
        assertResult(type, id, Map.of("a", 0, "b", 0));
    }

    /** The key of a value in the map must not have an effect on the list. */
    @Test
    public void testSameValueInMapAndList() {
        long base = nextIds();
        emf.runInTransaction(em -> {
            ListOwner owner = new ListOwner();
            owner.id = base;
            em.persist(owner);
            em.persist(new Item(base));
            em.persist(new Item(base + 1));
        });
        assertEquals(List.of(), readList(emf, base));
        assertEquals(List.of(), readList(receiver, base));
        emf.runInTransaction(em -> {
            ListOwner owner = em.find(ListOwner.class, base);
            for (int i = 0; i < 2; i++) {
                Item item = em.find(Item.class, base + i);
                owner.items.put("a", item);
                owner.list.add(item);
                em.flush();
            }
        });
        assertEquals("shared cache", List.of(0, 1), readList(emf, base));
        assertEquals("other server", List.of(0, 1), readList(receiver, base));
        emf.getCache().evictAll();
        assertEquals("database", List.of(0, 1), readList(emf, base));
    }

    /** The shared cache does not have the map yet, so the whole map is merged into it. */
    @Test
    public void testChangeMapThatIsNotInSharedCache() {
        long base = nextIds();
        emf.runInTransaction(em -> {
            ManyToManyOwner owner = new ManyToManyOwner();
            owner.init(base, new HashMap<>());
            em.persist(owner);
            em.persist(new Item(base));
            em.persist(new Item(base + 1));
        });
        emf.getCache().evictAll();
        emf.runInTransaction(em -> {
            ManyToManyOwner owner = em.find(ManyToManyOwner.class, base);
            owner.items().put("a", em.find(Item.class, base));
            em.flush();
            owner.items().put("b", em.find(Item.class, base + 1));
        });
        assertEquals("shared cache", Map.of("a", 0, "b", 1), read(ManyToManyOwner.class, base, base));
        emf.getCache().evictAll();
        assertEquals("database", Map.of("a", 0, "b", 1), read(ManyToManyOwner.class, base, base));
    }

    interface Step {
        void accept(Owner owner, List<Item> items);
    }

    private static Step put(String key, int item) {
        return (owner, items) -> owner.items().put(key, items.get(item));
    }

    private static Step remove(String key) {
        return (owner, items) -> owner.items().remove(key);
    }

    private long persistTwoOwners(Class<? extends Owner> type) {
        long base = nextIds();
        emf.runInTransaction(em -> {
            em.persist(new Item(base));
            for (long id = base; id < base + 2; id++) {
                Owner owner = type == ComparedOwner.class ? new ComparedOwner() : new ManyToManyOwner();
                owner.init(id, new HashMap<>());
                em.persist(owner);
            }
        });
        assertTwoOwners(type, base, Map.of(), Map.of());
        return base;
    }

    private void assertTwoOwners(Class<? extends Owner> type, long base, Map<String, Integer> first, Map<String, Integer> second) {
        String name = type.getSimpleName();
        assertEquals(name + ", shared cache", first, read(type, base, base));
        assertEquals(name + ", shared cache", second, read(type, base + 1, base));
        assertEquals(name + ", other server", first, read(receiver, type, base, base));
        assertEquals(name + ", other server", second, read(receiver, type, base + 1, base));
        emf.getCache().evictAll();
        assertEquals(name + ", database", first, read(type, base, base));
        assertEquals(name + ", database", second, read(type, base + 1, base));
    }

    private static List<Integer> readList(EntityManagerFactory factory, long base) {
        return factory.callInTransaction(em -> em.find(ListOwner.class, base).list.stream().map(item -> (int) (item.id - base)).toList());
    }

    private Map<String, Integer> readNames(long base) {
        return emf.callInTransaction(em -> {
            Map<String, Integer> result = new TreeMap<>();
            em.find(NameOwner.class, base).items.forEach((key, item) -> result.put(key, (int) (item.id - base)));
            return result;
        });
    }

    private static long nextIds() {
        lastId += 10;
        return lastId;
    }

    /** Runs the steps in one transaction without a flush between them. */
    private void checkOneFlush(Map<String, Integer> before, Map<String, Integer> after, Step... steps) {
        checkOneFlush(allOwners(), before, after, steps);
    }

    private void checkOneFlush(List<Owner> owners, Map<String, Integer> before, Map<String, Integer> after, Step... steps) {
        check(owners, before, after, (owner, items) -> {
            for (Step step : steps) {
                step.accept(owner, items);
            }
        });
    }

    /** Runs the steps in one transaction with a flush after each of them. The items are numbered from 0 to 3. */
    private void check(Map<String, Integer> before, Map<String, Integer> after, Step... steps) {
        check(allOwners(), before, after, steps);
    }

    private static Owner newOwner(Class<? extends Owner> type) {
        return allOwners().stream().filter(type::isInstance).findFirst().orElseThrow();
    }

    private static List<Owner> allOwners() {
        return List.of(new ManyToManyOwner(), new ComparedOwner(), new JoinTableOwner(), new ForeignKeyOwner(),
                new OrphanRemovalOwner());
    }

    private void check(List<Owner> owners, Map<String, Integer> before, Map<String, Integer> after, Step... steps) {
        for (Owner owner : owners) {
            Class<? extends Owner> type = owner.getClass();
            String name = type.getSimpleName();
            long id = nextIds();
            persist(owner, id, before);
            assertEquals(name, before, read(type, id, id));
            assertEquals(name, before, read(receiver, type, id, id));
            emf.runInTransaction(em -> {
                Owner found = em.find(type, id);
                List<Item> items = items(em, id);
                for (Step step : steps) {
                    step.accept(found, items);
                    em.flush();
                }
            });
            assertResult(type, id, after);
        }
    }

    private void persist(Owner owner, long id, Map<String, Integer> before) {
        emf.runInTransaction(em -> {
            for (int i = 0; i < 4; i++) {
                em.persist(new Item(id + i));
            }
            List<Item> items = items(em, id);
            Map<String, Item> map = new HashMap<>();
            before.forEach((key, item) -> map.put(key, items.get(item)));
            owner.init(id, map);
            em.persist(owner);
        });
    }

    private void assertResult(Class<? extends Owner> type, long id, Map<String, Integer> after) {
        String name = type.getSimpleName();
        assertTrue(name, emf.getCache().contains(type, id));
        assertEquals(name + ", shared cache", after, read(type, id, id));
        assertTrue(name, receiver.getCache().contains(type, id));
        assertEquals(name + ", other server", after, read(receiver, type, id, id));
        emf.getCache().evictAll();
        assertEquals(name + ", database", after, read(type, id, id));
    }

    private static List<Item> items(EntityManager em, long base) {
        return List.of(em.find(Item.class, base), em.find(Item.class, base + 1), em.find(Item.class, base + 2),
                em.find(Item.class, base + 3));
    }

    /** Returns the number of the item for each key. */
    private Map<String, Integer> read(Class<? extends Owner> type, long id, long base) {
        return read(emf, type, id, base);
    }

    private static Map<String, Integer> read(EntityManagerFactory factory, Class<? extends Owner> type, long id, long base) {
        return factory.callInTransaction(em -> {
            Map<String, Integer> result = new TreeMap<>();
            em.find(type, id).items().forEach((key, item) -> result.put(key, (int) (item.id - base)));
            return result;
        });
    }
}
