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
import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

import jakarta.persistence.Access;
import jakarta.persistence.AccessType;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.MappedSuperclass;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.RollbackException;
import jakarta.persistence.TypedQuery;
import jakarta.persistence.Version;

import org.eclipse.persistence.annotations.ChangeTracking;
import org.eclipse.persistence.annotations.ChangeTrackingType;
import org.eclipse.persistence.config.QueryHints;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.queries.FetchGroup;
import org.eclipse.persistence.sessions.server.ServerSession;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/**
 * The merge of a detached entity has to save an embedded attribute that is null, or that is a record, also if a woven
 * entity tracks its changes.
 */
@RunWith(EmfRunner.class)
public class TestMergeEmbeddable {

    @Embeddable
    @Access(AccessType.FIELD)
    public static class Address {
        @Column(name = "CITY")
        private String city;
        @Embedded
        private Position position;
        @Embedded
        private Zone zone;

        public Address() {
        }

        Address(String city, Position position, Zone zone) {
            this.city = city;
            this.position = position;
            this.zone = zone;
        }

        void setCity(String city) {
            this.city = city;
        }

        void setPosition(Position position) {
            this.position = position;
        }

        void setZone(Zone zone) {
            this.zone = zone;
        }

        @Override
        public String toString() {
            return city + "," + position + "," + zone;
        }
    }

    @Embeddable
    @Access(AccessType.FIELD)
    public static class Position {
        @Column(name = "POS")
        private Integer value;

        public Position() {
        }

        Position(Integer value) {
            this.value = value;
        }

        @Override
        public String toString() {
            return "p" + value;
        }
    }

    @Embeddable
    public record Zone(@Column(name = "ZONE_NAME") String name) {
        @Override
        public String toString() {
            return "z" + name;
        }
    }

    @Embeddable
    public record Price(@Column(name = "AMOUNT") Integer amount, @Embedded Unit unit) {
        @Override
        public String toString() {
            return amount + "," + unit;
        }
    }

    @Embeddable
    public record Unit(@Column(name = "UNIT_NAME") String name) {
        @Override
        public String toString() {
            return "u" + name;
        }
    }

    @MappedSuperclass
    @Access(AccessType.FIELD)
    public abstract static class Base {
        @Id
        private long id;
        @Version
        private int version;
        private int plain;
        @Embedded
        private Address address;
        @Embedded
        private Price price;

        void setId(long id) {
            this.id = id;
        }

        void setPlain(int plain) {
            this.plain = plain;
        }

        Address getAddress() {
            return address;
        }

        void setAddress(Address address) {
            this.address = address;
        }

        void setPrice(Price price) {
            this.price = price;
        }

        @Override
        public String toString() {
            return address + " " + price + " " + plain + " v" + version;
        }
    }

    @Entity(name = "MergeDefault")
    @Access(AccessType.FIELD)
    public static class DefaultTracking extends Base {
    }

    @Entity(name = "MergeAttribute")
    @Access(AccessType.FIELD)
    @ChangeTracking(ChangeTrackingType.ATTRIBUTE)
    public static class AttributeTracking extends Base {
    }

    @Entity(name = "MergeObject")
    @Access(AccessType.FIELD)
    @ChangeTracking(ChangeTrackingType.OBJECT)
    public static class ObjectTracking extends Base {
    }

    @Entity(name = "MergeDeferred")
    @Access(AccessType.FIELD)
    @ChangeTracking(ChangeTrackingType.DEFERRED)
    public static class DeferredTracking extends Base {
    }

    @Entity(name = "MergeProperty")
    @Access(AccessType.PROPERTY)
    public static class WithProperties {
        private long id;
        private int version;
        private Position position;
        private Zone zone;

        @Id
        public long getId() {
            return id;
        }

        public void setId(long id) {
            this.id = id;
        }

        @Version
        public int getVersion() {
            return version;
        }

        public void setVersion(int version) {
            this.version = version;
        }

        @Embedded
        public Position getPosition() {
            return position;
        }

        public void setPosition(Position position) {
            this.position = position;
        }

        @Embedded
        public Zone getZone() {
            return zone;
        }

        public void setZone(Zone zone) {
            this.zone = zone;
        }

        @Override
        public String toString() {
            return getPosition() + " " + getZone() + " v" + getVersion();
        }
    }

