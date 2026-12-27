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

// Contributors:
//     12/27/2026 - Andreas Lemmer
//       - 2885: session event listeners must still get a collection from an eager batch fetch
package org.eclipse.persistence.testing.tests.jpa.batchfetch;

import jakarta.persistence.EntityManager;
import junit.framework.Test;
import junit.framework.TestSuite;
import org.eclipse.persistence.annotations.BatchFetchType;
import org.eclipse.persistence.config.HintValues;
import org.eclipse.persistence.config.QueryHints;
import org.eclipse.persistence.mappings.ForeignReferenceMapping;
import org.eclipse.persistence.queries.ComplexQueryResult;
import org.eclipse.persistence.queries.CursoredStream;
import org.eclipse.persistence.sessions.DataRecord;
import org.eclipse.persistence.sessions.SessionEvent;
import org.eclipse.persistence.sessions.SessionEventAdapter;
import org.eclipse.persistence.sessions.server.ServerSession;
import org.eclipse.persistence.testing.framework.jpa.junit.JUnitTestCase;
import org.eclipse.persistence.testing.models.jpa.batchfetch.BatchFetchEagerTableCreator;
import org.eclipse.persistence.testing.models.jpa.batchfetch.EagerChild;
import org.eclipse.persistence.testing.models.jpa.batchfetch.EagerParent;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Vector;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * The objects of an eager batch fetch are built on demand. A session event listener must not notice that:
 * the result of the batch query is still a collection of the objects. Registering a listener must not
 * bring back the stack overflow of building the whole batch at once either.
 */
public class BatchFetchEagerListenerJUnitTest extends JUnitTestCase {
    private static final int NUM_PARENTS = 700;
    /** The default batch size, the second batch has the remaining objects. */
    private static final int BATCH_SIZE = 500;
    /** The ids in the rows of each batch of the last select. */
    private final List<List<Long>> selectedChildIds = new ArrayList<>();

    public BatchFetchEagerListenerJUnitTest() {
        super();
    }

    public BatchFetchEagerListenerJUnitTest(String name) {
        super(name);
    }

    public static Test suite() {
        TestSuite suite = new TestSuite();
        suite.setName("BatchFetchEagerListenerJUnitTest");
        suite.addTest(new BatchFetchEagerListenerJUnitTest("testSetup"));
        suite.addTest(new BatchFetchEagerListenerJUnitTest("testSelectParentsWithListener"));
        suite.addTest(new BatchFetchEagerListenerJUnitTest("testSelectChildrenWithListener"));
        suite.addTest(new BatchFetchEagerListenerJUnitTest("testListenerReadsObjects"));
        suite.addTest(new BatchFetchEagerListenerJUnitTest("testResultReadAfterEvent"));
        suite.addTest(new BatchFetchEagerListenerJUnitTest("testResultIsSerializable"));
        suite.addTest(new BatchFetchEagerListenerJUnitTest("testSavedResultKeepsRowOrder"));
        suite.addTest(new BatchFetchEagerListenerJUnitTest("testReadingSavedResultDoesNotCacheDeletedObject"));
        suite.addTest(new BatchFetchEagerListenerJUnitTest("testSerializingSavedResultDoesNotCacheDeletedObject"));
        suite.addTest(new BatchFetchEagerListenerJUnitTest("testReadingSavedResultOfCachedParentDoesNotCacheDeletedObject"));
        suite.addTest(new BatchFetchEagerListenerJUnitTest("testCursorDoesNotCacheDeletedObject"));
        suite.addTest(new BatchFetchEagerListenerJUnitTest("testReadingSavedResultOfFailedQueryDoesNotCacheDeletedObject"));
        suite.addTest(new BatchFetchEagerListenerJUnitTest("testJoinBatchFetch"));
        return suite;
    }

    /**
     * The setup is done as a test, both to record its failure, and to allow execution in the server.
     */
    public void testSetup() {
        new BatchFetchEagerTableCreator().replaceTables(JUnitTestCase.getServerSession(getPersistenceUnitName()));
        EntityManager em = createEntityManager();
        try {
            beginTransaction(em);
            for (int i = 1; i <= NUM_PARENTS; i++) {
                EagerParent parent = new EagerParent(i);
                em.persist(parent);
                em.persist(new EagerChild(i, parent));
            }
            commitTransaction(em);
        } catch (RuntimeException ex) {
            if (isTransactionActive(em)) {
                rollbackTransaction(em);
            }
            throw ex;
        } finally {
            closeEntityManager(em);
        }
    }

