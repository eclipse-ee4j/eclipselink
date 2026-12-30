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
import java.util.List;
import java.util.function.BiConsumer;

import jakarta.persistence.Access;
import jakarta.persistence.AccessType;
import jakarta.persistence.CascadeType;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.MappedSuperclass;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.Version;

import org.eclipse.persistence.annotations.ChangeTracking;
import org.eclipse.persistence.annotations.ChangeTrackingType;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertEquals;

/**
 * Collections of an embedded record that change in place, together with a merge or with a new record.
 */
@RunWith(EmfRunner.class)
public class TestMergeRecordCollections {

    @Entity(name = "CollectionTarget")
    @Access(AccessType.FIELD)
    public static class Target {
        @Id
        private long id;

        public Target() {
        }

        Target(long id) {
            this.id = id;
        }

        @Override
        public String toString() {
            return String.valueOf(this.id % 100);
        }
    }

    @Embeddable
    public record Tags(@ElementCollection @CollectionTable(name = "COLLECTION_NESTED", joinColumns = @JoinColumn(name = "BASE_ID")) @Column(name = "TAG_NAME") List<String> nested) {
    }

    @Embeddable
    public record Values(String note,
            @ManyToMany @JoinTable(name = "COLLECTION_TARGETS", joinColumns = @JoinColumn(name = "BASE_ID")) List<Target> targets,
            @OneToMany(cascade = CascadeType.ALL) @JoinColumn(name = "OWNER_ID") List<Target> owned,
            @ElementCollection @CollectionTable(name = "COLLECTION_TAGS", joinColumns = @JoinColumn(name = "BASE_ID")) @Column(name = "TAG_NAME") List<String> tags,
            @ElementCollection @CollectionTable(name = "COLLECTION_ORDERED", joinColumns = @JoinColumn(name = "BASE_ID")) @Column(name = "TAG_NAME") @OrderColumn(name = "TAG_POSITION") List<String> ordered,
            @Embedded Tags nested) {

        Values withNote(String note) {
            return new Values(note, this.targets, this.owned, this.tags, this.ordered, this.nested);
        }
    }

    @Embeddable
    public record Links(@ManyToMany @JoinTable(name = "COLLECTION_LINKS", joinColumns = @JoinColumn(name = "BASE_ID")) List<Target> links) {
    }

    @Embeddable
    @Access(AccessType.FIELD)
    public static class Holder {
        @Embedded
        private Links links;

        public Holder() {
        }

        Holder(Links links) {
            this.links = links;
        }

        Links getLinks() {
            return this.links;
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
        @Embedded
        private Holder holder;

        long getId() {
            return this.id;
        }

        void setId(long id) {
            this.id = id;
        }

        int getVersion() {
            return this.version;
        }

        Values getValues() {
            return this.values;
        }

        void setValues(Values values) {
            this.values = values;
        }

        Holder getHolder() {
            return this.holder;
        }

        void setHolder(Holder holder) {
            this.holder = holder;
        }
    }

    @Entity(name = "CollectionDefault")
    public static class DefaultTracking extends Base {
    }

    @Entity(name = "CollectionDeferred")
    @ChangeTracking(ChangeTrackingType.DEFERRED)
    public static class DeferredTracking extends Base {
    }

    private static final String START = "[1, 2] [3, 4] [a, b] [a, b] [a, b] [1, 2]";
    private static long nextId;

    @Emf(name = "collectionDefault", createTables = DDLGen.DROP_CREATE, classes = {DefaultTracking.class, Base.class, Values.class, Tags.class, Links.class, Holder.class, Target.class})
    private EntityManagerFactory defaultTracking;

    @Emf(name = "collectionDeferred", createTables = DDLGen.DROP_CREATE, classes = {DeferredTracking.class, Base.class, Values.class, Tags.class, Links.class, Holder.class, Target.class})
    private EntityManagerFactory deferredTracking;

    /** The list reports the change after it has the new element. */
    @Test
    public void testElementReplacedInPlace() {
        check(START.replace("[1, 2] [3, 4]", "[2, 5] [3, 4]"), false, false, (em, owner) -> replace(owner.getValues().targets(), target(em, owner, 1), target(em, owner, 5)));
        check(START.replace("[3, 4]", "[4, 5]"), false, false, (em, owner) -> replace(owner.getValues().owned(), target(em, owner, 3), target(em, owner, 5)));
        check("[1, 2] [3, 4] [b, x] [a, b] [a, b] [1, 2]", false, false, (em, owner) -> replace(owner.getValues().tags(), "a", "x"));
        check("[1, 2] [3, 4] [a, b] [x, b] [a, b] [1, 2]", false, false, (em, owner) -> replace(owner.getValues().ordered(), "a", "x"));
        check("[1, 2] [3, 4] [a, b] [a, b] [b, x] [1, 2]", false, false, (em, owner) -> replace(owner.getValues().nested().nested(), "a", "x"));
        check(START.replaceAll("1, 2]$", "2, 5]"), false, false, (em, owner) -> replace(owner.getHolder().getLinks().links(), target(em, owner, 1), target(em, owner, 5)));
    }

