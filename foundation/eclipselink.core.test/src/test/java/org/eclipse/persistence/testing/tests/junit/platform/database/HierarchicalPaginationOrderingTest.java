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
//     12/23/2026: Doug Clarke
//       - #3162, #3147: Read a to-many fetch join apart from a hierarchical or paginated query (developed with AI assistance)
package org.eclipse.persistence.testing.tests.junit.platform.database;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;

import org.eclipse.persistence.descriptors.RelationalDescriptor;
import org.eclipse.persistence.expressions.Expression;
import org.eclipse.persistence.expressions.ExpressionBuilder;
import org.eclipse.persistence.internal.helper.DatabaseField;
import org.eclipse.persistence.internal.sessions.DatabaseSessionImpl;
import org.eclipse.persistence.mappings.AggregateObjectMapping;
import org.eclipse.persistence.mappings.OneToManyMapping;
import org.eclipse.persistence.mappings.OneToOneMapping;
import org.eclipse.persistence.platform.database.OraclePlatform;
import org.eclipse.persistence.queries.ReadAllQuery;
import org.eclipse.persistence.queries.ReportQuery;
import org.eclipse.persistence.sessions.DatabaseLogin;
import org.eclipse.persistence.sessions.DatabaseRecord;
import org.junit.Assert;
import org.junit.Before;
import org.junit.Test;

/**
 * Pagination of a query with a to-many fetch join orders it by primary key, but not a hierarchical query, because an
 * order by of a hierarchical query replaces the order of the hierarchy, and not a set operation query, because the order
 * by of the first operand precedes the set operator, which a database rejects.
 */
public class HierarchicalPaginationOrderingTest {

    private static final String ORDER_BY = "ORDER BY ";
    private static final String ORDER_SIBLINGS_BY = "ORDER SIBLINGS BY ";

    private DatabaseSessionImpl session;

    @Before
    public void createSession() {
        createSession(false);
    }

    private void createSession(boolean mappedFetch) {
        session = new DatabaseSessionImpl(new DatabaseLogin(new OraclePlatform()));
        RelationalDescriptor node = new RelationalDescriptor();
        node.setJavaClass(Node.class);
        node.addTableName("HIERARCHY_NODE");
        node.addPrimaryKeyFieldName("HIERARCHY_NODE.ID");
        node.addDirectMapping("id", "HIERARCHY_NODE.ID");
        node.addDirectMapping("name", "HIERARCHY_NODE.NAME");
        OneToOneMapping parent = new OneToOneMapping();
        parent.setAttributeName("parent");
        parent.setReferenceClass(Node.class);
        parent.addForeignKeyFieldName("HIERARCHY_NODE.PARENT_ID", "HIERARCHY_NODE.ID");
        parent.dontUseIndirection();
        node.addMapping(parent);
        OneToManyMapping items = new OneToManyMapping();
        items.setAttributeName("items");
        items.setReferenceClass(Item.class);
        items.addTargetForeignKeyFieldName("HIERARCHY_ITEM.NODE_ID", "HIERARCHY_NODE.ID");
        items.dontUseIndirection();
        if (mappedFetch) {
            items.useOuterJoinFetch();
        }
        node.addMapping(items);
        OneToManyMapping others = new OneToManyMapping();
        others.setAttributeName("others");
        others.setReferenceClass(Item.class);
        others.addTargetForeignKeyFieldName("HIERARCHY_ITEM.OTHER_NODE_ID", "HIERARCHY_NODE.ID");
        others.dontUseIndirection();
        node.addMapping(others);
        OneToManyMapping children = new OneToManyMapping();
        children.setAttributeName("children");
        children.setReferenceClass(Node.class);
        children.addTargetForeignKeyFieldName("HIERARCHY_NODE.PARENT_ID", "HIERARCHY_NODE.ID");
        children.dontUseIndirection();
        node.addMapping(children);
        session.addDescriptor(node);
        RelationalDescriptor item = new RelationalDescriptor();
        item.setJavaClass(Item.class);
        item.addTableName("HIERARCHY_ITEM");
        item.addPrimaryKeyFieldName("HIERARCHY_ITEM.ID");
        item.addDirectMapping("id", "HIERARCHY_ITEM.ID");
        item.addDirectMapping("title", "HIERARCHY_ITEM.TITLE");
        session.addDescriptor(item);
        session.initializeDescriptors();
    }

