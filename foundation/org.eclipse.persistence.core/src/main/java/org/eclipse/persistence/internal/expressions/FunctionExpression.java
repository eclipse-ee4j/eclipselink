/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation.
 * Copyright (c) 1998, 2026 Oracle and/or its affiliates. All rights reserved.
 * Copyright (c) 2019, 2024 IBM Corporation. All rights reserved.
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
//     12/06/2026 - Doug Clarke
//       - Issue 3049: share the all-values binding check with ArgumentListFunctionExpression,
//         pin serialVersionUID to its earlier computed value,
//         developed with assistance from Claude Code (Anthropic), per the Eclipse Foundation generative AI policy.
package org.eclipse.persistence.internal.expressions;

import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.exceptions.QueryException;
import org.eclipse.persistence.expressions.Expression;
import org.eclipse.persistence.expressions.ExpressionBuilder;
import org.eclipse.persistence.expressions.ExpressionOperator;
import org.eclipse.persistence.history.AsOfClause;
import org.eclipse.persistence.internal.core.helper.CoreClassConstants;
import org.eclipse.persistence.internal.databaseaccess.DatabasePlatform;
import org.eclipse.persistence.internal.helper.ClassConstants;
import org.eclipse.persistence.internal.helper.DatabaseField;
import org.eclipse.persistence.internal.helper.DatabaseTable;
import org.eclipse.persistence.internal.queries.ReportItem;
import org.eclipse.persistence.internal.sessions.AbstractRecord;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.mappings.DatabaseMapping;
import org.eclipse.persistence.mappings.OneToOneMapping;
import org.eclipse.persistence.mappings.querykeys.ForeignReferenceQueryKey;
import org.eclipse.persistence.mappings.querykeys.QueryKey;
import org.eclipse.persistence.queries.DatabaseQuery;
import org.eclipse.persistence.queries.ReadQuery;
import org.eclipse.persistence.queries.ReportQuery;

import java.io.BufferedWriter;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Used for expressions that have 0 to n children.
 * These include not, between and all functions.
 */
public class FunctionExpression extends BaseExpression {

    /**
     * Pinned to the value computed for the class before issue 3049, so that serialized
     * queries stay readable across versions when non-private members are added.
     */
    private static final long serialVersionUID = 4805230343843516409L;

    protected List<Expression> children;
    protected ExpressionOperator operator;
    protected transient ExpressionOperator platformOperator;
    protected Class<?> resultType;
    // The positions of the arguments this function wired itself to convert through an attribute of
    // the query; only these are unwired again when normalizing, a context the caller or the Criteria
    // builder supplied is never touched. Kept across serialization: a stored query re-normalized
    // after deserialization must undo its own temporal wiring again, or the conversion reaches the
    // value of the application by reference (review of PR #2850).
    private Set<Integer> conversionWired;

    public FunctionExpression() {
        this.children = new ArrayList<>(2);
        this.resultType = null;
    }

    /**
     * INTERNAL:
     * Return if the expression is equal to the other.
     * This is used to allow dynamic expression's SQL to be cached.
     * This must be over written by each subclass.
     */
    @Override
    public boolean equals(Object object) {
        if (this == object) {
            return true;
        }
        if (!super.equals(object)) {
            return false;
        }
        FunctionExpression expression = (FunctionExpression) object;
        if ((this.operator != expression.getOperator()) && ((this.operator == null) || (!this.operator.equals(expression.getOperator())))) {
            return false;
        }
        List<?> children = getChildren();
        List<?> otherChildren = expression.getChildren();
        int size = children.size();
        if (size != otherChildren.size()) {
            return false;
        }
        for (int index = 0; index < size; index++) {
            if (!children.get(index).equals(otherChildren.get(index))) {
                return false;
            }
        }
        return true;
    }

    /**
     * INTERNAL:
     * Compute a consistent hash-code for the expression.
     * This is used to allow dynamic expression's SQL to be cached.
     */
    @Override
    public int computeHashCode() {
        int hashCode = super.computeHashCode();
        if (this.operator != null) {
            hashCode = hashCode + this.operator.hashCode();
        }
        List<?> children = getChildren();
        int size = children.size();
        for (int index = 0; index < size; index++) {
            hashCode = hashCode + children.get(index).hashCode();
        }
        return hashCode;
    }

    public void addChild(Expression child) {
        getChildren().add(child);
    }

    /**
     * INTERNAL:
     * Find the alias for a given table
     */
    @Override
    public DatabaseTable aliasForTable(DatabaseTable table) {
        return getBaseExpression().aliasForTable(table);
    }

    @Override
    public Expression asOf(AsOfClause clause) {
        final AsOfClause finalClause = clause;
        ExpressionIterator<Void> iterator = new ExpressionIterator<>() {
            @Override
            public void iterate(Expression each) {
                if (each.isDataExpression()) {
                    each.asOf(finalClause);
                }
            }

            @Override
            public boolean shouldIterateOverSubSelects() {
                return true;
            }
        };
        iterator.iterateOn(this);
        return this;
    }

    /**
     * INTERNAL:
     */
    @Override
    public Expression create(Expression base, Object singleArgument, ExpressionOperator anOperator) {
        baseExpression = base;
        addChild(base);
        Expression localBase = base;
        if(anOperator.isFunctionOperator()) {
            ExpressionBuilder builder = getBuilder();
            if(builder != null) {
                localBase = builder;
            }
        }
        Expression arg = Expression.from(singleArgument, localBase);
        addChild(arg);
        setOperator(anOperator);
        return this;
    }

    /**
     * INTERNAL:
     * added for Trim support.  TRIM([trim_character FROM] string_primary)
     */
    @Override
    public Expression createWithBaseLast(Expression base, Object singleArgument, ExpressionOperator anOperator) {
        baseExpression = base;
        Expression localBase = base;
        if(anOperator.isFunctionOperator()) {
            ExpressionBuilder builder = getBuilder();
            if(builder != null) {
                localBase = builder;
            }
        }
        Expression arg = Expression.from(singleArgument, localBase);
        addChild(arg);
        addChild(base);
        setOperator(anOperator);
        return this;
    }

    /**
     * INTERNAL:
     */
    @Override
    public Expression create(Expression base, List<?> arguments, ExpressionOperator anOperator) {
        this.baseExpression = base;
        setOperator(anOperator);
        addChild(base);
        Expression localBase = base;
        if (anOperator.isFunctionOperator()) {
            ExpressionBuilder builder = getBuilder();
            if (builder != null) {
                localBase = builder;
            }
        }
        for (Object argument : arguments) {
            Expression arg = Expression.from(argument, localBase);
            addChild(arg);
        }
        // NULLIF compares its arguments, a constant or parameter is converted like the attribute it is compared with
        if (anOperator.getSelector() == ExpressionOperator.NullIf && this.children.size() == 2) {
            Expression first = this.children.get(0);
            Expression second = this.children.get(1);
            Expression firstBase = conversionBase(first);
            Expression secondBase = conversionBase(second);
            if (firstBase != null && canWireValue(second, firstBase)) {
                wireConversionBase(1, second, firstBase);
            } else if (secondBase != null && canWireValue(first, secondBase)) {
                wireConversionBase(0, first, secondBase);
            }
        }
        return this;
    }

