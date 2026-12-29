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

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.BiConsumer;

import jakarta.persistence.Access;
import jakarta.persistence.AccessType;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.ConstraintMode;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.FetchType;
import jakarta.persistence.ForeignKey;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.MapKey;
import jakarta.persistence.MapKeyColumn;
import jakarta.persistence.MapKeyJoinColumn;
import jakarta.persistence.MappedSuperclass;
import jakarta.persistence.RollbackException;
import jakarta.persistence.Version;

import org.eclipse.persistence.annotations.ChangeTracking;
import org.eclipse.persistence.annotations.ChangeTrackingType;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/**
 * What an embedded record refers to after a merge, and what is saved if it is replaced again.
 */
@RunWith(EmfRunner.class)
public class TestMergeRecordInstances {

    @Entity(name = "InstanceTarget")
    @Access(AccessType.FIELD)
    public static class Target {
        @Id
        private long id;
        private String name;

        public Target() {
        }

        Target(long id) {
            this.id = id;
            this.name = "n" + id;
        }

        @Override
        public String toString() {
            return String.valueOf(id % 100);
        }
    }

    @Embeddable
    @Access(AccessType.FIELD)
    public static class Details {
        @Column(name = "DETAILS_TEXT")
        private String text;
        @Column(name = "DETAILS_DATA")
        private byte[] data;
        @ManyToOne(fetch = FetchType.LAZY)
        @JoinColumn(name = "LAZY_ID")
        private Target lazy;

        public Details() {
        }

        Details(String text, byte[] data, Target lazy) {
            this.text = text;
            this.data = data;
            this.lazy = lazy;
        }

        void setText(String text) {
            this.text = text;
        }

        byte[] getData() {
            return data;
        }

        Target getLazy() {
            return lazy;
        }

        void setLazy(Target lazy) {
            this.lazy = lazy;
        }

        @Override
        public String toString() {
            return text + Arrays.toString(getData()) + lazy;
        }
    }

    @Embeddable
    public record Values(@Column(name = "NOTE") String note, @Column(name = "FIXED_NOTE", updatable = false) String fixed, @Column(name = "DATA") byte[] data,
            @Embedded Details details, @ManyToOne @JoinColumn(name = "REFERENCE_ID") Target reference,
            @ManyToMany @JoinTable(name = "INSTANCE_LIST", joinColumns = @JoinColumn(name = "OWNER_ID"),
                    foreignKey = @ForeignKey(ConstraintMode.NO_CONSTRAINT)) List<Target> list,
            @ManyToMany @JoinTable(name = "INSTANCE_NAMED", joinColumns = @JoinColumn(name = "OWNER_ID"),
                    foreignKey = @ForeignKey(ConstraintMode.NO_CONSTRAINT)) @MapKeyColumn(name = "NAMED_KEY") Map<String, Target> named,
            @ManyToMany(cascade = CascadeType.MERGE) @JoinTable(name = "INSTANCE_KEYED", joinColumns = @JoinColumn(name = "OWNER_ID"),
                    foreignKey = @ForeignKey(ConstraintMode.NO_CONSTRAINT)) @MapKeyJoinColumn(name = "KEYED_KEY") Map<Target, Target> keyed) {

        Values withNote(String value) {
            return new Values(value, fixed, data, details, reference, list, named, keyed);
        }

        Values withDetails(Details value) {
            return new Values(note, fixed, data, value, reference, list, named, keyed);
        }

        Values withReference(Target value) {
            return new Values(note, fixed, data, details, value, list, named, keyed);
        }

        Values withList(Target... value) {
            return new Values(note, fixed, data, details, reference, new ArrayList<>(List.of(value)), named, keyed);
        }

        Values withNamed(Map<String, Target> value) {
            return new Values(note, fixed, data, details, reference, list, new HashMap<>(value), keyed);
        }

        Values withKeyed(Target key, Target value) {
            return new Values(note, fixed, data, details, reference, list, named, new HashMap<>(Map.of(key, value)));
        }

        @Override
        public String toString() {
            return note + "," + fixed + "," + Arrays.toString(data) + "," + details + "," + reference + ","
                    + list.stream().map(Target::toString).sorted().toList() + "," + new TreeMap<>(named) + ","
                    + keyed.values().stream().map(Target::toString).sorted().toList();
        }
    }

