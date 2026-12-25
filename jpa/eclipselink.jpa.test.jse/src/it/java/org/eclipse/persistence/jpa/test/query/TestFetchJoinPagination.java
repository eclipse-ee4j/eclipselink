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
//     12/14/2026: Doug Clarke
//       - #3162, #3147: Read a to-many fetch join apart from a hierarchical or paginated query (developed with AI assistance)
package org.eclipse.persistence.jpa.test.query;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.TypedQuery;

import org.eclipse.persistence.config.QueryHints;
import org.eclipse.persistence.expressions.Expression;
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
import org.eclipse.persistence.queries.CursoredStream;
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

    /** A fetch join returns loaded collections, also when they are read apart from the page. */
    @Test
    public void testHierarchyCollectionsAreLoaded() {
        assumeHierarchicalQuery();
        List<HierarchyNode> nodes;
        try (EntityManager em = emf.createEntityManager()) {
            nodes = em.createQuery("SELECT n FROM HierarchyNode n JOIN FETCH n.items START WITH n.id = 10 "
                    + "CONNECT BY n.children ORDER SIBLINGS BY n.name", HierarchyNode.class).setMaxResults(3).getResultList();
            for (HierarchyNode node : nodes) {
                assertTrue(emf.getPersistenceUnitUtil().isLoaded(node, "items"));
            }
        }
        assertNodes(List.of(10L, 7L, 1L), nodes);
    }

    /** Without pagination one statement returns the hierarchy in its order, as a distinct would lose it. */
    @Test
    public void testHierarchyOrderSiblingsBy() {
        assumeHierarchicalQuery();
        assertEquals(List.of(10L, 7L, 1L, 5L), readPage(0, 0, query -> setHierarchy(query, true)));
    }

    @Test
    public void testHierarchyPages() {
        assumeHierarchicalQuery();
        List<Long> ids = new ArrayList<>();
        for (int first = 0; first < 4; first++) {
            ids.addAll(readPage(1, first, query -> setHierarchy(query, true)));
        }
        assertEquals(List.of(10L, 7L, 1L, 5L), ids);
    }

    /** A cursor without pagination returns each node once, in the order of the hierarchy. */
    @Test
    public void testHierarchyCursorOrder() {
        assumeHierarchicalQuery();
        for (boolean isStream : new boolean[] { true, false }) {
            emf.getCache().evictAll();
            ReadAllQuery query = new ReadAllQuery(HierarchyNode.class);
            query.addJoinedAttribute(query.getExpressionBuilder().anyOfAllowingNone("items"));
            setHierarchy(query, true);
            if (isStream) {
                query.useCursoredStream(1, 1);
            } else {
                query.useScrollableCursor();
            }
            try (EntityManager em = emf.createEntityManager()) {
                Cursor cursor = (Cursor)em.unwrap(JpaEntityManager.class).getActiveSession().executeQuery(query);
                List<HierarchyNode> nodes = new ArrayList<>();
                while (cursor.hasMoreElements()) {
                    nodes.add((HierarchyNode)cursor.nextElement());
                }
                cursor.close();
                assertNodes(List.of(10L, 7L, 1L, 5L), nodes);
            }
        }
    }

    @Test
    public void testHierarchyInnerJoinAndMapResult() {
        assumeHierarchicalQuery();
        ReadAllQuery query = new ReadAllQuery(HierarchyNode.class);
        query.addJoinedAttribute(query.getExpressionBuilder().anyOf("items"));
        setHierarchy(query, true);
        query.useMapClass(LinkedHashMap.class, "getId");
        query.setMaxRows(3);
        try (EntityManager em = emf.createEntityManager()) {
            Map<?, ?> nodes = (Map<?, ?>)em.unwrap(JpaEntityManager.class).getActiveSession().executeQuery(query);
            assertEquals(List.of(10L, 7L, 1L), new ArrayList<>(nodes.keySet()));
            assertNodes(List.of(10L, 7L, 1L), nodes.values().stream().map(HierarchyNode.class::cast).toList());
        }
    }

    /** A collection joined below another one is read with it. */
    @Test
    public void testHierarchyFetchJoinBelowCollection() {
        assumeHierarchicalQuery();
        ReadAllQuery query = new ReadAllQuery(HierarchyNode.class);
        query.addJoinedAttribute(query.getExpressionBuilder().anyOfAllowingNone("children"));
        query.addJoinedAttribute(query.getExpressionBuilder().anyOfAllowingNone("children").anyOfAllowingNone("items"));
        setHierarchy(query, true);
        query.setMaxRows(2);
        try (EntityManager em = emf.createEntityManager()) {
            List<HierarchyNode> nodes = execute(em, query);
            assertNodes(List.of(10L, 7L), nodes);
            assertEquals(List.of(5L, 7L), assertComplete(nodes.get(0).getChildren()).stream().sorted().toList());
            assertEquals(List.of(1L), assertComplete(nodes.get(1).getChildren()));
        }
    }

    /** Two inner joins below one join of the children need the same child to have both, not one child for each. */
    @Test
    public void testHierarchyInnerJoinsBelowSameCollection() {
        assumeHierarchicalQuery();
        // 7 has a child but no items, and 5 has items but no child.
        deleteItems(7);
        for (boolean isShared : new boolean[] { true, false }) {
            // Equal joins are the same join if the builder has no class yet.
            for (boolean hasClass : new boolean[] { true, false }) {
                List<Long> unpaged = readNodesWithChildAndItems(isShared, hasClass, 0);
                assertEquals(isShared || !hasClass ? List.of() : List.of(10L), unpaged);
                assertEquals(unpaged, readNodesWithChildAndItems(isShared, hasClass, 100));
            }
        }
    }

    private List<Long> readNodesWithChildAndItems(boolean isShared, boolean hasClass, int max) {
        emf.getCache().evictAll();
        ExpressionBuilder node = hasClass ? new ExpressionBuilder(HierarchyNode.class) : new ExpressionBuilder();
        ReadAllQuery query = new ReadAllQuery(HierarchyNode.class, node);
        Expression child = node.anyOf("children");
        query.addJoinedAttribute(child);
        query.addJoinedAttribute(child.anyOf("items"));
        Expression otherChild = isShared ? child : node.anyOf("children");
        query.addJoinedAttribute(otherChild);
        query.addJoinedAttribute(otherChild.anyOf("children"));
        setHierarchy(query, true);
        query.setMaxRows(max);
        try (EntityManager em = emf.createEntityManager()) {
            return execute(em, query).stream().map(HierarchyNode::getId).distinct().toList();
        }
    }

    /** The joins below a shared join select the same nodes with and without pagination, whichever of them are outer joins. */
    @Test
    public void testHierarchyJoinTypesBelowSameCollection() {
        assumeHierarchicalQuery();
        for (long nodeWithoutItems : new long[] { 0, 5, 7, 1 }) {
            persistNodes();
            deleteItems(nodeWithoutItems);
            for (int joinTypes = 0; joinTypes < 8; joinTypes++) {
                List<Long> unpaged = readNodesWithChildJoins(joinTypes, 0);
                assertEquals("join types " + joinTypes + ", no items of " + nodeWithoutItems, unpaged, readNodesWithChildJoins(joinTypes, 10000));
            }
        }
    }

    private List<Long> readNodesWithChildJoins(int joinTypes, int max) {
        emf.getCache().evictAll();
        ReadAllQuery query = new ReadAllQuery(HierarchyNode.class);
        ExpressionBuilder node = query.getExpressionBuilder();
        Expression child = (joinTypes & 1) == 0 ? node.anyOf("children") : node.anyOfAllowingNone("children");
        query.addJoinedAttribute(child);
        query.addJoinedAttribute((joinTypes & 2) == 0 ? child.anyOf("items") : child.anyOfAllowingNone("items"));
        query.addJoinedAttribute((joinTypes & 4) == 0 ? child.anyOf("children") : child.anyOfAllowingNone("children"));
        setHierarchy(query, true);
        query.setMaxRows(max);
        try (EntityManager em = emf.createEntityManager()) {
            return execute(em, query).stream().map(HierarchyNode::getId).distinct().toList();
        }
    }

    private void deleteItems(long nodeId) {
        try (EntityManager em = emf.createEntityManager()) {
            em.getTransaction().begin();
            em.createQuery("DELETE FROM HierarchyItem i WHERE i.node.id = :id").setParameter("id", nodeId).executeUpdate();
            em.getTransaction().commit();
        }
    }

    /** A stream which releases the nodes it returned does not keep their rows either. */
    @Test
    public void testHierarchyCursorReleasesRows() {
        assumeHierarchicalQuery();
        ReadAllQuery query = new ReadAllQuery(HierarchyNode.class);
        query.addJoinedAttribute(query.getExpressionBuilder().anyOfAllowingNone("items"));
        setHierarchy(query, true);
        query.useCursoredStream(1, 1);
        try (EntityManager em = emf.createEntityManager()) {
            CursoredStream stream = (CursoredStream)em.unwrap(JpaEntityManager.class).getActiveSession().executeQuery(query);
            List<HierarchyNode> nodes = new ArrayList<>();
            while (stream.hasMoreElements()) {
                nodes.add((HierarchyNode)stream.nextElement());
                stream.releasePrevious();
                int rows = ((ReadAllQuery)stream.getQuery()).getBatchFetchPolicy().getDataResults().values().stream().mapToInt(List::size).sum();
                assertEquals("after " + nodes.size() + " nodes", 0, rows);
            }
            stream.close();
            assertNodes(List.of(10L, 7L, 1L, 5L), nodes);
        }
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

    /** An ordering by a function of an attribute and the primary key keeps the rows of one node together too. */
    @Test
    public void testHierarchyOrderByUpperNameAndPrimaryKey() {
        assumeHierarchicalQuery();
        assertFirstItemsFetched("UPPER(n.name), n.id", 7);
    }

    /** A cursor query that is executed again with another page reads each node once, with its whole collection. */
    @Test
    public void testReusedHierarchyCursor() {
        assumeHierarchicalQuery();
        var session = emf.unwrap(JpaEntityManagerFactory.class).getServerSession();
        ReadAllQuery query = new ReadAllQuery(HierarchyNode.class);
        query.addJoinedAttribute(query.getExpressionBuilder().anyOfAllowingNone("items"));
        setHierarchy(query, false);
        query.dontUseDistinct();
        query.useCursoredStream(1, 1);
        Cursor first = (Cursor) session.executeQuery(query);
        try {
            first.next();
        } finally {
            first.close();
        }
        emf.getCache().evictAll();
        query.setMaxRows(100);
        Cursor cursor = (Cursor) session.executeQuery(query);
        List<HierarchyNode> nodes = new ArrayList<>();
        try {
            while (cursor.hasNext()) {
                nodes.add((HierarchyNode) cursor.next());
            }
        } finally {
            cursor.close();
        }
        assertEquals(4, nodes.size());
        assertEquals(List.of(1L, 5L, 7L, 10L), assertComplete(nodes).stream().sorted().toList());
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

    private static TypedQuery<HierarchyNode> createHierarchyQuery(EntityManager em, String orderBy, int maxResults) {
        return em.createQuery("SELECT n FROM HierarchyNode n JOIN FETCH n.items "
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
