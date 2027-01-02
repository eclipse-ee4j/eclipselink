/*
 * Copyright (c) 2026, 2027 Contributors to the Eclipse Foundation. All rights reserved.
 * Copyright (c) 1998, 2026 Oracle and/or its affiliates. All rights reserved.
 * Copyright (c) 2019 IBM Corporation. All rights reserved.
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
package org.eclipse.persistence.internal.queries;

import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.exceptions.QueryException;
import org.eclipse.persistence.expressions.Expression;
import org.eclipse.persistence.expressions.ExpressionBuilder;
import org.eclipse.persistence.internal.expressions.FieldExpression;
import org.eclipse.persistence.internal.expressions.FunctionExpression;
import org.eclipse.persistence.internal.expressions.QueryKeyExpression;
import org.eclipse.persistence.internal.expressions.ResultArgumentMapping;
import org.eclipse.persistence.internal.helper.DatabaseField;
import org.eclipse.persistence.mappings.DatabaseMapping;
import org.eclipse.persistence.queries.LoadGroup;
import org.eclipse.persistence.queries.ReportQuery;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * <b>Purpose</b>: represents an item requested (i.e. field for SELECT)
 *
 * @author Doug Clarke
 * @since 2.0
 */
public class ReportItem implements Cloneable, java.io.Serializable {

    private static final long serialVersionUID = 2972591802840434365L;

    /** Expression (partial) describing the attribute wanted */
    protected Expression attributeExpression;

    /** Name given for item, can be used to retrieve value from result. Useful if same field retrieved multiple times */
    protected String name;

    /** The result variable of a JPQL select item, null if there is none. The name is never null, it may be generated. */
    private String alias;

    /** The number of items which the JPQL ID function added for a key, set at the first one of them. */
    private int keyItemCount;

    /** The entity of the key, set together with the number of its items. */
    private ClassDescriptor keyDescriptor;

    /** Mapping which relates field to attribute, used to convert value and determine reference descriptor */
    protected DatabaseMapping mapping;

    /** Descriptor for object result that is not based on an expression */
    protected ClassDescriptor descriptor;

    /** Result type for this report item. */
    protected Class<?> resultType;
    /** Stores the Join information for this item */
    protected JoinedAttributeManager joinedAttributeManager;

    /** Relationships to load after ordinary object materialization. */
    protected LoadGroup loadGroup;

    /** Stores the row index for this item, given multiple results and joins */
    protected int resultIndex;

    /** Additional columns selected for the relationships of an aggregate projection. */
    private int aggregateOwnerFieldCount;

    public ReportItem() {
        super();
    }

    public ReportItem(String name, Expression attributeExpression) {
        this();
        this.name = name;
        this.attributeExpression = attributeExpression;
    }

    @Override
    public Object clone(){
        try{
            ReportItem clone = (ReportItem) super.clone();
            if (this.loadGroup != null) {
                clone.loadGroup = this.loadGroup.clone();
            }
            return clone;
        } catch (CloneNotSupportedException e) {
            return null;
        }
    }

    public Expression getAttributeExpression() {
        return attributeExpression;
    }

    public void setAttributeExpression(Expression attributeExpression) {
        this.attributeExpression = attributeExpression;
    }

    public ClassDescriptor getDescriptor(){
        return this.descriptor;
    }

    /**
     * INTERNAL:
     * Set the list of expressions that represent elements that are joined because of their
     * mapping for this query.
     */
    public JoinedAttributeManager getJoinedAttributeManager() {
        if (this.joinedAttributeManager == null) {
            this.joinedAttributeManager = new JoinedAttributeManager();
        }
        return this.joinedAttributeManager;
    }

    public JoinedAttributeManager getJoinedAttributeManagerInternal(){
        return joinedAttributeManager;
    }

    /** INTERNAL: Return the optional graph to load before this result is consumed. */
    public LoadGroup getLoadGroup() {
        return this.loadGroup;
    }

    /** INTERNAL: Set the graph to load relative to this selected item. */
    public void setLoadGroup(LoadGroup loadGroup) {
        this.loadGroup = loadGroup;
    }

    /**
     * INTERNAL:
     * Return if any attributes are joined.
     * To avoid the initialization of the JoinedAttributeManager this should be first checked before accessing.
     */
    public boolean hasJoining() {
        return this.joinedAttributeManager != null;
    }

    public DatabaseMapping getMapping() {
        return mapping;
    }

    /**
     * A relationship in a projected aggregate may need the owner's keys to read its target.
     * Select those fields alongside this occurrence, using its own table alias.
     */
    boolean addAggregateOwnerFields(QueryKeyExpression expression, List<Object> fields, boolean selectOwnerFields) {
        if (!selectOwnerFields) {
            aggregateOwnerFieldCount = 0;
            return false;
        }
        Set<DatabaseField> keys = new LinkedHashSet<>();
        collectOwnerFields(mapping.getReferenceDescriptor(), keys);
        keys.removeAll(mapping.getFields());
        for (DatabaseField key : keys) {
            fields.add(new FieldExpression(key, expression.getBaseExpression()));
        }
        aggregateOwnerFieldCount = keys.size();
        return !keys.isEmpty();
    }

    private static void collectOwnerFields(ClassDescriptor descriptor, Set<DatabaseField> keys) {
        for (DatabaseMapping attribute : descriptor.getMappings()) {
            if (attribute.isForeignReferenceMapping()) {
                attribute.collectQueryParameters(keys);
            } else if (attribute.isAggregateObjectMapping()) {
                collectOwnerFields(attribute.getReferenceDescriptor(), keys);
            }
        }
    }