    @Test
    public void testPaginationDoesNotOrderHierarchy() {
        for (Consumer<ReadAllQuery> pagination : paginations()) {
            for (boolean siblings : List.of(false, true)) {
                String sql = buildSql(pagination.andThen(query ->
                        setHierarchy(query, siblings ? List.of(query.getExpressionBuilder().get("name")) : null)));
                Assert.assertEquals(sql, siblings, sql.contains(ORDER_SIBLINGS_BY));
                Assert.assertFalse(sql, sql.contains(ORDER_BY));
                Assert.assertFalse("A distinct loses the order of the hierarchy: " + sql, sql.contains("DISTINCT"));
            }
        }
    }

    @Test
    public void testPaginationKeepsExplicitDistinctAndOrderingOfHierarchicalQuery() {
        for (Consumer<ReadAllQuery> pagination : paginations()) {
            String distinct = buildSql(pagination.andThen(query -> {
                setHierarchy(query, null);
                query.useDistinct();
            }));
            Assert.assertTrue(distinct, distinct.contains("DISTINCT"));
            String ordered = buildSql(pagination.andThen(query -> {
                setHierarchy(query, null);
                query.addOrdering(query.getExpressionBuilder().get("id").descending());
            }));
            Assert.assertFalse("The join is left out, so it needs no distinct: " + ordered, ordered.contains("DISTINCT"));
            Assert.assertTrue(ordered, ordered.contains("ID DESC"));
        }
    }

    /** A join which the query also uses in its condition stays in the statement. */
    @Test
    public void testPaginatedCursorKeepsDistinctOfHierarchicalQuery() {
        for (Consumer<ReadAllQuery> pagination : paginations()) {
            for (Consumer<ReadAllQuery> cursor : List.<Consumer<ReadAllQuery>>of(
                    ReadAllQuery::useCursoredStream, ReadAllQuery::useScrollableCursor)) {
                ReadAllQuery query = new ReadAllQuery(Node.class);
                addJoinUsedByCondition(query);
                setHierarchy(query, null);
                pagination.andThen(cursor).accept(query);
                String sql = prepare(query);
                Assert.assertTrue(sql, sql.contains("HIERARCHY_ITEM"));
                Assert.assertTrue(sql, sql.contains("DISTINCT"));
                Assert.assertFalse(sql, sql.contains(ORDER_BY));
            }
        }
    }

    /** The joined rows of a join which stays in the statement are used only if the ordering keeps those of one object together. */
    @Test
    public void testPaginatedHierarchyUsesJoinedRowsOrderedByPrimaryKey() {
        assertJoinedRowsUsed(true, node -> List.of(node.get("id")));
        assertJoinedRowsUsed(true, node -> List.of(node.get("id").descending().nullsLast()));
        assertJoinedRowsUsed(true, node -> List.of(node.getField("HIERARCHY_NODE.ID")));
        assertJoinedRowsUsed(true, node -> List.of(node));
        assertJoinedRowsUsed(true, node -> List.of(node.get("name"), node.get("id")));
        assertJoinedRowsUsed(true, node -> List.of(node.get("parent").get("name"), node.get("id")));
        assertJoinedRowsUsed(true, node -> List.of(node.get("id"), node.anyOfAllowingNone("items").get("id")));

        assertJoinedRowsUsed(false, node -> List.of());
        assertJoinedRowsUsed(false, node -> List.of(node.get("name")));
        assertJoinedRowsUsed(false, node -> List.of(node.get("parent").get("id")));
        assertJoinedRowsUsed(false, node -> List.of(node.anyOfAllowingNone("items").get("id"), node.get("id")));
        assertJoinedRowsUsed(false, node -> List.of(node.get("name").toUpperCase()));
    }

