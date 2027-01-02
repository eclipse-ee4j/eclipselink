/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation. All rights reserved.
 * Copyright (c) 1998, 2026 Oracle and/or its affiliates. All rights reserved.
 * Copyright (c) 1998, 2025 IBM and/or its affiliates. All rights reserved.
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
//     Thomas Spiegl - fix for bug 324406
//     10/15/2010-2.2 Guy Pelletier
//       - 322008: Improve usability of additional criteria applied to queries at the session/EM
//     05/10/2018-master Joe Grassel
//       - Github#93: Bug with bulk update processing involving version field update parameter
//     10/01/2018: Will Dazey
//       - #253: Add support for embedded constructor results with CriteriaBuilder
//     12/12/2026: Doug Clarke
//       - #3161: Keep hierarchy order and valid SQL when paging a to-many fetch join (developed with AI assistance)
//     12/14/2026: Doug Clarke
//       - #3162, #3147: Read a to-many fetch join apart from a hierarchical or paginated query (developed with AI assistance)
package org.eclipse.persistence.internal.queries;

import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.descriptors.DescriptorQueryManager;
import org.eclipse.persistence.descriptors.InheritancePolicy;
import org.eclipse.persistence.descriptors.SingleTableMultitenantPolicy;
import org.eclipse.persistence.exceptions.DatabaseException;
import org.eclipse.persistence.exceptions.QueryException;
import org.eclipse.persistence.expressions.Expression;
import org.eclipse.persistence.expressions.ExpressionBuilder;
import org.eclipse.persistence.internal.databaseaccess.Accessor;
import org.eclipse.persistence.internal.databaseaccess.DatabaseCall;
import org.eclipse.persistence.internal.databaseaccess.DatabasePlatform;
import org.eclipse.persistence.internal.databaseaccess.DatasourceCall;
import org.eclipse.persistence.internal.databaseaccess.DatasourcePlatform;
import org.eclipse.persistence.internal.descriptors.OptimisticLockingPolicy;
import org.eclipse.persistence.internal.expressions.ConstantExpression;
import org.eclipse.persistence.internal.expressions.DataExpression;
import org.eclipse.persistence.internal.expressions.ExpressionIterator;
import org.eclipse.persistence.internal.expressions.FieldExpression;
import org.eclipse.persistence.internal.expressions.ObjectExpression;
import org.eclipse.persistence.internal.expressions.ParameterExpression;
import org.eclipse.persistence.internal.expressions.QueryKeyExpression;
import org.eclipse.persistence.internal.expressions.SQLDeleteAllStatement;
import org.eclipse.persistence.internal.expressions.SQLDeleteAllStatementForTempTable;
import org.eclipse.persistence.internal.expressions.SQLDeleteStatement;
import org.eclipse.persistence.internal.expressions.SQLInsertStatement;
import org.eclipse.persistence.internal.expressions.SQLModifyAllStatementForTempTable;
import org.eclipse.persistence.internal.expressions.SQLModifyStatement;
import org.eclipse.persistence.internal.expressions.SQLSelectCallForModifyAll;
import org.eclipse.persistence.internal.expressions.SQLSelectStatement;
import org.eclipse.persistence.internal.expressions.SQLStatement;
import org.eclipse.persistence.internal.expressions.SQLUpdateAllStatement;
import org.eclipse.persistence.internal.expressions.SQLUpdateAllStatementForOracleAnonymousBlock;
import org.eclipse.persistence.internal.expressions.SQLUpdateAllStatementForTempTable;
import org.eclipse.persistence.internal.expressions.SQLUpdateStatement;
import org.eclipse.persistence.internal.expressions.SubSelectExpression;
import org.eclipse.persistence.internal.helper.DatabaseField;
import org.eclipse.persistence.internal.helper.DatabaseTable;
import org.eclipse.persistence.internal.helper.EntityAgentProperties;
import org.eclipse.persistence.internal.helper.InvalidObject;
import org.eclipse.persistence.internal.helper.NonSynchronizedVector;
import org.eclipse.persistence.internal.identitymaps.CacheId;
import org.eclipse.persistence.internal.identitymaps.CacheKey;
import org.eclipse.persistence.internal.sessions.AbstractRecord;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.internal.sessions.UnitOfWorkImpl;
import org.eclipse.persistence.logging.SessionLog;
import org.eclipse.persistence.mappings.AggregateCollectionMapping;
import org.eclipse.persistence.mappings.DatabaseMapping;
import org.eclipse.persistence.mappings.DirectCollectionMapping;
import org.eclipse.persistence.mappings.ForeignReferenceMapping;
import org.eclipse.persistence.mappings.ManyToManyMapping;
import org.eclipse.persistence.mappings.OneToOneMapping;
import org.eclipse.persistence.mappings.RelationTableMechanism;
import org.eclipse.persistence.queries.ConstructorReportItem;
import org.eclipse.persistence.queries.DatabaseQuery;
import org.eclipse.persistence.queries.DeleteAllQuery;
import org.eclipse.persistence.queries.DeleteObjectQuery;
import org.eclipse.persistence.queries.FetchGroup;
import org.eclipse.persistence.queries.InMemoryQueryIndirectionPolicy;
import org.eclipse.persistence.queries.ModifyAllQuery;
import org.eclipse.persistence.queries.ObjectLevelReadQuery;
import org.eclipse.persistence.queries.ReadAllQuery;
import org.eclipse.persistence.queries.ReadObjectQuery;
import org.eclipse.persistence.queries.ReportQuery;
import org.eclipse.persistence.queries.SQLCall;
import org.eclipse.persistence.queries.UpdateAllQuery;
import org.eclipse.persistence.sessions.server.ClientSession;
import org.eclipse.persistence.sessions.server.ServerSession;

import java.io.Serial;
import java.io.Serializable;
import java.sql.Types;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.Vector;
import java.util.regex.Pattern;

/**
 * <p><b>Purpose</b>:
 * Mechanism used for all expression read queries.
 * ExpressionQueryInterface  understands how to deal with expressions.
 * <p><b>Responsibilities</b>:
 * Translates the expression and creates the appropriate SQL  statements.
 * Retrieves the data from the database and return the results to the query.
 *
 * @author Yvon Lavoie
 * @since TOPLink/Java 1.0
 */
public class ExpressionQueryMechanism extends StatementQueryMechanism {
    /** The value computed for this class before it declared one, so that already serialized queries can be read. */
    @Serial
    private static final long serialVersionUID = -5567657753086799892L;

    /** The classes whose additional criteria this subquery is a part of. */
    private transient Set<Class<?>> enclosingCriteria;

    protected Expression selectionCriteria;

    /** Set on a copy that must not use temporary tables where the platform only prefers them. */
    private transient boolean shouldAvoidTempTables;

    /** The highest number of keys in one DELETE statement, and of values in one IN list. Oracle allows 1000 values in a list. */
    private static final int MAX_KEYS_IN_DELETE = 1000;

    /** The highest number of values of composite keys in one DELETE statement. Derby can't execute much longer conditions. */
    private static final int MAX_COMPOSITE_KEY_VALUES_IN_DELETE = 500;

    /**
     * The highest number of key values if the rows of the table may refer to each other. Several statements could
     * violate the foreign key then. Several databases have a limit of 32767 parameters, SQL Server has one of 2100.
     */
    private static final int MAX_KEY_VALUES_IN_DELETE_WITH_SELF_REFERENCE = 30000;
    private static final int MAX_KEY_VALUES_IN_DELETE_WITH_SELF_REFERENCE_SQL_SERVER = 2000;

    /**
     * One element for each statement that deletes the rows of a table, null if the statement is always right.
     * The list is null if this applies to all statements.
     */
    private List<DeleteByKeys> deletesByKeys;

    /** The subclasses whose queries built the statements. Only used while a DELETE is prepared. */
    private transient Map<SQLStatement, ClassDescriptor> statementDescriptors;
    /** The class of the delete, set if this mechanism only prepares the statements of one of its subclasses. */
    private transient ClassDescriptor deletedDescriptor;

    /**
     * How to delete the rows of one table if the criteria don't select the same objects any more.
     *
     * @param keyFields the fields of the table that refer to the objects
     * @param keyCallIndex the index of the call that reads the values
     * @param positions the positions of the values in the rows of that call
     * @param changedBy the indexes of the statements that delete rows the criteria read, and are executed before
     * @param hasSelfReference if a relationship of the class refers to the table
     */
    private record DeleteByKeys(DatabaseTable table, List<DatabaseField> keyFields, int keyCallIndex, List<Integer> positions,
                                List<Integer> changedBy, boolean hasSelfReference) implements Serializable {
    }

    public ExpressionQueryMechanism() {
    }

    /**
     * Initialize the state of the query
     * @param query - owner of mechanism
     */
    public ExpressionQueryMechanism(DatabaseQuery query) {
        super(query);
    }

    /**
     * Initialize the state of the query
     * @param query - owner of mechanism
     * @param expression - selection criteria
     */
    public ExpressionQueryMechanism(DatabaseQuery query, Expression expression) {
        super(query);
        this.selectionCriteria = expression;
    }

    /**
     * Alias the supplied fields with respect to the expression node. Return copies of the fields
     */
    protected Vector aliasFields(ObjectExpression node, List fields) {
        Vector result = new Vector(fields.size());

        for (Iterator iterator = fields.iterator(); iterator.hasNext();) {
            DatabaseField eachField = ((DatabaseField) iterator.next()).clone();
            eachField.setTable(node.aliasForTable(eachField.getTable()));
            result.add(eachField);
        }

        return result;
    }

    /**
     * If the fields in the statement have been pre-set, e.g. for a subset of the fields
     * in a partial attribute read, report query, or just a query for the class indicator,
     * then try to alias those. Right now this just guesses that they're all from the base.
     */
    public List aliasPresetFields(SQLSelectStatement statement) {
        List fields = statement.getFields();
        Expression exp = statement.getWhereClause();

        if (exp == null) {
            return fields;
        } else {
            ExpressionBuilder base = exp.getBuilder();
            return aliasFields(base, fields);
        }
    }

    /**
     * Create the appropriate where clause.
     * Since this is where the selection criteria gets cloned for the first time
     * (long after the owning query has been) many interesting things happen here.
     */
    public Expression buildBaseSelectionCriteria(boolean isSubSelect, Map clonedExpressions) {
        return buildBaseSelectionCriteria(isSubSelect, clonedExpressions, true);
    }
    /**
     * INTERNAL:
     * Set the classes whose additional criteria this subquery is a part of.
     */
    public void setEnclosingCriteria(Set<Class<?>> enclosingCriteria) {
        this.enclosingCriteria = enclosingCriteria;
    }

    /**
     * Is this a subquery in the additional criteria of the descriptor?
     */
    private boolean isWithinAdditionalCriteria(ClassDescriptor descriptor) {
        return enclosingCriteria != null && descriptor.getQueryManager().hasAdditionalCriteria()
                && enclosingCriteria.contains(descriptor.getJavaClass());
    }

    /**
     * Create the appropriate where clause.
     * Since this is where the selection criteria gets cloned for the first time
     * (long after the owning query has been) many interesting things happen here.
     * Ability to switch off AdditionalJoinExpression is required for DeleteAllQuery.
     */
    public Expression buildBaseSelectionCriteria(boolean isSubSelect, Map clonedExpressions, boolean shouldUseAdditionalJoinExpression) {
        Expression expression = getSelectionCriteria();

        // For Flashback: builder.asOf(value) counts as a non-trivial selection criteria.
        // Also for bug 2612185 try to preserve the original builder as far as possible.
        if ((expression == null) && getQuery().isObjectLevelReadQuery()) {
            expression = ((ObjectLevelReadQuery)getQuery()).getExpressionBuilder();
        }

        // Subselects are not cloned, as they are cloned in the context of the parent expression.
        if ((!isSubSelect) && (expression != null)) {
            // For bug 2612185 specify the identity hashtable to be used in cloning so
            // it is not thrown away at the end of cloning.
            expression = expression.copiedVersionFrom(clonedExpressions);
        }
        if (expression != null && getQuery().isObjectLevelReadQuery()){
            //reset any new ExpressionBuilders in the expression that do not belong to the query and are not
            //parallel
            ExpressionBuilder builder = ((ObjectLevelReadQuery)getQuery()).getExpressionBuilder();
                if ((!isSubSelect) && (builder != null)) {
                    builder = (ExpressionBuilder)builder.copiedVersionFrom(clonedExpressions);
                }
            expression.resetPlaceHolderBuilder(builder);
        }

        // Leaf inheritance and multiple table join.
        if (getDescriptor().shouldUseAdditionalJoinExpression()) {
            DescriptorQueryManager queryManager = getDescriptor().getQueryManager();
            Expression additionalJoin;
            if (shouldUseAdditionalJoinExpression) {
                additionalJoin = queryManager.getAdditionalJoinExpression();
                if (isWithinAdditionalCriteria(getDescriptor())) {
                    // The criteria are not applied again in their own subqueries, there would be no end.
                    additionalJoin = queryManager.getJoinExpressionWithoutCriteria();
                    if (additionalJoin == null) {
                        ((ObjectLevelReadQuery)getQuery()).getExpressionBuilder().setWasAdditionJoinCriteriaUsed(true);
                        return expression;
                    }
                }
            } else {
                additionalJoin = queryManager.getMultipleTableJoinExpression();
                if (additionalJoin == null) {
                    return expression;
                }
            }

            if (queryManager.hasAdditionalCriteria()) {
                // The criteria may have subqueries. Rebuilding does not copy their builders, so without a clone the
                // statement would normalize and alias the shared expression of the descriptor.
                additionalJoin = additionalJoin.clone();
            }
            // If there's an expression, then we know we'll have to rebuild anyway, so don't clone.
            if (expression == null) {
                // Should never happen...
                expression = additionalJoin.clone();
            } else {
                if (query.isObjectLevelReadQuery()){
                    ExpressionBuilder builder = ((ObjectLevelReadQuery)query).getExpressionBuilder();
                    if ((additionalJoin.getBuilder() != builder) && (additionalJoin.getBuilder().getQueryClass() == null)) {
                        if ((!isSubSelect) && (builder != null)) {
                            builder = (ExpressionBuilder)builder.copiedVersionFrom(clonedExpressions);
                        }
                        additionalJoin = rebuildAdditionalJoin(additionalJoin, builder);
                    }
                }
                expression = expression.and(additionalJoin);
            }
            // set wasAdditionalJoinCriteriaUsed on the addionalJoin because the expression may not have the correct builder as its left most builder
            additionalJoin.getBuilder().setWasAdditionJoinCriteriaUsed(true);
        }
        return expression;
    }

    private static Expression rebuildAdditionalJoin(Expression additionalJoin, ExpressionBuilder builder) {
        return builder == null ? additionalJoin.rebuildOn(null)
                : builder.buildAdditionalCriteria(additionalJoin, copy -> copy.rebuildOn(builder));
    }

    /**
     * Return the appropriate select statement containing the fields in the table.
     */
    public SQLSelectStatement buildBaseSelectStatement(boolean isSubSelect, Map clonedExpressions) {
        return buildBaseSelectStatement(isSubSelect, clonedExpressions, true);
    }
    /**
     * Return the appropriate select statement containing the fields in the table.
     * Ability to switch off AdditionalJoinExpression is required for DeleteAllQuery.
     */
    public SQLSelectStatement buildBaseSelectStatement(boolean isSubSelect, Map clonedExpressions, boolean shouldUseAdditionalJoinExpression) {
        SQLSelectStatement selectStatement = new SQLSelectStatement();
        ObjectLevelReadQuery query = (ObjectLevelReadQuery)getQuery();
        selectStatement.setQuery(query);
        selectStatement.setLockingClause(query.getLockingClause());
        selectStatement.setDistinctState(query.getDistinctState());
        selectStatement.setTables((List<DatabaseTable>) ((ArrayList<DatabaseTable>) getDescriptor().getTables()).clone());
        selectStatement.setWhereClause(buildBaseSelectionCriteria(isSubSelect, clonedExpressions, shouldUseAdditionalJoinExpression));
        //make sure we use the cloned builder and make sure we get the builder from the query if we have set the type.
        // If we use the expression builder and there are parallel builders and the query builder is on the 'right'
        //instead of the 'left' we will build the SQL using the wrong builder.
        if (query.hasDefaultBuilder() && !query.getExpressionBuilder().wasQueryClassSetInternally()){
            selectStatement.setBuilder((ExpressionBuilder)query.getExpressionBuilder().copiedVersionFrom(clonedExpressions));
        }
        //For bug 5900782, the clone of the OrderBy expressions needs to be used to ensure they are normalized
        //every time when select SQL statement gets re-prepared, which will further guarantee the calculation
        //of table alias always be correct
        if (query.hasOrderByExpressions()) {
            selectStatement.setOrderByExpressions(cloneExpressions(query.getOrderByExpressions(), clonedExpressions));
        }
        boolean isHierarchicalQuery = query.isReadAllQuery() && ((ReadAllQuery)query).hasHierarchicalExpressions();
        boolean isSetOperationQuery = query.hasUnionExpressions();
        if (!isSubSelect && !query.isReportQuery() && !isHierarchicalQuery && !isSetOperationQuery && query.hasJoining()) {
            List<Expression> joinedOrderings = query.getJoinedAttributeManager().buildOrderingsOfJoinedCollections();
            if (!joinedOrderings.isEmpty()) {
                selectStatement.setJoinedOrderByExpressions(cloneExpressions(joinedOrderings, clonedExpressions));
            }
        }
        if (query.hasNonFetchJoinedAttributeExpressions()) {
            selectStatement.setNonSelectFields(cloneExpressions(query.getNonFetchJoinAttributeExpressions(), clonedExpressions));
        }
        Expression separatedJoinCriteria = null;
        if (!isSubSelect && !query.isReportQuery() && query.hasJoining() && query.getJoinedAttributeManager().hasSeparatedJoins()) {
            separatedJoinCriteria = query.getJoinedAttributeManager().buildCriteriaOfSeparatedJoins(
                    (ExpressionBuilder)query.getExpressionBuilder().copiedVersionFrom(clonedExpressions));
            if (separatedJoinCriteria != null && !isHierarchicalQuery) {
                selectStatement.setWhereClause(selectStatement.getWhereClause().and(separatedJoinCriteria));
            }
        }
        if (query.hasUnionExpressions()) {
            selectStatement.setUnionExpressions(cloneExpressions(query.getUnionExpressions(), clonedExpressions));
        }
        if (isHierarchicalQuery) {
            ReadAllQuery readAllquery = (ReadAllQuery)query;
            boolean isPaginated = query.getMaxRows() > 0 || query.getFirstResult() > 0;
            boolean isOrdered = readAllquery.getOrderSiblingsByExpressions() != null && !readAllquery.getOrderSiblingsByExpressions().isEmpty();
            if ((isPaginated || isOrdered) && !query.isReportQuery() && !query.isDistinctComputed() && !query.hasOrderByExpressions()
                    && query.hasJoining() && query.getJoinedAttributeManager().isToManyJoin()
                    && !readAllquery.getContainerPolicy().isCursorPolicy()) {
                // The distinct of a to-many join would lose the order of the hierarchy, and so the rows of the page.
                // A cursor keeps it: it builds an object from adjacent rows, and the repeated rows would split more objects.
                selectStatement.dontUseDistinct();
            }
            Expression startsWith = readAllquery.getStartWithExpression();
            if (startsWith != null) {
                startsWith.copiedVersionFrom(clonedExpressions);
            }
            selectStatement.setHierarchicalQueryExpressions(
                    startsWith,
                    readAllquery.getConnectByExpression().copiedVersionFrom(clonedExpressions),
                    cloneExpressions(readAllquery.getOrderSiblingsByExpressions(), clonedExpressions),
                    readAllquery.getDirection());
            if (separatedJoinCriteria != null) {
                // The inner join also left out the objects below an object without joined rows.
                selectStatement.addHierarchicalCriteria(separatedJoinCriteria);
            }
        }
        selectStatement.setHintString(query.getHintString());
        selectStatement.setTranslationRow(getTranslationRow());
        return selectStatement;
    }

    /**
     * Return the appropriate select statement containing the fields in the table.
     * This is used as a second read to a concrete class with subclasses in an abstract-multiple table read.
     */
    protected SQLSelectStatement buildConcreteSelectStatement() {
        // 2612538 - the default size of Map (32) is appropriate
        Map<Expression, Expression> clonedExpressions = new IdentityHashMap<>();
        SQLSelectStatement selectStatement = buildBaseSelectStatement(false, clonedExpressions);

        ClassDescriptor descriptor = getDescriptor();
        InheritancePolicy policy = descriptor.getInheritancePolicy();
        // The onlyInstances expression is only included on leaf descriptor base select,
        // so if a root or branch (!shouldReadSubclasses means leaf), then it must be appended.
        if (policy.shouldReadSubclasses()) {
            Expression indicatorExpression = null;
            // If the descriptor is a single table branch, then select the whole branch in a single query.
            if (this.query.isReadAllQuery() && policy.hasChildren() && !policy.hasMultipleTableChild()) {
                indicatorExpression = policy.getWithAllSubclassesExpression();
            } else {
                indicatorExpression = policy.getOnlyInstancesExpression();
            }
            if ((indicatorExpression != null) && (selectStatement.getWhereClause() != null)) {
                selectStatement.setWhereClause(selectStatement.getWhereClause().and(indicatorExpression));
            } else if (indicatorExpression != null) {
                selectStatement.setWhereClause(indicatorExpression.clone());
            }
        }

        selectStatement.setFields(getSelectionFields(selectStatement, false));
        selectStatement.normalize(getSession(), descriptor, clonedExpressions);
        // Allow for joining indexes to be computed to ensure distinct rows.
        if (((ObjectLevelReadQuery)this.query).hasJoining()) {
            ((ObjectLevelReadQuery)this.query).getJoinedAttributeManager().computeJoiningMappingIndexes(false, getSession(), 0);
        }

        return selectStatement;
    }

    /**
     * Return the appropriate delete statement
     * Passing of a call/ statement pair is used because the same pair
     * may be used several times.
     * More elegant orangement of passing just a statement and creating the call
     * in the method was rejected because the same call would've been potentially
     * re-created several times.
     * Preconditions:
     *   if selectCallForExist != null then selectStatementForExist != null;
     *   if selectCallForNotExist != null then selectStatementForNotExist != null.
     * @return SQLDeleteStatement
     */
    protected SQLDeleteStatement buildDeleteAllStatement(DatabaseTable table, Expression inheritanceExpression,
                SQLSelectCallForModifyAll selectCallForExist, SQLSelectStatement selectStatementForExist,
                SQLSelectCallForModifyAll selectCallForNotExist, SQLSelectStatement selectStatementForNotExist,
                Collection primaryKeyFields) {
        if(selectCallForExist == null && selectCallForNotExist == null) {
            return buildDeleteStatementForDeleteAllQuery(table, inheritanceExpression);
        }

        SQLDeleteAllStatement deleteAllStatement = new SQLDeleteAllStatement();
        deleteAllStatement.setTable(table);
        deleteAllStatement.setTranslationRow(getTranslationRow());

        if(selectCallForExist != null) {
            deleteAllStatement.setSelectCallForExist(selectCallForExist);
            // if selectStatementForExist doesn't require aliasing and targets the same
            // table as the statement to be built,
            // then instead of creating sql with "WHERE EXISTS("
            // sql is created by extracting where clause from selectStatementForExist,
            // for instance:
            //   DELETE FROM PROJECT WHERE (PROJ_NAME = ?)
            // instead of the wrong one:
            //   DELETE FROM PROJECT WHERE EXISTS(SELECT PROJ_ID FROM PROJECT WHERE (PROJ_NAME = ?) AND PROJECT.PROJ_ID = PROJECT.PROJ_ID)
            deleteAllStatement.setShouldExtractWhereClauseFromSelectCallForExist(!selectStatementForExist.requiresAliases() && table.equals(selectStatementForExist.getTables().get(0)));
            deleteAllStatement.setTableAliasInSelectCallForExist(getAliasTableName(selectStatementForExist, table, getExecutionSession().getPlatform()));
        } else {
            // inheritanceExpression is irrelevant in case selectCallForExist != null
            if(inheritanceExpression != null) {
                deleteAllStatement.setInheritanceExpression(inheritanceExpression.clone());
            }
        }

        if(selectCallForNotExist != null) {
            deleteAllStatement.setSelectCallForNotExist(selectCallForNotExist);
            deleteAllStatement.setTableAliasInSelectCallForNotExist(getAliasTableName(selectStatementForNotExist, table, getExecutionSession().getPlatform()));
        }

        deleteAllStatement.setPrimaryKeyFieldsForAutoJoin(primaryKeyFields);

        if (primaryKeyFields != null && getExecutionSession().getPlatform().shouldCompareKeysOfAllTablesForDeleteAll()) {
            List<List<DatabaseField>> keyFieldsOfOtherTables = getKeyFieldsOfOtherTables(table);
            if (!keyFieldsOfOtherTables.isEmpty()) {
                if (selectCallForNotExist != null) {
                    deleteAllStatement.setKeyFieldsForNotExist(keyFieldsOfOtherTables);
                }
                // An intermediate inheritance delete can use an ancestor's SELECT. An alias for
                // a leaf table there may denote a relationship rather than the row being deleted.
                if (selectCallForExist != null && selectStatementForExist.getQuery().getDescriptor() == getDescriptor()
                        && !deleteAllStatement.shouldExtractWhereClauseFromSelectCallForExist()) {
                    deleteAllStatement.setAdditionalAliasedFieldsForExist(aliasKeyFields(keyFieldsOfOtherTables, selectStatementForExist));
                }
            }
        }

        return deleteAllStatement;
    }

