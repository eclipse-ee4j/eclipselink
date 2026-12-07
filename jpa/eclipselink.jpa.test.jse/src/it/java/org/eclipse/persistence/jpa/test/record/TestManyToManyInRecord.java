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
import org.eclipse.persistence.jpa.test.record.model.RecordManyToManyChild;
import org.eclipse.persistence.jpa.test.record.model.RecordManyToManyContainer;
import org.eclipse.persistence.jpa.test.record.model.RecordManyToManyParent;
import org.eclipse.persistence.jpa.test.record.model.RecordUncascadedManyToManyContainer;
import org.eclipse.persistence.jpa.test.record.model.RecordUncascadedManyToManyParent;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * A {@code @ManyToMany} held inside an {@code @Embeddable} record.
 */
@RunWith(EmfRunner.class)
public class TestManyToManyInRecord {

    @Emf(createTables = DDLGen.DROP_CREATE, classes = {
            RecordManyToManyParent.class, RecordManyToManyContainer.class, RecordManyToManyChild.class,
            RecordUncascadedManyToManyParent.class, RecordUncascadedManyToManyContainer.class })
    private EntityManagerFactory emf;

    @Test
    public void testRepersistParentDoesNotDuplicateChild() {
        EntityManager em = emf.createEntityManager();
        try {
            em.getTransaction().begin();
            RecordManyToManyChild child = new RecordManyToManyChild("child");
            RecordManyToManyParent parent = new RecordManyToManyParent(1L,
                    new RecordManyToManyContainer(List.of(child)));
            em.persist(parent);
            em.getTransaction().commit();
            em.clear();

            em.getTransaction().begin();
            RecordManyToManyParent loaded = em.find(RecordManyToManyParent.class, 1L);
            em.persist(loaded);
            em.getTransaction().commit();
            em.clear();

            RecordManyToManyParent found = em.find(RecordManyToManyParent.class, 1L);
            assertNotNull(found);
            assertEquals(1, found.getContainer().children().size());
            assertEquals("child", found.getContainer().children().get(0).getName());
        } finally {
            close(em);
        }
    }

    @Test
    public void testPersistLoadedChildDoesNotDuplicate() {
        EntityManager em = emf.createEntityManager();
        try {
            em.getTransaction().begin();
            RecordManyToManyChild child = new RecordManyToManyChild("child");
            RecordManyToManyParent parent = new RecordManyToManyParent(7L,
                    new RecordManyToManyContainer(List.of(child)));
            em.persist(parent);
            em.getTransaction().commit();
            em.clear();

            em.getTransaction().begin();
            RecordManyToManyParent loaded = em.find(RecordManyToManyParent.class, 7L);
            RecordManyToManyChild loadedChild = loaded.getContainer().children().get(0);
            em.persist(loadedChild);
            em.getTransaction().commit();
            em.clear();

            RecordManyToManyParent found = em.find(RecordManyToManyParent.class, 7L);
            assertNotNull(found);
            assertEquals(1, found.getContainer().children().size());
            assertEquals("child", found.getContainer().children().get(0).getName());
        } finally {
            close(em);
        }
    }

    @Test
    public void testCascadePersistKeepsSuppliedChild() {
        EntityManager em = emf.createEntityManager();
        try {
            RecordManyToManyChild child = new RecordManyToManyChild("original");
            RecordManyToManyParent parent = new RecordManyToManyParent(3L,
                    new RecordManyToManyContainer(new ArrayList<>(List.of(child))));

            em.getTransaction().begin();
            em.persist(parent);
            child.setName("edited");
            assertTrue(em.contains(child));
            assertSame(child, parent.getContainer().children().get(0));
            em.getTransaction().commit();
            em.clear();

            RecordManyToManyParent found = em.find(RecordManyToManyParent.class, 3L);
            assertEquals("edited", found.getContainer().children().get(0).getName());
        } finally {
            close(em);
        }
    }

    @Test
    public void testMissingCascadePersistDoesNotInsertChild() {
        EntityManager em = emf.createEntityManager();
        try {
            RecordManyToManyChild child = new RecordManyToManyChild("transient");
            RecordUncascadedManyToManyParent parent = new RecordUncascadedManyToManyParent(4L,
                    new RecordUncascadedManyToManyContainer(new ArrayList<>(List.of(child))));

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
                    "SELECT COUNT(c) FROM RecordManyToManyChild c WHERE c.name = 'transient'", Long.class)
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
