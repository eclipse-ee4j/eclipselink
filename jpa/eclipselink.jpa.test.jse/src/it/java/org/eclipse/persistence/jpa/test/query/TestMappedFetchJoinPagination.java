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
//     12/14/2026: Doug Clarke
//       - #3162, #3147: Read a to-many fetch join apart from a hierarchical or paginated query (developed with AI assistance)
package org.eclipse.persistence.jpa.test.query;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.LockModeType;
import jakarta.persistence.PersistenceUnitUtil;
import jakarta.persistence.TypedQuery;

import org.eclipse.persistence.annotations.BatchFetchType;
import org.eclipse.persistence.config.HintValues;
import org.eclipse.persistence.config.QueryHints;
import org.eclipse.persistence.expressions.ExpressionBuilder;
import org.eclipse.persistence.jpa.JpaEntityManager;
import org.eclipse.persistence.jpa.JpaEntityManagerFactory;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.jpa.test.framework.SQLListener;
import org.eclipse.persistence.jpa.test.query.model.JoinFetchChild;
import org.eclipse.persistence.jpa.test.query.model.JoinFetchKeyParent;
import org.eclipse.persistence.jpa.test.query.model.JoinFetchParent;
import org.eclipse.persistence.queries.Cursor;
import org.eclipse.persistence.queries.ReadAllQuery;
import org.junit.Assume;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

/**
 * Pagination counts the entities, not the rows of the collections which their mappings fetch join.
 */
@RunWith(EmfRunner.class)
public class TestMappedFetchJoinPagination {

    private static final String JPQL = "SELECT p FROM JoinFetchParent p ORDER BY p.id";

    @Emf(createTables = DDLGen.DROP_CREATE, classes = { JoinFetchParent.class, JoinFetchChild.class,
            JoinFetchKeyParent.class, JoinFetchKeyParent.Note.class })
    private EntityManagerFactory emf;

    @SQLListener
    private List<String> sql;

    /** The parents are 10 above 7, 5 and 8, 7 above 1, and 8 above 2. Parent 8 has no tags, so the inner join drops it. */
    @Before
    public void persistParents() {
        try (EntityManager em = emf.createEntityManager()) {
            em.getTransaction().begin();
            if (em.createQuery("SELECT COUNT(p) FROM JoinFetchParent p", Long.class).getSingleResult() == 0) {
                JoinFetchParent root = persist(em, 10, "root", null);
                JoinFetchParent first = persist(em, 7, "a", root);
                persist(em, 5, "b", root);
                persist(em, 1, "leaf", first);
                JoinFetchParent untagged = persist(em, 8, "c", root);
                untagged.getTags().clear();
                persist(em, 2, "leaf", untagged);
                for (long b = 1; b <= 5; b++) {
                    JoinFetchKeyParent parent = new JoinFetchKeyParent(1, b);
                    parent.getTags().addAll(Set.of("x" + b, "y" + b));
                    if (b != 2) {
                        parent.getNotes().add(new JoinFetchKeyParent.Note("n" + b));
                        parent.getNotes().add(new JoinFetchKeyParent.Note("m" + b));
                    }
                    em.persist(parent);
                }
            }
            em.getTransaction().commit();
        }
        emf.getCache().evictAll();
        sql.clear();
    }

    private static JoinFetchParent persist(EntityManager em, long id, String name, JoinFetchParent parent) {
        JoinFetchParent entity = new JoinFetchParent(id, name, parent);
        // The position of a child is not the order of its primary key.
        entity.getChildren().add(new JoinFetchChild(id * 10 + 1, "second"));
        entity.getChildren().add(new JoinFetchChild(id * 10, "first"));
        entity.getTags().addAll(Set.of("x" + id, "y" + id, "z" + id));
        em.persist(entity);
        return entity;
    }