    /**
     * Return the key fields of each table of the descriptor except the passed one,
     * in the order of the primary key fields of the descriptor.
     * The result is empty if the tables are joined by anything but the primary key.
     */
    private List<List<DatabaseField>> getKeyFieldsOfOtherTables(DatabaseTable table) {
        ClassDescriptor descriptor = getDescriptor();
        for (ClassDescriptor current = descriptor; current != null;
                current = current.isChildDescriptor() ? current.getInheritancePolicy().getParentDescriptor() : null) {
            if (current.getQueryManager().hasCustomMultipleTableJoinExpression()) {
                return List.of();
            }
        }
        List<DatabaseTable> tables = descriptor.getTables();
        List<List<DatabaseField>> keyFieldsOfOtherTables = new ArrayList<>(tables.size());
        for (int i = 0; i < tables.size(); i++) {
            DatabaseTable otherTable = tables.get(i);
            if (i > 0) {
                Map<DatabaseField, DatabaseField> keyMapping = descriptor.getAdditionalTablePrimaryKeyFields().get(otherTable);
                if (keyMapping == null || keyMapping.size() != descriptor.getPrimaryKeyFields().size()
                        || !keyMapping.keySet().containsAll(descriptor.getPrimaryKeyFields())) {
                    return List.of();
                }
            }
            if (!otherTable.equals(table)) {
                // An explicitly mapped key may predate application of the descriptor's qualifier.
                // Render the actual descriptor table without changing the mapping's fields.
                List<DatabaseField> fields = new ArrayList<>();
                for (DatabaseField key : getPrimaryKeyFieldsForTable(otherTable)) {
                    DatabaseField field = key.clone();
                    field.setTable(otherTable);
                    fields.add(field);
                }
                keyFieldsOfOtherTables.add(fields);
            }
        }
        return keyFieldsOfOtherTables;
    }

    /**
     * Return the passed key fields with their tables replaced by the aliases used in the statement.
     * Tables that don't have exactly one alias there are skipped.
     */
    private static List<List<DatabaseField>> aliasKeyFields(List<List<DatabaseField>> keyFieldsOfTables, SQLSelectStatement selectStatement) {
        List<List<DatabaseField>> aliasedKeyFieldsOfTables = new ArrayList<>(keyFieldsOfTables.size());
        if (!selectStatement.requiresAliases()) {
            return aliasedKeyFieldsOfTables;
        }
        for (List<DatabaseField> keyFields : keyFieldsOfTables) {
            DatabaseTable alias = null;
            int count = 0;
            for (Map.Entry<DatabaseTable, DatabaseTable> entry : selectStatement.getTableAliases().entrySet()) {
                if (entry.getValue().equals(keyFields.get(0).getTable())) {
                    alias = entry.getKey();
                    count++;
                }
            }
            if (count == 1) {
                List<DatabaseField> aliasedKeyFields = new ArrayList<>(keyFields.size());
                for (DatabaseField keyField : keyFields) {
                    DatabaseField aliasedKeyField = keyField.clone();
                    aliasedKeyField.setTable(alias);
                    aliasedKeyFields.add(aliasedKeyField);
                }
                aliasedKeyFieldsOfTables.add(aliasedKeyFields);
            }
        }
        return aliasedKeyFieldsOfTables;
    }

    /**
     * Create SQLDeleteAllStatements for mappings that may be responsible for references
     * to the objects to be deleted
     * in the tables NOT mapped to any class: ManyToManyMapping and DirectCollectionMapping
     * <p>
     * NOTE: A similar pattern also used in method buildDeleteAllStatementsForMappingsWithTempTable():
     *  if you are updating this method consider applying a similar update to that method as well.
     *
     * @return {@code Vector<SQLDeleteAllStatement>}
     */
    protected SQLDeleteStatement buildDeleteAllStatementForMapping(SQLSelectCallForModifyAll selectCallForExist, SQLSelectStatement selectStatementForExist, List<DatabaseField> sourceFields, List<DatabaseField> targetFields) {
        DatabaseTable targetTable = targetFields.get(0).getTable();
        if(selectCallForExist == null) {
            return buildDeleteStatementForDeleteAllQuery(targetTable);
        }

        SQLDeleteAllStatement deleteAllStatement = new SQLDeleteAllStatement();

        deleteAllStatement.setTable(targetTable);
        deleteAllStatement.setTranslationRow(getTranslationRow());

        deleteAllStatement.setSelectCallForExist(selectCallForExist);
        DatabaseTable sourceTable = sourceFields.get(0).getTable();
        deleteAllStatement.setTableAliasInSelectCallForExist(getAliasTableName(selectStatementForExist, sourceTable, getExecutionSession().getPlatform()));

        deleteAllStatement.setAliasedFieldsForJoin(sourceFields);
        deleteAllStatement.setOriginalFieldsForJoin(targetFields);

        return deleteAllStatement;
    }

    /**
     * Build delete statements with temporary table for ManyToMany and DirectCollection mappings.
     * <p>
     * NOTE: A similar pattern also used in method buildDeleteAllStatementsForMappings():
     *  if you are updating this method consider applying a similar update to that method as well.
     *
     * @return {@code List<SQLDeleteAllStatementForTempTable>}
     */
    protected List<SQLDeleteAllStatementForTempTable> buildDeleteAllStatementsForMappingsWithTempTable(ClassDescriptor descriptor, DatabaseTable rootTable, boolean dontCheckDescriptor) {
        List<SQLDeleteAllStatementForTempTable> deleteStatements = new ArrayList<>();
        for (DatabaseMapping mapping : descriptor.getMappings()) {
            if (mapping.isForeignReferenceMapping()) {
                List<DatabaseField> sourceFields = null;
                List<DatabaseField> targetFields = null;
                if (mapping.isDirectCollectionMapping()) {
                    if (shouldBuildDeleteStatementForMapping((DirectCollectionMapping)mapping, dontCheckDescriptor, descriptor)) {
                        sourceFields = ((DirectCollectionMapping)mapping).getSourceKeyFields();
                        targetFields = ((DirectCollectionMapping)mapping).getReferenceKeyFields();
                    }
                } else if (mapping.isAggregateCollectionMapping()) {
                    if (shouldBuildDeleteStatementForMapping((AggregateCollectionMapping)mapping, dontCheckDescriptor, descriptor)) {
                        sourceFields = ((AggregateCollectionMapping)mapping).getSourceKeyFields();
                        targetFields = ((AggregateCollectionMapping)mapping).getTargetForeignKeyFields();
                    }
                } else if (mapping.isManyToManyMapping()) {
                    if (shouldBuildDeleteStatementForMapping((ManyToManyMapping)mapping, dontCheckDescriptor, descriptor)) {
                        RelationTableMechanism relationTableMechanism = ((ManyToManyMapping)mapping).getRelationTableMechanism();
                        sourceFields = relationTableMechanism.getSourceKeyFields();
                        targetFields = relationTableMechanism.getSourceRelationKeyFields();
                    }
                } else if (mapping.isOneToOneMapping()) {
                    RelationTableMechanism relationTableMechanism = ((OneToOneMapping)mapping).getRelationTableMechanism();
                    if (relationTableMechanism != null) {
                        if (shouldBuildDeleteStatementForMapping((OneToOneMapping)mapping, dontCheckDescriptor, descriptor)) {
                            sourceFields = relationTableMechanism.getSourceKeyFields();
                            targetFields = relationTableMechanism.getSourceRelationKeyFields();
                        }
                    }
                }
                if (sourceFields != null) {
                    // The temporary table has only the key of the root table.
                    List<DatabaseField> keyFields = toKeyFieldsOfTable(descriptor, rootTable, sourceFields);
                    SQLDeleteAllStatementForTempTable deleteStatement
                        = buildDeleteAllStatementForTempTable(rootTable, keyFields == null ? sourceFields : keyFields, targetFields.get(0).getTable(), targetFields);
                    // Another entity may use the same table. Objects of other classes must not select the rows of a subclass
                    // without a table of its own, such as an object of the parent class with the key of a row of that entity.
                    boolean isSubclassWithoutTable = descriptor != getDescriptor()
                            && descriptor.getTables().size() == descriptor.getInheritancePolicy().getParentDescriptor().getTables().size();
                    if ((keyFields == null || isSubclassWithoutTable) && isFromOneTable(sourceFields)) {
                        deleteStatement.setStatementWithSelect(buildDeleteStatementWithObjectsInTempTable(descriptor, rootTable, sourceFields, targetFields));
                    }
                    deleteStatements.add(deleteStatement);
                }
            }
        }
        return deleteStatements;
    }

    private ClassDescriptor getDeletedDescriptor() {
        return this.deletedDescriptor == null ? getDescriptor() : this.deletedDescriptor;
    }

    /**
     * Return true for a subclass of the class of a delete. Its rows are deleted with the conditions of that class,
     * not with its own ones: the delete selects the same objects for all tables.
     */
    private boolean isSubclassOfDeletedClass(ClassDescriptor descriptor) {
        if (!getQuery().isDeleteAllQuery()) {
            return false;
        }
        ClassDescriptor deleted = getDeletedDescriptor();
        ClassDescriptor current = descriptor;
        while (current != deleted && current.isChildDescriptor()) {
            current = current.getInheritancePolicy().getParentDescriptor();
        }
        return current == deleted && descriptor != deleted;
    }

    /** Add the additional criteria, and the tenant, of the class of the delete. */
    private Expression addFilterOfDelete(Expression whereClause, ExpressionBuilder builder) {
        Expression filter = getDeletedDescriptor().getQueryManager().getAdditionalJoinExpression();
        if (filter == null) {
            return whereClause;
        }
        filter = filter.rebuildOn(builder);
        return whereClause == null ? filter : whereClause.and(filter);
    }

    private static Expression getTypeExpression(ClassDescriptor descriptor) {
        InheritancePolicy policy = descriptor.getInheritancePolicy();
        return policy.shouldReadSubclasses() ? policy.getWithAllSubclassesExpression() : policy.getOnlyInstancesExpression();
    }

    private static boolean isFromOneTable(List<DatabaseField> fields) {
        return fields.stream().allMatch(field -> field.getTable().equals(fields.get(0).getTable()));
    }

    /**
     * Return the statement that deletes the rows of a table that refer to other fields than the key, which the temporary
     * table doesn't have. They are read from the tables of the deleted objects, whose rows must still exist. Only objects
     * of the class with the mapping are selected: another one may have the same value in the same column.
     */
    private SQLDeleteStatement buildDeleteStatementWithObjectsInTempTable(ClassDescriptor descriptor, DatabaseTable rootTable, List<DatabaseField> sourceFields, List<DatabaseField> targetFields) {
        ExpressionBuilder builder = new ExpressionBuilder();
        Expression tempTable = builder.getTable(getExecutionSession().getPlatform().getTempTableForTable(rootTable));
        Expression isInTempTable = null;
        for (DatabaseField keyField : getPrimaryKeyFieldsForTable(rootTable)) {
            DatabaseField tempField = keyField.clone();
            tempField.setTable(getExecutionSession().getPlatform().getTempTableForTable(rootTable));
            Expression isSameKey = builder.getField(keyField).equal(tempTable.getField(tempField));
            isInTempTable = isInTempTable == null ? isSameKey : isInTempTable.and(isSameKey);
        }
        SQLSelectStatement selectStatement = createSQLSelectStatementForModifyAll(isInTempTable, null, descriptor, false, true);
        return buildDeleteAllStatementForMapping(selectStatement.buildCallForModifyAll(getSession()), selectStatement, sourceFields, targetFields);
    }

    /**
     * Return the key fields of the passed table that have the same values as the passed fields,
     * or null if these aren't key fields of a table of the descriptor.
     */
    private List<DatabaseField> toKeyFieldsOfTable(ClassDescriptor descriptor, DatabaseTable table, List<DatabaseField> fields) {
        List<DatabaseField> keyFields = getPrimaryKeyFieldsForTable(table);
        List<DatabaseField> result = new ArrayList<>(fields.size());
        for (DatabaseField field : fields) {
            int index = -1;
            if (hasPrimaryKeyFieldsForTable(descriptor, field.getTable())) {
                index = getPrimaryKeyFieldsForTable(descriptor, field.getTable()).indexOf(field);
            }
            if (index < 0 || index >= keyFields.size()) {
                return null;
            }
            result.add(keyFields.get(index));
        }
        return result;
    }

    private static boolean hasPrimaryKeyFieldsForTable(ClassDescriptor descriptor, DatabaseTable table) {
        return descriptor.getTables().contains(table)
                && (table.equals(descriptor.getTables().get(0)) || descriptor.getAdditionalTablePrimaryKeyFields().get(table) != null);
    }

    /**
     * Return true if the key of the root table is enough to delete the rows of all tables:
     * a collection table may refer to another field of the deleted objects, which the temporary table doesn't have.
     */
    private boolean canDeleteAllUsingKeysInTempTable() {
        DatabaseTable rootTable = getDescriptor().getMultipleTableInsertOrder().get(0);
        List<DatabaseField> rootTablePrimaryKeyFields = getPrimaryKeyFieldsForTable(rootTable);
        return buildDeleteAllStatementsForTempTable(getDescriptor(), rootTable, rootTablePrimaryKeyFields, null).stream()
                .allMatch(statement -> statement.getStatementWithSelect() == null && rootTablePrimaryKeyFields.containsAll(statement.getPrimaryKeyFields())
                        && !statement.getTargetPrimaryKeyFields().contains(null));
    }

    protected boolean shouldBuildDeleteStatementForMapping(ForeignReferenceMapping frMapping, boolean dontCheckDescriptor, ClassDescriptor descriptor) {
        return (dontCheckDescriptor || frMapping.getDescriptor().equals(descriptor))
            && !(frMapping.isCascadeOnDeleteSetOnDatabase());
    }

    /**
     * Return the alias that the object selected by the statement uses for the passed table,
     * or null if the table has no such alias.
     * The table may have other aliases, for instance if it is also mapped to a referenced class.
     */
    private static DatabaseTable getAliasOfSelectedObject(SQLSelectStatement selectStatement, DatabaseTable table) {
        if (!selectStatement.requiresAliases() || selectStatement.getBuilder() == null) {
            return null;
        }
        DatabaseTable alias = selectStatement.getBuilder().aliasForTable(table);
        return alias != null && table.equals(selectStatement.getTableAliases().get(alias)) ? alias : null;
    }

    /**
     * Indicates whether the modify all query should use temporary tables because the criteria outer join a class
     * mapped to a table of the modified class, and the platform runs such a correlated sub-select slowly.
     */
    private boolean shouldUseTempStorageForOuterJoinedSharedTable(SQLSelectStatement selectStatement) {
        DatabasePlatform platform = getExecutionSession().getPlatform();
        if (this.shouldAvoidTempTables || !platform.supportsTempTables()
                || !selectStatement.hasOuterJoinExpressions() || !selectStatement.requiresAliases()
                || hasSubSelectWithOuterJoins(selectStatement.getWhereClause())) {
            return false;
        }
        for (DatabaseTable table : getDescriptor().getTables()) {
            int count = 0;
            for (DatabaseTable aliasedTable : selectStatement.getTableAliases().values()) {
                if (table.equals(aliasedTable)) {
                    count++;
                }
            }
            if (count > 1) {
                return platform.shouldUseTempStorageForModifyAllWithOuterJoinedSharedTable(typedKeyFields(getDescriptor().getPrimaryKeyFields()));
            }
        }
        return false;
    }

    /**
     * Prepare a copy of the query without temporary tables, and execute it.
     */
    @Override
    Integer modifyAllWithoutTempTables() {
        ModifyAllQuery query = (ModifyAllQuery) getQuery().clone();
        ExpressionQueryMechanism mechanism = (ExpressionQueryMechanism) query.getQueryMechanism();
        mechanism.shouldAvoidTempTables = true;
        mechanism.setCall(null);
        mechanism.setCalls(null);
        mechanism.clearStatement();
        query.setIsPreparedUsingTempStorage(false);
        if (query.isDeleteAllQuery()) {
            mechanism.prepareDeleteAll();
        } else {
            mechanism.prepareUpdateAll();
        }
        if (query.isPreparedUsingTempStorage()) {
            return null;
        }
        return query.isDeleteAllQuery() ? mechanism.deleteAll() : mechanism.updateAll();
    }

    /**
     * Return true if the expression has a sub-select with outer joins.
     * Derby fails with an internal NullPointerException on INSERT ... SELECT whose (NOT) EXISTS
     * sub-select has an outer join and a condition on the outer joined table, so such criteria
     * do not use a temporary table.
     */
    private static boolean hasSubSelectWithOuterJoins(Expression expression) {
        if (expression == null) {
            return false;
        }
        boolean[] found = new boolean[1];
        ExpressionIterator<Void> iterator = new ExpressionIterator<>() {
            @Override
            public void iterate(Expression each) {
                if (each.isSubSelectExpression()) {
                    ReportQuery subQuery = ((SubSelectExpression) each).getSubQuery();
                    if (!subQuery.isCallQuery() && subQuery.getQueryMechanism() instanceof StatementQueryMechanism mechanism
                            && mechanism.getSQLStatement() instanceof SQLSelectStatement statement
                            && statement.hasOuterJoinExpressions()) {
                        found[0] = true;
                    }
                }
            }

            @Override
            public boolean shouldIterateOverSubSelects() {
                return true;
            }
        };
        iterator.iterateOn(expression);
        return found[0];
    }

    protected static String getAliasTableName(SQLSelectStatement selectStatement, DatabaseTable table, DatasourcePlatform platform) {
        if(!selectStatement.requiresAliases()) {
            return null;
        }
        DatabaseTable aliasOfSelectedObject = getAliasOfSelectedObject(selectStatement, table);
        if (aliasOfSelectedObject != null) {
            return aliasOfSelectedObject.getQualifiedNameDelimited(platform);
        }
        Set<DatabaseTable> aliasTables = new HashSet<>();
        Iterator<Map.Entry<DatabaseTable, DatabaseTable>> itEntries = selectStatement.getTableAliases().entrySet().iterator();
        DatabaseTable aliasTable = null;
        while(itEntries.hasNext()) {
            Map.Entry<DatabaseTable, DatabaseTable> entry = itEntries.next();
            if(table.equals(entry.getValue())) {
                aliasTable = entry.getKey();
                aliasTables.add(aliasTable);
            }
        }
        if(aliasTables.isEmpty()) {
            return null;
        } else if(aliasTables.size() == 1) {
            return aliasTable.getQualifiedNameDelimited(platform);
        }
        // The table has several aliases,
        // remove the aliases that used by DataExpressions
        // with baseExpression NOT the expressionBuilder used by the statement
        ExpressionIterator<Collection<DatabaseTable>> expIterator = new ExpressionIterator<>() {
            @Override
            public void iterate(Expression each) {
                if(each instanceof DataExpression dataExpression) {
                    DatabaseField field = dataExpression.getField();
                    if(field != null) {
                        if(dataExpression.getBaseExpression() != getStatement().getBuilder()) {
                            getResult().remove(dataExpression.getAliasedField().getTable());
                        }
                    }
                }
            }
            @Override
            public boolean shouldIterateOverSubSelects() {
                return true;
            }
        };

        expIterator.setStatement(selectStatement);
        expIterator.setResult(aliasTables);
        expIterator.iterateOn(selectStatement.getWhereClause());

        if(aliasTables.size() == 1) {
            aliasTable = aliasTables.iterator().next();
            return aliasTable.getQualifiedName();
        } else if(aliasTables.isEmpty()) {
            // should never happen
            return aliasTable.getQualifiedName();
        } else {
            // should never happen
            aliasTable = aliasTables.iterator().next();
            return aliasTable.getQualifiedName();
        }
    }

    /**
     * Used by DeleteAllQuery to create DeleteStatement in a simple case
     * when selectionCriteria==null.
     */
    protected SQLDeleteStatement buildDeleteStatementForDeleteAllQuery(DatabaseTable table) {
        return buildDeleteStatementForDeleteAllQuery(table, null);
    }

    /**
     * Used by DeleteAllQuery to create DeleteStatement in a simple case
     * when selectionCriteria==null.
     */
    protected SQLDeleteStatement buildDeleteStatementForDeleteAllQuery(DatabaseTable table, Expression inheritanceExpression) {
        SQLDeleteStatement deleteStatement = new SQLDeleteStatement();

        if(inheritanceExpression != null) {
            deleteStatement.setWhereClause(inheritanceExpression.clone());
        }
        deleteStatement.setTable(table);
        deleteStatement.setTranslationRow(getTranslationRow());
        deleteStatement.setHintString(getQuery().getHintString());
        return deleteStatement;
    }

    /**
     * Return the appropriate delete statement
     */
    protected SQLDeleteStatement buildDeleteStatement(DatabaseTable table) {
        SQLDeleteStatement deleteStatement = new SQLDeleteStatement();
        Expression whereClause;
        whereClause = getDescriptor().getObjectBuilder().buildDeleteExpression(table, getTranslationRow(), ((DeleteObjectQuery)getQuery()).usesOptimisticLocking());

        deleteStatement.setWhereClause(whereClause);
        deleteStatement.setTable(table);
        deleteStatement.setTranslationRow(getTranslationRow());
        deleteStatement.setHintString(getQuery().getHintString());
        return deleteStatement;
    }

    /**
     * Return the appropriate insert statement
     */
    protected SQLInsertStatement buildInsertStatement(DatabaseTable table) {
        SQLInsertStatement insertStatement = new SQLInsertStatement();
        insertStatement.setTable(table);
        insertStatement.setModifyRow(getModifyRow());
        ClassDescriptor descriptor = getDescriptor();
        if ("UPSERT".equals(getQuery().getProperty(EntityAgentProperties.OPERATION))
                && getSession().getPlatform().isSQLServer() && descriptor.usesSequenceNumbers()
                && descriptor.getSequence().shouldAcquireValueAfterInsert()
                && table.equals(descriptor.getSequenceNumberField().getTable())) {
            insertStatement.setOverrideIdentity(true);
        }
        if (getDescriptor().hasReturningPolicies() && getDescriptor().getReturnFieldsToGenerateInsert() != null) {
            // In case of RelationalDescriptor only return fields for current table must be used.
            List<DatabaseField> returnFieldsForTable = new ArrayList<>();
            for (DatabaseField item: getDescriptor().getReturnFieldsToGenerateInsert()) {
                if (table.equals(item.getTable())) {
                    returnFieldsForTable.add(item);
                }
            }
            if (!returnFieldsForTable.isEmpty()) {
                insertStatement.setReturnFields(getDescriptor().getReturnFieldsToGenerateInsert());
            }
        }
        insertStatement.setHintString(getQuery().getHintString());
        return insertStatement;
    }

