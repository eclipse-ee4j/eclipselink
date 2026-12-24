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

import jakarta.persistence.AttributeOverride;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;

import org.eclipse.persistence.config.PersistenceUnitProperties;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.jpa.test.framework.Property;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

/**
 * Records of different shapes as ids, id classes, embeddables and in element collections, read from the
 * database with and without the shared cache.
 */
@RunWith(EmfRunner.class)
public class TestRecordShapes {

    /** Two components of the same type, not in alphabetical order. */
    @Embeddable
    public record ShapeKey(String region, String code, int itemNo) {
    }

    @Embeddable
    public record ShapePrimitives(boolean boolValue, byte byteValue, char charValue, short shortValue, int intValue, long longValue, float floatValue, double doubleValue) {
    }

    @Embeddable
    public record ShapeName(String lastName, String firstName) {
        public ShapeName {
            lastName = lastName == null ? null : lastName.trim();
        }
    }

    @Embeddable
    public record ShapeBox(ShapeName owner, long boxSize) {
    }

    @Entity(name = "ShapeEntity")
    @Table(name = "REC_SHAPE")
    public static class ShapeEntity {
        @EmbeddedId
        private ShapeKey id;
        @Embedded
        private ShapePrimitives primitives;
        @Embedded
        @AttributeOverride(name = "lastName", column = @Column(name = "OWN_LAST_NAME"))
        @AttributeOverride(name = "firstName", column = @Column(name = "OWN_FIRST_NAME"))
        private ShapeName name;
        @Embedded
        private ShapeBox box;
        @ElementCollection
        @CollectionTable(name = "REC_SHAPE_LIST")
        private List<ShapeName> list = new ArrayList<>();
        @ElementCollection
        @CollectionTable(name = "REC_SHAPE_MAP")
        private Map<ShapeName, ShapePrimitives> map = new HashMap<>();
    }

    public record ShapeIdClass(String zoneCode, String areaCode, long itemNo) {
    }

    @Entity(name = "ShapeIdClassEntity")
    @Table(name = "REC_SHAPE_IDCLASS")
    @IdClass(ShapeIdClass.class)
    public static class ShapeIdClassEntity {
        @Id
        private long itemNo;
        @Id
        private String areaCode;
        @Id
        private String zoneCode;
        private String description;
    }

    private static final ShapePrimitives PRIMITIVES = new ShapePrimitives(true, (byte) 1, 'c', (short) 2, 3, 4L, 5.5F, 6.5);
    private static final ShapePrimitives OTHERS = new ShapePrimitives(false, (byte) -1, 'x', (short) -2, -3, -4L, -5.5F, -6.5);

    @Emf(name = "recordShapesShared", createTables = DDLGen.DROP_CREATE, classes = {ShapeEntity.class, ShapeKey.class, ShapePrimitives.class,
            ShapeName.class, ShapeBox.class, ShapeIdClassEntity.class})
    private EntityManagerFactory shared;

    @Emf(name = "recordShapesIsolated", createTables = DDLGen.DROP_CREATE, classes = {ShapeEntity.class, ShapeKey.class, ShapePrimitives.class,
            ShapeName.class, ShapeBox.class, ShapeIdClassEntity.class},
            properties = @Property(name = PersistenceUnitProperties.CACHE_SHARED_DEFAULT, value = "false"))
    private EntityManagerFactory isolated;

    @Test
    public void testAllShapes() {
        for (EntityManagerFactory emf : List.of(shared, isolated)) {
            ShapeKey id = persist(emf, "all");
            emf.getCache().evictAll();
            // The first read builds the entity from the row, the second one copies it from the shared cache if there is one.
            for (int i = 0; i < 2; i++) {
                emf.runInTransaction(em -> assertShapes(em.find(ShapeEntity.class, id), id));
                try (EntityManager em = emf.createEntityManager()) {
                    ShapeEntity found = em.find(ShapeEntity.class, id);
                    assertShapes(found, id);
                    em.refresh(found);
                    assertShapes(found, id);
                }
            }
            emf.runInTransaction(em -> assertShapes(em.createQuery("select e from ShapeEntity e where e.id = :id", ShapeEntity.class)
                    .setParameter("id", id).getSingleResult(), id));
        }
    }