    @Test
    public void testMaxResults() {
        try (EntityManager em = emf.createEntityManager()) {
            assertParents(List.of(1L, 2L, 5L), em.createQuery(JPQL, JoinFetchParent.class).setMaxResults(3).getResultList());
        }
        assertEquals("One statement for the page, and one for each collection: " + sql, 3, sql.size());
    }

    @Test
    public void testFirstResult() {
        try (EntityManager em = emf.createEntityManager()) {
            assertParents(List.of(5L, 7L, 10L), em.createQuery(JPQL, JoinFetchParent.class).setFirstResult(2).getResultList());
        }
    }

    @Test
    public void testPagesWithoutOrdering() {
        List<Long> ids = new ArrayList<>();
        for (int page = 0; page < 3; page++) {
            try (EntityManager em = emf.createEntityManager()) {
                List<JoinFetchParent> parents = em.createQuery("SELECT p FROM JoinFetchParent p", JoinFetchParent.class)
                        .setFirstResult(page * 2).setMaxResults(2).getResultList();
                ids.addAll(assertComplete(parents));
            }
        }
        assertEquals(List.of(1L, 2L, 5L, 7L, 10L), ids);
    }

    @Test
    public void testWithoutPaginationKeepsJoin() {
        try (EntityManager em = emf.createEntityManager()) {
            assertParents(List.of(1L, 2L, 5L, 7L, 10L), em.createQuery(JPQL, JoinFetchParent.class).getResultList());
        }
        assertEquals(sql.toString(), 1, sql.size());
    }

    /** The same query is prepared again when its pagination changes. */
    @Test
    public void testChangingPagination() {
        // On 5.0, SQL Server keeps the previous limit when the same query is paged again with another one (fixed on
        // master by #2942), so there each page size gets a query of its own.
        boolean newQueryPerPage = emf.unwrap(JpaEntityManagerFactory.class).getServerSession().getPlatform().isSQLServer();
        try (EntityManager em = emf.createEntityManager()) {
            TypedQuery<JoinFetchParent> query = em.createQuery(JPQL, JoinFetchParent.class);
            for (int repeat = 0; repeat < 2; repeat++) {
                // On 5.0 setMaxResults(Integer.MAX_VALUE) keeps the previous limit (#2946 is on master only), so the
                // largest page has room for every parent instead.
                for (int max : new int[] { 100, 3, 1 }) {
                    em.clear();
                    emf.getCache().evictAll();
                    sql.clear();
                    if (newQueryPerPage) {
                        query = em.createQuery(JPQL, JoinFetchParent.class);
                    }
                    List<JoinFetchParent> parents = query.setMaxResults(max).getResultList();
                    assertParents(List.of(1L, 2L, 5L, 7L, 10L).subList(0, Math.min(5, max)), parents);
                }
            }
        }
    }

    /** The joins left out of the statement return to it when the query is prepared again without pagination. */
    @Test
    public void testReusedQuery() {
        ReadAllQuery query = new ReadAllQuery(JoinFetchParent.class);
        query.addOrdering(query.getExpressionBuilder().get("id"));
        for (int max : new int[] { 0, 3, 0, 2 }) {
            emf.getCache().evictAll();
            query.setMaxRows(max);
            // A prepared query otherwise keeps its statement, and passes the limit of 0 to it.
            query.setIsPrepared(false);
            sql.clear();
            try (EntityManager em = emf.createEntityManager()) {
                assertParents(List.of(1L, 2L, 5L, 7L, 10L).subList(0, max == 0 ? 5 : max), execute(em, query));
            }
            assertEquals(sql.toString(), max == 0 ? 1 : 3, sql.size());
        }
    }

    @Test
    public void testParameterAndCondition() {
        try (EntityManager em = emf.createEntityManager()) {
            for (long min : new long[] { 2, 5 }) {
                assertParents(min == 2 ? List.of(2L, 5L) : List.of(5L, 7L), em.createQuery(
                        "SELECT p FROM JoinFetchParent p WHERE p.id >= :min OR p.name = 'none' ORDER BY p.id", JoinFetchParent.class)
                        .setParameter("min", min).setMaxResults(2).getResultList());
            }
        }
    }

