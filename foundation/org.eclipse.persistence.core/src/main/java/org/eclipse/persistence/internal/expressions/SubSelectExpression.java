/*
 * Copyright (c) 2026, 2027 Contributors to the Eclipse Foundation. All rights reserved.
 * Copyright (c) 1998, 2026 Oracle and/or its affiliates. All rights reserved.
 * Copyright (c) 2022 IBM Corporation. All rights reserved.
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
//     Oracle - initial API and implementation from Oracle TopLink
//     12/09/2026-6.0 Doug Clarke
//       - 3060: mark the enclosing statements of a sub-select with a set operation,
//         developed with assistance from Claude Code (Anthropic), per the Eclipse Foundation generative AI policy.
package org.eclipse.persistence.internal.expressions;

import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.expressions.Expression;
import org.eclipse.persistence.expressions.ExpressionBuilder;
import org.eclipse.persistence.internal.helper.DatabaseField;
import org.eclipse.persistence.internal.queries.ExpressionQueryMechanism;
import org.eclipse.persistence.internal.queries.ReportItem;
import org.eclipse.persistence.internal.queries.StatementQueryMechanism;
import org.eclipse.persistence.mappings.AggregateCollectionMapping;
import org.eclipse.persistence.mappings.DatabaseMapping;
import org.eclipse.persistence.mappings.DirectCollectionMapping;
import org.eclipse.persistence.queries.ReportQuery;
import org.eclipse.persistence.queries.SQLCall;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.Serial;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.UnaryOperator;

/**
 * This is used to support subselects.
 * The subselect represents a mostly independent (has own expression builder) query using a report query.
 * Subselects can be used for, in (single column), exists (empty or non-empty), comparisons (single value).
 */
public class SubSelectExpression extends BaseExpression {
    /** The value computed for this class before it declared one, so that already serialized queries can be read. */
    @Serial
    private static final long serialVersionUID = 4962819075642543785L;

    protected boolean hasBeenNormalized;

    protected ReportQuery subQuery;

    protected String attribute;
    protected Class<?> returnType;
    protected Expression criteriaBase;

    /** The class whose additional criteria this expression is a part of. Clones keep it. */
    private transient Class<?> additionalCriteriaClass;

    public SubSelectExpression() {
        super();
        subQuery = new ReportQuery();
    }

    public SubSelectExpression(ReportQuery query, Expression baseExpression) {
        super(baseExpression);
        this.subQuery = query;
    }

    /**
     * INTERNAL:
     * Return if the expression is equal to the other.
     * This is used to allow dynamic expression's SQL to be cached.
     */
    @Override
    public boolean equals(Object object) {
        if (this == object) {
            return true;
        }
        // Equality cannot easily be determined for sub-select expressions.
        return false;
    }

    /**
     * INTERNAL:
     * Used in debug printing of this node.
     */
    @Override
    public String descriptionOfNodeType() {
        return "SubSelect";
    }

    public ReportQuery getSubQuery() {
        initializeCountSubQuery();
        return subQuery;
    }

    /**
     * INTERNAL:
     * This method creates a report query that counts the number of values in baseExpression.anyOf(attribute)
     * <p>
     * The ReportQuery does a simple count using an anonymous query. In the case of a collection table
     * normalizeSubSelect changes it to count the rows of that table.
     */
    protected void initializeCountSubQuery(){
        if (criteriaBase != null && (subQuery.getItems() == null || subQuery.getItems().isEmpty())){
            // Use an anonymous subquery that will get its reference class
            // set during SubSelectExpression.normalize.
             subQuery.addCount("COUNT", subQuery.getExpressionBuilder(), returnType);
             if (attribute != null){
                 subQuery.setSelectionCriteria(subQuery.getExpressionBuilder().equal(criteriaBase.anyOf(attribute)));
             } else {
                 subQuery.setSelectionCriteria(subQuery.getExpressionBuilder().equal(criteriaBase));
             }
        }
    }

    /**
     * INTERNAL:
     */
    @Override
    public boolean isSubSelectExpression() {
        return true;
    }