    @MappedSuperclass
    @Access(AccessType.FIELD)
    public abstract static class Base {
        @Id
        private long id;
        @Version
        private int version;
        @Embedded
        private Values values;

        Values getValues() {
            return values;
        }

        void setValues(Values values) {
            this.values = values;
        }

        @Override
        public String toString() {
            return getValues() + " v" + version;
        }
    }

    @Entity(name = "InstanceDefault")
    @Access(AccessType.FIELD)
    public static class DefaultTracking extends Base {
    }

    @Entity(name = "InstanceObject")
    @Access(AccessType.FIELD)
    @ChangeTracking(ChangeTrackingType.OBJECT)
    public static class ObjectTracking extends Base {
    }

    @Entity(name = "InstanceDeferred")
    @Access(AccessType.FIELD)
    @ChangeTracking(ChangeTrackingType.DEFERRED)
    public static class DeferredTracking extends Base {
    }

    @Entity(name = "InstanceMaps")
    @Access(AccessType.FIELD)
    public static class Maps {
        @Id
        private long id;
        @ManyToMany
        @JoinTable(name = "INSTANCE_BY_ID")
        @MapKey
        private Map<Long, Target> byId = new HashMap<>();
        @ManyToMany
        @JoinTable(name = "INSTANCE_BY_NAME")
        @MapKey(name = "name")
        private Map<String, Target> byName = new HashMap<>();

        Map<Long, Target> getById() {
            return byId;
        }

        void setById(Map<Long, Target> byId) {
            this.byId = byId;
        }

        Map<String, Target> getByName() {
            return byName;
        }
    }

    /** The merge does not cascade to the values. */
    @Embeddable
    public record Keys(@ManyToMany @JoinTable(name = "INSTANCE_PLAIN") @MapKeyJoinColumn(name = "PLAIN_KEY") Map<Target, Target> targets) {
    }

    @Embeddable
    public record Names(@ManyToMany @JoinTable(name = "INSTANCE_NAMES") List<Target> targets) {
    }

    /** A class that has a record. */
    @Embeddable
    @Access(AccessType.FIELD)
    public static class Holder {
        @Embedded
        private Names names = new Names(new ArrayList<>());

        Names getNames() {
            return names;
        }

        void setNames(Names names) {
            this.names = names;
        }
    }

    @Entity(name = "InstancePlainKeys")
    @Access(AccessType.FIELD)
    public static class PlainKeys {
        @Id
        private long id;
        @Embedded
        private Keys keys;
        @Embedded
        private Holder holder = new Holder();

        public PlainKeys() {
        }

        PlainKeys(long id, Map<Target, Target> targets) {
            this.id = id;
            this.keys = new Keys(targets);
        }

        Keys getKeys() {
            return keys;
        }

        void setKeys(Keys keys) {
            this.keys = keys;
        }

        Holder getHolder() {
            return holder;
        }
    }

    // The key of a map can only be mapped once in a persistence unit. The units share the join tables, so these have no foreign keys.
    @Emf(name = "instanceDefault", createTables = DDLGen.DROP_CREATE,
            classes = {Maps.class, DefaultTracking.class, Base.class, Values.class, Details.class, Target.class})
    private EntityManagerFactory defaultTracking;

    @Emf(name = "instanceObject", createTables = DDLGen.DROP_CREATE,
            classes = {ObjectTracking.class, Base.class, Values.class, Details.class, Target.class})
    private EntityManagerFactory objectTracking;

    @Emf(name = "instanceDeferred", createTables = DDLGen.DROP_CREATE,
            classes = {DeferredTracking.class, Base.class, Values.class, Details.class, Target.class})
    private EntityManagerFactory deferredTracking;

    @Emf(name = "instancePlainKeys", createTables = DDLGen.DROP_CREATE, classes = {PlainKeys.class, Keys.class, Holder.class, Names.class, Target.class})
    private EntityManagerFactory plainKeys;

