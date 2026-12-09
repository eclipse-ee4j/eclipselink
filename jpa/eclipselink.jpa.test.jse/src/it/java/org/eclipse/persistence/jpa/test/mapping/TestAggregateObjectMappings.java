/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation. All rights reserved.
 * Copyright (c) 2019, 2020 Oracle and/or its affiliates. All rights reserved.
 * Copyright (c) 2019, 2020 IBM Corporation. All rights reserved.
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
//     09/12/2019 - Will Dazey
//       - 471144: Add support for AggregateObjectMappings to eclipselink.cursor impl
package org.eclipse.persistence.jpa.test.mapping;

import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.List;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Query;
import jakarta.persistence.TypedQuery;

import org.eclipse.persistence.annotations.BatchFetchType;
import org.eclipse.persistence.config.HintValues;
import org.eclipse.persistence.config.QueryHints;
import org.eclipse.persistence.config.ResultSetConcurrency;
import org.eclipse.persistence.jpa.JpaEntityManagerFactory;
import org.eclipse.persistence.jpa.JpaQuery;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.jpa.test.mapping.model.BaseChild;
import org.eclipse.persistence.jpa.test.mapping.model.BaseEmbeddable;
import org.eclipse.persistence.jpa.test.mapping.model.BaseParent;
import org.eclipse.persistence.jpa.test.mapping.model.BatchFetchEmbeddable;
import org.eclipse.persistence.jpa.test.mapping.model.BatchFetchEmbeddableEntity;
import org.eclipse.persistence.jpa.test.mapping.model.BatchFetchNestedEmbeddable;
import org.eclipse.persistence.jpa.test.mapping.model.BatchFetchReference;
import org.eclipse.persistence.jpa.test.mapping.model.SimpleMappingEmbeddable;
import org.eclipse.persistence.jpa.test.mapping.model.SimpleMappingEntity;
import org.eclipse.persistence.mappings.DatabaseMapping;
import org.eclipse.persistence.queries.Cursor;
import org.junit.Assert;
import org.junit.Assume;
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(EmfRunner.class)
public class TestAggregateObjectMappings {
    @Emf(name = "cursorEMF" , createTables = DDLGen.DROP_CREATE,
            classes = { SimpleMappingEntity.class, SimpleMappingEmbeddable.class } )
    private EntityManagerFactory emf;

    @Emf(name = "joinEMF" , createTables = DDLGen.DROP_CREATE,
            classes = { BaseParent.class, BaseChild.class, BaseEmbeddable.class } )
    private EntityManagerFactory emfTwo;

    @Emf(name = "batchFetchEMF" , createTables = DDLGen.DROP_CREATE,
            classes = { BatchFetchEmbeddableEntity.class, BatchFetchEmbeddable.class,
                    BatchFetchNestedEmbeddable.class, BatchFetchReference.class } )
    private EntityManagerFactory emfBatchFetch;

    @Test
    public void testCursorWithAggregateObjectMapping() {

        EntityManager em = emf.createEntityManager();
        try {
            //populate the table
            em.getTransaction().begin();
            String embeddedString1 = "test1";
            String embeddedString2 = "test2";
            SimpleMappingEmbeddable emb = new SimpleMappingEmbeddable(embeddedString1, embeddedString2);
            int mappingField1 = 9;
            SimpleMappingEntity ent = new SimpleMappingEntity(mappingField1, emb);
            em.persist(ent);
            em.getTransaction().commit();

            Query query = em.createQuery("SELECT e.mappingField1, e.aggregateObjectMapping FROM SimpleMappingEntity e");
            query.setHint(QueryHints.CURSOR, HintValues.TRUE);

            Cursor cursor = (Cursor) query.getSingleResult();

            Assert.assertTrue("Cursor was empty", cursor.hasNext());
            Object[] results = (Object[]) cursor.next();
            Assert.assertArrayEquals(new Object[] {mappingField1, emb}, results);

            //cleanup test
            em.getTransaction().begin();
            em.remove(ent);
            em.getTransaction().commit();
        } finally {
            if (em.getTransaction().isActive()) {
                em.getTransaction().rollback();
            }
            if(em.isOpen()) {
                em.close();
            }
        }
    }

