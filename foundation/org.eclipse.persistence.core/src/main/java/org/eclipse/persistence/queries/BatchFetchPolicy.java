/*
 * Copyright (c) 2026, 2027 Contributors to the Eclipse Foundation. All rights reserved.
 * Copyright (c) 2011, 2024 Oracle and/or its affiliates. All rights reserved.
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
//     James Sutherland - initial API and implementation
//     12/14/2026: Doug Clarke
//       - #3162, #3147: Read a to-many fetch join apart from a hierarchical or paginated query (developed with AI assistance)
package org.eclipse.persistence.queries;

import org.eclipse.persistence.annotations.BatchFetchType;
import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.expressions.Expression;
import org.eclipse.persistence.internal.expressions.QueryKeyExpression;
import org.eclipse.persistence.internal.queries.DetachedArguments;
import org.eclipse.persistence.internal.queries.ReportItem;
import org.eclipse.persistence.internal.queries.ReportItemRows;
import org.eclipse.persistence.internal.sessions.AbstractRecord;
import org.eclipse.persistence.mappings.DatabaseMapping;

import java.io.Serializable;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * BatchFetchPolicy defines batch reading configuration.
 *
 * @see org.eclipse.persistence.queries.ObjectLevelReadQuery#setBatchFetchPolicy(BatchFetchPolicy)
 * @author James Sutherland
 */
public class BatchFetchPolicy implements Serializable, Cloneable {
    private static final long serialVersionUID = 3163373303825174025L;

    /** Define the type of batch fetching to use. */
    protected BatchFetchType type;
    /** Define the batch size for IN style batch fetching. */
    protected int size = 500;
    /** Define the attributes to be batch fetched. */
    protected List<Expression> attributeExpressions;
    /** Define the mapping to be batch fetched (from mapping settings). */
    protected List<DatabaseMapping> batchedMappings;
    /** PERF: Used internally to store the prepared mapping queries. */
    protected transient Map<DatabaseMapping, ReadQuery> mappingQueries;
    /** PERF: Cache the local batch read attribute names. */
    protected List<String> attributes;
    /** Stores temporary list of rows from parent batch query per batched mapping. */
    protected transient Map<Object, List<AbstractRecord>> dataResults;
    /** Complete rows in each mapping's layout, independent of batch consumption. */
    private transient Map<DatabaseMapping, List<AbstractRecord>> mappingDataResults;
    /** PERF: Stores the rows of a report query limited to the fields of a report item, to build them once per item. */
    private transient Map<ReportItem, ReportItemRows> reportItemRows;
    /** Stores temporary map of batched objects (this queries results). */
    protected transient Map<Object, Object> batchObjects;
    /** The part of the executed query which its batch value holders need, without the session of the query. */
    private transient ObjectLevelReadQuery valueHolderQuery;
    /** The arguments of the executed query, weak because entities among them reference the unit of work. */
    private transient WeakReference<AbstractRecord> valueHolderArguments;
    /** The fetch joins which the query left out of its statement, and reads in batches instead. */
    private List<Expression> separatedJoins;
    /** The type to restore when the fetch joins return to the statement. */
    private BatchFetchType replacedType;
    /** Whether the query had no policy before its fetch joins were added. */
    private boolean isForSeparatedJoinsOnly;

    public BatchFetchPolicy() {
        this(BatchFetchType.JOIN);
    }

    public BatchFetchPolicy(BatchFetchType type) {
        this.type = type;
        this.dataResults = new HashMap<>();
        this.dataResults.put(this, new ArrayList<>());
    }

    @Override
    public BatchFetchPolicy clone() {
        BatchFetchPolicy clone = null;
        try {
            clone = (BatchFetchPolicy)super.clone();
        } catch (CloneNotSupportedException error) {
            throw new InternalError(error.getMessage());
        }

        Map<Object, List<AbstractRecord>> dataResults = new HashMap<>();
        if (this.dataResults != null && this.dataResults.containsKey(this)) {
            List<AbstractRecord> list = new ArrayList<>(this.dataResults.get(this));
            dataResults.put(clone, list);
        }
        clone.setDataResults(dataResults);
        clone.valueHolderQuery = null;
        clone.valueHolderArguments = null;
        if(this.attributeExpressions != null) {
            clone.attributeExpressions = new ArrayList<>(this.attributeExpressions);
        }
        return clone;
    }