    private static long nextId = 1000;

    @FunctionalInterface
    private interface Check {
        void run(Unit unit) throws Exception;
    }

    /** An entity with the targets id + 1 to id + 9. It refers to 1 to 6. */
    private record Unit(EntityManagerFactory emf, Class<? extends Base> type, long id) {
        private static final String START = "a,f,[1],t[2]1,2,[3],{A=4},[6]";

        void create() throws ReflectiveOperationException {
            Base entity = type.getConstructor().newInstance();
            entity.id = id;
            emf.runInTransaction(em -> {
                for (int i = 1; i < 10; i++) {
                    em.persist(new Target(id + i));
                }
                entity.setValues(new Values("a", "f", new byte[] {1}, new Details("t", new byte[] {2}, target(em, 1)), target(em, 2),
                        List.of(target(em, 3)), Map.of("A", target(em, 4)), Map.of(target(em, 5), target(em, 6))));
                em.persist(entity);
            });
            emf.getCache().evictAll();
        }

        Base find(EntityManager em) {
            Base entity = em.find(type, id);
            // Load what is lazy.
            entity.toString();
            return entity;
        }

        Base detached() {
            return emf.callInTransaction(this::find);
        }

        Target target(EntityManager em, int number) {
            return em.find(Target.class, id + number);
        }

        void change(BiConsumer<EntityManager, Base> change) {
            emf.runInTransaction(em -> change.accept(em, find(em)));
        }

        void checkStored(String expected) {
            assertEquals(type.getSimpleName() + " shared cache", expected, detached().toString());
            emf.getCache().evictAll();
            assertEquals(type.getSimpleName() + " database", expected, detached().toString());
        }
    }

    private void forAll(Check check) throws Exception {
        Map<Class<? extends Base>, EntityManagerFactory> units = new LinkedHashMap<>();
        units.put(DefaultTracking.class, defaultTracking);
        units.put(ObjectTracking.class, objectTracking);
        units.put(DeferredTracking.class, deferredTracking);
        for (Map.Entry<Class<? extends Base>, EntityManagerFactory> entry : units.entrySet()) {
            Unit unit = new Unit(entry.getValue(), entry.getKey(), nextId += 100);
            unit.create();
            check.run(unit);
        }
    }

    @Test
    public void testChangedCollectionReplaced() throws Exception {
        forAll(unit -> {
            unit.change((em, managed) -> {
                Values original = managed.getValues();
                original.list().add(unit.target(em, 7));
                managed.setValues(original.withList(unit.target(em, 3)));
            });
            unit.checkStored(Unit.START + " v" + unit.detached().version);
            unit.change((em, managed) -> {
                Values original = managed.getValues();
                original.list().add(unit.target(em, 7));
                managed.setValues(original.withList(unit.target(em, 8)));
                managed.setValues(original.withList(unit.target(em, 3), unit.target(em, 9)));
            });
            unit.checkStored("a,f,[1],t[2]1,2,[3, 9],{A=4},[6] v" + unit.detached().version);
        });
    }

    @Test
    public void testChangedMapReplaced() throws Exception {
        forAll(unit -> {
            unit.change((em, managed) -> {
                Values original = managed.getValues();
                original.named().put("B", unit.target(em, 7));
                managed.setValues(original.withNamed(Map.of("A", unit.target(em, 4), "C", unit.target(em, 8))));
            });
            unit.checkStored("a,f,[1],t[2]1,2,[3],{A=4, C=8},[6] v" + unit.detached().version);
            unit.change((em, managed) -> {
                Values original = managed.getValues();
                original.named().put("A", unit.target(em, 7));
                managed.setValues(original.withNamed(Map.of("A", unit.target(em, 9))));
            });
            unit.checkStored("a,f,[1],t[2]1,2,[3],{A=9},[6] v" + unit.detached().version);
        });
    }

