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
package org.eclipse.persistence.queries;

import java.io.ObjectStreamClass;
import java.util.List;
import java.util.Set;

import org.eclipse.persistence.expressions.Expression;
import org.eclipse.persistence.expressions.ExpressionBuilder;
import org.eclipse.persistence.internal.expressions.CompoundExpression;
import org.eclipse.persistence.internal.expressions.FunctionExpression;
import org.eclipse.persistence.internal.expressions.ObjectExpression;
import org.eclipse.persistence.internal.expressions.SubSelectExpression;
import org.eclipse.persistence.internal.queries.JoinedAttributeManager;
import org.eclipse.persistence.internal.queries.ReportItem;
import org.eclipse.persistence.mappings.DirectToFieldMapping;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class QueryDeepCloneTest {

    @Test
    void preservesQueryStreamIdentifiers() {
        assertEquals(-2719272288964154230L, ObjectStreamClass.lookup(ObjectLevelReadQuery.class).getSerialVersionUID());
        assertEquals(-5331860851379321384L, ObjectStreamClass.lookup(ReadAllQuery.class).getSerialVersionUID());
        assertEquals(-8874000542696465880L, ObjectStreamClass.lookup(ReportQuery.class).getSerialVersionUID());
        assertEquals(5772248097944633353L, ObjectStreamClass.lookup(JoinedAttributeManager.class).getSerialVersionUID());
    }

    /** Verify that a copied query does not share its groups with the original. */
    @Test
    void cloneCopiesGroups() {
        ReadAllQuery query = new ReadAllQuery(Object.class);
        LoadGroup loadGroup = new LoadGroup();
        loadGroup.addAttribute("child.name");
        loadGroup.setIsConcurrent(true);
        query.setLoadGroup(loadGroup);
        FetchGroup fetchGroup = new FetchGroup();
        fetchGroup.addAttribute("child.name");
        query.setFetchGroup(fetchGroup);

        for (Object copied : List.of(query.clone(), query.deepClone(), query.cloneForSharedQuery())) {
            ReadAllQuery copy = (ReadAllQuery)copied;
            assertEquals(loadGroup, copy.getLoadGroup());
            assertTrue(copy.getLoadGroup().isConcurrent());
            copy.getLoadGroup().addAttribute("child.other");
            copy.getFetchGroup().addAttribute("child.other");
            assertFalse(loadGroup.containsAttribute("child.other"));
            assertFalse(fetchGroup.containsAttribute("child.other"));
            // The query itself uses the group that it was given.
            assertSame(loadGroup, query.getLoadGroup());
        }
    }

    /** Verify that nested groups which are not loaded are left out of the derived load group. */
    @Test
    void derivedLoadGroupWithNestedGroupsNotLoadedCanBeCopied() {
        FetchGroup base = new AttributeGroup("base", Number.class, true).toFetchGroup();
        base.setShouldLoad(true);
        base.addAttribute("name");
        FetchGroup subclass = new AttributeGroup("subclass", Integer.class, true).toFetchGroup();
        subclass.addAttribute("other");
        FetchGroup key = new FetchGroup();
        key.addAttribute("name");

        FetchGroup fetchGroup = new FetchGroup();
        fetchGroup.addAttribute("child.name");
        fetchGroup.addAttribute("typed", List.of(base, subclass));
        fetchGroup.addAttributeKey("keyed", key);
        fetchGroup.setShouldLoad(true);

        LoadGroup derived = fetchGroup.toLoadGroupLoadOnly();
        ReadAllQuery query = new ReadAllQuery(Object.class);
        query.setLoadGroup(derived);
        for (LoadGroup group : List.of(derived, ((ReadAllQuery)query.clone()).getLoadGroup())) {
            assertEquals(Set.of("child", "typed", "keyed"), group.getAttributeNames());
            assertTrue(group.getItem("child").getGroups().isEmpty());
            assertTrue(group.getItem("keyed").getKeyGroups().isEmpty());
            assertEquals(Set.of(Number.class), group.getItem("typed").getGroups().keySet());
            LoadGroup typed = group.getGroup("typed");
            assertFalse(typed.hasInheritance());
            assertSame(typed, group.getItem("typed").getGroup(Integer.class));
        }
        assertEquals(derived, derived.clone());
    }

    /**
     * Verify that copying a shared query detaches the expression graph while preserving
     * shared nodes and prepared state, and ordinary cloning remains shallow.
     */
    @Test
    void readQueryPreservesExpressionIdentityAndPreparedState() {
        ExpressionBuilder builder = new ExpressionBuilder(Object.class);
        ReadAllQuery query = new ReadAllQuery(Object.class, builder);
        Expression parent = builder.getAllowingNull("parent");
        query.setSelectionCriteria(builder.get("id").equal(builder.getParameter("id")));
        query.addJoinedAttribute(parent);
        query.addBatchReadAttribute(parent);
        query.addOrdering(builder.get("id"));
        query.addNonFetchJoinedAttribute(builder.anyOf("children"));
        query.addPartialAttribute(builder.get("name"));
        query.addAdditionalField(builder.get("extra"));
        query.setHierarchicalQueryClause(builder.get("id").equal(1), parent.equal(builder), List.of(builder.get("id")));
        query.setIsPrepared(true);

        ReadAllQuery copy = (ReadAllQuery)query.cloneForSharedQuery();
        ExpressionBuilder copyBuilder = copy.getExpressionBuilder();
        assertNotSame(builder, copyBuilder);
        assertTrue(copy.isPrepared());
        assertSame(copyBuilder, copy.getSelectionCriteria().getBuilder());
        assertSame(copyBuilder, copy.getJoinedAttributeManager().getBaseExpressionBuilder());
        assertSame(copyBuilder, ((Expression)copy.getJoinedAttributeExpressions().get(0)).getBuilder());
        assertSame(copy.getJoinedAttributeExpressions().get(0), copy.getBatchReadAttributeExpressions().get(0));
        assertSame(copyBuilder, copy.getOrderByExpressions().get(0).getBuilder());
        assertSame(copyBuilder, copy.getNonFetchJoinAttributeExpressions().get(0).getBuilder());
        assertSame(copyBuilder, copy.getPartialAttributeExpressions().get(0).getBuilder());
        assertSame(copyBuilder, ((Expression)copy.getAdditionalFields().get(0)).getBuilder());
        assertSame(copyBuilder, copy.getStartWithExpression().getBuilder());
        assertSame(copyBuilder, copy.getConnectByExpression().getBuilder());
        assertSame(copyBuilder, copy.getOrderSiblingsByExpressions().get(0).getBuilder());

        copyBuilder.get("parent");
        assertTrue(((ObjectExpression)parent).shouldUseOuterJoin());
        assertFalse(((ObjectExpression)copy.getBatchReadAttributeExpressions().get(0)).shouldUseOuterJoin());
        // Execution clones retain the existing lightweight copying behavior.
        assertSame(builder, ((ReadAllQuery)query.clone()).getExpressionBuilder());
    }

    /**
     * Verify that report clauses use the copied builder and retain result types,
     * result indexes, and prepared state.
     */
    @Test
    void reportQueryCopiesExpressionsWithoutLosingResultMetadata() {
        ExpressionBuilder builder = new ExpressionBuilder(Object.class);
        ReportQuery query = new ReportQuery(Object.class, builder);
        query.addAttribute("id", builder.get("id"), Long.class);
        query.addGrouping(builder.get("id"));
        query.setHavingExpression(builder.get("id").count().greaterThan(0));
        query.addOrdering(builder.get("id"));
        ReportItem item = query.getItems().get(0);
        item.setResultIndex(3);
        query.setIsPrepared(true);

        ReportQuery copy = query.cloneForSharedQuery();
        ReportItem copiedItem = copy.getItems().get(0);
        assertTrue(copy.isPrepared());
        assertNotSame(item, copiedItem);
        assertSame(Long.class, copiedItem.getResultType());
        assertEquals(3, copiedItem.getResultIndex());
        assertSame(copy.getExpressionBuilder(), copiedItem.getAttributeExpression().getBuilder());
        assertSame(copiedItem.getAttributeExpression(), copy.getGroupByExpressions().get(0));
        assertSame(copy.getExpressionBuilder(), copy.getHavingExpression().getBuilder());
        assertSame(copy.getExpressionBuilder(), copy.getOrderByExpressions().get(0).getBuilder());
    }

    /**
     * Verify that a copied subquery refers to the copied outer builder while
     * retaining its own independent inner builder.
     */
    @Test
    void correlatedSubqueryUsesTheCopiedOuterBuilder() {
        ExpressionBuilder outer = new ExpressionBuilder(Object.class);
        ExpressionBuilder inner = new ExpressionBuilder(Object.class);
        ReadAllQuery query = new ReadAllQuery(Object.class, outer);
        ReportQuery subquery = new ReportQuery(Object.class, inner);
        subquery.addAttribute("id", inner.get("id"));
        subquery.setSelectionCriteria(inner.get("parent").equal(outer));
        query.setSelectionCriteria(outer.exists(subquery));

        ReadAllQuery copy = (ReadAllQuery)query.cloneForSharedQuery();
        FunctionExpression exists = (FunctionExpression)copy.getSelectionCriteria();
        ReportQuery copiedSubquery = ((SubSelectExpression)exists.getChildren().get(0)).getSubQuery();
        assertNotSame(subquery, copiedSubquery);
        assertNotSame(inner, copiedSubquery.getExpressionBuilder());
        assertNotSame(outer, copy.getExpressionBuilder());
        assertSame(copy.getExpressionBuilder(), ((CompoundExpression)copiedSubquery.getSelectionCriteria()).getSecondChild());
        assertSame(copiedSubquery.getExpressionBuilder(), copiedSubquery.getItems().get(0).getAttributeExpression().getBuilder());
    }

    /**
     * Verify that constructor projections retain their constructor metadata and
     * keep distinct source builders separate in the copied graph.
     */
    @Test
    void constructorProjectionPreservesMetadataAndDistinctBuilders() throws Exception {
        ExpressionBuilder first = new ExpressionBuilder(Object.class);
        ExpressionBuilder second = new ExpressionBuilder(Object.class);
        ReportQuery query = new ReportQuery(Object.class, first);
        ConstructorReportItem constructor = new ConstructorReportItem("pair");
        constructor.setResultType(Pair.class);
        constructor.setConstructor(Pair.class.getConstructor(Long.class, Long.class));
        constructor.addAttribute(first.get("id"));
        constructor.addAttribute(second.get("id"));
        query.addConstructorReportItem(constructor);

        ReportQuery copy = query.cloneForSharedQuery();
        ConstructorReportItem copiedConstructor = (ConstructorReportItem)copy.getItems().get(0);
        assertSame(constructor.getConstructor(), copiedConstructor.getConstructor());
        assertSame(Pair.class, copiedConstructor.getResultType());
        assertNotSame(constructor.getReportItems(), copiedConstructor.getReportItems());
        ExpressionBuilder copiedFirst = copiedConstructor.getReportItems().get(0).getAttributeExpression().getBuilder();
        ExpressionBuilder copiedSecond = copiedConstructor.getReportItems().get(1).getAttributeExpression().getBuilder();
        assertSame(copy.getExpressionBuilder(), copiedFirst);
        assertNotSame(first, copiedFirst);
        assertNotSame(second, copiedSecond);
        assertNotSame(copiedFirst, copiedSecond);
    }

    @Test
    void nestedConstructorArgumentOwnsItsFetchMetadata() {
        ExpressionBuilder builder = new ExpressionBuilder(Object.class);
        ReportQuery query = new ReportQuery(Object.class, builder);
        Expression parent = builder.getAllowingNull("parent");
        ConstructorReportItem outer = new ConstructorReportItem("outer");
        ConstructorReportItem inner = new ConstructorReportItem("inner");
        inner.setConstructorArgTypes(new Class<?>[]{Object.class});
        DirectToFieldMapping mapping = new DirectToFieldMapping();
        inner.setConstructorMappings(List.of(mapping));
        inner.addAttribute("parent", parent, List.of(parent));
        ReportItem value = inner.getReportItems().getFirst();
        value.getJoinedAttributeManager().setBaseQuery(query);
        LoadGroup load = new LoadGroup();
        load.addAttribute("name");
        value.setLoadGroup(load);
        outer.addItem(inner);
        query.addConstructorReportItem(outer);
        query.addOrdering(parent);
        query.setIsPrepared(true);

        ReportQuery copy = query.cloneForSharedQuery();
        ConstructorReportItem copiedOuter = (ConstructorReportItem) copy.getItems().getFirst();
        ConstructorReportItem copiedInner = (ConstructorReportItem) copiedOuter.getReportItems().getFirst();
        ReportItem copiedValue = copiedInner.getReportItems().getFirst();
        JoinedAttributeManager copiedManager = copiedValue.getJoinedAttributeManager();

        assertTrue(copy.isPrepared());
        assertSame(copy, copiedManager.getBaseQuery());
        assertSame(query, value.getJoinedAttributeManager().getBaseQuery());
        assertNotSame(value.getJoinedAttributeManager(), copiedManager);
        assertSame(copy.getOrderByExpressions().getFirst(), copiedValue.getAttributeExpression());
        assertSame(copiedValue.getAttributeExpression(), copiedManager.getJoinedAttributeExpressions().getFirst());
        assertNotSame(parent, copiedValue.getAttributeExpression());
        assertSame(mapping, copiedInner.getConstructorMappings().getFirst());
        copiedInner.getConstructorMappings().clear();
        copiedInner.getConstructorArgTypes()[0] = String.class;
        copiedValue.getLoadGroup().addAttribute("other");
        assertEquals(List.of(mapping), inner.getConstructorMappings());
        assertSame(Object.class, inner.getConstructorArgTypes()[0]);
        assertTrue(copiedValue.getLoadGroup().containsAttribute("name"));
        assertFalse(load.containsAttribute("other"));
    }

    public record Pair(Long first, Long second) {
    }
}