    /**
     * INTERNAL:
     * For iterating using an inner class
     */
    @Override
    public void iterateOn(ExpressionIterator<?> iterator) {
        super.iterateOn(iterator);
        if (baseExpression != null) {
            baseExpression.iterateOn(iterator);
        }

        // For Flashback: It is now possible to create iterators that will span
        // the entire expression, even the where clause embedded in a subQuery.
        if (iterator.shouldIterateOverSubSelects()) {
            if (getSubQuery().getSelectionCriteria() != null) {
                getSubQuery().getSelectionCriteria().iterateOn(iterator);
            } else {
                getSubQuery().getExpressionBuilder().iterateOn(iterator);
            }
        }
    }

    /**
     * INTERNAL:
     * The subquery must be normalized with the knowledge of the outer statement for outer references and correct aliasing.
     * For CR#4223 it will now be normalized after the outer statement is, rather than
     * somewhere in the middle of the outer statement's normalize.
     */
    @Override
    public Expression normalize(ExpressionNormalizer normalizer) {
        if (this.hasBeenNormalized) {
            return this;
        }
        //has no effect but validateNode is here for consistency
        validateNode();
        // A generated count may follow a relationship (e.g. friend.tags).
        // Join the collection owner in the outer statement before it assigns aliases.
        // That join is not visible in the ON clause of a join in the FROM clause, so there the sub-select joins the owner.
        if (criteriaBase != null && baseExpression.isQueryKeyExpression()
                && !(normalizer.isWithinOnClause() && separateOwnerFromOuterStatement(normalizer))) {
            setBaseExpression(baseExpression.normalize(normalizer));
        }
        // Defer normalization of this expression until later.
        normalizer.addSubSelectExpression(this);
        normalizer.getStatement().setRequiresAliases(true);
        return this;
    }

    /**
     * Give this generated count its own copy of the to-one relationships that lead to the collection owner.
     * The outer statement may use the same relationships and join them outside the ON clause.
     *
     * @return {@code true} if the owner is reached through a to-one relationship
     */
    private boolean separateOwnerFromOuterStatement(ExpressionNormalizer normalizer) {
        Deque<QueryKeyExpression> path = new ArrayDeque<>();
        boolean hasToOne = false;
        Expression root = baseExpression;
        while (root.getClass() == QueryKeyExpression.class) {
            QueryKeyExpression step = (QueryKeyExpression) root;
            DatabaseMapping mapping = step.getMapping();
            // Stop at the left side of the join and at an explicit join, they are visible in the ON clause.
            if (mapping == null || normalizer.isOnClauseSource(step) || step.shouldUseOuterJoin() || step.shouldQueryToManyRelationship() || step.getOnClause() != null
                    || !(mapping.isOneToOneMapping() || mapping.isAggregateObjectMapping())) {
                break;
            }
            hasToOne |= mapping.isOneToOneMapping();
            path.push(step);
            root = step.getBaseExpression();
        }
        if (!hasToOne) {
            return false;
        }

        ReportQuery query = getSubQuery();
        Map<Expression, Expression> copies = new IdentityHashMap<>();
        copies.put(query.getExpressionBuilder(), query.getExpressionBuilder());
        copies.put(root, root);
        Expression base = root;
        for (QueryKeyExpression step : path) {
            QueryKeyExpression copy = new QueryKeyExpression(step.getName(), base);
            copy.setCastClass(step.getCastClass());
            copies.put(step, copy);
            base = copy;
        }
        // Replaces the relationships in the base expression and in the sub-query.
        postCopyIn(copies);
        return true;
    }

    /**
     * INTERNAL:
     * Remember that the sub-selects in the expression are a part of the additional criteria of the class.
     */
    public static void markAdditionalCriteria(Expression criteria, Class<?> criteriaClass) {
        new ExpressionIterator<Void>() {
            @Override
            public void iterate(Expression each) {
                if (each instanceof SubSelectExpression subSelect) {
                    subSelect.additionalCriteriaClass = criteriaClass;
                }
            }
        }.iterateOn(criteria);
    }

