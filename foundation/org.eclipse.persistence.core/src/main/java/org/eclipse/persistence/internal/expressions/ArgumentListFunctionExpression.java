/*
 * Copyright (c) 1998, 2026 Oracle and/or its affiliates. All rights reserved.
 * Copyright (c) 2021 IBM Corporation. All rights reserved.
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
//     tware - initial API and implementation from for JPA 2.0 criteria API
//     IBM - Bug 537795: CASE THEN and ELSE scalar expression Constants should not be casted to CASE operand type
//     12/06/2026 - Doug Clarke
//       - Issue 3049: print COALESCE/CASE without binding when all arguments are values and the
//         platform requires dynamic SQL for functions (H2: COALESCE(?, ?) is untyped),
//         developed with assistance from Claude Code (Anthropic), per the Eclipse Foundation generative AI policy.
//     12/18/2026 - Doug Clarke
//       - Issue 3192: do not change the operator shared by all threads when COALESCE/CASE is printed
//         (with Claude Code (Anthropic) AI assistance)
package org.eclipse.persistence.internal.expressions;

import org.eclipse.persistence.expressions.Expression;
import org.eclipse.persistence.expressions.ExpressionBuilder;
import org.eclipse.persistence.expressions.ExpressionOperator;
import org.eclipse.persistence.expressions.ListExpressionOperator;
import org.eclipse.persistence.internal.databaseaccess.DatabasePlatform;
import org.eclipse.persistence.mappings.DatabaseMapping;
import org.eclipse.persistence.mappings.foundation.AbstractDirectMapping;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;

/**
 * INTERNAL:
 * This an extended FunctionExpression that allows the argument list to grow after it is created.
 * New expressions may be added to the list and the printing of the database string is handled automatically
 * <p>
 * This expression's addChild() method is used to construct the list.
 * <p>
 * Note: This expression is designed to handle addition of children up until the first normalization (execution)
 * of a query involving this expression.  After normalization, the behavior is undefined.
 *
 * @see ListExpressionOperator
 * @see Expression#coalesce()
 * @see Expression#caseStatement()
 * @author tware
 *
 */
public class ArgumentListFunctionExpression extends FunctionExpression {

    protected Boolean hasLastChild = Boolean.FALSE;

    public ArgumentListFunctionExpression() {
    }

    /**
     * INTERNAL:
     * Add a new Expression to the list of arguments.
     * This method will update the list of arguments and any constant strings that are required
     * to be printed with the arguments
     */
    @Override
    public synchronized void addChild(Expression argument){
        if (hasLastChild != null && hasLastChild){
            getChildren().add(getChildren().size() - 1, argument);
        } else {
            super.addChild(argument);
        }
        setBaseExpression(getChildren().get(0));
    }

    /**
     * INTERNAL:
     * Add a child and ensure it is the rightmost in the tree as long as it
     * is in the tree
     * If there is already a node that is set as therightmost node, replace it
     */
    public synchronized void addRightMostChild(Expression argument){
        if (hasLastChild != null && hasLastChild){
            getChildren().remove(super.getChildren().size() - 1);
            super.addChild(argument);
        } else {
            this.addChild(argument);
        }
        this.hasLastChild = Boolean.TRUE;
    }

    /**
     * INTERNAL:
     * Set the operator for this expression.  The operator must be a ListExpressionOperator
     * This method asserts that the passed argument is a ListExpressionOperator rather than
     * throwing an exception since this method is entirely internal and the user should never get
     * this behavior
     */
    @Override
    public void setOperator(ExpressionOperator theOperator) {
        assert(theOperator instanceof ListExpressionOperator);
        super.setOperator(theOperator);
    }

    /**
     * INTERNAL:
     * Print SQL
     */
    @Override
    public void printSQL(ExpressionSQLPrinter printer) {
        disableBindingIfAllArgumentsAreValues(printer);
        // All threads share the platform operator, so it must not be changed here. Nothing has to be copied
        // to it either: a platform that overrides the operator wins, as for any other function.
        ListExpressionOperator realOperator = (ListExpressionOperator) getPlatformOperator(printer.getPlatform());
        realOperator.printCollection(temporalArguments(printer), printer);
    }


    /**
     * Derby requires compatible temporal types for COALESCE arguments. Use the
     * attribute mapping to convert date constants once scalar subqueries have
     * been prepared. Copy the constants so SQL rendering does not change the
     * query's expression tree or its application-level values.
     */
    private List<Expression> temporalArguments(ExpressionSQLPrinter printer) {
        if (!printer.getPlatform().isDerby() || this.operator.getSelector() != ExpressionOperator.Coalesce) {
            return this.children;
        }
        AbstractDirectMapping temporalMapping = null;
        for (Expression child : this.children) {
            DatabaseMapping mapping = null;
            if (child.isSubSelectExpression()) {
                var items = ((SubSelectExpression) child).getSubQuery().getItems();
                if (items.size() == 1) {
                    mapping = items.get(0).getMapping();
                }
            } else if (child.isQueryKeyExpression()) {
                mapping = ((QueryKeyExpression) child).getMapping();
            }
            if (mapping != null && mapping.isAbstractDirectMapping()
                    && mapping.getAttributeClassification() != null
                    && Date.class.isAssignableFrom(mapping.getAttributeClassification())) {
                temporalMapping = (AbstractDirectMapping) mapping;
                break;
            }
        }
        List<Expression> arguments = this.children;
        if (temporalMapping != null) {
            for (int index = 0; index < this.children.size(); index++) {
                Expression child = this.children.get(index);
                if (child.isConstantExpression() && ((ConstantExpression) child).getValue() instanceof Date date) {
                    Expression localBase = ((ConstantExpression) child).getLocalBase();
                    // Preserve explicit conversion contexts, including custom builder subclasses.
                    if (localBase != null && localBase.getClass() != ExpressionBuilder.class) {
                        continue;
                    }
                    if (arguments == this.children) {
                        arguments = new ArrayList<>(this.children);
                    }
                    ConstantExpression constant = (ConstantExpression) child.clone();
                    constant.setValue(temporalMapping.getFieldValue(date.clone(), printer.getSession()));
                    constant.setLocalBase(null);
                    arguments.set(index, constant);
                }
            }
        }
        return arguments;
    }


    @Override
    protected void postCopyIn(Map<Expression, Expression> alreadyDone) {
        Boolean hasLastChildCopy = hasLastChild;
        hasLastChild = null;
        super.postCopyIn(alreadyDone);
        hasLastChild = hasLastChildCopy;
    }

    /**
     * INTERNAL:
     */
    @Override
    public void initializePlatformOperator(DatabasePlatform platform) {
        super.initializePlatformOperator(platform);
    }
}