    @Test
    public void testPaginatedHierarchyUsesJoinedRowsOrderedByEmbeddedPrimaryKey() {
        createEmbeddedKeySession();
        assertJoinedRowsUsed(true, node -> List.of(node.get("key")));
        assertJoinedRowsUsed(true, node -> List.of(node.get("key").get("second").descending(), node.get("key").get("first")));
        assertJoinedRowsUsed(false, node -> List.of(node.get("key").get("first")));
        assertJoinedRowsUsed(false, node -> List.of(node.get("key").get("first"),
                node.anyOfAllowingNone("items").get("id"), node.get("key").get("second")));
        assertJoinedRowsUsed(false, node -> List.of(node.get("parent").get("key")));
    }

    private void createEmbeddedKeySession() {
        session = new DatabaseSessionImpl(new DatabaseLogin(new OraclePlatform()));
        RelationalDescriptor key = new RelationalDescriptor();
        key.setJavaClass(Key.class);
        key.descriptorIsAggregate();
        key.addDirectMapping("first", "HIERARCHY_NODE.ID");
        key.addDirectMapping("second", "HIERARCHY_NODE.ID2");
        session.addDescriptor(key);
        RelationalDescriptor node = new RelationalDescriptor();
        node.setJavaClass(Node.class);
        node.addTableName("HIERARCHY_NODE");
        node.addPrimaryKeyFieldName("HIERARCHY_NODE.ID");
        node.addPrimaryKeyFieldName("HIERARCHY_NODE.ID2");
        AggregateObjectMapping embedded = new AggregateObjectMapping();
        embedded.setAttributeName("key");
        embedded.setReferenceClass(Key.class);
        node.addMapping(embedded);
        OneToOneMapping parent = new OneToOneMapping();
        parent.setAttributeName("parent");
        parent.setReferenceClass(Node.class);
        parent.addForeignKeyFieldName("HIERARCHY_NODE.PARENT_ID", "HIERARCHY_NODE.ID");
        parent.addForeignKeyFieldName("HIERARCHY_NODE.PARENT_ID2", "HIERARCHY_NODE.ID2");
        parent.dontUseIndirection();
        node.addMapping(parent);
        OneToManyMapping items = new OneToManyMapping();
        items.setAttributeName("items");
        items.setReferenceClass(Item.class);
        items.addTargetForeignKeyFieldName("HIERARCHY_ITEM.NODE_ID", "HIERARCHY_NODE.ID");
        items.addTargetForeignKeyFieldName("HIERARCHY_ITEM.NODE_ID2", "HIERARCHY_NODE.ID2");
        items.dontUseIndirection();
        node.addMapping(items);
        session.addDescriptor(node);
        RelationalDescriptor item = new RelationalDescriptor();
        item.setJavaClass(Item.class);
        item.addTableName("HIERARCHY_ITEM");
        item.addPrimaryKeyFieldName("HIERARCHY_ITEM.ID");
        item.addDirectMapping("id", "HIERARCHY_ITEM.ID");
        session.addDescriptor(item);
        session.initializeDescriptors();
    }

    private static void addJoinUsedByCondition(ReadAllQuery query) {
        Expression items = query.getExpressionBuilder().anyOfAllowingNone("items");
        query.addJoinedAttribute(items);
        query.setSelectionCriteria(items.get("id").notNull());
    }

