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
import org.eclipse.persistence.jpa.test.record.model.RecordMapKeyEmbeddable;
import org.eclipse.persistence.jpa.test.record.model.RecordMapKeyEmbeddableChild;
import org.eclipse.persistence.jpa.test.record.model.RecordMapKeyEmbeddableContainer;
import org.eclipse.persistence.jpa.test.record.model.RecordMapKeyEmbeddableParent;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertTrue;

/**
 * Map-valued {@code @ManyToMany} inside a record embeddable with a record
 * embeddable map key. Each persistence context must receive its own key instance.
 */
@RunWith(EmfRunner.class)
public class TestMapKeyEmbeddableInRecord {

    @Emf(createTables = DDLGen.DROP_CREATE, classes = {
            RecordMapKeyEmbeddableParent.class, RecordMapKeyEmbeddableContainer.class,
            RecordMapKeyEmbeddableChild.class, RecordMapKeyEmbeddable.class })
    private EntityManagerFactory emf;

    @Test
    public void testEmbeddableMapKeysAreNotSharedAcrossPersistenceContexts() {
        RecordMapKeyEmbeddable keyA = new RecordMapKeyEmbeddable("A");
        RecordMapKeyEmbeddable keyB = new RecordMapKeyEmbeddable("B");
        Map<RecordMapKeyEmbeddable, RecordMapKeyEmbeddableChild> children = new LinkedHashMap<>();
        children.put(keyA, new RecordMapKeyEmbeddableChild("alpha"));
        children.put(keyB, new RecordMapKeyEmbeddableChild("beta"));

        EntityManager setup = emf.createEntityManager();
        try {
            setup.getTransaction().begin();
            setup.persist(new RecordMapKeyEmbeddableParent(1L, new RecordMapKeyEmbeddableContainer(children)));
            setup.getTransaction().commit();
        } finally {
            close(setup);
        }

        EntityManager first = emf.createEntityManager();
        EntityManager second = emf.createEntityManager();
        try {
            Map<RecordMapKeyEmbeddable, RecordMapKeyEmbeddableChild> firstMap =
                    first.find(RecordMapKeyEmbeddableParent.class, 1L).getContainer().children();
            Map<RecordMapKeyEmbeddable, RecordMapKeyEmbeddableChild> secondMap =
                    second.find(RecordMapKeyEmbeddableParent.class, 1L).getContainer().children();
            assertNotNull(firstMap);
            assertNotNull(secondMap);
            assertEquals(2, firstMap.size());
            assertEquals(2, secondMap.size());

            RecordMapKeyEmbeddable firstKeyA = findKey(firstMap, "A");
            RecordMapKeyEmbeddable secondKeyA = findKey(secondMap, "A");
            assertNotNull(firstKeyA);
            assertNotNull(secondKeyA);
            assertEquals(firstKeyA, secondKeyA);
            assertNotSame("embeddable map keys must not be shared across persistence contexts",
                    firstKeyA, secondKeyA);
            assertEquals("alpha", firstMap.get(firstKeyA).getName());
            assertEquals("alpha", secondMap.get(secondKeyA).getName());
            assertTrue(secondMap.containsKey(new RecordMapKeyEmbeddable("B")));
        } finally {
            close(first);
            close(second);
        }
    }

    private static RecordMapKeyEmbeddable findKey(Map<RecordMapKeyEmbeddable, ?> map, String code) {
        for (RecordMapKeyEmbeddable key : map.keySet()) {
            if (code.equals(key.code())) {
                return key;
            }
        }
        return null;
    }

    private static void close(EntityManager em) {
        if (em.getTransaction().isActive()) {
            em.getTransaction().rollback();
        }
        em.close();
    }
}