    /** The class embeddable changes while the entity refers to another record. */
    @Test
    public void testChangedDetailsReused() throws Exception {
        forAll(unit -> {
            unit.change((em, managed) -> {
                Values original = managed.getValues();
                managed.setValues(original.withDetails(new Details("x", null, null)));
                original.details().setText("changed");
                managed.setValues(original);
            });
            unit.checkStored("a,f,[1],changed[2]1,2,[3],{A=4},[6] v2");
            unit.change((em, managed) -> {
                Values original = managed.getValues();
                original.details().setText("before");
                managed.setValues(original.withDetails(new Details("x", null, null)));
                managed.setValues(original.withNote("b"));
                managed.setValues(original.withNote("c"));
            });
            unit.checkStored("c,f,[1],before[2]1,2,[3],{A=4},[6] v3");
        });
    }

    /** Both maps have the same object with their own keys. */
    @Test
    public void testChangedMapOfEntityReplaced() {
        long id = nextId += 100;
        defaultTracking.runInTransaction(em -> {
            Maps entity = new Maps();
            entity.id = id;
            em.persist(entity);
            em.persist(new Target(id + 1));
        });
        defaultTracking.runInTransaction(em -> {
            Maps managed = em.find(Maps.class, id);
            Target target = em.find(Target.class, id + 1);
            managed.getById().put(target.id, target);
            managed.getByName().put(target.name, target);
            managed.setById(new HashMap<>(managed.getById()));
        });
        defaultTracking.getCache().evictAll();
        defaultTracking.runInTransaction(em -> {
            Maps managed = em.find(Maps.class, id);
            assertEquals(1, managed.getById().size());
            assertEquals(1, managed.getByName().size());
        });
    }

    /** Object change tracking does not notice this. */
    @Test
    public void testCollectionChangedInPlace() throws Exception {
        for (Unit unit : List.of(new Unit(defaultTracking, DefaultTracking.class, nextId += 100), new Unit(deferredTracking, DeferredTracking.class, nextId += 100))) {
            unit.create();
            unit.change((em, managed) -> {
                managed.getValues().list().add(unit.target(em, 7));
                managed.getValues().named().put("A", unit.target(em, 8));
            });
            unit.checkStored("a,f,[1],t[2]1,2,[3, 7],{A=8},[6] v" + unit.detached().version);
        }
    }

    /** The collection of the new record changes back to what the database has. */
    @Test
    public void testCollectionChangeUndoneInNewRecord() throws Exception {
        forAll(unit -> {
            unit.change((em, managed) -> {
                Target added = unit.target(em, 7);
                managed.getValues().list().add(added);
                managed.setValues(managed.getValues().withList(managed.getValues().list().toArray(Target[]::new)));
                managed.getValues().list().remove(added);
            });
            unit.checkStored(Unit.START + " v" + unit.detached().version);
            unit.change((em, managed) -> {
                Target removed = unit.target(em, 3);
                managed.getValues().list().remove(removed);
                managed.setValues(managed.getValues().withList());
                managed.getValues().list().add(removed);
            });
            unit.checkStored(Unit.START + " v" + unit.detached().version);
            unit.change((em, managed) -> {
                managed.getValues().named().put("B", unit.target(em, 7));
                managed.setValues(managed.getValues().withNamed(managed.getValues().named()));
                managed.getValues().named().remove("B");
            });
            unit.checkStored(Unit.START + " v" + unit.detached().version);
            unit.change((em, managed) -> {
                Target removed = managed.getValues().named().remove("A");
                managed.setValues(managed.getValues().withNamed(Map.of()));
                managed.getValues().named().put("A", removed);
            });
            unit.checkStored(Unit.START + " v" + unit.detached().version);
            unit.change((em, managed) -> {
                Target added = unit.target(em, 7);
                managed.getValues().list().add(added);
                managed.getValues().named().put("B", added);
                managed.setValues(managed.getValues().withNote("b"));
                managed.setValues(managed.getValues().withList(managed.getValues().list().toArray(Target[]::new)).withNamed(managed.getValues().named()));
                managed.getValues().list().remove(added);
                managed.getValues().named().remove("B");
            });
            unit.checkStored("b" + Unit.START.substring(1) + " v" + unit.detached().version);
        });
    }