    @Entity(name = "MergeTarget")
    @Access(AccessType.FIELD)
    public static class Target implements Serializable {
        @Id
        private long id;
        private String name;

        public Target() {
        }

        Target(long id) {
            this.id = id;
        }

        void setName(String name) {
            this.name = name;
        }
    }

    @Embeddable
    public record Link(@Column(name = "NOTE") String note, @ManyToOne Target target) {
        @Override
        public String toString() {
            return note + "," + (target == null ? null : target.id);
        }
    }

    @Embeddable
    @Access(AccessType.FIELD)
    public static class Details implements Serializable {
        @Column(name = "DETAILS_TEXT")
        private String text;
        @ManyToOne(fetch = FetchType.LAZY)
        @JoinColumn(name = "LAZY_ID")
        private Target lazy;

        void setText(String text) {
            this.text = text;
        }

        void setLazy(Target lazy) {
            this.lazy = lazy;
        }

        Target getLazy() {
            return lazy;
        }
    }

    @Embeddable
    public record Relations(@Column(name = "REL_NOTE") String note, @Embedded Details details,
            @ManyToOne(cascade = CascadeType.MERGE) @JoinColumn(name = "CASCADED_ID") Target cascaded,
            @OneToMany @JoinTable(name = "MERGE_REL_LIST") List<Target> list) implements Serializable {
        Relations withNote(String value) {
            return new Relations(value, details, cascaded, list);
        }
    }

    @Entity(name = "MergeRelated")
    @Access(AccessType.FIELD)
    public static class Related implements Serializable {
        @Id
        private long id;
        @Version
        private int version;
        @Embedded
        private Relations relations;
        // Merged after the record.
        @OneToMany(cascade = CascadeType.ALL)
        @JoinTable(name = "MERGE_OWNED_LIST")
        private List<Target> owned = new ArrayList<>();

        void own(Target target) {
            this.owned.add(target);
        }

        void setRelations(Relations relations) {
            this.relations = relations;
        }

        @Override
        public String toString() {
            return relations.note + "," + relations.details.text + "," + name(relations.details.getLazy()) + "," + name(relations.cascaded)
                    + "," + relations.list.stream().map(TestMergeEmbeddable::name).sorted().toList() + " v" + version;
        }
    }

    @Embeddable
    public record Wrapper(@Column(name = "WRAPPER_NOTE") String note, @Embedded Details details) {
    }

    @Entity(name = "MergeWrapped")
    @Access(AccessType.FIELD)
    @ChangeTracking(ChangeTrackingType.DEFERRED)
    public static class DeferredWrapped {
        @Id
        private long id;
        @Version
        private int version;
        @Embedded
        private Wrapper wrapper;

        void setWrapper(Wrapper wrapper) {
            this.wrapper = wrapper;
        }

        @Override
        public String toString() {
            return wrapper.note + "," + wrapper.details.text + "," + name(wrapper.details.getLazy()) + " v" + version;
        }
    }

    /** Has no id until it is inserted. */
    @Entity(name = "MergeGenerated")
    @Access(AccessType.FIELD)
    public static class Generated {
        @Id
        @GeneratedValue(strategy = GenerationType.IDENTITY)
        private Long id;
        private String name;

        public Generated() {
        }

        Generated(String name) {
            this.name = name;
        }
    }

    @Embeddable
    public record GeneratedLinks(@ManyToOne Generated one,
            @ManyToMany @OrderColumn(name = "POS") @JoinTable(name = "MERGE_GENERATED_LIST") List<Generated> list) {
    }

    /** A class embeddable with a record. */
    @Embeddable
    @Access(AccessType.FIELD)
    public static class Holder {
        @Embedded
        private Link link;

        void setLink(Link link) {
            this.link = link;
        }
    }

    @Entity(name = "MergeGeneratedOwner")
    @Access(AccessType.FIELD)
    public static class GeneratedOwner {
        @Id
        private long id;
        @Version
        private int version;
        @Embedded
        private GeneratedLinks links;
        @Embedded
        private Holder holder;

        void setLinks(GeneratedLinks links) {
            this.links = links;
        }

        @Override
        public String toString() {
            return (links.one == null ? null : links.one.name) + "," + links.list.stream().map(entity -> entity.name).toList()
                    + "," + holder.link.note + "," + name(holder.link.target) + " v" + version;
        }
    }

