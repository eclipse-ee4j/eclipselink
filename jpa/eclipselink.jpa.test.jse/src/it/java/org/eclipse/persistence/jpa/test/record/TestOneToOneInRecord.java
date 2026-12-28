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

package org.eclipse.persistence.jpa.test.record;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;

import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.jpa.test.record.model.RecordOneToOneChild;
import org.eclipse.persistence.jpa.test.record.model.RecordOneToOneContainer;
import org.eclipse.persistence.jpa.test.record.model.RecordOneToOneParent;
import org.eclipse.persistence.jpa.test.record.model.RecordUncascadedOneToOneContainer;
import org.eclipse.persistence.jpa.test.record.model.RecordUncascadedOneToOneParent;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * A {@code @OneToOne} held inside an {@code @Embeddable} record.
 */
@RunWith(EmfRunner.class)
public class TestOneToOneInRecord {

    @Emf(createTables = DDLGen.DROP_CREATE, classes = {
            RecordOneToOneParent.class, RecordOneToOneContainer.class, RecordOneToOneChild.class,
            RecordUncascadedOneToOneParent.class, RecordUncascadedOneToOneContainer.class })
    private EntityManagerFactory emf;

    @Test
    public void testRepersistParentDoesNotDuplicateChild() {
        EntityManager em = emf.createEntityManager();
        try {
            em.getTransaction().begin();
            RecordOneToOneChild child = new RecordOneToOneChild("child");
            RecordOneToOneParent parent = new RecordOneToOneParent(1L, new RecordOneToOneContainer(child));
            em.persist(parent);
            em.getTransaction().commit();
            em.clear();

            em.getTransaction().begin();
            RecordOneToOneParent loaded = em.find(RecordOneToOneParent.class, 1L);
            em.persist(loaded);
            em.getTransaction().commit();
            em.clear();

            RecordOneToOneParent found = em.find(RecordOneToOneParent.class, 1L);
            assertNotNull(found);
            assertNotNull(found.getContainer().child());
            assertEquals("child", found.getContainer().child().getName());
        } finally {
            close(em);
        }
    }

    @Test
    public void testPersistLoadedChildDoesNotDuplicate() {
        EntityManager em = emf.createEntityManager();
        try {
            em.getTransaction().begin();
            RecordOneToOneChild child = new RecordOneToOneChild("child");
            RecordOneToOneParent parent = new RecordOneToOneParent(7L, new RecordOneToOneContainer(child));
            em.persist(parent);
            em.getTransaction().commit();
            em.clear();

            em.getTransaction().begin();
            RecordOneToOneParent loaded = em.find(RecordOneToOneParent.class, 7L);
            RecordOneToOneChild loadedChild = loaded.getContainer().child();
            em.persist(loadedChild);
            em.getTransaction().commit();
            em.clear();

            RecordOneToOneParent found = em.find(RecordOneToOneParent.class, 7L);
            assertNotNull(found);
            assertNotNull(found.getContainer().child());
            assertEquals("child", found.getContainer().child().getName());
        } finally {
            close(em);
        }
    }

    @Test
    public void testCascadePersistKeepsSuppliedChild() {
        EntityManager em = emf.createEntityManager();
        try {
            RecordOneToOneChild child = new RecordOneToOneChild("original");
            RecordOneToOneParent parent = new RecordOneToOneParent(3L, new RecordOneToOneContainer(child));

            em.getTransaction().begin();
            em.persist(parent);
            child.setName("edited");
            assertTrue(em.contains(child));
            assertSame(child, parent.getContainer().child());
            em.getTransaction().commit();
            em.clear();

            RecordOneToOneParent found = em.find(RecordOneToOneParent.class, 3L);
            assertEquals("edited", found.getContainer().child().getName());
        } finally {
            close(em);
        }
    }

    @Test
    public void testMissingCascadePersistDoesNotInsertChild() {
        EntityManager em = emf.createEntityManager();
        try {
            RecordOneToOneChild child = new RecordOneToOneChild("transient");
            RecordUncascadedOneToOneParent parent = new RecordUncascadedOneToOneParent(4L,
                    new RecordUncascadedOneToOneContainer(child));

            em.getTransaction().begin();
            em.persist(parent);
            assertFalse(em.contains(child));
            try {
                em.flush();
                fail("flush must fail when the record references a transient child without cascade persist");
            } catch (RuntimeException thrown) {
                assertTrue(mentionsCascadePersist(thrown));
            }
        } finally {
            close(em);
        }

        EntityManager check = emf.createEntityManager();
        try {
            Long children = check.createQuery(
                    "SELECT COUNT(c) FROM RecordOneToOneChild c WHERE c.name = 'transient'", Long.class)
                    .getSingleResult();
            assertEquals(Long.valueOf(0L), children);
        } finally {
            check.close();
        }
    }

    private static boolean mentionsCascadePersist(Throwable thrown) {
        for (Throwable current = thrown; current != null; current = current.getCause()) {
            String message = current.getMessage();
            if (message != null && message.contains("cascade PERSIST")) {
                return true;
            }
        }
        return false;
    }

    private static void close(EntityManager em) {
        if (em.getTransaction().isActive()) {
            em.getTransaction().rollback();
        }
        em.close();
    }
}
