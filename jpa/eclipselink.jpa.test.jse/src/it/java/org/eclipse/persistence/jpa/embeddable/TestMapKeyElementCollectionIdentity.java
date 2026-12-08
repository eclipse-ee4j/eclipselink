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
import java.util.function.Function;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;

import org.eclipse.persistence.jpa.embeddable.model.MapKeyAttr;
import org.eclipse.persistence.jpa.embeddable.model.MapKeyAttrBinaryConverter;
import org.eclipse.persistence.jpa.embeddable.model.MapKeyAttrCategory;
import org.eclipse.persistence.jpa.embeddable.model.MapKeyAttrCode;
import org.eclipse.persistence.jpa.embeddable.model.MapKeyAttrProduct;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.jpa.test.framework.Property;
import org.eclipse.persistence.jpa.test.framework.SQLCallListener;
import org.junit.Assert;
import org.junit.Test;
import org.junit.runner.RunWith;

/**
 * An {@code @ElementCollection} of embeddables held in a map must treat entries
 * under different map keys as different rows, even when the embeddable column
 * values are equal (issue #2856). Covers basic ({@code @MapKeyColumn}), entity
 * ({@code @MapKeyJoinColumn}), embeddable and converted binary map keys, and
 * distinct map keys that have the same hash code.
 */
@RunWith(EmfRunner.class)
public class TestMapKeyElementCollectionIdentity {

    /** Map keys of the rows of a product, read with SQL. */
    private static final String STRING_KEYS =
            "SELECT ATTR_KEY FROM MKA_PRODUCT_ATTR WHERE PRODUCT_ID = ? ORDER BY ATTR_KEY";
    private static final String CATEGORY_KEYS =
            "SELECT CATEGORY_ID FROM MKA_PRODUCT_CAT_ATTR WHERE PRODUCT_ID = ? ORDER BY CATEGORY_ID";
    private static final String CODE_KEYS =
            "SELECT CODE_NAME FROM MKA_PRODUCT_CODE_ATTR WHERE PRODUCT_ID = ? ORDER BY CODE_NAME";

    /** Map keys of a product, read through JPA. */
    private static final Function<MapKeyAttrProduct, List<String>> STRING_MAP =
            product -> new ArrayList<>(product.getAttributes().keySet());
    private static final Function<MapKeyAttrProduct, List<String>> CATEGORY_MAP = product -> {
        List<String> keys = new ArrayList<>();
        for (MapKeyAttrCategory category : product.getCategoryAttributes().keySet()) {
            keys.add(String.valueOf(category.getId()));
        }
        return keys;
    };
    private static final Function<MapKeyAttrProduct, List<String>> CODE_MAP = product -> {
        List<String> keys = new ArrayList<>();
        for (MapKeyAttrCode code : product.getCodeAttributes().keySet()) {
            keys.add(code.getName());
        }
        return keys;
    };

    private static final Function<MapKeyAttrProduct, List<String>> BINARY_MAP =
            product -> new ArrayList<>(product.getBinaryKeyAttributes().keySet());

    @Emf(createTables = DDLGen.DROP_CREATE,
            classes = { MapKeyAttrProduct.class, MapKeyAttr.class, MapKeyAttrCategory.class, MapKeyAttrCode.class,
                    MapKeyAttrBinaryConverter.class })
    private EntityManagerFactory emf;

    @Emf(name = "noSharedCache", createTables = DDLGen.NONE,
            classes = { MapKeyAttrProduct.class, MapKeyAttr.class, MapKeyAttrCategory.class, MapKeyAttrCode.class,
                    MapKeyAttrBinaryConverter.class },
            properties = {
                    @Property(name = "eclipselink.cache.shared.default", value = "false") })
    private EntityManagerFactory uncachedEmf;

    /** SQL issued through {@link #emf}. */
    @SQLCallListener
    private List<String> sql;

    // Basic map key (@MapKeyColumn)

    @Test
    public void testAddEntryWithEqualValueInLaterTransaction() {
        long id = 1;
        persistProduct(id);
        inTransaction(em -> attributes(em, id).put("a", new MapKeyAttr("X", false)));
        assertStringKeys(id, List.of("a"));

        inTransaction(em -> attributes(em, id).put("b", new MapKeyAttr("X", false)));
        assertStringKeys(id, List.of("a", "b"));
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
        assertStringKeys(id, List.of("a", "b"));
    }

    @Test
    public void testRemoveOneOfTwoEntriesWithEqualValues() {
        long id = 3;
        persistProductWithEqualAttributes(id);

        inTransaction(em -> attributes(em, id).remove("b"));
        assertStringKeys(id, List.of("a"));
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
        assertStringKeys(id, List.of("b"));
    }

