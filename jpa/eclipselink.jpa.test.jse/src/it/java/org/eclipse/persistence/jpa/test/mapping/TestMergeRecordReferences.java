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
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.MapKeyColumn;
import jakarta.persistence.RollbackException;
import jakarta.persistence.Table;

import org.eclipse.persistence.annotations.ChangeTracking;
import org.eclipse.persistence.annotations.ChangeTrackingType;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;

/** What a merge registers for an embedded record, and when its constructor gets the references. */
@RunWith(EmfRunner.class)
public class TestMergeRecordReferences {

    @Entity(name = "ReviewTarget")
    @Table(name = "REVIEW_TARGET")
    public static class Child {
        @Id
        private long id;
        private String label;

        public Child() {
        }

        Child(long id) {
            this.id = id;
            this.label = "child";
        }

        void setLabel(String label) {
            this.label = label;
        }
    }

    @Embeddable
    public record Link(@Column(name = "REVIEW_NOTE") String note, @ManyToOne(cascade = CascadeType.PERSIST) Child child) {
    }

    @Embeddable
    public record Group(
            @ManyToMany(cascade = CascadeType.PERSIST) @JoinTable(name = "REVIEW_LIST", joinColumns = @JoinColumn(name = "OWNER_ID")) List<Child> list,
            @ManyToMany(cascade = CascadeType.PERSIST) @JoinTable(name = "REVIEW_MAP", joinColumns = @JoinColumn(name = "OWNER_ID"))
            @MapKeyColumn(name = "REVIEW_KEY") Map<String, Child> map) {
    }

    @Embeddable
    public static class Part {
        @ManyToOne(cascade = CascadeType.PERSIST)
        @JoinColumn(name = "PART_ID")
        private Child child;
        @ManyToOne
        @JoinColumn(name = "PLAIN_ID")
        private Child plain;
        @Embedded
        private Deeper deeper;
    }

    @Embeddable
    public static class Deeper {
        @ManyToOne(cascade = CascadeType.PERSIST)
        @JoinColumn(name = "DEEP_ID")
        private Child deep;
    }

    @Embeddable
    public record Wrap(@Column(name = "WRAP_NOTE") String note, @Embedded Part part) {
        static Wrap of(Child child, Child plain, Child deep) {
            Part part = new Part();
            part.child = child;
            part.plain = plain;
            part.deeper = new Deeper();
            part.deeper.deep = deep;
            return new Wrap("b", part);
        }
    }

    @Embeddable
    public static class Box {
        @Embedded
        private Boxed boxed;
    }

    @Embeddable
    public record Boxed(@ManyToOne(cascade = CascadeType.PERSIST) @JoinColumn(name = "BOXED_ID") Child child) {
    }

    @Embeddable
    public record Choice(@Column(name = "REVIEW_STATUS") String status, @ManyToOne @JoinColumn(name = "SELECTED_ID") Child selected) {
        public Choice {
            if ("linked".equals(status)) {
                Objects.requireNonNull(selected, "linked requires a selected child");
            }
        }
    }

    @Entity(name = "ReviewHolder")
    @Table(name = "REVIEW_HOLDER")
    @ChangeTracking(ChangeTrackingType.DEFERRED)
    public static class Holder {
        @Id
        private long id;
        @Embedded
        private Link link;
        @Embedded
        private Choice choice;
        @Embedded
        private Group group;
        @Embedded
        private Wrap wrap;
        @Embedded
        private Box box;

        void setBox(Child child) {
            box = new Box();
            box.boxed = new Boxed(child);
        }

        void setWrap(Wrap value) {
            wrap = value;
        }

        void setGroup(Group value) {
            group = value;
        }

        void setLink(Link value) {
            link = value;
        }

        void setChoice(Choice value) {
            choice = value;
        }
    }

    @Emf(name = "recordReferences", createTables = DDLGen.DROP_CREATE, classes = {Holder.class, Child.class, Link.class, Choice.class, Group.class, Wrap.class, Part.class, Deeper.class, Box.class, Boxed.class})
    private EntityManagerFactory emf;

    private Holder detached(long id) {
        Holder owner = new Holder();
        owner.id = id;
        owner.setLink(new Link("a", null));
        owner.setChoice(new Choice("open", null));
        owner.setGroup(new Group(new ArrayList<>(), new HashMap<>()));
        emf.runInTransaction(em -> em.persist(owner));
        emf.getCache().evictAll();
        return emf.callInTransaction(em -> {
            Holder found = em.find(Holder.class, id);
            found.group.list().size();
            found.group.map().size();
            return found;
        });
    }

    @Test
    public void testPersistOnlyReferenceRemovedBeforeFlush() {
        Holder owner = detached(10);
        owner.setLink(new Link("b", new Child(11)));
        emf.runInTransaction(em -> em.merge(owner).setLink(new Link("a", null)));
        emf.getCache().evictAll();
        Child found = emf.callInTransaction(em -> em.find(Child.class, 11L));
        assertNull(found);
    }

