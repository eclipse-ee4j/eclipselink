/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation. All rights reserved.
 * Copyright (c) 1998, 2025 Oracle and/or its affiliates. All rights reserved.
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

package org.eclipse.persistence.testing.tests.jpa.batchfetch;

import jakarta.persistence.EntityManager;
import jakarta.persistence.TypedQuery;
import junit.framework.Test;
import junit.framework.TestSuite;
import org.eclipse.persistence.config.QueryHints;
import org.eclipse.persistence.jpa.JpaHelper;
import org.eclipse.persistence.testing.framework.jpa.junit.JUnitTestCase;
import org.eclipse.persistence.testing.models.jpa.batchfetch.BatchFetchCacheTableCreator;
import org.eclipse.persistence.testing.models.jpa.batchfetch.Child;
import org.eclipse.persistence.testing.models.jpa.batchfetch.Parent;
import org.eclipse.persistence.testing.models.jpa.batchfetch.Place;
import org.eclipse.persistence.testing.models.jpa.batchfetch.Ticket;
import org.eclipse.persistence.testing.models.jpa.batchfetch.Visit;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;

public class BatchFetchCacheJUnitTest extends JUnitTestCase {

    public BatchFetchCacheJUnitTest() {
        super();
    }

    public BatchFetchCacheJUnitTest(String name) {
        super(name);
    }

    public static Test suite() {
        TestSuite suite = new TestSuite();
        suite.setName("BatchFetchCacheJunitTest");
        suite.addTest(new BatchFetchCacheJUnitTest("testSetup"));
        suite.addTest(new BatchFetchCacheJUnitTest("testSelectChildren"));
        suite.addTest(new BatchFetchCacheJUnitTest("testUnitOfWorkReleasedAfterEviction"));
        suite.addTest(new BatchFetchCacheJUnitTest("testUnitOfWorkOfParameterReleased"));
        return suite;
    }

    /**
     * The setup is done as a test, both to record its failure, and to allow execution in the server.
     */
    public void testSetup() {
        new BatchFetchCacheTableCreator().replaceTables(JUnitTestCase.getServerSession(
                getPersistenceUnitName()));
        EntityManager em = createEntityManager();
        createRecords(em);
    }