    private void assertJoinedRowsUsed(boolean expected, Function<ExpressionBuilder, List<Expression>> orderings) {
        ReadAllQuery query = new ReadAllQuery(Node.class);
        setHierarchy(query, null);
        orderings.apply(query.getExpressionBuilder()).forEach(query::addOrdering);
        addJoinUsedByCondition(query);
        query.setMaxRows(100);
        query.prepareCall(session, new DatabaseRecord());
        List<DatabaseRecord> rows = new ArrayList<>();
        for (long id : new long[] { 1, 1, 2, 2, 3, 3 }) {
            DatabaseRecord row = new DatabaseRecord();
            row.put(new DatabaseField("HIERARCHY_NODE.ID"), id);
            row.put(new DatabaseField("HIERARCHY_NODE.ID2"), id);
            rows.add(row);
        }
        query.getJoinedAttributeManager().setDataResults(rows, session);
        // The page may have split the rows of the last object, which are never used.
        Assert.assertEquals(query.getSQLString(), expected ? 2 : 0,
                query.getJoinedAttributeManager().getDataResultsByPrimaryKey().size());
    }

    @Test
    public void testPaginationDoesNotOrderFirstOperandOfSetOperation() {
        for (Consumer<ReadAllQuery> pagination : paginations()) {
            String sql = buildSql(pagination.andThen(query -> query.union(buildOperand())));
            Assert.assertTrue(sql, sql.contains("UNION"));
            Assert.assertFalse(sql, sql.contains(ORDER_BY));
        }
    }

    @Test
    public void testPaginationOrdersOtherQueryByPrimaryKey() {
        Assert.assertFalse(buildSql(query -> {}).contains(ORDER_BY));
        for (Consumer<ReadAllQuery> pagination : paginations()) {
            String sql = buildSql(pagination);
            Assert.assertTrue(sql, sql.contains("DISTINCT"));
            Assert.assertTrue(sql, sql.matches(".*ORDER BY t\\d\\.ID\\) a .*"));
        }
    }

    @Test
    public void testPaginationLeavesJoinOutOfHierarchy() {
        for (Consumer<ReadAllQuery> pagination : paginations()) {
            String sql = buildSql(pagination.andThen(query -> setHierarchy(query, null)));
            Assert.assertFalse(sql, sql.contains("HIERARCHY_ITEM"));
        }
        // Without pagination the join stays.
        Assert.assertTrue(buildSql(query -> setHierarchy(query, null)).contains("HIERARCHY_ITEM"));
    }

    @Test
    public void testPaginationLeavesMappedJoinOut() {
        createSession(true);
        for (Consumer<ReadAllQuery> pagination : paginations()) {
            ReadAllQuery query = new ReadAllQuery(Node.class);
            pagination.accept(query);
            String sql = prepare(query);
            Assert.assertFalse(sql, sql.contains("HIERARCHY_ITEM"));
            Assert.assertTrue("The pages stay ordered: " + sql, sql.contains(ORDER_BY));
        }
        Assert.assertTrue(prepare(new ReadAllQuery(Node.class)).contains("HIERARCHY_ITEM"));
    }

    @Test
    public void testPaginationKeepsJoinUsedByCondition() {
        for (Consumer<ReadAllQuery> pagination : paginations()) {
            ReadAllQuery query = new ReadAllQuery(Node.class);
            Expression items = query.getExpressionBuilder().anyOf("items");
            query.addJoinedAttribute(items);
            query.setSelectionCriteria(items.get("title").equal("a"));
            setHierarchy(query, null);
            pagination.accept(query);
            String sql = prepare(query);
            Assert.assertFalse(sql, sql.contains("EXISTS"));
            Assert.assertTrue(sql, sql.contains("HIERARCHY_ITEM"));
        }
    }

    @Test
    public void testInnerJoinLeftOutOfHierarchySelectsSameObjects() {
        ReadAllQuery query = new ReadAllQuery(Node.class);
        query.addJoinedAttribute(query.getExpressionBuilder().anyOf("items"));
        setHierarchy(query, null);
        query.setMaxRows(2);
        String sql = prepare(query);
        Assert.assertTrue(sql, sql.matches(".* START WITH .* AND EXISTS \\(.* CONNECT BY .* AND EXISTS \\(.*"));
        Assert.assertFalse("A condition in the where clause would keep the objects below: " + sql,
                sql.matches(".* WHERE EXISTS .* START WITH .*"));
    }

