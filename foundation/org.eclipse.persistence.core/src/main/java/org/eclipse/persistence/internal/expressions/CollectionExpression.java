/*
 * Copyright (c) 2027 Contributors to the Eclipse Foundation. All rights reserved.
 * Copyright (c) 1998, 2024 Oracle and/or its affiliates. All rights reserved.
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
//     IBM - Bug 537795: CASE THEN and ELSE scalar expression Constants should not be casted to CASE operand type
package org.eclipse.persistence.internal.expressions;

import org.eclipse.persistence.expressions.Expression;
import org.eclipse.persistence.internal.sessions.AbstractRecord;
import org.eclipse.persistence.internal.sessions.AbstractSession;

import java.io.Serial;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;

/**
 * Used for wrapping collection of values or expressions.
 */
public class CollectionExpression extends ConstantExpression {
    /** The value computed for this class before it declared one, so that already serialized queries can be read. */
    @Serial
    private static final long serialVersionUID = 7462781858157295982L;

    public CollectionExpression() {
    }
    public CollectionExpression(Object newValue, Expression baseExpression) {
        super(newValue, baseExpression);
    }

    @Override
    public void printSQL(ExpressionSQLPrinter printer) {
        Object value = this.value;
        if(this.localBase != null) {
            value = this.localBase.getFieldValue(value, getSession());
        }
        printer.printList((Collection<?>) value, this.canBind);
    }

    /**
     * INTERNAL:
     * Return the value for in memory comparison.
     * This is only valid for valueable expressions.
     */
    @Override
    public Object valueFromObject(Object object, AbstractSession session, AbstractRecord translationRow, int valueHolderPolicy, boolean isObjectUnregistered) {
        if (this.value instanceof Collection<?> values) {
            List<Object> fieldValues = new ArrayList<>(values.size());
            for (Iterator<?> iterator = values.iterator(); iterator.hasNext();) {
                Object value = iterator.next();
                if (value instanceof Expression expression){
                    value = expression.valueFromObject(object, session, translationRow, valueHolderPolicy, isObjectUnregistered);
                } else if(this.localBase != null) {
                    value = this.localBase.getFieldValue(value, session);
                }
                fieldValues.add(value);
            }
            return fieldValues;
        }

        if(this.localBase != null) {
            return this.localBase.getFieldValue(this.value, session);
        }
        return this.value;
    }

    @Override
    public void setLocalBase(Expression e) {
        super.setLocalBase(e);
        if (this.value instanceof Collection<?> values) {
            for (Iterator<?> iterator = values.iterator(); iterator.hasNext();) {
                Object val = iterator.next();
                if (val instanceof Expression expression){
                    expression.setLocalBase(e);
                }
            }
        }
    }

    @Override
    public Expression rebuildOn(Expression newBase) {
        return replaceElements((CollectionExpression) super.rebuildOn(newBase), element -> element.rebuildOn(newBase));
    }

    @Override
    public Expression twistedForBaseAndContext(Expression newBase, Expression context, Expression oldBase) {
        CollectionExpression result = (CollectionExpression) super.twistedForBaseAndContext(newBase, context, oldBase);
        if (result == this && hasPathElement()) {
            result = (CollectionExpression) clone();
        }
        return replaceElements(result, element -> element.twistedForBaseAndContext(newBase, context, oldBase));
    }

    /**
     * Replace the elements that depend on the base. Values and parameters only have a local base, which is replaced already.
     */
    private CollectionExpression replaceElements(CollectionExpression result, UnaryOperator<Expression> replacement) {
        if (hasPathElement()) {
            List<Object> newValues = new ArrayList<>();
            Iterator<?> copies = ((Collection<?>) result.value).iterator();
            for (Object element : (Collection<?>) this.value) {
                Object copy = copies.next();
                newValues.add(isPath(element) ? replacement.apply((Expression) element) : copy);
            }
            result.setValue(newValues);
        }
        return result;
    }

    private boolean hasPathElement() {
        return this.value instanceof Collection<?> values && values.stream().anyMatch(CollectionExpression::isPath);
    }

    private static boolean isPath(Object element) {
        return element instanceof Expression expression && !expression.isParameterExpression() && !expression.isConstantExpression();
    }

    /**
     * INTERNAL:
     * Used for cloning.
     */
    @Override
    protected void postCopyIn(Map<Expression, Expression> alreadyDone) {
        super.postCopyIn(alreadyDone);
        if (this.value instanceof Collection<?> values) {
            List<Object> newValues = new ArrayList<>(values.size());
            for (Iterator<?> iterator = values.iterator(); iterator.hasNext();) {
                Object val = iterator.next();
                if (val instanceof Expression expression){
                    newValues.add(expression.copiedVersionFrom(alreadyDone));
                } else {
                    newValues.add(val);
                }
            }
            setValue(newValues);
        }
    }
}
