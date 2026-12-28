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
import java.util.Date;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;

import jakarta.persistence.Access;
import jakarta.persistence.AccessType;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Id;
import jakarta.persistence.Inheritance;
import jakarta.persistence.InheritanceType;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Temporal;
import jakarta.persistence.TemporalType;
import jakarta.persistence.Version;

import org.eclipse.persistence.annotations.ChangeTracking;
import org.eclipse.persistence.annotations.ChangeTrackingType;
import org.eclipse.persistence.annotations.Mutable;
import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.expressions.ExpressionBuilder;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.sessions.UnitOfWork;
import org.eclipse.persistence.sessions.server.ServerSession;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertEquals;

/**
 * A woven parent tracks the changes of its attributes, and so does its embeddable. A child that compares with a backup
 * instead, for example because of a {@link Mutable} attribute, has to compare the inherited embeddable too.
 */
@RunWith(EmfRunner.class)
public class TestInheritedEmbeddableChanges {

    /** Changes are only tracked in methods of the entity and of the embeddable. */
    @Embeddable
    @Access(AccessType.FIELD)
    public static class Outer {
        private String text;
        @Embedded
        private Inner inner = new Inner();

        void change(String value) {
            text = value;
            inner.change(value);
        }

        void replaceInner(String value) {
            inner = new Inner();
            inner.change(value);
        }

        @Override
        public String toString() {
            return text + "/" + inner;
        }
    }

    @Embeddable
    @Access(AccessType.FIELD)
    public static class Inner {
        private String deep;

        void change(String value) {
            deep = value;
        }

        @Override
        public String toString() {
            return deep;
        }
    }

    @Entity(name = "EmbParent")
    @Access(AccessType.FIELD)
    @Inheritance(strategy = InheritanceType.JOINED)
    public static class Parent {
        @Id
        private long id;
        @Version
        private int version;
        @Embedded
        private Outer outer = new Outer();

        void change(String value) {
            outer.change(value);
        }

        void replace(String value) {
            outer = new Outer();
            outer.change(value);
        }

        void replaceOuter(Outer value) {
            outer = value;
        }

        void replaceInner(String value) {
            outer.replaceInner(value);
        }

        @Override
        public String toString() {
            return outer + " v" + version;
        }
    }

    /** A mutable attribute cannot be tracked. */
    @Entity(name = "EmbMutableChild")
    @Access(AccessType.FIELD)
    public static class MutableChild extends Parent {
        @Mutable
        @Temporal(TemporalType.TIMESTAMP)
        private Date mutableDate = new Date(0);
    }

    @Entity(name = "EmbGrandchild")
    @Access(AccessType.FIELD)
    public static class Grandchild extends MutableChild {
        private String extra;
    }

    @Entity(name = "EmbDeferredChild")
    @Access(AccessType.FIELD)
    @ChangeTracking(ChangeTrackingType.DEFERRED)
    public static class DeferredChild extends Parent {
        private String extra;
    }

    /** Without configuration, an entity with a collection of embeddables compares. */
    @Entity(name = "EmbCollectionChild")
    @Access(AccessType.FIELD)
    public static class CollectionChild extends Parent {
        @ElementCollection
        private List<Inner> list = new ArrayList<>();
    }

    /** This one tracks its changes like the parent. */
    @Entity(name = "EmbTrackingChild")
    @Access(AccessType.FIELD)
    public static class TrackingChild extends Parent {
        private String extra;
    }

    /** The change of a callback, which is applied after the changes are calculated. */
    private static Consumer<Outer> onUpdate = outer -> { };

    @Entity(name = "EmbCallbackChild")
    @Access(AccessType.FIELD)
    public static class CallbackChild extends MutableChild {
        @PreUpdate
        void preUpdate() {
            onUpdate.accept(((Parent) this).outer);
        }
    }

    /** The embeddable is not inherited, the entity and the embeddable compare. */
    @Entity(name = "EmbComparing")
    @Access(AccessType.FIELD)
    @ChangeTracking(ChangeTrackingType.DEFERRED)
    public static class Comparing {
        @Id
        private long id;
        @Embedded
        private Outer outer = new Outer();
        @ElementCollection
        private List<Inner> list = new ArrayList<>();

        @PreUpdate
        void preUpdate() {
            onUpdate.accept(outer);
        }
    }

    /** Attribute change tracking has to be configured, it is not the default with a collection of embeddables. */
    @Entity(name = "EmbListParent")
    @Access(AccessType.FIELD)
    @ChangeTracking(ChangeTrackingType.ATTRIBUTE)
    public static class ListParent {
        @Id
        private long id;
        @ElementCollection
        private List<Inner> list = new ArrayList<>(List.of(new Inner()));