    public void testSelectParentsWithListener() {
        List<Integer> sizes = new ArrayList<>();
        List<EagerParent> parents = select("SELECT p FROM EagerParent p", EagerParent.class, result -> {
            assertFalse("The batch is not empty", result.isEmpty());
            sizes.add(result.size());
        });
        assertEquals("Not all parents are selected", NUM_PARENTS, parents.size());
        parents.forEach(BatchFetchEagerListenerJUnitTest::verifyParent);
        // The children of a batch fetch the other parents and those fetch their children, but not one level per child.
        // The nested batch is done first.
        int remaining = NUM_PARENTS - BATCH_SIZE;
        assertEquals("Wrong batch sizes", List.of(BATCH_SIZE - 1, BATCH_SIZE, remaining - 1, remaining), sizes);
    }

    public void testSelectChildrenWithListener() {
        List<Integer> sizes = new ArrayList<>();
        List<EagerChild> children = select("SELECT c FROM EagerChild c", EagerChild.class, result -> sizes.add(result.size()));
        assertEquals("Not all children are selected", NUM_PARENTS, children.size());
        children.forEach(child -> verifyParent(child.getParent()));
        assertFalse("The listener got no batch", sizes.isEmpty());
    }

    /**
     * The objects a listener reads are the ones the relationship is built with.
     */
    public void testListenerReadsObjects() {
        List<Object> objects = new ArrayList<>();
        List<EagerParent> parents = select("SELECT p FROM EagerParent p WHERE p.id <= 3", EagerParent.class, result -> {
            int size = result.size();
            List<Object> read = new ArrayList<>(result);
            assertEquals("Reading the objects changed the size", size, read.size());
            assertEquals("Wrong size after reading the objects", size, result.size());
            objects.addAll(read);
        });
        assertEquals("Not all parents are selected", 3, parents.size());
        parents.forEach(BatchFetchEagerListenerJUnitTest::verifyParent);
        verifyChildren(objects);
    }

    /**
     * A listener may keep the result and read it when the query is done.
     */
    public void testResultReadAfterEvent() {
        List<Collection<?>> results = new ArrayList<>();
        List<EagerParent> parents = select("SELECT p FROM EagerParent p WHERE p.id <= 3", EagerParent.class, results::add);
        parents.forEach(BatchFetchEagerListenerJUnitTest::verifyParent);
        List<Object> objects = new ArrayList<>();
        results.forEach(objects::addAll);
        verifyChildren(objects);
    }

    /**
     * The result is written as a Vector of the objects, without the rows, the query and the session.
     */
    public void testResultIsSerializable() throws Exception {
        List<Collection<?>> results = new ArrayList<>();
        select("SELECT p FROM EagerParent p WHERE p.id <= 3", EagerParent.class, results::add);
        List<Object> objects = new ArrayList<>();
        for (Collection<?> result : results) {
            Object restored = serialize(result);
            assertSame("Wrong type of the deserialized result", Vector.class, restored.getClass());
            objects.addAll((Vector<?>)restored);
        }
        verifyChildren(objects);
    }

    /**
     * The objects are built in the order of the parents, the result has them in the order of the rows.
     */
    public void testSavedResultKeepsRowOrder() {
        List<Collection<?>> results = new ArrayList<>();
        select("SELECT p FROM EagerParent p WHERE p.id <= 50 ORDER BY p.id DESC", EagerParent.class, results::add);
        List<List<Long>> ids = results.stream().map(result -> result.stream().map(child -> ((EagerChild)child).getId()).toList()).toList();
        assertEquals("Wrong order", selectedChildIds, ids);
    }

    public void testReadingSavedResultDoesNotCacheDeletedObject() {
        verifyDeletedChildIsNotCached(result -> new ArrayList<>(result), false);
    }

    public void testSerializingSavedResultDoesNotCacheDeletedObject() {
        verifyDeletedChildIsNotCached(result -> {
            try {
                return (Collection<?>)serialize(result);
            } catch (Exception ex) {
                throw new AssertionError("The result must be serializable", ex);
            }
        }, false);
    }

    /**
     * The children of a parent that is cached already are part of the batch, but are not built for the parent.
     */
    public void testReadingSavedResultOfCachedParentDoesNotCacheDeletedObject() {
        verifyDeletedChildIsNotCached(result -> new ArrayList<>(result), true);
    }

    /**
     * The listener saves the result of the nested batch, which is done first, and fails the query.
     */
    public void testReadingSavedResultOfFailedQueryDoesNotCacheDeletedObject() {
        long id = createParentsWithChild();
        try {
            List<Collection<?>> results = new ArrayList<>();
            RuntimeException failure = new IllegalStateException("Expected by the test");
            try {
                select("SELECT p FROM EagerParent p WHERE p.id >= " + id, EagerParent.class, result -> {
                    results.add(result);
                    throw failure;
                });
                fail("The query does not fail");
            } catch (RuntimeException ex) {
                assertSame("Wrong exception", failure, ex);
            }
            assertEquals("Wrong number of batches", 1, results.size());
            deleteChild(id + 1);
            verifyNotCached(id + 1);
            assertEquals("Wrong children", selectedChildIds.get(0), results.get(0).stream().map(child -> ((EagerChild)child).getId()).toList());
            verifyNotCached(id + 1);
        } finally {
            deleteParentsWithChild(id);
        }
    }

