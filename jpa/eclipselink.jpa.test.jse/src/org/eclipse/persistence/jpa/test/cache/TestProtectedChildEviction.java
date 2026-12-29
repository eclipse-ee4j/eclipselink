/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License v. 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0,
 * or the Eclipse Distribution License v. 1.0 which is available at
 * http://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: EPL-2.0 OR BSD-3-Clause
 */

// Contributors:
//     10/10/2022 - Hans Pikkemaat
//       - 1728: Original reproducer, https://github.com/thehpi/eclipselink-cache-evict-bug
//     12/01/2026 - Jonathan S. Fisher
//       - 1728: Evicted child is not refreshed when read through a protected parent
//     12/08/2026 - Jonathan S. Fisher
//       - 1728: Protected foreign key is refreshed with the evicted child
//     12/15/2026 - Jonathan S. Fisher
//       - 1728: Partial read after eviction, and a NULL foreign key update that PostgreSQL accepts
//     12/29/2026 - Jonathan S. Fisher
//       - 1728: Evicted subclass read through a root class query, scenario by Robert Patrick
//       - 1728: Refresh of a subclass that the client session already holds, through a root class query
package org.eclipse.persistence.jpa.test.cache;

import javax.persistence.EntityManager;
import javax.persistence.EntityManagerFactory;

import org.eclipse.persistence.jpa.JpaEntityManagerFactory;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.jpa.test.framework.Property;
import org.eclipse.persistence.queries.FetchGroup;
import org.eclipse.persistence.queries.FetchGroupTracker;
import org.eclipse.persistence.queries.ReadObjectQuery;
import org.eclipse.persistence.sessions.server.ClientSession;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertEquals;
import static org.junit.Assume.assumeTrue;

@RunWith(EmfRunner.class)
public class TestProtectedChildEviction {
    @Emf(name = "protected-child-eviction", createTables = DDLGen.DROP_CREATE,
            classes = {EvictionParent.class, EvictionChild.class, IsolatedChild.class, IsolatedTag.class, EvictionBase.class, EvictionSubChild.class},
            properties = @Property(name = "javax.persistence.sharedCache.mode", value = "DISABLE_SELECTIVE"))
    private EntityManagerFactory emf;

    @Test
    public void testEvictedChildThroughCachedParent() {
        createChildAndTags(2, 10, 11);
        updateChildRow(2, 11);
        assertEquals("original/10", readChildThroughParent(2));
        emf.getCache().evict(EvictionChild.class, 2);
        assertEquals("updated/11", readChildThroughParent(2));
        assertEquals("updated/11", readChildDirectly(2));
    }

    @Test
    public void testRefreshExistingProtectedChild() {
        createChildAndTags(3, 20, 21);
        ClientSession client = emf.unwrap(JpaEntityManagerFactory.class).getServerSession().acquireClientSession();
        try {
            ReadObjectQuery read = new ReadObjectQuery(EvictionChild.class);
            read.setSelectionId(3);
            assertEquals("original/20", describe((EvictionChild) client.executeQuery(read)));

            updateChildRow(3, 21);
            emf.getCache().evict(EvictionChild.class, 3);
            ReadObjectQuery refresh = new ReadObjectQuery(EvictionChild.class);
            refresh.setSelectionId(3);
            refresh.refreshIdentityMapResult();
            assertEquals("updated/21", describe((EvictionChild) client.executeQuery(refresh)));
        } finally {
            client.release();
        }
        assertEquals("updated/21", readChildDirectly(3));
        assertEquals("updated/21", readChildThroughParent(3));
    }

    @Test
    public void testPartialRefreshPreservesOmittedTag() {
        assumeTrue("Fetch groups require weaving", FetchGroupTracker.class.isAssignableFrom(EvictionChild.class));
        createChildAndTags(4, 30, 31);
        assertEquals("original/30", readChildDirectly(4));
        updateChildRow(4, 31);

        FetchGroup labelOnly = new FetchGroup();
        labelOnly.addAttribute("label");
        ReadObjectQuery refresh = new ReadObjectQuery(EvictionChild.class);
        refresh.setSelectionId(4);
        refresh.setFetchGroup(labelOnly);
        refresh.refreshIdentityMapResult();
        emf.unwrap(JpaEntityManagerFactory.class).getServerSession().executeQuery(refresh);

        assertEquals("updated/30", readChildDirectly(4));
    }

    @Test
    public void testRefreshClearsNullTag() {
        createChildAndTags(5, 40, 41);
        assertEquals("original/40", readChildDirectly(5));
        updateChildRow(5, null);
        emf.getCache().evict(EvictionChild.class, 5);
        assertEquals("updated/null", readChildThroughParent(5));
        assertEquals("updated/null", readChildDirectly(5));
    }

    @Test
    public void testPartialReadAfterEviction() {
        assumeTrue("Fetch groups require weaving",
                FetchGroupTracker.class.isAssignableFrom(EvictionChild.class));

        createChildAndTags(6, 50, 51);
        assertEquals("original/50", readChildDirectly(6));
        updateChildRow(6, 51);
        emf.getCache().evict(EvictionChild.class, 6);

        FetchGroup labelOnly = new FetchGroup();
        labelOnly.addAttribute("label");
        ReadObjectQuery read = new ReadObjectQuery(EvictionChild.class);
        read.setSelectionId(6);
        read.setFetchGroup(labelOnly);

        ClientSession client = emf.unwrap(JpaEntityManagerFactory.class)
                .getServerSession().acquireClientSession();
        try {
            assertEquals("updated", ((EvictionChild) client.executeQuery(read)).label);
        } finally {
            client.release();
        }

        assertEquals("updated/51", readChildDirectly(6));
    }