    /**
     * INTERNAL:
     * Used for debug printing.
     */
    @Override
    public String descriptionOfNodeType() {
        return "Function";
    }

    /**
     * INTERNAL:
     * Check if the object conforms to the expression in memory.
     * This is used for in-memory querying.
     * If the expression in not able to determine if the object conform throw a not supported exception.
     */
    @Override
    public boolean doesConform(Object object, AbstractSession session, AbstractRecord translationRow, int valueHolderPolicy, boolean isObjectUnregistered) {
        int selector = this.operator.getSelector();

        // Must check for NOT and negate entire base expression.
        if (selector == ExpressionOperator.Not) {
            return !getBaseExpression().doesConform(object, session, translationRow, valueHolderPolicy, isObjectUnregistered);
        }

        // Conform between or in function.
        if ((selector == ExpressionOperator.Between) || (selector == ExpressionOperator.NotBetween)
                || (selector == ExpressionOperator.In) || (selector == ExpressionOperator.NotIn)
                || (selector == ExpressionOperator.Like) || (selector == ExpressionOperator.Regexp)
                || (selector == ExpressionOperator.NotLike)) {
            // Extract the value from the left side.
            Object leftValue = getBaseExpression().valueFromObject(object, session, translationRow, valueHolderPolicy, isObjectUnregistered);

            // Extract the value from the arguments, skip the first child which is the base.
            int size = this.children.size();
            List<Object> rightValue = new ArrayList<>(size);
            for (int index = 1; index < size; index++) {
                Object valueFromRight;
                Expression child = this.children.get(index);
                if (child instanceof Expression) {
                    valueFromRight = child.valueFromObject(object, session, translationRow, valueHolderPolicy, isObjectUnregistered);
                } else {
                    valueFromRight = child;
                }
                //If valueFromRight is a Vector, then there is only one child other than the base, e.g. valueFromRight is a collection of constants.
                //Then it should be the vector to be compared with.  Don't add it to another collection.
                if (valueFromRight instanceof List<?> rightVector) {
                    @SuppressWarnings({"unchecked"})
                    List<Object> rv = (List<Object>) rightVector;
                    rightValue = rv;
                //Single values should be added to the rightValue, which will be compared with leftValue.
                } else {
                    rightValue.add(valueFromRight);
                }
            }

            // If left is anyof collection of values, check each one.
            // If the right had an anyof not supported will be thrown from the operator.
            if (leftValue instanceof List<?> leftVector) {
                for (Object tempLeft : leftVector) {
                    if (relationConforms(tempLeft, rightValue, session)) {
                        return true;
                    }
                }

                // Only return false if none of the values match.
                return false;
            } else {
                return relationConforms(leftValue, rightValue, session);
            }
        } else if ((selector == ExpressionOperator.IsNull) || (selector == ExpressionOperator.NotNull)) {
            // Extract the value from the left side.
            Object leftValue = getBaseExpression().valueFromObject(object, session, translationRow, valueHolderPolicy, isObjectUnregistered);

            // If left is anyof collection of values, check each one.
            if (leftValue instanceof List<?> leftVector) {
                for (Object tempLeft : leftVector) {
                    if (this.operator.doesRelationConform(tempLeft, null)) {
                        return true;
                    }
                }

                // Only return false if none of the values match.
                return false;
            } else {
                return this.operator.doesRelationConform(leftValue, null);
            }
        }

        // No other relation functions are supported.
        // Non-relation functions are supported through valueFromObject().
        throw QueryException.cannotConformExpression();
    }

    private boolean relationConforms(Object left, List<Object> right, AbstractSession session) {
        boolean matches = this.operator.doesRelationConform(left, right);
        int selector = this.operator.getSelector();
        if (selector == ExpressionOperator.In) {
            return matches || inListMatchesById(left, right, session);
        }
        if (selector == ExpressionOperator.NotIn) {
            return matches && !inListMatchesById(left, right, session);
        }
        return matches;
    }

    /**
     * An IN list of entities is compared by identity. A protected-cache
     * relationship value is a different instance, or only a foreign-key field.
     */
    private static boolean inListMatchesById(Object left, List<Object> right, AbstractSession session) {
        if (left == null || right == null || session == null) {
            return false;
        }
        Object leftId = idOf(left, session);
        for (Object each : right) {
            if (each == null) {
                continue;
            }
            Object eachId = idOf(each, session);
            if (leftId != null && leftId.equals(eachId)) {
                return true;
            }
            if (leftId != null && leftId.equals(each)) {
                return true;
            }
            if (eachId != null && eachId.equals(left)) {
                return true;
            }
        }
        return false;
    }

    private static Object idOf(Object value, AbstractSession session) {
        ClassDescriptor descriptor = session.getDescriptor(value.getClass());
        if (descriptor == null) {
            return null;
        }
        try {
            return session.getId(value);
        } catch (RuntimeException unavailable) {
            return null;
        }
    }

    public List<Expression> getChildren() {
        return this.children;
    }

    /**
     * INTERNAL: Not to be confused with the public getField(String)
     * This returns a collection of all fields associated with this object. Really
     * only applies to query keys representing an object or to expression builders.
     *
     */
    @Override
    public List<DatabaseField> getFields() {
        return getBaseExpression().getFields();
    }

    /**
     * INTERNAL:
     */
    @Override
    public List<DatabaseField> getSelectionFields(ReadQuery query) {
        return getBaseExpression().getSelectionFields(query);
    }

    @Override
    public ExpressionOperator getOperator() {
        return operator;
    }

    public ExpressionOperator getPlatformOperator(DatabasePlatform platform) {
        if (platformOperator == null) {
            initializePlatformOperator(platform);
        }
        return platformOperator;
    }

    public Class<?> getResultType() {
        return resultType;
    }

    public boolean hasResultType() {
        return resultType != null;
    }

    /**
     * INTERNAL:
     */
    public void initializePlatformOperator(DatabasePlatform platform) {
        // First, check that the platform operator doesn't override the operator behavior
        platformOperator = platform.getOperator(this.operator.getSelector());
        if (platformOperator == null) {
            // If the platform doesn't specifically override, fallback on the internal operator
            // This operator should be either user-defined or one from ExpressionOperator.initializeInternalOperators.
            platformOperator = this.operator;
            if (platformOperator == null) {
                throw QueryException.invalidOperator(this.operator);
            }
        }
    }

    @Override
    public boolean isFunctionExpression() {
        return true;
    }