    /**
     * INTERNAL:
     * Normalize this expression now that the parent statement has been normalized.
     * For CR#4223
     */
    public Expression normalizeSubSelect(ExpressionNormalizer normalizer, Map<Expression, Expression> clonedExpressions) {
        if (this.hasBeenNormalized) {
            return this;
        }
        this.hasBeenNormalized = true;
        boolean countsCollectionTable = false;
        normalizer.getStatement().setRequiresAliases(true);
        // Anonymous subqueries: The following is to support sub-queries created
        // on the fly by OSQL Expressions isEmpty(), isNotEmpty(), size().
        if (!getSubQuery().isCallQuery() && (getSubQuery().getReferenceClass() == null)) {
            ReportQuery subQuery = getSubQuery();
            Expression criteria = subQuery.getSelectionCriteria();

            // The criteria should be of form builder.equal(exp), where exp belongs
            // to the parent statement and has already been normalized, hence it
            // knows its reference class.
            if (criteria.isLogicalExpression()) {
                criteria = ((LogicalExpression)criteria).getFirstChild();
            }
            if (criteria.isRelationExpression()) {
                Expression rightChild = ((RelationExpression)criteria).getSecondChild();
                // Only the generated counts have a criteria base, a sub-query of the user can have a criteria of the same form.
                DatabaseField ownerKey = this.criteriaBase != null && rightChild.isQueryKeyExpression()
                        ? getCollectionTableOwnerKey(((QueryKeyExpression)rightChild).getMapping()) : null;
                if (ownerKey != null) {
                    countCollectionTableRows((QueryKeyExpression)rightChild, ownerKey);
                    countsCollectionTable = true;
                } else if (rightChild.isQueryKeyExpression()) {
                    ClassDescriptor descriptor = ((QueryKeyExpression)rightChild).getDescriptor();
                    // descriptor will be null here for query key expressions
                    if (descriptor ==null){
                        descriptor = ((ObjectExpression)((QueryKeyExpression)rightChild).getBaseExpression()).getDescriptor();
                    }
                    subQuery.setReferenceClass(descriptor.getJavaClass());
                }
            }
        }

        //has no effect but validateNode is here for consistency
        validateNode();
        Set<Class<?>> enclosingCriteria = normalizer.getStatement().getEnclosingCriteria();
        if (this.additionalCriteriaClass != null) {
            enclosingCriteria = new HashSet<>(enclosingCriteria);
            enclosingCriteria.add(this.additionalCriteriaClass);
        }
        if (getSubQuery().getQueryMechanism() instanceof ExpressionQueryMechanism mechanism) {
            mechanism.setEnclosingCriteria(enclosingCriteria);
        }
        getSubQuery().prepareSubSelect(normalizer.getSession(), null, clonedExpressions);
        if (!getSubQuery().isCallQuery()) {
            SQLSelectStatement statement = (SQLSelectStatement)((StatementQueryMechanism)getSubQuery().getQueryMechanism()).getSQLStatement();

            if (countsCollectionTable) {
                // The parent statement already has the criteria of the owner's descriptor (inheritance, tenant).
                statement.setWhereClause(null);
            }

            // setRequiresAliases was already set for parent statement.
            statement.setRequiresAliases(true);
            statement.setParentStatement(normalizer.getStatement());
            statement.setEnclosingCriteria(enclosingCriteria);
            statement.normalize(normalizer.getSession(), getSubQuery().getDescriptor(), clonedExpressions);
            // Let the enclosing statements know a set operation is nested in them (issue 3060).
            if (statement.hasUnionExpressions() && statement.getParentStatement() != null) {
                statement.getParentStatement().markNestedSetOperation();
            }
        }
        return this;
    }

    /**
     * Return the first foreign key field to the owner in the table of a collection of basic values or embeddables,
     * or {@code null} for any other mapping.
     */
    private static DatabaseField getCollectionTableOwnerKey(DatabaseMapping mapping) {
        if (mapping instanceof DirectCollectionMapping directCollection) {
            return directCollection.getReferenceKeyFields().get(0);
        } else if (mapping instanceof AggregateCollectionMapping aggregateCollection) {
            return aggregateCollection.getTargetForeignKeyFields().get(0);
        }
        return null;
    }