    /**
     * Test selecting the same AggregateObjectMapping through different identification variables.
     * Each item has to be built from its own columns and not from the equally named columns of a following item.
     */
    @Test
    public void testSelectSameAggregateObjectMappingOfDifferentEntities() {

        EntityManager em = emf.createEntityManager();
        try {
            //populate the table, the transaction is rolled back at the end
            em.getTransaction().begin();
            SimpleMappingEntity ent1 = new SimpleMappingEntity(101, new SimpleMappingEmbeddable("first1", "first2"));
            SimpleMappingEntity ent2 = new SimpleMappingEntity(102, new SimpleMappingEmbeddable("second1", "second2"));
            em.persist(ent1);
            em.persist(ent2);
            em.flush();

            Object[] results = (Object[]) em.createQuery("SELECT e1.aggregateObjectMapping, e2.aggregateObjectMapping "
                    + "FROM SimpleMappingEntity e1, SimpleMappingEntity e2 "
                    + "WHERE e1.mappingField1 = 101 AND e2.mappingField1 = 102").getSingleResult();

            Assert.assertArrayEquals(new Object[] {ent1.getAggregateObjectMapping(), ent2.getAggregateObjectMapping()}, results);

            // A typed constructor projection must read the same fields even when the query is reused.
            TypedQuery<EmbeddablePair> pairQuery = em.createQuery(
                    "SELECT a.aggregateObjectMapping, b.aggregateObjectMapping FROM SimpleMappingEntity a, SimpleMappingEntity b "
                    + "WHERE a.mappingField1 = :first AND b.mappingField1 = :second", EmbeddablePair.class);
            Assert.assertEquals(new EmbeddablePair(ent1.getAggregateObjectMapping(), ent2.getAggregateObjectMapping()),
                    pairQuery.setParameter("first", 101).setParameter("second", 102).getSingleResult());
            Assert.assertEquals(new EmbeddablePair(ent2.getAggregateObjectMapping(), ent1.getAggregateObjectMapping()),
                    pairQuery.setParameter("first", 102).setParameter("second", 101).getSingleResult());
        } finally {
            if (em.getTransaction().isActive()) {
                em.getTransaction().rollback();
            }
            if(em.isOpen()) {
                em.close();
            }
        }
    }

    public record EmbeddablePair(SimpleMappingEmbeddable first, SimpleMappingEmbeddable second) { }

    /**
     * Test selecting an AggregateObjectMapping followed by another item with IN batch fetching.
     * The relationship of each embeddable has to be fetched, also when an IN batch does not cover all results.
     */
    @Test
    public void testSelectAggregateObjectMappingWithBatchFetchIn() {
        int count = 10;
        populateBatchFetchEntities(count);
        try {
            List<Object[]> results = selectBatchFetchEmbeddables(count, 3);

            for (int id = 0; id < count; id++) {
                BatchFetchEmbeddable embeddable = (BatchFetchEmbeddable) results.get(id)[0];
                Assert.assertEquals(id, results.get(id)[1]);
                Assert.assertEquals("embedded" + id, embeddable.getEmbeddedField());
                Assert.assertNotNull("Reference of embeddable " + id + " was not fetched", embeddable.getReference());
                Assert.assertEquals(count + id, embeddable.getReference().getId());
            }
        } finally {
            deleteBatchFetchEntities();
        }
    }

    /**
     * Test selecting the same AggregateObjectMapping through different identification variables with IN batch fetching.
     * Both items share the mapping of the relationship, each has to fetch it with the rows of its own columns.
     */
    @Test
    public void testSelectSameAggregateObjectMappingOfDifferentEntitiesWithBatchFetchIn() {
        int count = 10;
        populateBatchFetchEntities(count);
        try {
            emfBatchFetch.getCache().evictAll();
            EntityManager em = emfBatchFetch.createEntityManager();
            try {
                List<Object[]> results = em.createQuery("SELECT e1.aggregateObjectMapping, e2.aggregateObjectMapping "
                        + "FROM BatchFetchEmbeddableEntity e1, BatchFetchEmbeddableEntity e2 "
                        + "WHERE e2.id = :lastId - e1.id ORDER BY e1.id", Object[].class)
                        .setParameter("lastId", count - 1)
                        .setHint(QueryHints.BATCH_TYPE, BatchFetchType.IN)
                        .setHint(QueryHints.BATCH_SIZE, 3)
                        .getResultList();

                Assert.assertEquals(count, results.size());
                for (int id = 0; id < count; id++) {
                    BatchFetchEmbeddable embeddable1 = (BatchFetchEmbeddable) results.get(id)[0];
                    BatchFetchEmbeddable embeddable2 = (BatchFetchEmbeddable) results.get(id)[1];
                    Assert.assertNotNull("Reference of first embeddable " + id + " was not fetched", embeddable1.getReference());
                    Assert.assertEquals(count + id, embeddable1.getReference().getId());
                    Assert.assertNotNull("Reference of second embeddable " + id + " was not fetched", embeddable2.getReference());
                    Assert.assertEquals(count + count - 1 - id, embeddable2.getReference().getId());
                }
            } finally {
                em.close();
            }
        } finally {
            deleteBatchFetchEntities();
        }
    }