    /**
     * INTERNAL:
     * Return if the represents an object comparison.
     */
    protected boolean isObjectComparison() {
        int selector = this.operator.getSelector();
        if (((selector != ExpressionOperator.IsNull) && (selector != ExpressionOperator.NotNull)) || (this.children.size() != 1)) {
            if (((selector != ExpressionOperator.InSubQuery) && (selector != ExpressionOperator.NotInSubQuery))
                    || (this.children.size() != 2)) {
                return false;
            }
        }

        Expression base = getBaseExpression();
        //bug 384641 - check that directCollections are not treated as object comparisons
        return (base.isObjectExpression() && (!((ObjectExpression)base).isAttribute()) &&
                !((ObjectExpression)base).isDirectCollection() );
    }

    /**
     * INTERNAL:
     * For iterating using an inner class
     */
    @Override
    public void iterateOn(ExpressionIterator<?> iterator) {
        super.iterateOn(iterator);
        for (Iterator<Expression> iterator1 = this.children.iterator(); iterator1.hasNext();) {
            Expression child = iterator1.next();
            child.iterateOn(iterator);
        }
    }

    /**
     * INTERNAL:
     * Normalize into a structure that is printable.
     * Also compute printing information such as outer joins.
     * This checks for object isNull, notNull, in and notIn comparisons.
     */
    @Override
    public Expression normalize(ExpressionNormalizer normalizer) {
        //This method has no validation but we should still make the method call for consistency
        //bug # 2956674
        //validation is moved into normalize to ensure that expressions are valid before we attempt to work with them
        validateNode();
        if (this.children.isEmpty()) {
            return this;
        }

        // Ensure session has been set.
        ExpressionBuilder builder = getBuilder();
        if ((builder != null) && (builder.getSession() == null)) {
            builder.setSession(normalizer.getSession().getRootSession(null));
        }

        if (this.operator.getSelector() == ExpressionOperator.Count) {
            // Attempting to count an Entity and not an attribute.  Need to augment this expression.
            // This is normally normalized in ReportQuery, but can get to here in a having clause.
            prepareObjectAttributeCount(normalizer, null, null, null);
        }

        convertValueResultArguments();

        if (!isObjectComparison()) {
            for (int index = 0; index < this.children.size(); index++) {
                this.children.set(index, this.children.get(index).normalize(normalizer));
            }
            return this;
        } else {
            //if not normalizing we must still validate the corresponding node to make sure that they are valid
            //bug # 2956674
            for (int index = 0; index < this.children.size(); index++) {
                this.children.get(index).validateNode();
            }
        }

        // This code is executed only in the case of an is[not]Null, or [not]in on an
        // object attribute.
        ObjectExpression base = (ObjectExpression)getBaseExpression();

        // For cr2334, fix code so that normalize is first called on base expressions.
        // I.e. if base itself had a base expression this expression would not be normalized.
        if (base.getBaseExpression() != null) {
            base.getBaseExpression().normalize(normalizer);
        }

        // Check for IN with objects, "e IN (Select e2 from Employee e2)".
        if ((this.operator.getSelector() == ExpressionOperator.InSubQuery)
                || (this.operator.getSelector() == ExpressionOperator.NotInSubQuery)) {
            // Switch object comparison to compare on primary key.
            if (this.children.size() != 2) {
                throw QueryException.invalidExpression(this);
            }
            // Check if the left is for a 1-1 mapping, then optimize to compare on foreign key to avoid join.
            DatabaseMapping mapping = null;
            if (base.isQueryKeyExpression()) {
                mapping = base.getMapping();
            }
            List<DatabaseField> sourceFields = null;
            List<DatabaseField> targetFields = null;
            if ((mapping != null) && mapping.isOneToOneMapping()
                    && (!((OneToOneMapping)mapping).hasRelationTableMechanism())
                    && (!((OneToOneMapping)mapping).hasCustomSelectionQuery())) {
                base = (ObjectExpression)base.getBaseExpression();
                Map<DatabaseField, DatabaseField> targetToSourceKeyFields = ((OneToOneMapping)mapping).getTargetToSourceKeyFields();
                sourceFields = new ArrayList<>(targetToSourceKeyFields.size());
                targetFields = new ArrayList<>(targetToSourceKeyFields.size());
                for (Map.Entry<DatabaseField, DatabaseField> entry : targetToSourceKeyFields.entrySet()) {
                    sourceFields.add(entry.getValue());
                    targetFields.add(entry.getKey());
                }
            } else {
                mapping = null;
                sourceFields = base.getDescriptor().getPrimaryKeyFields();
                targetFields = sourceFields;
            }
            if (sourceFields.size() != 1) {
                base = (ObjectExpression)getBaseExpression();
                // For composite ids an exists and subselect is used.
                SubSelectExpression subSelectExp = (SubSelectExpression)this.children.get(1);
                ReportQuery subQuery = subSelectExp.getSubQuery();

                // some db (derby) require that in EXIST(SELECT...) subquery returns a single column
                subQuery.getItems().clear();
                subQuery.addItem("one", new ConstantExpression(1, subQuery.getExpressionBuilder()));

                Expression subSelectCriteria = subQuery.getSelectionCriteria();
                ExpressionBuilder subBuilder = subQuery.getExpressionBuilder();
                Expression newExp;
                // Any or Some
                if (this.operator.getSelector() == ExpressionOperator.InSubQuery) {
                    subSelectCriteria = subBuilder.equal(base).and(subSelectCriteria);
                } else {
                    subSelectCriteria = subBuilder.notEqual(base).and(subSelectCriteria);
                }
                subQuery.setSelectionCriteria(subSelectCriteria);
                newExp = builder.exists(subQuery);
                return newExp.normalize(normalizer);
            }
            Expression newBase = base.getField(sourceFields.get(0));
            setBaseExpression(newBase);
            this.children.set(0, newBase);
            Expression right = this.children.get(1);
            if (right.isSubSelectExpression()) {
                // Check for sub-select, need to replace sub-selects on object to select its id.
                ReportQuery query = ((SubSelectExpression)right).getSubQuery();
                if (query.getItems().size() != 1) {
                    throw QueryException.invalidExpression(this);
                }
                ReportItem item = query.getItems().get(0);
                item.setAttributeExpression(item.getAttributeExpression().getField(targetFields.get(0)));
            } else {
                throw QueryException.invalidExpression(this);
            }
            // Still need to normalize the children.
            for (int index = 0; index < this.children.size(); index++) {
                this.children.set(index, this.children.get(index).normalize(normalizer));
            }
            return this;
        }
        // else isNull/notNull

        Expression foreignKeyJoin = null;
        if (base.getMapping() == null) {
            // Is an expression builder, transform to a null primary key expression.
            foreignKeyJoin = base.getDescriptor().getObjectBuilder().buildPrimaryKeyExpressionFromKeys(null, getSession());
            foreignKeyJoin = foreignKeyJoin.rebuildOn(base);
        } else {
            // Switch to null foreign key comparison (i.e. get('c').isNull() to getField('C_ID').isNull()).
            // For bug 3105559 also must handle aggregates: get("period").isNull();
            foreignKeyJoin = base.getMapping().buildObjectJoinExpression(base, (Object)null, getSession());
        }

        if (this.operator.getSelector() == ExpressionOperator.NotNull) {
            foreignKeyJoin = foreignKeyJoin.not();
        }
        return foreignKeyJoin.normalize(normalizer);
    }