    /**
     * INTERNAL:
     * Return the query for the batch value holders created by an execution of the given query, which uses this policy.
     * The value holders can be stored in the shared cache, so they must not reference the executed query:
     * it references the unit of work or client session that executed it, and so do entities given as arguments.
     * All value holders of an execution share the returned query, and it shares this policy with the executed query,
     * because a cursor adds rows to the policy while it is read.
     */
    public ObjectLevelReadQuery getValueHolderQuery(ObjectLevelReadQuery query) {
        ObjectLevelReadQuery result = this.valueHolderQuery;
        AbstractRecord arguments = query.getTranslationRow();
        if (result == null || (this.valueHolderArguments == null ? null : this.valueHolderArguments.get()) != arguments) {
            result = new ReadAllQuery(query.getReferenceClass());
            result.setDescriptor(query.getDescriptor());
            result.setQueryId(query.getQueryId());
            result.setTranslationRow(DetachedArguments.detach(arguments, query.getSelectionCriteria(), query.getSession()));
            result.setBatchFetchPolicy(this);
            this.valueHolderArguments = arguments == null ? null : new WeakReference<>(arguments);
            this.valueHolderQuery = result;
        }
        result.inheritRefreshSource(query);
        return result;
    }

    /**
     * Return if using the IN fetch type.
     */
    public boolean isIN() {
        return this.type == BatchFetchType.IN;
    }

    /**
     * Return if using the JOIN fetch type.
     */
    public boolean isJOIN() {
        return this.type == BatchFetchType.JOIN;
    }

    /**
     * Return if using the EXISTS fetch type.
     */
    public boolean isEXISTS() {
        return this.type == BatchFetchType.EXISTS;
    }

    /**
     * Return the batch fetch type, (JOIN, IN, EXISTS).
     */
    public BatchFetchType getType() {
        return type;
    }

    /**
     * Set the batch fetch type, (JOIN, IN, EXISTS).
     */
    public void setType(BatchFetchType type) {
        this.type = type;
    }

    /**
     * Return the batch fetch size.
     */
    public int getSize() {
        return size;
    }

    /**
     * Set the batch fetch size.
     */
    public void setSize(int size) {
        this.size = size;
    }

    /**
     * INTERNAL:
     * PERF: Return the internally stored prepared mapping queries.
     */
    public Map<DatabaseMapping, ReadQuery> getMappingQueries() {
        return mappingQueries;
    }

    /**
     * INTERNAL:
     * PERF: Set the internally stored prepared mapping queries.
     */
    public void setMappingQueries(Map<DatabaseMapping, ReadQuery> mappingQueries) {
        this.mappingQueries = mappingQueries;
    }

    /**
     * INTERNAL:
     * PERF: Return the cached local (only) batch read attribute names.
     */
    public List<String> getAttributes() {
        return attributes;
    }

    /**
     * INTERNAL:
     * PERF: Set the cached local (only) batch read attribute names.
     */
    public void setAttributes(List<String> attributes) {
        this.attributes = attributes;
    }

    public void setAttributeExpressions(List<Expression> attributeExpressions) {
        this.attributeExpressions = attributeExpressions;
    }

    /**
     * INTERNAL:
     * Return all attributes specified for batch reading.
     */
    public List<Expression> getAttributeExpressions() {
        if (this.attributeExpressions == null) {
            this.attributeExpressions = new ArrayList<>();
        }
        return this.attributeExpressions;
    }

    /**
     * INTERNAL:
     * Also read the given fetch joins in batches, until {@link #removeSeparatedJoins()}.
     */
    void addSeparatedJoins(List<Expression> joins, BatchFetchType replacedType, boolean isNewPolicy) {
        List<Expression> expressions = new ArrayList<>(getAttributeExpressions());
        expressions.addAll(joins);
        this.attributeExpressions = expressions;
        this.separatedJoins = joins;
        this.replacedType = replacedType;
        this.isForSeparatedJoinsOnly = isNewPolicy;
    }