    /**
     * Return the appropriate select statement containing the fields in the table.
     */
    protected SQLSelectStatement buildNormalSelectStatement() {
        // From bug 2612185 Remember the identity hashtable used in cloning the selection criteria even in the normal case
        // for performance, in case subqueries need it, or for order by expressions.
        // 2612538 - the default size of Map (32) is appropriate
        Map<Expression, Expression> clonedExpressions = new IdentityHashMap<>();
        SQLSelectStatement selectStatement = buildBaseSelectStatement(false, clonedExpressions);

        ObjectLevelReadQuery query = ((ObjectLevelReadQuery)getQuery());
        // Case, normal read for branch inheritance class that reads subclasses all in its own table(s).
        boolean includeAllSubclassesFields = true;
        if (getDescriptor().hasInheritance()) {
            getDescriptor().getInheritancePolicy().appendWithAllSubclassesExpression(selectStatement);
            if ((!query.isReportQuery()) && query.shouldOuterJoinSubclasses()) {
                selectStatement.getExpressionBuilder().setShouldUseOuterJoinForMultitableInheritance(true);
            }
            // Bug 380929 - Find whether to include all subclass fields or not.
            includeAllSubclassesFields = shouldIncludeAllSubclassFields(selectStatement);
        }

        selectStatement.setFields(getSelectionFields(selectStatement, includeAllSubclassesFields));
        selectStatement.normalize(getSession(), getDescriptor(), clonedExpressions);
        // Allow for joining indexes to be computed to ensure distinct rows.
        if (((ObjectLevelReadQuery)getQuery()).hasJoining()) {
            ((ObjectLevelReadQuery)getQuery()).getJoinedAttributeManager().computeJoiningMappingIndexes(true, getSession(), 0);
        }

        return selectStatement;
    }

    /**
     * Return whether to include all subclass fields in select statement or not.
     */
    protected boolean shouldIncludeAllSubclassFields(SQLSelectStatement selectStatement) {
        ExpressionBuilder builder = selectStatement.getBuilder();
        if (builder == null) {
            if (selectStatement.getWhereClause() == null) {
                return true;
            } else {
                builder = selectStatement.getWhereClause().getBuilder();
            }
        }

        if (!builder.doesNotRepresentAnObjectInTheQuery()) {
            if (getDescriptor() != null && getDescriptor().hasInheritance()) {
                return !builder.isDowncast(getDescriptor(), getSession());
            }
        }

        return true;
    }

    /**
     * Return the appropriate select statement containing the fields in the table.
     * Similar to super except the buildBaseSelectStatement will look after setting
     * the fields to select.
     */
    protected SQLSelectStatement buildReportQuerySelectStatement(boolean isSubSelect) {
        return buildReportQuerySelectStatement(isSubSelect, false, null, true);
    }
    /**
     * Customary inheritance expression is required for DeleteAllQuery and UpdateAllQuery preparation.
     * Ability to switch off AdditionalJoinExpression is required for DeleteAllQuery.
     */
    protected SQLSelectStatement buildReportQuerySelectStatement(boolean isSubSelect, boolean useCustomaryInheritanceExpression, Expression inheritanceExpression, boolean shouldUseAdditionalJoinExpression) {
        ReportQuery reportQuery = (ReportQuery)getQuery();
        // For bug 2612185: Need to know which original bases were mapped to which cloned bases.
        // For sub-seclets the expressions have already been clones, and identity must be maintained with the outer expression.
        Map<Expression, Expression> clonedExpressions = isSubSelect ? null : new IdentityHashMap<>();
        SQLSelectStatement selectStatement = buildBaseSelectStatement(isSubSelect, clonedExpressions, shouldUseAdditionalJoinExpression);
        if (reportQuery.hasGroupByExpressions()) {
            selectStatement.setGroupByExpressions(cloneExpressions(reportQuery.getGroupByExpressions(), clonedExpressions));
        }
        if (reportQuery.getHavingExpression() != null) {
            selectStatement.setHavingExpression(reportQuery.getHavingExpression().copiedVersionFrom(clonedExpressions));
        }
        if (getDescriptor().hasInheritance()) {
            if (useCustomaryInheritanceExpression) {
                if (inheritanceExpression != null) {
                    if (selectStatement.getWhereClause() == null) {
                        selectStatement.setWhereClause(inheritanceExpression.clone());
                    } else {
                        selectStatement.setWhereClause(selectStatement.getWhereClause().and(inheritanceExpression));
                    }
                }
            } else {
                Expression subclassesExpression = null;
                if (getDescriptor().getInheritancePolicy().shouldReadSubclasses()) {
                    subclassesExpression = getDescriptor().getInheritancePolicy().getWithAllSubclassesExpression();
                }
                if (subclassesExpression != null) {
                    if (selectStatement.getWhereClause() == null) {
                        selectStatement.setWhereClause((Expression)subclassesExpression.clone());
                    } else {
                        if (getQuery().isObjectLevelReadQuery()){
                            ExpressionBuilder builder = ((ObjectLevelReadQuery)getQuery()).getExpressionBuilder();
                            if ((subclassesExpression.getBuilder() != builder) && (subclassesExpression.getBuilder().getQueryClass() == null)) {
                                if ((!isSubSelect) && (builder != null)) {
                                    builder = (ExpressionBuilder)builder.copiedVersionFrom(clonedExpressions);
                                }
                                subclassesExpression = subclassesExpression.rebuildOn(builder);
                            }
                        }
                        selectStatement.setWhereClause(selectStatement.getWhereClause().and(subclassesExpression));
                    }
                }

                ObjectLevelReadQuery query = (ObjectLevelReadQuery)getQuery();
                if (query.hasDefaultBuilder() && !query.getExpressionBuilder().wasQueryClassSetInternally()){
                    selectStatement.setBuilder((ExpressionBuilder)query.getExpressionBuilder().copiedVersionFrom(clonedExpressions));
                }

                if (reportQuery.shouldOuterJoinSubclasses()) {
                    selectStatement.getExpressionBuilder().setShouldUseOuterJoinForMultitableInheritance(true);
                }
            }
        }
        // Report queries can start with raw primary key fields as well as expressions.
        @SuppressWarnings("unchecked")
        Vector<Object> fieldExpressions = reportQuery.getQueryExpressions();
        int itemOffset = fieldExpressions.size();
        List<ReportItem> items = reportQuery.getItems();
        List<Expression> joinedOrderings = !isSubSelect && !reportQuery.hasHierarchicalExpressions() && !reportQuery.hasUnionExpressions()
                ? new ArrayList<>() : null;
        // Add owner keys only to ordinary, non-distinct projections. A native report query
        // can still acquire DISTINCT while normalizing a to-many join.
        boolean selectAggregateOwnerFields = !isSubSelect && !reportQuery.hasUnionExpressions()
                && !reportQuery.hasGroupByExpressions() && reportQuery.getDistinctState() == ObjectLevelReadQuery.DONT_USE_DISTINCT;
        computeFieldExpressions(items, clonedExpressions, selectStatement, fieldExpressions, joinedOrderings, selectAggregateOwnerFields);
        if (joinedOrderings != null && !joinedOrderings.isEmpty()) {
            selectStatement.setJoinedOrderByExpressions(cloneExpressions(joinedOrderings, clonedExpressions));
        }

        selectStatement.setFields(fieldExpressions);
        if (reportQuery.hasNonFetchJoinedAttributeExpressions()) {
            selectStatement.setNonSelectFields(cloneExpressions(reportQuery.getNonFetchJoinAttributeExpressions(), clonedExpressions));
        }

        // Subselects must be normalized in the context of the parent statement.
        if (!isSubSelect) {
            selectStatement.normalize(getSession(), getDescriptor(), clonedExpressions);
        }

        items = reportQuery.getItems();
        computeAndSetItemOffset(reportQuery, items, itemOffset);

        return selectStatement;
    }

    private void computeFieldExpressions(List<ReportItem> items, Map<Expression, Expression> clonedExpressions, SQLSelectStatement selectStatement, List<Object> fieldExpressions,
            List<Expression> joinedOrderings, boolean selectAggregateOwnerFields) {
        for (ReportItem item : items) {
            if (item.isConstructorItem()) {
                List<ReportItem> reportItems = ((ConstructorReportItem) item).getReportItems();
                computeFieldExpressions(reportItems, clonedExpressions, selectStatement, fieldExpressions, joinedOrderings, selectAggregateOwnerFields);
            } else {
                extractStatementFromItem(item, clonedExpressions, selectStatement, fieldExpressions, joinedOrderings, selectAggregateOwnerFields);
            }
        }
    }

    private void extractStatementFromItem(ReportItem item, Map<Expression, Expression> clonedExpressions, SQLSelectStatement selectStatement, List<Object> fieldExpressions,
            List<Expression> joinedOrderings, boolean selectAggregateOwnerFields) {
        if (item.getAttributeExpression() != null) {
            // this allows us to modify the item expression without modifying the original in case of re-prepare
            Expression attributeExpression = item.getAttributeExpression();
            ExpressionBuilder clonedBuilder = attributeExpression.getBuilder();
            if (clonedBuilder.wasQueryClassSetInternally() && ((ReportQuery)getQuery()).getExpressionBuilder() != clonedBuilder) {
                // no class specified so use statement builder as it is non-parallel
                // must have same builder as it will be initialized
                clonedBuilder = selectStatement.getBuilder();
                attributeExpression = attributeExpression.rebuildOn(clonedBuilder);
            } else if (clonedExpressions != null && clonedExpressions.get(clonedBuilder) != null) {
                Expression cloneExpression = (Expression)clonedExpressions.get(attributeExpression);
                if ((cloneExpression != null) && !cloneExpression.isExpressionBuilder()) {
                    attributeExpression = cloneExpression;
                } else {
                    //The builder has been cloned ensure that the cloned builder is used
                    //in the items.
                    clonedBuilder = (ExpressionBuilder)clonedBuilder.copiedVersionFrom(clonedExpressions);
                    attributeExpression = attributeExpression.copiedVersionFrom(clonedExpressions);
                }
            }
            if (attributeExpression.isExpressionBuilder()
                    && (item.getDescriptor().getQueryManager().getAdditionalJoinExpression() != null)
                    && !isWithinAdditionalCriteria(item.getDescriptor())
                    && !(clonedBuilder.wasAdditionJoinCriteriaUsed())) {

                //Clone the standard join expression set on the descriptor's QueryManager
                Expression additionalJoinExpression = rebuildAdditionalJoin(item.getDescriptor().getQueryManager().getAdditionalJoinExpression().clone(), clonedBuilder);
                Expression whereClause = selectStatement.getWhereClause();

                //'shouldUseOuterJoin' should have been set during query parsing; see ObjectExpression.leftJoin()
                //So we need to alter the additionalJoinExpression to account for NULL on the right side
                if(((ExpressionBuilder)attributeExpression).shouldUseOuterJoin()) {
                    additionalJoinExpression = additionalJoinExpression.or(attributeExpression.isNull());
                }

                if (whereClause == null ) {
                    selectStatement.setWhereClause(additionalJoinExpression);
                } else {
                    selectStatement.setWhereClause(whereClause.and(additionalJoinExpression));
                }

                clonedBuilder.setWasAdditionJoinCriteriaUsed(true);
            }
            fieldExpressions.add(attributeExpression);
            if (item.hasJoining()){
                fieldExpressions.addAll(item.getJoinedAttributeManager().getJoinedAttributeExpressions());
                fieldExpressions.addAll(item.getJoinedAttributeManager().getJoinedMappingExpressions());
                if (joinedOrderings != null) {
                    joinedOrderings.addAll(item.getJoinedAttributeManager().buildOrderingsOfJoinedCollections());
                }
            } else if (item.getMapping() != null && item.getMapping().isAggregateObjectMapping()
                    && attributeExpression instanceof QueryKeyExpression aggregate) {
                boolean addedOwnerFields = item.addAggregateOwnerFields(aggregate, fieldExpressions, selectAggregateOwnerFields);
                if (addedOwnerFields && selectStatement.hasOrderByExpressions()) {
                    // An explicitly selected key can also be a collection source key. Qualify ORDER BY in that case.
                    selectStatement.setRequiresAliases(true);
                }
            }
        }
    }

    /**
     * Return the appropriate select statement to perform a does exist check
     * @param field fields for does exist check.
     */
    protected SQLSelectStatement buildSelectStatementForDoesExist(DatabaseField field) {
        // Build appropriate select statement
        SQLSelectStatement selectStatement;
        selectStatement = new SQLSelectStatement();
        selectStatement.addField(field);
        selectStatement.setWhereClause(getDescriptor().getObjectBuilder().getPrimaryKeyExpression().clone().and(getDescriptor().getQueryManager().getAdditionalJoinExpression()));
        selectStatement.setTranslationRow(getTranslationRow());

        selectStatement.normalize(getSession(), getQuery().getDescriptor());
        selectStatement.setHintString(getQuery().getHintString());
        return selectStatement;
    }

    protected SQLUpdateAllStatement buildUpdateAllStatement(DatabaseTable table,
                Map<DatabaseField, Expression> databaseFieldsToValues,
                SQLSelectCallForModifyAll selectCallForExist, SQLSelectStatement selectStatementForExist,
                Collection<DatabaseField> primaryKeyFields)
    {
        SQLUpdateAllStatement updateAllStatement = new SQLUpdateAllStatement();
        updateAllStatement.setTable(table);
        updateAllStatement.setTranslationRow(getTranslationRow());

        Map<DatabaseField, Object> databaseFieldsToValuesCopy = new HashMap<>(databaseFieldsToValues.size());
        Map<DatabaseField, String> databaseFieldsToTableAliases = null;
        Iterator<Map.Entry<DatabaseField, Expression>> it = databaseFieldsToValues.entrySet().iterator();
        while(it.hasNext()) {
            Map.Entry<DatabaseField, Expression> entry = it.next();
            // for each table to be updated
            DatabaseField field = entry.getKey();
            // here's a Map of left hand fields to right hand expressions
            Expression value = entry.getValue();
            if(value.shouldCreateSQLSelectStatement()) {
                SQLSelectStatement selStatement = createSQLSelectStatementForAssignedExpressionForUpdateAll(value);
                databaseFieldsToValuesCopy.put(field, selStatement.buildCallForModifyAll(getSession()));
                if(databaseFieldsToTableAliases == null) {
                    databaseFieldsToTableAliases = new HashMap<>();
                    updateAllStatement.setPrimaryKeyFieldsForAutoJoin(primaryKeyFields);
                }
                databaseFieldsToTableAliases.put(field, getAliasTableName(selStatement, table, getExecutionSession().getPlatform()));
            } else {
                // should be Expression
                databaseFieldsToValuesCopy.put(field, value);
            }
        }
        updateAllStatement.setUpdateClauses(databaseFieldsToValuesCopy);
        updateAllStatement.setDatabaseFieldsToTableAliases(databaseFieldsToTableAliases);

        updateAllStatement.setSelectCallForExist(selectCallForExist);
        updateAllStatement.setShouldExtractWhereClauseFromSelectCallForExist(!selectStatementForExist.requiresAliases() && table.equals(selectStatementForExist.getTables().get(0)));
        updateAllStatement.setTableAliasInSelectCallForExist(getAliasTableName(selectStatementForExist, table, getExecutionSession().getPlatform()));
        updateAllStatement.setPrimaryKeyFieldsForAutoJoin(primaryKeyFields);

        return updateAllStatement;
    }

    /**
     * Return the appropriate update statement
     * @return SQLInsertStatement
     */
    protected SQLUpdateStatement buildUpdateStatement(DatabaseTable table) {
        SQLUpdateStatement updateStatement = new SQLUpdateStatement();

        updateStatement.setModifyRow(getModifyRow());
        updateStatement.setTranslationRow(getTranslationRow());
        if (getDescriptor().hasReturningPolicies() && getDescriptor().getReturnFieldsToGenerateUpdate() != null) {
            // In case of RelationalDescriptor only return fields for current table must be used.
            List<DatabaseField> returnFieldsForTable = new ArrayList<>();
            for (DatabaseField item: getDescriptor().getReturnFieldsToGenerateUpdate()) {
                if (table.equals(item.getTable())) {
                    returnFieldsForTable.add(item);
                }
                if (!returnFieldsForTable.isEmpty()) {
                    updateStatement.setReturnFields(getDescriptor().getReturnFieldsToGenerateUpdate());
                }
            }
        }
        updateStatement.setTable(table);
        updateStatement.setWhereClause(getDescriptor().getObjectBuilder().buildUpdateExpression(table, getTranslationRow(), getModifyRow()));
        updateStatement.setHintString(getQuery().getHintString());
        return updateStatement;
    }

    /**
     * Perform a cache lookup for the query
     * This is only called from read object query.
     * The query has already checked that the cache should be checked.
     */
    @Override
    public Object checkCacheForObject(AbstractRecord translationRow, AbstractSession session) {
        // For bug 2782991 a list of nearly 20 problems with this method have
        // been fixed.
        ReadObjectQuery query = getReadObjectQuery();
        ClassDescriptor descriptor = getDescriptor();
        boolean conforming = false;
        UnitOfWorkImpl uow = null;
        if (session.isUnitOfWork()) {
            conforming = query.shouldConformResultsInUnitOfWork() || descriptor.shouldAlwaysConformResultsInUnitOfWork();
            uow = (UnitOfWorkImpl)session;
        }

        // Set the in memory query policy automatically for conforming queries, unless the
        // user specifies the most cautious one.
        int policyToUse = query.getInMemoryQueryIndirectionPolicyState();
        if (conforming && (policyToUse != InMemoryQueryIndirectionPolicy.SHOULD_TRIGGER_INDIRECTION)) {
            // Bug 320764 - return not conformed by default, to avoid incorrect results being returned
            policyToUse = InMemoryQueryIndirectionPolicy.SHOULD_IGNORE_EXCEPTION_RETURN_NOT_CONFORMED;
        }
        Object cachedObject = null;
        Expression selectionCriteria = getSelectionCriteria();

        // Perform a series of cache checks, in the following order...
        // 1: If selection key or selection object, lookup by primary key.
        // 1.5: If row has sopObject, lookup by its primary key.
        // 2: If selection criteria null, take the first instance in cache.
        // 3: If exact primary key expression, lookup by primary key.
        // 4: If inexact primary key expression, lookup by primary key and see if it conforms.
        // 5: Perform a linear search on the cache, calling doesConform on each object.
        // 6: (Conforming) Search through new objects.
        // Each check is more optimal than the next.
        // Finally: (Conforming) check that any positive result was not deleted in the UnitOfWork.
        // 1: If selection key or selection object, do lookup by primary key.
        Object selectionKey = query.getSelectionId();
        Object selectionObject = query.getSelectionObject();
        if ((selectionKey != null) || (selectionObject != null)) {
            if (selectionKey == null) {
                selectionKey = descriptor.getObjectBuilder().extractPrimaryKeyFromObject(selectionObject, session, true);
                if (selectionKey == null) {
                    // Has a null primary key, so must not exist.
                    return InvalidObject.instance;
                }
                // Must be checked separately as the expression and row is not yet set.
                query.setSelectionId(selectionKey);
            }
            if (query.requiresDeferredLocks()) {
                cachedObject = session.getIdentityMapAccessorInstance().getFromLocalIdentityMapWithDeferredLock(selectionKey, query.getReferenceClass(), false, descriptor);
            } else {
                cachedObject = session.getIdentityMapAccessorInstance().getFromLocalIdentityMap(selectionKey, query.getReferenceClass(), false, descriptor);
            }
        } else {
            // 1.5: If row has sopObject, lookup by its primary key.
            //
            if (translationRow != null && translationRow.hasSopObject()) {
                if (query.requiresDeferredLocks()) {
                    cachedObject = session.getIdentityMapAccessorInstance().getFromLocalIdentityMapWithDeferredLock(descriptor.getObjectBuilder().extractPrimaryKeyFromObject(translationRow.getSopObject(), session), query.getReferenceClass(), false, descriptor);
                } else {
                    cachedObject = session.getIdentityMapAccessorInstance().getFromLocalIdentityMap(descriptor.getObjectBuilder().extractPrimaryKeyFromObject(translationRow.getSopObject(), session), query.getReferenceClass(), false, descriptor);
                }
            } else {
                // 2: If selection criteria null, take any instance in cache.
                //
                if (selectionCriteria == null) {
                    // In future would like to always return something from cache.
                    if (query.shouldConformResultsInUnitOfWork() || descriptor.shouldAlwaysConformResultsInUnitOfWork() || query.shouldCheckCacheOnly() || query.shouldCheckCacheThenDatabase()) {
                        cachedObject = session.getIdentityMapAccessorInstance().getFromIdentityMap(null, query.getReferenceClass(), translationRow, policyToUse, conforming, false, descriptor);
                    }
                } else {
                    // 3: If can extract exact primary key expression, do lookup by primary key.
                    //
                    selectionKey = descriptor.getObjectBuilder().extractPrimaryKeyFromExpression(true, selectionCriteria, translationRow, session);

                    // If an exact primary key was extracted or should check cache by exact
                    // primary key only this will become the final check.
                    if ((selectionKey != null) || query.shouldCheckCacheByExactPrimaryKey()) {
                        if (selectionKey != null) {
                            // Check if key is invalid (null), cannot exist.
                            if (selectionKey == InvalidObject.instance) {
                                return selectionKey;
                            }
                            if (query.requiresDeferredLocks()) {
                                cachedObject = session.getIdentityMapAccessorInstance().getFromLocalIdentityMapWithDeferredLock(selectionKey, query.getReferenceClass(), false, descriptor);
                            } else {
                                cachedObject = session.getIdentityMapAccessorInstance().getFromLocalIdentityMap(selectionKey, query.getReferenceClass(), false, descriptor);
                            }
                            // Because it was exact primary key if the lookup failed then it is not there.
                        }
                    } else {
                        // 4: If can extract inexact primary key, find one object by primary key and
                        // check if it conforms.  Failure of this object to conform however does not
                        // rule out a cache hit.
                        Object inexactSelectionKey = descriptor.getObjectBuilder().extractPrimaryKeyFromExpression(false, selectionCriteria, translationRow, session);// Check for any primary key in expression, may have other stuff.
                        if (inexactSelectionKey != null) {
                            // Check if key is invalid (null), cannot exist.
                            if (selectionKey == InvalidObject.instance) {
                                return selectionKey;
                            }
                            // PERF: Only use deferred lock when required.
                            if (query.requiresDeferredLocks()) {
                                cachedObject = session.getIdentityMapAccessorInstance().getFromLocalIdentityMapWithDeferredLock(inexactSelectionKey, query.getReferenceClass(), false, descriptor);
                            } else {
                                cachedObject = session.getIdentityMapAccessorInstance().getFromLocalIdentityMap(inexactSelectionKey, query.getReferenceClass(), false, descriptor);
                            }
                        } else {
                            CacheKey cacheKey = descriptor.getCachePolicy().checkCacheByIndex(selectionCriteria, translationRow, descriptor, session);
                            if (cacheKey != null) {
                                if (query.requiresDeferredLocks()) {
                                    cacheKey.checkDeferredLock();
                                } else {
                                    cacheKey.checkReadLock();
                                }
                                cachedObject = cacheKey.getObject();
                            }
                        }
                        if (cachedObject != null) {
                            // Must ensure that it matches the expression.
                            try {
                                // PERF: 3639015 - cloning the expression no longer required
                                // when using the root session.
                                ExpressionBuilder builder = selectionCriteria.getBuilder();
                                builder.setSession(session.getRootSession(null));
                                builder.setQueryClass(descriptor.getJavaClass());
                                if (!selectionCriteria.doesConform(cachedObject, session, translationRow, policyToUse)) {
                                    cachedObject = null;
                                }
                            } catch (QueryException exception) {// Ignore if expression too complex.
                                if (query.shouldCheckCacheOnly()) {// Throw on only cache.
                                    throw exception;
                                }
                                cachedObject = null;
                            }
                        }

                        // 5: Perform a linear search of the cache, calling expression.doesConform on each element.
                        // This is a last resort linear time search of the identity map.
                        // This can be avoided by setting check cache by (inexact/exact) primary key on the query.
                        // That flag becomes invalid in the conforming case (bug 2609611: SUPPORT CONFORM RESULT IN UOW IN CONJUNCTION WITH OTHER IN-MEMORY FEATURES)
                        // so if conforming must always do this linear search, but at least only on
                        // objects registered in the UnitOfWork.
                        //
                        boolean conformingButOutsideUnitOfWork = ((query.shouldConformResultsInUnitOfWork() || descriptor.shouldAlwaysConformResultsInUnitOfWork()) && !session.isUnitOfWork());
                        if ((cachedObject == null) && (conforming || (!query.shouldCheckCacheByPrimaryKey() && !conformingButOutsideUnitOfWork))) {
                            // PERF: 3639015 - cloning the expression no longer required
                            // when using the root session
                            if (selectionCriteria != null) {
                                ExpressionBuilder builder = selectionCriteria.getBuilder();
                                builder.setSession(session.getRootSession(null));
                                builder.setQueryClass(descriptor.getJavaClass());
                            }
                            try {
                                cachedObject = session.getIdentityMapAccessorInstance().getFromIdentityMap(selectionCriteria, query.getReferenceClass(), translationRow, policyToUse, conforming, false, descriptor);
                            } catch (QueryException exception) {// Ignore if expression too complex.
                                if (query.shouldCheckCacheOnly()) {// Throw on only cache.
                                    throw exception;
                                }
                            }
                        }
                    }
                }
            }
        }

        // 6: If unit of work search through new objects.
        //
        if (conforming) {
            if (cachedObject == null) {
                if (selectionKey != null) {
                    cachedObject = uow.getObjectFromNewObjects(query.getReferenceClass(), selectionKey);
                } else {
                    // PERF: 3639015 - cloning the expression no longer required
                    // when using the root session
                    if (selectionCriteria != null) {
                        ExpressionBuilder builder = selectionCriteria.getBuilder();
                        builder.setSession(session.getRootSession(null));
                        builder.setQueryClass(descriptor.getJavaClass());
                    }
                    try {
                        cachedObject = uow.getObjectFromNewObjects(selectionCriteria, query.getReferenceClass(), translationRow, policyToUse);
                    } catch (QueryException exception) {
                        // Ignore if expression too complex.
                    }
                }
            }

            // Finally, check that a positive result is not deleted in the Unit Of Work.
            //
            if (cachedObject != null) {
                if (uow.isObjectDeleted(cachedObject)) {
                    if (selectionKey != null) {
                        // In this case return a special value, to notify
                        // that the object was found but null must be returned.
                        return InvalidObject.instance;
                    } else {
                        cachedObject = null;
                    }
                }
            }
        }

        if (cachedObject != null) {
            // Fetch group check, ensure object is fetched.
            if (descriptor.hasFetchGroupManager()) {
                if (descriptor.getFetchGroupManager().isPartialObject(cachedObject)) {
                    FetchGroup fetchGroup = query.getExecutionFetchGroup(descriptor);
                    EntityFetchGroup entityFetchGroup = null;
                    if (fetchGroup!= null){
                        entityFetchGroup = descriptor.getFetchGroupManager().getEntityFetchGroup(fetchGroup);
                    }
                    if (!descriptor.getFetchGroupManager().isObjectValidForFetchGroup(cachedObject, entityFetchGroup)) {
                        //the cached object is partially fetched, and it's fetch group is not a superset of the one in the query, so the cached object is not valid for the query.
                        cachedObject = null;
                    }
                }
            }
        }
        // If only checking the cache, and empty, return invalid, unless it is a unit of work,
        // in which case the parent cache still needs to be checked.
        if ((cachedObject == null) && query.shouldCheckCacheOnly()
                && ((uow == null) ||  (!uow.isNestedUnitOfWork() && descriptor.getCachePolicy().shouldIsolateObjectsInUnitOfWork()))) {
            return InvalidObject.instance;
        }

        return cachedObject;
    }