    /**
     * Batch fetching with a join in both directions overflowed the stack too.
     */
    public void testJoinBatchFetch() {
        ServerSession session = JUnitTestCase.getServerSession(getPersistenceUnitName());
        List<ForeignReferenceMapping> mappings = List.of(
                (ForeignReferenceMapping)session.getDescriptor(EagerParent.class).getMappingForAttributeName("children"),
                (ForeignReferenceMapping)session.getDescriptor(EagerChild.class).getMappingForAttributeName("parent"));
        try {
            mappings.forEach(mapping -> mapping.setBatchFetchType(BatchFetchType.JOIN));
            // No other test may use the same query, it is prepared for JOIN.
            List<EagerParent> parents = select("SELECT p FROM EagerParent p WHERE p.id > 0", EagerParent.class, result -> { });
            assertEquals("Not all parents are selected", NUM_PARENTS, parents.size());
            parents.forEach(BatchFetchEagerListenerJUnitTest::verifyParent);
        } finally {
            mappings.forEach(mapping -> mapping.setBatchFetchType(BatchFetchType.IN));
        }
    }

    /**
     * A cursor builds its parents while the application reads it, the children it selected with the first parent
     * may be deleted until then.
     */
    public void testCursorDoesNotCacheDeletedObject() {
        long id = createParentsWithChild();
        // The mappings use IN, which only selects the children of the parents the cursor has read.
        ServerSession session = JUnitTestCase.getServerSession(getPersistenceUnitName());
        List<ForeignReferenceMapping> mappings = List.of(
                (ForeignReferenceMapping)session.getDescriptor(EagerParent.class).getMappingForAttributeName("children"),
                (ForeignReferenceMapping)session.getDescriptor(EagerChild.class).getMappingForAttributeName("parent"));
        EntityManager em = createEntityManager();
        try {
            mappings.forEach(mapping -> mapping.setBatchFetchType(BatchFetchType.JOIN));
            em.getEntityManagerFactory().getCache().evictAll();
            // No other test may use the same query, it is prepared for JOIN.
            CursoredStream cursor = (CursoredStream)em.createQuery("SELECT p FROM EagerParent p WHERE p.id BETWEEN " + id + " AND " + (id + 1) + " ORDER BY p.id")
                    .setHint(QueryHints.CURSOR, HintValues.TRUE)
                    .setHint(QueryHints.CURSOR_INITIAL_SIZE, 1)
                    .setHint(QueryHints.CURSOR_PAGE_SIZE, 1)
                    .getSingleResult();
            try {
                assertEquals("Wrong first parent", id, ((EagerParent)cursor.next()).getId());
                deleteChild(id + 1);
                // Deleting the child has cached the second parent, the cursor must build it.
                em.getEntityManagerFactory().getCache().evict(EagerParent.class);
                assertEquals("Wrong second parent", id + 1, ((EagerParent)cursor.next()).getId());
            } finally {
                cursor.close();
            }
            verifyNotCached(id + 1);
        } finally {
            mappings.forEach(mapping -> mapping.setBatchFetchType(BatchFetchType.IN));
            closeEntityManager(em);
            deleteParentsWithChild(id);
        }
    }

    /**
     * Delete a child after its batch was selected, but before the listener's result is read.
     */
    private void verifyDeletedChildIsNotCached(Function<Collection<?>, Collection<?>> reader, boolean isParentCached) {
        long id = createParentsWithChild();
        try {
            List<Collection<?>> results = new ArrayList<>();
            select("SELECT p FROM EagerParent p WHERE p.id >= " + id, EagerParent.class, results::add, isParentCached ? id : null);
            // The last batch has all children, the others are fetched back by them and are done before.
            assertEquals("Wrong size of the batch", 2, results.get(results.size() - 1).size());
            // The child of the second parent is in the nested batches too.
            deleteChild(id + 1);
            verifyNotCached(id + 1);

            for (int i = 0; i < results.size(); i++) {
                Collection<?> children = reader.apply(results.get(i));
                assertEquals("The result has the children at the time of the query", selectedChildIds.get(i),
                        children.stream().map(child -> ((EagerChild)child).getId()).toList());
                children.forEach(child -> assertEquals("Wrong parent", ((EagerChild)child).getId(), ((EagerChild)child).getParent().getId()));
            }
            verifyNotCached(id + 1);
        } finally {
            deleteParentsWithChild(id);
        }
    }

