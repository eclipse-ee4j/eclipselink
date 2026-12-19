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
//     12/12/2026: Doug Clarke
//       - #3161: Keep hierarchy order and valid SQL when paging a to-many fetch join (developed with AI assistance)
package org.eclipse.persistence.jpa.test.query;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import jakarta.persistence.EntityAgent;
import jakarta.persistence.EntityHandler;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.TypedQuery;

import org.eclipse.persistence.config.QueryHints;
import org.eclipse.persistence.expressions.ExpressionBuilder;
import org.eclipse.persistence.jpa.JpaEntityManager;
import org.eclipse.persistence.jpa.JpaEntityManagerFactory;
import org.eclipse.persistence.jpa.JpaQuery;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.jpa.test.query.model.HierarchyItem;
import org.eclipse.persistence.jpa.test.query.model.HierarchyNode;
import org.eclipse.persistence.queries.Cursor;
import org.eclipse.persistence.queries.ReadAllQuery;
import org.eclipse.persistence.queries.ReportQuery;
import org.junit.Assume;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

/**
 * Pagination of a query with a to-many fetch join returns complete collections. A hierarchical query also keeps the order
 * of its hierarchy, and a set operation query remains valid.
 */
@RunWith(EmfRunner.class)
public class TestFetchJoinPagination {

    @Emf(createTables = DDLGen.DROP_CREATE, classes = { HierarchyNode.class, HierarchyItem.class })
    private EntityManagerFactory emf;

    /** The hierarchy in the order of the sibling names is 10, 7, 1, 5, which is not the order of the primary keys. */
    @Before
    public void persistNodes() {
        try (EntityManager em = emf.createEntityManager()) {
            em.getTransaction().begin();
            em.createQuery("DELETE FROM HierarchyItem").executeUpdate();
            em.createQuery("UPDATE HierarchyNode n SET n.parent = NULL, n.top = NULL").executeUpdate();
            em.createQuery("DELETE FROM HierarchyNode").executeUpdate();
            HierarchyNode root = new HierarchyNode(10, "root", null);
            HierarchyNode first = new HierarchyNode(7, "a", root);
            em.persist(root);
            em.persist(first);
            em.persist(new HierarchyNode(5, "b", root));
            em.persist(new HierarchyNode(1, "leaf", first));
            em.getTransaction().commit();
        }
        emf.getCache().evictAll();
    }

    @Test
    public void testMaxResults() {
        assertEquals(List.of(1L, 5L), readPage(3, 0, query -> { }));
    }

    @Test
    public void testFirstResult() {
        assertEquals(List.of(5L, 7L, 10L), readPage(0, 2, query -> { }));
    }

    @Test
    public void testHierarchyMaxResults() {
        assumeHierarchicalQuery();
        assertEquals(Long.valueOf(10), readPage(3, 0, query -> setHierarchy(query, false)).get(0));
    }

    @Test
    public void testHierarchyOrderSiblingsByMaxResults() {
        assumeHierarchicalQuery();
        assertEquals(List.of(10L), readPage(1, 0, query -> setHierarchy(query, true)));
        assertEquals(List.of(10L, 7L, 1L), readPage(3, 0, query -> setHierarchy(query, true)));
        assertEquals(List.of(10L, 7L, 1L, 5L), readPage(100, 0, query -> setHierarchy(query, true)));
    }

    @Test
    public void testHierarchyOrderSiblingsByFirstResult() {
        assumeHierarchicalQuery();
        assertEquals(Long.valueOf(7), readPage(0, 1, query -> setHierarchy(query, true)).get(0));
        assertEquals(List.of(7L, 1L), readPage(2, 1, query -> setHierarchy(query, true)));
    }

    @Test
    public void testHierarchyJpql() {
        assumeHierarchicalQuery();
        try (EntityManager em = emf.createEntityManager()) {
            assertNodes(List.of(10L, 7L, 1L), em.createQuery("SELECT n FROM HierarchyNode n JOIN FETCH n.items "
                    + "START WITH n.id = 10 CONNECT BY n.children ORDER SIBLINGS BY n.name", HierarchyNode.class)
                    .setMaxResults(3).getResultList());
        }
    }

