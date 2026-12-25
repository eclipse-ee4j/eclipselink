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
import org.eclipse.persistence.jpa.test.record.model.RecordMapKeyEntity;
import org.eclipse.persistence.jpa.test.record.model.RecordMapKeyJoinChild;
import org.eclipse.persistence.jpa.test.record.model.RecordMapKeyJoinContainer;
import org.eclipse.persistence.jpa.test.record.model.RecordMapKeyJoinParent;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * Map-valued {@code @OneToMany} with entity keys ({@code @MapKeyJoinColumn}).
 * Covers the to-one key association path when cloning a record embeddable map.
 */
@RunWith(EmfRunner.class)
public class TestMapKeyJoinOneToManyInRecord {

    @Emf(createTables = DDLGen.DROP_CREATE, classes = {
            RecordMapKeyJoinParent.class, RecordMapKeyJoinContainer.class, RecordMapKeyJoinChild.class,
            RecordMapKeyEntity.class })
    private EntityManagerFactory emf;

    @Test
    public void testFindPreservesEntityMapKeysAndChildIdentity() {
        RecordMapKeyEntity keyA = new RecordMapKeyEntity(10L, "A");
        RecordMapKeyEntity keyB = new RecordMapKeyEntity(20L, "B");
        RecordMapKeyJoinChild alpha = new RecordMapKeyJoinChild("alpha");
        RecordMapKeyJoinChild beta = new RecordMapKeyJoinChild("beta");
        Map<RecordMapKeyEntity, RecordMapKeyJoinChild> children = new LinkedHashMap<>();
        children.put(keyA, alpha);
        children.put(keyB, beta);

        EntityManager setup = emf.createEntityManager();
        try {
            setup.getTransaction().begin();
            setup.persist(keyA);
            setup.persist(keyB);
            setup.persist(new RecordMapKeyJoinParent(1L, new RecordMapKeyJoinContainer(children)));
            setup.getTransaction().commit();
        } finally {
            close(setup);
        }

        EntityManager em = emf.createEntityManager();
        try {
            RecordMapKeyJoinParent found = em.find(RecordMapKeyJoinParent.class, 1L);
            assertNotNull(found);
            Map<RecordMapKeyEntity, RecordMapKeyJoinChild> loaded = found.getContainer().children();
            assertNotNull(loaded);
            assertEquals(2, loaded.size());

            RecordMapKeyEntity managedKeyA = em.find(RecordMapKeyEntity.class, 10L);
            RecordMapKeyEntity managedKeyB = em.find(RecordMapKeyEntity.class, 20L);
            assertTrue(loaded.containsKey(managedKeyA));
            assertTrue(loaded.containsKey(managedKeyB));
            assertEquals("alpha", loaded.get(managedKeyA).getName());
            assertEquals("beta", loaded.get(managedKeyB).getName());
            assertSame(em.find(RecordMapKeyJoinChild.class, loaded.get(managedKeyA).getId()), loaded.get(managedKeyA));
            assertSame(em.find(RecordMapKeyJoinChild.class, loaded.get(managedKeyB).getId()), loaded.get(managedKeyB));
        } finally {
            close(em);
        }
    }

    private static void close(EntityManager em) {
        if (em.getTransaction().isActive()) {
            em.getTransaction().rollback();
        }
        em.close();
    }
}