    private static String name(Target target) {
        return target == null ? null : target.id + target.name;
    }

    @Embeddable
    public record Key(@Column(name = "KEY_A") int a, @Column(name = "KEY_B") int b) {
    }

    @Entity(name = "MergeLinked")
    @Access(AccessType.FIELD)
    public static class Linked {
        @EmbeddedId
        private Key key;
        @Version
        private int version;
        @Embedded
        private Link link;

        void setKey(Key key) {
            this.key = key;
        }

        void setLink(Link link) {
            this.link = link;
        }

        @Override
        public String toString() {
            return link + " v" + version;
        }
    }

    @Emf(name = "mergeEmbeddable", createTables = DDLGen.DROP_CREATE,
            classes = {DefaultTracking.class, AttributeTracking.class, ObjectTracking.class, DeferredTracking.class,
                    WithProperties.class, Target.class, Linked.class, Base.class, Address.class, Position.class, Zone.class,
                    Price.class, Unit.class, Link.class, Key.class, Related.class, Relations.class, Details.class,
                    DeferredWrapped.class, Wrapper.class, Generated.class, GeneratedOwner.class, GeneratedLinks.class,
                    Holder.class})
    private EntityManagerFactory emf;

    @Test
    public void testDefaultTracking() {
        assertTrue("not woven", emf.unwrap(ServerSession.class).getDescriptor(DefaultTracking.class)
                .getObjectChangePolicy().isAttributeChangeTrackingPolicy());
        checkAll(DefaultTracking.class);
    }

    @Test
    public void testAttributeTracking() {
        checkAll(AttributeTracking.class);
    }

    @Test
    public void testObjectTracking() {
        checkAll(ObjectTracking.class);
    }

    @Test
    public void testDeferredTracking() {
        checkAll(DeferredTracking.class);
    }

    private void checkAll(Class<? extends Base> type) {
        check(type, entity -> { }, "c,p1,z1 1,u1 0 v1");
        check(type, entity -> entity.setAddress(null), "null 1,u1 0 v2");
        check(type, entity -> entity.setPrice(null), "c,p1,z1 null 0 v2");
        check(type, entity -> entity.setPrice(new Price(1, new Unit("1"))), "c,p1,z1 1,u1 0 v1");
        check(type, entity -> entity.setPrice(new Price(2, new Unit("1"))), "c,p1,z1 2,u1 0 v2");
        check(type, entity -> entity.setPrice(new Price(1, new Unit("2"))), "c,p1,z1 1,u2 0 v2");
        check(type, entity -> entity.setPrice(new Price(1, null)), "c,p1,z1 1,null 0 v2");
        check(type, entity -> entity.getAddress().setPosition(null), "c,null,z1 1,u1 0 v2");
        if (type != ObjectTracking.class) {
            // Object change tracking does not support changes of an embeddable in an embeddable.
            check(type, entity -> entity.getAddress().setPosition(new Position(2)), "c,p2,z1 1,u1 0 v2");
        }
        check(type, entity -> entity.getAddress().setZone(null), "c,p1,null 1,u1 0 v2");
        check(type, entity -> entity.getAddress().setZone(new Zone("2")), "c,p1,z2 1,u1 0 v2");
        check(type, entity -> entity.setAddress(new Address("d", null, new Zone("2"))), "d,null,z2 1,u1 0 v2");
        check(type, entity -> {
            entity.setAddress(null);
            entity.setPrice(null);
            entity.setPlain(5);
        }, "null null 5 v2");
    }