    /**
     * INTERNAL:
     * Used for cloning.
     */
    @Override
    protected void postCopyIn(Map<Expression, Expression> alreadyDone) {
        super.postCopyIn(alreadyDone);
        List<Expression> oldChildren = this.children;
        this.children = new ArrayList<>();
        for (int i = 0; i < oldChildren.size(); i++) {
            addChild((oldChildren.get(i).copiedVersionFrom(alreadyDone)));
        }
    }

    /**
     * INTERNAL:
     * Print SQL using the operator.
     */
    @Override
    public void printSQL(ExpressionSQLPrinter printer) {
        disableBindingIfAllArgumentsAreValues(printer);
        ExpressionOperator realOperator;
        realOperator = getPlatformOperator(printer.getPlatform());
        realOperator.printCollection(this.children, printer);
    }

    /**
     * INTERNAL:
     * If the platform requires dynamic SQL for functions and every argument of this
     * function is a parameter or a constant, disable binding for the whole query.
     * Such platforms (H2, HSQL, ...) cannot type a function whose arguments are all
     * untyped parameter markers, e.g. {@code COALESCE(?, ?)}.
     */
    protected void disableBindingIfAllArgumentsAreValues(ExpressionSQLPrinter printer) {
        if (printer.getPlatform().isDynamicSQLRequiredForFunctions() && !this.children.isEmpty()) {
            for (Expression child : this.children) {
                if (!(child.isParameterExpression() || child.isConstantExpression())) {
                    return;
                }
            }
            printer.getCall().setUsesBinding(false);
        }
    }

    /**
     * INTERNAL:
     * Print java for project class generation
     */
    @Override
    public void printJava(ExpressionJavaPrinter printer) {
        ExpressionOperator realOperator = getPlatformOperator(printer.getPlatform());
        realOperator.printJavaCollection(this.children, printer);
    }

    /**
     * INTERNAL:
     * This expression is built on a different base than the one we want. Rebuild it and
     * return the root of the new tree
     */
    @Override
    public Expression rebuildOn(Expression newBase) {
        Expression newLocalBase = getBaseExpression().rebuildOn(newBase);
        List<Expression> newChildren = new ArrayList<>(this.children.size());
        for (int i = 1; i < this.children.size(); i++) {// Skip the first one, since it's also the base
            newChildren.add(this.children.get(i).rebuildOn(newBase));
        }
        newLocalBase.setSelectIfOrderedBy(getBaseExpression().selectIfOrderedBy());
        FunctionExpression rebuilt = (FunctionExpression) newLocalBase.performOperator(this.operator, newChildren);
        rebuilt.setResultType(this.getResultType()); //copy over result type.
        return rebuilt;
    }

    /**
     * INTERNAL:
     * Search the tree for any expressions (like SubSelectExpressions) that have been
     * built using a builder that is not attached to the query.  This happens in case of an Exists
     * call using a new ExpressionBuilder().  This builder needs to be replaced with one from the query.
     */
    @Override
    public void resetPlaceHolderBuilder(ExpressionBuilder queryBuilder){
        getBaseExpression().resetPlaceHolderBuilder(queryBuilder);
        for (int i = this.children.size()-1; i > 0; i--) {// Skip the first one, since it's also the base
            this.children.get(i).resetPlaceHolderBuilder(queryBuilder);
        }
    }
    // Set the local base expression, ie the one on the other side of the operator
    // Most types will ignore this, since they don't need it.
    @Override
    public void setLocalBase(Expression exp) {
        Expression conversionBase = returnsArgument() ? conversionBase(exp) : null;
        if (conversionBase == null) {
            getBaseExpression().setLocalBase(exp);
            return;
        }
        for (int index = 0; index < this.children.size(); index++) {
            if (isResultArgument(index)) {
                Expression child = this.children.get(index);
                if (child.isValueExpression()) {
                    if (isNullConstant(child)) {
                        // A null constant as the base expression of the function keeps the master
                        // forwarding: when the platform binds literals the printer resolves the
                        // type of the bound null from the field of this attribute, printNull.
                        if (index == 0) {
                            wireConversionBase(index, child, conversionBase);
                        }
                    } else if (canWireValue(child, conversionBase)) {
                        wireConversionBase(index, child, conversionBase);
                    }
                } else if (child.isFunctionExpression() && ((FunctionExpression) child).returnsArgument()) {
                    // A nested CASE, COALESCE or NULLIF carries the mapping to its own result
                    // arguments. Another function, e.g. LENGTH, has arguments of its own type: the
                    // enclosing attribute must not reach them.
                    wireConversionBase(index, child, conversionBase);
                }
            }
        }
    }

    /**
     * INTERNAL:
     * Whether a value argument may be wired to convert through the given attribute: it must have a
     * value of its own and not be wired by its caller to a conversion of its own. A mapping whose
     * class is not known yet still accepts the wiring, it is repaired when normalizing the query,
     * where the mapping is resolvable: the database promotes numbers (1.5 != 1) and a converter of
     * a temporal attribute may modify the value of the application (#2982).
     */
    private static boolean canWireValue(Expression value, Expression conversionBase) {
        return value.isValueExpression() && !isNullConstant(value) && !hasExplicitConversionContext(value)
                && !temporalAttribute(conversionBase) && convertsFaithfully(conversionBase, value);
    }

    /**
     * INTERNAL:
     * Whether the value was wired by its caller to a conversion of its own: only the plain
     * ExpressionBuilder of the query carries no conversion, as in ArgumentListFunctionExpression,
     * which preserves an explicit context including a custom builder subclass (issue #2982). An
     * attribute mapping inferred from another argument must not replace it (review of PR #2850).
     */
    private static boolean hasExplicitConversionContext(Expression value) {
        Expression localBase = localBaseOf(value);
        return localBase != null && localBase.getClass() != ExpressionBuilder.class;
    }

    /**
     * INTERNAL:
     * Whether the value is used with a conversion of another attribute: the same constant or
     * parameter can be an operand of two comparisons (a Criteria expression reused in two
     * predicates), and a node cannot carry two conversions.
     */
    public static boolean convertsThroughAnotherAttribute(Expression value, Expression base) {
        Expression wired = conversionBase(localBaseOf(value));
        Expression attribute = conversionBase(base);
        return wired != null && attribute != null && wired != attribute;
    }