    /** Joins below one join of a collection are met by one object of the collection. Other joins are independent. */
    @Test
    public void testInnerJoinsLeftOutOfHierarchyShareTheirCollection() {
        for (boolean isShared : List.of(true, false)) {
            for (boolean hasClass : List.of(true, false)) {
                ExpressionBuilder node = hasClass ? new ExpressionBuilder(Node.class) : new ExpressionBuilder();
                ReadAllQuery query = new ReadAllQuery(Node.class, node);
                Expression child = node.anyOf("children");
                query.addJoinedAttribute(child);
                query.addJoinedAttribute(child.anyOf("items"));
                query.addJoinedAttribute((isShared ? child : node.anyOf("children")).anyOf("others"));
                setHierarchy(query, null);
                // The statement joins the node and each collection of children once.
                String unpaged = prepare(query);
                int collections = unpaged.split("HIERARCHY_NODE ", -1).length - 2;
                // Equal joins are the same join if the builder has no class.
                Assert.assertEquals(unpaged, isShared || !hasClass ? 1 : 2, collections);
                query.setMaxRows(2);
                query.setIsPrepared(false);
                String sql = prepare(query);
                String startWith = sql.substring(sql.indexOf(" START WITH "), sql.indexOf(" CONNECT BY "));
                Assert.assertEquals(sql, collections, startWith.split("EXISTS", -1).length - 1);
                // The node of the sub-select and its child.
                Assert.assertEquals(sql, 2 * collections, startWith.split("HIERARCHY_NODE ", -1).length - 1);
            }
        }
    }

    /** A cursor reads each collection by its own query, so it has no batch which keeps the rows of released objects. */
    @Test
    public void testCursorDoesNotBatchJoinsLeftOut() {
        for (boolean isCursor : List.of(true, false)) {
            ReadAllQuery query = new ReadAllQuery(Node.class);
            query.addJoinedAttribute(query.getExpressionBuilder().anyOfAllowingNone("items"));
            setHierarchy(query, null);
            query.setMaxRows(2);
            if (isCursor) {
                query.useCursoredStream();
            }
            Assert.assertFalse(prepare(query).contains("HIERARCHY_ITEM"));
            Assert.assertEquals(!isCursor, query.hasBatchReadAttributes());
        }
    }

    private String prepare(ReadAllQuery query) {
        query.prepareCall(session, new DatabaseRecord());
        return query.getSQLString();
    }

    private static List<Consumer<ReadAllQuery>> paginations() {
        return List.of(query -> query.setMaxRows(2), query -> query.setFirstResult(1), query -> {
            query.setMaxRows(3);
            query.setFirstResult(1);
        });
    }

    private String buildSql(Consumer<ReadAllQuery> configuration) {
        ReadAllQuery query = new ReadAllQuery(Node.class);
        configuration.accept(query);
        query.addJoinedAttribute(query.getExpressionBuilder().anyOfAllowingNone("items"));
        query.prepareCall(session, new DatabaseRecord());
        return query.getSQLString();
    }

    private static ReportQuery buildOperand() {
        ReportQuery operand = new ReportQuery(Node.class, new ExpressionBuilder());
        operand.addAttribute("id");
        operand.addAttribute("name");
        return operand;
    }

    private static void setHierarchy(ReadAllQuery query, List<Expression> orderSiblingsBy) {
        ExpressionBuilder node = query.getExpressionBuilder();
        query.setHierarchicalQueryClause(node.getField("HIERARCHY_NODE.PARENT_ID").isNull(), node.get("parent"), orderSiblingsBy);
    }

    public static class Node {
        public Long id;
        public Key key;
        public String name;
        public Node parent;
        public List<Item> items = new ArrayList<>();
        public List<Item> others = new ArrayList<>();
        public List<Node> children = new ArrayList<>();
    }

    public static class Key {
        public Long first;
        public Long second;
    }

    public static class Item {
        public Long id;
        public String title;
    }
}