    private static Base create(Class<? extends Base> type, long id) {
        try {
            Base entity = type.getConstructor().newInstance();
            entity.setId(id);
            return entity;
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private long nextId = 1;

    private void check(Class<? extends Base> type, Consumer<Base> change, String expected) {
        for (boolean isLoaded : new boolean[] {false, true}) {
            long id = nextId++;
            Base entity = create(type, id);
            entity.setAddress(new Address("c", new Position(1), new Zone("1")));
            entity.setPrice(new Price(1, new Unit("1")));
            emf.runInTransaction(em -> em.persist(entity));
            merge(type, id, change, isLoaded);
            checkStored(type, id, expected);
        }
    }

    private <T> void merge(Class<T> type, Object id, Consumer<? super T> change, boolean isLoaded) {
        T detached = emf.callInTransaction(em -> em.find(type, id));
        change.accept(detached);
        emf.runInTransaction(em -> {
            if (isLoaded) {
                em.find(type, id);
            }
            em.merge(detached);
        });
    }

    private void checkStored(Class<?> type, Object id, String expected) {
        assertEquals("shared cache", expected, emf.callInTransaction(em -> em.find(type, id).toString()));
        emf.getCache().evictAll();
        assertEquals("database", expected, emf.callInTransaction(em -> em.find(type, id).toString()));
    }

    @Test
    public void testNullToValue() {
        for (Class<? extends Base> type : List.of(DefaultTracking.class, ObjectTracking.class, DeferredTracking.class)) {
            emf.runInTransaction(em -> em.persist(create(type, 1000)));
            checkStored(type, 1000L, "null null 0 v1");
            merge(type, 1000L, entity -> entity.setPrice(new Price(3, null)), true);
            checkStored(type, 1000L, "null 3,null 0 v2");
            merge(type, 1000L, entity -> entity.setAddress(new Address(null, null, new Zone("4"))), false);
            checkStored(type, 1000L, "null,null,z4 3,null 0 v3");
        }
    }

    @Test
    public void testPropertyAccess() {
        WithProperties entity = new WithProperties();
        entity.setId(1);
        entity.setPosition(new Position(1));
        entity.setZone(new Zone("1"));
        emf.runInTransaction(em -> em.persist(entity));
        merge(WithProperties.class, 1L, found -> { }, true);
        checkStored(WithProperties.class, 1L, "p1 z1 v1");
        merge(WithProperties.class, 1L, found -> found.setZone(new Zone("2")), true);
        checkStored(WithProperties.class, 1L, "p1 z2 v2");
        merge(WithProperties.class, 1L, found -> found.setPosition(null), false);
        checkStored(WithProperties.class, 1L, "null z2 v3");
        merge(WithProperties.class, 1L, found -> found.setZone(null), false);
        checkStored(WithProperties.class, 1L, "null null v4");
    }

    /** The merged entity stays managed, later changes count from there. */
    @Test
    public void testChangeAfterMerge() {
        Base entity = create(DefaultTracking.class, 2000);
        entity.setAddress(new Address("c", new Position(1), new Zone("1")));
        entity.setPrice(new Price(1, new Unit("1")));
        emf.runInTransaction(em -> em.persist(entity));
        Base detached = emf.callInTransaction(em -> em.find(DefaultTracking.class, 2000L));
        detached.setAddress(null);
        detached.setPrice(null);
        emf.runInTransaction(em -> {
            Base merged = em.merge(detached);
            em.flush();
            merged.setAddress(new Address("e", new Position(5), null));
            merged.getAddress().setCity("f");
            merged.setPrice(new Price(5, null));
        });
        checkStored(DefaultTracking.class, 2000L, "f,p5,null 5,null 0 v3");
        Base again = emf.callInTransaction(em -> em.find(DefaultTracking.class, 2000L));
        again.setPrice(null);
        emf.runInTransaction(em -> em.merge(again).setPrice(new Price(6, null)));
        checkStored(DefaultTracking.class, 2000L, "f,p5,null 6,null 0 v4");
    }

    /** A refresh replaces the values, too, but it is not a change. */
    @Test
    public void testRefresh() {
        Base entity = create(DefaultTracking.class, 3000);
        entity.setPrice(new Price(1, new Unit("1")));
        emf.runInTransaction(em -> em.persist(entity));
        emf.runInTransaction(em -> {
            Base found = em.find(DefaultTracking.class, 3000L);
            found.setPrice(new Price(2, null));
            found.setAddress(new Address("x", null, null));
            em.refresh(found);
        });
        checkStored(DefaultTracking.class, 3000L, "null 1,u1 0 v1");
    }

    /** What a detached entity did not load is not merged, but a partly loaded managed entity gets the rest. */
    @Test
    public void testFetchGroup() {
        Base entity = create(DefaultTracking.class, 4000);
        entity.setAddress(new Address("c", new Position(1), new Zone("1")));
        entity.setPrice(new Price(1, new Unit("1")));
        emf.runInTransaction(em -> em.persist(entity));
        Base partial = emf.callInTransaction(em -> findPlain(em, 4000));
        partial.setPlain(7);
        emf.runInTransaction(em -> em.merge(partial));
        checkStored(DefaultTracking.class, 4000L, "c,p1,z1 1,u1 7 v2");
        Base full = emf.callInTransaction(em -> em.find(DefaultTracking.class, 4000L));
        full.setAddress(null);
        full.setPrice(new Price(2, null));
        emf.getCache().evictAll();
        emf.runInTransaction(em -> {
            findPlain(em, 4000);
            em.merge(full);
        });
        checkStored(DefaultTracking.class, 4000L, "null 2,null 7 v3");
    }

    private static Base findPlain(EntityManager em, long id) {
        FetchGroup group = new FetchGroup();
        group.addAttribute("plain");
        TypedQuery<DefaultTracking> query = em.createQuery("SELECT e FROM MergeDefault e WHERE e.id = :id", DefaultTracking.class)
                .setParameter("id", id);
        return query.setHint(QueryHints.FETCH_GROUP, group).getSingleResult();
    }

    @Test
    public void testRecordWithRelationship() {
        Key key = new Key(1, 2);
        Linked entity = new Linked();
        entity.setKey(key);
        entity.setLink(new Link("a", null));
        emf.runInTransaction(em -> {
            em.persist(new Target(1));
            em.persist(new Target(2));
            em.persist(entity);
        });
        Target first = emf.callInTransaction(em -> em.find(Target.class, 1L));
        Target second = emf.callInTransaction(em -> em.find(Target.class, 2L));
        merge(Linked.class, key, found -> found.setLink(new Link("a", first)), false);
        checkStored(Linked.class, key, "a,1 v2");
        merge(Linked.class, key, found -> { }, true);
        merge(Linked.class, key, found -> found.setLink(new Link("a", first)), true);
        checkStored(Linked.class, key, "a,1 v2");
        // The target is not in the shared cache now.
        emf.getCache().evictAll();
        merge(Linked.class, key, found -> found.setLink(new Link("a", second)), true);
        checkStored(Linked.class, key, "a,2 v3");
        merge(Linked.class, key, found -> found.setLink(null), true);
        checkStored(Linked.class, key, "null v4");
        assertEquals(2L, (long) emf.callInTransaction(em -> em.createQuery("SELECT COUNT(t) FROM MergeTarget t WHERE t.id < 10", Long.class).getSingleResult()));
    }

    /** Creates an entity that refers to the targets id + 1 to id + 4, and returns it without loading what is lazy. */
    private Related createRelated(long id) {
        emf.runInTransaction(em -> {
            Target[] targets = new Target[4];
            for (int i = 0; i < 4; i++) {
                targets[i] = new Target(id + 1 + i);
                targets[i].setName("n");
                em.persist(targets[i]);
            }
            Details details = new Details();
            details.setText("t");
            details.setLazy(targets[0]);
            Related entity = new Related();
            entity.id = id;
            entity.setRelations(new Relations("a", details, targets[1], List.of(targets[2], targets[3])));
            em.persist(entity);
        });
        emf.getCache().evictAll();
        return emf.callInTransaction(em -> em.find(Related.class, id));
    }

    @Test
    public void testUnfetchedInRecord() {
        for (boolean isCached : new boolean[] {true, false}) {
            long id = isCached ? 100 : 110;
            Related detached = createRelated(id);
            detached.setRelations(detached.relations.withNote("b"));
            if (!isCached) {
                emf.getCache().evictAll();
            }
            emf.runInTransaction(em -> em.merge(detached));
            checkStored(Related.class, id, "b,t," + (id + 1) + "n," + (id + 2) + "n,[" + (id + 3) + "n, " + (id + 4) + "n] v2");
        }
    }

    /** The merged entity refers to managed entities, and only the cascaded merge changes them. */
    @Test
    public void testManagedTargetsInRecord() {
        for (boolean isCached : new boolean[] {true, false}) {
            long id = isCached ? 200 : 210;
            Related detached = createRelated(id);
            Details details = new Details();
            details.setText("u");
            details.setLazy(edited(id + 3));
            detached.setRelations(new Relations("b", details, edited(id + 1), List.of(edited(id + 2))));
            if (!isCached) {
                emf.getCache().evictAll();
            }
            emf.runInTransaction(em -> {
                Relations merged = em.merge(detached).relations;
                assertSame(em.find(Target.class, id + 3), merged.details.getLazy());
                assertSame(em.find(Target.class, id + 1), merged.cascaded);
                assertSame(em.find(Target.class, id + 2), merged.list.get(0));
            });
            checkStored(Related.class, id, "b,u," + (id + 3) + "n," + (id + 1) + "edited,[" + (id + 2) + "n] v2");
        }
    }

    private static Target edited(long id) {
        Target target = new Target(id);
        target.setName("edited");
        return target;
    }

    /** A merge without changes must not write anything. */
    @Test
    public void testUnchangedRelationships() {
        Related detached = createRelated(300);
        detached.toString();
        emf.runInTransaction(em -> em.merge(detached));
        checkStored(Related.class, 300L, "a,t,301n,302n,[303n, 304n] v1");
        emf.runInTransaction(em -> {
            Details details = new Details();
            details.setText("t");
            details.setLazy(em.find(Target.class, 301L));
            DeferredWrapped entity = new DeferredWrapped();
            entity.id = 300;
            entity.setWrapper(new Wrapper("a", details));
            em.persist(entity);
        });
        for (boolean isLoaded : new boolean[] {false, true}) {
            merge(DeferredWrapped.class, 300L, Object::toString, isLoaded);
            checkStored(DeferredWrapped.class, 300L, "a,t,301n v1");
        }
        merge(DeferredWrapped.class, 300L, found -> found.setWrapper(new Wrapper("b", found.wrapper.details)), true);
        checkStored(DeferredWrapped.class, 300L, "b,t,301n v2");
    }

    @Test
    public void testMergeNewEntity() {
        Base entity = create(DefaultTracking.class, 5000);
        entity.setAddress(new Address("c", null, new Zone("1")));
        entity.setPrice(new Price(1, null));
        emf.runInTransaction(em -> em.merge(entity));
        checkStored(DefaultTracking.class, 5000L, "c,null,z1 1,null 0 v1");
        Linked linked = new Linked();
        linked.setKey(new Key(8, 9));
        emf.runInTransaction(em -> em.merge(linked));
        checkStored(Linked.class, new Key(8, 9), "null v1");
    }

    /** A lazy list that is not loaded cannot be loaded any more after serialization. */
    @Test
    public void testSerializedRecord() throws IOException, ClassNotFoundException {
        for (long id : new long[] {400, 410}) {
            boolean isChanged = id == 410;
            Related detached = copy(createRelated(id));
            if (isChanged) {
                detached.setRelations(detached.relations.withNote("b"));
            }
            emf.runInTransaction(em -> em.merge(detached));
            checkStored(Related.class, id, (isChanged ? "b" : "a") + ",t," + (id + 1) + "n," + (id + 2) + "n,[" + (id + 3) + "n, " + (id + 4)
                    + "n] v" + (isChanged ? 2 : 1));
        }
    }

    private static Related copy(Related entity) throws IOException, ClassNotFoundException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ObjectOutputStream out = new ObjectOutputStream(bytes)) {
            out.writeObject(entity);
        }
        try (ObjectInputStream in = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
            return (Related) in.readObject();
        }
    }