    @Test
    public void testChangeAfterExplicitPersist() {
        Holder owner = detached(20);
        Child child = new Child(21);
        owner.setLink(new Link("b", child));
        emf.runInTransaction(em -> {
            em.merge(owner);
            em.persist(child);
            child.setLabel("updated");
        });
        emf.getCache().evictAll();
        Child found = emf.callInTransaction(em -> em.find(Child.class, 21L));
        assertEquals("updated", found.label);
    }

    @Test
    public void testRecordConstructorGetsValidPair() {
        Holder owner = detached(30);
        Child target = new Child(31);
        owner.setChoice(new Choice("linked", target));
        emf.runInTransaction(em -> {
            em.merge(owner);
            em.persist(target);
        });
        emf.getCache().evictAll();
        Holder result = emf.callInTransaction(em -> em.find(Holder.class, 30L));
        assertEquals(31L, result.choice.selected().id);
    }

    @Test
    public void testPersistOnlyElementsRemovedBeforeFlush() {
        Holder owner = detached(40);
        owner.setGroup(new Group(new ArrayList<>(List.of(new Child(41))), new HashMap<>(Map.of("a", new Child(42)))));
        emf.runInTransaction(em -> em.merge(owner).setGroup(new Group(new ArrayList<>(), new HashMap<>())));
        emf.getCache().evictAll();
        assertNull(emf.callInTransaction(em -> em.find(Child.class, 41L)));
        assertNull(emf.callInTransaction(em -> em.find(Child.class, 42L)));
    }

    @Test
    public void testElementsChangedAfterExplicitPersist() {
        Holder owner = detached(50);
        Child element = new Child(51);
        Child value = new Child(52);
        owner.setGroup(new Group(new ArrayList<>(List.of(element)), new HashMap<>(Map.of("a", value))));
        emf.runInTransaction(em -> {
            em.merge(owner);
            em.persist(element);
            em.persist(value);
            element.setLabel("updated");
            value.setLabel("updated");
        });
        emf.getCache().evictAll();
        assertEquals("updated", emf.callInTransaction(em -> em.find(Child.class, 51L)).label);
        assertEquals("updated", emf.callInTransaction(em -> em.find(Child.class, 52L)).label);
    }

    /** A class embeddable in a record, where the flush has to find the new entities. */
    @Test
    public void testTargetsInClassEmbeddableRemovedBeforeFlush() {
        Holder owner = detached(60);
        owner.setWrap(Wrap.of(new Child(61), new Child(62), new Child(63)));
        emf.runInTransaction(em -> em.merge(owner).setWrap(Wrap.of(null, null, null)));
        emf.getCache().evictAll();
        for (long id = 61; id <= 63; id++) {
            long child = id;
            assertNull(emf.callInTransaction(em -> em.find(Child.class, child)));
        }
    }

    @Test
    public void testTargetsInClassEmbeddableChangedAfterExplicitPersist() {
        Holder owner = detached(70);
        List<Child> children = List.of(new Child(71), new Child(72), new Child(73));
        owner.setWrap(Wrap.of(children.get(0), children.get(1), children.get(2)));
        emf.runInTransaction(em -> {
            em.merge(owner);
            children.forEach(em::persist);
            children.forEach(child -> child.setLabel("updated"));
        });
        emf.getCache().evictAll();
        for (long id = 71; id <= 73; id++) {
            long child = id;
            assertEquals("updated", emf.callInTransaction(em -> em.find(Child.class, child)).label);
        }
    }

    @Test
    public void testTargetWithoutCascadeInClassEmbeddable() {
        Holder owner = detached(80);
        owner.setWrap(Wrap.of(null, new Child(81), null));
        assertThrows(RollbackException.class, () -> emf.runInTransaction(em -> em.merge(owner)));
        emf.getCache().evictAll();
        assertNull(emf.callInTransaction(em -> em.find(Child.class, 81L)));
    }

    /** A record in a class embeddable. */
    @Test
    public void testTargetInRecordOfClassRemovedBeforeFlush() {
        Holder owner = detached(90);
        owner.setBox(new Child(91));
        emf.runInTransaction(em -> em.merge(owner).setBox(null));
        emf.getCache().evictAll();
        assertNull(emf.callInTransaction(em -> em.find(Child.class, 91L)));
    }

    /** Without a merge, PERSIST cascades at the flush too. */
    @Test
    public void testTargetInRecordOfClassSetOnManaged() {
        detached(92);
        emf.runInTransaction(em -> em.find(Holder.class, 92L).setBox(new Child(93)));
        emf.getCache().evictAll();
        assertEquals("child", emf.callInTransaction(em -> em.find(Child.class, 93L)).label);
    }
}