    private void verifyNotCached(long childId) {
        EntityManager em = createEntityManager();
        try {
            assertFalse("The deleted child is cached", em.getEntityManagerFactory().getCache().contains(EagerChild.class, childId));
            assertNull("The deleted child is found", em.find(EagerChild.class, childId));
        } finally {
            closeEntityManager(em);
        }
    }

    /**
     * Create two parents with one child each and return the first id.
     */
    private long createParentsWithChild() {
        long id = NUM_PARENTS + 1;
        inTransaction(em -> {
            for (long i = id; i <= id + 1; i++) {
                EagerParent parent = new EagerParent(i);
                em.persist(parent);
                em.persist(new EagerChild(i, parent));
            }
        });
        return id;
    }

    private void deleteChild(long id) {
        inTransaction(em -> {
            EagerChild child = em.find(EagerChild.class, id);
            child.getParent().getChildren().remove(child);
            em.remove(child);
        });
    }

    private void deleteParentsWithChild(long id) {
        inTransaction(em -> {
            em.createQuery("DELETE FROM EagerChild c WHERE c.id >= " + id).executeUpdate();
            em.createQuery("DELETE FROM EagerParent p WHERE p.id >= " + id).executeUpdate();
        });
    }

    private void inTransaction(Consumer<EntityManager> work) {
        EntityManager em = createEntityManager();
        try {
            beginTransaction(em);
            work.accept(em);
            commitTransaction(em);
        } finally {
            if (isTransactionActive(em)) {
                rollbackTransaction(em);
            }
            closeEntityManager(em);
        }
    }

    private static Object serialize(Object object) throws IOException, ClassNotFoundException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ObjectOutputStream output = new ObjectOutputStream(bytes)) {
            output.writeObject(object);
        }
        try (ObjectInputStream input = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
            return input.readObject();
        }
    }

    private <T> List<T> select(String jpql, Class<T> type, Consumer<Collection<?>> childBatchListener) {
        return select(jpql, type, childBatchListener, null);
    }

    /**
     * Execute the query while a listener is registered that gets the results of the batch queries selecting children.
     * Only the given parent is cached before.
     */
    private <T> List<T> select(String jpql, Class<T> type, Consumer<Collection<?>> childBatchListener, Long cachedParentId) {
        ServerSession session = JUnitTestCase.getServerSession(getPersistenceUnitName());
        SessionEventAdapter listener = new SessionEventAdapter() {
            @Override
            public void postExecuteQuery(SessionEvent event) {
                // Only batch queries include the rows. The cast is what an existing listener does.
                if (event.getResult() instanceof ComplexQueryResult result && event.getQuery().getReferenceClass() == EagerChild.class) {
                    selectedChildIds.add(((List<?>)result.getData()).stream().map(row -> ((Number)((DataRecord)row).get("ID")).longValue()).toList());
                    childBatchListener.accept((Vector<?>)result.getResult());
                }
            }
        };
        selectedChildIds.clear();
        EntityManager em = createEntityManager();
        try {
            em.getEntityManagerFactory().getCache().evictAll();
            if (cachedParentId != null) {
                assertNotNull("The parent does not exist", em.find(EagerParent.class, cachedParentId));
                em.getEntityManagerFactory().getCache().evict(EagerChild.class);
                em.clear();
            }
            session.getEventManager().addListener(listener);
            return em.createQuery(jpql, type).getResultList();
        } finally {
            session.getEventManager().removeListener(listener);
            closeEntityManager(em);
        }
    }

    private static void verifyChildren(List<Object> objects) {
        assertFalse("The listener got no objects", objects.isEmpty());
        for (Object object : objects) {
            EagerChild child = (EagerChild)object;
            assertEquals("Wrong parent of child " + child.getId(), child.getId(), child.getParent().getId());
            verifyParent(child.getParent());
        }
        assertEquals("Wrong children", List.of(1L, 2L, 3L), objects.stream().map(object -> ((EagerChild)object).getId()).distinct().sorted().toList());
    }

    private static void verifyParent(EagerParent parent) {
        assertEquals("Wrong number of children of parent " + parent.getId(), 1, parent.getChildren().size());
        EagerChild child = parent.getChildren().iterator().next();
        assertEquals("Wrong child of parent " + parent.getId(), parent.getId(), child.getId());
        assertSame("Wrong parent of child " + child.getId(), parent, child.getParent());
    }

    @Override
    public String getPersistenceUnitName() {
        return "batchfetch";
    }
}