    /**
     * Count the rows of the collection table that belong to the owner in the parent statement.
     * The elements have no identity, so the sub-query cannot select them as objects. It uses the builder
     * of the parent statement instead, which leaves the collection table as the only table of the sub-query.
     */
    private void countCollectionTableRows(QueryKeyExpression collection, DatabaseField ownerKey) {
        // The parent statement can use the same expression, e.g. to select the size, and has its own alias for the table.
        QueryKeyExpression countedCollection = new QueryKeyExpression(collection.getName(), collection.getBaseExpression());
        countedCollection.doQueryToManyRelationship();
        ExpressionBuilder builder = collection.getBuilder();
        subQuery.setSelectionCriteria(null);
        subQuery.setExpressionBuilder(builder);
        subQuery.setReferenceClass(builder.getQueryClass());
        ReportItem count = new CollectionTableCount(countedCollection.getField(ownerKey).count());
        count.setResultType(returnType);
        subQuery.setItems(new ArrayList<>(List.of(count)));
    }

    /**
     * The query must be cloned, and the sub-expression must be cloned using the same outer expression identity.
     */
    @Override
    protected void postCopyIn(Map<Expression, Expression> alreadyDone) {
        initializeCountSubQuery();
        super.postCopyIn(alreadyDone);
        ReportQuery clonedQuery = (ReportQuery)getSubQuery().clone();
        if (!clonedQuery.isCallQuery()) {
            if (clonedQuery.getSelectionCriteria() != null) {
                clonedQuery.setSelectionCriteria(getSubQuery().getSelectionCriteria().copiedVersionFrom(alreadyDone));
                // ensure the builder for the subquery is the same as the builder for the subquery's expression
                // for certain Subqueries (for instance batch queries for direct collections), when we get to this
                // point the builder for the clonedQuery will already be aliased.  Replacing the builder with
                // the builder for the query's new expression solves this issue.
                if (clonedQuery.getExpressionBuilder() != null) {
                    clonedQuery.setExpressionBuilder((ExpressionBuilder)clonedQuery.getExpressionBuilder().copiedVersionFrom(alreadyDone));
                }
            } else if (clonedQuery.getExpressionBuilder() != null) {
                // Must clone the expression builder.
                clonedQuery.setExpressionBuilder((ExpressionBuilder)clonedQuery.getExpressionBuilder().copiedVersionFrom(alreadyDone));
            }
            if (clonedQuery.hasNonFetchJoinedAttributeExpressions()) {
                List<Expression> joins = clonedQuery.getNonFetchJoinAttributeExpressions();
                List<Expression> copiedJoins = new ArrayList<>(joins.size());
                for (Expression join : joins) {
                    copiedJoins.add(join.copiedVersionFrom(alreadyDone));
                }
                clonedQuery.setNonFetchJoinAttributeExpressions(copiedJoins);
            }
            // Must also clone report items, group by, having, order by.
            clonedQuery.copyReportItems(alreadyDone);
        }
        setSubQuery(clonedQuery);
    }

    /**
     * Print the sub query to the printer.
     */
    protected void printCustomSQL(ExpressionSQLPrinter printer) {
        /*
         * modified for bug#2658466.  This fix ensures that Custom SQL sub-queries are translated
         * and have variables substituted with values correctly.
         */
        SQLCall call = (SQLCall)getSubQuery().getCall();
        call.translateCustomQuery();
        printer.getCall().getParameters().addAll(call.getParameters());
        printer.getCall().getParameterTypes().addAll(call.getParameterTypes());
        printer.getCall().getParameterBindings().addAll(call.getParameterBindings());
        printer.printString(call.getCallString());
    }

    /**
     * Print the sub query to the printer.
     */
    @Override
    public void printSQL(ExpressionSQLPrinter printer) {
        ReportQuery query = getSubQuery();
        printer.printString("(");
        if (query.isCallQuery()) {
            printCustomSQL(printer);
        } else {
            SQLSelectStatement statement = (SQLSelectStatement)((ExpressionQueryMechanism)query.getQueryMechanism()).getSQLStatement();
            boolean isFirstElementPrinted = printer.isFirstElementPrinted();
            printer.setIsFirstElementPrinted(false);
            boolean requiresDistinct = printer.requiresDistinct();
            statement.printSQL(printer);
            printer.setIsFirstElementPrinted(isFirstElementPrinted);
            printer.setRequiresDistinct(requiresDistinct);
        }
        printer.printString(")");
    }