    /**
     * INTERNAL:
     * Wire a value or a nested CASE, COALESCE or NULLIF argument to convert through the attribute,
     * on a copy of the argument: the conversion belongs to this use of the expression, the node the
     * application shares must keep its own (review of PR #2850).
     */
    protected void wireConversionBase(int index, Expression argument, Expression conversionBase) {
        if (localBaseOf(argument) == conversionBase) {
            // Already wired to this attribute: normalizing the query again must not copy it twice.
            return;
        }
        Expression copy = copyForConversion(argument);
        if (copy instanceof ParameterExpression parameter) {
            parameter.setInferredFunctionBase(conversionBase);
        } else {
            copy.setLocalBase(conversionBase);
        }
        this.children.set(index, copy);
        if (this.conversionWired == null) {
            this.conversionWired = new HashSet<>(2);
        }
        this.conversionWired.add(index);
    }

    /**
     * INTERNAL:
     * Whether this function wired the argument at this position itself, so that it can undo the
     * wiring of a temporal attribute again; a context the caller or the Criteria builder supplied
     * is left alone.
     */
    private boolean isConversionWired(int index) {
        return this.conversionWired != null && this.conversionWired.contains(index);
    }

    /**
     * INTERNAL:
     * Return a copy of an argument of a CASE, COALESCE or NULLIF used with its own conversion: the
     * attributes and the builder it references are shared with it, they belong to the query, only
     * the values of this use are its own (review of PR #2850).
     */
    public static Expression copyForConversion(Expression argument) {
        Map<Expression, Expression> shared = new IdentityHashMap<>();
        Set<Expression> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        ExpressionBuilder builder = argument.getBuilder();
        if (builder != null) {
            shared.put(builder, builder);
            visited.add(builder);
        }
        shareQueryNodes(argument, shared, visited);
        return argument.copiedVersionFrom(shared);
    }

    /**
     * INTERNAL:
     * Collect the nodes of the query an expression references: a QueryKeyExpression or a
     * FieldExpression copied is another table reference, and a copied ExpressionBuilder is another
     * query, so the copy must keep them.
     */
    private static void shareQueryNodes(Expression expression, Map<Expression, Expression> shared, Set<Expression> visited) {
        if (expression == null || !visited.add(expression)) {
            return;
        }
        if (expression.isQueryKeyExpression() || expression.isFieldExpression() || expression.isExpressionBuilder()) {
            shared.put(expression, expression);
            return;
        }
        Expression localBase = localBaseOf(expression);
        if (localBase != null) {
            shareQueryNodes(localBase, shared, visited);
        }
        if (expression instanceof BaseExpression base) {
            shareQueryNodes(base.getBaseExpression(), shared, visited);
        }
        if (expression instanceof FunctionExpression function) {
            for (Expression child : function.getChildren()) {
                shareQueryNodes(child, shared, visited);
            }
        } else if (expression instanceof CompoundExpression compound) {
            shareQueryNodes(compound.getFirstChild(), shared, visited);
            shareQueryNodes(compound.getSecondChild(), shared, visited);
        }
    }

    /**
     * INTERNAL:
     * Whether this function wired the argument at this position itself, so that it can undo the
     * wiring when the mapping proves to convert the value unfaithfully; a context the caller or the
     * Criteria builder supplied is never undone.
     */


    /**
     * INTERNAL:
     * Return the attribute that converts a constant or parameter compared with or assigned to the given
     * expression: the expression itself if it is an attribute, the first attribute result argument if it is
     * a CASE, COALESCE or NULLIF function, otherwise null.
     * Only an attribute is ever used as a local base, so the local bases cannot form a cycle.
     */
    public static Expression conversionBase(Expression expression) {
        if (expression == null) {
            return null;
        }
        if (expression.isQueryKeyExpression() || expression.isFieldExpression()) {
            return expression;
        }
        if (expression.isFunctionExpression() && ((FunctionExpression) expression).returnsArgument()) {
            FunctionExpression function = (FunctionExpression) expression;
            for (int index = 0; index < function.children.size(); index++) {
                if (function.isResultArgument(index)) {
                    Expression base = conversionBase(function.children.get(index));
                    if (base != null) {
                        return base;
                    }
                }
            }
        }
        return null;
    }

    /**
     * INTERNAL:
     * Convert a constant or parameter result argument that is not converted through an attribute, like
     * the attribute result argument of the same function, e.g. the constant in COALESCE(e.status, Status.DONE)
     * or the parameter in CASE WHEN ... THEN e.status ELSE :status END.
     * Done when normalizing, as CASE and COALESCE arguments are added one at a time.
     */
    protected void convertValueResultArguments() {
        if (!returnsArgument()) {
            return;
        }
        Expression conversionBase = conversionBase(this);
        for (int index = 0; index < this.children.size(); index++) {
            Expression child = this.children.get(index);
            if (!isResultArgument(index)) {
                continue;
            }
            if (child.isValueExpression()) {
                if (isNullConstant(child)) {
                    continue;
                }
                Expression wiredBase = conversionBase(localBaseOf(child));
                if (wiredBase != null) {
                    // A wiring done while parsing, before the attribute class was known: undo it when
                    // the mapping truncates the number, the database promotes it instead (1.5 != 1),
                    // and undo the wiring of a temporal attribute, whose conversion must stay on the
                    // printing path that copies the value (#2982) - of an attribute the caller wired
                    // itself that wiring is kept, it is the conversion the caller asked for.
                    if (isConversionWired(index) && (!convertsFaithfully(wiredBase, child)
                            || temporalAttribute(wiredBase))) {
                        ExpressionBuilder builder = getBuilder();
                        if (builder != null) {
                            child.setLocalBase(builder);
                        }
                    }
                } else if (conversionBase != null && canWireValue(child, conversionBase)) {
                    wireConversionBase(index, child, conversionBase);
                }
            } else if (conversionBase != null && child.isFunctionExpression()
                    && ((FunctionExpression) child).returnsArgument() && conversionBase(child) == null) {
                // A nested CASE, COALESCE or NULLIF without an attribute result argument converts
                // through the attribute of the enclosing function, its setLocalBase carries the
                // mapping through its own result branches, e.g.
                // COALESCE(e.status, CASE WHEN ... THEN Status.DONE ELSE Status.PENDING END) = Status.DONE
                wireConversionBase(index, child, conversionBase);
            }
        }
    }

    private static Expression localBaseOf(Expression value) {
        if (value instanceof ConstantExpression constant) {
            return constant.getLocalBase();
        }
        if (value instanceof ParameterExpression parameter) {
            return parameter.getLocalBase();
        }
        return null;
    }

    /**
     * INTERNAL:
     * Whether the expression is a constant with no value: the parser completes a CASE
     * without an ELSE with one (issue #2948). It has no value to convert and must keep
     * its untyped local base: through an attribute the printer casts the NULL to the
     * field type of the attribute, which the database rejects when it differs from the
     * type of the result branches.
     */
    private static boolean isNullConstant(Expression value) {
        return value instanceof ConstantExpression constant && constant.getValue() == null;
    }