    /**
     * Test selecting the same AggregateObjectMapping through different identification variables with IN batch fetching
     * of a lazy relationship. The relationship is fetched after all results are built, also for the first item.
     */
    @Test
    public void testSelectSameAggregateObjectMappingOfDifferentEntitiesWithLazyBatchFetchIn() {
        int count = 80;
        int selected = 16;
        int distance = 64;
        populateBatchFetchEntities(count);
        try {
            emfBatchFetch.getCache().evictAll();
            EntityManager em = emfBatchFetch.createEntityManager();
            try {
                List<Object[]> results = em.createQuery("SELECT a.aggregateObjectMapping, b.aggregateObjectMapping "
                        + "FROM BatchFetchEmbeddableEntity a, BatchFetchEmbeddableEntity b "
                        + "WHERE a.id < :selected AND b.id = a.id + :distance ORDER BY a.id", Object[].class)
                        .setParameter("selected", selected)
                        .setParameter("distance", distance)
                        .setHint(QueryHints.BATCH_TYPE, BatchFetchType.IN)
                        .setHint(QueryHints.BATCH_SIZE, 3)
                        .getResultList();

                Assert.assertEquals(selected, results.size());
                for (int id = 0; id < selected; id++) {
                    BatchFetchReference reference1 = ((BatchFetchEmbeddable) results.get(id)[0]).getLazyReference();
                    BatchFetchReference reference2 = ((BatchFetchEmbeddable) results.get(id)[1]).getLazyReference();
                    Assert.assertNotNull("Lazy reference of first embeddable " + id + " was not fetched", reference1);
                    Assert.assertEquals(2 * count + id, reference1.getId());
                    Assert.assertNotNull("Lazy reference of second embeddable " + id + " was not fetched", reference2);
                    Assert.assertEquals(2 * count + distance + id, reference2.getId());
                }
            } finally {
                em.close();
            }
        } finally {
            deleteBatchFetchEntities();
        }
    }

    @Test
    public void testNestedBatchFetchInLeadingEmbeddable() {
        checkNestedBatchReferences("SELECT e.aggregateObjectMapping, e.id FROM BatchFetchEmbeddableEntity e "
                + "WHERE e.id < 4 OR e.id = 8 ORDER BY e.id", 0, 1, 2, 3, 8);
    }

    @Test
    public void testNestedBatchFetchInAliasedEmbeddables() {
        checkNestedBatchReferences("SELECT a.aggregateObjectMapping, b.aggregateObjectMapping "
                + "FROM BatchFetchEmbeddableEntity a, BatchFetchEmbeddableEntity b "
                + "WHERE a.id < 4 AND b.id = a.id + 4 ORDER BY a.id", 0, 4, 1, 5, 2, 6, 3, 7);
    }

    private void checkNestedBatchReferences(String jpql, int... ownerIds) {
        int count = 9; // The last owner has a null nested reference.
        populateBatchFetchEntities(count);
        emfBatchFetch.getCache().evictAll();
        try (EntityManager em = emfBatchFetch.createEntityManager()) {
            List<Object[]> rows = em.createQuery(jpql, Object[].class)
                    .setHint(QueryHints.BATCH_TYPE, BatchFetchType.IN)
                    .setHint(QueryHints.BATCH_SIZE, 2)
                    .getResultList();
            DatabaseMapping mapping = emfBatchFetch.unwrap(JpaEntityManagerFactory.class).getServerSession()
                    .getClassDescriptor(BatchFetchEmbeddableEntity.class).getMappingForAttributeName("aggregateObjectMapping")
                    .getReferenceDescriptor().getMappingForAttributeName("nested")
                    .getReferenceDescriptor().getMappingForAttributeName("reference");

            List<BatchFetchNestedEmbeddable> nestedValues = new ArrayList<>();
            for (Object[] row : rows) {
                for (Object value : row) {
                    if (value instanceof BatchFetchEmbeddable embedded) {
                        nestedValues.add(embedded.getNested());
                    }
                }
            }
            Assert.assertEquals(ownerIds.length, nestedValues.size());
            for (int i = 0; i < ownerIds.length; i++) {
                BatchFetchNestedEmbeddable nested = nestedValues.get(i);
                Assert.assertEquals(ownerIds[i], nested.getOwnerId());
                if (ownerIds[i] != count - 1) {
                    Assert.assertFalse(mapping.isAttributeValueFromObjectInstantiated(nested));
                }
            }
            for (int i = 0; i < ownerIds.length; i++) {
                BatchFetchReference reference = nestedValues.get(i).getReference();
                if (ownerIds[i] == count - 1) {
                    Assert.assertNull(reference);
                } else {
                    Assert.assertNotNull("Nested reference of owner " + ownerIds[i], reference);
                    Assert.assertEquals(2 * count + ownerIds[i], reference.getId());
                }
            }
        } finally {
            deleteBatchFetchEntities();
        }
    }