    /**
     * The statement is no longer require after prepare so can be released.
     */
    @Override
    public void clearStatement() {
        // Only clear the statement if it is an expression query, otherwise the statement may still be needed.
        setSQLStatement(null);
        setSQLStatements(null);
    }

    /**
     * Clone the mechanism for the specified query clone.
     * Should not try to clone statements.
     */
    @Override
    public DatabaseQueryMechanism clone(DatabaseQuery queryClone) {
        DatabaseQueryMechanism clone = (DatabaseQueryMechanism)clone();
        clone.setQuery(queryClone);
        return clone;
    }

    /**
     * Return an expression builder which is valid for us
     */
    public ExpressionBuilder getExpressionBuilder() {
        if (getSelectionCriteria() != null) {
            return getSelectionCriteria().getBuilder();
        }
        return null;
    }

    /**
     * Return the selection criteria of the query.
     */
    @Override
    public Expression getSelectionCriteria() {
        return selectionCriteria;
    }

    /**
     * Return the fields required in the select clause.
     * This must now be called after normalization, so it will get the aliased fields
     */
    public Vector getSelectionFields(SQLSelectStatement statement, boolean includeAllSubclassFields) {
        ObjectLevelReadQuery owner = (ObjectLevelReadQuery)getQuery();
        if (owner.hasPartialAttributeExpressions()) {
            return owner.getPartialAttributeSelectionFields(false);
        }

        Vector fields = NonSynchronizedVector.newInstance();
        if (owner.getExecutionFetchGroup() != null) {
            fields.addAll(owner.getFetchGroupSelectionFields());
        } else {
            if (includeAllSubclassFields) {
                fields.addAll(getDescriptor().getAllSelectionFields(owner));
            } else {
                fields.add(statement.getExpressionBuilder());
            }
        }
        // Add joined fields.
        if (owner.hasJoining()) {
            owner.addJoinSelectionFields(fields, false);
        }
        if (owner.hasAdditionalFields()) {
            // Add additional fields, use for batch reading m-m.
            fields.addAll(owner.getAdditionalFields());
        }
        return fields;
    }

    /**
     * Return true if this is an expression query mechanism.
     */
    @Override
    public boolean isExpressionQueryMechanism() {
        return true;
    }

    /**
     * Return true if this is a statement query mechanism
     */
    @Override
    public boolean isStatementQueryMechanism() {
        return false;
    }

    /**
     * Override super to do nothing.
     */
    @Override
    public void prepare() throws QueryException {
        // Do nothing.
    }

    /**
     * Pre-build the SQL statement from the expression.
     */
    @Override
    public void prepareCursorSelectAllRows() {
        if (getQuery().isReportQuery()) {
            SQLSelectStatement statement = buildReportQuerySelectStatement(false);
            setSQLStatement(statement);
            // For bug 2718118 inheritance with cursors is supported provided there is a read all subclasses view.
        } else if (getDescriptor().hasInheritance() && getDescriptor().getInheritancePolicy().requiresMultipleTableSubclassRead() && getDescriptor().getInheritancePolicy().hasView()) {
            InheritancePolicy inheritancePolicy = getDescriptor().getInheritancePolicy();
            SQLSelectStatement statement = inheritancePolicy.buildViewSelectStatement((ObjectLevelReadQuery)getQuery());
            setSQLStatement(statement);
        } else {
            setSQLStatement(buildNormalSelectStatement());
        }

        super.prepareCursorSelectAllRows();
    }

    /**
     * Pre-build the SQL statement from the expression.
     */
    @Override
    public void prepareDeleteAll() {
        // The query may have been prepared before.
        setCall(null);
        setCalls(null);
        this.deletesByKeys = null;
        prepareDeleteAll(null, false);
    }

    /**
     * Pre-build the SQL statement from the expression.
     * <p>
     * NOTE: A similar pattern also used in method buildDeleteAllStatementsForTempTable():
     *  if you are updating this method consider applying a similar update to that method as well.
     */
    protected void prepareDeleteAll(List<DatabaseTable> tablesToIgnore, boolean isWhereClauseRequired) {
        List<DatabaseTable> tablesInInsertOrder;
        ClassDescriptor descriptor = getDescriptor();
        if (tablesToIgnore == null) {
            // It's original (not a nested) method call.
            tablesInInsertOrder = descriptor.getMultipleTableInsertOrder();
        } else {
            // It's a nested method call: tableInInsertOrder filled with descriptor's tables (in insert order),
            // the tables found in tablesToIgnore are thrown away -
            // they have already been taken care of by the caller.
            // In Employee example, query with reference class Project gets here
            // to handle LPROJECT table; tablesToIgnore contains PROJECT table.
            tablesInInsertOrder = new ArrayList(descriptor.getMultipleTableInsertOrder().size());
            for (DatabaseTable table : descriptor.getMultipleTableInsertOrder()) {
                if (!tablesToIgnore.contains(table)) {
                    tablesInInsertOrder.add(table);
                }
            }
        }

        // cache the flag - used many times
        boolean hasInheritance = descriptor.hasInheritance();

        if (!tablesInInsertOrder.isEmpty()) {
            Expression whereClause = getSelectionCriteria();
            if (tablesToIgnore == null) {
                // It's original (not a nested) method call.
                // Ignore the passed dummy value of isWhereClauseRequired and calculate it here.
                // This value will be passed to all other tables.
                isWhereClauseRequired = whereClause != null;
                if (!isWhereClauseRequired) {
                    Expression additionalExpression = descriptor.getQueryManager().getAdditionalJoinExpression();
                    if (additionalExpression != null) {
                        if (!additionalExpression.equals(descriptor.getQueryManager().getMultipleTableJoinExpression())) {
                            isWhereClauseRequired = true;
                        }
                    }
                }
            }

            SQLSelectCallForModifyAll selectCallForExist = null;

            // Most databases support delete cascade constraints by specifying a ON DELETE CASCADE option when defining foreign key constraints.
            // However some databases which don't support foreign key constraints cannot use delete cascade constraints.
            // Therefore each delete operation should be executed in such a database platform instead of delegating delete cascade constraints.
            boolean supportForeignKeyConstraints = getSession().getPlatform().supportsForeignKeyConstraints();
            boolean supportCascadeOnDelete = supportForeignKeyConstraints && descriptor.isCascadeOnDeleteSetOnDatabaseOnSecondaryTables();
            boolean isSelectCallForNotExistRequired = (tablesToIgnore == null)
                    && (tablesInInsertOrder.size() > 1) && (!supportCascadeOnDelete);

            SQLSelectStatement selectStatementForNotExist = null;
            SQLSelectCallForModifyAll selectCallForNotExist = null;

            // inheritanceExpression is always null in a nested method call.
            Expression inheritanceExpression = null;
            if (tablesToIgnore == null) {
                // It's original (not a nested) method call.
                if (hasInheritance) {
                    if (descriptor.getInheritancePolicy().shouldReadSubclasses()) {
                        inheritanceExpression = descriptor.getInheritancePolicy().getWithAllSubclassesExpression();
                    } else {
                        inheritanceExpression = descriptor.getInheritancePolicy().getOnlyInstancesExpression();
                    }
                }
            }

            SQLSelectStatement selectStatementForExist = createSQLSelectStatementForModifyAll(whereClause);

            // Main Case: Descriptor is mapped to more than one table and/or the query references other tables
            boolean isMainCase = selectStatementForExist.requiresAliases();
            if (isMainCase) {
                if (isWhereClauseRequired) {
                    if (tablesToIgnore == null && shouldUseTempStorageForOuterJoinedSharedTable(selectStatementForExist)
                            && canDeleteAllUsingKeysInTempTable()) {
                        prepareDeleteAllUsingTempStorage();
                        return;
                    }
                    if (getExecutionSession().getPlatform().shouldAlwaysUseTempStorageForModifyAll() && tablesToIgnore == null) {
                        // currently DeleteAll using Oracle anonymous block is not implemented
                        if(!getExecutionSession().getPlatform().isOracle()) {
                            prepareDeleteAllUsingTempStorage();
                            return;
                        }
                    }

                    if (isSelectCallForNotExistRequired) {
                        selectStatementForNotExist = createSQLSelectStatementForModifyAll(null, null, descriptor, true, false);
                        selectCallForNotExist = selectStatementForNotExist.buildCallForModifyAll(getSession());
                    }
                } else {
                    //whereClause = null
                    if (getExecutionSession().getPlatform().shouldAlwaysUseTempStorageForModifyAll() && tablesToIgnore == null) {
                        // currently DeleteAll using Oracle anonymous block is not implemented
                        if (!getExecutionSession().getPlatform().isOracle()) {
                            // the only case to handle without temp storage is inheritance root without inheritanceExpression:
                            // in this case all generated delete calls will have no where clauses.
                            if (hasInheritance && !(inheritanceExpression == null && descriptor.getInheritancePolicy().isRootParentDescriptor())) {
                                prepareDeleteAllUsingTempStorage();
                                return;
                            }
                        }
                    }
                }
            } else {
                // simple case: Descriptor is mapped to a single table and the query references no other tables.
                if (isWhereClauseRequired) {
                    if (getExecutionSession().getPlatform().shouldAlwaysUseTempStorageForModifyAll() && tablesToIgnore == null) {
                        // currently DeleteAll using Oracle anonymous block is not implemented
                        if (!getExecutionSession().getPlatform().isOracle()) {
                            // if there are derived classes with additional tables - use temporary storage
                            if (hasInheritance && descriptor.getInheritancePolicy().hasMultipleTableChild()) {
                                prepareDeleteAllUsingTempStorage();
                                return;
                            }
                        }
                    }
                }
            }

            // Don't use selectCallForExist in case there is no whereClause -
            // a simpler sql will be created if possible.
            if (isWhereClauseRequired) {
                selectCallForExist = selectStatementForExist.buildCallForModifyAll(getSession());
            }

            if (isMainCase) {
                // Main case: Descriptor is mapped to more than one table and/or the query references other tables
                //
                // Add and prepare to a call a delete statement for each table.
                // In the case of multiple tables, build the sql statements list in insert order. When the
                // actual SQL calls are sent they are sent in the reverse of this order.
                for (DatabaseTable table : tablesInInsertOrder) {
                    Collection<DatabaseField> primaryKeyFields = getPrimaryKeyFieldsForTable(table);
                    SQLDeleteStatement deleteStatement;

                    // In Employee example, query with reference class:
                    //   Employee will build "EXISTS" for SALARY and "NOT EXISTS" for EMPLOYEE;
                    //   LargeProject will build "EXISTS" for LPROJECT and "NOT EXISTS" for Project.
                    // The situation is a bit more complex if more than two levels of inheritance is involved:
                    // both "EXISTS" and "NOT EXISTS" used for the "intermediate" (not first and not last) tables.
                    if (!isSelectCallForNotExistRequired) {
                        // isSelectCallForNotExistRequired == false:
                        // either tablesToIgnore != null: it's a nested method call.
                        // Example:
                        // In Employee example, query with reference class
                        //   Project will get here to handle LPROJECT table
                        // or tablesInInsertOrder.size() == 1: there is only one table,
                        // but there is joining to at least one other table (otherwise would've been isMainCase==false).
                        //
                        // Note that buildDeleteAllStatement ignores inheritanceExpression if selectCallForExist!=null.
                        deleteStatement = buildDeleteAllStatement(table, inheritanceExpression, selectCallForExist, selectStatementForExist, null, null, primaryKeyFields);
                    } else {
                        // isSelectCallForNotExistRequired==true: original call, multiple tables.

                        // indicates whether the table is the last in insertion order
                        boolean isLastTable = table.equals(tablesInInsertOrder.get(tablesInInsertOrder.size() - 1));

                        if (inheritanceExpression == null) {
                            if(isLastTable) {
                                // In Employee example, query with reference class Employee calls this for SALARY table;
                                deleteStatement = buildDeleteAllStatement(table, null, selectCallForExist, selectStatementForExist, null, null, primaryKeyFields);
                            } else {
                                // In Employee example, query with reference class Employee calls this for EMPLOYEE table
                                deleteStatement = buildDeleteAllStatement(table, null, null, null, selectCallForNotExist, selectStatementForNotExist, primaryKeyFields);
                            }
                        } else {
                            // there is inheritance
                            if (table.equals(descriptor.getMultipleTableInsertOrder().get(0))) {
                                // This is the highest table in inheritance hierarchy - the one that contains conditions
                                // (usually class indicator fields) that defines the class identity.
                                // inheritanceExpression is for this table (it doesn't reference any other tables).
                                // In Employee example, query with reference class LargeProject calls this for PROJECT table
                                deleteStatement = buildDeleteAllStatement(table, inheritanceExpression, null, null, selectCallForNotExist, selectStatementForNotExist, primaryKeyFields);
                            } else {
                                ClassDescriptor desc = getHighestDescriptorMappingTable(table);
                                if (desc == descriptor) {
                                    if (isLastTable) {
                                        // In Employee example, query with reference class LargeProject calls this for LPROJECT table;
                                        deleteStatement = buildDeleteAllStatement(table, null, selectCallForExist, selectStatementForExist, null, null, primaryKeyFields);
                                    } else {
                                        // Class has multiple tables that are not inherited.
                                        // In extended Employee example:
                                        //   Employee2 class inherits from Employee and
                                        //     mapped to two additional tables: EMPLOYEE2 and SALARY2.
                                        //   Query with reference class Employee2 calls this for EMPLOYEE2 table.
                                        deleteStatement = buildDeleteAllStatement(table, null, null, null, selectCallForNotExist, selectStatementForNotExist, primaryKeyFields);
                                    }
                                } else {
                                    // This table is mapped through descriptor that stands higher in inheritance hierarchy
                                    // (but not the highest one - this is taken care in another case).
                                    //
                                    // inheritanceSelectStatementForExist is created for the higher descriptor,
                                    // but the inheritance expression from the current descriptor is used.
                                    // Note that this trick doesn't work in case the higher descriptor was defined with
                                    // inheritance policy set not to read subclasses
                                    // (descriptor.getInheritancePolicy().dontReadSubclassesOnQueries()).
                                    // In that case inheritance expression for the higher descriptor can't
                                    // be removed - it still appears in the sql and collides with the inheritance
                                    // expression from the current descriptor - the selection expression is never true.
                                    //
                                    // In extended Employee example:
                                    //   VeryLargeProject inherits from LargeProject,
                                    //     mapped to an additional table VLPROJECT;
                                    //   VeryVeryLargeProject inherits from VeryLargeProject,
                                    //     mapped to the same tables as it's parent.
                                    //
                                    // Note that this doesn't work in case LargeProject descriptor was set not to read subclasses:
                                    // in that case the selection expression will have (PROJ_TYPE = 'L') AND (PROJ_TYPE = 'V')
                                    //
                                    //bug 413765: this can only be called when selectCallForExist!=null.  Other classes might use this table
                                    // and be deleted if the inheritance info isn't included.
                                    if(isLastTable && selectCallForExist!=null) {
                                        // In extended Employee example:
                                        //   Query with reference class VeryVeryLargeProject calls this for VLPROJECT table.
                                        deleteStatement = buildDeleteAllStatement(table, null, selectCallForExist, selectStatementForExist, null, null, primaryKeyFields);
                                    } else {
                                        // In extended Employee example:
                                        //   Query with reference class VeryLargeProject calls this for LPROJECT table.
                                        // Note that both EXISTS and NOT EXISTS clauses created.
                                        SQLSelectStatement inheritanceSelectStatementForExist = createSQLSelectStatementForModifyAll(null, inheritanceExpression, desc, true, true);
                                        SQLSelectCallForModifyAll inheritanceSelectCallForExist = inheritanceSelectStatementForExist.buildCallForModifyAll(getSession());
                                        deleteStatement = buildDeleteAllStatement(table, null, inheritanceSelectCallForExist, inheritanceSelectStatementForExist, selectCallForNotExist, selectStatementForNotExist, primaryKeyFields);
                                    }
                                }
                            }
                        }
                    }

                    if (descriptor.getTables().size() > 1) {
                        getSQLStatements().add(deleteStatement);
                    } else {
                        setSQLStatement(deleteStatement);
                    }
                    // Only delete from first table if delete is cascaded on the database.
                    if (supportCascadeOnDelete) {
                        break;
                    }
                }
            } else {
                // A simple case:
                //   there is only one table mapped to the descriptor, and
                //   selection criteria doesn't reference any other tables
                // A simple sql call with no subselect should be built.
                // In Employee example, query with reference class:
                //   Project will build a simple sql call for PROJECT(and will make nested method calls for LargeProject and SmallProject);
                //   SmallProject will build a simple sql call for PROJECT
                setSQLStatement(buildDeleteAllStatement(descriptor.getDefaultTable(), inheritanceExpression, selectCallForExist, selectStatementForExist, null, null, null));
            }

            if (selectCallForExist == null) {
                // Getting there means there is no whereClause.
                // To handle the mappings selectCallForExist may be required in this case, too.
                if (hasInheritance && (tablesToIgnore != null || inheritanceExpression != null)) {
                    // The only case NOT to create the call for no whereClause is either no inheritance,
                    // or it's an original (not a nested) method call and there is no inheritance expression.
                    // In Employee example:
                    //   query with reference class Project and no where clause for m-to-m mapping generates:
                    //     DELETE FROM EMP_PROJ;
                    //   as opposed to query with reference class SmallProject:
                    //     DELETE FROM EMP_PROJ WHERE EXISTS(SELECT PROJ_ID FROM PROJECT WHERE (PROJ_TYPE = ?) AND PROJ_ID = EMP_PROJ.PROJ_ID).
                    //
                    selectCallForExist = selectStatementForExist.buildCallForModifyAll(getSession());
                }
            }

            // Add statements for ManyToMany and DirectCollection mappings
            List<SQLDeleteStatement> deleteStatementsForMappings = buildDeleteAllStatementsForMappings(selectCallForExist, selectStatementForExist, tablesToIgnore == null);
            if(!deleteStatementsForMappings.isEmpty()) {
                if(getSQLStatement() != null) {
                    getSQLStatements().add(getSQLStatement());
                    setSQLStatement(null);
                }
                getSQLStatements().addAll(deleteStatementsForMappings);
            }
        } else if (!buildDeleteAllStatementsForMappings(null, null, false).isEmpty()) {
            // A subclass without a table of its own has mappings with a collection or join table.
            SQLSelectStatement selectStatementForExist = createSQLSelectStatementForModifyAll(getSelectionCriteria());
            getSQLStatements().addAll(buildDeleteAllStatementsForMappings(selectStatementForExist.buildCallForModifyAll(getSession()), selectStatementForExist, false));
        }

        // TBD: should we ignore subclasses in case descriptor doesn't want us to read them in?
        //** Currently in this code we do ignore.
        //** If it will be decided that we need to handle children in all cases
        //** the following statement should be changed to: boolean shouldHandleChildren = hasInheritance && descriptor.getInheritancePolicy().hasChildren();
        boolean shouldHandleChildren = hasInheritance && descriptor.getInheritancePolicy().hasChildren() && descriptor.getInheritancePolicy().shouldReadSubclasses();

        // Perform a nested method call for each child
        if (shouldHandleChildren) {
            // In Employee example: query for Project will make nested calls to
            // LargeProject and SmallProject and ask them to ignore PROJECT table
            List<DatabaseTable> tablesToIgnoreForChildren = new ArrayList<>();
            // The tables this descriptor has ignored, its children also should ignore.
            if (tablesToIgnore != null) {
                tablesToIgnoreForChildren.addAll(tablesToIgnore);
            }

            // If the descriptor reads subclasses there is no need for
            // subclasses to process its tables for the second time.
            if (descriptor.getInheritancePolicy().shouldReadSubclasses()) {
                tablesToIgnoreForChildren.addAll(tablesInInsertOrder);
            }

            Iterator<ClassDescriptor> it = descriptor.getInheritancePolicy().getChildDescriptors().iterator();
            while (it.hasNext()) {
                // Define the same query for the child
                ClassDescriptor childDescriptor = it.next();

                // Most databases support delete cascade constraints by specifying a ON DELETE CASCADE option when defining foreign key constraints.
                // However some databases which don't support foreign key constraints cannot use delete cascade constraints.
                // Therefore each delete operation should be executed in such a database platform instead of delegating delete cascade constraints.
                boolean supportForeignKeyConstraints = getSession().getPlatform().supportsForeignKeyConstraints();
                boolean supportCascadeOnDelete = supportForeignKeyConstraints && childDescriptor.isCascadeOnDeleteSetOnDatabaseOnSecondaryTables();
                // The database deletes the rows of the additional tables if it cascades
                if (!supportCascadeOnDelete || childDescriptor.getTables().size() == descriptor.getTables().size() ||
                    (childDescriptor.getInheritancePolicy().hasMultipleTableChild()))
                {
                    DeleteAllQuery childQuery = new DeleteAllQuery();
                    childQuery.setReferenceClass(childDescriptor.getJavaClass());
                    childQuery.setSelectionCriteria(getSelectionCriteria());
                    childQuery.setDescriptor(childDescriptor);
                    childQuery.setSession(getSession());

                    ExpressionQueryMechanism childMechanism = (ExpressionQueryMechanism)childQuery.getQueryMechanism();
                    childMechanism.deletedDescriptor = getDeletedDescriptor();
                    // nested call
                    childMechanism.prepareDeleteAll(tablesToIgnoreForChildren, isWhereClauseRequired);

                    // Copy the statements from child query mechanism.
                    // In Employee example query for Project will pick up a statement for
                    // LPROJECT table from LargeProject and nothing from SmallProject.
                    List<SQLStatement> childStatements = new ArrayList<>();
                    if (childMechanism.getCall() != null) {
                        childStatements.add(childMechanism.getSQLStatement());
                    } else if(childMechanism.getSQLStatements() != null) {
                        childStatements.addAll(childMechanism.getSQLStatements());
                    }
                    if (!childStatements.isEmpty()) {
                        if (this.statementDescriptors == null) {
                            this.statementDescriptors = new IdentityHashMap<>();
                        }
                        childStatements.forEach(statement -> this.statementDescriptors.put(statement, childDescriptor));
                        if (childMechanism.statementDescriptors != null) {
                            this.statementDescriptors.putAll(childMechanism.statementDescriptors);
                        }
                        if (getSQLStatement() != null) {
                            getSQLStatements().add(getSQLStatement());
                            setSQLStatement(null);
                        }
                        getSQLStatements().addAll(childStatements);
                    }
                }
            }
        }

        // Nested method call doesn't need to call this.
        if (tablesToIgnore == null) {
            ((DeleteAllQuery)getQuery()).setIsPreparedUsingTempStorage(false);
            List<SQLStatement> keyStatements = new ArrayList<>();
            List<DeleteByKeys> deletes = buildDeletesByKeys(keyStatements);
            this.statementDescriptors = null;
            if (keyStatements.isEmpty()) {
                super.prepareDeleteAll();
            } else {
                prepareDeleteAllByKeys(deletes, keyStatements);
            }
        }
    }