    @Test
    public void testOrderedElementsChangedInPlace() {
        check("[1, 2] [3, 4] [a, b] [b] [a, b] [1, 2]", false, false, (em, owner) -> owner.getValues().ordered().remove(0));
        check("[1, 2] [3, 4] [a, b] [b, a] [a, b] [1, 2]", false, false, (em, owner) -> {
            List<String> ordered = owner.getValues().ordered();
            ordered.add(ordered.remove(0));
        });
    }

    /** The version changes as it does for a collection of the entity, so nobody can overwrite the change. */
    @Test
    public void testVersionOfCollectionChangedInPlace() {
        List<BiConsumer<EntityManager, Base>> changes = List.of(
                (em, owner) -> owner.getValues().targets().add(target(em, owner, 5)),
                (em, owner) -> owner.getValues().owned().add(target(em, owner, 5)),
                (em, owner) -> owner.getValues().tags().add("x"),
                (em, owner) -> owner.getValues().nested().nested().add("x"),
                (em, owner) -> {
                    Values original = owner.getValues();
                    owner.setValues(original.withNote(original.note()));
                    owner.setValues(original);
                    original.targets().add(target(em, owner, 5));
                });
        for (BiConsumer<EntityManager, Base> change : changes) {
            Base detached = create(defaultTracking, new DefaultTracking());
            defaultTracking.runInTransaction(em -> change.accept(em, em.find(DefaultTracking.class, detached.getId())));
            defaultTracking.getCache().evictAll();
            int version = defaultTracking.callInTransaction(em -> em.find(DefaultTracking.class, detached.getId()).getVersion());
            assertEquals(detached.getVersion() + 1, version);
        }
    }

    /** The detached entity has the state of the database, so the merge takes the change back. */
    @Test
    public void testOrderedElementsChangedBeforeMerge() {
        List<BiConsumer<EntityManager, Base>> changes = List.of(
                (em, owner) -> owner.getValues().ordered().remove(0),
                (em, owner) -> owner.getValues().ordered().set(0, "x"),
                (em, owner) -> owner.getValues().ordered().clear(),
                (em, owner) -> owner.getValues().ordered().add("x"));
        for (BiConsumer<EntityManager, Base> change : changes) {
            Base detached = create(defaultTracking, new DefaultTracking());
            defaultTracking.getCache().evictAll();
            defaultTracking.runInTransaction(em -> {
                change.accept(em, em.find(DefaultTracking.class, detached.getId()));
                em.merge(detached);
            });
            assertEquals(START, stored(defaultTracking, detached));
        }
    }

    /** The new record has the same nested record, and nobody has loaded the collection of that. */
    @Test
    public void testCollectionOfReusedRecord() {
        for (boolean isLoaded : new boolean[] {false, true}) {
            check("[1, 2] [3, 4] [a, b] [a, b] [a, b, x] [1, 2]", isLoaded, false, (em, owner) -> {
                owner.setValues(owner.getValues().withNote("b"));
                owner.getValues().nested().nested().add("x");
            });
            check("[1, 2] [3, 4] [a, b, x] [a, b] [a, b] [1, 2]", isLoaded, false, (em, owner) -> {
                owner.setValues(owner.getValues().withNote("b"));
                owner.getValues().tags().add("x");
            });
        }
    }

    /** The merge takes the change back. */
    @Test
    public void testReusedRecordInClassEmbeddable() {
        check(START, true, true, (em, owner) -> {
            owner.setHolder(new Holder(owner.getHolder().getLinks()));
            owner.getHolder().getLinks().links().add(target(em, owner, 5));
        });
    }

    /** The backup copy must not have the collection of the merged record. */
    @Test
    public void testElementCollectionChangedAfterMerge() {
        for (EntityManagerFactory emf : List.of(defaultTracking, deferredTracking)) {
            Base owner = create(emf, emf == defaultTracking ? new DefaultTracking() : new DeferredTracking());
            emf.getCache().evictAll();
            Base detached = emf.callInTransaction(em -> em.find(owner.getClass(), owner.getId()));
            emf.getCache().evictAll();
            emf.runInTransaction(em -> {
                Values merged = em.merge(detached).getValues();
                merged.tags().add("x");
                merged.nested().nested().add("y");
            });
            assertEquals("[1, 2] [3, 4] [a, b, x] [a, b] [a, b, y] [1, 2]", stored(emf, owner));
        }
    }