    public void createRecords(EntityManager em) {
        try {
            beginTransaction(em);
            Parent p1 = new Parent(1);
            Parent p2 = new Parent(2);
            Parent p3 = new Parent(3);
            em.persist(p1);
            em.persist(p2);
            em.persist(p3);

            Child u1 = new Child(1, p1);
            Child u2 = new Child(2, p2);
            Child u3 = new Child(3, p3);
            em.persist(u1);
            em.persist(u2);
            em.persist(u3);

            for (Parent parent : List.of(p1, p2, p3)) {
                Place place = new Place(new Place.PlaceId("C" + parent.getId(), parent.getId()));
                em.persist(place);
                Ticket ticket = new Ticket(parent, "T" + parent.getId());
                em.persist(ticket);
                em.persist(new Visit(parent.getId(), parent, place, ticket));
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

    public void testSelectChildren() {
        EntityManager em = createEntityManager();
        em.getEntityManagerFactory().getCache().evictAll();

        try {
            TypedQuery<Child> q = em.createQuery("SELECT c FROM Child c", Child.class);
            q.setHint(QueryHints.BATCH_SIZE, 1);
            List<Child> result = q.getResultList();
            assertEquals("Not all rows are selected", 3, result.size());
            List<Parent> parents = result.stream().map(Child::getParent).filter(Objects::nonNull).toList();
            assertEquals("Not all rows have parents", 3, parents.size());
            List<Child> childrenOfParents = parents.stream()
                                                   .map(Parent::getChildren)
                                                   .flatMap(Collection::stream)
                                                   .filter(Objects::nonNull)
                                                   .toList();
            assertEquals("Not all parents have children", 3, childrenOfParents.size());
        } catch (RuntimeException e) {
            closeEntityManager(em);
            throw e;
        }
    }

    /**
     * The entities of an open entity manager use the same shared objects as an entity manager that reads them again
     * after an eviction. They must not keep the unit of work of that entity manager in memory (issue 1862).
     */
    public void testUnitOfWorkReleasedAfterEviction() throws InterruptedException {
        EntityManager em = createEntityManager();
        try {
            em.getEntityManagerFactory().getCache().evictAll();
            List<Parent> parents = em.createQuery("SELECT p FROM Parent p", Parent.class).getResultList();
            assertEquals("Not all rows are selected", 3, parents.size());
            em.getEntityManagerFactory().getCache().evictAll();

            WeakReference<Object> unitOfWork = readParentsInNewEntityManager();
            assertReleased(unitOfWork);

            // The batch query still works without the unit of work.
            for (Parent parent : parents) {
                assertEquals("Not all parents have children", 1, parent.getChildren().size());
            }
        } finally {
            closeEntityManager(em);
        }
    }

    /**
     * An entity that is a parameter of a query references the unit of work that manages it. The batch queries use the
     * parameter again, but must not keep that unit of work in memory (issue 1862).
     */
    public void testUnitOfWorkOfParameterReleased() throws InterruptedException {
        checkParameter("v.place = :parameter", em -> visit(em).getPlace(), 1);
        checkParameter("v.place <> :parameter", em -> visit(em).getPlace(), 2);
        checkParameter("v.ticket IN :parameter", em -> List.of(visit(em).getTicket()), 1);
        checkParameter("v.place.id = :parameter", em -> visit(em).getPlace().getId(), 1);
        checkParameter("v.ticketByCode = :parameter", em -> visit(em).getTicket(), 1);
        checkParameter("v.ticket = :parameter", em -> visit(em).getTicket(), 1);
        checkParameter("v.host = :parameter", em -> visit(em).getHost(), 1);
    }

    private static Visit visit(EntityManager em) {
        return em.createQuery("SELECT v FROM Visit v WHERE v.parent.id = (SELECT MIN(p.id) FROM Parent p)", Visit.class)
                .getSingleResult();
    }

    private void checkParameter(String condition, Function<EntityManager, Object> parameter, int count) throws InterruptedException {
        EntityManager em = createEntityManager();
        try {
            em.getEntityManagerFactory().getCache().evictAll();
            List<Long> ids = new ArrayList<>();
            assertReleased(readVisitsInNewEntityManager(condition, parameter, ids));
            assertEquals(condition, count, ids.size());

            // The shared visits run their batch queries now.
            for (Long id : ids) {
                Visit visit = em.find(Visit.class, id);
                assertNotNull(condition, visit.getParent());
                assertEquals(condition, id.longValue(), visit.getParent().getId());
                assertNotNull(condition, visit.getHost());
                assertEquals(condition, id.longValue(), visit.getHost().getId());
            }
        } finally {
            closeEntityManager(em);
        }
    }

    // A method of its own, so that no local variable keeps the entity manager.
    private WeakReference<Object> readVisitsInNewEntityManager(String condition, Function<EntityManager, Object> parameter, List<Long> ids) {
        EntityManager em = createEntityManager();
        try {
            Object value = parameter.apply(em);
            // The visits get their value holders from the query with the parameter.
            em.getEntityManagerFactory().getCache().evictAll();
            for (Visit visit : em.createQuery("SELECT v FROM Visit v WHERE " + condition, Visit.class)
                    .setParameter("parameter", value).getResultList()) {
                ids.add(visit.getId());
            }
            return new WeakReference<>(JpaHelper.getEntityManager(em).getUnitOfWork());
        } finally {
            closeEntityManager(em);
        }
    }

    private static void assertReleased(WeakReference<Object> unitOfWork) throws InterruptedException {
        for (int i = 0; i < 100 && unitOfWork.get() != null; i++) {
            System.gc();
            Thread.sleep(20);
        }
        assertNull("The unit of work of a closed entity manager is still referenced", unitOfWork.get());
    }

    // A method of its own, so that no local variable keeps the entity manager.
    private WeakReference<Object> readParentsInNewEntityManager() {
        EntityManager em = createEntityManager();
        try {
            assertEquals("Not all rows are selected", 3,
                    em.createQuery("SELECT p FROM Parent p", Parent.class).getResultList().size());
            return new WeakReference<>(JpaHelper.getEntityManager(em).getUnitOfWork());
        } finally {
            closeEntityManager(em);
        }
    }

    @Override
    public String getPersistenceUnitName() {
        return "batchfetch";
    }
}