    /** Width of the aggregate's row, including its relationship source keys. */
    public int getAggregateSelectionSize() {
        return mapping.getFields().size() + aggregateOwnerFieldCount;
    }

    public String getName() {
        return name;
    }

    /** INTERNAL: Return the result variable of a JPQL select item, null if there is none. */
    public String getAlias() {
        return alias;
    }

    /** INTERNAL: Set the result variable of a JPQL select item. */
    public void setAlias(String alias) {
        this.alias = alias;
    }

    /** INTERNAL: Return how many items, starting with this one, are the key of a JPQL ID function, or 0. */
    public int getKeyItemCount() {
        return keyItemCount;
    }

    /** INTERNAL: Return the entity of the key which starts with this item, null if there is none. */
    public ClassDescriptor getKeyDescriptor() {
        return keyDescriptor;
    }

    /** INTERNAL: Mark this item as the first one of the key which a JPQL ID function selects. */
    public void setKey(ClassDescriptor keyDescriptor, int keyItemCount) {
        this.keyDescriptor = keyDescriptor;
        this.keyItemCount = keyItemCount;
    }

    public int getResultIndex() {
        return resultIndex;
    }

    public Class<?> getResultType() {
        return resultType;
    }

    /**
     * INTERNAL:
     * Looks up mapping for attribute during preExecute of ReportQuery
     */
    public void initialize(ReportQuery query) throws QueryException {
        if (this.mapping == null) {
            if (this.attributeExpression != null) {
                DatabaseMapping mapping = this.attributeExpression.getLeafMapping(query, query.getDescriptor(), query.getSession());
                if (mapping == null) {
                    //TODO: This feels like it should be set earlier during ReportItemBuild.visit. Should investigate.
                    if (this.attributeExpression.isExpressionBuilder()) {
                        Class<?> resultClass = ((ExpressionBuilder)this.attributeExpression).getQueryClass();
                        if (resultClass == null) {
                            resultClass = query.getReferenceClass();
                            ((ExpressionBuilder)this.attributeExpression).setQueryClass(resultClass);
                        }
                        setDescriptor(query.getSession().getDescriptor(resultClass));
                        if (getDescriptor().hasInheritance()) {
                            ((ExpressionBuilder)this.attributeExpression).setShouldUseOuterJoinForMultitableInheritance(true);
                        }
                    }
                } else {
                    if (mapping.isAbstractDirectMapping() || this.attributeExpression.isMapEntryExpression() || mapping.isAggregateObjectMapping() || mapping.isDirectCollectionMapping()){
                            setMapping(mapping);
                    //Bug4942640  Widen the check to support collection mapping too
                    } else if (mapping.isForeignReferenceMapping()) {
                        // DirectCollectionMapping doesn't have reference descriptor
                        if(mapping.getReferenceDescriptor() != null) {
                            setDescriptor(mapping.getReferenceDescriptor());
                            if (getDescriptor().hasInheritance()){
                                ((QueryKeyExpression)this.attributeExpression).setShouldUseOuterJoinForMultitableInheritance(true);
                            }
                        }
                    } else {
                        throw QueryException.invalidExpressionForQueryItem(this.attributeExpression, query);
                    }
                }
                if (hasJoining()) {
                    this.joinedAttributeManager.setDescriptor(this.descriptor);
                    this.joinedAttributeManager.setBaseQuery(query);
                }
                if (getAttributeExpression() != null){
                    if (getAttributeExpression().getBuilder().wasQueryClassSetInternally()){
                        //rebuild if class was not set by user this ensures the query has the same base
                        this.attributeExpression = this.attributeExpression.rebuildOn(query.getExpressionBuilder());
                    }
                    Class<?> columnType = ResultArgumentMapping.converterInputType(this.mapping);
                    if (columnType != null && this.attributeExpression.isFunctionExpression()) {
                        // Read the value with the type the converter expects, not with the type of the attribute
                        ((FunctionExpression) this.attributeExpression).setResultType(columnType);
                    }
                    if (hasJoining()) {
                        this.joinedAttributeManager.setBaseExpressionBuilder(this.attributeExpression.getBuilder());
                    }
                } else if (hasJoining()) {
                    this.joinedAttributeManager.setBaseExpressionBuilder(query.getExpressionBuilder());
                }
                if (hasJoining()) {
                    this.joinedAttributeManager.prepareJoinExpressions(query.getSession());
                    this.joinedAttributeManager.processJoinedMappings(query.getSession());
                    this.joinedAttributeManager.computeJoiningMappingQueries(query.getSession());
                }
            }
        }
    }

    public boolean isConstructorItem(){
        return false;
    }

    public void setDescriptor(ClassDescriptor descriptor){
        this.descriptor = descriptor;
    }


    public void setJoinedAttributeManager(JoinedAttributeManager joinManager){
        this.joinedAttributeManager = joinManager;
    }

    public void setMapping(DatabaseMapping mapping) {
        this.mapping = mapping;
    }

    public void setResultIndex(int resultIndex) {
        this.resultIndex = resultIndex;
        if (hasJoining()) {
            getJoinedAttributeManager().setParentResultIndex(resultIndex);
        }
    }

    public void setResultType(Class<?> resultType) {
        this.resultType = resultType;

        // Set it on the attribute expression as well if it is a function.
        if (getAttributeExpression()!=null && getAttributeExpression().isFunctionExpression()) {
            ((FunctionExpression) getAttributeExpression()).setResultType(resultType);
        }
    }

    @Override
    public String toString() {
        return "ReportQueryItem(" + getName() + " -> " + getAttributeExpression() + ")";
    }
}
