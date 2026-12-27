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
import org.eclipse.persistence.queries.ComplexQueryResult;
import org.eclipse.persistence.sessions.SessionEvent;
import org.eclipse.persistence.sessions.SessionEventAdapter;
import org.eclipse.persistence.sessions.server.ServerSession;
import org.eclipse.persistence.testing.framework.jpa.junit.JUnitTestCase;
import org.eclipse.persistence.testing.models.jpa.batchfetch.BatchFetchEagerTableCreator;
import org.eclipse.persistence.testing.models.jpa.batchfetch.EagerChild;
import org.eclipse.persistence.testing.models.jpa.batchfetch.EagerParent;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Vector;
import java.util.function.Consumer;

/**
 * The objects of an eager batch fetch are built on demand. A session event listener must not notice that:
 * the result of the batch query is still a collection of the objects. Registering a listener must not
 * bring back the stack overflow of building the whole batch at once either.
 */
public class BatchFetchEagerListenerJUnitTest extends JUnitTestCase {
    private static final int NUM_PARENTS = 700;
    /** The default batch size, the second batch has the remaining objects. */
    private static final int BATCH_SIZE = 500;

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
        assertEquals("Wrong batch sizes", List.of(BATCH_SIZE, NUM_PARENTS - BATCH_SIZE), sizes);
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
     * The list only holds objects for serialization, as the Vector it replaces.
     */
    public void testResultIsSerializable() throws Exception {
        List<Collection<?>> results = new ArrayList<>();
        select("SELECT p FROM EagerParent p WHERE p.id < 0", EagerParent.class, results::add);
        assertTrue("Nothing to batch fetch without parents", results.isEmpty());

        // The entities are not serializable, the empty batch of a parent without children is.
        EntityManager em = createEntityManager();
        try {
            beginTransaction(em);
            em.persist(new EagerParent(NUM_PARENTS + 1));
            em.flush();
            commitTransaction(em);
            select("SELECT p FROM EagerParent p WHERE p.id > " + NUM_PARENTS, EagerParent.class, results::add);
        } finally {
            beginTransaction(em);
            em.remove(em.find(EagerParent.class, (long)(NUM_PARENTS + 1)));
            commitTransaction(em);
            closeEntityManager(em);
        }
        assertEquals("Wrong number of batches", 1, results.size());
        assertTrue("The parent has no children", results.get(0).isEmpty());

        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ObjectOutputStream output = new ObjectOutputStream(bytes)) {
            output.writeObject(results.get(0));
        }
        try (ObjectInputStream input = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
            assertEquals("Wrong deserialized result", new Vector<>(), input.readObject());
        }
    }

    /**
     * Execute the query while a listener is registered that gets the results of the batch queries selecting children.
     */
    private <T> List<T> select(String jpql, Class<T> type, Consumer<Collection<?>> childBatchListener) {
        ServerSession session = JUnitTestCase.getServerSession(getPersistenceUnitName());
        SessionEventAdapter listener = new SessionEventAdapter() {
            @Override
            public void postExecuteQuery(SessionEvent event) {
                // Only batch queries include the rows. The cast is what an existing listener does.
                if (event.getResult() instanceof ComplexQueryResult result && event.getQuery().getReferenceClass() == EagerChild.class) {
                    childBatchListener.accept((Vector<?>)result.getResult());
                }
            }
        };
        EntityManager em = createEntityManager();
        session.getEventManager().addListener(listener);
        try {
            em.getEntityManagerFactory().getCache().evictAll();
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
