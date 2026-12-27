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

import jakarta.persistence.Access;
import jakarta.persistence.AccessType;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import org.eclipse.persistence.annotations.ChangeTracking;
import org.eclipse.persistence.annotations.ChangeTrackingType;
import org.eclipse.persistence.annotations.CloneCopyPolicy;
import org.eclipse.persistence.annotations.InstantiationCopyPolicy;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.sessions.server.ServerSession;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * A parent can copy an object as a whole: woven with field access, or with {@link CloneCopyPolicy}. A child whose copy
 * policy builds a new instance has to copy each attribute, including the inherited ones.
 */
@RunWith(EmfRunner.class)
public class TestInheritedAttributeCopy {

    /** Changes are only tracked in methods of the entity. */
    interface Base {
        long id();

        String base();

        void change(String base);
    }

    @Entity(name = "CopyParent")
    @Access(AccessType.FIELD)
    @Table(name = "INH_COPY")
    public static class FieldParent implements Base {
        @Id
        private long id;
        private String base;

        @Override
        public long id() {
            return id;
        }

        @Override
        public String base() {
            return base;
        }

        @Override
        public void change(String base) {
            this.base = base;
        }
    }

    /** Property access leads to a copy policy that builds a new instance. */
    @Entity(name = "CopyPropertyChild")
    @Access(AccessType.PROPERTY)
    public static class PropertyChild extends FieldParent {
        private String text;

        public String getText() {
            return text;
        }

        public void setText(String text) {
            this.text = text;
        }
    }

    /** Here the copy policy is configured. */
    @Entity(name = "CopyPolicyChild")
    @InstantiationCopyPolicy
    public static class PolicyChild extends FieldParent {
        String extra;
    }

    /** All test classes are woven, so the change detection of entities without weaving is configured. */
    @Entity(name = "CloneParent")
    @ChangeTracking(ChangeTrackingType.DEFERRED)
    @Table(name = "INH_COPY_CLONE")
    @CloneCopyPolicy(method = "copy", workingCopyMethod = "copy")
    public static class CloneParent implements Base, Cloneable {
        @Id
        private long id;
        private String base;

        public Object copy() throws CloneNotSupportedException {
            return clone();
        }

        @Override
        public long id() {
            return id;
        }

        @Override
        public String base() {
            return base;
        }

        @Override
        public void change(String base) {
            this.base = base;
        }
    }

    @Entity(name = "CloneChild")
    @ChangeTracking(ChangeTrackingType.DEFERRED)
    @InstantiationCopyPolicy
    public static class CloneChild extends CloneParent {
        String extra;
    }

    @Emf(name = "inheritedAttributeCopy", createTables = DDLGen.DROP_CREATE,
            classes = {FieldParent.class, PropertyChild.class, PolicyChild.class, CloneParent.class, CloneChild.class})
    private EntityManagerFactory emf;

    @Test
    public void testPropertyAccessChild() {
        PropertyChild child = new PropertyChild();
        ((FieldParent) child).id = 1;
        child.setText("t");
        checkFindAndUpdate(FieldParent.class, child);
        assertEquals("t", emf.callInTransaction(em -> em.find(PropertyChild.class, 1L).getText()));
    }

    @Test
    public void testChildWithInstantiationCopyPolicy() {
        PolicyChild child = new PolicyChild();
        ((FieldParent) child).id = 2;
        child.extra = "e";
        checkFindAndUpdate(FieldParent.class, child);
        assertEquals("e", emf.callInTransaction(em -> em.find(PolicyChild.class, 2L).extra));
    }

    @Test
    public void testChildOfParentWithCloneCopyPolicy() {
        CloneChild child = new CloneChild();
        ((CloneParent) child).id = 3;
        child.extra = "c";
        checkFindAndUpdate(CloneParent.class, child);
        assertEquals("c", emf.callInTransaction(em -> em.find(CloneChild.class, 3L).extra));
    }

    /** The missing id was reported as a change of the primary key. */
    @Test
    public void testChangeAfterFlush() {
        CloneChild child = new CloneChild();
        ((CloneParent) child).id = 4;
        child.change("before");
        emf.runInTransaction(em -> {
            em.persist(child);
            em.flush();
            child.change("after");
        });
        checkStored(child, "after");
    }

    private void checkFindAndUpdate(Class<?> parent, Base created) {
        ServerSession session = emf.unwrap(ServerSession.class);
        // Otherwise the test checks nothing.
        assertFalse(session.getDescriptor(parent).getCopyPolicy().buildsNewInstance());
        assertTrue(session.getDescriptor(created.getClass()).getCopyPolicy().buildsNewInstance());

        long id = created.id();
        created.change("b0");
        emf.runInTransaction(em -> em.persist(created));
        session.getIdentityMapAccessor().initializeAllIdentityMaps();

        // The first round reads from the database, the second one from the shared cache.
        for (int i = 0; i < 2; i++) {
            String before = "b" + i;
            String after = "b" + (i + 1);
            emf.runInTransaction(em -> {
                Base found = em.find(created.getClass(), id);
                assertEquals(id, found.id());
                assertEquals(before, found.base());
                found.change(after);
            });
            checkStored(created, after);
        }
    }

    /** Read past the shared cache. */
    private void checkStored(Base entity, String expected) {
        String table = entity instanceof CloneParent ? "INH_COPY_CLONE" : "INH_COPY";
        assertEquals(expected, emf.callInTransaction(em ->
                em.createNativeQuery("select BASE from " + table + " where ID = " + entity.id()).getSingleResult()));
    }
}