    /** The list of a record in a class embeddable changes, with and without a new record. */
    @Test
    public void testCollectionInClassEmbeddable() {
        long id = nextId += 100;
        plainKeys.runInTransaction(em -> {
            em.persist(new Target(id + 1));
            em.persist(new Target(id + 2));
            em.persist(new PlainKeys(id, new HashMap<>()));
        });
        plainKeys.runInTransaction(em -> em.find(PlainKeys.class, id).getHolder().getNames().targets().add(em.find(Target.class, id + 1)));
        checkNames(id, "[1]");
        plainKeys.runInTransaction(em -> em.find(PlainKeys.class, id).getHolder().getNames().targets().add(em.find(Target.class, id + 2)));
        checkNames(id, "[1, 2]");
        plainKeys.runInTransaction(em -> {
            Holder holder = em.find(PlainKeys.class, id).getHolder();
            Target removed = em.find(Target.class, id + 2);
            holder.getNames().targets().remove(removed);
            holder.setNames(new Names(holder.getNames().targets()));
            holder.getNames().targets().add(removed);
        });
        checkNames(id, "[1, 2]");
    }

    private void checkNames(long id, String expected) {
        plainKeys.getCache().evictAll();
        assertEquals(expected, plainKeys.callInTransaction(em ->
                em.find(PlainKeys.class, id).getHolder().getNames().targets().stream().map(Target::toString).sorted().toList().toString()));
    }

    /** The key exists, only the value is new. */
    @Test
    public void testExistingKeyOfNewValueIsManaged() {
        long id = nextId += 100;
        plainKeys.runInTransaction(em -> {
            for (int i = 1; i < 3; i++) {
                em.persist(new Target(id + i));
            }
            em.persist(new PlainKeys(id, new HashMap<>(Map.of(em.find(Target.class, id + 1), em.find(Target.class, id + 2)))));
        });
        PlainKeys detached = plainKeys.callInTransaction(em -> {
            PlainKeys owner = em.find(PlainKeys.class, id);
            owner.getKeys().targets().size();
            return owner;
        });
        Target value = new Target(id + 3);
        detached.setKeys(new Keys(new HashMap<>(Map.of(detached.getKeys().targets().keySet().iterator().next(), value))));
        plainKeys.runInTransaction(em -> {
            Map<Target, Target> merged = em.merge(detached).getKeys().targets();
            assertSame(em.find(Target.class, id + 1), merged.keySet().iterator().next());
            assertSame(value, merged.values().iterator().next());
            em.persist(value);
        });
        // An embeddable reads the keys of such a map wrongly, so this checks the row.
        Object[] row = plainKeys.callInTransaction(em ->
                (Object[]) em.createNativeQuery("SELECT PLAIN_KEY, TARGETS_ID FROM INSTANCE_PLAIN WHERE INSTANCEPLAINKEYS_ID = " + id).getSingleResult());
        assertEquals(List.of(id + 1, value.id), List.of(row));
    }

    /** The working copy must not share the holder of the lazy reference with what it is compared with. */
    @Test
    public void testReferenceChangedAfterMerge() throws Exception {
        Unit unit = new Unit(deferredTracking, DeferredTracking.class, nextId += 100);
        unit.create();
        Base detached = unit.detached();
        unit.change((em, managed) -> {
            em.merge(detached);
            managed.getValues().details().setLazy(unit.target(em, 9));
        });
        unit.checkStored("a,f,[1],t[2]9,2,[3],{A=4},[6] v2");
    }

