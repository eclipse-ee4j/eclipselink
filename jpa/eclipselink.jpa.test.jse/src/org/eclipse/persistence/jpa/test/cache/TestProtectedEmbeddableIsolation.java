/*
 * Copyright (c) 2026 Oracle and/or its affiliates. All rights reserved.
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
//     12/02/2026 - Jonathan S. Fisher
//       - 3092: Under PROTECTED isolation, a working copy shares its @Embedded instance with the shared cache original
package org.eclipse.persistence.jpa.test.cache;

import java.util.List;

import javax.persistence.EntityManager;
import javax.persistence.EntityManagerFactory;

import org.eclipse.persistence.config.QueryHints;
import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.descriptors.copying.PersistenceEntityCopyPolicy;
import org.eclipse.persistence.jpa.JpaEntityManager;
import org.eclipse.persistence.jpa.JpaEntityManagerFactory;
import org.eclipse.persistence.jpa.test.cache.model.ProtectedEmbedDetails;
import org.eclipse.persistence.jpa.test.cache.model.ProtectedEmbedOwner;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.jpa.test.framework.SQLCallListener;
import org.junit.Assert;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(EmfRunner.class)
public class TestProtectedEmbeddableIsolation {
    @Emf(createTables = DDLGen.DROP_CREATE, classes = { ProtectedEmbedOwner.class, ProtectedEmbedDetails.class })
    private EntityManagerFactory emf;

    @SQLCallListener
    private List<String> sql;

    @Before
    public void before() {
        EntityManager em = emf.createEntityManager();
        try {
            em.getTransaction().begin();
            em.createQuery("DELETE FROM ProtectedEmbedOwner o").executeUpdate();
            ProtectedEmbedDetails details = new ProtectedEmbedDetails();
            details.setValue("original");
            details.setNote("note");
            ProtectedEmbedOwner owner = new ProtectedEmbedOwner();
            owner.setId(1);
            owner.setDetails(details);
            em.persist(owner);
            em.getTransaction().commit();
            em.clear();
            readOwner(em);
        } finally {
            if (em.getTransaction().isActive()) {
                em.getTransaction().rollback();
            }
            em.close();
        }
    }

    @Test
    public void testUncommittedEmbeddableChangeNotVisibleToOtherEntityManager() {
        ClassDescriptor descriptor = emf.unwrap(JpaEntityManagerFactory.class).getDatabaseSession().getDescriptor(ProtectedEmbedOwner.class);
        Assert.assertTrue("Owner must use PROTECTED isolation", descriptor.getCachePolicy().isProtectedIsolation());
        Assert.assertTrue("Owner must be woven (PersistenceEntityCopyPolicy)", descriptor.getCopyPolicy() instanceof PersistenceEntityCopyPolicy);

        EntityManager em1 = emf.createEntityManager();
        EntityManager em2 = emf.createEntityManager();
        try {
            em1.getTransaction().begin();
            sql.clear();
            ProtectedEmbedOwner owner1 = readOwner(em1);
            Assert.assertFalse("em1 read must go to the database", sql.isEmpty());
            sql.clear();
            ProtectedEmbedOwner owner2 = readOwner(em2);
            Assert.assertFalse("em2 read must go to the database", sql.isEmpty());

            owner1.getDetails().setValue("changed");

            Assert.assertEquals("em2 must not see em1's uncommitted embeddable change", "original", owner2.getDetails().getValue());
        } finally {
            if (em1.getTransaction().isActive()) {
                em1.getTransaction().rollback();
            }
            em1.close();
            em2.close();
        }
    }

    @Test
    public void testEmbeddableChangeIsWrittenAfterOtherEntityManagerReads() {
        EntityManager em1 = emf.createEntityManager();
        EntityManager em2 = emf.createEntityManager();
        EntityManager em3 = emf.createEntityManager();
        try {
            em1.getTransaction().begin();
            ProtectedEmbedOwner owner1 = readOwner(em1);
            readOwner(em2);

            owner1.getDetails().setValue("changed");
            sql.clear();
            em1.getTransaction().commit();

            boolean foundUpdate = false;
            for (int i = 0; i < sql.size(); i++) {
                if (sql.get(i).startsWith("UPDATE")) {
                    foundUpdate = true;
                }
            }
            Assert.assertTrue("Commit should issue an UPDATE. All SQL: " + sql, foundUpdate);

            emf.getCache().evictAll();
            Assert.assertEquals("The embeddable change must be in the database", "changed", readOwner(em3).getDetails().getValue());
        } finally {
            if (em1.getTransaction().isActive()) {
                em1.getTransaction().rollback();
            }
            em1.close();
            em2.close();
            em3.close();
        }
    }

    @Test
    public void testPartialFetchEmbeddableUnfetchedAttributeLoads() {
        EntityManager em = emf.createEntityManager();
        try {
            ProtectedEmbedOwner owner = readPartialOwner(em);
            Assert.assertEquals("Fetched embeddable attribute", "original", owner.getDetails().getValue());
            Assert.assertEquals("Unfetched embeddable attribute must load", "note", owner.getDetails().getNote());
        } finally {
            em.close();
        }
    }

    @Test
    public void testPartialFetchEmbeddableUnfetchedAttributeChangeIsWritten() {
        EntityManager em1 = emf.createEntityManager();
        EntityManager em2 = emf.createEntityManager();
        try {
            em1.getTransaction().begin();
            readPartialOwner(em1).getDetails().setNote("changed");
            sql.clear();
            em1.getTransaction().commit();

            boolean foundUpdate = false;
            for (int i = 0; i < sql.size(); i++) {
                if (sql.get(i).startsWith("UPDATE")) {
                    foundUpdate = true;
                }
            }
            Assert.assertTrue("Commit should issue an UPDATE. All SQL: " + sql, foundUpdate);

            emf.getCache().evictAll();
            Assert.assertEquals("The embeddable change must be in the database", "changed", readOwner(em2).getDetails().getNote());
        } finally {
            if (em1.getTransaction().isActive()) {
                em1.getTransaction().rollback();
            }
            em1.close();
            em2.close();
        }
    }

    @Test
    public void testPartialReadKeepsReadOnlyEmbeddablePrivate() {
        EntityManager em1 = emf.createEntityManager();
        EntityManager em2 = emf.createEntityManager();
        try {
            em1.unwrap(JpaEntityManager.class).getUnitOfWork().addReadOnlyClass(ProtectedEmbedDetails.class);
            em2.unwrap(JpaEntityManager.class).getUnitOfWork().addReadOnlyClass(ProtectedEmbedDetails.class);
            Assert.assertNotSame(readPartialOwner(em1).getDetails(), readPartialOwner(em2).getDetails());
        } finally {
            em1.close();
            em2.close();
        }
    }

    private ProtectedEmbedOwner readPartialOwner(EntityManager em) {
        return em.createQuery("SELECT o FROM ProtectedEmbedOwner o", ProtectedEmbedOwner.class)
                .setHint(QueryHints.FETCH_GROUP_ATTRIBUTE, "details.value")
                .getSingleResult();
    }

    private ProtectedEmbedOwner readOwner(EntityManager em) {
        return em.createQuery("SELECT o FROM ProtectedEmbedOwner o", ProtectedEmbedOwner.class).getSingleResult();
    }
}