    /**
     * Find the statements that select the objects with a table, for instance a collection table, of which an earlier
     * statement deletes rows: they would select other objects then. Return how to delete with keys instead.
     *
     * @param keyStatements the statements that read the keys are added to this list
     * @return one element for each statement, null if the statement is always right or there are no keys for it
     */
    private List<DeleteByKeys> buildDeletesByKeys(List<SQLStatement> keyStatements) {
        List<SQLStatement> statements = getSQLStatements();
        // The fields to read for each class.
        Map<ClassDescriptor, List<DatabaseField>> fieldsToRead = new LinkedHashMap<>();
        List<DeleteByKeys> deletes = new ArrayList<>(statements.size());
        for (int index = 0; index < statements.size(); index++) {
            deletes.add(null);
            if (!(statements.get(index) instanceof SQLDeleteAllStatement statement) || statement.getSelectCallForExist() == null) {
                continue;
            }
            List<Integer> changedBy = new ArrayList<>();
            // The statements are executed in reverse order.
            for (int earlier = index + 1; earlier < statements.size(); earlier++) {
                if (isTableRead(((SQLDeleteStatement) statements.get(earlier)).getTable(), statement.getSelectCallForExist())) {
                    changedBy.add(earlier);
                }
            }
            List<DatabaseField> sourceFields = statement.getAliasedFieldsForExpression();
            List<DatabaseField> targetFields = statement.getOriginalFieldsForJoin();
            if (targetFields == null) {
                // The statement has the WHERE clause of the SELECT, without a join to its own table.
                sourceFields = targetFields = new ArrayList<>(getPrimaryKeyFieldsForTable(statement.getTable()));
            }
            ClassDescriptor owner = this.statementDescriptors == null ? getDescriptor()
                    : this.statementDescriptors.getOrDefault(statement, getDescriptor());
            if (changedBy.isEmpty()) {
                continue;
            }
            // The primary key may be unique only within a tenant.
            List<DatabaseField> tenantFields = getTenantFields(owner, statement.getTable());
            tenantFields.removeAll(targetFields);
            if (!tenantFields.isEmpty()) {
                sourceFields = new ArrayList<>(sourceFields);
                sourceFields.addAll(tenantFields);
                targetFields = new ArrayList<>(targetFields);
                targetFields.addAll(tenantFields);
            }
            List<DatabaseField> fields = fieldsToRead.computeIfAbsent(owner, key -> new ArrayList<>());
            List<Integer> positions = new ArrayList<>(sourceFields.size());
            for (DatabaseField field : sourceFields) {
                if (!fields.contains(field)) {
                    fields.add(field);
                }
                positions.add(fields.indexOf(field));
            }
            int keyCallIndex = statements.size() + List.copyOf(fieldsToRead.keySet()).indexOf(owner);
            deletes.set(index, new DeleteByKeys(statement.getTable(), targetFields, keyCallIndex, positions, changedBy,
                    hasReferenceToTable(getDescriptor(), statement.getTable())));
        }
        fieldsToRead.forEach((descriptor, fields) -> keyStatements.add(createSQLSelectStatementForKeys(descriptor, fields)));
        return deletes;
    }

    private static List<DatabaseField> getTenantFields(ClassDescriptor descriptor, DatabaseTable table) {
        List<DatabaseField> fields = new ArrayList<>();
        if (descriptor.hasMultitenantPolicy() && descriptor.getMultitenantPolicy() instanceof SingleTableMultitenantPolicy policy) {
            for (DatabaseField field : policy.getTenantDiscriminatorFields().keySet()) {
                if (table.equals(field.getTable())) {
                    fields.add(field);
                }
            }
        }
        return fields;
    }

    /**
     * Return true if the SQL of the call contains the name of the table.
     * It is searched in the SQL, because the criteria may contain SQL fragments.
     * Finding it by mistake, for instance as the name of a column, is harmless: the keys are only used if the
     * criteria really select other objects.
     */
    private static boolean isTableRead(DatabaseTable table, SQLSelectCallForModifyAll selectCall) {
        return Pattern.compile("(?<![\\w$])" + Pattern.quote(table.getName()) + "(?![\\w$])", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE)
                .matcher(selectCall.call().getSQLString()).find();
    }

    /**
     * Return the statement that reads the fields of the objects selected by the criteria.
     */
    private SQLSelectStatement createSQLSelectStatementForKeys(ClassDescriptor descriptor, List<DatabaseField> fields) {
        Expression whereClause = getSelectionCriteria() == null ? null : getSelectionCriteria().clone();
        ExpressionBuilder builder = whereClause == null ? new ExpressionBuilder() : whereClause.getBuilder();
        ReportQuery reportQuery = new ReportQuery(descriptor.getJavaClass(), builder);
        reportQuery.setDescriptor(descriptor);
        for (DatabaseField field : fields) {
            if (field.getType() == String.class || field.getType() == Character.class || field.getType() == char.class) {
                // Read the whole value of a CHAR column. Without its trailing blanks, it isn't equal to a parameter on Oracle.
                field = field.clone();
                field.setSqlType(Types.VARCHAR);
            }
            reportQuery.addAttribute("", builder.getField(field));
        }
        reportQuery.setSelectionCriteria(whereClause);
        reportQuery.setSession(getSession());
        ExpressionQueryMechanism mechanism = (ExpressionQueryMechanism) reportQuery.getQueryMechanism();
        SQLSelectStatement selectStatement;
        if (isSubclassOfDeletedClass(descriptor)) {
            reportQuery.setSelectionCriteria(addFilterOfDelete(whereClause, builder));
            builder.setWasAdditionJoinCriteriaUsed(true);
            selectStatement = mechanism.buildReportQuerySelectStatement(false, true, getTypeExpression(descriptor), false);
        } else {
            selectStatement = mechanism.buildReportQuerySelectStatement(false);
        }
        reportQuery.setSession(null);
        return selectStatement;
    }

    /**
     * Prepare the calls that delete the rows, followed by those that read the keys. The statements that delete by key
     * depend on the number of keys, they are built during the execution.
     */
    private void prepareDeleteAllByKeys(List<DeleteByKeys> deletes, List<SQLStatement> keyStatements) {
        this.deletesByKeys = deletes;
        getSQLStatements().addAll(keyStatements);
        setCallFromStatement();
        clearStatement();
        for (int index = 0; index < getCalls().size(); index++) {
            if (index < deletes.size()) {
                getCalls().get(index).returnNothing();
            } else {
                getCalls().get(index).returnManyRows();
            }
        }
        prepareCall();
        dontBatchCalls();
    }

    /**
     * Execute each statement at once: a statement in a batch has no row count, and doesn't fail before the batch is
     * executed, but the next statements depend on both.
     */
    private void dontBatchCalls() {
        for (DatasourceCall call : getCalls()) {
            if (call instanceof DatabaseCall databaseCall) {
                databaseCall.setBatchExecutionSupported(false);
            }
        }
    }

    /**
     * INTERNAL:
     * Delete the objects selected by the criteria.
     * If deleting the rows of one table may change the result of the criteria, the keys of all objects are read before.
     */
    @Override
    public Integer deleteAll() throws DatabaseException {
        return this.deletesByKeys == null ? super.deleteAll() : executeInTransaction(this::deleteAllOnEachConnection);
    }

    /**
     * With partitioning, the statements may be executed on several connections. Each has its own rows, so the keys
     * of one must not be used on another one, and the criteria can still be right on one but not on another one.
     */
    private Integer deleteAllOnEachConnection() {
        DatabaseQuery query = getQuery();
        if (getExecutionSession() instanceof ServerSession server) {
            // It is in a transaction, otherwise a client session is used.
            Collection<Accessor> connections = server.acquireAccessors(null, query.getTranslationRow(), query);
            Integer result;
            try {
                result = deleteAllOnEachConnection(connections);
            } catch (RuntimeException | Error exception) {
                query.setAccessors(connections);
                try {
                    server.releaseConnectionAfterCall(query);
                } catch (RuntimeException releaseException) {
                    if (releaseException != exception) {
                        exception.addSuppressed(releaseException);
                    }
                }
                throw exception;
            }
            query.setAccessors(connections);
            server.releaseConnectionAfterCall(query);
            return result;
        }
        Collection<Accessor> connections = null;
        if (getExecutionSession() instanceof ClientSession client) {
            connections = client.getPartitionAccessors(null, query.getTranslationRow(), query);
            if (connections == null) {
                // There may be several ones, too, if a query with another policy was executed before.
                connections = client.acquireDefaultAccessors();
            }
        }
        return connections == null ? deleteAllByKeys(null) : deleteAllOnEachConnection(connections);
    }

    private Integer deleteAllOnEachConnection(Collection<Accessor> connections) {
        Integer result = null;
        try {
            for (Accessor connection : List.copyOf(connections)) {
                int rowCount = deleteAllByKeys(connection);
                // Not the sum, the databases may be replicas. Zero would mean that nothing was deleted at all.
                if (result == null || rowCount != 0) {
                    result = rowCount;
                }
            }
        } finally {
            getQuery().setAccessors(null);
        }
        return result;
    }

    /** Execute the call on the connection, or on the connection of the session if it is null. */
    private Object executeCall(DatasourceCall call, Accessor connection) {
        if (connection != null) {
            // The session resets it after each call.
            getQuery().setAccessors(List.of(connection));
        }
        return executeCall(call);
    }

    /**
     * Read the keys, and delete the rows with the criteria as long as they select the same objects, then with the keys.
     * The keys are read again to find out, but only if rows were deleted that the criteria read.
     */
    private Integer deleteAllByKeys(Accessor connection) {
        int size = this.deletesByKeys.size();
        List<List<AbstractRecord>> keyRows = new ArrayList<>();
        for (DatasourceCall keyCall : getCalls().subList(size, getCalls().size())) {
            keyRows.add(readKeys(keyCall, connection));
        }
        int[] rowCounts = new int[size];
        // The indexes of the calls that don't return the same keys any more.
        Set<Integer> changedKeyCalls = new HashSet<>();
        // Deletion must occur in reverse order.
        for (int index = size - 1; index >= 0; index--) {
            DeleteByKeys delete = this.deletesByKeys.get(index);
            if (delete != null && delete.changedBy().stream().anyMatch(earlier -> rowCounts[earlier] != 0)) {
                int keyCallIndex = delete.keyCallIndex();
                List<AbstractRecord> rows = keyRows.get(keyCallIndex - size);
                if (!changedKeyCalls.contains(keyCallIndex)) {
                    if (hasSameValues(rows, readKeys(getCalls().get(keyCallIndex), connection))) {
                        rowCounts[index] = (Integer) executeCall(getCalls().get(index), connection);
                        continue;
                    }
                    changedKeyCalls.add(keyCallIndex);
                }
                List<List<Object>> keys = getKeys(delete, rows);
                // The rows may refer to each other, several statements could violate the foreign key.
                int maxKeys = getMaxKeysInDelete(delete);
                for (int start = 0; start < keys.size(); start += maxKeys) {
                    rowCounts[index] += deleteRows(delete, keys.subList(start, Math.min(start + maxKeys, keys.size())), connection);
                }
            } else {
                rowCounts[index] = (Integer) executeCall(getCalls().get(index), connection);
            }
        }
        // Return the number of rows removed from the first table in insert order.
        return rowCounts[0];
    }

    @SuppressWarnings("unchecked")
    private List<AbstractRecord> readKeys(DatasourceCall keyCall, Accessor connection) {
        return (List<AbstractRecord>) executeCall(keyCall, connection);
    }

    private static boolean hasSameValues(List<AbstractRecord> rows, List<AbstractRecord> otherRows) {
        // CacheId also compares the contents of a byte[], for instance of a UUID.
        Set<CacheId> values = new HashSet<>();
        rows.forEach(row -> values.add(new CacheId(row.getValues().toArray())));
        Set<CacheId> otherValues = new HashSet<>();
        otherRows.forEach(row -> otherValues.add(new CacheId(row.getValues().toArray())));
        return values.equals(otherValues);
    }

    private static List<List<Object>> getKeys(DeleteByKeys delete, List<AbstractRecord> rows) {
        Set<List<Object>> keys = new LinkedHashSet<>();
        for (AbstractRecord row : rows) {
            List<Object> key = new ArrayList<>(delete.positions().size());
            for (int position : delete.positions()) {
                key.add(row.getValues().get(position));
            }
            // No row refers to null.
            if (!key.contains(null)) {
                keys.add(key);
            }
        }
        return new ArrayList<>(keys);
    }

    private int getMaxKeysInDelete(DeleteByKeys delete) {
        int keySize = delete.keyFields().size();
        DatasourcePlatform platform = (DatasourcePlatform) getExecutionSession().getDatasourcePlatform();
        if (delete.hasSelfReference() && !(keySize > 1 && platform.isDerby())) {
            return (platform.isSQLServer() || platform.isSybase()
                    ? MAX_KEY_VALUES_IN_DELETE_WITH_SELF_REFERENCE_SQL_SERVER : MAX_KEY_VALUES_IN_DELETE_WITH_SELF_REFERENCE) / keySize;
        }
        return keySize == 1 ? MAX_KEYS_IN_DELETE : Math.max(1, MAX_COMPOSITE_KEY_VALUES_IN_DELETE / keySize);
    }

    /**
     * Return true if the class, one of its subclasses or embeddables has a relationship with a foreign key to the table.
     */
    private static boolean hasReferenceToTable(ClassDescriptor descriptor, DatabaseTable table) {
        for (DatabaseMapping mapping : descriptor.getMappings()) {
            ClassDescriptor referenceDescriptor = mapping.getReferenceDescriptor();
            if (referenceDescriptor != null && !mapping.isManyToManyMapping()
                    && (mapping.isAggregateObjectMapping() ? hasReferenceToTable(referenceDescriptor, table) : referenceDescriptor.getTables().contains(table))) {
                return true;
            }
        }
        return descriptor.hasInheritance()
                && descriptor.getInheritancePolicy().getChildDescriptors().stream().anyMatch(child -> hasReferenceToTable(child, table));
    }

    private int deleteRows(DeleteByKeys delete, List<List<Object>> keys, Accessor connection) {
        SQLDeleteStatement statement = buildDeleteStatementForDeleteAllQuery(delete.table());
        statement.setWhereClause(buildKeyExpression(new ExpressionBuilder(), delete.keyFields(), keys));
        DatabaseCall deleteCall = statement.buildCall(getSession());
        deleteCall.setQuery(getQuery());
        deleteCall.returnNothing();
        configureDatabaseCall(deleteCall);
        deleteCall.prepare(getExecutionSession());
        deleteCall.setBatchExecutionSupported(false);
        return (Integer) executeCall(deleteCall, connection);
    }

    /**
     * Return the expression that selects the rows with the keys.
     * The keys are split in halves to avoid a deeply nested expression.
     */
    private static Expression buildKeyExpression(ExpressionBuilder builder, List<DatabaseField> keyFields, List<List<Object>> keys) {
        if (keyFields.size() == 1 && keys.size() <= MAX_KEYS_IN_DELETE) {
            return builder.getField(keyFields.get(0)).in(keys.stream().map(key -> key.get(0)).toList());
        }
        if (keys.size() > 1) {
            int half = keys.size() / 2;
            return buildKeyExpression(builder, keyFields, keys.subList(0, half))
                    .or(buildKeyExpression(builder, keyFields, keys.subList(half, keys.size())));
        }
        Expression result = null;
        for (int i = 0; i < keyFields.size(); i++) {
            Expression comparison = builder.getField(keyFields.get(i)).equal(keys.get(0).get(i));
            result = result == null ? comparison : result.and(comparison);
        }
        return result;
    }

    protected void prepareDeleteAllUsingTempStorage() {
        if(getExecutionSession().getPlatform().supportsTempTables()) {
            prepareDeleteAllUsingTempTables();
        } else {
            throw QueryException.tempTablesNotSupported(getQuery(), getExecutionSession().getPlatform().getClass().getSimpleName());
        }
    }

    protected void prepareDeleteAllUsingTempTables() {
        getSQLStatements().addAll(buildStatementsForDeleteAllForTempTables());
        ((DeleteAllQuery)getQuery()).setIsPreparedUsingTempStorage(true);
        super.prepareDeleteAll();
        dontBatchCalls();
    }

    // Create SQLDeleteAllStatements for mappings that may be responsible for references
    // to the objects to be deleted
    // in the tables NOT mapped to any class: ManyToManyMapping and DirectCollectionMapping
    /**
     *
     * NOTE: A similar pattern also used in method buildDeleteAllStatementsForMappingsWithTempTable:
     *  if you are updating this method consider applying a similar update to that method as well.
     *
     * @return {@code List<SQLDeleteStatement>}
     */
    protected List<SQLDeleteStatement> buildDeleteAllStatementsForMappings(SQLSelectCallForModifyAll selectCallForExist, SQLSelectStatement selectStatementForExist, boolean dontCheckDescriptor) {
        List<SQLDeleteStatement> deleteStatements = new ArrayList<>();
        ClassDescriptor descriptor = getDescriptor();
        for (DatabaseMapping mapping : descriptor.getMappings()) {
            if (mapping.isForeignReferenceMapping()) {
                List<DatabaseField> sourceFields = null;
                List<DatabaseField> targetFields = null;
                if (mapping.isDirectCollectionMapping()) {
                    if (shouldBuildDeleteStatementForMapping((DirectCollectionMapping)mapping, dontCheckDescriptor, descriptor)) {
                        sourceFields = ((DirectCollectionMapping)mapping).getSourceKeyFields();
                        targetFields = ((DirectCollectionMapping)mapping).getReferenceKeyFields();
                    }
                } else if (mapping.isAggregateCollectionMapping()) {
                    if (shouldBuildDeleteStatementForMapping((AggregateCollectionMapping)mapping, dontCheckDescriptor, descriptor)) {
                        sourceFields = ((AggregateCollectionMapping)mapping).getSourceKeyFields();
                        targetFields = ((AggregateCollectionMapping)mapping).getTargetForeignKeyFields();
                    }
                } else if (mapping.isManyToManyMapping()) {
                    if (shouldBuildDeleteStatementForMapping((ManyToManyMapping)mapping, dontCheckDescriptor, descriptor)) {
                        RelationTableMechanism relationTableMechanism = ((ManyToManyMapping)mapping).getRelationTableMechanism();
                        sourceFields = relationTableMechanism.getSourceKeyFields();
                        targetFields = relationTableMechanism.getSourceRelationKeyFields();
                    }
                } else if (mapping.isOneToOneMapping()) {
                    RelationTableMechanism relationTableMechanism = ((OneToOneMapping)mapping).getRelationTableMechanism();
                    if (relationTableMechanism != null) {
                        if (shouldBuildDeleteStatementForMapping((OneToOneMapping)mapping, dontCheckDescriptor, descriptor)) {
                            sourceFields = relationTableMechanism.getSourceKeyFields();
                            targetFields = relationTableMechanism.getSourceRelationKeyFields();
                        }
                    }
                }
                if (sourceFields != null) {
                    deleteStatements.add(buildDeleteAllStatementForMapping(selectCallForExist, selectStatementForExist, sourceFields, targetFields));
                }
            }
        }
        return deleteStatements;
    }

    protected SQLSelectStatement createSQLSelectStatementForModifyAll(Expression whereClause) {
        return createSQLSelectStatementForModifyAll(whereClause, null, getDescriptor(), false, true);
    }