    @Test
    public void testChangeValueUnderSameKey() {
        long id = 5;
        persistProductWithEqualAttributes(id);

        inTransaction(em -> attributes(em, id).put("b", new MapKeyAttr("Y", true)));
        assertStringKeys(id, List.of("a", "b"));
        for (EntityManagerFactory factory : List.of(emf, uncachedEmf)) {
            EntityManager em = factory.createEntityManager();
            try {
                Map<String, MapKeyAttr> attributes = attributes(em, id);
                assertAttr("X", false, attributes.get("a"));
                assertAttr("Y", true, attributes.get("b"));
            } finally {
                em.close();
            }
        }
    }

    // Detached entity merged back

    @Test
    public void testMergeDetachedWithAddedEqualValue() {
        long id = 6;
        persistProduct(id);
        inTransaction(em -> attributes(em, id).put("a", new MapKeyAttr("X", false)));

        MapKeyAttrProduct detached = detachedProduct(id);
        detached.getAttributes().put("b", new MapKeyAttr("X", false));
        inTransaction(em -> em.merge(detached));
        assertStringKeys(id, List.of("a", "b"));
    }

    @Test
    public void testMergeDetachedWithRemovedEqualValue() {
        long id = 7;
        persistProductWithEqualAttributes(id);

        MapKeyAttrProduct detached = detachedProduct(id);
        detached.getAttributes().remove("a");
        inTransaction(em -> em.merge(detached));
        assertStringKeys(id, List.of("b"));
    }

    // Entity map key (@MapKeyJoinColumn)

    @Test
    public void testEntityKeyAddAndRemoveEqualValues() {
        long id = 8;
        long first = 81;
        long second = 82;
        persistProduct(id);
        inTransaction(em -> {
            em.persist(new MapKeyAttrCategory(first, "first"));
            em.persist(new MapKeyAttrCategory(second, "second"));
        });
        inTransaction(em -> categoryAttributes(em, id).put(category(em, first), new MapKeyAttr("X", false)));
        assertCategoryKeys(id, List.of("81"));

        inTransaction(em -> categoryAttributes(em, id).put(category(em, second), new MapKeyAttr("X", false)));
        assertCategoryKeys(id, List.of("81", "82"));

        inTransaction(em -> categoryAttributes(em, id).remove(category(em, first)));
        assertCategoryKeys(id, List.of("82"));
    }

    @Test
    public void testEntityKeyChangeValueUnderSameKey() {
        long id = 9;
        long first = 91;
        long second = 92;
        persistProduct(id);
        inTransaction(em -> {
            em.persist(new MapKeyAttrCategory(first, "first"));
            em.persist(new MapKeyAttrCategory(second, "second"));
        });
        inTransaction(em -> {
            Map<MapKeyAttrCategory, MapKeyAttr> attributes = categoryAttributes(em, id);
            attributes.put(category(em, first), new MapKeyAttr("X", false));
            attributes.put(category(em, second), new MapKeyAttr("X", false));
        });

        inTransaction(em -> categoryAttributes(em, id).put(category(em, second), new MapKeyAttr("Y", true)));
        assertCategoryKeys(id, List.of("91", "92"));
        for (EntityManagerFactory factory : List.of(emf, uncachedEmf)) {
            EntityManager em = factory.createEntityManager();
            try {
                Map<MapKeyAttrCategory, MapKeyAttr> attributes = categoryAttributes(em, id);
                assertAttr("X", false, attributes.get(category(em, first)));
                assertAttr("Y", true, attributes.get(category(em, second)));
            } finally {
                em.close();
            }
        }
    }

    // Embeddable map key

    @Test
    public void testEmbeddableKeyAddAndRemoveEqualValues() {
        long id = 10;
        persistProduct(id);
        inTransaction(em -> codeAttributes(em, id).put(new MapKeyAttrCode("g", "a"), new MapKeyAttr("X", false)));
        assertCodeKeys(id, List.of("a"));

        inTransaction(em -> codeAttributes(em, id).put(new MapKeyAttrCode("g", "b"), new MapKeyAttr("X", false)));
        assertCodeKeys(id, List.of("a", "b"));

        inTransaction(em -> codeAttributes(em, id).remove(new MapKeyAttrCode("g", "a")));
        assertCodeKeys(id, List.of("b"));
    }

