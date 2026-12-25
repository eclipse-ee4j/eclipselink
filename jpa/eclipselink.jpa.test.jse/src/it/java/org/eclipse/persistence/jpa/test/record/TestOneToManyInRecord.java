/*
 * Copyright (c) 2024 Oracle and/or its affiliates. All rights reserved.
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
import org.eclipse.persistence.jpa.test.record.model.RecordAggregateChildEntity;
import org.eclipse.persistence.jpa.test.record.model.RecordAggregateContainer;
import org.eclipse.persistence.jpa.test.record.model.RecordAggregateParentEntity;
import org.eclipse.persistence.jpa.test.record.model.RecordUncascadedContainer;
import org.eclipse.persistence.jpa.test.record.model.RecordUncascadedParent;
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
 * A {@code @OneToMany} held inside an {@code @Embeddable} record.
 */
@RunWith(EmfRunner.class)
public class TestOneToManyInRecord {

    @Emf(createTables = DDLGen.DROP_CREATE, classes = {
            RecordAggregateParentEntity.class, RecordAggregateContainer.class, RecordAggregateChildEntity.class,
            RecordUncascadedParent.class, RecordUncascadedContainer.class })
    private EntityManagerFactory emf;

    @Test
    public void testRepersistParentDoesNotDuplicateChild() {
        EntityManager em = emf.createEntityManager();
        try {
            em.getTransaction().begin();
            RecordAggregateChildEntity child = new RecordAggregateChildEntity("child");
            RecordAggregateParentEntity parent = new RecordAggregateParentEntity(1L, new RecordAggregateContainer(List.of(child)));
            em.persist(parent);
            em.getTransaction().commit();
            em.clear();

            em.getTransaction().begin();
            RecordAggregateParentEntity loaded = em.find(RecordAggregateParentEntity.class, 1L);
            em.persist(loaded);
            em.getTransaction().commit();
            em.clear();

            RecordAggregateParentEntity found = em.find(RecordAggregateParentEntity.class, 1L);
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
            RecordAggregateChildEntity child = new RecordAggregateChildEntity("child");
            RecordAggregateParentEntity parent = new RecordAggregateParentEntity(
                    7L, new RecordAggregateContainer(List.of(child)));
            em.persist(parent);
            em.getTransaction().commit();
            em.clear();

            em.getTransaction().begin();
            RecordAggregateParentEntity loaded = em.find(RecordAggregateParentEntity.class, 7L);
            RecordAggregateChildEntity loadedChild = loaded.getContainer().children().get(0);
            em.persist(loadedChild);
            em.getTransaction().commit();
            em.clear();

            RecordAggregateParentEntity found = em.find(RecordAggregateParentEntity.class, 7L);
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
            RecordAggregateChildEntity child = new RecordAggregateChildEntity("original");
            RecordAggregateParentEntity parent = new RecordAggregateParentEntity(3L,
                    new RecordAggregateContainer(new ArrayList<>(List.of(child))));

            em.getTransaction().begin();
            em.persist(parent);
            child.setName("edited");
            assertTrue(em.contains(child));
            assertSame(child, parent.getContainer().children().get(0));
            em.getTransaction().commit();
            em.clear();

            RecordAggregateParentEntity found = em.find(RecordAggregateParentEntity.class, 3L);
            assertEquals("edited", found.getContainer().children().get(0).getName());
        } finally {
            close(em);
        }
    }

    @Test
    public void testMissingCascadePersistDoesNotInsertChild() {
        EntityManager em = emf.createEntityManager();
        try {
            RecordAggregateChildEntity child = new RecordAggregateChildEntity("transient");
            RecordUncascadedParent parent = new RecordUncascadedParent(4L,
                    new RecordUncascadedContainer(new ArrayList<>(List.of(child))));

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
                    "SELECT COUNT(c) FROM RecordAggregateChildEntity c WHERE c.name = 'transient'", Long.class)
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
