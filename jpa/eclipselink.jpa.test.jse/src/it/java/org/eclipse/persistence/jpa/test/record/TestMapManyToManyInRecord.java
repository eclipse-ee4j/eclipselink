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
import org.eclipse.persistence.jpa.test.record.model.RecordMapManyToManyChild;
import org.eclipse.persistence.jpa.test.record.model.RecordMapManyToManyContainer;
import org.eclipse.persistence.jpa.test.record.model.RecordMapManyToManyParent;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * A map-valued {@code @ManyToMany} held inside an {@code @Embeddable} record.
 * Keys come from {@code @MapKeyColumn}; both keys and values must survive
 * {@code find()} after the record relationship is cloned.
 */
@RunWith(EmfRunner.class)
public class TestMapManyToManyInRecord {

    @Emf(createTables = DDLGen.DROP_CREATE, classes = {
            RecordMapManyToManyParent.class, RecordMapManyToManyContainer.class, RecordMapManyToManyChild.class })
    private EntityManagerFactory emf;

    @Test
    public void testFindPreservesMapKeysAndChildIdentity() {
        RecordMapManyToManyChild alpha = new RecordMapManyToManyChild("alpha");
        RecordMapManyToManyChild beta = new RecordMapManyToManyChild("beta");
        Map<String, RecordMapManyToManyChild> children = new LinkedHashMap<>();
        children.put("A", alpha);
        children.put("B", beta);

        EntityManager setup = emf.createEntityManager();
        try {
            setup.getTransaction().begin();
            setup.persist(new RecordMapManyToManyParent(1L, new RecordMapManyToManyContainer(children)));
            setup.getTransaction().commit();
        } finally {
            close(setup);
        }

        EntityManager em = emf.createEntityManager();
        try {
            RecordMapManyToManyParent found = em.find(RecordMapManyToManyParent.class, 1L);
            assertNotNull(found);
            Map<String, RecordMapManyToManyChild> loaded = found.getContainer().children();
            assertNotNull(loaded);
            assertEquals(2, loaded.size());
            assertTrue(loaded.containsKey("A"));
            assertTrue(loaded.containsKey("B"));
            assertEquals("alpha", loaded.get("A").getName());
            assertEquals("beta", loaded.get("B").getName());
            assertSame(em.find(RecordMapManyToManyChild.class, loaded.get("A").getId()), loaded.get("A"));
            assertSame(em.find(RecordMapManyToManyChild.class, loaded.get("B").getId()), loaded.get("B"));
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