    /**
     * INTERNAL:
     * Remove the fetch joins added by {@link #addSeparatedJoins}, and return whether the policy was created for them.
     */
    boolean removeSeparatedJoins() {
        if (this.separatedJoins == null) {
            return false;
        }
        List<Expression> expressions = new ArrayList<>(getAttributeExpressions());
        for (Expression join : this.separatedJoins) {
            expressions.removeIf(expression -> expression == join);
        }
        this.attributeExpressions = expressions;
        this.attributes = null;
        this.separatedJoins = null;
        if (this.replacedType != null) {
            this.type = this.replacedType;
            this.replacedType = null;
        }
        return this.isForSeparatedJoinsOnly;
    }

    /**
     * INTERNAL:
     * Detach the expressions of a cloned policy using the query's copy map.
     */
    void copyExpressions(Map<Expression, Expression> alreadyDone) {
        this.attributeExpressions = copyExpressions(this.attributeExpressions, alreadyDone);
        this.separatedJoins = copyExpressions(this.separatedJoins, alreadyDone);
    }

    private static List<Expression> copyExpressions(List<Expression> expressions, Map<Expression, Expression> alreadyDone) {
        if (expressions == null) {
            return null;
        }
        List<Expression> copies = new ArrayList<>(expressions.size());
        for (Expression expression : expressions) {
            copies.add(expression.copiedVersionFrom(alreadyDone));
        }
        return copies;
    }

    /**
     * INTERNAL:
     * Return true is this query has batching
     */
    public boolean hasAttributes() {
        return (this.attributeExpressions != null) && (!this.attributeExpressions.isEmpty())
                    || (this.batchedMappings != null);
    }

    /**
     * INTERNAL:
     * Return any mappings that are always batched.
     */
    public List<DatabaseMapping> getBatchedMappings() {
        return batchedMappings;
    }

    /**
     * INTERNAL:
     * Set any mappings that are always batched.
     */
    public void setBatchedMappings(List<DatabaseMapping> batchedMappings) {
        this.batchedMappings = batchedMappings;
    }

    /**
     * INTERNAL:
     * Return if the attribute is specified for batch reading.
     */
    public boolean isAttributeBatchRead(String attributeName) {
        if (this.attributeExpressions == null) {
            return false;
        }
        List<Expression> batchReadAttributeExpressions = this.attributeExpressions;
        int size = batchReadAttributeExpressions.size();
        for (int index = 0; index < size; index++) {
            QueryKeyExpression expression = (QueryKeyExpression)batchReadAttributeExpressions.get(index);
            while (!expression.getBaseExpression().isExpressionBuilder()) {
                expression = (QueryKeyExpression)expression.getBaseExpression();
            }
            if (expression.getName().equals(attributeName)) {
                return true;
            }
        }
        return false;
    }

    /**
     * INTERNAL:
     * Return if the attribute is specified for batch reading.
     */
    public boolean isAttributeBatchRead(ClassDescriptor mappingDescriptor, String attributeName) {
        if (this.attributeExpressions == null) {
            return false;
        }
        if (this.attributes != null) {
            return this.attributes.contains(attributeName);
        }
        return isAttributeBatchRead(attributeName);
    }

    /**
     * INTERNAL:
     * Add the row to the set of data results.
     * This is used for IN batching in batches.
     */
    public void addDataResults(AbstractRecord row) {
        for (Map.Entry<Object, List<AbstractRecord>> entry : this.dataResults.entrySet()) {
            // Report mappings receive their trimmed rows when the report item is built.
            if (this.mappingDataResults == null || !this.mappingDataResults.containsKey(entry.getKey())) {
                entry.getValue().add(row);
            }
        }
    }