    /**
     * INTERNAL:
     * Whether the attribute is a temporal one. Its constants are not converted through
     * the mapping: the value of a java.util.Date is converted when the function is
     * printed, on a copy of the value (ArgumentListFunctionExpression) - a converter
     * may change a java.util.Date and must not modify the object of the application
     * (issue #2982).
     */
    private static boolean temporalAttribute(Expression conversionBase) {
        Class<?> attributeClass = attributeClass(conversionBase);
        return attributeClass != null && Date.class.isAssignableFrom(attributeClass);
    }

    /**
     * INTERNAL:
     * Whether a constant or parameter may be converted through the attribute a CASE, COALESCE or
     * NULLIF is compared with or assigned to without changing the result. The database promotes
     * numbers, so 1.5 is never equal to 1, while converting through the mapping of a number
     * attribute truncates the value: WHERE COALESCE(e.id, 0) = 1.5 must not bind 1.
     * Keep the mapping for a parameter, including its JDBC null type. Check numeric
     * promotion in ParameterExpression when the actual value is available.
     */
    static boolean convertsFaithfully(Expression conversionBase, Expression value) {
        if (value instanceof ConstantExpression constant) {
            return convertsFaithfully(conversionBase, constant.getValue());
        }
        return preservesNumericPromotion(conversionBase, valueClass(value));
    }

    /**
     * INTERNAL:
     * Whether the value may be converted through the attribute as above, its class is known.
     */
    static boolean convertsFaithfully(Expression conversionBase, Object value) {
        if (value instanceof Collection<?> values) {
            // A parameter bound to a collection is converted member by member, so the class of the
            // collection says nothing: COALESCE(e.id, 0) IN (1.5, 2.5) must not bind [1, 2].
            for (Object element : values) {
                if (!convertsFaithfully(conversionBase, element)) {
                    return false;
                }
            }
            return true;
        }
        return preservesNumericPromotion(conversionBase, value == null ? null : value.getClass());
    }

    private static boolean preservesNumericPromotion(Expression conversionBase, Class<?> valueClass) {
        Class<?> attributeClass = attributeClass(conversionBase);
        if (!isNumber(attributeClass) || valueClass == null) {
            return true;
        }
        if (!isNumber(valueClass)) {
            // A value of another type, e.g. an enum converted to its ordinal, is not a promotion issue.
            return true;
        }
        // The value reaches the mapping without losing its numeric content when its class is the
        // attribute class or a subclass of it - an Integer into a Number attribute with a converter
        // of its own (review of PR #2850); a wider or unrelated class, Double 1.5 into an Integer
        // attribute, is where the mapping would truncate what the database promotes.
        return boxedNumberClass(attributeClass).isAssignableFrom(valueClass);
    }

    private static Class<?> boxedNumberClass(Class<?> type) {
        if (type == int.class) {
            return Integer.class;
        }
        if (type == long.class) {
            return Long.class;
        }
        if (type == double.class) {
            return Double.class;
        }
        if (type == float.class) {
            return Float.class;
        }
        if (type == short.class) {
            return Short.class;
        }
        if (type == byte.class) {
            return Byte.class;
        }
        return type;
    }

    private static Class<?> attributeClass(Expression conversionBase) {
        if (conversionBase instanceof QueryKeyExpression queryKey) {
            ExpressionBuilder builder = queryKey.getBuilder();
            if (builder == null || builder.getSession() == null) {
                // The mapping is not resolvable until the query is prepared.
                return null;
            }
            DatabaseMapping mapping = queryKey.getMapping();
            return mapping == null ? null : mapping.getAttributeClassification();
        }
        if (conversionBase instanceof FieldExpression field) {
            return field.getField().getType();
        }
        return null;
    }

    private static Class<?> valueClass(Expression value) {
        if (value instanceof ConstantExpression constant && constant.getValue() != null) {
            return constant.getValue().getClass();
        }
        // ParameterExpression: the value type is only known when it is bound.
        return null;
    }

    private static boolean isNumber(Class<?> type) {
        if (type == null) {
            return false;
        }
        return type == int.class || type == long.class || type == double.class || type == float.class
                || type == short.class || type == byte.class || Number.class.isAssignableFrom(type);
    }

    /**
     * INTERNAL:
     * Whether the value of this function is one of its arguments (CASE, COALESCE, NULLIF), so a
     * constant or parameter argument must be converted like the expression the function is
     * compared with or assigned to.
     */
    public boolean returnsArgument() {
        if (this.operator == null) {
            return false;
        }
        return switch (this.operator.getSelector()) {
            case ExpressionOperator.Case, ExpressionOperator.CaseCondition,
                 ExpressionOperator.Coalesce, ExpressionOperator.NullIf -> true;
            default -> false;
        };
    }

    private boolean isResultArgument(int index) {
        int last = this.children.size() - 1;
        return switch (this.operator.getSelector()) {
            // CASE operand WHEN value THEN result ... ELSE result
            case ExpressionOperator.Case -> index > 0 && (index == last || index % 2 == 0);
            // CASE WHEN condition THEN result ... ELSE result
            case ExpressionOperator.CaseCondition -> index == last || index % 2 == 1;
            case ExpressionOperator.Coalesce -> true;
            // NULLIF(result, compared)
            case ExpressionOperator.NullIf -> index <= 1;
            default -> false;
        };
    }

    /**
     * INTERNAL:
     * Convert through the first result argument that is an attribute, e.g. the constant in
     * COALESCE(e.status, :p) = Status.DONE.
     */
    @Override
    public Object getFieldValue(Object value, AbstractSession session) {
        Expression conversionBase = returnsArgument() ? conversionBase(this) : null;
        if (conversionBase != null && !temporalAttribute(conversionBase) && convertsFaithfully(conversionBase, value)) {
            return conversionBase.getFieldValue(value, session);
        }
        return super.getFieldValue(value, session);
    }

    public void setOperator(ExpressionOperator theOperator) {
        operator = theOperator;
    }

    public void setResultType(Class<?> resultType) {
        this.resultType = resultType;
    }

    /**
     * INTERNAL:
     * Rebuild myself against the base, with the values of parameters supplied by the context
     * expression. This is used for transforming a standalone expression (e.g. the join criteria of a mapping)
     * into part of some larger expression. You normally would not call this directly, instead calling twist
     * See the comment there for more details"
     */
    @Override
    public Expression twistedForBaseAndContext(Expression newBase, Expression context, Expression oldBase) {
        if (this.children.isEmpty()) {
            return clone();
        }
        List<Expression> newChildren = new ArrayList<>(this.children.size());

        // For functions the base is the first child, we only want the arguments so start at the second.
        for (int index = 1; index < this.children.size(); index++) {
            newChildren.add(this.children.get(index).twistedForBaseAndContext(newBase, context, oldBase));
        }

        // Apply the function to the twisted old base.
        Expression oldBaseExp = this.children.get(0);
        FunctionExpression twisted = (FunctionExpression) oldBaseExp.twistedForBaseAndContext(newBase, context, oldBase)
                .performOperator(this.operator, newChildren);
        twisted.setResultType(this.getResultType());
        return twisted;
    }