    private void check(String expected, boolean isLoaded, boolean isMerged, BiConsumer<EntityManager, Base> change) {
        Base detached = create(defaultTracking, new DefaultTracking());
        defaultTracking.getCache().evictAll();
        defaultTracking.runInTransaction(em -> {
            Base managed = em.find(DefaultTracking.class, detached.getId());
            if (isLoaded) {
                show(managed);
            }
            change.accept(em, managed);
            if (isMerged) {
                em.merge(detached);
            }
        });
        assertEquals("shared cache", expected, defaultTracking.callInTransaction(em -> show(em.find(DefaultTracking.class, detached.getId()))));
        assertEquals("database", expected, stored(defaultTracking, detached));
    }

    private static Base create(EntityManagerFactory emf, Base owner) {
        long id = nextId += 100;
        owner.setId(id);
        emf.runInTransaction(em -> {
            List<Target> targets = new ArrayList<>();
            for (int i = 1; i < 6; i++) {
                targets.add(new Target(id + i));
                em.persist(targets.get(i - 1));
            }
            owner.setValues(new Values("a", new ArrayList<>(targets.subList(0, 2)), new ArrayList<>(targets.subList(2, 4)), new ArrayList<>(List.of("a", "b")),
                    new ArrayList<>(List.of("a", "b")), new Tags(new ArrayList<>(List.of("a", "b")))));
            owner.setHolder(new Holder(new Links(new ArrayList<>(targets.subList(0, 2)))));
            em.persist(owner);
        });
        emf.getCache().evictAll();
        return emf.callInTransaction(em -> {
            Base detached = em.find(owner.getClass(), id);
            show(detached);
            return detached;
        });
    }

    private static <T> void replace(List<T> values, T element, T other) {
        values.set(values.indexOf(element), other);
    }

    private static Target target(EntityManager em, Base owner, int number) {
        return em.find(Target.class, owner.getId() + number);
    }

    private static String stored(EntityManagerFactory emf, Base owner) {
        emf.getCache().evictAll();
        return emf.callInTransaction(em -> show(em.find(owner.getClass(), owner.getId())));
    }

    private static String show(Base owner) {
        Values values = owner.getValues();
        return String.join(" ", sorted(values.targets()), sorted(values.owned()), sorted(values.tags()), new ArrayList<>(values.ordered()).toString(),
                sorted(values.nested().nested()), sorted(owner.getHolder().getLinks().links()));
    }

    private static String sorted(List<?> values) {
        return values.stream().map(String::valueOf).sorted().toList().toString();
    }

    @Test
    public void testDetachedListAdditionAfterMerge() {
        Base detached = create(defaultTracking, new DefaultTracking());
        detached.setValues(detached.getValues().withNote("b"));
        defaultTracking.getCache().evictAll();
        defaultTracking.runInTransaction(em -> {
            em.merge(detached);
            detached.getValues().tags().add("x");
        });
        assertEquals(START, stored(defaultTracking, detached));
    }

    @Test
    public void testDetachedOrderedRemovalAfterMerge() {
        Base detached = create(defaultTracking, new DefaultTracking());
        detached.setValues(detached.getValues().withNote("b"));
        defaultTracking.getCache().evictAll();
        defaultTracking.runInTransaction(em -> {
            em.merge(detached);
            detached.getValues().ordered().remove(0);
        });
        assertEquals(START, stored(defaultTracking, detached));
    }

    @Test
    public void testFinalRecordHasFreshList() {
        Base detached = create(defaultTracking, new DefaultTracking());
        defaultTracking.getCache().evictAll();
        defaultTracking.runInTransaction(em -> {
            Base owner = em.find(DefaultTracking.class, detached.getId());
            Values original = owner.getValues();
            owner.setValues(new Values("b", original.targets(), original.owned(),
                    new ArrayList<>(List.of("a", "b")), original.ordered(), original.nested()));
            original.tags().add("x");
            owner.setValues(new Values("c", original.targets(), original.owned(),
                    new ArrayList<>(original.tags()), original.ordered(), original.nested()));
        });
        assertEquals("[1, 2] [3, 4] [a, b, x] [a, b] [a, b] [1, 2]", stored(defaultTracking, detached));
    }
}