    /** Only the cascaded new entity is inserted. The flush does not check the class embeddable, it keeps what it referred to. */
    @Test
    public void testNewTargetsInRecord() {
        Related detached = createRelated(500);
        Details details = new Details();
        details.setText("u");
        Target lazy = edited(506);
        details.setLazy(lazy);
        detached.setRelations(new Relations("b", details, edited(507), List.of(edited(503))));
        // Nothing cascades to the new target in the class embeddable.
        assertThrows(RollbackException.class, () -> emf.runInTransaction(em -> em.merge(detached)));
        emf.runInTransaction(em -> assertNull(em.find(Target.class, 506L)));
        emf.runInTransaction(em -> {
            em.merge(detached);
            em.persist(lazy);
        });
        checkStored(Related.class, 500L, "b,u,506edited,507edited,[503n] v2");
    }

    /** Without a cascade, the flush fails if a new entity is not persisted (Jakarta Persistence 4.0, 3.6.6). */
    @Test
    public void testNewTargetWithoutCascade() {
        Key key = new Key(20, 1);
        Linked entity = new Linked();
        entity.setKey(key);
        entity.setLink(new Link("a", null));
        emf.runInTransaction(em -> em.persist(entity));
        Linked detached = emf.callInTransaction(em -> em.find(Linked.class, key));
        Target target = new Target(21);
        detached.setLink(new Link("b", target));
        assertThrows(RollbackException.class, () -> emf.runInTransaction(em -> em.merge(detached)));
        checkStored(Linked.class, key, "a,null v1");
        assertNull(emf.callInTransaction(em -> em.find(Target.class, 21L)));
        emf.runInTransaction(em -> {
            em.merge(detached);
            em.persist(target);
        });
        checkStored(Linked.class, key, "b,21 v2");
        Linked again = emf.callInTransaction(em -> em.find(Linked.class, key));
        again.setLink(new Link("c", new Target(22)));
        emf.runInTransaction(em -> {
            em.merge(again);
            em.merge(again.link.target());
        });
        checkStored(Linked.class, key, "c,22 v3");

        Related related = createRelated(550);
        related.setRelations(withList(related.relations, edited(553), edited(556)));
        assertThrows(RollbackException.class, () -> emf.runInTransaction(em -> em.merge(related)));
        checkStored(Related.class, 550L, "a,t,551n,552n,[553n, 554n] v1");
    }