    @Test
    public void testLazyBatchFetchedAliasesAcrossCursorRows() {
        populateBatchFetchEntities(8);
        try {
            for (boolean scrollable : List.of(false, true)) {
                for (boolean deferred : List.of(false, true)) {
                    checkCursorAliases(scrollable, deferred);
                }
            }
        } finally {
            deleteBatchFetchEntities();
        }
    }

    private void checkCursorAliases(boolean scrollable, boolean deferred) {
        emfBatchFetch.getCache().evictAll();
        try (EntityManager em = emfBatchFetch.createEntityManager()) {
            TypedQuery<Object[]> query = em.createQuery("SELECT a.aggregateObjectMapping, b.aggregateObjectMapping "
                    + "FROM BatchFetchEmbeddableEntity a, BatchFetchEmbeddableEntity b "
                    + "WHERE a.id < 4 AND b.id = a.id + 4 ORDER BY a.id", Object[].class)
                    .setHint(QueryHints.BATCH_TYPE, BatchFetchType.IN)
                    .setHint(QueryHints.BATCH_SIZE, 3);
            if (scrollable) {
                query.setHint(QueryHints.SCROLLABLE_CURSOR, true)
                        .setHint(QueryHints.RESULT_SET_CONCURRENCY, ResultSetConcurrency.ReadOnly);
            } else {
                query.setHint(QueryHints.CURSOR, true).setHint(QueryHints.CURSOR_INITIAL_SIZE, 1)
                        .setHint(QueryHints.CURSOR_PAGE_SIZE, 2);
            }
            DatabaseMapping lazyReference = emfBatchFetch.unwrap(JpaEntityManagerFactory.class).getServerSession()
                    .getClassDescriptor(BatchFetchEmbeddableEntity.class).getMappingForAttributeName("aggregateObjectMapping")
                    .getReferenceDescriptor().getMappingForAttributeName("lazyReference");
            Cursor cursor = (Cursor) query.unwrap(JpaQuery.class).getResultCursor();
            List<Object[]> rows = new ArrayList<>();
            try {
                while (cursor.hasNext()) {
                    Object[] row = (Object[]) cursor.next();
                    if (rows.isEmpty()) {
                        Assert.assertFalse(lazyReference.isAttributeValueFromObjectInstantiated(row[0]));
                        Assert.assertFalse(lazyReference.isAttributeValueFromObjectInstantiated(row[1]));
                    }
                    if (!deferred) {
                        assertAliasReferences(row, rows.size());
                    }
                    rows.add(row);
                }
            } finally {
                cursor.close();
            }
            Assert.assertEquals(4, rows.size());
            if (deferred) {
                for (int i = 0; i < rows.size(); i++) {
                    assertAliasReferences(rows.get(i), i);
                }
            }
            Assert.assertTrue(lazyReference.isAttributeValueFromObjectInstantiated(rows.get(0)[0]));
        }
    }

    private static void assertAliasReferences(Object[] row, int index) {
        for (int alias = 0; alias < 2; alias++) {
            int id = index + 4 * alias;
            BatchFetchEmbeddable embedded = (BatchFetchEmbeddable) row[alias];
            Assert.assertEquals("embedded" + id, embedded.getEmbeddedField());
            Assert.assertNotNull("Lazy reference of entity " + id, embedded.getLazyReference());
            Assert.assertEquals(16 + id, embedded.getLazyReference().getId());
        }
    }