    /**
     * INTERNAL:
     * Return the value for in memory comparison.
     * This is only valid for valueable expressions.
     */
    @Override
    public Object valueFromObject(Object object, AbstractSession session, AbstractRecord translationRow, int valueHolderPolicy, boolean isObjectUnregistered) {
        Object baseValue = getBaseExpression().valueFromObject(object, session, translationRow, valueHolderPolicy, isObjectUnregistered);
        List<Object> arguments = new ArrayList<>(this.children.size());
        for (int index = 1; index < this.children.size(); index++) {
            if (this.children.get(index) instanceof Expression) {
                arguments.add(this.children.get(index).valueFromObject(object, session, translationRow, valueHolderPolicy, isObjectUnregistered));
            } else {
                arguments.add(this.children.get(index));
            }
        }
        if (baseValue instanceof List<?> base) {// baseValue might be a vector, so the individual values must be extracted before applying the function call to them
            List<Object> baseVector = new ArrayList<>();
            for (Iterator<?> iterator = base.iterator(); iterator.hasNext();) {
                Object baseObject = iterator.next();
                if (baseObject == null) {
                    baseVector.add(null);
                } else {
                    baseVector.add(this.operator.applyFunction(baseObject, arguments));
                }
            }
            return baseVector;
        } else {
            // Do not apply functions to null, just leave as null.
            if (baseValue == null) {
                return null;
            } else {
                return this.operator.applyFunction(baseValue, arguments);
            }
        }
    }

    /**
     * INTERNAL:
     * Used to print a debug form of the expression tree.
     */
    @Override
    public void writeDescriptionOn(BufferedWriter writer) throws IOException {
        writer.write(operator.toString());
    }

    /**
     * INTERNAL: called from SQLSelectStatement.writeFieldsFromExpression(...)
     */
    @Override
    public void writeFields(ExpressionSQLPrinter printer, List<DatabaseField> newFields, SQLSelectStatement statement) {
        //print ", " before each selected field except the first one
        if (printer.isFirstElementPrinted()) {
            printer.printString(", ");
        } else {
            printer.setIsFirstElementPrinted(true);
        }

        if (getBaseExpression().isDataExpression()) {
            DatabaseField field = ((DataExpression)getBaseExpression()).getField();

            if (field == null) {
                // This means the select wants a *.
                field = new DatabaseField("*");
            } else {
                // Clone the field since we will change its type.
                field = field.clone();
            }

            // If the result type is set, use it.
            field.setSqlType(DatabaseField.NULL_SQL_TYPE);
            // Function metadata may vary with the bindings of each execution.
            field.setShouldCacheSqlType(false);
            if (hasResultType()) {
                field.setType(getResultType());
            } else {
                // If the function is anything but min or max, null out the
                // field type. The type will be calculated based on the
                // function.
                int selector = this.operator.getSelector();
                if (selector != ExpressionOperator.Maximum && selector != ExpressionOperator.Minimum) {
                    field.setType(null);
                }
            }

            newFields.add(field);
        } else {
            // This field is a complex function value so any name can be used.
            DatabaseField field = new DatabaseField("*");
            // If the result type is set, use it.
            field.setSqlType(DatabaseField.NULL_SQL_TYPE);
            field.setShouldCacheSqlType(false);
            field.setType(getResultType());
            newFields.add(field);
        }

        printSQL(printer);
    }

    /**
     * INTERNAL:
     * Used in SQL printing.
     */
    @Override
    public void writeSubexpressionsTo(BufferedWriter writer, int indent) throws IOException {
        if (baseExpression != null) {
            baseExpression.toString(writer, indent);
        }
    }

