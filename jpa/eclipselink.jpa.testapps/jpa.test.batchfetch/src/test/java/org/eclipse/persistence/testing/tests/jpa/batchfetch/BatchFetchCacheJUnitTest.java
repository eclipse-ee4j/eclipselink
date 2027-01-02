/*
 * Copyright (c) 2026, 2027 Contributors to the Eclipse Foundation. All rights reserved.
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
import org.eclipse.persistence.queries.FetchGroupTracker;
import org.eclipse.persistence.testing.framework.jpa.junit.JUnitTestCase;
import org.eclipse.persistence.testing.models.jpa.batchfetch.Badge;
import org.eclipse.persistence.testing.models.jpa.batchfetch.BatchFetchCacheTableCreator;
import org.eclipse.persistence.testing.models.jpa.batchfetch.Child;
import org.eclipse.persistence.testing.models.jpa.batchfetch.Desk;
import org.eclipse.persistence.testing.models.jpa.batchfetch.Parent;
import org.eclipse.persistence.testing.models.jpa.batchfetch.Place;
import org.eclipse.persistence.testing.models.jpa.batchfetch.Ticket;
import org.eclipse.persistence.testing.models.jpa.batchfetch.Token;
import org.eclipse.persistence.testing.models.jpa.batchfetch.Topic;
import org.eclipse.persistence.testing.models.jpa.batchfetch.Visit;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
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
        suite.addTest(new BatchFetchCacheJUnitTest("testUnfetchedAttributeOfParameterNotRead"));
        suite.addTest(new BatchFetchCacheJUnitTest("testDetachedReferenceAsParameter"));
        suite.addTest(new BatchFetchCacheJUnitTest("testUnfetchedKeyOfRelationshipNotRead"));
        suite.addTest(new BatchFetchCacheJUnitTest("testDetachedRelationshipOfParameter"));
        suite.addTest(new BatchFetchCacheJUnitTest("testParameterWithTransformedColumn"));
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
                Topic topic = new Topic(parent.getId(), "N" + parent.getId(), ticket);
                em.persist(topic);
                Token token = new Token(parent.getId(), "K" + parent.getId());
                em.persist(token);
                Badge badge = new Badge(parent.getId() + 10, parent);
                em.persist(badge);
                Desk desk = new Desk(parent.getId() + 20, badge);
                em.persist(desk);
                em.persist(new Visit(parent.getId(), parent, place, ticket, topic, token, desk));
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
        // The parameters are read without the visits, because a query does not build managed visits again.
        checkParameter("v.place = :parameter", Entities::place, 1);
        checkParameter("v.place <> :parameter", Entities::place, 2);
        checkParameter("v.ticket IN :parameter", em -> List.of(em.find(Ticket.class, Entities.id(em))), 1);
        checkParameter("v.place.id = :parameter", em -> Entities.place(em).getId(), 1);
        checkParameter("v.ticketByCode = :parameter", em -> em.find(Ticket.class, Entities.id(em)), 1);
        checkParameter("v.ticket = :parameter", em -> em.find(Ticket.class, Entities.id(em)), 1);
        checkParameter("v.host = :parameter", em -> em.find(Parent.class, Entities.id(em)), 1);
        checkParameter("v.topic = :parameter", em -> em.find(Topic.class, Entities.id(em)), 1);
        // The column of the desk has its value from a lazy relationship of the eager badge.
        checkParameter("v.desk = :parameter", Entities::desk, 1);
        checkParameter("v.topic = :parameter", Entities::topicOfReference, 1);
        checkParameter("v.id IN :parameter", em -> em.find(Topic.class, Entities.id(em)).getVisitList(), 1);
        checkParameter("v.id IN :parameter", em -> em.find(Topic.class, Entities.id(em)).getVisitSet(), 1);
        // The hash code of a ticket needs its parent, which the copy of a ticket does not have.
        checkParameter("v.ticket IN :parameter", em -> em.find(Topic.class, Entities.id(em)).getTickets(), 1);
    }

    /**
     * The query needs only the id of a reference, so it must not load the other attributes.
     */
    public void testUnfetchedAttributeOfParameterNotRead() {
        EntityManager em = createEntityManager();
        try {
            long id = Entities.id(em);
            clearIdentityMaps();
            Topic topic = em.getReference(Topic.class, id);
            if (!isWeavingEnabled(getPersistenceUnitName())) {
                // There are no references that are not loaded.
                return;
            }
            assertFalse("The reference is loaded", Entities.isNameFetched(topic));
            checkRelationships(em, "v.topic = :parameter", topic);
            checkRelationships(em, "v.topic IN :parameter", List.of(topic));
            assertFalse("The query loaded the reference", Entities.isNameFetched(topic));
        } finally {
            closeEntityManager(em);
        }
    }

    /**
     * The attributes of a reference cannot be loaded after its serialization, and the query does not need them.
     */
    public void testDetachedReferenceAsParameter() throws Exception {
        EntityManager em = createEntityManager();
        Topic topic;
        try {
            long id = Entities.id(em);
            clearIdentityMaps();
            topic = Entities.serialize(em.getReference(Topic.class, id));
        } finally {
            closeEntityManager(em);
        }
        em = createEntityManager();
        try {
            checkRelationships(em, "v.topic = :parameter", topic);
            checkRelationships(em, "v.topic IN :parameter", List.of(topic));
        } finally {
            closeEntityManager(em);
        }
    }

    /**
     * The relationship joins on the name of its target, which a reference does not have. The query needs only the id
     * of the topic, so it must not load the target.
     */
    public void testUnfetchedKeyOfRelationshipNotRead() throws Exception {
        EntityManager em = createEntityManager();
        try {
            clearIdentityMaps();
            Topic topic = Entities.topicOfReference(em);
            Topic mainTopic = topic.getMainTopic();
            if (!isWeavingEnabled(getPersistenceUnitName())) {
                // There are no references that are not loaded.
                return;
            }
            assertFalse("The reference is loaded", Entities.isNameFetched(mainTopic));
            checkRelationships(em, "v.topic = :parameter", topic);
            checkRelationships(em, "v.topic IN :parameter", List.of(topic));
            assertFalse("The query loaded the reference", Entities.isNameFetched(mainTopic));

            // The name cannot be loaded after a serialization.
            topic.setMainTopic(Entities.serialize(mainTopic));
            checkRelationships(em, "v.topic = :parameter", topic);
            checkRelationships(em, "v.topic IN :parameter", List.of(topic));
        } finally {
            closeEntityManager(em);
        }
    }

    /**
     * A relationship that was not read before the serialization has no value if its target was in the shared cache.
     */
    public void testDetachedRelationshipOfParameter() throws Exception {
        EntityManager em = createEntityManager();
        long id = Entities.id(em);
        try {
            beginTransaction(em);
            em.find(Topic.class, id).setMainTopic(em.find(Topic.class, id + 1));
            commitTransaction(em);
        } finally {
            closeEntityManager(em);
        }
        clearIdentityMaps();
        em = createEntityManager();
        try {
            assertEquals(id + 1, em.find(Topic.class, id).getMainTopic().getId());
        } finally {
            closeEntityManager(em);
        }
        em = createEntityManager();
        try {
            Topic topic = Entities.serialize(em.find(Topic.class, id));
            checkRelationships(em, "v.topic = :parameter", topic);
            checkRelationships(em, "v.topic IN :parameter", List.of(topic));
        } finally {
            closeEntityManager(em);
        }
    }

    /**
     * The batch queries need the same value of the transformed column as the query.
     */
    public void testParameterWithTransformedColumn() {
        EntityManager em = createEntityManager();
        try {
            checkRelationships(em, "v.token = :parameter", em.find(Token.class, Entities.id(em)));
        } finally {
            closeEntityManager(em);
        }
    }

    // An eviction only invalidates the objects, and a reference to an invalid object is loaded.
    private void clearIdentityMaps() {
        getServerSession(getPersistenceUnitName()).getIdentityMapAccessor().initializeAllIdentityMaps();
    }

    private void checkRelationships(EntityManager em, String condition, Object parameter) {
        long id = Entities.id(em);
        // Both relationships have the same target, so each one is loaded with an empty cache.
        for (Function<Visit, Parent> relationship : List.<Function<Visit, Parent>>of(Visit::getParent, Visit::getHost)) {
            em.getEntityManagerFactory().getCache().evictAll();
            EntityManager reader = createEntityManager();
            try {
                Visit visit = reader.createQuery("SELECT v FROM Visit v WHERE " + condition, Visit.class)
                        .setParameter("parameter", parameter).getSingleResult();
                assertEquals(condition, id, visit.getId());
                assertNotNull(condition, relationship.apply(visit));
                assertEquals(condition, id, relationship.apply(visit).getId());
            } finally {
                closeEntityManager(reader);
            }
        }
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

    /**
     * JUnit reads the methods of the test class, and that loads the classes in their signatures before they are woven.
     */
    private static final class Entities {
        static Place place(EntityManager em) {
            long id = id(em);
            return em.find(Place.class, new Place.PlaceId("C" + id, id));
        }

        static Desk desk(EntityManager em) {
            return em.find(Desk.class, id(em) + 20);
        }

        static Topic topicOfReference(EntityManager em) {
            long id = id(em);
            Topic topic = em.find(Topic.class, id);
            topic.setMainTopic(em.getReference(Topic.class, id + 1));
            return topic;
        }

        static Topic serialize(Topic topic) throws Exception {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (ObjectOutputStream out = new ObjectOutputStream(bytes)) {
                out.writeObject(topic);
            }
            try (ObjectInputStream in = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
                return (Topic) in.readObject();
            }
        }

        /** The ids of the parents are generated, and the other entities have the same ones. */
        static long id(EntityManager em) {
            return em.createQuery("SELECT MIN(p.id) FROM Parent p", Long.class).getSingleResult();
        }

        static boolean isNameFetched(Topic topic) {
            return !(topic instanceof FetchGroupTracker tracker) || tracker._persistence_isAttributeFetched("name");
        }
    }
}