    /**
     * Test that selecting an AggregateObjectMapping followed by another item with IN batch fetching scales with the
     * number of results. The rows of the result are limited to the columns of the embeddable once for the query and
     * not once for each result, so twice as many results must not allocate four times as much memory.
     */
    @Test
    public void testSelectAggregateObjectMappingWithBatchFetchInScalesWithResults() {
        Assume.assumeTrue("Allocated memory of a thread is not measured by this JVM",
                ManagementFactory.getThreadMXBean() instanceof com.sun.management.ThreadMXBean threads
                        && threads.isThreadAllocatedMemorySupported() && threads.isThreadAllocatedMemoryEnabled());
        int count = 256;
        populateBatchFetchEntities(2 * count);
        try {
            // Execute both queries once before measuring, so work which is only done once is not measured
            allocatedBytesOfSelectBatchFetchEmbeddables(count);
            allocatedBytesOfSelectBatchFetchEmbeddables(2 * count);

            long allocated = allocatedBytesOfSelectBatchFetchEmbeddables(count);
            long allocatedForTwice = allocatedBytesOfSelectBatchFetchEmbeddables(2 * count);

            Assert.assertTrue(count + " results allocated " + allocated + " bytes, but " + (2 * count) + " results allocated "
                    + allocatedForTwice + " bytes", allocatedForTwice < 3 * allocated);
        } finally {
            deleteBatchFetchEntities();
        }
    }

    private void populateBatchFetchEntities(int count) {
        EntityManager em = emfBatchFetch.createEntityManager();
        try {
            em.getTransaction().begin();
            for (int id = 0; id < count; id++) {
                BatchFetchReference reference = new BatchFetchReference(count + id);
                BatchFetchReference lazyReference = new BatchFetchReference(2 * count + id);
                em.persist(reference);
                em.persist(lazyReference);
                BatchFetchEmbeddable embedded = new BatchFetchEmbeddable("embedded" + id, reference, lazyReference);
                embedded.setNested(new BatchFetchNestedEmbeddable(id, id == count - 1 ? null : lazyReference));
                em.persist(new BatchFetchEmbeddableEntity(id, embedded));
            }
            em.getTransaction().commit();
        } finally {
            if (em.getTransaction().isActive()) {
                em.getTransaction().rollback();
            }
            em.close();
        }
    }

    private void deleteBatchFetchEntities() {
        EntityManager em = emfBatchFetch.createEntityManager();
        try {
            em.getTransaction().begin();
            em.createQuery("DELETE FROM BatchFetchEmbeddableEntity e").executeUpdate();
            em.createQuery("DELETE FROM BatchFetchReference r").executeUpdate();
            em.getTransaction().commit();
        } finally {
            if (em.getTransaction().isActive()) {
                em.getTransaction().rollback();
            }
            em.close();
        }
    }

    /**
     * Select the embeddable and the id of the first entities, the references are not read from the cache.
     */
    private List<Object[]> selectBatchFetchEmbeddables(int count, int batchSize) {
        emfBatchFetch.getCache().evictAll();
        EntityManager em = emfBatchFetch.createEntityManager();
        try {
            List<Object[]> results = em.createQuery("SELECT e.aggregateObjectMapping, e.id FROM BatchFetchEmbeddableEntity e "
                    + "WHERE e.id < :count ORDER BY e.id", Object[].class)
                    .setParameter("count", count)
                    .setHint(QueryHints.BATCH_TYPE, BatchFetchType.IN)
                    .setHint(QueryHints.BATCH_SIZE, batchSize)
                    .getResultList();
            Assert.assertEquals(count, results.size());
            return results;
        } finally {
            em.close();
        }
    }

    private long allocatedBytesOfSelectBatchFetchEmbeddables(int count) {
        com.sun.management.ThreadMXBean threads = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        long allocatedBefore = threads.getCurrentThreadAllocatedBytes();
        selectBatchFetchEmbeddables(count, 500);
        return threads.getCurrentThreadAllocatedBytes() - allocatedBefore;
    }

    /**
     * Test with @JoinColumn that uses a column name that matches the referenced column name
     */
    @Test
    public void testJoinColumnWithSameDuplicateName() {

        EntityManager em = emfTwo.createEntityManager();
        try {
            Query query = em.createQuery("SELECT c.parentRef FROM BaseChild c");
            query.getResultList();
        } finally {
            if (em.getTransaction().isActive()) {
                em.getTransaction().rollback();
            }
            if(em.isOpen()) {
                em.close();
            }
        }
    }
}