    /**
     * INTERNAL:
     * JPQL allows count([distinct] e), where e can be an object, not just a single field,
     * however the database only allows a single field, so object needs to be translated to a single field.
     * If the descriptor has a single pk, it is used, otherwise any pk is used if distinct, otherwise a subselect is used.
     * If the object was obtained through an outer join, then the subselect also will not work, so an error is thrown.
     */
    public void prepareObjectAttributeCount(ExpressionNormalizer normalizer, ReportItem item, ReportQuery query, Map<Expression, Expression> clonedExpressions) {
        // ** Note that any of the arguments may be null depending on the caller.
        if (getOperator().getSelector() == ExpressionOperator.Count) {
            Expression baseExp = getBaseExpression();
            boolean distinctUsed = false;
            if (baseExp.isFunctionExpression() && (baseExp.getOperator().getSelector() == ExpressionOperator.Distinct)) {
                distinctUsed = true;
                baseExp = ((FunctionExpression)baseExp).getBaseExpression();
            }
            boolean outerJoin = false;
            ClassDescriptor newDescriptor = null;
            AbstractSession session = null;
            if (query != null) {
                session = query.getSession();
            } else {
                session = normalizer.getSession();
            }
            if (baseExp.isQueryKeyExpression()) {
                // now need to find out if it is a direct to field or something else.
                ClassDescriptor descriptor = null;
                if (query == null) {
                    // Trigger aggregate descriptors to be resolved for ReportQuery.
                    // Unfortunately this ReadQuery is not visible from QueryKeyExpression,
                    // that would make the solution more simple.
                    descriptor = ((QueryKeyExpression) baseExp).getDescriptor(isAggregateReportQuery(normalizer));
                } else {
                    descriptor = query.getDescriptor();
                }
                DatabaseMapping mapping = baseExp.getLeafMapping(query, descriptor, session);
                if ((mapping != null) && !mapping.isAbstractDirectMapping()) {
                    outerJoin = ((QueryKeyExpression)baseExp).shouldUseOuterJoin();
                    if (mapping.isAggregateMapping()){
                        newDescriptor = mapping.getDescriptor();
                        baseExp = ((QueryKeyExpression)baseExp).getBaseExpression();
                    } else {
                        newDescriptor = mapping.getReferenceDescriptor();
                    }
                } else {
                    QueryKey queryKey = getLeafQueryKeyFor(query, baseExp, descriptor, session);
                    if ((queryKey != null) && queryKey.isForeignReferenceQueryKey()){
                        outerJoin = ((QueryKeyExpression) baseExp).shouldUseOuterJoin();
                        newDescriptor = session.getDescriptor(((ForeignReferenceQueryKey)queryKey).getReferenceClass());
                    }
                }
            } else if (baseExp.isExpressionBuilder()) {
                if (((ExpressionBuilder)baseExp).getQueryClass() == null) {
                    if (item != null && item.getResultType() == null) {
                        item.setResultType(CoreClassConstants.INTEGER);
                    }
                } else {
                    newDescriptor = session.getDescriptor(((ExpressionBuilder)baseExp).getQueryClass());
                }
            }

            if (newDescriptor != null) {
                // At this point we are committed to rewriting the query.
                if ((newDescriptor.getPrimaryKeyFields().size() == 1) || !distinctUsed) {
                    // case 1: single PK =>
                    // treat COUNT(entity) as COUNT(entity.pk)
                    Expression countArg = null;
                    if (newDescriptor.getPrimaryKeyFields().size() > 1 && !newDescriptor.getAdditionalAggregateCollectionKeyFields().isEmpty()) {
                        // count foreign key if primary is not specified like @ElementCollection with @Embeddable
                        countArg = baseExp.getField(newDescriptor.getAdditionalAggregateCollectionKeyFields().get(0));
                    } else {
                        countArg = baseExp.getField(newDescriptor.getPrimaryKeyFields().get(0));
                    }
                    if (distinctUsed) {
                        countArg = countArg.distinct();
                    }
                    setBaseExpression(countArg);
                    getChildren().set(0, countArg);
                } else if (((DatabasePlatform)session.getPlatform(newDescriptor.getJavaClass())).supportsCountDistinctWithMultipleFields()) {
                    // case 3, is database allows multiple fields, then just print them
                    // treat COUNT(distinct entity) as COUNT(distinct entity.pk1, entity.pk2)
                    List<Object> args = new ArrayList<>(newDescriptor.getPrimaryKeyFields().size());
                    Expression firstField = null;
                    for (DatabaseField field : newDescriptor.getPrimaryKeyFields()) {
                        if (firstField == null) {
                            firstField = baseExp.getField(field);
                        } else {
                            args.add(baseExp.getField(field));
                        }
                    }

                    ExpressionOperator anOperator = new ExpressionOperator();
                    anOperator.setType(ExpressionOperator.FunctionOperator);
                    List<String> v = new ArrayList<>(args.size());
                    v.add("DISTINCT ");
                    for (int index = 0; index < args.size(); index++) {
                        v.add(", ");
                    }
                    v.add("");
                    anOperator.printsAs(v);
                    anOperator.bePrefix();
                    anOperator.setNodeClass(ClassConstants.FunctionExpression_Class);
                    Expression distinctFunction = anOperator.expressionForArguments(firstField, args);

                    setBaseExpression(distinctFunction);
                    getChildren().set(0, distinctFunction);
                } else if (!outerJoin && (query != null)) {
                    // case 4: composite PK and DISTINCT, but no
                    // outer join => previous solution using
                    // COUNT(*) and EXISTS subquery
                    // TODO, this doesn't really work for most cases (joins, other things selected, group by),
                    // this should probably be removed and throw an error,
                    // or changed to just concat all the pks together.

                    // If this is a subselect baseExp is yet uncloned,
                    // and will miss out if moved now from items into a selection criteria.
                    if (clonedExpressions != null) {
                        if (clonedExpressions.get(baseExp.getBuilder()) != null) {
                            baseExp = baseExp.copiedVersionFrom(clonedExpressions);
                        } else {
                            baseExp = baseExp.rebuildOn(query.getExpressionBuilder());
                        }
                    }

                    // Now the reference class of the query needs to be reversed.
                    // See the bug description for an explanation.
                    ExpressionBuilder countBuilder = baseExp.getBuilder();
                    ExpressionBuilder outerBuilder ;

                    ReportQuery subSelect = new ReportQuery(query.getReferenceClass(), countBuilder);
                    query.getSession().getPlatform().retrieveFirstPrimaryKeyOrOne(subSelect);

                    // Make sure the outerBuilder does not appear on the left of the subselect.
                    // Putting a builder on the left is desirable to trigger an optimization.
                    if (query.getSelectionCriteria() != null) {
                        outerBuilder = new ExpressionBuilder(newDescriptor.getJavaClass());
                        query.setExpressionBuilder(outerBuilder);
                        subSelect.setSelectionCriteria(baseExp.equal(outerBuilder).and(query.getSelectionCriteria()));
                    } else {
                        outerBuilder = new ExpressionBuilder(newDescriptor.getJavaClass());
                        query.setExpressionBuilder(outerBuilder);
                        subSelect.setSelectionCriteria(baseExp.equal(outerBuilder));
                    }
                    query.setNonFetchJoinAttributeExpressions(null);
                    query.setSelectionCriteria(outerBuilder.exists(subSelect));
                    setBaseExpression(outerBuilder);
                    getChildren().set(0, outerBuilder);
                    query.setReferenceClass(newDescriptor.getJavaClass());
                    query.changeDescriptor(session);
                } else {
                    // case 4: composite PK, DISTINCT, outer join =>
                    // not supported, throw exception
                    DatabaseQuery reportQuery = query;
                    if (query == null) {
                        reportQuery = normalizer.getStatement().getQuery();
                    }
                    throw QueryException.distinctCountOnOuterJoinedCompositePK(newDescriptor, reportQuery);
                }
            }
        }
    }

    // Check whether ReadQuery in the ExpressionNormalizer is ReportQuery
    // and contains an aggregate descriptor.
    private static boolean isAggregateReportQuery(ExpressionNormalizer normalizer) {
        ReadQuery normalizerQuery = normalizer.getStatement() != null
                ? normalizer.getStatement().getQuery()
                : null;
        return normalizerQuery != null && normalizerQuery.isReportQuery()
                && normalizerQuery.getDescriptor().isAggregateDescriptor();
    }

    /**
     * INTERNAL:
     * Lookup the query key for this item.
     * If an aggregate of foreign mapping is found it is traversed.
     */
    protected QueryKey getLeafQueryKeyFor(DatabaseQuery query, Expression expression, ClassDescriptor rootDescriptor, AbstractSession session) throws QueryException {
        // Check for database field expressions or place holder
        if ((expression == null) || (expression.isFieldExpression())) {
            return null;
        }

        if (!(expression.isQueryKeyExpression())) {
            return null;
        }

        QueryKeyExpression qkExpression = (QueryKeyExpression)expression;
        Expression baseExpression = qkExpression.getBaseExpression();

        ClassDescriptor descriptor = baseExpression.getLeafDescriptor(query, rootDescriptor, session);
        return descriptor.getQueryKeyNamed(qkExpression.getName());
    }

    protected DatabaseMapping getMappingOfFirstPrimaryKey(ClassDescriptor descriptor) {
        if (descriptor != null) {
            for (Iterator<DatabaseMapping> i = descriptor.getMappings().iterator(); i.hasNext(); ) {
                DatabaseMapping m = i.next();
                if (m.isPrimaryKeyMapping()) {
                    return m;
                }
            }
        }
        return null;
    }

    /**
     * INTERNAL:
     * Lookup the mapping for this item by traversing its expression recursively.
     */
    @Override
    public DatabaseMapping getLeafMapping(DatabaseQuery query, ClassDescriptor rootDescriptor, AbstractSession session) {
        int selector = this.operator.getSelector();

        //MAX and MIN functions require mappings for their result value. See JPA 2.1; section 4.8.5
        if (this.baseExpression != null && ((selector == ExpressionOperator.Maximum) || (selector == ExpressionOperator.Minimum))) {
            return this.baseExpression.getLeafMapping(query, rootDescriptor, session);
        }
        return super.getLeafMapping(query, rootDescriptor, session);
    }
}