    @Test
    public void testUpdate() {
        for (EntityManagerFactory emf : List.of(shared, isolated)) {
            ShapeKey id = persist(emf, "update");
            emf.getCache().evictAll();
            emf.runInTransaction(em -> {
                ShapeEntity entity = em.find(ShapeEntity.class, id);
                entity.primitives = OTHERS;
                entity.name = null;
                entity.box = new ShapeBox(new ShapeName("B", null), 8);
                entity.list.remove(new ShapeName("L1", "l1"));
                entity.map.put(new ShapeName("K2", "k2"), PRIMITIVES);
            });
            emf.getCache().evictAll();
            emf.runInTransaction(em -> {
                ShapeEntity entity = em.find(ShapeEntity.class, id);
                assertEquals(OTHERS, entity.primitives);
                assertNull(entity.name);
                assertEquals(new ShapeBox(new ShapeName("B", null), 8), entity.box);
                assertEquals(List.of(new ShapeName("L2", null)), new ArrayList<>(entity.list));
                assertEquals(Map.of(new ShapeName("K1", "k1"), OTHERS, new ShapeName("K2", "k2"), PRIMITIVES), new HashMap<>(entity.map));
            });
        }
    }

    @Test
    public void testNullEmbeddables() {
        for (EntityManagerFactory emf : List.of(shared, isolated)) {
            ShapeKey id = key(emf, "null");
            emf.runInTransaction(em -> {
                ShapeEntity entity = new ShapeEntity();
                entity.id = id;
                entity.primitives = PRIMITIVES;
                em.persist(entity);
            });
            emf.getCache().evictAll();
            for (int i = 0; i < 2; i++) {
                emf.runInTransaction(em -> {
                    ShapeEntity entity = em.find(ShapeEntity.class, id);
                    assertEquals(PRIMITIVES, entity.primitives);
                    assertNull(entity.name);
                    assertNull(entity.box);
                });
            }
        }
    }

    @Test
    public void testIdClass() {
        for (EntityManagerFactory emf : List.of(shared, isolated)) {
            ShapeIdClass id = new ShapeIdClass("z", "a", 5);
            emf.runInTransaction(em -> {
                ShapeIdClassEntity entity = new ShapeIdClassEntity();
                entity.zoneCode = "z";
                entity.areaCode = "a";
                entity.itemNo = 5;
                entity.description = "text";
                em.persist(entity);
                assertEquals(id, emf.getPersistenceUnitUtil().getIdentifier(entity));
            });
            emf.getCache().evictAll();
            emf.runInTransaction(em -> {
                ShapeIdClassEntity entity = em.find(ShapeIdClassEntity.class, id);
                assertEquals("text", entity.description);
                assertEquals(id, emf.getPersistenceUnitUtil().getIdentifier(entity));
                assertNull(em.find(ShapeIdClassEntity.class, new ShapeIdClass("a", "z", 5)));
                em.remove(entity);
            });
        }
    }

    @Test
    public void testConcurrentReads() throws Exception {
        for (EntityManagerFactory emf : List.of(shared, isolated)) {
            ShapeKey id = persist(emf, "concurrent");
            int threads = 8;
            CyclicBarrier start = new CyclicBarrier(threads);
            ExecutorService executor = Executors.newFixedThreadPool(threads);
            try {
                List<Future<Void>> reads = new ArrayList<>();
                for (int t = 0; t < threads; t++) {
                    Callable<Void> read = () -> {
                        start.await();
                        for (int i = 0; i < 50; i++) {
                            if (i % 10 == 0) {
                                emf.getCache().evictAll();
                            }
                            emf.runInTransaction(em -> assertShapes(em.find(ShapeEntity.class, id), id));
                        }
                        return null;
                    };
                    reads.add(executor.submit(read));
                }
                for (Future<Void> read : reads) {
                    read.get();
                }
            } finally {
                executor.shutdownNow();
            }
        }
    }

    /** Both persistence units use the same tables. */
    private ShapeKey key(EntityManagerFactory emf, String region) {
        return new ShapeKey(region + (emf == shared ? "-shared" : "-isolated"), "a", 1);
    }

    private ShapeKey persist(EntityManagerFactory emf, String region) {
        ShapeKey id = key(emf, region);
        emf.runInTransaction(em -> {
            ShapeEntity entity = new ShapeEntity();
            entity.id = id;
            entity.primitives = PRIMITIVES;
            entity.name = new ShapeName(" Last ", "First");
            entity.box = new ShapeBox(new ShapeName("Box", "b"), 7);
            entity.list.add(new ShapeName("L1", "l1"));
            entity.list.add(new ShapeName("L2", null));
            entity.map.put(new ShapeName("K1", "k1"), OTHERS);
            em.persist(entity);
        });
        return id;
    }

    private static void assertShapes(ShapeEntity entity, ShapeKey id) {
        assertNotNull(entity);
        assertEquals(id, entity.id);
        assertEquals(PRIMITIVES, entity.primitives);
        assertEquals(new ShapeName("Last", "First"), entity.name);
        assertEquals(new ShapeBox(new ShapeName("Box", "b"), 7), entity.box);
        assertEquals(2, entity.list.size());
        assertEquals(Map.of(new ShapeName("K1", "k1"), OTHERS), new HashMap<>(entity.map));
    }
}
