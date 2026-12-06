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
//     12/06/2026: Doug Clarke
//       - #2856: map key is part of the identity of an embeddable element collection entry
//         (with Claude Code (Anthropic) AI assistance)
package org.eclipse.persistence.jpa.embeddable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;

import org.eclipse.persistence.jpa.embeddable.model.MapKeyAttr;
import org.eclipse.persistence.jpa.embeddable.model.MapKeyAttrProduct;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.jpa.test.framework.Property;
import org.junit.Assert;
import org.junit.Test;
import org.junit.runner.RunWith;

/**
 * An {@code @ElementCollection} of embeddables keyed by {@code @MapKeyColumn}
 * must treat entries under different map keys as different rows, even when the
 * embeddable column values are equal (issue #2856).
 */
@RunWith(EmfRunner.class)
public class TestMapKeyElementCollectionIdentity {

    @Emf(createTables = DDLGen.DROP_CREATE,
            classes = { MapKeyAttrProduct.class, MapKeyAttr.class })
    private EntityManagerFactory emf;

    @Emf(name = "noSharedCache", createTables = DDLGen.NONE,
            classes = { MapKeyAttrProduct.class, MapKeyAttr.class },
            properties = {
                    @Property(name = "eclipselink.cache.shared.default", value = "false") })
    private EntityManagerFactory uncachedEmf;

    @Test
    public void testAddEntryWithEqualValueInLaterTransaction() {
        long id = 1;
        persistProduct(id);
        inTransaction(em -> attributes(em, id).put("a", new MapKeyAttr("X", false)));
        assertKeys(id, List.of("a"));

        inTransaction(em -> attributes(em, id).put("b", new MapKeyAttr("X", false)));
        assertKeys(id, List.of("a", "b"));
    }

    @Test
    public void testAddTwoEntriesWithEqualValuesInOneUpdate() {
        long id = 2;
        persistProduct(id);
        inTransaction(em -> {
            Map<String, MapKeyAttr> attributes = attributes(em, id);
            attributes.put("a", new MapKeyAttr("X", true));
            attributes.put("b", new MapKeyAttr("X", true));
        });
        assertKeys(id, List.of("a", "b"));
    }

    @Test
    public void testRemoveOneOfTwoEntriesWithEqualValues() {
        long id = 3;
        persistProduct(id);
        inTransaction(em -> {
            Map<String, MapKeyAttr> attributes = attributes(em, id);
            attributes.put("a", new MapKeyAttr("X", false));
            attributes.put("b", new MapKeyAttr("X", false));
        });
        assertKeys(id, List.of("a", "b"));

        inTransaction(em -> attributes(em, id).remove("b"));
        assertKeys(id, List.of("a"));
    }

    @Test
    public void testMoveValueToAnotherKey() {
        long id = 4;
        persistProduct(id);
        inTransaction(em -> attributes(em, id).put("a", new MapKeyAttr("X", false)));

        inTransaction(em -> {
            Map<String, MapKeyAttr> attributes = attributes(em, id);
            attributes.put("b", attributes.remove("a"));
        });
        assertKeys(id, List.of("b"));
    }

    @Test
    public void testChangeValueUnderSameKey() {
        long id = 5;
        persistProduct(id);
        inTransaction(em -> {
            Map<String, MapKeyAttr> attributes = attributes(em, id);
            attributes.put("a", new MapKeyAttr("X", false));
            attributes.put("b", new MapKeyAttr("X", false));
        });

        inTransaction(em -> attributes(em, id).put("b", new MapKeyAttr("Y", true)));
        assertKeys(id, List.of("a", "b"));
        for (EntityManagerFactory factory : List.of(emf, uncachedEmf)) {
            assertValues(factory, id);
        }
    }

    private static void assertValues(EntityManagerFactory factory, long id) {
        EntityManager em = factory.createEntityManager();
        try {
            Map<String, MapKeyAttr> attributes = em.find(MapKeyAttrProduct.class, id).getAttributes();
            Assert.assertEquals("X", attributes.get("a").getValue());
            Assert.assertFalse(attributes.get("a").isFlag());
            Assert.assertEquals("Y", attributes.get("b").getValue());
            Assert.assertTrue(attributes.get("b").isFlag());
        } finally {
            em.close();
        }
    }

    private void persistProduct(long id) {
        inTransaction(em -> em.persist(new MapKeyAttrProduct(id, "product" + id)));
    }

    private static Map<String, MapKeyAttr> attributes(EntityManager em, long id) {
        return em.find(MapKeyAttrProduct.class, id).getAttributes();
    }

    private void inTransaction(Consumer<EntityManager> work) {
        EntityManager em = emf.createEntityManager();
        try {
            em.getTransaction().begin();
            work.accept(em);
            em.getTransaction().commit();
        } finally {
            if (em.getTransaction().isActive()) {
                em.getTransaction().rollback();
            }
            em.close();
        }
    }

    /** Map keys of the rows in the collection table, read with SQL. */
    private List<String> storedKeys(long id) {
        EntityManager em = emf.createEntityManager();
        try {
            List<?> rows = em.createNativeQuery(
                    "SELECT ATTR_KEY FROM MKA_PRODUCT_ATTR WHERE PRODUCT_ID = ? ORDER BY ATTR_KEY")
                    .setParameter(1, id)
                    .getResultList();
            List<String> keys = new ArrayList<>();
            for (Object row : rows) {
                keys.add(String.valueOf(row));
            }
            return keys;
        } finally {
            em.close();
        }
    }

    /** Map keys of the collection read back through JPA. */
    private static List<String> loadedKeys(EntityManagerFactory factory, long id) {
        EntityManager em = factory.createEntityManager();
        try {
            List<String> keys = new ArrayList<>(attributes(em, id).keySet());
            Collections.sort(keys);
            return keys;
        } finally {
            em.close();
        }
    }

    /**
     * Assert the map keys of the rows in the database, of the collection read through
     * the shared cache and of the collection read from the database through JPA.
     */
    private void assertKeys(long id, List<String> expected) {
        Assert.assertEquals("rows in MKA_PRODUCT_ATTR", expected, storedKeys(id));
        Assert.assertEquals("keys read through the shared cache", expected, loadedKeys(emf, id));
        Assert.assertEquals("keys read without the shared cache", expected, loadedKeys(uncachedEmf, id));
    }
}