    /** Another relationship cascades to the new entity, but it is merged after the record. */
    @Test
    public void testNewTargetCascadedLater() {
        Related detached = createRelated(600);
        Target target = edited(606);
        detached.own(target);
        Details details = new Details();
        details.setText("u");
        details.setLazy(target);
        detached.setRelations(new Relations("b", details, null, List.of(target)));
        emf.runInTransaction(em -> {
            Related merged = em.merge(detached);
            assertSame(merged.owned.get(0), merged.relations.details.getLazy());
            assertSame(merged.owned.get(0), merged.relations.list.get(0));
        });
        checkStored(Related.class, 600L, "b,u,606edited,null,[606edited] v2");
    }

    /** Two new entities that have no id yet are different. */
    @Test
    public void testNewTargetsWithoutId() {
        createGeneratedOwner(900);
        emf.runInTransaction(em -> {
            GeneratedOwner managed = em.find(GeneratedOwner.class, 900L);
            Generated first = new Generated("first");
            Generated second = new Generated("second");
            Generated third = new Generated("third");
            Generated fourth = new Generated("fourth");
            List.of(first, second, third, fourth).forEach(em::persist);
            managed.setLinks(new GeneratedLinks(first, List.of(second)));
            mergeLinks(em, 900, new GeneratedLinks(third, List.of(second)));
            assertSame(third, managed.links.one);
            mergeLinks(em, 900, new GeneratedLinks(third, List.of(fourth)));
            assertSame(fourth, managed.links.list.get(0));
        });
        checkStored(GeneratedOwner.class, 900L, "third,[fourth],a,null v2");

        createGeneratedOwner(901);
        emf.runInTransaction(em -> {
            mergeLinks(em, 901, new GeneratedLinks(new Generated("lost"), List.of()));
            Generated target = new Generated("target");
            Generated element = new Generated("element");
            mergeLinks(em, 901, new GeneratedLinks(target, List.of(element)));
            em.persist(target);
            em.persist(element);
        });
        checkStored(GeneratedOwner.class, 901L, "target,[element],a,null v2");
    }