    /** A condition on the same collection does not limit the content of the collection. */
    @Test
    public void testConditionOnCollection() {
        try (EntityManager em = emf.createEntityManager()) {
            assertParents(List.of(7L), em.createQuery(
                    "SELECT DISTINCT p FROM JoinFetchParent p JOIN p.children c WHERE c.id = 70 ORDER BY p.id", JoinFetchParent.class)
                    .setMaxResults(2).getResultList());
        }
    }

    @Test
    public void testRefresh() {
        try (EntityManager em = emf.createEntityManager()) {
            JoinFetchParent parent = em.find(JoinFetchParent.class, 1L);
            parent.getChildren().remove(0);
            parent.getTags().clear();
            assertParents(List.of(1L, 2L), em.createQuery(JPQL, JoinFetchParent.class)
                    .setHint(QueryHints.REFRESH, HintValues.TRUE).setMaxResults(2).getResultList());
        }
    }

    @Test
    public void testReadOnly() {
        try (EntityManager em = emf.createEntityManager()) {
            assertParents(List.of(1L, 2L, 5L), em.createQuery(JPQL, JoinFetchParent.class)
                    .setHint(QueryHints.READ_ONLY, HintValues.TRUE).setMaxResults(3).getResultList());
        }
    }

    /** A batch fetch type set by the query is kept, also when its limit does not count the entities. */
    @Test
    public void testOtherBatchFetchType() {
        for (BatchFetchType type : BatchFetchType.values()) {
            emf.getCache().evictAll();
            try (EntityManager em = emf.createEntityManager()) {
                assertParents(List.of(1L, 2L, 5L), em.createQuery(JPQL, JoinFetchParent.class)
                        .setHint(QueryHints.BATCH_TYPE, type).setMaxResults(3).getResultList());
            }
        }
    }

    @Test
    public void testBatchFetchSize() {
        try (EntityManager em = emf.createEntityManager()) {
            assertParents(List.of(1L, 2L, 5L, 7L), em.createQuery(JPQL, JoinFetchParent.class)
                    .setHint(QueryHints.BATCH_SIZE, 2).setMaxResults(4).getResultList());
        }
    }

    /** The joined rows are locked too, so the joins stay in the statement. */
    @Test
    public void testPessimisticLock() {
        Assume.assumeTrue(emf.unwrap(JpaEntityManagerFactory.class).getServerSession().getPlatform().isMySQL());
        try (EntityManager em = emf.createEntityManager()) {
            em.getTransaction().begin();
            em.createQuery(JPQL, JoinFetchParent.class).setLockMode(LockModeType.PESSIMISTIC_WRITE).setMaxResults(3).getResultList();
            em.getTransaction().rollback();
        }
        assertTrue(sql.toString(), sql.get(0).contains("JOIN_FETCH_TAG"));
    }

    /** The inner join of the notes drops the parent 2, which has none. */
    @Test
    public void testCompositeKey() {
        try (EntityManager em = emf.createEntityManager()) {
            assertKeyParents(em);
        }
    }

    /** The collections are loaded before the result is returned, so they are there after the entity manager is closed. */
    @Test
    public void testDetachedResult() {
        for (int max : new int[] { 3, 100 }) {
            emf.getCache().evictAll();
            List<JoinFetchParent> parents;
            try (EntityManager em = emf.createEntityManager()) {
                parents = em.createQuery(JPQL, JoinFetchParent.class).setMaxResults(max).getResultList();
            }
            PersistenceUnitUtil util = emf.getPersistenceUnitUtil();
            for (JoinFetchParent parent : parents) {
                assertTrue("page " + max, util.isLoaded(parent, "children"));
                assertTrue("page " + max, util.isLoaded(parent, "tags"));
            }
            assertParents(max == 3 ? List.of(1L, 2L, 5L) : List.of(1L, 2L, 5L, 7L, 10L), parents);
        }
    }