    /**
     * Customary inheritance expression is required for DeleteAllQuery and UpdateAllQuery preparation.
     * Ability to switch off AdditionalJoinExpression is required for DeleteAllQuery.
     */
    protected SQLSelectStatement createSQLSelectStatementForModifyAll(Expression whereClause, Expression inheritanceExpression,
                                 ClassDescriptor desc, boolean useCustomaryInheritanceExpression, boolean shouldUseAdditionalJoinExpression)
    {
        ExpressionBuilder builder;
        if(whereClause != null) {
            whereClause = whereClause.clone();
            builder = whereClause.getBuilder();
        } else {
            builder = new ExpressionBuilder();
        }

        ReportQuery reportQuery = new ReportQuery(desc.getJavaClass(), builder);
        reportQuery.setDescriptor(desc);
        reportQuery.setShouldRetrieveFirstPrimaryKey(true);
        reportQuery.setSelectionCriteria(whereClause);
        reportQuery.setSession(getSession());

        if (isSubclassOfDeletedClass(desc)) {
            reportQuery.setSelectionCriteria(addFilterOfDelete(whereClause, builder));
            // Otherwise the additional criteria of the subclass are added for the selected key.
            builder.setWasAdditionJoinCriteriaUsed(true);
            useCustomaryInheritanceExpression = true;
            inheritanceExpression = getTypeExpression(desc);
            shouldUseAdditionalJoinExpression = false;
        }

        SQLSelectStatement selectStatement = ((ExpressionQueryMechanism)reportQuery.getQueryMechanism()).buildReportQuerySelectStatement(false, useCustomaryInheritanceExpression, inheritanceExpression, shouldUseAdditionalJoinExpression);
        reportQuery.setSession(null);
        return selectStatement;
    }




    protected SQLSelectStatement createSQLSelectStatementForAssignedExpressionForUpdateAll(Expression value)
    {
        ReportQuery reportQuery = new ReportQuery(getQuery().getReferenceClass(), value.getBuilder());
        reportQuery.setDescriptor(getQuery().getDescriptor());
        reportQuery.setSession(getSession());
        reportQuery.addAttribute("", value);

        SQLSelectStatement selectStatement = ((ExpressionQueryMechanism)reportQuery.getQueryMechanism()).buildReportQuerySelectStatement(false);
        reportQuery.setSession(null);
        return selectStatement;
    }


    /**
     * This method return the clones of the list of expressions.
     */
    private List<Expression> cloneExpressions(List<Expression> originalExpressions, Map<Expression, Expression> clonedExpressions){
        if ((originalExpressions == null) || (originalExpressions.isEmpty()) || (clonedExpressions == null)) {
            return originalExpressions;
        }
        List<Expression> newExpressions = new ArrayList<>(originalExpressions.size());
        for (Expression expression : originalExpressions) {
            newExpressions.add(expression.copiedVersionFrom(clonedExpressions));
        }
        return newExpressions;
    }


    /**
     * Pre-build the SQL statement from the expression.
     */
    @Override
    public void prepareDeleteObject() {
        ClassDescriptor descriptor = getDescriptor();
        if (descriptor.usesFieldLocking() && (getTranslationRow() == null)) {
            return;
        }
        // Add and prepare to a call a delete statement for each table.
        // In the case of multiple tables, build the sql statements Vector in insert order. When the
        // actual SQL calls are sent they are sent in the reverse of this order.
        for (DatabaseTable table : descriptor.getMultipleTableInsertOrder()) {
            SQLDeleteStatement deleteStatement = buildDeleteStatement(table);
            if (descriptor.getTables().size() > 1) {
                getSQLStatements().add(deleteStatement);
            } else {
                setSQLStatement(deleteStatement);
            }
            // Most databases support delete cascade constraints by specifying a ON DELETE CASCADE option when defining foreign key constraints.
            // However some databases which don't support foreign key constraints cannot use delete cascade constraints.
            // Therefore each delete operation should be executed in such a database platform instead of delegating delete cascade constraints.
            boolean supportForeignKeyConstraints = getSession().getPlatform().supportsForeignKeyConstraints();
            boolean supportCascadeOnDelete = supportForeignKeyConstraints && descriptor.isCascadeOnDeleteSetOnDatabaseOnSecondaryTables();
            if (supportCascadeOnDelete) {
                break;
            }
        }

        super.prepareDeleteObject();
    }

    /**
     * Pre-build the SQL statement from the expression.
     */
    @Override
    public void prepareDoesExist(DatabaseField field) {
        setSQLStatement(buildSelectStatementForDoesExist(field));

        super.prepareDoesExist(field);
    }

    /**
     * Pre-build the SQL statement from the expression.
     */
    @Override
    public void prepareInsertObject() {
        // Require modify row to prepare.
        if (getModifyRow() == null) {
            return;
        }

        // Add and prepare to a call a update statement for each table.
        // In the case of multiple tables, build the sql statements in insert order.
        ClassDescriptor descriptor = getDescriptor();
        if (descriptor.getTables().size() == 1) {
            setSQLStatement(buildInsertStatement(descriptor.getTables().get(0)));
        } else {
            for (DatabaseTable table : descriptor.getMultipleTableInsertOrder()) {
                SQLInsertStatement insertStatement = buildInsertStatement(table);
                getSQLStatements().add(insertStatement);
            }
        }

        super.prepareInsertObject();
    }

    /**
     * Pre-build the SQL statement from the expression.
     */
    @Override
    public void prepareReportQuerySelectAllRows() {
        SQLSelectStatement statement = buildReportQuerySelectStatement(false);
        setSQLStatement(statement);
        setCallFromStatement();
        // The statement is no longer require so can be released.
        setSQLStatement(null);

        getCall().returnManyRows();
        prepareCall();
    }

    /**
     * Pre-build the SQL statement from the expression.
     * This is used for subselects, so does not normalize or generate the SQL as it needs the outer expression for this.
     */
    @Override
    public void prepareReportQuerySubSelect() {
        setSQLStatement(buildReportQuerySelectStatement(true));
        // The expression is no longer require so can be released.
        setSelectionCriteria(null);
    }

    /**
     * Pre-build the SQL statement from the expression.
     */
    @Override
    public void prepareSelectAllRows() {
        // Check for multiple table inheritance which may require multiple queries.
        if (!getDescriptor().hasInheritance() || !getDescriptor().getInheritancePolicy().requiresMultipleTableSubclassRead()){
            setSQLStatement(buildNormalSelectStatement());
            super.prepareSelectAllRows();
        } else {
            InheritancePolicy policy = getDescriptor().getInheritancePolicy();
            if (policy.hasView()){
                // CR#3158703 if the descriptor has a view, then it requires a single select,
                // so can be prepared.
                setSQLStatement(getDescriptor().getInheritancePolicy().buildViewSelectStatement((ObjectLevelReadQuery)getQuery()));
                super.prepareSelectAllRows();
            } else if ( ((ObjectLevelReadQuery)getQuery()).shouldOuterJoinSubclasses() ){
                //outer join into a single select that can be built normally
                setSQLStatement(buildNormalSelectStatement());
                super.prepareSelectAllRows();
            } else if (!getDescriptor().getInheritancePolicy().hasClassExtractor()) {
                // CR#3158703 otherwise if using a type indicator at least the type select can be prepared.
                setSQLStatement(getDescriptor().getInheritancePolicy().buildClassIndicatorSelectStatement((ObjectLevelReadQuery)getQuery()));
                super.prepareSelectAllRows();
            }
        }
    }

    /**
     * Pre-build the SQL statement from the expression.
     */
    @Override
    public void prepareSelectOneRow() {
        // Check for multiple table inheritance which may require multiple queries.
        if (!getDescriptor().hasInheritance() || !getDescriptor().getInheritancePolicy().requiresMultipleTableSubclassRead()){
            setSQLStatement(buildNormalSelectStatement());
            super.prepareSelectOneRow();
        } else {
            InheritancePolicy policy = getDescriptor().getInheritancePolicy();
            if (policy.hasView()){
                // CR#3158703 if the descriptor has a view, then it requires a single select,
                // so can be prepared.
                setSQLStatement(getDescriptor().getInheritancePolicy().buildViewSelectStatement((ObjectLevelReadQuery)getQuery()));
                super.prepareSelectOneRow();
            } else if ( ((ObjectLevelReadQuery)getQuery()).shouldOuterJoinSubclasses() ){
                //outer join into a single select that can be built normally
                setSQLStatement(buildNormalSelectStatement());
                super.prepareSelectOneRow();
            } else if (!getDescriptor().getInheritancePolicy().hasClassExtractor()) {
                // CR#3158703 otherwise if using a type indicator at least the type select can be prepared.
                setSQLStatement(getDescriptor().getInheritancePolicy().buildClassIndicatorSelectStatement((ObjectLevelReadQuery)getQuery()));
                super.prepareSelectOneRow();
            }
        }
    }

    /**
     * Pre-build the SQL statement from the expression.
     */
    @Override
    public void prepareUpdateObject() {
        // Require modify row to prepare.
        if (getModifyRow() == null) {
            return;
        }

        // EL Bug 319759
        AbstractRecord row = getQuery().getTranslationRow();
        boolean useCache = (row == null || !(getQuery().shouldValidateUpdateCallCacheUse() && row.hasNullValueInFields()));

        // PERF: Check the descriptor update SQL call cache for a matching update with the same fields.
        List<DatasourceCall> updateCalls = getDescriptor().getQueryManager().getCachedUpdateCalls(getModifyRow().getFields());
        // If the calls were cached then don't need to prepare.
        if (updateCalls != null && useCache == true) {
            int updateCallsSize = updateCalls.size();
            if (updateCallsSize == 1) {
                // clone call, to be able to set query on clone
                DatasourceCall existingCall = updateCalls.get(0);
                DatasourceCall clonedCall = existingCall.clone();
                setCall(clonedCall);
            } else {
                // clone calls
                List<DatasourceCall> clonedCalls = new ArrayList<>(updateCallsSize);
                for (int i = 0; i < updateCallsSize; i++) {
                    DatasourceCall existingCall = updateCalls.get(i);
                    clonedCalls.add(existingCall.clone());
                }
                setCalls(clonedCalls);
            }
            return;
        }

        // Add and prepare to a call a update statement for each table.
        int tablesSize = getDescriptor().getTables().size();
        for (int index = 0; index < tablesSize; index++) {
            DatabaseTable table = getDescriptor().getTables().get(index);
            SQLUpdateStatement updateStatement = buildUpdateStatement(table);
            if (tablesSize > 1) {
                getSQLStatements().add(updateStatement);
            } else {
                setSQLStatement(updateStatement);
            }
        }

        super.prepareUpdateObject();

        // PERF: Cache the update SQL call to avoid regeneration.
        if (useCache == true) { // EL Bug 319759
            if (hasMultipleCalls()) {
                updateCalls = getCalls();
            } else {
                updateCalls = new ArrayList<>(1);
                if (getCall() != null) {
                    updateCalls.add(getCall());
                }
            }
            getDescriptor().getQueryManager().putCachedUpdateCalls(getModifyRow().getFields(), updateCalls);
        }
    }

    private boolean isFieldInUpdate(Expression writeLock, HashMap updateClauses) {
        if (!(writeLock instanceof FieldExpression fe)) {
            return false;
        }

        final DatabaseField targetField = fe.getField();

        final Set keys = updateClauses.keySet();
        for (Object key : keys) {
            if (!(key instanceof QueryKeyExpression qke)) {
                continue;
            }

            DatabaseField qkField = getDescriptor().getObjectBuilder().getFieldForQueryKeyName(qke.getName());
            if (qkField == targetField) {
                return true;
            }
        }

        return false;
    }

    /**
     * Pre-build the SQL statement from the expressions.
     */
    @Override
    public void prepareUpdateAll() {
        ExpressionBuilder builder = ((UpdateAllQuery)getQuery()).getExpressionBuilder();
        HashMap updateClauses = ((UpdateAllQuery)getQuery()).getUpdateClauses();

        boolean updateClausesHasBeenCloned = false;
        // Add a statement to update the optimistic locking field if their is one.
        OptimisticLockingPolicy policy = getDescriptor().getOptimisticLockingPolicy();
        if (policy != null) {
            if(policy.getWriteLockField() != null) {
                Expression writeLock = builder.getField(policy.getWriteLockField());
                // Note: The spec allows for version fields to be updated in bulk updates.  Adding the writeLockUpdateExpression when there is already
                // a QueryKeyExpression associated with the version column will result in a scenario where one wins out by virtue of order of iteration
                // of updateClauses's entrySet.  So we need to check the updateClause to see if the database fields in the writeLock expression are
                // already targeted for update.
                if (!isFieldInUpdate(writeLock, updateClauses)) {
                    Expression writeLockUpdateExpression = policy.getWriteLockUpdateExpression(builder, getQuery().getSession());
                    if (writeLockUpdateExpression != null) {
                         // clone it to keep user's original data intact
                        updateClauses = (HashMap)updateClauses.clone();
                        updateClausesHasBeenCloned = true;
                        updateClauses.put(writeLock, writeLockUpdateExpression);
                    }
                }
            }
        }

        if (getDescriptor().hasSerializedObjectPolicy()) {
            if (!updateClausesHasBeenCloned) {
                // clone it to keep user's original data intact
                updateClauses = (HashMap)updateClauses.clone();
                updateClausesHasBeenCloned = true;
            }
            Expression sopFieldExpression = builder.getField(getDescriptor().getSerializedObjectPolicy().getField());
            updateClauses.put(sopFieldExpression, new ConstantExpression(null, sopFieldExpression));
        }

        Map<DatabaseTable, Map<DatabaseField, Expression>> tables_databaseFieldsToValues =  new HashMap<>();
        Map<DatabaseTable, List<DatabaseField>> tablesToPrimaryKeyFields = new HashMap<>();
        Iterator it = updateClauses.entrySet().iterator();
        while(it.hasNext()) {
            Map.Entry entry = (Map.Entry)it.next();

            Object fieldObject = entry.getKey();
            DataExpression fieldExpression = null;
            Expression baseExpression = null; // QueryKeyExpression or FieldExpression of the field
            String attributeName = null;
            if(fieldObject instanceof String) {
                attributeName = (String)fieldObject;
            } else {
                // it should be either QueryKeyExpression or FieldExpression
                fieldExpression = (DataExpression)fieldObject;
            }

            DatabaseField field = null;
            DatabaseMapping mapping = null;
            if(attributeName != null) {
                mapping = getDescriptor().getObjectBuilder().getMappingForAttributeName(attributeName);
                if (mapping != null && !mapping.getFields().isEmpty()) {
                    field = mapping.getFields().get(0);
                }
                if(field == null) {
                    throw QueryException.updateAllQueryAddUpdateDoesNotDefineField(getDescriptor(), getQuery(), attributeName);
                }
                baseExpression = ((UpdateAllQuery)getQuery()).getExpressionBuilder().get(attributeName);
            } else if (fieldExpression != null) {
                // it should be either QueryKeyExpression or ExpressionBuilder
                if (fieldExpression.getBaseExpression() instanceof ExpressionBuilder) {
                    field = getDescriptor().getObjectBuilder().getFieldForQueryKeyName(fieldExpression.getName());
                }
                if(field == null) {
                    DataExpression fieldExpressionClone = (DataExpression)fieldExpression.clone();
                    fieldExpressionClone.getBuilder().setQueryClass(getQuery().getReferenceClass());
                    fieldExpressionClone.getBuilder().setSession(getSession().getRootSession(null));
                    field = fieldExpressionClone.getField();
                    if(field == null) {
                        throw QueryException.updateAllQueryAddUpdateDoesNotDefineField(getDescriptor(), getQuery(), fieldExpression.toString());
                    }
                }
                mapping = getDescriptor().getObjectBuilder().getMappingForField(field);
                baseExpression = fieldExpression;
            }

            Object valueObject = entry.getValue();
            List<DatabaseField> fields;
            List<Object> values;
            List<Expression> baseExpressions;
            if(mapping != null && mapping.isOneToOneMapping()) {
                fields = mapping.getFields();
                int fieldsSize = fields.size();
                values = new ArrayList<>(fieldsSize);
                baseExpressions = new ArrayList<>(fieldsSize);
                for(int i=0; i<fieldsSize; i++) {
                    if(valueObject instanceof ConstantExpression) {
                        valueObject = ((ConstantExpression)valueObject).getValue();
                    }
                    if(valueObject == null) {
                        values.add(null);
                    } else {
                        DatabaseField targetField = ((OneToOneMapping)mapping).getSourceToTargetKeyFields().get(fields.get(i));
                        if(valueObject instanceof Expression) {
                            Expression exp = ((Expression)valueObject).clone().getField(targetField);
                            if(exp.isParameterExpression()) {
                                ((ParameterExpression)exp).setType(targetField.getType());
                            }
                            values.add(exp);
                        } else {
                            values.add(mapping.getReferenceDescriptor().getObjectBuilder().extractValueFromObjectForField(valueObject, targetField, getSession()));
                        }
                    }
                    baseExpressions.add(new FieldExpression(fields.get(i), ((QueryKeyExpression)baseExpression).getBaseExpression()));
                }
            } else if (mapping != null && mapping.isAggregateMapping() && isValueObjectEmbeddableAndParameter(valueObject)) {
                fields = mapping.getFields();
                int fieldsSize = fields.size();
                values = new ArrayList<>(fieldsSize);
                baseExpressions = new ArrayList<>(fieldsSize);
                List<Expression> baseExpressionsTmp = new ArrayList<>(fieldsSize);
                for(DatabaseMapping databaseMapping: getEmbeddableMappings(mapping.getReferenceDescriptor())) {
                    String aName = databaseMapping.getAttributeName();
                    DatabaseField databaseField = new DatabaseField(aName);
                    databaseField.setType(databaseMapping.getAttributeClassification());
                    ParameterExpression exp = (ParameterExpression) ((ParameterExpression)valueObject).clone().getField(databaseField);
                    builder.setSession(getSession());
                    if (baseExpression.isQueryKeyExpression()) {
                        //It will set mapping and descriptor if it was not initialized before
                        ((QueryKeyExpression)baseExpression).getDescriptor();
                        ((QueryKeyExpression)baseExpression).getMapping();
                    }
                    Expression attributeBaseExpression = baseExpression.get(aName);
                    if (attributeBaseExpression.isQueryKeyExpression()) {
                        //It will set mapping and descriptor if it was not initialized before
                        if(((QueryKeyExpression)attributeBaseExpression).getMapping() == null) {
                            //Fallback to current baseExpressions for nested embedded classes
                            attributeBaseExpression = getBaseExpressionFromListByMapping(baseExpressionsTmp, databaseMapping, aName);
                            ((QueryKeyExpression)attributeBaseExpression).getMapping();
                        }
                        ((QueryKeyExpression)attributeBaseExpression).getDescriptor();
                    }
                    exp.setLocalBase(attributeBaseExpression);
                    exp.getBaseExpression().setLocalBase(((ParameterExpression)valueObject).getLocalBase());
                    baseExpressionsTmp.add(attributeBaseExpression);
                    //Do not add aggregate mapping for nested embedded classes just attributes
                    if (!databaseMapping.isAggregateMapping()) {
                        baseExpressions.add(attributeBaseExpression);
                        values.add(exp);
                    }
                }
            } else {
                fields = new ArrayList<>(1);
                fields.add(field);
                values = new ArrayList<>(1);
                values.add(valueObject);
                baseExpressions = new ArrayList<>(1);
                baseExpressions.add(baseExpression);
            }
            int fieldsSize = fields.size();
            for(int i=0; i<fieldsSize; i++) {
                field = fields.get(i);
                DatabaseTable table = field.getTable();
                if(!getDescriptor().getTables().contains(table)) {
                    if(attributeName != null) {
                        throw QueryException.updateAllQueryAddUpdateDefinesWrongField(getDescriptor(), getQuery(), attributeName, field.getQualifiedName());
                    } else {
                        throw QueryException.updateAllQueryAddUpdateDefinesWrongField(getDescriptor(), getQuery(), fieldExpression.toString(), field.getQualifiedName());
                    }
                }

                Map<DatabaseField, Expression> databaseFieldsToValues = tables_databaseFieldsToValues.get(table);
                if(databaseFieldsToValues == null) {
                    databaseFieldsToValues = new HashMap<>();
                    tables_databaseFieldsToValues.put(table, databaseFieldsToValues);

                    tablesToPrimaryKeyFields.put(table, getPrimaryKeyFieldsForTable(table));
                }

                Object value = values.get(i);
                Expression valueExpression;
                if(valueObject instanceof Expression) {
                    valueExpression = (Expression)value;
                } else {
                    valueExpression = builder.value(value);
                }
                // GF#1123 - UPDATE with JPQL does not handle enums correctly
                // Set localBase so that the value can be converted properly later.
                // NOTE: If baseExpression is FieldExpression, conversion is not required.
                if(valueExpression.isValueExpression()) {
                    valueExpression.setLocalBase(baseExpressions.get(i));
                } else if (valueExpression.isFunctionExpression()
                        && ((org.eclipse.persistence.internal.expressions.FunctionExpression) valueExpression).returnsArgument()) {
                    // A CASE, COALESCE or NULLIF assigned twice (the same Criteria expression in two
                    // SET clauses) converts on a copy: the conversion belongs to one assignment.
                    valueExpression = org.eclipse.persistence.internal.expressions.FunctionExpression.copyForConversion(valueExpression);
                    valueExpression.setLocalBase(baseExpressions.get(i));
                }

                databaseFieldsToValues.put(field, valueExpression);
            }
        }

        SQLSelectCallForModifyAll selectCallForExist = null;
        SQLSelectStatement selectStatementForExist = createSQLSelectStatementForModifyAll(getSelectionCriteria());

        // Main Case: Descriptor is mapped to more than one table and/or the query references other tables
        boolean isMainCase = selectStatementForExist.requiresAliases();
        // The keys of the objects to update are selected into temporary tables first, the values are not.
        boolean shouldUseTempTablesForKeys = false;
        if(isMainCase) {
            if(getExecutionSession().getPlatform().shouldAlwaysUseTempStorageForModifyAll()) {
                prepareUpdateAllUsingTempStorage(tables_databaseFieldsToValues, tablesToPrimaryKeyFields);
                return;
            }
            shouldUseTempTablesForKeys = shouldUseTempStorageForOuterJoinedSharedTable(selectStatementForExist);
        }
        selectCallForExist = selectStatementForExist.buildCallForModifyAll(getSession());

        // ExpressionIterator to search for valueExpressions that require select statements.
        // Those are expressions that
        //   either reference other tables:
        //     Employee-based example: valueExp = builder.get("address").get("city");
        //   or use DataExpressions with base not ExpressionBuilder:
        //     Employee-base example: valueExp = builder.get("manager").get("firstName");
        // Before iterating the table is set into result,
        // if expression requiring select is found, then resul set to null.
        ExpressionIterator<DatabaseTable> expRequiresSelectIterator = new ExpressionIterator<>() {
            @Override
            public void iterate(Expression each) {
                if(getResult() == null) {
                    return;
                }
                if(each instanceof DataExpression dataExpression) {
                    Expression baseExpression = dataExpression.getBaseExpression();
                    if(baseExpression != null && !(baseExpression instanceof ExpressionBuilder)) {
                        boolean stop = true;
                        if(baseExpression instanceof DataExpression baseDataExpression) {
                            if(baseDataExpression.getMapping() != null && baseDataExpression.getMapping().isAggregateObjectMapping()) {
                                stop = false;
                            }
                        }
                        if(stop) {
                            setResult(null);
                            return;
                        }
                    }
                    // In some cases when expression starts with literal session is not set.
                    // Like ....CONCAT('abcd', column)....
                    if (baseExpression != null && (baseExpression instanceof ExpressionBuilder) && baseExpression.getSession() == null) {
                        ((ExpressionBuilder) baseExpression).setSession(getSession());
                    }
                    DatabaseField field = dataExpression.getField();
                    if(field != null) {
                        if(!field.getTable().equals(getResult())) {
                            setResult(null);
                            return;
                        }
                    }
                }
            }
            @Override
            public boolean shouldIterateOverSubSelects() {
                return true;
            }
        };

        Map<DatabaseTable, Map<DatabaseField, Expression>> tables_databaseFieldsToValuesCopy = new HashMap<>();
        Iterator<Map.Entry<DatabaseTable,Map<DatabaseField, Expression>>> iterator = tables_databaseFieldsToValues.entrySet().iterator();
        while(iterator.hasNext()) {
            Map.Entry<DatabaseTable, Map<DatabaseField, Expression>> entry = iterator.next();
            DatabaseTable table = entry.getKey();
            Map<DatabaseField, Expression> databaseFieldsToValues = entry.getValue();
            Map<DatabaseField, Expression> databaseFieldsToValuesCopy = new HashMap<>();
            tables_databaseFieldsToValuesCopy.put(table, databaseFieldsToValuesCopy);
            Iterator<Map.Entry<DatabaseField, Expression>> itFieldsToValues = databaseFieldsToValues.entrySet().iterator();
            while(itFieldsToValues.hasNext()) {
                Map.Entry<DatabaseField, Expression> entry2 = itFieldsToValues.next();
                DatabaseField field = entry2.getKey();
                Expression value = entry2.getValue();

                // initialize result with the table
                expRequiresSelectIterator.setResult(table);
                // To find fields have to have session and ref class
                Expression valueClone = value.clone();
                valueClone.getBuilder().setSession(getSession());
                valueClone.getBuilder().setQueryClass(getQuery().getReferenceClass());
                expRequiresSelectIterator.iterateOn(valueClone);
                if(expRequiresSelectIterator.getResult() == null) {
                    // this one should use SELECT as an assigned expression.
                    // The corresponding SelectionStatement should be assigned to value
                    if(getExecutionSession().getPlatform().shouldAlwaysUseTempStorageForModifyAll()) {
                        prepareUpdateAllUsingTempStorage(tables_databaseFieldsToValues, tablesToPrimaryKeyFields);
                        return;
                    }
                    valueClone.setShouldCreateSQLSelectStatement(true);
                }
                databaseFieldsToValuesCopy.put(field, valueClone);
            }
        }
        Map<DatabaseTable, Map<DatabaseField, Expression>> tables_databaseFieldsToValuesOriginal = tables_databaseFieldsToValues;
        tables_databaseFieldsToValues = tables_databaseFieldsToValuesCopy;

        if (tables_databaseFieldsToValues.size() == 1 && shouldUseTempTablesForKeys) {
            prepareUpdateAllUsingTempTablesForKeys(tables_databaseFieldsToValues.keySet(), tables_databaseFieldsToValues, tables_databaseFieldsToValuesOriginal, tablesToPrimaryKeyFields, selectStatementForExist);
            return;
        } else if (tables_databaseFieldsToValues.size() == 1) {
            Map.Entry<DatabaseTable,Map<DatabaseField, Expression>> entry = tables_databaseFieldsToValues.entrySet().iterator().next();
            DatabaseTable table = entry.getKey();
            Map<DatabaseField, Expression> databaseFieldsToValues = entry.getValue();
            Collection<DatabaseField> primaryKeyFields = tablesToPrimaryKeyFields.values().iterator().next();
            setSQLStatement(buildUpdateAllStatement(table, databaseFieldsToValues, selectCallForExist, selectStatementForExist, primaryKeyFields));
        } else {
            // To figure out the order of statements we need to find dependencies
            // between updating of tables.
            // Here's an example:
            // All objects with nameA = "Clob" should be changed so that nameA = "Alex" and nameB = "Bob";
            // nameA is mapped to A.name and nameB mapped to B.name:
            // UPDATE B SET B.name = "Bob" WHERE A.name = "Clob" and A.id = B.id;
            // UPDATE A SET A.name = "Alex" WHERE A.name = "Clob" and A.id = B.id;
            // The order can't be altered - or there will be no updating of B.
            // To formalize that: for each table we'll gather two Collections:
            // leftFields - all the table's fields to receive a new value;
            // rightFields - all the fields either in assigned or selecton expression.
            // A_leftFields = {A.name}; A_rightFields = {A.name}.
            // B_leftFields = {B.name}; B_rightFields = {A.name}.
            // There are several comparison outcomes:
            // 1. A_leftFields doesn't intersect B_rightFields  and
            //    B_leftFields doesn't intersect A_rightFields
            //      There is no dependency - doesn't matter which update goes first;
            // 2. A_leftFields intersects B_rightFields  and
            //    B_leftFields doesn't intersect A_rightFields
            //      B should be updated before A (the case in the example).
            // 3. A_leftFields intersects B_rightFields  and
            //    B_leftFields intersects A_rightFields
            //      Ordering conflict that can't be resolved without using transitionary storage.
            //
            // This ExpressionIterator will be used for collecting fields from
            // selection criteria and assigned expressions.
            ExpressionIterator<Collection<DatabaseField>> expIterator = new ExpressionIterator<>() {
                @Override
                public void iterate(Expression each) {
                    if(each instanceof DataExpression dataExpression) {
                        DatabaseField field = dataExpression.getField();
                        if(field != null) {
                            getResult().add(field);
                        }
                    }
                }
                @Override
                public boolean shouldIterateOverSubSelects() {
                    return true;
                }
            };

            // This will hold collection of fields from selection criteria expression.
            HashSet<DatabaseField> selectCallForExistFields = new HashSet<>();
            // Keys in temporary tables are selected before any of the updates, so they don't depend on the order.
            if(selectCallForExist != null && !shouldUseTempTablesForKeys) {
                expIterator.setResult(selectCallForExistFields);
                expIterator.iterateOn(selectStatementForExist.getWhereClause());
            }

            // Left of the assignment operator that is - the fields acquiring new values
            Map<DatabaseTable, Set<DatabaseField>> tablesToLeftFields = new HashMap<>();
            // The fields right of the assignment operator AND the fields from whereClause
            Map<DatabaseTable, Set<DatabaseField>> tablesToRightFields = new HashMap<>();

            // before and after vectors work together: n-th member of beforeTable should
            // be updated before than n-th member of afterTable
            List<DatabaseTable> beforeTables = new ArrayList<>();
            List<DatabaseTable> afterTables = new ArrayList<>();

            // Both keys and values are tables.
            // An entry indicates a timing conflict between the key and the value:
            // both key should be updated before value and value before key.
            Map<DatabaseTable, DatabaseTable> simpleConflicts = new HashMap<>();

            Iterator<Map.Entry<DatabaseTable, Map<DatabaseField, Expression>>> it1 = tables_databaseFieldsToValues.entrySet().iterator();
            while(it1.hasNext()) {
                Map.Entry<DatabaseTable, Map<DatabaseField, Expression>> entry = it1.next();
                // for each table to be updated
                DatabaseTable table = entry.getKey();
                // here's a Map of left hand fields to right hand expressions
                Map<DatabaseField, Expression> databaseFieldsToValues = entry.getValue();

                // This will contain all the left hand fields
                Set<DatabaseField> leftFields = new HashSet<>(databaseFieldsToValues.size());
                // This will contain all the left hand fields plus fields form selection criteria
                @SuppressWarnings({"unchecked"})
                Set<DatabaseField> rightFields = (HashSet<DatabaseField>) selectCallForExistFields.clone();
                expIterator.setResult(rightFields);
                Iterator<Map.Entry<DatabaseField, Expression>> itDatabaseFieldsToValues = databaseFieldsToValues.entrySet().iterator();
                while(itDatabaseFieldsToValues.hasNext()) {
                    // for each left hand - right hand expression pair
                    Map.Entry<DatabaseField, Expression> databaseFieldValueEntry = itDatabaseFieldsToValues.next();
                    // here's the left hand database field
                    DatabaseField field = databaseFieldValueEntry.getKey();
                    leftFields.add(field);
                    // here's the right hand expression
                    Object value = databaseFieldValueEntry.getValue();
                    if(value instanceof Expression valueExpression) {
                        // use iterator to extract all the fields
                        expIterator.iterateOn(valueExpression);
                    } else {
                        // It should be SQLSelectStatement with a single field
                        SQLSelectStatement selStatement = (SQLSelectStatement)value;
                        // first one is the normalized value to be assigned
                        expIterator.iterateOn((Expression)selStatement.getFields().get(0));
                        // whereClause - generated during normalization
                        expIterator.iterateOn(selStatement.getWhereClause());
                    }
                }

                // now let's compare the table with the already processed tables
                Iterator<DatabaseTable> itProcessedTables = tablesToLeftFields.keySet().iterator();
                while(itProcessedTables.hasNext()) {
                    DatabaseTable processedTable = itProcessedTables.next();
                    Set<DatabaseField> processedTableLeftFields = tablesToLeftFields.get(processedTable);
                    Set<DatabaseField> processedTableRightFields = tablesToRightFields.get(processedTable);
                    boolean tableBeforeProcessedTable = false;
                    Iterator<DatabaseField> itProcessedTableLeftField = processedTableLeftFields.iterator();
                    while(itProcessedTableLeftField.hasNext()) {
                        if(rightFields.contains(itProcessedTableLeftField.next())) {
                            tableBeforeProcessedTable = true;
                            break;
                        }
                    }
                    boolean processedTableBeforeTable = false;
                    Iterator<DatabaseField> itLeftField = leftFields.iterator();
                    while(itLeftField.hasNext()) {
                        if(processedTableRightFields.contains(itLeftField.next())) {
                            processedTableBeforeTable = true;
                            break;
                        }
                    }
                    if(tableBeforeProcessedTable && !processedTableBeforeTable) {
                        // table should be updated before processedTable
                        beforeTables.add(table);
                        afterTables.add(processedTable);
                    } else if (!tableBeforeProcessedTable && processedTableBeforeTable) {
                        // processedTable should be updated before table
                        beforeTables.add(processedTable);
                        afterTables.add(table);
                    } else if (tableBeforeProcessedTable && processedTableBeforeTable) {
                        // there is an order conflict between table and processTable
                        simpleConflicts.put(processedTable, table);
                    }
                }

                tablesToLeftFields.put(table, leftFields);
                tablesToRightFields.put(table, rightFields);
            }

            if(!simpleConflicts.isEmpty()) {
                prepareUpdateAllUsingTempStorage(tables_databaseFieldsToValuesOriginal, tablesToPrimaryKeyFields);
                return;
            }

            // This will contain tables in update order
            List<DatabaseTable> orderedTables = new ArrayList<>(tables_databaseFieldsToValues.size());
            // first process the tables found in beforeTables / afterTables
            while(!beforeTables.isEmpty()) {
                // Find firstTable - the one that appears in beforeTables, but not afterTables.
                // That means there is no requirement to update it after any other table and we
                // can put it first in update order. There could be several such tables -
                // it doesn't matter which one will be picked.
                DatabaseTable firstTable = null;
                for(int i=0; i < beforeTables.size(); i++) {
                    DatabaseTable beforeTable = beforeTables.get(i);
                    if(!afterTables.contains(beforeTable)) {
                        firstTable = beforeTable;
                        break;
                    }
                }
                if(firstTable == null) {
                    // There is no firstTable - it's an order conflict between three or more tables
                    prepareUpdateAllUsingTempStorage(tables_databaseFieldsToValuesOriginal, tablesToPrimaryKeyFields);
                    return;
                } else {
                    // Remove first table from beforeTables - there could be several entries.
                    // Also remove the corresponding entries from afterTable.
                    for(int i=beforeTables.size()-1; i>=0; i--) {
                        if(beforeTables.get(i).equals(firstTable)) {
                            beforeTables.remove(i);
                            afterTables.remove(i);
                        }
                    }
                    // Add firstTable to orderedTables
                    orderedTables.add(firstTable);
                }
            }

            // now all the remaining ones - there are no dependencies between them
            // so the order is arbitrary.
            Iterator<DatabaseTable> itTables = tables_databaseFieldsToValues.keySet().iterator();
            while(itTables.hasNext()) {
                DatabaseTable table = itTables.next();
                if(!orderedTables.contains(table)) {
                    orderedTables.add(table);
                }
            }

            if(shouldUseTempTablesForKeys) {
                prepareUpdateAllUsingTempTablesForKeys(orderedTables, tables_databaseFieldsToValues, tables_databaseFieldsToValuesOriginal, tablesToPrimaryKeyFields, selectStatementForExist);
                return;
            }

            // finally create statements
            for(int i=0; i < orderedTables.size(); i++) {
                DatabaseTable table = orderedTables.get(i);
                Map<DatabaseField, Expression> databaseFieldsToValues = tables_databaseFieldsToValues.get(table);
                Collection<DatabaseField> primaryKeyFields = tablesToPrimaryKeyFields.get(table);
                getSQLStatements().add(buildUpdateAllStatement(table, databaseFieldsToValues, selectCallForExist, selectStatementForExist, primaryKeyFields));
            }
        }

        ((UpdateAllQuery)getQuery()).setIsPreparedUsingTempStorage(false);
        super.prepareUpdateAll();
    }