    @Test
    public void testEvictedSubclassReadThroughRootQuery() {
        createSubChildAndTags(7, 120, 121);
        assertEquals("original/120", readSubChildDirectly(7));
        updateSubChildRow(7, 121);
        emf.getCache().evict(EvictionSubChild.class, 7);

        ReadObjectQuery read = new ReadObjectQuery(EvictionBase.class);
        read.setSelectionId(7);

        ClientSession client = emf.unwrap(JpaEntityManagerFactory.class)
                .getServerSession().acquireClientSession();
        try {
            assertEquals("updated/121", describe((EvictionSubChild) client.executeQuery(read)));
        } finally {
            client.release();
        }

        assertEquals("updated/121", readSubChildDirectly(7));
    }

    @Test
    public void testRefreshExistingProtectedSubclassThroughRootQuery() {
        createSubChildAndTags(8, 130, 131);
        ClientSession client = emf.unwrap(JpaEntityManagerFactory.class).getServerSession().acquireClientSession();
        try {
            ReadObjectQuery read = new ReadObjectQuery(EvictionBase.class);
            read.setSelectionId(8);
            assertEquals("original/130", describe((EvictionSubChild) client.executeQuery(read)));

            updateSubChildRow(8, 131);
            emf.getCache().evict(EvictionSubChild.class, 8);
            ReadObjectQuery refresh = new ReadObjectQuery(EvictionBase.class);
            refresh.setSelectionId(8);
            refresh.refreshIdentityMapResult();
            assertEquals("updated/131", describe((EvictionSubChild) client.executeQuery(refresh)));
        } finally {
            client.release();
        }
        assertEquals("updated/131", readSubChildDirectly(8));
    }

    private void createSubChildAndTags(int childId, int oldTagId, int newTagId) {
        EntityManager em = emf.createEntityManager();
        try {
            em.getTransaction().begin();
            IsolatedTag oldTag = new IsolatedTag();
            oldTag.id = oldTagId;
            IsolatedTag newTag = new IsolatedTag();
            newTag.id = newTagId;
            EvictionSubChild child = new EvictionSubChild();
            child.id = childId;
            child.label = "original";
            child.tag = oldTag;
            em.persist(oldTag);
            em.persist(newTag);
            em.persist(child);
            em.getTransaction().commit();
        } finally {
            if (em.getTransaction().isActive()) {
                em.getTransaction().rollback();
            }
            em.close();
        }
    }

    private void updateSubChildRow(int childId, int newTagId) {
        EntityManager em = emf.createEntityManager();
        try {
            em.getTransaction().begin();
            assertEquals(1, em.createNativeQuery(
                    "UPDATE EVICTIONBASE SET LABEL = 'updated', TAG_ID = ? WHERE ID = ?")
                    .setParameter(1, newTagId).setParameter(2, childId).executeUpdate());
            em.getTransaction().commit();
        } finally {
            if (em.getTransaction().isActive()) {
                em.getTransaction().rollback();
            }
            em.close();
        }
    }

    private String readSubChildDirectly(int childId) {
        EntityManager em = emf.createEntityManager();
        try {
            return describe(em.find(EvictionSubChild.class, childId));
        } finally {
            em.close();
        }
    }

    private static String describe(EvictionSubChild child) {
        return child.label + "/" + (child.tag == null ? null : child.tag.id);
    }

    private void createChildAndTags(int childId, int oldTagId, int newTagId) {
        EntityManager em = emf.createEntityManager();
        try {
            em.getTransaction().begin();
            IsolatedTag oldTag = new IsolatedTag();
            oldTag.id = oldTagId;
            IsolatedTag newTag = new IsolatedTag();
            newTag.id = newTagId;
            EvictionParent parent = new EvictionParent();
            parent.id = childId;
            EvictionChild child = new EvictionChild();
            child.id = childId;
            child.label = "original";
            child.parent = parent;
            child.tag = oldTag;
            parent.children.add(child);
            em.persist(oldTag);
            em.persist(newTag);
            em.persist(parent);
            em.persist(child);
            em.getTransaction().commit();
        } finally {
            if (em.getTransaction().isActive()) {
                em.getTransaction().rollback();
            }
            em.close();
        }
    }

    private void updateChildRow(int childId, Integer newTagId) {
        EntityManager em = emf.createEntityManager();
        try {
            em.getTransaction().begin();
            // A bound null has no SQL type, and PostgreSQL rejects it for the integer TAG_ID column.
            if (newTagId == null) {
                assertEquals(1, em.createNativeQuery(
                        "UPDATE EVICTIONCHILD SET LABEL = 'updated', TAG_ID = NULL WHERE ID = ?")
                        .setParameter(1, childId).executeUpdate());
            } else {
                assertEquals(1, em.createNativeQuery(
                        "UPDATE EVICTIONCHILD SET LABEL = 'updated', TAG_ID = ? WHERE ID = ?")
                        .setParameter(1, newTagId).setParameter(2, childId).executeUpdate());
            }
            em.getTransaction().commit();
        } finally {
            if (em.getTransaction().isActive()) {
                em.getTransaction().rollback();
            }
            em.close();
        }
    }

    private String readChildThroughParent(int parentId) {
        EntityManager em = emf.createEntityManager();
        try {
            return describe(em.find(EvictionParent.class, parentId).children.get(0));
        } finally {
            em.close();
        }
    }

    private String readChildDirectly(int childId) {
        EntityManager em = emf.createEntityManager();
        try {
            return describe(em.find(EvictionChild.class, childId));
        } finally {
            em.close();
        }
    }

    private static String describe(EvictionChild child) {
        return child.label + "/" + (child.tag == null ? null : child.tag.id);
    }
}
