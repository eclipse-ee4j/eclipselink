/*
 * Copyright (c) 2027 Contributors to the Eclipse Foundation. All rights reserved.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License v. 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0,
 * or the Eclipse Distribution License v. 1.0 which is available at
 * http://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: EPL-2.0 OR BSD-3-Clause
 */
package org.eclipse.persistence.internal.expressions;

import org.eclipse.persistence.expressions.Expression;
import org.eclipse.persistence.internal.queries.ReportItem;
import org.eclipse.persistence.queries.ReportQuery;

import java.util.Collection;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;

/**
 * INTERNAL:
 * Visits each expression once, including all clauses of sub-selects, the ON clauses of joins and the elements of IN lists.
 * These can lead back to where they started, for example when an ON clause has a sub-select on the joined entity.
 */
public abstract class CompleteExpressionIterator extends ExpressionIterator<Void> {
    private final Set<Expression> visited = Collections.newSetFromMap(new IdentityHashMap<>());

    protected CompleteExpressionIterator() {
        super();
    }

    protected abstract void visit(Expression each);

    @Override
    public final void iterate(Expression each) {
        if (!this.visited.add(each)) {
            return;
        }
        visit(each);
        if (each.isSubSelectExpression()) {
            iterateOnClauses(((SubSelectExpression) each).getSubQuery());
        } else if (each.isObjectExpression()) {
            iterateOnNullable(((ObjectExpression) each).getOnClause());
        } else if (each instanceof CollectionExpression collection && collection.getValue() instanceof Collection<?> values) {
            for (Object value : values) {
                if (value instanceof Expression element) {
                    iterateOn(element);
                }
            }
        }
    }

    private void iterateOnClauses(ReportQuery query) {
        for (ReportItem item : query.getItems()) {
            iterateOnNullable(item.getAttributeExpression());
        }
        iterateOnNullable(query.getSelectionCriteria());
        iterateOnNullable(query.getHavingExpression());
        if (query.hasGroupByExpressions()) {
            query.getGroupByExpressions().forEach(this::iterateOnNullable);
        }
        if (query.hasOrderByExpressions()) {
            query.getOrderByExpressions().forEach(this::iterateOnNullable);
        }
        if (query.hasUnionExpressions()) {
            query.getUnionExpressions().forEach(this::iterateOnNullable);
        }
        if (query.hasNonFetchJoinedAttributeExpressions()) {
            query.getNonFetchJoinAttributeExpressions().forEach(this::iterateOnNullable);
        }
    }

    private void iterateOnNullable(Expression expression) {
        if (expression != null) {
            iterateOn(expression);
        }
    }
}