    /**
     * Should not rebuild as has its on expression builder.
     */
    @Override
    public Expression rebuildOn(Expression newBase) {
        // TODO: This should be using rebuildOn not twist, but needs to pass the oldBase to rebuildOn
        // and only the oldBase should be replaced with the new base.
        // Further the twist, rebuildOn, and copy are doing essentially the same thing
        // and should be merged into a single method instead of having three methods doing the same thing 3 different ways
        // and all having various different bugs in them.
        return rebuild(getBaseExpression().rebuildOn(newBase), newBase, getBuilder(), getBaseExpression(), true);
    }

    /**
     * INTERNAL:
     * Search the tree for any expressions (like SubSelectExpressions) that have been
     * built using a builder that is not attached to the query.  This happens in case of an Exists
     * call using a new ExpressionBuilder().  This builder needs to be replaced with one from the query.
     */
    @Override
    public void resetPlaceHolderBuilder(ExpressionBuilder queryBuilder){
        if(this.baseExpression.isExpressionBuilder() && ((ExpressionBuilder)this.baseExpression).wasQueryClassSetInternally()){
            this.baseExpression = queryBuilder;
            if (this.builder != null){
                this.builder = queryBuilder;
            }
        }else{
            this.baseExpression.resetPlaceHolderBuilder(queryBuilder);
        }
    }

    public void setSubQuery(ReportQuery subQuery) {
        this.subQuery = subQuery;
    }

    @Override
    public Expression twistedForBaseAndContext(Expression newBase, Expression context, Expression oldBase) {
        // A sub-select in another one is based on that one, but the base to replace is the one of the outermost sub-select.
        return rebuild(getBaseExpression().twistedForBaseAndContext(newBase, context, oldBase), newBase, context,
                oldBase == null ? getBaseExpression() : oldBase, oldBase == null);
    }

    /**
     * Replace the base in all clauses of the sub-query.
     */
    private SubSelectExpression rebuild(Expression newBaseExpression, Expression newBase, Expression context, Expression replacedBase, boolean outermost) {
        UnaryOperator<Expression> twist = each -> each.twistedForBaseAndContext(newBase, context, replacedBase);
        // Joins are referred to by identity, so their ON clauses can only be replaced in a copy of the sub-select.
        // The copy of the outermost sub-select includes the nested ones.
        if (outermost && !joinsWithOnClause(this, replacedBase).isEmpty()) {
            Map<Expression, Expression> copies = new IdentityHashMap<>();
            copies.put(replacedBase, replacedBase);
            SubSelectExpression copy = (SubSelectExpression) copiedVersionFrom(copies);
            List<ObjectExpression> joins = joinsWithOnClause(copy, replacedBase);
            SubSelectExpression result = copy.rebuild(newBaseExpression, newBase, context, replacedBase, false);
            for (ObjectExpression join : joins) {
                Expression onClause = join.getOnClause();
                ((ObjectExpression) twist.apply(join)).setOnClause(twist.apply(onClause));
            }
            return result;
        }

        SubSelectExpression subSelect = (SubSelectExpression) shallowClone();
        subSelect.setBaseExpression(newBaseExpression);
        ReportQuery original = getSubQuery();
        ReportQuery reportQuery = (ReportQuery) original.clone();

        List<ReportItem> newItems = new ArrayList<>(original.getItems().size());
        for (ReportItem item : original.getItems()) {
            newItems.add(new ReportItem(item.getName(), twist.apply(item.getAttributeExpression())));
        }
        reportQuery.setItems(newItems);
        if (original.hasGroupByExpressions()) {
            reportQuery.setGroupByExpressions(twistAll(original.getGroupByExpressions(), twist));
        }
        if (original.getHavingExpression() != null) {
            reportQuery.setHavingExpression(twist.apply(original.getHavingExpression()));
        }
        if (original.hasOrderByExpressions()) {
            reportQuery.setOrderByExpressions(twistAll(original.getOrderByExpressions(), twist));
        }
        if (original.hasUnionExpressions()) {
            reportQuery.setUnionExpressions(twistAll(original.getUnionExpressions(), twist));
        }
        if (original.hasNonFetchJoinedAttributeExpressions()) {
            reportQuery.setNonFetchJoinAttributeExpressions(twistAll(original.getNonFetchJoinAttributeExpressions(), twist));
        }
        if (original.getSelectionCriteria() != null) {
            reportQuery.setSelectionCriteria(twist.apply(original.getSelectionCriteria()));
        }
        subSelect.setSubQuery(reportQuery);
        return subSelect;
    }