    @Test
    public void testEmbeddableKeyChangeValueUnderSameKey() {
        long id = 11;
        persistProduct(id);
        inTransaction(em -> {
            Map<MapKeyAttrCode, MapKeyAttr> attributes = codeAttributes(em, id);
            attributes.put(new MapKeyAttrCode("g", "a"), new MapKeyAttr("X", false));
            attributes.put(new MapKeyAttrCode("g", "b"), new MapKeyAttr("X", false));
        });

        inTransaction(em -> codeAttributes(em, id).put(new MapKeyAttrCode("g", "b"), new MapKeyAttr("Y", true)));
        assertCodeKeys(id, List.of("a", "b"));
        for (EntityManagerFactory factory : List.of(emf, uncachedEmf)) {
            EntityManager em = factory.createEntityManager();
            try {
                Map<MapKeyAttrCode, MapKeyAttr> attributes = codeAttributes(em, id);
                assertAttr("X", false, attributes.get(new MapKeyAttrCode("g", "a")));
                assertAttr("Y", true, attributes.get(new MapKeyAttrCode("g", "b")));
            } finally {
                em.close();
            }
        }
    }

    // Distinct map keys with the same hash code ("Aa" and "BB")

    @Test
    public void testCollidingKeysAddAndRemoveEqualValues() {
        long id = 12;
        Assert.assertEquals("Aa".hashCode(), "BB".hashCode());
        persistProduct(id);
        inTransaction(em -> attributes(em, id).put("Aa", new MapKeyAttr("X", false)));
        assertStringKeys(id, List.of("Aa"));

        inTransaction(em -> attributes(em, id).put("BB", new MapKeyAttr("X", false)));
        assertStringKeys(id, List.of("Aa", "BB"));

        inTransaction(em -> attributes(em, id).remove("Aa"));
        assertStringKeys(id, List.of("BB"));
    }

    @Test
    public void testCollidingKeysChangeValueUnderSameKey() {
        long id = 13;
        persistProduct(id);
        inTransaction(em -> {
            Map<String, MapKeyAttr> attributes = attributes(em, id);
            attributes.put("Aa", new MapKeyAttr("X", false));
            attributes.put("BB", new MapKeyAttr("X", false));
        });

        inTransaction(em -> attributes(em, id).put("BB", new MapKeyAttr("Y", true)));
        assertStringKeys(id, List.of("Aa", "BB"));
        for (EntityManagerFactory factory : List.of(emf, uncachedEmf)) {
            EntityManager em = factory.createEntityManager();
            try {
                Map<String, MapKeyAttr> attributes = attributes(em, id);
                assertAttr("X", false, attributes.get("Aa"));
                assertAttr("Y", true, attributes.get("BB"));
            } finally {
                em.close();
            }
        }
    }

    @Test
    public void testCollidingEmbeddableKeysAddAndRemoveEqualValues() {
        long id = 14;
        persistProduct(id);
        inTransaction(em -> codeAttributes(em, id).put(new MapKeyAttrCode("g", "Aa"), new MapKeyAttr("X", false)));
        assertCodeKeys(id, List.of("Aa"));

        inTransaction(em -> codeAttributes(em, id).put(new MapKeyAttrCode("g", "BB"), new MapKeyAttr("X", false)));
        assertCodeKeys(id, List.of("Aa", "BB"));

        inTransaction(em -> codeAttributes(em, id).remove(new MapKeyAttrCode("g", "Aa")));
        assertCodeKeys(id, List.of("BB"));
    }

    // Map key converted to a binary column

    @Test
    public void testBinaryKeyAddLeavesExistingRowUntouched() {
        long id = 15;
        persistProduct(id);
        inTransaction(em -> binaryKeyAttributes(em, id).put("first", new MapKeyAttr("X", false)));
        Assert.assertEquals(List.of("first"), loadedKeys(uncachedEmf, BINARY_MAP, id));

        sql.clear();
        inTransaction(em -> binaryKeyAttributes(em, id).put("second", new MapKeyAttr("Y", true)));
        List<String> writes = new ArrayList<>();
        for (String statement : sql) {
            if (statement != null && statement.contains("MKA_PRODUCT_BIN_ATTR") && !statement.trim().toUpperCase().startsWith("SELECT")) {
                writes.add(statement);
            }
        }
        // Only the new entry is written: the row of "first" is neither deleted nor inserted again.
        Assert.assertEquals(writes.toString(), 1, writes.size());
        Assert.assertTrue(writes.toString(), writes.get(0).trim().toUpperCase().startsWith("INSERT"));
        Assert.assertEquals(List.of("first", "second"), loadedKeys(emf, BINARY_MAP, id));
        Assert.assertEquals(List.of("first", "second"), loadedKeys(uncachedEmf, BINARY_MAP, id));
    }