    private List<DatabaseMapping> getEmbeddableMappings(ClassDescriptor descriptor) {
        List<DatabaseMapping> mappings = new ArrayList<>();
        collectEmbeddableMappings(mappings, descriptor);
        return mappings;
    }

    private void collectEmbeddableMappings(List<DatabaseMapping> mappings, ClassDescriptor descriptor) {
        for(DatabaseMapping mapping : descriptor.getMappings()) {
           if (mapping.isAggregateMapping()) {
               mappings.add(mapping);
               collectEmbeddableMappings(mappings, mapping.getReferenceDescriptor());
           } else {
               mappings.add(mapping);
           }
        }
    }

    private Expression getBaseExpressionFromListByMapping(List<Expression> expressions, DatabaseMapping mapping, String attributeName) {
        for (Expression expression : expressions) {
            if (expression.isQueryKeyExpression() && ((QueryKeyExpression)expression).getDescriptor() != null && ((QueryKeyExpression)expression).getDescriptor().getMappingForAttributeName(attributeName) == mapping) {
                return expression.get(attributeName);
            }
        }
        return null;
    }

    protected SQLSelectStatement createSQLSelectStatementForUpdateAllForOracleAnonymousBlock(Map<DatabaseTable, Map<DatabaseField, Expression>> tables_databaseFieldsToValues)
    {
        ExpressionBuilder builder = ((UpdateAllQuery)getQuery()).getExpressionBuilder();
        Expression whereClause = getSelectionCriteria();

        ReportQuery reportQuery = new ReportQuery(getDescriptor().getJavaClass(), builder);
        reportQuery.setDescriptor(getDescriptor());
        reportQuery.setSelectionCriteria(whereClause);
        reportQuery.setSession(getSession());

        reportQuery.setShouldRetrievePrimaryKeys(true);
        Iterator<Map<DatabaseField, Expression>> itDatabaseFieldsToValues = tables_databaseFieldsToValues.values().iterator();
        while(itDatabaseFieldsToValues.hasNext()) {
            Map<DatabaseField, Expression> databaseFieldsToValues = itDatabaseFieldsToValues.next();
            Iterator<Expression> itValues = databaseFieldsToValues.values().iterator();
            while(itValues.hasNext()) {
                reportQuery.addAttribute("", itValues.next());
            }
        }

        SQLSelectStatement selectStatement = ((ExpressionQueryMechanism)reportQuery.getQueryMechanism()).buildReportQuerySelectStatement(false);
        reportQuery.setSession(null);
        return selectStatement;
    }

    protected SQLSelectStatement createSQLSelectStatementForModifyAllForTempTable(Map<DatabaseField, Expression> databaseFieldsToValues)
    {
        ExpressionBuilder builder = ((ModifyAllQuery)getQuery()).getExpressionBuilder();
        Expression whereClause = getSelectionCriteria();

        ReportQuery reportQuery = new ReportQuery(getDescriptor().getJavaClass(), builder);
        reportQuery.setDescriptor(getDescriptor());
        reportQuery.setSelectionCriteria(whereClause);
        reportQuery.setSession(getSession());

        reportQuery.setShouldRetrievePrimaryKeys(true);
        if(databaseFieldsToValues != null) {
            Iterator<Expression> itValues = databaseFieldsToValues.values().iterator();
            while(itValues.hasNext()) {
                reportQuery.addAttribute("", itValues.next());
            }
        }

        SQLSelectStatement selectStatement = ((ExpressionQueryMechanism)reportQuery.getQueryMechanism()).buildReportQuerySelectStatement(false);
        reportQuery.setSession(null);
        return selectStatement;
    }

    protected SQLModifyStatement buildUpdateAllStatementForOracleAnonymousBlock(Map<DatabaseTable, Map<DatabaseField, Expression>> tables_databaseFieldsToValues, Map<DatabaseTable, List<DatabaseField>> tablesToPrimaryKeyFields) {
        SQLSelectStatement selectStatement = createSQLSelectStatementForUpdateAllForOracleAnonymousBlock(tables_databaseFieldsToValues);
        SQLCall selectCall = (SQLCall)selectStatement.buildCall(getSession());

        SQLUpdateAllStatementForOracleAnonymousBlock updateAllStatement = new SQLUpdateAllStatementForOracleAnonymousBlock();
        updateAllStatement.setTranslationRow(getTranslationRow());

        updateAllStatement.setSelectCall(selectCall);
        updateAllStatement.setTables_databaseFieldsToValues(tables_databaseFieldsToValues);
        updateAllStatement.setTablesToPrimaryKeyFields(tablesToPrimaryKeyFields);

        updateAllStatement.setTable(getDescriptor().getTables().get(0));

        return updateAllStatement;
    }

    protected void prepareUpdateAllUsingTempStorage(Map<DatabaseTable, Map<DatabaseField, Expression>> tables_databaseFieldsToValues, Map<DatabaseTable, List<DatabaseField>> tablesToPrimaryKeyFields) {
        if(getExecutionSession().getPlatform().supportsTempTables()) {
            prepareUpdateAllUsingTempTables(tables_databaseFieldsToValues, tablesToPrimaryKeyFields);
        } else if(getExecutionSession().getPlatform().isOracle()) {
            prepareUpdateAllUsingOracleAnonymousBlock(tables_databaseFieldsToValues, tablesToPrimaryKeyFields);
        } else {
            throw QueryException.tempTablesNotSupported(getQuery(), getExecutionSession().getPlatform().getClass().getSimpleName());
        }
    }

    /**
     * Pre-build the SQL statement from the expressions.
     */
    protected void prepareUpdateAllUsingOracleAnonymousBlock(Map<DatabaseTable, Map<DatabaseField, Expression>> tables_databaseFieldsToValues, Map tablesToPrimaryKeyFields) {

        setSQLStatement(buildUpdateAllStatementForOracleAnonymousBlock(tables_databaseFieldsToValues, tablesToPrimaryKeyFields));
        ((UpdateAllQuery)getQuery()).setIsPreparedUsingTempStorage(true);
        super.prepareUpdateAll();
    }

    /**
     * Pre-build the SQL statement from the expressions.
     */
    protected void prepareUpdateAllUsingTempTables(Map<DatabaseTable, Map<DatabaseField, Expression>> tables_databaseFieldsToValues, Map<DatabaseTable, List<DatabaseField>> tablesToPrimaryKeyFields) {
        int nTables = tables_databaseFieldsToValues.size();
        List<SQLStatement> createTableStatements = new ArrayList<>(nTables);
        List<SQLStatement> selectStatements = new ArrayList<>(nTables);
        List<SQLStatement> updateStatements = new ArrayList<>(nTables);
        List<SQLStatement> cleanupStatements = new ArrayList<>(nTables);

        Iterator<Map.Entry<DatabaseTable, Map<DatabaseField, Expression>>> itEntrySets = tables_databaseFieldsToValues.entrySet().iterator();
        while(itEntrySets.hasNext()) {
            Map.Entry<DatabaseTable, Map<DatabaseField, Expression>> entry = itEntrySets.next();
            DatabaseTable table = entry.getKey();
            Map<DatabaseField, Expression> databaseFieldsToValues = entry.getValue();
            List<DatabaseField> primaryKeyFields = tablesToPrimaryKeyFields.get(table);

            List<SQLUpdateAllStatementForTempTable> statementsForTable = buildStatementsForUpdateAllForTempTables(table, databaseFieldsToValues, primaryKeyFields);

            createTableStatements.add(statementsForTable.get(0));
            selectStatements.add(statementsForTable.get(1));
            updateStatements.add(statementsForTable.get(2));
            cleanupStatements.add(statementsForTable.get(3));
        }

        getSQLStatements().addAll(createTableStatements);
        getSQLStatements().addAll(selectStatements);
        getSQLStatements().addAll(updateStatements);
        getSQLStatements().addAll(cleanupStatements);

        if (getExecutionSession().getPlatform().dontBindUpdateAllQueryUsingTempTables()) {
            if(getQuery().shouldBindAllParameters() || (getQuery().shouldIgnoreBindAllParameters() && getExecutionSession().getPlatform().shouldBindAllParameters())) {
                getQuery().setShouldBindAllParameters(false);
                getSession().warning("update_all_query_cannot_use_binding_on_this_platform", SessionLog.QUERY);
            }
        }
        ((UpdateAllQuery)getQuery()).setIsPreparedUsingTempStorage(true);
        super.prepareUpdateAll();
        dontBatchCalls();
    }

    /**
     * Pre-build the SQL statements that select the keys of the objects to update into temporary tables,
     * and then update the tables in the passed order, for instance:
     * INSERT INTO TL_SALARY (EMP_ID) SELECT t0.EMP_ID FROM EMPLOYEE t0 ...
     * UPDATE SALARY SET SALARY = ? WHERE EXISTS(SELECT EMP_ID FROM TL_SALARY WHERE EMP_ID = SALARY.EMP_ID)
     * A new value that comes from another table is selected together with the keys if the temporary table can hold it exactly,
     * all other new values are only in the update.
     */
    private void prepareUpdateAllUsingTempTablesForKeys(Collection<DatabaseTable> orderedTables,
                                                        Map<DatabaseTable, Map<DatabaseField, Expression>> tables_databaseFieldsToValues,
                                                        Map<DatabaseTable, Map<DatabaseField, Expression>> tables_databaseFieldsToValuesOriginal,
                                                        Map<DatabaseTable, List<DatabaseField>> tablesToPrimaryKeyFields,
                                                        SQLSelectStatement selectStatementForExist) {
        DatabasePlatform platform = getExecutionSession().getPlatform();
        List<SQLStatement> createTableStatements = new ArrayList<>();
        List<SQLStatement> insertStatements = new ArrayList<>();
        List<SQLStatement> updateStatements = new ArrayList<>();
        List<SQLStatement> cleanupStatements = new ArrayList<>();
        for (DatabaseTable table : orderedTables) {
            List<DatabaseField> primaryKeyFields = tablesToPrimaryKeyFields.get(table);
            Map<DatabaseField, Expression> valuesInUpdate = new HashMap<>();
            Map<DatabaseField, Expression> valuesInTempTable = new HashMap<>();
            tables_databaseFieldsToValues.get(table).forEach((field, value) -> {
                DatabaseField tempTableField = value.shouldCreateSQLSelectStatement() && hasOnlyOuterJoins(value)
                        ? platform.getTempTableField(field, getExecutionSession()) : null;
                if (tempTableField != null && platform.shouldUseTempStorageForModifyAllWithOuterJoinedSharedTable(List.of(tempTableField))) {
                    valuesInTempTable.put(tempTableField, tables_databaseFieldsToValuesOriginal.get(table).get(field));
                } else {
                    valuesInUpdate.put(field, value);
                }
            });
            List<SQLUpdateAllStatementForTempTable> statementsForTable = buildStatementsForUpdateAllForTempTables(table, valuesInTempTable, typedKeyFields(primaryKeyFields));
            createTableStatements.add(statementsForTable.get(0));
            insertStatements.add(statementsForTable.get(1));
            cleanupStatements.add(statementsForTable.get(3));

            SQLUpdateAllStatement updateStatement = buildUpdateAllStatement(table, valuesInUpdate,
                    selectFromTempTable(table, primaryKeyFields.get(0)), selectStatementForExist, primaryKeyFields);
            updateStatement.setTableAliasInSelectCallForExist(null);
            if (updateStatement.getDatabaseFieldsToTableAliases() == null) {
                updateStatement.setDatabaseFieldsToTableAliases(new HashMap<>());
            }
            for (DatabaseField field : valuesInTempTable.keySet()) {
                updateStatement.getUpdateClauses().put(field, selectFromTempTable(table, field));
            }
            updateStatements.add(updateStatement);
        }
        getSQLStatements().addAll(createTableStatements);
        getSQLStatements().addAll(insertStatements);
        getSQLStatements().addAll(updateStatements);
        getSQLStatements().addAll(cleanupStatements);
        ((UpdateAllQuery)getQuery()).setIsPreparedUsingTempStorage(true);
        super.prepareUpdateAll();
        dontBatchCalls();
    }