    /** Nobody has loaded the lazy reference before it is changed. */
    @Test
    public void testUnloadedReferenceChangedAfterMerge() throws Exception {
        for (String note : new String[] {"a", "b"}) {
            for (String before : new String[] {"", "evict", "evict, find"}) {
                Unit unit = new Unit(deferredTracking, DeferredTracking.class, nextId += 100);
                unit.create();
                Base detached = unit.emf.callInTransaction(em -> em.find(unit.type, unit.id));
                detached.setValues(detached.getValues().withNote(note));
                if (before.startsWith("evict")) {
                    unit.emf.getCache().evictAll();
                }
                unit.emf.runInTransaction(em -> {
                    Base managed = before.endsWith("find") ? em.find(unit.type, unit.id) : null;
                    Base merged = em.merge(detached);
                    assertTrue(managed == null || managed == merged);
                    merged.getValues().details().setLazy(unit.target(em, 9));
                });
                unit.checkStored(note + ",f,[1],t[2]9,2,[3],{A=4},[6] v2");
            }
        }
    }

    /** Nobody has loaded the list before it is changed. */
    @Test
    public void testUnloadedListChangedAfterMerge() throws Exception {
        forAll(unit -> {
            Base detached = unit.emf.callInTransaction(em -> em.find(unit.type, unit.id));
            detached.setValues(detached.getValues().withNote("b"));
            unit.emf.runInTransaction(em -> {
                Base merged = em.merge(detached);
                merged.getValues().list().add(unit.target(em, 7));
                merged.getValues().list().remove(unit.target(em, 3));
            });
            unit.checkStored("b,f,[1],t[2]1,2,[7],{A=4},[6] v" + unit.detached().version);
        });
    }

    /** The detached entity has the lazy reference loaded, the managed one does not. */
    @Test
    public void testUnchangedWithoutLoadedReference() throws Exception {
        forAll(unit -> {
            Base detached = unit.detached();
            unit.emf.getCache().evictAll();
            unit.emf.runInTransaction(em -> {
                em.find(unit.type, unit.id);
                em.merge(detached);
            });
            unit.checkStored(Unit.START + " v1");
        });
        for (boolean flush : new boolean[] {false, true}) {
            Unit unit = new Unit(deferredTracking, DeferredTracking.class, nextId += 100);
            unit.create();
            Base detached = unit.detached();
            unit.emf.getCache().evictAll();
            unit.emf.runInTransaction(em -> {
                Base managed = em.find(unit.type, unit.id);
                em.merge(detached);
                if (flush) {
                    em.flush();
                }
                managed.getValues().details().setLazy(unit.target(em, 9));
            });
            unit.checkStored("a,f,[1],t[2]9,2,[3],{A=4},[6] v2");
        }
    }

    /** The working copy must not share an array with what it is compared with. */
    @Test
    public void testArrayChangedAfterMerge() throws Exception {
        for (boolean loaded : new boolean[] {false, true}) {
            for (boolean flush : new boolean[] {false, true}) {
                Unit unit = new Unit(deferredTracking, DeferredTracking.class, nextId += 100);
                unit.create();
                Base detached = unit.detached();
                unit.emf.getCache().evictAll();
                unit.emf.runInTransaction(em -> {
                    Base managed = loaded ? unit.find(em) : em.find(unit.type, unit.id);
                    em.merge(detached);
                    em.merge(detached);
                    if (flush) {
                        em.flush();
                    }
                    managed.getValues().data()[0] = 8;
                    managed.getValues().details().getData()[0] = 9;
                });
                unit.checkStored("a,f,[8],t[9]1,2,[3],{A=4},[6] v2");
            }
        }
    }

    /** What changed is written again, but not the ones that are read-only, or not loaded. */
    @Test
    public void testReplacedTwiceKeepsOtherValues() throws Exception {
        forAll(unit -> {
            unit.emf.runInTransaction(em -> {
                Base managed = em.find(unit.type, unit.id);
                Values original = managed.getValues();
                Values changed = new Values("b", "ignored", original.data(), original.details(), original.reference(), original.list(), original.named(), original.keyed());
                managed.setValues(changed);
                managed.setValues(changed.withNote("c"));
            });
            unit.emf.getCache().evictAll();
            unit.checkStored("c,f,[1],t[2]1,2,[3],{A=4},[6] v2");
        });
    }