        void change(String value) {
            list.get(0).change(value);
        }

        void replace(String value) {
            Inner element = new Inner();
            element.change(value);
            list.set(0, element);
        }

        @Override
        public String toString() {
            return String.valueOf(list.get(0));
        }
    }

    @Entity(name = "EmbListChild")
    @Access(AccessType.FIELD)
    @ChangeTracking(ChangeTrackingType.DEFERRED)
    public static class ListChild extends ListParent {
        private String extra;
    }

    @Emf(name = "inheritedEmbeddableChanges", createTables = DDLGen.DROP_CREATE,
            classes = {Parent.class, MutableChild.class, Grandchild.class, DeferredChild.class, CollectionChild.class,
                    TrackingChild.class, CallbackChild.class, Comparing.class, ListParent.class, ListChild.class, Outer.class, Inner.class})
    private EntityManagerFactory emf;

    @Test
    public void testChildWithMutableAttribute() {
        checkChanges(new MutableChild(), 10, false);
    }

    @Test
    public void testGrandchild() {
        checkChanges(new Grandchild(), 20, false);
    }

    @Test
    public void testChildWithDeferredChangeDetection() {
        checkChanges(new DeferredChild(), 30, false);
    }

    @Test
    public void testChildWithCollectionOfEmbeddables() {
        checkChanges(new CollectionChild(), 80, false);
    }

    @Test
    public void testTrackingChild() {
        checkChanges(new TrackingChild(), 40, true);
    }

    /** The changes after a flush reached the shared cache, but not the database. */
    @Test
    public void testChangeNewEntityAfterFlush() {
        MutableChild child = new MutableChild();
        ((Parent) child).id = 50;
        child.change("a");
        emf.runInTransaction(em -> {
            em.persist(child);
            em.flush();
            child.change("b");
        });
        checkStored(MutableChild.class, 50, "b/b v2");
    }

    @Test
    public void testCommitAndResume() {
        UnitOfWork unitOfWork = emf.unwrap(ServerSession.class).acquireClientSession().acquireUnitOfWork();
        MutableChild child = new MutableChild();
        ((Parent) child).id = 60;
        child.change("a");
        unitOfWork.registerNewObject(child);
        unitOfWork.commitAndResume();
        child.change("b");
        unitOfWork.commitAndResume();
        child.replace("c");
        unitOfWork.commit();
        checkStored(MutableChild.class, 60, "c/c v3");
    }

    @Test
    public void testElementCollection() {
        assertTracking(ListParent.class, true);
        assertTracking(ListChild.class, false);
        ListChild child = new ListChild();
        ((ListParent) child).id = 70;
        child.change("a");
        emf.runInTransaction(em -> {
            em.persist(child);
            em.flush();
            child.change("b");
        });
        checkStored(ListChild.class, 70, "b");
        emf.runInTransaction(em -> em.find(ListChild.class, 70L).change("c"));
        checkStored(ListChild.class, 70, "c");
        emf.runInTransaction(em -> em.find(ListChild.class, 70L).replace("d"));
        checkStored(ListChild.class, 70, "d");
    }

    @Test
    public void testCallbackOfChild() {
        CallbackChild child = new CallbackChild();
        ((Parent) child).id = 90;
        ((Parent) child).outer.change("a");
        checkCallback(child, 90, entity -> ((Parent) entity).outer);
    }

    /** This does not depend on inheritance. */
    @Test
    public void testCallbackOfComparingEntity() {
        Comparing entity = new Comparing();
        entity.id = 100;
        entity.outer.change("a");
        checkCallback(entity, 100, found -> ((Comparing) found).outer);
    }

    /** The changes are calculated again after the callback of one entity. The other one still needs its own changes. */
    @Test
    public void testCallbackWithSharedEmbeddable() {
        CallbackChild first = new CallbackChild();
        ((Parent) first).id = 110;
        ((Parent) first).outer.text = "x";
        ((Parent) first).outer.inner.change("a");
        MutableChild second = new MutableChild();
        ((Parent) second).id = 111;
        ((Parent) second).outer.text = "a";
        ((Parent) second).outer.inner.change("x");
        CallbackChild third = new CallbackChild();
        ((Parent) third).id = 112;
        ((Parent) third).outer.text = "a";
        ((Parent) third).outer.inner.change("x");
        emf.runInTransaction(em -> {
            em.persist(first);
            em.persist(second);
            em.persist(third);
        });
        emf.runInTransaction(em -> {
            Outer shared = new Outer();
            shared.change("x");
            em.find(CallbackChild.class, 110L).replaceOuter(shared);
            em.find(MutableChild.class, 111L).replaceOuter(shared);
            em.find(CallbackChild.class, 112L).replaceOuter(shared);
        });
        checkStored(CallbackChild.class, 110, "x/x v2");
        checkStored(MutableChild.class, 111, "x/x v2");
        checkStored(CallbackChild.class, 112, "x/x v2");
    }