    /** The flush finds a new entity in the record of a class embeddable. */
    @Test
    public void testNewTargetInRecordOfClass() {
        createGeneratedOwner(910);
        GeneratedOwner detached = emf.callInTransaction(em -> em.find(GeneratedOwner.class, 910L));
        Target target = new Target(911);
        detached.holder.setLink(new Link("b", target));
        assertThrows(RollbackException.class, () -> emf.runInTransaction(em -> em.merge(detached)));
        assertNull(emf.callInTransaction(em -> em.find(Target.class, 911L)));
        emf.runInTransaction(em -> {
            em.merge(detached);
            em.persist(target);
        });
        checkStored(GeneratedOwner.class, 910L, "null,[],b,911null v2");
    }

    private void createGeneratedOwner(long id) {
        GeneratedOwner entity = new GeneratedOwner();
        entity.id = id;
        entity.links = new GeneratedLinks(null, new ArrayList<>());
        entity.holder = new Holder();
        entity.holder.link = new Link("a", null);
        emf.runInTransaction(em -> em.persist(entity));
    }

    private void mergeLinks(EntityManager em, long id, GeneratedLinks links) {
        GeneratedOwner detached = emf.callInTransaction(other -> other.find(GeneratedOwner.class, id));
        detached.setLinks(links);
        em.merge(detached);
    }