    private static List<Expression> twistAll(List<Expression> expressions, UnaryOperator<Expression> twist) {
        List<Expression> result = new ArrayList<>(expressions.size());
        for (Expression expression : expressions) {
            result.add(twist.apply(expression));
        }
        return result;
    }

    /**
     * Return the joins in the sub-select that have an ON clause, if any of them depends on the base.
     */
    private static List<ObjectExpression> joinsWithOnClause(SubSelectExpression subSelect, Expression base) {
        List<ObjectExpression> joins = new ArrayList<>();
        new CompleteExpressionIterator() {
            @Override
            protected void visit(Expression each) {
                if (each.isObjectExpression() && ((ObjectExpression) each).getOnClause() != null) {
                    joins.add((ObjectExpression) each);
                }
            }
        }.iterateOn(subSelect);
        boolean[] usesBase = {false};
        CompleteExpressionIterator search = new CompleteExpressionIterator() {
            @Override
            protected void visit(Expression each) {
                usesBase[0] |= each == base;
            }
        };
        joins.forEach(search::iterateOn);
        return usesBase[0] ? joins : List.of();
    }

    /**
     * INTERNAL:
     * Used to print a debug form of the expression tree.
     */
    @Override
    public void writeDescriptionOn(BufferedWriter writer) throws IOException {
        writer.write(String.valueOf(getSubQuery()));
    }

    /**
     * INTERNAL:
     * Used in SQL printing.
     */
    @Override
    public void writeSubexpressionsTo(BufferedWriter writer, int indent) throws IOException {
        if (getSubQuery().getSelectionCriteria() != null) {
            getSubQuery().getSelectionCriteria().toString(writer, indent);
        }
    }

    /**
     * INTERNAL: called from SQLSelectStatement.writeFieldsFromExpression(...)
     * This allows a sub query in the select clause.
     */
    @Override
    public void writeFields(ExpressionSQLPrinter printer, List<DatabaseField> newFields, SQLSelectStatement statement) {
        //print ", " before each selected field except the first one
        if (printer.isFirstElementPrinted()) {
            printer.printString(", ");
        } else {
            printer.setIsFirstElementPrinted(true);
        }

        // This field is complex so any name can be used.
        DatabaseField field = new DatabaseField("*");
        field.setSqlType(DatabaseField.NULL_SQL_TYPE);
        newFields.add(field);

        printSQL(printer);
    }

    /**
     * INTERNAL:
     * This factory method is used to build a subselect that will do a count.
     * It will count the number of items in baseExpression.anyOf(attribute).
     */
    public static SubSelectExpression createSubSelectExpressionForCount(Expression outerQueryBaseExpression, Expression outerQueryCriteria, String attribute, Class<?> returnType){
        SubSelectExpression expression = new SubSelectExpression();
        expression.setBaseExpression(outerQueryBaseExpression);
        expression.attribute = attribute;
        expression.criteriaBase = outerQueryCriteria;
        if (returnType != null){
            expression.returnType = returnType;
        }
        return expression;
    }

    /**
     * The count of the rows in a collection table. Its expression already uses the builder of the parent statement.
     * Rebuilding it on that builder would replace the collection with one that the parent statement joins.
     */
    private static final class CollectionTableCount extends ReportItem {
        private CollectionTableCount(Expression count) {
            super("COUNT", count);
        }

        @Override
        public void initialize(ReportQuery query) {
            // The count has no mapping and no joined attributes.
        }
    }
}