    /** The collection of a fetch joined reference is read when pagination may have split its rows. */
    @Test
    public void testHierarchyNestedFetchJoin() {
        assumeHierarchicalQuery();
        assertEquals(List.of(10L, 7L, 1L), readNestedPage(query -> setHierarchy(query, true)));
    }

    @Test
    public void testNestedFetchJoin() {
        assertEquals(List.of(1L, 5L), readNestedPage(query -> { }));
    }

    @Test
    public void testUnion() {
        // SQLServerPlatform prints OFFSET in the first operand of any paginated set operation query, with or without a
        // fetch join, which SQL Server rejects.
        Assume.assumeFalse(emf.unwrap(JpaEntityManagerFactory.class).getServerSession().getPlatform().isSQLServer());
        for (int[] page : new int[][] { { 3, 0 }, { 0, 1 }, { 3, 1 }, { 100, 0 } }) {
            List<Long> ids = readPage(page[0], page[1], query -> {
                ExpressionBuilder node = new ExpressionBuilder(HierarchyNode.class);
                ReportQuery operand = new ReportQuery(HierarchyNode.class, node);
                operand.addItem("node", node);
                operand.addItem("item", node.anyOfAllowingNone("items"));
                query.union(operand);
            });
            assertFalse(ids.isEmpty());
        }
    }

    /** A cursor with room for all the rows returns each node once, with its complete collection. */
    @Test
    public void testHierarchyCursor() {
        assumeHierarchicalQuery();
        for (boolean orderSiblings : new boolean[] { false, true }) {
            assertEquals(List.of(1L, 5L, 7L, 10L), readCursor(orderSiblings, query -> query.useCursoredStream(1, 1)));
            assertEquals(List.of(1L, 5L, 7L, 10L), readCursor(orderSiblings, query -> query.useScrollableCursor(1)));
        }
    }

    /** An explicit ordering by the primary key keeps the rows of one node together, so the page has its collection. */
    @Test
    public void testHierarchyOrderByPrimaryKey() {
        assumeHierarchicalQuery();
        assertFirstItemsFetched("n.id", 1);
        assertFirstItemsFetched("n.id DESC", 10);
        assertFirstItemsFetched("n.id DESC NULLS LAST", 10);
        assertFirstItemsFetched("n.name, n.id", 7);
    }

    /** An ordering by an attribute which nodes share does not keep the rows of one node together. */
    @Test
    public void testHierarchyOrderBySharedAttribute() {
        assumeHierarchicalQuery();
        try (EntityManager em = emf.createEntityManager()) {
            em.getTransaction().begin();
            em.createQuery("UPDATE HierarchyNode n SET n.name = 'same'").executeUpdate();
            em.getTransaction().commit();
        }
        for (int maxResults : new int[] { 3, 4, 5, 100 }) {
            emf.getCache().evictAll();
            try (EntityManager em = emf.createEntityManager()) {
                assertFalse(assertComplete(createHierarchyQuery(em, "n.name", maxResults).getResultList()).isEmpty());
            }
        }
    }

    private void assertFirstItemsFetched(String orderBy, long firstId) {
        // The hierarchy repeats the rows of node 1, which take up to 8 rows. A smaller page could end within them.
        for (int maxResults : new int[] { 10, 100 }) {
            emf.getCache().evictAll();
            try (EntityAgent agent = emf.createEntityAgent()) {
                // An entity agent does not read a collection on access.
                assertNodes(List.of(firstId), createHierarchyQuery(agent, orderBy, maxResults).getResultList().subList(0, 1));
            }
            for (boolean readOnly : new boolean[] { false, true }) {
                emf.getCache().evictAll();
                try (EntityManager em = emf.createEntityManager()) {
                    List<HierarchyNode> nodes = createHierarchyQuery(em, orderBy, maxResults)
                            .setHint(QueryHints.READ_ONLY, readOnly).getResultList();
                    assertTrue(orderBy + ", " + maxResults, emf.getPersistenceUnitUtil().isLoaded(nodes.get(0), "items"));
                    assertEquals(firstId, nodes.get(0).getId());
                    assertComplete(nodes);
                }
            }
        }
    }