    /**
     * INTERNAL:
     * Supply complete rows in a mapping-specific layout, before any batch consumes them.
     * Report items sharing a mapping append their own rows, as do successive cursor results.
     * Keep separate list containers so cursor additions and remaining-row updates cannot
     * modify the complete rows needed by another UnitOfWork.
     */
    public void setAllDataResults(DatabaseMapping mapping, List<AbstractRecord> rows, boolean append) {
        if (this.mappingDataResults == null) {
            this.mappingDataResults = new HashMap<>();
        }
        List<AbstractRecord> allRows = this.mappingDataResults.get(mapping);
        if (append && allRows != null) {
            allRows.addAll(rows);
            this.dataResults.get(mapping).addAll(rows);
        } else {
            this.mappingDataResults.put(mapping, new ArrayList<>(rows));
            this.dataResults.put(mapping, new ArrayList<>(rows));
        }
    }

    /**
     * INTERNAL:
     * Return all source rows, including consumed batches, in the mapping's row layout.
     */
    public List<AbstractRecord> getAllDataResults(DatabaseMapping mapping) {
        List<AbstractRecord> rows = this.mappingDataResults == null ? null : this.mappingDataResults.get(mapping);
        return rows == null ? getAllDataResults() : rows;
    }

    /**
     * INTERNAL:
     * Return the remaining data results for the mapping.
     * This is used for IN batching in batches.
     */
    public List<AbstractRecord> getDataResults(DatabaseMapping mapping) {
        List<AbstractRecord> result = this.dataResults.get(mapping);
        if (result == null) {
            result = this.dataResults.get(this);
            this.dataResults.put(mapping, result);
        }
        return result;
    }

    /**
     * INTERNAL:
     * Set the remaining data results for the mapping.
     * This is used for IN batching in batches.
     */
    public void setDataResults(DatabaseMapping mapping, List<AbstractRecord> rows) {
        this.dataResults.put(mapping, rows);
    }

    /**
     * INTERNAL:
     * Return the rows of the report query limited to the fields of the report item, null if not built yet.
     * This is used for IN batching in report queries.
     */
    public ReportItemRows getReportItemRows(ReportItem item) {
        if (this.reportItemRows == null) {
            return null;
        }
        return this.reportItemRows.get(item);
    }

    /**
     * INTERNAL:
     * Set the rows of the report query limited to the fields of the report item.
     * This is used for IN batching in report queries.
     */
    public void setReportItemRows(ReportItem item, ReportItemRows rows) {
        if (this.reportItemRows == null) {
            this.reportItemRows = new HashMap<>();
        }
        this.reportItemRows.put(item, rows);
    }

    /**
     * INTERNAL:
     * Set the rows to the set of data results for each mapping.
     * This is used for IN batching in batches.
     */
    public void setDataResults(List<AbstractRecord> rows) {
        this.dataResults = new HashMap<>();
        this.dataResults.put(this, rows);
        this.mappingDataResults = null;
        this.reportItemRows = null;
    }

    /**
     * INTERNAL:
     * Return temporary list of rows from parent batch query per batched mapping.
     * This is used for IN batching in batches.
     */
    public List<AbstractRecord> getAllDataResults() {
        return this.dataResults.get(this);
    }

    /**
     * INTERNAL:
     * Return temporary list of rows from parent batch query per batched mapping.
     * This is used for IN batching in batches.
     */
    public Map<Object, List<AbstractRecord>> getDataResults() {
        return this.dataResults;
    }

    /**
     * INTERNAL:
     * Set temporary list of rows from parent batch query per batched mapping.
     * This is used for IN batching in batches.
     */
    public void setDataResults(Map<Object, List<AbstractRecord>> dataResults) {
        this.dataResults = dataResults;
        this.mappingDataResults = null;
        this.reportItemRows = null;
    }

    /**
     * INTERNAL:
     * Return temporary map of batched objects.
     */
    public Map<Object, Object> getBatchObjects() {
        return batchObjects;
    }

    /**
     * INTERNAL:
     * Set temporary map of batched objects.
     */
    public void setBatchObjects(Map<Object, Object> batchObjects) {
        this.batchObjects = batchObjects;
    }
}
