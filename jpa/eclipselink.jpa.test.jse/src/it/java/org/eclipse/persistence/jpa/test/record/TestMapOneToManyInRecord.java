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
import org.eclipse.persistence.jpa.test.record.model.RecordMapOneToManyChild;
import org.eclipse.persistence.jpa.test.record.model.RecordMapOneToManyContainer;
import org.eclipse.persistence.jpa.test.record.model.RecordMapOneToManyParent;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * A map-valued {@code @OneToMany} held inside an {@code @Embeddable} record.
 * Keys come from {@code @MapKeyColumn}; both keys and values must survive
 * {@code find()} after the record relationship is cloned.
 */
@RunWith(EmfRunner.class)
public class TestMapOneToManyInRecord {

    @Emf(createTables = DDLGen.DROP_CREATE, classes = {
            RecordMapOneToManyParent.class, RecordMapOneToManyContainer.class, RecordMapOneToManyChild.class })
    private EntityManagerFactory emf;

    @Test
    public void testFindPreservesMapKeysAndChildIdentity() {
        RecordMapOneToManyChild alpha = new RecordMapOneToManyChild("alpha");
        RecordMapOneToManyChild beta = new RecordMapOneToManyChild("beta");
        Map<String, RecordMapOneToManyChild> children = new LinkedHashMap<>();
        children.put("A", alpha);
        children.put("B", beta);

        EntityManager setup = emf.createEntityManager();
        try {
            setup.getTransaction().begin();
            setup.persist(new RecordMapOneToManyParent(1L, new RecordMapOneToManyContainer(children)));
            setup.getTransaction().commit();
        } finally {
            close(setup);
        }

        EntityManager em = emf.createEntityManager();
        try {
            RecordMapOneToManyParent found = em.find(RecordMapOneToManyParent.class, 1L);
            assertNotNull(found);
            Map<String, RecordMapOneToManyChild> loaded = found.getContainer().children();
            assertNotNull(loaded);
            assertEquals(2, loaded.size());
            assertTrue(loaded.containsKey("A"));
            assertTrue(loaded.containsKey("B"));
            assertEquals("alpha", loaded.get("A").getName());
            assertEquals("beta", loaded.get("B").getName());
            assertSame(em.find(RecordMapOneToManyChild.class, loaded.get("A").getId()), loaded.get("A"));
            assertSame(em.find(RecordMapOneToManyChild.class, loaded.get("B").getId()), loaded.get("B"));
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
