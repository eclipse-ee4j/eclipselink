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

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.ObjectStreamClass;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Query;

import org.eclipse.persistence.annotations.BatchFetchType;
import org.eclipse.persistence.config.HintValues;
import org.eclipse.persistence.config.QueryHints;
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
import org.eclipse.persistence.jpa.test.mapping.model.CollectionEmbeddable;
import org.eclipse.persistence.jpa.test.mapping.model.CollectionEmbeddableEntity;
import org.eclipse.persistence.jpa.test.mapping.model.SimpleMappingEmbeddable;
import org.eclipse.persistence.jpa.test.mapping.model.SimpleMappingEntity;
import org.eclipse.persistence.expressions.ExpressionBuilder;
import org.eclipse.persistence.internal.sessions.AbstractRecord;
import org.eclipse.persistence.jpa.JpaEntityManager;
import org.eclipse.persistence.jpa.JpaEntityManagerFactory;
import org.eclipse.persistence.mappings.DatabaseMapping;
import org.eclipse.persistence.queries.Cursor;
import org.eclipse.persistence.queries.CursoredStream;
import org.eclipse.persistence.queries.ReportQuery;
import org.eclipse.persistence.sessions.DatabaseRecord;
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

    @Emf(name = "collectionEMF" , createTables = DDLGen.DROP_CREATE,
            classes = { CollectionEmbeddableEntity.class, CollectionEmbeddable.class } )
    private EntityManagerFactory emfCollection;

    /** The entities for the lazy references: the first ones are selected with those at the distance. */
    private static final int LAZY_COUNT = 80;
    private static final int LAZY_SELECTED = 16;
    private static final int LAZY_DISTANCE = 64;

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
        populateBatchFetchEntities(LAZY_COUNT);
        try {
            assertLazyReferencesOfDifferentEntities(null, false);
        } finally {
            deleteBatchFetchEntities();
        }
    }

    /**
     * Test selecting the same AggregateObjectMapping through different identification variables with IN batch fetching
     * of a lazy relationship, reading the results with a cursor. The relationship is fetched for each result after it
     * is read, or after all results are read.
     */
    @Test
    public void testCursorWithSameAggregateObjectMappingOfDifferentEntitiesWithLazyBatchFetchIn() {
        populateBatchFetchEntities(LAZY_COUNT);
        try {
            assertLazyReferencesOfDifferentEntities(QueryHints.CURSOR, true);
            assertLazyReferencesOfDifferentEntities(QueryHints.CURSOR, false);
            assertLazyReferencesOfDifferentEntities(QueryHints.SCROLLABLE_CURSOR, true);
            assertLazyReferencesOfDifferentEntities(QueryHints.SCROLLABLE_CURSOR, false);
        } finally {
            deleteBatchFetchEntities();
        }
    }

    /**
     * Select the embeddables of two different entities for each result, and check their lazy references.
     *
     * @param cursorHint the hint to read the results with a cursor, null to read them as a list
     * @param fetchWhileReading if the references of a result are also fetched before the next result is read
     */
    private void assertLazyReferencesOfDifferentEntities(String cursorHint, boolean fetchWhileReading) {
        emfBatchFetch.getCache().evictAll();
        EntityManager em = emfBatchFetch.createEntityManager();
        try {
            Query query = em.createQuery("SELECT a.aggregateObjectMapping, b.aggregateObjectMapping "
                    + "FROM BatchFetchEmbeddableEntity a, BatchFetchEmbeddableEntity b "
                    + "WHERE a.id < :selected AND b.id = a.id + :distance ORDER BY a.id")
                    .setParameter("selected", LAZY_SELECTED)
                    .setParameter("distance", LAZY_DISTANCE)
                    .setHint(QueryHints.BATCH_TYPE, BatchFetchType.IN)
                    .setHint(QueryHints.BATCH_SIZE, 3);

            List<Object[]> results = new ArrayList<>();
            if (cursorHint == null) {
                results.addAll(query.getResultList());
            } else {
                // Each result is built when it is read
                Cursor cursor = (Cursor) query.setHint(cursorHint, HintValues.TRUE)
                        .setHint(QueryHints.CURSOR_INITIAL_SIZE, 1)
                        .setHint(QueryHints.CURSOR_PAGE_SIZE, 1)
                        .getSingleResult();
                try {
                    while (cursor.hasNext()) {
                        Object[] result = (Object[]) cursor.next();
                        if (fetchWhileReading) {
                            assertLazyReferencesOfDifferentEntities(results.size(), result);
                        }
                        results.add(result);
                    }
                } finally {
                    cursor.close();
                }
            }

            Assert.assertEquals(LAZY_SELECTED, results.size());
            for (int id = 0; id < LAZY_SELECTED; id++) {
                assertLazyReferencesOfDifferentEntities(id, results.get(id));
            }
        } finally {
            em.close();
        }
    }

    private void assertLazyReferencesOfDifferentEntities(int id, Object[] result) {
        BatchFetchReference reference1 = ((BatchFetchEmbeddable) result[0]).getLazyReference();
        BatchFetchReference reference2 = ((BatchFetchEmbeddable) result[1]).getLazyReference();
        Assert.assertNotNull("Lazy reference of first embeddable " + id + " was not fetched", reference1);
        Assert.assertEquals(2 * LAZY_COUNT + id, reference1.getId());
        Assert.assertNotNull("Lazy reference of second embeddable " + id + " was not fetched", reference2);
        Assert.assertEquals(2 * LAZY_COUNT + LAZY_DISTANCE + id, reference2.getId());
    }

    /**
     * Test selecting an AggregateObjectMapping followed by another item with IN batch fetching of a lazy relationship
     * of a nested AggregateObjectMapping.
     */
    @Test
    public void testNestedBatchFetchInLeadingEmbeddable() {
        checkNestedBatchReferences("SELECT e.aggregateObjectMapping, e.id FROM BatchFetchEmbeddableEntity e "
                + "WHERE e.id < 4 OR e.id = 8 ORDER BY e.id", 0, 1, 2, 3, 8);
    }

    /**
     * Test selecting the same AggregateObjectMapping through different identification variables with IN batch fetching
     * of a lazy relationship of a nested AggregateObjectMapping.
     */
    @Test
    public void testNestedBatchFetchInAliasedEmbeddables() {
        checkNestedBatchReferences("SELECT a.aggregateObjectMapping, b.aggregateObjectMapping "
                + "FROM BatchFetchEmbeddableEntity a, BatchFetchEmbeddableEntity b "
                + "WHERE a.id < 4 AND b.id = a.id + 4 ORDER BY a.id", 0, 4, 1, 5, 2, 6, 3, 7);
    }

    private void checkNestedBatchReferences(String jpql, int... ownerIds) {
        int count = 9; // The last owner has a null nested reference.
        populateBatchFetchEntities(count);
        try {
            emfBatchFetch.getCache().evictAll();
            EntityManager em = emfBatchFetch.createEntityManager();
            try {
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
                        if (value instanceof BatchFetchEmbeddable) {
                            nestedValues.add(((BatchFetchEmbeddable) value).getNested());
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
                em.close();
            }
        } finally {
            deleteBatchFetchEntities();
        }
    }

    /**
     * Test reading an AggregateObjectMapping without relationships with a cursor and IN batch fetching.
     * No relationship is batch read from the rows of the results, so they are not kept when the results are released.
     */
    @Test
    public void testCursorWithAggregateObjectMappingReleasesRowsWithBatchFetchIn() {
        int count = 64;
        EntityManager em = emf.createEntityManager();
        try {
            //populate the table, the transaction is rolled back at the end
            em.getTransaction().begin();
            for (int id = 0; id < count; id++) {
                em.persist(new SimpleMappingEntity(1000 + id, new SimpleMappingEmbeddable("first" + id, "second" + id)));
            }
            em.flush();

            CursoredStream cursor = (CursoredStream) em.createQuery("SELECT e.aggregateObjectMapping, e.mappingField1 "
                    + "FROM SimpleMappingEntity e WHERE e.mappingField1 >= 1000 ORDER BY e.mappingField1")
                    .setHint(QueryHints.CURSOR, HintValues.TRUE)
                    .setHint(QueryHints.CURSOR_INITIAL_SIZE, 1)
                    .setHint(QueryHints.CURSOR_PAGE_SIZE, 1)
                    .setHint(QueryHints.BATCH_TYPE, BatchFetchType.IN)
                    .getSingleResult();
            try {
                int read = 0;
                while (cursor.hasNext()) {
                    Object[] result = (Object[]) cursor.next();
                    Assert.assertEquals("first" + read, ((SimpleMappingEmbeddable) result[0]).getEmbeddedField1());
                    Assert.assertEquals(1000 + read, result[1]);
                    read++;
                    cursor.releasePrevious();
                }
                Assert.assertEquals(count, read);
                assertRowsOfReleasedResultsNotKept(cursor);
            } finally {
                cursor.close();
            }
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
     * Test reading an AggregateObjectMapping with a cursor and IN batch fetching of a lazy relationship which has no
     * foreign key. The relationship of each result is read before the result is released, so its row is not kept.
     */
    @Test
    public void testCursorWithAggregateObjectMappingReleasesRowsWithoutReference() {
        checkCursorReleasesRowsOfFetchedReferences(false);
    }

    /**
     * Test reading an AggregateObjectMapping with a cursor and IN batch fetching of a lazy relationship to an object
     * which is in the cache. The relationship of each result is read before the result is released, so its row is
     * not kept.
     */
    @Test
    public void testCursorWithAggregateObjectMappingReleasesRowsWithCachedReference() {
        checkCursorReleasesRowsOfFetchedReferences(true);
    }

    private void checkCursorReleasesRowsOfFetchedReferences(boolean cachedReference) {
        int count = 64;
        EntityManager em = emfBatchFetch.createEntityManager();
        try {
            em.getTransaction().begin();
            BatchFetchReference reference = null;
            if (cachedReference) {
                reference = new BatchFetchReference(count);
                em.persist(reference);
            }
            for (int id = 0; id < count; id++) {
                em.persist(new BatchFetchEmbeddableEntity(id, new BatchFetchEmbeddable("embedded" + id, null, reference)));
            }
            em.getTransaction().commit();
        } finally {
            if (em.getTransaction().isActive()) {
                em.getTransaction().rollback();
            }
            em.close();
        }
        try {
            emfBatchFetch.getCache().evictAll();
            em = emfBatchFetch.createEntityManager();
            try {
                if (cachedReference) {
                    Assert.assertNotNull(em.find(BatchFetchReference.class, count));
                }
                CursoredStream cursor = (CursoredStream) em.createQuery("SELECT e.aggregateObjectMapping, e.id "
                        + "FROM BatchFetchEmbeddableEntity e ORDER BY e.id")
                        .setHint(QueryHints.CURSOR, HintValues.TRUE)
                        .setHint(QueryHints.CURSOR_INITIAL_SIZE, 1)
                        .setHint(QueryHints.CURSOR_PAGE_SIZE, 1)
                        .setHint(QueryHints.BATCH_TYPE, BatchFetchType.IN)
                        .getSingleResult();
                try {
                    int read = 0;
                    while (cursor.hasNext()) {
                        Object[] result = (Object[]) cursor.next();
                        Assert.assertEquals(read, result[1]);
                        BatchFetchReference lazyReference = ((BatchFetchEmbeddable) result[0]).getLazyReference();
                        if (cachedReference) {
                            Assert.assertNotNull("Lazy reference of embeddable " + read + " was not fetched", lazyReference);
                            Assert.assertEquals(count, lazyReference.getId());
                        } else {
                            Assert.assertNull(lazyReference);
                        }
                        read++;
                        cursor.releasePrevious();
                    }
                    Assert.assertEquals(count, read);
                    assertRowsOfReleasedResultsNotKept(cursor);
                } finally {
                    cursor.close();
                }
            } finally {
                em.close();
            }
        } finally {
            deleteBatchFetchEntities();
        }
    }

    /**
     * Check that the batch fetching of the query of the cursor keeps the rows of one result at most for a mapping.
     */
    private void assertRowsOfReleasedResultsNotKept(Cursor cursor) {
        Map<Object, List<AbstractRecord>> dataResults = ((ReportQuery) cursor.getQuery()).getBatchFetchPolicy().getDataResults();
        for (Map.Entry<Object, List<AbstractRecord>> entry : dataResults.entrySet()) {
            if (entry.getKey() instanceof DatabaseMapping) {
                Assert.assertTrue("Rows of released results are kept for " + ((DatabaseMapping) entry.getKey()).getAttributeName()
                        + ": " + entry.getValue().size(), entry.getValue().size() <= 1);
            }
        }
    }

    /**
     * Test selecting an AggregateObjectMapping with an ElementCollection followed by the id of its entity.
     * The collection is read with the id, which is not one of the columns of the embeddable.
     */
    @Test
    public void testSelectAggregateObjectMappingWithElementCollection() {
        int count = 3;
        EntityManager em = emfCollection.createEntityManager();
        try {
            //populate the table, the transaction is rolled back at the end
            em.getTransaction().begin();
            for (int id = 1; id <= count; id++) {
                em.persist(new CollectionEmbeddableEntity(id, new CollectionEmbeddable("embedded" + id, "tag" + id)));
            }
            em.flush();

            List<Object[]> results = em.createQuery("SELECT e.aggregateObjectMapping, e.id "
                    + "FROM CollectionEmbeddableEntity e ORDER BY e.id", Object[].class).getResultList();

            Assert.assertEquals(count, results.size());
            for (int id = 1; id <= count; id++) {
                CollectionEmbeddable embeddable = (CollectionEmbeddable) results.get(id - 1)[0];
                Assert.assertEquals(id, results.get(id - 1)[1]);
                Assert.assertEquals("embedded" + id, embeddable.getEmbeddedField());
                Assert.assertEquals(Collections.singletonList("tag" + id), embeddable.getTags());
            }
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
     * Test a ReportQuery selecting an AggregateObjectMapping followed by another item, with IN batch fetching of
     * a relationship of the embeddable set on the query. The relationship is read with the nested query of the
     * AggregateObjectMapping.
     */
    @Test
    public void testReportQueryWithBatchReadAttributeOfAggregateObjectMapping() {
        int count = 3;
        populateBatchFetchEntities(count);
        try {
            emfBatchFetch.getCache().evictAll();
            EntityManager em = emfBatchFetch.createEntityManager();
            try {
                ExpressionBuilder builder = new ExpressionBuilder();
                ReportQuery query = new ReportQuery(BatchFetchEmbeddableEntity.class, builder);
                query.addAttribute("aggregateObjectMapping", builder.get("aggregateObjectMapping"));
                query.addAttribute("id", builder.get("id"));
                query.addOrdering(builder.get("id").ascending());
                query.returnWithoutReportQueryResult();
                query.addBatchReadAttribute(builder.get("aggregateObjectMapping").get("lazyReference"));
                query.setBatchFetchType(BatchFetchType.IN);
                query.setBatchFetchSize(2);

                List<?> results = em.unwrap(JpaEntityManager.class).createQuery(query).getResultList();

                Assert.assertEquals(count, results.size());
                for (int id = 0; id < count; id++) {
                    Object[] result = (Object[]) results.get(id);
                    Assert.assertEquals(id, result[1]);
                    BatchFetchReference lazyReference = ((BatchFetchEmbeddable) result[0]).getLazyReference();
                    Assert.assertNotNull("Lazy reference of embeddable " + id + " was not fetched", lazyReference);
                    Assert.assertEquals(2 * count + id, lazyReference.getId());
                }
            } finally {
                em.close();
            }
        } finally {
            deleteBatchFetchEntities();
        }
    }

    /**
     * Test serializing a selected AggregateObjectMapping with a lazy relationship which is not fetched yet.
     * The row the relationship is read from is serialized with it. It has to be a row of a class which the versions
     * before the row was limited to the columns of the embeddable know, so that they can read it.
     */
    @Test
    public void testSerializeAggregateObjectMappingWithLazyBatchFetchIn() throws IOException, ClassNotFoundException {
        int count = 3;
        populateBatchFetchEntities(count);
        try {
            BatchFetchEmbeddable embeddable = (BatchFetchEmbeddable) selectBatchFetchEmbeddables(count, 2).get(0)[0];

            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (ObjectOutputStream out = new ObjectOutputStream(bytes)) {
                out.writeObject(embeddable);
            }
            List<String> classNames = new ArrayList<>();
            try (ObjectInputStream in = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray())) {
                @Override
                protected Class<?> resolveClass(ObjectStreamClass description) throws IOException, ClassNotFoundException {
                    classNames.add(description.getName());
                    return super.resolveClass(description);
                }
            }) {
                BatchFetchEmbeddable copy = (BatchFetchEmbeddable) in.readObject();
                Assert.assertEquals("embedded0", copy.getEmbeddedField());
            }

            Assert.assertTrue("The row of the lazy relationship was not serialized: " + classNames,
                    classNames.contains(DatabaseRecord.class.getName()));
            for (String className : classNames) {
                Assert.assertFalse("A row of a class unknown to previous versions was serialized: " + className,
                        className.startsWith("org.eclipse.persistence.internal.queries.ReportItemRows"));
            }
        } finally {
            deleteBatchFetchEntities();
        }
    }

    /**
     * Test that selecting an AggregateObjectMapping followed by another item with IN batch fetching scales with the
     * number of results. The rows of the result are limited to the columns of the embeddable once for the query and
     * not once for each result, so twice as many results must not allocate four times as much memory.
     */
    @Test
    public void testSelectAggregateObjectMappingWithBatchFetchInScalesWithResults() {
        ThreadMXBean threads = ManagementFactory.getThreadMXBean();
        Assume.assumeTrue("Allocated memory of a thread is not measured by this JVM",
                threads instanceof com.sun.management.ThreadMXBean
                        && ((com.sun.management.ThreadMXBean) threads).isThreadAllocatedMemorySupported()
                        && ((com.sun.management.ThreadMXBean) threads).isThreadAllocatedMemoryEnabled());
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
        long threadId = Thread.currentThread().getId();
        long allocatedBefore = threads.getThreadAllocatedBytes(threadId);
        selectBatchFetchEmbeddables(count, 500);
        return threads.getThreadAllocatedBytes(threadId) - allocatedBefore;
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