    private static void assertKeyParents(EntityManager handler) {
        List<JoinFetchKeyParent> parents = handler.createQuery("SELECT p FROM JoinFetchKeyParent p ORDER BY p.a, p.b", JoinFetchKeyParent.class)
                .setFirstResult(1).setMaxResults(2).getResultList();
        assertEquals(List.of(3L, 4L), parents.stream().map(JoinFetchKeyParent::getB).toList());
        for (JoinFetchKeyParent parent : parents) {
            assertEquals(Set.of("x" + parent.getB(), "y" + parent.getB()), parent.getTags());
            assertEquals(List.of("m" + parent.getB(), "n" + parent.getB()),
                    parent.getNotes().stream().map(JoinFetchKeyParent.Note::getText).sorted().toList());
        }
    }

    @Test
    public void testHierarchy() {
        assumeHierarchicalQuery();
        // The inner join also drops 2, which is below the dropped 8.
        for (int[] page : new int[][] { { 0, 0 }, { 0, 3 }, { 1, 2 }, { 2, 0 } }) {
            emf.getCache().evictAll();
            ReadAllQuery query = hierarchy();
            query.setFirstResult(page[0]);
            query.setMaxRows(page[1] == 0 ? 0 : page[0] + page[1]);
            try (EntityManager em = emf.createEntityManager()) {
                assertParents(List.of(10L, 7L, 1L, 5L).subList(page[0], page[1] == 0 ? 4 : page[0] + page[1]), execute(em, query));
            }
        }
    }

    @Test
    public void testHierarchyCursor() {
        assumeHierarchicalQuery();
        ReadAllQuery stream = hierarchy();
        stream.useCursoredStream(1, 1);
        ReadAllQuery scroll = hierarchy();
        scroll.useScrollableCursor();
        for (ReadAllQuery query : List.of(stream, scroll)) {
            emf.getCache().evictAll();
            try (EntityManager em = emf.createEntityManager()) {
                Cursor cursor = (Cursor)em.unwrap(JpaEntityManager.class).getActiveSession().executeQuery(query);
                List<JoinFetchParent> parents = new ArrayList<>();
                while (cursor.hasMoreElements()) {
                    parents.add((JoinFetchParent)cursor.nextElement());
                }
                cursor.close();
                assertParents(List.of(10L, 7L, 1L, 5L), parents);
            }
        }
    }

    private static ReadAllQuery hierarchy() {
        ReadAllQuery query = new ReadAllQuery(JoinFetchParent.class);
        ExpressionBuilder parent = query.getExpressionBuilder();
        query.setHierarchicalQueryClause(parent.get("id").equal(10).or(parent.get("id").equal(-1)), parent.get("parent"),
                List.of(parent.get("name")), ReadAllQuery.Direction.PARENT_TO_CHILD);
        return query;
    }

    private void assumeHierarchicalQuery() {
        Assume.assumeTrue("CONNECT BY is supported by Oracle only",
                emf.unwrap(JpaEntityManagerFactory.class).getServerSession().getPlatform().isOracle());
    }

    @SuppressWarnings("unchecked")
    private static List<JoinFetchParent> execute(EntityManager em, ReadAllQuery query) {
        return (List<JoinFetchParent>)em.unwrap(JpaEntityManager.class).getActiveSession().executeQuery(query);
    }

    private static void assertParents(List<Long> expected, List<JoinFetchParent> parents) {
        assertEquals(expected, assertComplete(parents));
    }

    private static List<Long> assertComplete(List<JoinFetchParent> parents) {
        for (JoinFetchParent parent : parents) {
            long id = parent.getId();
            assertEquals(List.of(id * 10 + 1, id * 10), parent.getChildren().stream().map(JoinFetchChild::getId).toList());
            assertEquals(Set.of("x" + id, "y" + id, "z" + id), parent.getTags());
        }
        return parents.stream().map(JoinFetchParent::getId).toList();
    }
}