    private SQLSelectCallForModifyAll selectFromTempTable(DatabaseTable table, DatabaseField field) {
        DatabasePlatform platform = getExecutionSession().getPlatform();
        SQLCall call = new SQLCall("SELECT " + field.getNameDelimited(platform)
                + " FROM " + platform.getTempTableForTable(table).getQualifiedNameDelimited(platform));
        return new SQLSelectCallForModifyAll(call, SQLSelectCallForModifyAll.NO_WHERE_CLAUSE);
    }

    /**
     * Return true if selecting the value together with the keys can't lose a key:
     * an inner join would skip the objects without a referenced object, but they have to be updated to null.
     */
    private static boolean hasOnlyOuterJoins(Expression value) {
        ExpressionIterator<Boolean> iterator = new ExpressionIterator<>() {
            @Override
            public void iterate(Expression each) {
                if (each.isSubSelectExpression()) {
                    setResult(false);
                } else if (each instanceof DataExpression dataExpression) {
                    Expression base = dataExpression.getBaseExpression();
                    if (base != null && !(base instanceof ExpressionBuilder)) {
                        boolean isAggregate = base instanceof DataExpression baseDataExpression
                                && baseDataExpression.getMapping() != null && baseDataExpression.getMapping().isAggregateObjectMapping();
                        boolean isOuterJoin = base instanceof QueryKeyExpression queryKeyExpression && queryKeyExpression.shouldUseOuterJoin();
                        if (!isAggregate && !isOuterJoin) {
                            setResult(false);
                        }
                    }
                }
            }
        };
        iterator.setResult(true);
        iterator.iterateOn(value);
        return iterator.getResult();
    }

    /**
     * Return the key fields of a table with the types of the primary key fields of the descriptor:
     * the key of a secondary table isn't mapped, so its own type may be unknown.
     */
    private List<DatabaseField> typedKeyFields(List<DatabaseField> keyFields) {
        List<DatabaseField> primaryKeyFields = getDescriptor().getPrimaryKeyFields();
        List<DatabaseField> typedFields = new ArrayList<>(keyFields.size());
        for (int i = 0; i < keyFields.size(); i++) {
            DatabaseField field = getExecutionSession().getPlatform().getTempTableField(primaryKeyFields.get(i), getExecutionSession()).clone();
            field.setName(keyFields.get(i).getName());
            field.setUseDelimiters(keyFields.get(i).shouldUseDelimiters());
            field.setTable(keyFields.get(i).getTable());
            typedFields.add(field);
        }
        return typedFields;
    }

    /**
     * Build SQLStatements for delete all using temporary table.
     * @return {@code List<SQLStatement>}
     */
    protected List<SQLStatement> buildStatementsForDeleteAllForTempTables() {
        List<SQLStatement> statements = new ArrayList<>();

        // retrieve rootTable and its primary key fields for composing temporary table
        DatabaseTable rootTable = getDescriptor().getMultipleTableInsertOrder().get(0);
        List<DatabaseField> rootTablePrimaryKeyFields = getPrimaryKeyFieldsForTable(rootTable);
        ClassDescriptor rootDescriptor = getDescriptor();
        if(getDescriptor().hasInheritance()) {
            rootDescriptor = rootDescriptor.getInheritancePolicy().getRootParentDescriptor();
        }
        List<DatabaseField> allFields = new ArrayList<>();
        Iterator<DatabaseField> it = rootDescriptor.getFields().iterator();
        while(it.hasNext()) {
            DatabaseField field = it.next();
            if(rootTable.equals(field.getTable())) {
                allFields.add(field);
            }
        }

        // statements will be executed in reverse order

        // statement for temporary table cleanup (Drop table or Delete from temp_table)
        SQLDeleteAllStatementForTempTable cleanupStatement = new SQLDeleteAllStatementForTempTable();
        cleanupStatement.setMode(SQLModifyAllStatementForTempTable.CLEANUP_TEMP_TABLE);
        cleanupStatement.setTable(rootTable);
        statements.add(cleanupStatement);

        // delete statements using temporary table
        List<SQLDeleteAllStatementForTempTable> deleteStatements = buildDeleteAllStatementsForTempTable(getDescriptor(), rootTable, rootTablePrimaryKeyFields, null);
        // Those that select from the tables of the objects are executed first, before their rows are deleted.
        deleteStatements.sort(Comparator.comparing(statement -> statement.getStatementWithSelect() != null));
        statements.addAll(deleteStatements);

        // Insert statement populating temporary table with criteria
        SQLSelectStatement selectStatement = createSQLSelectStatementForModifyAllForTempTable(null);
        SQLCall selectCall = (SQLCall)selectStatement.buildCall(getSession());
        SQLDeleteAllStatementForTempTable insertStatement = new SQLDeleteAllStatementForTempTable();
        insertStatement.setMode(SQLModifyAllStatementForTempTable.INSERT_INTO_TEMP_TABLE);
        insertStatement.setTable(rootTable);
        insertStatement.setTranslationRow(getTranslationRow());
        insertStatement.setSelectCall(selectCall);
        insertStatement.setPrimaryKeyFields(rootTablePrimaryKeyFields);
        statements.add(insertStatement);

        // Create temporary table statement
        SQLDeleteAllStatementForTempTable createTempTableStatement = new SQLDeleteAllStatementForTempTable();
        createTempTableStatement.setMode(SQLModifyAllStatementForTempTable.CREATE_TEMP_TABLE);
        createTempTableStatement.setTable(rootTable);
        createTempTableStatement.setAllFields(allFields);
        createTempTableStatement.setPrimaryKeyFields(typedKeyFields(rootTablePrimaryKeyFields));
        statements.add(createTempTableStatement);

        return statements;
    }

    /**
     * Build delete all SQLStatements using temporary table.
     * This is recursively called for multiple table child descriptors.
     * <p>
     * NOTE: A similar pattern also used in method prepareDeleteAll():
     *  if you are updating this method consider applying a similar update to that method as well.
     *
     * @return {@code List<SQLDeleteAllStatementForTempTable>}
     */
    private List<SQLDeleteAllStatementForTempTable> buildDeleteAllStatementsForTempTable(ClassDescriptor descriptor, DatabaseTable rootTable, List<DatabaseField> rootTablePrimaryKeyFields, List<DatabaseTable> tablesToIgnore) {
        List<SQLDeleteAllStatementForTempTable> statements = new ArrayList<>();

        List<DatabaseTable> tablesInInsertOrder;
        if (tablesToIgnore == null) {
            // It's original (not a nested) method call.
            tablesInInsertOrder = descriptor.getMultipleTableInsertOrder();
        } else {
            // It's a nested method call: tableInInsertOrder filled with descriptor's tables (in insert order),
            // the tables found in tablesToIgnore are thrown away -
            // they have already been taken care of by the caller.
            // In Employee example, query with reference class Project gets here
            // to handle LPROJECT table; tablesToIgnore contains PROJECT table.
            tablesInInsertOrder = new ArrayList<>(descriptor.getMultipleTableInsertOrder().size());
            for (DatabaseTable table : descriptor.getMultipleTableInsertOrder()) {
                if (!tablesToIgnore.contains(table)) {
                    tablesInInsertOrder.add(table);
                }
            }
        }

        if (!tablesInInsertOrder.isEmpty()) {
            for (DatabaseTable table : tablesInInsertOrder) {
                SQLDeleteAllStatementForTempTable deleteStatement
                    = buildDeleteAllStatementForTempTable(rootTable, rootTablePrimaryKeyFields, table, getPrimaryKeyFieldsForTable(descriptor, table));
                statements.add(deleteStatement);
                // Most databases support delete cascade constraints by specifying a ON DELETE CASCADE option when defining foreign key constraints.
                // However some databases which don't support foreign key constraints cannot use delete cascade constraints.
                // Therefore each delete operation should be executed in such a database platform instead of delegating delete cascade constraints.
                boolean supportForeignKeyConstraints = getSession().getPlatform().supportsForeignKeyConstraints();
                boolean supportCascadeOnDelete = supportForeignKeyConstraints && descriptor.isCascadeOnDeleteSetOnDatabaseOnSecondaryTables();
                // Only delete from first table if delete is cascaded on the database.
                if (supportCascadeOnDelete) {
                    break;
                }
            }
        }

        // Add statements for ManyToMany and DirectCollection mappings, also of a subclass without a table of its own
        List<SQLDeleteAllStatementForTempTable> deleteStatementsForMappings
            = buildDeleteAllStatementsForMappingsWithTempTable(descriptor, rootTable, tablesToIgnore == null);
        statements.addAll(deleteStatementsForMappings);

        // TBD: should we ignore subclasses in case descriptor doesn't want us to read them in?
        //** Currently in this code we do ignore.
        //** If it will be decided that we need to handle children in all cases
        //** the following statement should be changed to: boolean shouldHandleChildren = descriptor.hasInheritance() && descriptor.getInheritancePolicy().hasChildren();
        boolean shouldHandleChildren = descriptor.hasInheritance() && descriptor.getInheritancePolicy().hasChildren() && descriptor.getInheritancePolicy().shouldReadSubclasses();

        // Perform a nested method call for each child
        if (shouldHandleChildren) {
            // In Employee example: query for Project will make nested calls to
            // LargeProject and SmallProject and ask them to ignore PROJECT table
            List<DatabaseTable> tablesToIgnoreForChildren = new ArrayList<>();
            // The tables this descriptor has ignored, its children also should ignore.
            if (tablesToIgnore != null) {
                tablesToIgnoreForChildren.addAll(tablesToIgnore);
            }

            // If the descriptor reads subclasses there is no need for
            // subclasses to process its tables for the second time.
            if (descriptor.getInheritancePolicy().shouldReadSubclasses()) {
                tablesToIgnoreForChildren.addAll(tablesInInsertOrder);
            }

            Iterator<ClassDescriptor> it = descriptor.getInheritancePolicy().getChildDescriptors().iterator();
            while (it.hasNext()) {
                ClassDescriptor childDescriptor = it.next();

                //recursively build for child descriptors
                List<SQLDeleteAllStatementForTempTable> childStatements = buildDeleteAllStatementsForTempTable(childDescriptor, rootTable, rootTablePrimaryKeyFields, tablesToIgnoreForChildren);
                statements.addAll(childStatements);
            }
        }

        return statements;
    }

    /**
     * Build SQL delete statement which delete from target table using temporary table.
     * @return SQLDeleteAllStatementForTempTable
     */
    private SQLDeleteAllStatementForTempTable buildDeleteAllStatementForTempTable(DatabaseTable rootTable, List<DatabaseField> rootTablePrimaryKeyFields, DatabaseTable targetTable, List<DatabaseField> targetTablePrimaryKeyFields) {
        SQLDeleteAllStatementForTempTable deleteStatement = new SQLDeleteAllStatementForTempTable();
        deleteStatement.setMode(SQLModifyAllStatementForTempTable.UPDATE_ORIGINAL_TABLE);
        deleteStatement.setTable(rootTable);
        deleteStatement.setPrimaryKeyFields(rootTablePrimaryKeyFields);
        deleteStatement.setTargetTable(targetTable);
        deleteStatement.setTargetPrimaryKeyFields(targetTablePrimaryKeyFields);
        return deleteStatement;
    }

    protected List<SQLUpdateAllStatementForTempTable> buildStatementsForUpdateAllForTempTables(DatabaseTable table, Map<DatabaseField, Expression> databaseFieldsToValues, List<DatabaseField> primaryKeyFields) {
        List<SQLUpdateAllStatementForTempTable> statements = new ArrayList<>(4);

        List<DatabaseField> allFields = new ArrayList<>();
        Iterator<DatabaseField> it = getDescriptor().getFields().iterator();
        while(it.hasNext()) {
            DatabaseField field = it.next();
            if(table.equals(field.getTable())) {
                allFields.add(field);
            }
        }

        Collection<DatabaseField> assignedFields = databaseFieldsToValues.keySet();
        Map<DatabaseField, Expression> databaseFieldsToValuesForInsert = databaseFieldsToValues;
        Collection<DatabaseField> assignedFieldsForInsert = assignedFields;

        // The platform doesn't allow nulls in select clause.
        // Remove all the constant expressions with value null:
        // can do that because all fields initialized to null when temp. table created.
        if(!getExecutionSession().getPlatform().isNullAllowedInSelectClause()) {
            databaseFieldsToValuesForInsert = new HashMap<>(databaseFieldsToValues.size());
            Iterator<Map.Entry<DatabaseField, Expression>> itEntries = databaseFieldsToValues.entrySet().iterator();
            while(itEntries.hasNext()) {
                Map.Entry<DatabaseField, Expression> entry = itEntries.next();
                if(entry.getValue() instanceof ConstantExpression constExp) {
                    if(constExp.getValue() == null) {
                        continue;
                    }
                }
                databaseFieldsToValuesForInsert.put(entry.getKey(), entry.getValue());
            }
            assignedFieldsForInsert = databaseFieldsToValuesForInsert.keySet();
        }

        SQLUpdateAllStatementForTempTable createTempTableStatement = new SQLUpdateAllStatementForTempTable();
        createTempTableStatement.setMode(SQLModifyAllStatementForTempTable.CREATE_TEMP_TABLE);
        createTempTableStatement.setTable(table);
        createTempTableStatement.setAllFields(allFields);
        createTempTableStatement.setAssignedFields(assignedFields);
        createTempTableStatement.setPrimaryKeyFields(primaryKeyFields);
        statements.add(createTempTableStatement);

        SQLSelectStatement selectStatement = createSQLSelectStatementForModifyAllForTempTable(databaseFieldsToValuesForInsert);
        SQLCall selectCall = (SQLCall)selectStatement.buildCall(getSession(), getQuery());
        SQLUpdateAllStatementForTempTable insertStatement = new SQLUpdateAllStatementForTempTable();
        insertStatement.setMode(SQLModifyAllStatementForTempTable.INSERT_INTO_TEMP_TABLE);
        insertStatement.setTable(table);
        insertStatement.setTranslationRow(getTranslationRow());
        insertStatement.setSelectCall(selectCall);
        insertStatement.setAssignedFields(assignedFieldsForInsert);
        insertStatement.setPrimaryKeyFields(primaryKeyFields);
        statements.add(insertStatement);

        SQLUpdateAllStatementForTempTable updateStatement = new SQLUpdateAllStatementForTempTable();
        updateStatement.setMode(SQLModifyAllStatementForTempTable.UPDATE_ORIGINAL_TABLE);
        updateStatement.setTable(table);
        updateStatement.setTranslationRow(getTranslationRow());
        updateStatement.setAssignedFields(assignedFields);
        updateStatement.setPrimaryKeyFields(primaryKeyFields);
        statements.add(updateStatement);

        SQLUpdateAllStatementForTempTable cleanupStatement = new SQLUpdateAllStatementForTempTable();
        cleanupStatement.setMode(SQLModifyAllStatementForTempTable.CLEANUP_TEMP_TABLE);
        cleanupStatement.setTable(table);
        statements.add(cleanupStatement);

        return statements;
    }

    protected List<DatabaseField> getPrimaryKeyFieldsForTable(DatabaseTable table) {
        return getPrimaryKeyFieldsForTable(getDescriptor(), table);
    }

    protected List<DatabaseField> getPrimaryKeyFieldsForTable(ClassDescriptor descriptor, DatabaseTable table) {
        List<DatabaseField> mainTablePrimaryKeyFields = descriptor.getPrimaryKeyFields();
        if(table.equals(descriptor.getTables().get(0))) {
            return mainTablePrimaryKeyFields;
        } else {
            List<DatabaseField> primaryKeyFields;
            Map<DatabaseField, DatabaseField> additionalPksMap = descriptor.getAdditionalTablePrimaryKeyFields().get(table);
            primaryKeyFields = new ArrayList<>(additionalPksMap.size());
            for (DatabaseField field : mainTablePrimaryKeyFields) {
                primaryKeyFields.add(additionalPksMap.get(field));
            }
            return primaryKeyFields;
        }
    }

    /**
     * INTERNAL
     * Read all rows from the database. The code to retrieve the full inheritance hierarchy was removed.
     *
     * @return Vector containing the database rows.
     * @exception  DatabaseException - an error has occurred on the database.
     */
    @Override
    public Vector selectAllReportQueryRows() throws DatabaseException {
        return selectAllRowsFromTable();
    }

    /**
     * Read all rows from the database.
     * @return Vector containing the database rows.
     * @exception  DatabaseException - an error has occurred on the database.
     */
    @Override
    public Vector selectAllRows() throws DatabaseException {
        // Check for multiple table inheritance which may require multiple queries.
        if (!((ObjectLevelReadQuery)this.query).shouldOuterJoinSubclasses()) {
            ClassDescriptor descriptor = getDescriptor();
            if (descriptor.hasInheritance() && descriptor.getInheritancePolicy().requiresMultipleTableSubclassRead() && (!descriptor.getInheritancePolicy().hasView())) {
                return descriptor.getInheritancePolicy().selectAllRowUsingMultipleTableSubclassRead((ObjectLevelReadQuery)this.query);
            }
        }
        return selectAllRowsFromTable();
    }

    /**
     * Read all rows from the database.
     * This is used only from query mechanism on a abstract-multiple table read.
     */
    public Vector selectAllRowsFromConcreteTable() throws DatabaseException {
        ObjectLevelReadQuery query = (ObjectLevelReadQuery)this.query;
        // PERF: First check the subclass calls cache for the prepared call.
        // Must clear the translation row to avoid in-lining parameters unless not a prepared query.
        boolean shouldPrepare = query.shouldPrepare();
        DatabaseCall call = null;
        if (shouldPrepare) {
            call = query.getConcreteSubclassCalls().get(query.getReferenceClass());
        }
        if (call == null) {
            AbstractRecord translationRow = query.getTranslationRow();
            if (shouldPrepare) {
                query.setTranslationRow(null);
            }
            SQLSelectStatement statement = buildConcreteSelectStatement();
            setSQLStatement(statement);
            // Must also build the call.
            super.prepareSelectAllRows();
            if (shouldPrepare) {
                if (query.hasJoining()) {
                    query.getConcreteSubclassJoinedMappingIndexes().put(query.getReferenceClass(), query.getJoinedAttributeManager().getJoinedMappingIndexes_());
                }
                cacheConcreteSubclassCall(query, statement);
                query.setTranslationRow(translationRow);
            }
        } else {
            // The query of a call is the one that executes it, so the cached call must not be changed.
            setCall(call.clone());
            if (shouldPrepare && query.hasJoining()) {
                query.getJoinedAttributeManager().setJoinedMappingIndexes_(query.getConcreteSubclassJoinedMappingIndexes().get(query.getReferenceClass()));
            }
        }

        return super.selectAllRows();
    }

    /**
     * Cache the prepared call for the next executions, which share the cache.
     * It must not reference the query, because the query references the unit of work that executes it.
     * The parameters of the call reference the statement, which needs the query only until the call is printed.
     */
    private void cacheConcreteSubclassCall(ObjectLevelReadQuery query, SQLSelectStatement statement) {
        DatabaseCall cachedCall = (DatabaseCall)this.call.clone();
        cachedCall.setQuery(null);
        statement.setQuery(null);
        query.getConcreteSubclassCalls().put(query.getReferenceClass(), cachedCall);
    }

    /**
     * Read all rows from the database.
     * @return Vector containing the database rows.
     * @exception  DatabaseException - an error has occurred on the database.
     */
    public Vector selectAllRowsFromTable() throws DatabaseException {
        return super.selectAllRows();
    }

    /**
     * Read a single row from the database. Create an SQL statement object,
     * use it to create an SQL command string, and delegate row building
     * responsibility to the accessor.
     */
    @Override
    public AbstractRecord selectOneRow() throws DatabaseException {
        // Check for multiple table inheritance which may require multiple queries.
        if (!getReadObjectQuery().shouldOuterJoinSubclasses()) {
            ClassDescriptor descriptor = getDescriptor();
            if (descriptor.hasInheritance() && descriptor.getInheritancePolicy().requiresMultipleTableSubclassRead() && (!descriptor.getInheritancePolicy().hasView())) {
                return descriptor.getInheritancePolicy().selectOneRowUsingMultipleTableSubclassRead((ReadObjectQuery)this.query);
            }
        }
        return selectOneRowFromTable();
    }

    /**
     * Read a single row from the database.
     * This is used from query  mechanism during an abstract-multiple table read.
     */
    public AbstractRecord selectOneRowFromConcreteTable() throws DatabaseException {
        ObjectLevelReadQuery query = (ObjectLevelReadQuery)this.query;
        // PERF: First check the subclass calls cache for the prepared call.
        // Must clear the translation row to avoid in-lining parameters unless not a prepared query.
        boolean shouldPrepare = query.shouldPrepare();
        DatabaseCall call = null;
        if (shouldPrepare) {
            call = query.getConcreteSubclassCalls().get(query.getReferenceClass());
        }
        if (call == null) {
            AbstractRecord translationRow = query.getTranslationRow();
            if (shouldPrepare) {
                query.setTranslationRow(null);
            }
            SQLSelectStatement statement = buildConcreteSelectStatement();
            setSQLStatement(statement);
            // Must also build the call.
            super.prepareSelectOneRow();
            if (shouldPrepare) {
                if (query.hasJoining()) {
                    query.getConcreteSubclassJoinedMappingIndexes().put(query.getReferenceClass(), query.getJoinedAttributeManager().getJoinedMappingIndexes_());
                }
                cacheConcreteSubclassCall(query, statement);
                query.setTranslationRow(translationRow);
            }
        } else {
            // The query of a call is the one that executes it, so the cached call must not be changed.
            setCall(call.clone());
            if (shouldPrepare && query.hasJoining()) {
                query.getJoinedAttributeManager().setJoinedMappingIndexes_(query.getConcreteSubclassJoinedMappingIndexes().get(query.getReferenceClass()));
            }
        }

        return super.selectOneRow();
    }

    /**
     * Read a single row from the database. Create an SQL statement object,
     * use it to create an SQL command string, and delegate row building
     * responsibility to the accessor.
     */
    public AbstractRecord selectOneRowFromTable() throws DatabaseException {
        return super.selectOneRow();
    }

    /**
     * Set the selection criteria of the query.
     */
    public void setSelectionCriteria(Expression expression) {
        this.selectionCriteria = expression;
    }

    /**
     * Pass to this method a table mapped by query's descriptor.
     * Returns the highest descriptor in inheritance hierarchy that mapps this table.
     */
    protected ClassDescriptor getHighestDescriptorMappingTable(DatabaseTable table) {
        // find the highest descriptor in inheritance hierarchy mapped to the table
        ClassDescriptor desc = getDescriptor();
        ClassDescriptor parentDescriptor = getDescriptor().getInheritancePolicy().getParentDescriptor();
        while(parentDescriptor != null && parentDescriptor.getTables().contains(table)) {
            desc = parentDescriptor;
            parentDescriptor =  parentDescriptor.getInheritancePolicy().getParentDescriptor();
        }
        return desc;
    }

    private boolean isValueObjectEmbeddableAndParameter(Object valueObject) {
        if (valueObject instanceof ParameterExpression) {
            Class type = (Class) ((ParameterExpression)valueObject).getType();
            if (getSession().getDescriptor(type) != null) {
                return true;
            }
        }
        return false;
    }
}