    /** The callback runs after the changes are calculated. Only what is left after it may be written. */
    private void checkCallback(Object entity, long id, Function<Object, Outer> outer) {
        Class<?> type = entity.getClass();
        emf.runInTransaction(em -> em.persist(entity));
        try {
            // Discards everything, then only the nested value, then only the outer one.
            onUpdate = o -> o.change("a");
            emf.runInTransaction(em -> outer.apply(em.find(type, id)).change("x"));
            checkOuter(type, id, outer, "a/a");
            onUpdate = o -> o.inner.change("a");
            emf.runInTransaction(em -> outer.apply(em.find(type, id)).change("b"));
            checkOuter(type, id, outer, "b/a");
            onUpdate = o -> o.text = "b";
            emf.runInTransaction(em -> outer.apply(em.find(type, id)).change("c"));
            checkOuter(type, id, outer, "b/c");
            // Another value and another instance
            onUpdate = o -> o.replaceInner("c");
            emf.runInTransaction(em -> outer.apply(em.find(type, id)).change("d"));
            checkOuter(type, id, outer, "d/c");
            onUpdate = o -> o.change("d");
            emf.runInTransaction(em -> outer.apply(em.find(type, id)).replaceInner("x"));
            checkOuter(type, id, outer, "d/d");
            // The first flush writes a value, the callback of the second one discards the next value.
            emf.runInTransaction(em -> {
                Outer found = outer.apply(em.find(type, id));
                onUpdate = o -> { };
                found.change("e");
                em.flush();
                onUpdate = o -> o.change("e");
                found.change("x");
                em.flush();
            });
            checkOuter(type, id, outer, "e/e");
        } finally {
            onUpdate = o -> { };
        }
    }

    private void checkOuter(Class<?> type, long id, Function<Object, Outer> outer, String expected) {
        assertEquals("shared cache", expected, emf.callInTransaction(em -> outer.apply(em.find(type, id)).toString()));
        emf.getCache().evictAll();
        assertEquals("database", expected, emf.callInTransaction(em -> outer.apply(em.find(type, id)).toString()));
    }

    private void checkChanges(Parent entity, long id, boolean tracking) {
        // Otherwise the test checks nothing.
        assertTracking(Parent.class, true);
        assertTracking(entity.getClass(), tracking);

        entity.id = id;
        entity.change("a");
        emf.runInTransaction(em -> em.persist(entity));
        update(entity, e -> e.change("b"), "b/b v2");
        update(entity, e -> e.replace("c"), "c/c v3");
        update(entity, e -> e.replaceInner("d"), "c/d v4");
        update(entity, e -> {
            e.replace("e");
            e.change("f");
        }, "f/f v5");
        // The changes before a refresh or a revert are discarded.
        emf.runInTransaction(em -> {
            Parent found = em.find(entity.getClass(), id);
            found.change("x");
            em.refresh(found);
        });
        checkStored(entity.getClass(), id, "f/f v5");
        UnitOfWork unitOfWork = emf.unwrap(ServerSession.class).acquireClientSession().acquireUnitOfWork();
        Parent read = (Parent) unitOfWork.readObject(entity.getClass(), new ExpressionBuilder().get("id").equal(id));
        read.change("y");
        unitOfWork.revertObject(read);
        unitOfWork.commit();
        checkStored(entity.getClass(), id, "f/f v5");
        // Nothing changes, so the version stays the same.
        update(entity, e -> e.replace("f"), "f/f v" + (tracking ? 6 : 5));
    }

    private void update(Parent entity, Consumer<Parent> change, String expected) {
        emf.runInTransaction(em -> change.accept(em.find(entity.getClass(), entity.id)));
        checkStored(entity.getClass(), entity.id, expected);
    }

    private void assertTracking(Class<?> entity, boolean expected) {
        ClassDescriptor descriptor = emf.unwrap(ServerSession.class).getDescriptor(entity);
        assertEquals(expected, descriptor.getObjectChangePolicy().isAttributeChangeTrackingPolicy());
    }

    /** The shared cache and the database have to agree. */
    private void checkStored(Class<?> entity, long id, String expected) {
        assertEquals("shared cache", expected, emf.callInTransaction(em -> em.find(entity, id).toString()));
        emf.getCache().evictAll();
        assertEquals("database", expected, emf.callInTransaction(em -> em.find(entity, id).toString()));
    }
}
