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

package org.eclipse.persistence.jpa.test.cache;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;

import org.eclipse.persistence.jpa.test.cache.model.ProtectedBulkOwner;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.junit.Assert;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(EmfRunner.class)
public class TestProtectedBulkUpdate {
    @Emf(createTables = DDLGen.DROP_CREATE, classes = ProtectedBulkOwner.class)
    private EntityManagerFactory emf;

    @Before
    public void warmSharedCache() {
        emf.runInTransaction(em -> {
            ProtectedBulkOwner owner = new ProtectedBulkOwner();
            owner.setId(1L);
            owner.setName("before");
            em.persist(owner);
        });
        try (EntityManager em = emf.createEntityManager()) {
            Assert.assertEquals("before", em.find(ProtectedBulkOwner.class, 1L).getName());
        }
    }

    @Test
    public void committedUpdateIsVisibleToTheNextEntityManager() {
        emf.runInTransaction(em -> {
            int updated = em.createQuery("UPDATE ProtectedBulkOwner p SET p.name = 'after' WHERE p.id = 1")
                    .executeUpdate();
            Assert.assertEquals(1, updated);
        });
        try (EntityManager em = emf.createEntityManager()) {
            Assert.assertEquals("after", em.find(ProtectedBulkOwner.class, 1L).getName());
        }
    }
}