    private static TypedQuery<HierarchyNode> createHierarchyQuery(EntityHandler handler, String orderBy, int maxResults) {
        return handler.createQuery("SELECT n FROM HierarchyNode n JOIN FETCH n.items "
                + "START WITH n.id = 10 CONNECT BY n.children ORDER BY " + orderBy, HierarchyNode.class)
                .setMaxResults(maxResults);
    }

    /** Returns the sorted ids of the nodes, because the order of the hierarchy is not what is tested. */
    private List<Long> readCursor(boolean orderSiblings, Consumer<ReadAllQuery> cursorType) {
        emf.getCache().evictAll();
        ReadAllQuery query = new ReadAllQuery(HierarchyNode.class);
        query.addJoinedAttribute(query.getExpressionBuilder().anyOfAllowingNone("items"));
        setHierarchy(query, orderSiblings);
        query.setMaxRows(100);
        cursorType.accept(query);
        List<HierarchyNode> nodes = new ArrayList<>();
        try (EntityManager em = emf.createEntityManager()) {
            Cursor cursor = (Cursor) em.unwrap(JpaEntityManager.class).createQuery(query).unwrap(JpaQuery.class).getResultCursor();
            try {
                while (cursor.hasNext()) {
                    nodes.add((HierarchyNode) cursor.next());
                }
            } finally {
                cursor.close();
            }
            return assertComplete(nodes).stream().sorted().toList();
        }
    }

    private List<Long> readPage(int maxResults, int firstResult, Consumer<ReadAllQuery> configuration) {
        emf.getCache().evictAll();
        ReadAllQuery query = new ReadAllQuery(HierarchyNode.class);
        query.addJoinedAttribute(query.getExpressionBuilder().anyOfAllowingNone("items"));
        configuration.accept(query);
        query.setMaxRows(maxResults == 0 ? 0 : firstResult + maxResults);
        query.setFirstResult(firstResult);
        try (EntityManager em = emf.createEntityManager()) {
            return assertComplete(execute(em, query));
        }
    }

    private List<Long> readNestedPage(Consumer<ReadAllQuery> configuration) {
        emf.getCache().evictAll();
        ReadAllQuery query = new ReadAllQuery(HierarchyNode.class);
        query.addJoinedAttribute(query.getExpressionBuilder().getAllowingNull("top"));
        query.addJoinedAttribute(query.getExpressionBuilder().getAllowingNull("top").anyOfAllowingNone("items"));
        configuration.accept(query);
        query.setMaxRows(3);
        try (EntityManager em = emf.createEntityManager()) {
            List<HierarchyNode> nodes = execute(em, query);
            assertComplete(nodes.stream().map(HierarchyNode::getTop).filter(top -> top != null).toList());
            return assertComplete(nodes);
        }
    }

    private static void setHierarchy(ReadAllQuery query, boolean orderSiblings) {
        ExpressionBuilder node = query.getExpressionBuilder();
        query.setHierarchicalQueryClause(node.get("id").equal(10), node.get("parent"),
                orderSiblings ? List.of(node.get("name")) : null, ReadAllQuery.Direction.PARENT_TO_CHILD);
    }

    @SuppressWarnings("unchecked")
    private static List<HierarchyNode> execute(EntityManager em, ReadAllQuery query) {
        return em.unwrap(JpaEntityManager.class).createQuery(query).getResultList();
    }

    private static void assertNodes(List<Long> expected, List<HierarchyNode> nodes) {
        assertEquals(expected, assertComplete(nodes));
    }

    private static List<Long> assertComplete(List<HierarchyNode> nodes) {
        for (HierarchyNode node : nodes) {
            assertEquals(List.of(node.getId() * 10, node.getId() * 10 + 1),
                    node.getItems().stream().map(HierarchyItem::getId).sorted().toList());
        }
        return nodes.stream().map(HierarchyNode::getId).toList();
    }

    private void assumeHierarchicalQuery() {
        Assume.assumeTrue("CONNECT BY is supported by Oracle only",
                emf.unwrap(JpaEntityManagerFactory.class).getServerSession().getPlatform().isOracle());
    }
}