    @Test
    public void testBinaryKeyAddEntryWithEqualValueInLaterTransaction() {
        long id = 16;
        persistProduct(id);
        inTransaction(em -> binaryKeyAttributes(em, id).put("first", new MapKeyAttr("X", false)));

        inTransaction(em -> binaryKeyAttributes(em, id).put("second", new MapKeyAttr("X", false)));
        Assert.assertEquals(List.of("first", "second"), loadedKeys(emf, BINARY_MAP, id));
        Assert.assertEquals(List.of("first", "second"), loadedKeys(uncachedEmf, BINARY_MAP, id));
    }

    private void persistProduct(long id) {
        inTransaction(em -> em.persist(new MapKeyAttrProduct(id, "product" + id)));
    }

    /** A product with entries "a" and "b" holding equal values, written by an update. */
    private void persistProductWithEqualAttributes(long id) {
        persistProduct(id);
        inTransaction(em -> {
            Map<String, MapKeyAttr> attributes = attributes(em, id);
            attributes.put("a", new MapKeyAttr("X", false));
            attributes.put("b", new MapKeyAttr("X", false));
        });
        assertStringKeys(id, List.of("a", "b"));
    }

    /** A detached product whose attributes have been loaded. */
    private MapKeyAttrProduct detachedProduct(long id) {
        EntityManager em = emf.createEntityManager();
        try {
            MapKeyAttrProduct product = em.find(MapKeyAttrProduct.class, id);
            product.getAttributes().size();
            return product;
        } finally {
            em.close();
        }
    }

    private static Map<String, MapKeyAttr> attributes(EntityManager em, long id) {
        return em.find(MapKeyAttrProduct.class, id).getAttributes();
    }

    private static Map<MapKeyAttrCategory, MapKeyAttr> categoryAttributes(EntityManager em, long id) {
        return em.find(MapKeyAttrProduct.class, id).getCategoryAttributes();
    }

    private static Map<MapKeyAttrCode, MapKeyAttr> codeAttributes(EntityManager em, long id) {
        return em.find(MapKeyAttrProduct.class, id).getCodeAttributes();
    }

    private static Map<String, MapKeyAttr> binaryKeyAttributes(EntityManager em, long id) {
        return em.find(MapKeyAttrProduct.class, id).getBinaryKeyAttributes();
    }

    private static MapKeyAttrCategory category(EntityManager em, long id) {
        return em.find(MapKeyAttrCategory.class, id);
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

    private static void assertAttr(String value, boolean flag, MapKeyAttr attr) {
        Assert.assertNotNull(attr);
        Assert.assertEquals(value, attr.getValue());
        Assert.assertEquals(flag, attr.isFlag());
    }

    private void assertStringKeys(long id, List<String> expected) {
        assertKeys(STRING_KEYS, STRING_MAP, id, expected);
    }

    private void assertCategoryKeys(long id, List<String> expected) {
        assertKeys(CATEGORY_KEYS, CATEGORY_MAP, id, expected);
    }

    private void assertCodeKeys(long id, List<String> expected) {
        assertKeys(CODE_KEYS, CODE_MAP, id, expected);
    }

    /**
     * Assert the map keys of the rows in the database, of the collection read through
     * the shared cache and of the collection read from the database through JPA.
     */
    private void assertKeys(String sql, Function<MapKeyAttrProduct, List<String>> map, long id, List<String> expected) {
        Assert.assertEquals("rows in the collection table", expected, storedKeys(sql, id));
        Assert.assertEquals("keys read through the shared cache", expected, loadedKeys(emf, map, id));
        Assert.assertEquals("keys read without the shared cache", expected, loadedKeys(uncachedEmf, map, id));
    }

    /** Map keys of the rows in a collection table, read with SQL. */
    private List<String> storedKeys(String sql, long id) {
        EntityManager em = emf.createEntityManager();
        try {
            List<?> rows = em.createNativeQuery(sql).setParameter(1, id).getResultList();
            List<String> keys = new ArrayList<>();
            for (Object row : rows) {
                keys.add(String.valueOf(row));
            }
            return keys;
        } finally {
            em.close();
        }
    }

    /** Sorted map keys of a collection read back through JPA. */
    private static List<String> loadedKeys(EntityManagerFactory factory, Function<MapKeyAttrProduct, List<String>> map, long id) {
        EntityManager em = factory.createEntityManager();
        try {
            List<String> keys = map.apply(em.find(MapKeyAttrProduct.class, id));
            Collections.sort(keys);
            return keys;
        } finally {
            em.close();
        }
    }
}