    /** An embeddable with a collection must not be null. The merge used to ignore it, now it fails as a plain change does. */
    @Test
    public void testNullWithCollection() {
        Related detached = createRelated(700);
        detached.setRelations(null);
        assertThrows(RollbackException.class, () -> emf.runInTransaction(em -> em.merge(detached)));
        assertThrows(RollbackException.class, () -> emf.runInTransaction(em -> em.find(Related.class, 700L).setRelations(null)));
        checkStored(Related.class, 700L, "a,t,701n,702n,[703n, 704n] v1");
    }

    /** The changes are the difference to the original record, not to the one that was set before. */
    @Test
    public void testReplacedTwice() {
        for (Class<? extends Base> type : List.of(DefaultTracking.class, ObjectTracking.class, DeferredTracking.class)) {
            checkReplacedTwice(type, 6000, (em, entity) -> entity.setPrice(new Price(2, new Unit("1"))),
                    (em, entity) -> entity.setPrice(new Price(2, new Unit("2"))), "null 2,u2 0 v2");
            checkReplacedTwice(type, 6001, (em, entity) -> mergePrice(em, entity, new Price(2, new Unit("1"))),
                    (em, entity) -> mergePrice(em, entity, new Price(2, new Unit("2"))), "null 2,u2 0 v2");
            checkReplacedTwice(type, 6002, (em, entity) -> entity.setPrice(new Price(2, new Unit("1"))),
                    (em, entity) -> mergePrice(em, entity, new Price(2, new Unit("2"))), "null 2,u2 0 v2");
            checkReplacedTwice(type, 6003, (em, entity) -> entity.setPrice(new Price(2, null)),
                    (em, entity) -> entity.setPrice(new Price(3, null)), "null 3,null 0 v2");
            checkReplacedTwice(type, 6004, (em, entity) -> entity.setPrice(null),
                    (em, entity) -> entity.setPrice(new Price(1, new Unit("2"))), "null 1,u2 0 v2");
        }
    }

    @Test
    public void testListReplacedTwice() {
        createRelated(800);
        emf.runInTransaction(em -> em.persist(edited(806)));
        emf.runInTransaction(em -> {
            Related managed = em.find(Related.class, 800L);
            Relations original = managed.relations;
            managed.setRelations(withList(original, em.find(Target.class, 803L)));
            managed.setRelations(withList(original, em.find(Target.class, 804L), em.find(Target.class, 806L)));
        });
        checkStored(Related.class, 800L, "a,t,801n,802n,[804n, 806edited] v1");
        emf.runInTransaction(em -> {
            Related managed = em.find(Related.class, 800L);
            Relations original = managed.relations;
            managed.setRelations(null);
            managed.setRelations(withList(original.withNote("b"), em.find(Target.class, 804L)));
        });
        checkStored(Related.class, 800L, "b,t,801n,802n,[804n] v2");
    }

    private static Relations withList(Relations relations, Target... list) {
        return new Relations(relations.note, relations.details, relations.cascaded, List.of(list));
    }

    private void checkReplacedTwice(Class<? extends Base> type, long id, BiConsumer<EntityManager, Base> first,
            BiConsumer<EntityManager, Base> second, String expected) {
        Base entity = create(type, id);
        entity.setPrice(new Price(1, new Unit("1")));
        emf.runInTransaction(em -> em.persist(entity));
        emf.runInTransaction(em -> {
            Base managed = em.find(type, id);
            first.accept(em, managed);
            second.accept(em, managed);
        });
        checkStored(type, id, expected);
    }

    private void mergePrice(EntityManager em, Base managed, Price price) {
        Base detached = emf.callInTransaction(other -> other.find(managed.getClass(), managed.id));
        detached.setPrice(price);
        em.merge(detached);
    }
}