    @Test
    public void testArraysAreCopied() throws Exception {
        forAll(unit -> {
            Base detached = unit.detached();
            detached.setValues(detached.getValues().withNote("b"));
            unit.emf.runInTransaction(em -> {
                Values merged = em.merge(detached).getValues();
                assertNotSame(detached.getValues().data(), merged.data());
                assertNotSame(detached.getValues().details().getData(), merged.details().getData());
                detached.getValues().data()[0] = 9;
                detached.getValues().details().getData()[0] = 9;
            });
            unit.checkStored("b,f,[1],t[2]1,2,[3],{A=4},[6] v2");
        });
    }

    /** The replaced record is equal, but it refers to an entity that was detached. */
    @Test
    public void testDetachedTargetsAreReplaced() throws Exception {
        forAll(unit -> {
            Base detached = unit.detached();
            unit.emf.runInTransaction(em -> {
                Values managed = unit.find(em).getValues();
                List.of(managed.reference(), managed.list().get(0), managed.named().get("A"), managed.keyed().keySet().iterator().next(),
                        managed.keyed().values().iterator().next()).forEach(em::detach);
                Values merged = em.merge(detached).getValues();
                assertSame(unit.target(em, 1), merged.details().getLazy());
                assertSame(unit.target(em, 2), merged.reference());
                assertSame(unit.target(em, 3), merged.list().get(0));
                assertSame(unit.target(em, 4), merged.named().get("A"));
                Target key = merged.keyed().keySet().iterator().next();
                assertSame(em.find(Target.class, key.id), key);
                assertSame(unit.target(em, 6), merged.keyed().values().iterator().next());
            });
            unit.checkStored(Unit.START + " v1");
        });
    }

    @Test
    public void testChangedMapKeys() throws Exception {
        forAll(unit -> {
            Base detached = unit.detached();
            unit.emf.runInTransaction(em -> {
                detached.setValues(detached.getValues().withNamed(Map.of("C", unit.target(em, 4))).withKeyed(unit.target(em, 7), unit.target(em, 6)));
                Values merged = em.merge(detached).getValues();
                assertEquals("C", merged.named().keySet().iterator().next());
                assertSame(unit.target(em, 7), merged.keyed().keySet().iterator().next());
            });
        });
    }

    /** The cascade is for the values of a map. */
    @Test
    public void testNewMapKeyIsNotInserted() throws Exception {
        forAll(unit -> {
            Base detached = unit.detached();
            Target key = new Target(unit.id + 50);
            detached.setValues(detached.getValues().withKeyed(key, new Target(unit.id + 8)));
            assertThrows(RollbackException.class, () -> unit.emf.runInTransaction(em -> em.merge(detached)));
            assertNull(unit.emf.callInTransaction(em -> em.find(Target.class, key.id)));
            unit.checkStored(Unit.START + " v1");
            unit.emf.runInTransaction(em -> {
                Values merged = em.merge(detached).getValues();
                assertSame(key, merged.keyed().keySet().iterator().next());
                em.persist(key);
            });
            unit.checkStored("a,f,[1],t[2]1,2,[3],{A=4},[8] v" + unit.detached().version);
            assertEquals(List.of(key.id), unit.emf.callInTransaction(em -> em.createNativeQuery("SELECT KEYED_KEY FROM INSTANCE_KEYED WHERE OWNER_ID = " + unit.id)
                    .getResultList()));
        });
    }

    /** The merge ignores the new entity in the class embeddable if the entity tracks its changes, the flush would not find it. */
    @Test
    public void testNewTargetPersistedAfterMerge() throws Exception {
        forAll(unit -> {
            Base detached = unit.detached();
            Target lazy = new Target(unit.id + 51);
            Target reference = new Target(unit.id + 52);
            Target element = new Target(unit.id + 53);
            detached.setValues(detached.getValues().withDetails(new Details("t", null, lazy)).withReference(reference).withList(element));
            unit.emf.runInTransaction(em -> {
                em.merge(detached);
                List.of(lazy, reference, element).forEach(em::persist);
            });
            unit.checkStored("a,f,[1],tnull" + (unit.type == DeferredTracking.class ? "51" : "1") + ",52,[53],{A=4},[6] v2");
        });
    }
}
