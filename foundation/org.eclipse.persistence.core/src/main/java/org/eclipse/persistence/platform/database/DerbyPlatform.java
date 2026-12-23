/*
 * Copyright (c) 2025, 2026 Contributors to the Eclipse Foundation.
 * Copyright (c) 2005, 2026 Oracle and/or its affiliates. All rights reserved.
 * Copyright (c) 2005, 2024 IBM Corporation. All rights reserved.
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
//     Sun Microsystems
//     09/14/2011-2.3.1 Guy Pelletier
//       - 357533: Allow DDL queries to execute even when Multitenant entities are part of the PU
//     03/18/2015-2.6.0 Joe Grassel
//       - 462498: Missing isolation level expression in SQL for Derby platform
//     02/01/2022: Tomas Kraus
//       - Issue 1442: Implement New Jakarta Persistence 3.1 Features
//     12/02/2026-6.0 Doug Clarke
//       - 2776: map the Jakarta Persistence portable CAST targets to database types,
//         developed with assistance from Claude Code (Anthropic), per the Eclipse Foundation generative AI policy.
//     12/03/2026-6.0 Doug Clarke
//       - 2776: CAST a double or nested CAST to STRING and a string to DOUBLE or FLOAT, keep serialVersionUID,
//         developed with assistance from Claude Code (Anthropic), per the Eclipse Foundation generative AI policy.
//     12/06/2026-6.0 Doug Clarke
//       - 2776: CAST to STRING keeps a character value unchanged, except a compared CLOB,
//         developed with assistance from Claude Code (Anthropic), per the Eclipse Foundation generative AI policy.
//     12/07/2026-6.0 Doug Clarke
//       - 2776: compare a CLOB longer than VARCHAR(32672) as unequal for JPQL NULLIF,
//         developed with assistance from Claude Code (Anthropic), per the Eclipse Foundation generative AI policy.
//     12/08/2026-6.0 Doug Clarke
//       - 2776: compare a CLOB longer than VARCHAR(32672) as unequal for JPQL =, <>, IN and NOT IN,
//         developed with assistance from Claude Code (Anthropic), per the Eclipse Foundation generative AI policy.
//     12/08/2026-6.0 Doug Clarke
//       - 2776: compare the whole CLOB with LENGTH and LOCATE, so a value of any length is compared exactly,
//         developed with assistance from Claude Code (Anthropic), per the Eclipse Foundation generative AI policy.
package org.eclipse.persistence.platform.database;

import org.eclipse.persistence.exceptions.DatabaseException;
import org.eclipse.persistence.exceptions.ValidationException;
import org.eclipse.persistence.expressions.Expression;
import org.eclipse.persistence.expressions.ExpressionOperator;
import org.eclipse.persistence.expressions.ListExpressionOperator;
import org.eclipse.persistence.internal.core.helper.CoreClassConstants;
import org.eclipse.persistence.internal.databaseaccess.DatabaseCall;
import org.eclipse.persistence.internal.expressions.CollectionExpression;
import org.eclipse.persistence.internal.expressions.CompoundExpression;
import org.eclipse.persistence.internal.expressions.ConstantExpression;
import org.eclipse.persistence.internal.expressions.ExpressionJavaPrinter;
import org.eclipse.persistence.internal.expressions.ExpressionSQLPrinter;
import org.eclipse.persistence.internal.expressions.ExtractOperator;
import org.eclipse.persistence.internal.expressions.FunctionExpression;
import org.eclipse.persistence.internal.expressions.ParameterExpression;
import org.eclipse.persistence.internal.expressions.SQLSelectStatement;
import org.eclipse.persistence.internal.helper.ClassConstants;
import org.eclipse.persistence.internal.helper.ConversionManager;
import org.eclipse.persistence.internal.helper.DatabaseField;
import org.eclipse.persistence.internal.helper.DatabaseTable;
import org.eclipse.persistence.internal.helper.Helper;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.logging.SessionLog;
import org.eclipse.persistence.queries.Call;
import org.eclipse.persistence.queries.DataReadQuery;
import org.eclipse.persistence.queries.ScrollableCursor;
import org.eclipse.persistence.queries.ValueReadQuery;
import org.eclipse.persistence.tools.schemaframework.FieldDefinition;

import java.io.IOException;
import java.io.Serial;
import java.io.Writer;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.sql.CallableStatement;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Types;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Vector;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * <p><b>Purpose</b>: Provides Derby DBMS specific behavior.
 *
 * @since TOPLink Essentials 1.0
 */
public class DerbyPlatform extends DB2Platform {

    private static final String MAX_VARCHAR = "VARCHAR(32672)";

    /** Column types whose values a temporary table column can hold. */
    private static final Pattern EXACT_TYPE = Pattern.compile("(?<char>(VAR)?CHAR\\b)|(?<integer>(INT|INTEGER|BIGINT|SMALLINT)\\b)"
            + "|(DECIMAL|DEC|NUMERIC) *\\( *\\d+ *(, *\\d+ *)?\\)");

    /**
     * The value computed for this class before it declared one (issue 2776), so that a
     * serialized login, such as the one {@code RemoteSessionController.getLogin()} returns,
     * stays compatible with versions that computed it.
     */
    @Serial
    private static final long serialVersionUID = 6168204648645906704L;

    public static final int MAX_CLOB = 2147483647;  //The maximum clob/blob size is 2 gigs in Derby.
    public static final int MAX_BLOB = MAX_CLOB;

    /** Allow sequence support to be disabled for Derby {@literal <} 10.6.1. */
    protected boolean isSequenceSupported = false;

    /** {@literal <} = 10.6.1.0 supports parameters with OFFSET/FETCH - DERBY-4208 */
    boolean isOffsetFetchParameterSupported = false;

    protected boolean isConnectionDataInitialized;

    public DerbyPlatform() {
        super();
    }

    /**
     * INTERNAL:
     * TODO: Need to find out how can byte arrays be inlined in Derby
     */
    @Override
    protected void appendByteArray(byte[] bytes, Writer writer) throws IOException {
            super.appendByteArray(bytes, writer);
    }

    /**
     * INTERNAL:
     * This method returns the query to select the timestamp from the server
     * for Derby.
     */
    @Override
    public ValueReadQuery getTimestampQuery() {
        if (timestampQuery == null) {
            timestampQuery = new ValueReadQuery();
            timestampQuery.setSQLString("VALUES CURRENT_TIMESTAMP");
            timestampQuery.setAllowNativeSQLQuery(true);
        }
        return timestampQuery;

    }

    /**
     * INTERNAL:
     * Not currently used.
     */
    @Override
    public Vector getNativeTableInfo(String table, String creator, AbstractSession session) {
        throw new RuntimeException("Not supported");
    }

    /**
     * INTERNAL:
     * Answers whether platform is Derby
     */
    @Override
    public boolean isDerby() {
        return true;
    }

    @Override
    public boolean isDB2() {
        //This class inherits from DB2. But it is not DB2
        return false;
    }
    
    /**
     * Used to determine if the platform should perform partial parameter binding or not
     * Enabled for DB2 and DB2 for zOS to add support for partial binding
     */
    @Override
    public boolean shouldBindPartialParameters() {
        // This class inherits from DB2. But it is not DB2
        return this.shouldBindPartialParameters;
    }
    
    

    @Override
    public String getSelectForUpdateString() {
        return " FOR UPDATE WITH RS";
    }


    /**
     * Allow for the platform to ignore exceptions.
     */
    @Override
    public boolean shouldIgnoreException(SQLException exception) {
        // Nothing is ignored.
        return false;
    }


    /**
     * INTERNAL:
     */
    @Override
    protected String getCreateTempTableSqlSuffix() {
        return " ON COMMIT DELETE ROWS NOT LOGGED";
    }

    /**
     * INTERNAL:
     * Derby runs an outer join in a correlated sub-select again for each row,
     * so the rows to modify are selected once into a temporary table.
     */
    @Override
    public boolean shouldUseTempStorageForModifyAllWithOuterJoinedSharedTable(Collection<DatabaseField> fields) {
        return fields.stream().allMatch(field -> getExactTempTableType(field) != null);
    }

    /**
     * INTERNAL:
     * A table declared with DECLARE GLOBAL TEMPORARY TABLE is visible only to its connection and can be dropped,
     * so each query declares it with just the columns it needs. Other columns may have types
     * that Derby doesn't allow there, such as BLOB and CLOB.
     */
    @Override
    public boolean supportsLocalTempTables() {
        return true;
    }

    /**
     * INTERNAL:
     */
    @Override
    protected FieldDefinition buildTempTableFieldDefinition(DatabaseField field) {
        String typeName = getExactTempTableType(field);
        return typeName == null ? super.buildTempTableFieldDefinition(field)
                : new FieldDefinition(field.getNameDelimited(this), typeName);
    }

    /**
     * INTERNAL:
     * The type of the attribute doesn't tell the type of the column: a String may be mapped to an INTEGER column.
     * Unlike other statements, an insert into a temporary table can't convert the values, so the type is read from the database.
     */
    @Override
    public DatabaseField getTempTableField(DatabaseField field, AbstractSession session) {
        if ((field.getColumnDefinition() != null && !field.getColumnDefinition().isEmpty()) || !session.isConnected()) {
            return field;
        }
        String columnType = readColumnType(field, session);
        if (columnType == null) {
            return field;
        }
        DatabaseField typedField = field.clone();
        typedField.setColumnDefinition(columnType);
        return typedField;
    }

    /**
     * Return the type of the column, for instance "DECIMAL(9,2)", or null if it can't be read.
     * It comes from the metadata of an empty result: the types in the system catalog are Java objects,
     * which an application that has only the Derby client can't read.
     */
    private String readColumnType(DatabaseField field, AbstractSession session) {
        DataReadQuery query = new DataReadQuery("SELECT " + field.getNameDelimited(this)
                + " FROM " + field.getTable().getQualifiedNameDelimited(this) + " WHERE 1 = 0");
        query.useScrollableCursor(1);
        ScrollableCursor cursor = null;
        try {
            cursor = (ScrollableCursor) session.executeQuery(query);
            ResultSetMetaData metaData = cursor.getResultSet().getMetaData();
            String typeName = metaData.getColumnTypeName(1);
            return metaData.getColumnType(1) == Types.DECIMAL || metaData.getColumnType(1) == Types.NUMERIC
                    ? typeName + "(" + metaData.getPrecision(1) + "," + metaData.getScale(1) + ")" : typeName;
        } catch (DatabaseException | SQLException exception) {
            session.log(SessionLog.FINE, SessionLog.QUERY, exception.getMessage(), null, null, false);
            return null;
        } finally {
            if (cursor != null) {
                cursor.close();
            }
        }
    }

    /**
     * Return a type of a temporary table column that holds any value of the field without a loss, or null if it isn't known.
     * The column definition decides, the type of the attribute is used only without one.
     */
    private static String getExactTempTableType(DatabaseField field) {
        Class<?> type = ConversionManager.getObjectClass(field.getType());
        String definition = field.getColumnDefinition() == null ? "" : field.getColumnDefinition().trim().toUpperCase(Locale.ROOT);
        if (!definition.isEmpty()) {
            Matcher matcher = EXACT_TYPE.matcher(definition);
            if (!matcher.lookingAt() || definition.contains("BIT DATA")) {
                return null;
            }
            if (matcher.group("char") != null) {
                return MAX_VARCHAR;
            }
            return matcher.group("integer") != null && type == Long.class ? "BIGINT" : matcher.group();
        }
        if (type == String.class) {
            return MAX_VARCHAR;
        }
        if (type == Integer.class) {
            return "INTEGER";
        }
        if (type == Long.class) {
            return "BIGINT";
        }
        if (type == Short.class) {
            return "SMALLINT";
        }
        if (type == BigInteger.class) {
            return "DECIMAL(31)";
        }
        // Without a precision or scale the column may have more decimal places than the default type.
        if (type == BigDecimal.class && (field.getPrecision() > 0 || field.getScale() > 0)) {
            return "DECIMAL(31," + field.getScale() + ")";
        }
        return null;
    }

    /**
     * INTERNAL:
     * Build the identity query for native sequencing.
     */
    @Override
    public ValueReadQuery buildSelectQueryForIdentity() {
        ValueReadQuery selectQuery = new ValueReadQuery();
        selectQuery.setSQLString("values IDENTITY_VAL_LOCAL()");
        return selectQuery;
    }

    /**
     * INTERNAL:
     * Indicates whether temporary table can specify primary keys (some platforms don't allow that).
     * Used by writeCreateTempTableSql method.
     */
    @Override
    protected boolean shouldTempTableSpecifyPrimaryKeys() {
        return false;
    }

    /**
     * INTERNAL:
     */
    @Override
    protected String getCreateTempTableSqlBodyForTable(DatabaseTable table) {
        // returning null includes fields of the table in body
        // see javadoc of DatabasePlatform#getCreateTempTableSqlBodyForTable(DataBaseTable)
        // for details
        return null;
    }

    /**
     * INTERNAL:
     * May need to override this method if the platform supports temporary tables
     * and the generated sql doesn't work.
     * Write an sql string for updating the original table from the temporary table.
     * Precondition: supportsTempTables() == true.
     * Precondition: pkFields and assignFields don't intersect.
     * @param writer for writing the sql
     * @param table is original table for which temp table is created.
     * @param pkFields - primary key fields for the original table.
     * @param assignedFields - fields to be assigned a new value.
     */
    @Override
    public void writeUpdateOriginalFromTempTableSql(Writer writer, DatabaseTable table,
                                                    Collection<DatabaseField> pkFields,
                                                    Collection<DatabaseField> assignedFields) throws IOException
    {
        writer.write("UPDATE ");
        String tableName = table.getQualifiedNameDelimited(this);
        writer.write(tableName);
        writer.write(" SET ");

        String tempTableName = getTempTableForTable(table).getQualifiedNameDelimited(this);
        boolean isFirst = true;
        Iterator<DatabaseField> itFields = assignedFields.iterator();
        while(itFields.hasNext()) {
            if(isFirst) {
                isFirst = false;
            } else {
                writer.write(", ");
            }
            DatabaseField field = itFields.next();
            String fieldName = field.getNameDelimited(this);
            writer.write(fieldName);
            writer.write(" = (SELECT ");
            writer.write(fieldName);
            writer.write(" FROM ");
            writer.write(tempTableName);
            writeAutoJoinWhereClause(writer, null, tableName, pkFields, this);
            writer.write(")");
        }

        writer.write(" WHERE EXISTS(SELECT ");
        writer.write(pkFields.iterator().next().getNameDelimited(this));
        writer.write(" FROM ");
        writer.write(tempTableName);
        writeAutoJoinWhereClause(writer, null, tableName, pkFields, this);
        writer.write(")");
    }

    @Override
    protected void setNullFromDatabaseField(DatabaseField databaseField, PreparedStatement statement, int index) throws SQLException {
        int jdbcType = databaseField.getSqlType();
        if (jdbcType == DatabaseField.NULL_SQL_TYPE) {
            jdbcType = statement.getParameterMetaData().getParameterType(index);
        }

        statement.setNull(index, jdbcType);
    }

    /**
     * Initialize any platform-specific operators
     */
    @Override
    protected void initializePlatformOperators() {
        super.initializePlatformOperators();
        // Derby does not support DECIMAL, but does have a DOUBLE function.
        addOperator(ExpressionOperator.simpleFunction(ExpressionOperator.ToNumber, "DOUBLE"));
        addOperator(derbyExtractOperator());
        addOperator(derbyPowerOperator());
        addOperator(derbyLeftOperator());
        addOperator(derbyRightOperator());
        addOperator(derbyLocateOperator(false));
        addOperator(derbyLocateOperator(true));

        addOperator(avgOperator());
        addOperator(sumOperator());

        addOperator(equalOperator());
        addOperator(notEqualOperator());
        addOperator(lessThanOperator());
        addOperator(lessThanEqualOperator());
        addOperator(greaterThanOperator());
        addOperator(greaterThanEqualOperator());
        addOperator(modOperator());

        addOperator(betweenOperator());
        addOperator(notBetweenOperator());
        addOperator(inOperator());

        addOperator(addOperator());
        addOperator(subtractOperator());
        addOperator(multiplyOperator());
        addOperator(divideOperator());
    }

    private static ExpressionOperator derbyLocateOperator(boolean withStart) {
        ExpressionOperator operator = withStart ? ExpressionOperator.locate2() : ExpressionOperator.locate();
        operator.setIsBindingSupported(true);
        if (withStart) {
            // Derby treats a null start as one; preserve the null result required by LOCATE.
            operator.printsAs(List.of("CASE WHEN CAST(",
                    " AS INTEGER) IS NULL THEN CAST(NULL AS INTEGER) ELSE LOCATE(", ", ", ", ", ") END"));
            operator.setArgumentIndices(new int[]{2, 1, 0, 2});
        } else {
            // Derby infers LOCATE nullability from the search argument alone. Keep nullable
            // result metadata when a non-null search is applied to a null source, so the
            // network client reads the null indicator correctly. Evaluate each operand once.
            operator.printsAs(List.of("CASE WHEN 1 = 1 THEN LOCATE(", ", ", ") ELSE CAST(NULL AS INTEGER) END"));
            operator.setArgumentIndices(new int[]{1, 0});
        }
        return operator;
    }

    @Override
    protected boolean usesCodeUnits32ForStringFunctions() {
        return false;
    }

    /**
     * Derby evaluates the typed receiver of COALESCE twice. A simple CASE cannot
     * reuse its cached operand, so give COALESCE an always-null receiver instead.
     * Its unreachable branch infers the SQL type without evaluating the CASE.
     */
    @Override
    protected ExpressionOperator coalesceOperator() {
        ListExpressionOperator operator = new ListExpressionOperator() {
            @Override
            public void printCollection(List<Expression> items, ExpressionSQLPrinter printer) {
                ListExpressionOperator delegate = (ListExpressionOperator) DerbyPlatform.super.coalesceOperator();
                copyTo(delegate);
                int[] indices = delegate.getArgumentIndices(items.size());
                Expression receiver = coalesceCaseReceiver(items, indices, printer);
                if (receiver != null) {
                    // Keep operator configuration and argument changes local to this rendering.
                    List<Expression> arguments = new ArrayList<>(indices.length + 1);
                    arguments.add(receiver);
                    for (int index : indices) {
                        arguments.add(items.get(index));
                    }
                    delegate.setArgumentIndices(null);
                    delegate.setStartStrings(new String[]{"COALESCE(CASE WHEN 1=0 THEN ", " ELSE NULL END, "});
                    delegate.printCollection(arguments, printer);
                } else {
                    delegate.printCollection(items, printer);
                }
            }

            @Override
            public void printJavaCollection(List<Expression> items, ExpressionJavaPrinter printer) {
                ExpressionOperator delegate = DerbyPlatform.super.coalesceOperator();
                copyTo(delegate);
                delegate.printJavaCollection(items, printer);
            }
        };
        ExpressionOperator.coalesce().copyTo(operator);
        return operator;
    }

    private Expression coalesceCaseReceiver(List<Expression> items, int[] indices, ExpressionSQLPrinter printer) {
        boolean stableBinding = printer.getCall().usesBinding(printer.getPlatform())
                && !printer.getPlatform().isDynamicSQLRequiredForFunctions();
        boolean partialBinding = printer.getPlatform().shouldBindPartialParameters();
        for (int index : indices) {
            Expression item = items.get(index);
            if (stableBinding && item.isParameterExpression()) {
                // Automatic CAST modes still leave unknown and some scalar types as bare markers.
                // Conservatively protect a later CASE; explicit CAST expressions stop the scan below.
                if (partialBinding || !Boolean.FALSE.equals(((ParameterExpression) item).canBind())) {
                    continue;
                }
            } else if (stableBinding && item.isConstantExpression() && printer.getPlatform().shouldBindLiterals()) {
                // The inherited partial-binding loop resets these preferences before printing.
                if (partialBinding || !Boolean.FALSE.equals(((ConstantExpression) item).canBind())) {
                    continue;
                }
            }
            if (item instanceof FunctionExpression) {
                return containsSimpleCase(item) ? item : null;
            }
            // Fields, subqueries and other typed receivers stop the scan.
            return null;
        }
        return null;
    }

    private boolean containsSimpleCase(Expression expression) {
        if (expression instanceof FunctionExpression function) {
            int selector = function.getOperator().getSelector();
            if (selector == ExpressionOperator.Case && !function.getChildren().get(0).isExpressionBuilder()) {
                return true;
            }
            // Scalar wrappers may hide the CASE while retaining its evaluation.
            // Nested COALESCE protects its own receiver; aggregates and non-scalar
            // operators must not pull that protection across evaluation boundaries.
            if (selector != ExpressionOperator.Coalesce && (function.getOperator().isFunctionOperator()
                    || selector == ExpressionOperator.Case || selector == ExpressionOperator.CaseCondition)) {
                for (Expression child : function.getChildren()) {
                    if (containsSimpleCase(child)) {
                        return true;
                    }
                }
            }
        } else if (expression instanceof CompoundExpression compound) {
            return containsSimpleCase(compound.getFirstChild()) || containsSimpleCase(compound.getSecondChild());
        }
        return false;
    }

    /**
     * Disable binding support.
     * <p>
     * With binding enabled, Derby will throw an error:
     * <pre>ERROR 42X36: The 'AVG' operator is not allowed to take a ? parameter as an operand.</pre>
     */
    protected ExpressionOperator avgOperator() {
        ExpressionOperator operator = disableAllBindingExpression();
        ExpressionOperator.average().copyTo(operator);
        return operator;
    }

    /**
     * Disable binding support.
     * <p>
     * With binding enabled, Derby will throw an error:
     * <pre>ERROR 42X36: The 'SUM' operator is not allowed to take a ? parameter as an operand.</pre>
     */
    protected ExpressionOperator sumOperator() {
        ExpressionOperator operator = disableAllBindingExpression();
        ExpressionOperator.sum().copyTo(operator);
        return operator;
    }

    /**
     * Derby requires that at least one argument be a known type
     * <p>
     * With binding enabled, Derby will throw an error:
     * <pre>ERROR 42X35: It is not allowed for both operands of '=' to be ? parameters.</pre>
     */
    protected ExpressionOperator equalOperator() {
        ExpressionOperator operator = disableAtLeast1BindingExpression();
        ExpressionOperator.equal().copyTo(operator);
        return operator;
    }

    /**
     * Derby requires that at least one argument be a known type
     * <p>
     * With binding enabled, Derby will throw an error:
     * <pre>ERROR 42X35: It is not allowed for both operands of '&lt;&gt;' to be ? parameters.</pre>
     */
    protected ExpressionOperator notEqualOperator() {
        ExpressionOperator operator = disableAtLeast1BindingExpression();
        ExpressionOperator.notEqual().copyTo(operator);
        return operator;
    }

    /**
     * Derby requires that at least one argument be a known type
     * <p>
     * With binding enabled, Derby will throw an error:
     * <pre>ERROR 42X35: It is not allowed for both operands of '&gt;' to be ? parameters.</pre>
     */
    protected ExpressionOperator greaterThanOperator() {
        ExpressionOperator operator = disableAtLeast1BindingExpression();
        ExpressionOperator.greaterThan().copyTo(operator);
        return operator;
    }

    /**
     * Derby requires that at least one argument be a known type
     * <p>
     * With binding enabled, Derby will throw an error:
     * <pre>ERROR 42X35: It is not allowed for both operands of '&gt;=' to be ? parameters.</pre>
     */
    protected ExpressionOperator greaterThanEqualOperator() {
        ExpressionOperator operator = disableAtLeast1BindingExpression();
        ExpressionOperator.greaterThanEqual().copyTo(operator);
        return operator;
    }

    /**
     * Derby requires that at least one argument be a known type
     * <p>
     * With binding enabled, Derby will throw an error:
     * <pre>ERROR 42X35: It is not allowed for both operands of '&lt;' to be ? parameters.</pre>
     */
    protected ExpressionOperator lessThanOperator() {
        ExpressionOperator operator = disableAtLeast1BindingExpression();
        ExpressionOperator.lessThan().copyTo(operator);
        return operator;
    }

    /**
     * Derby requires that at least one argument be a known type
     * <p>
     * With binding enabled, Derby will throw an error:
     * <pre>ERROR 42X35: It is not allowed for both operands of '&lt;=' to be ? parameters.</pre>
     */
    protected ExpressionOperator lessThanEqualOperator() {
        ExpressionOperator operator = disableAtLeast1BindingExpression();
        ExpressionOperator.lessThanEqual().copyTo(operator);
        return operator;
    }

    /**
     * Derby has no POWER function. POWER(a, b) is emulated as EXP(b * LN(a)), which only works for
     * a positive base:
     * <pre>
     * CASE WHEN a = 0 THEN CASE WHEN b &gt; 0 THEN 0 WHEN b = 0 THEN 1 ELSE error END
     *      ELSE EXP(b * LN(ABS(a)))
     *           * CASE WHEN a &lt; 0 THEN CASE WHEN FLOOR(b / 2) * 2 = b THEN 1   -- even exponent
     *                                     WHEN FLOOR(b) = b THEN -1            -- odd exponent
     *                                     ELSE error END                       -- fractional exponent
     *                  ELSE 1 END END
     * </pre>
     * The sign is tested with {@code a < 0} so that a NULL base takes the ELSE 1 branch: the magnitude is then
     * NULL, and a fractional exponent must not reach the error.
     * The error is LN(0 * b), which Derby rejects as out of range, or NULL if b is NULL. It is the result for
     * a zero base with a negative exponent and for a negative base with a fractional exponent. The exponent has
     * to be exact: a nested POWER can be off in the last digit and then counts as fractional.
     * <p>
     * All literals are DOUBLE. Derby takes the type of a parameter from the other operand, so {@code ? > 0} would
     * truncate a bound 0.5 to an INTEGER. The base is printed only three times, because the SQL of a nested
     * POWER grows with each repetition.
     */
    private static ExpressionOperator derbyPowerOperator() {
        ExpressionOperator operator = ExpressionOperator.power();
        final int a = 0;
        final int b = 1;
        operator.printsAs(List.of(
                "(CASE WHEN ", " = 0E0 THEN CASE WHEN ", " > 0E0 THEN 0E0 WHEN ", " = 0E0 THEN 1E0 ELSE LN(0E0*(",
                ")) END ELSE EXP((", ")*LN(ABS((", ")*1E0)))*CASE WHEN ", " < 0E0 THEN CASE WHEN FLOOR((",
                ")/2E0)*2E0 = ", " THEN 1E0 WHEN FLOOR((", ")*1E0) = ", " THEN -1E0 ELSE LN(0E0*(", ")) END ELSE 1E0 END END)"));
        operator.setArgumentIndices(new int[] {a, b, b, b, b, a, a, b, b, b, b, b});
        return operator;
    }

    /**
     * INTERNAL:
     * Derby equivalent to LEFT e.g. LEFT(dname, 5) is SUBSTR e.g. SUBSTR(dname, 1, 5).
     */
    protected static ExpressionOperator derbyLeftOperator() {
        ExpressionOperator exOperator = new ExpressionOperator();
        exOperator.setType(ExpressionOperator.FunctionOperator);
        exOperator.setSelector(ExpressionOperator.Left);
        List<String> v = new ArrayList<>(3);
        v.add("SUBSTR(");
        v.add(", 1, ");
        v.add(")");
        exOperator.printsAs(v);
        exOperator.bePrefix();
        int[] indices = { 0, 1 };
        exOperator.setArgumentIndices(indices);
        exOperator.setNodeClass(ClassConstants.FunctionExpression_Class);
        return exOperator;
    }

    /**
     * INTERNAL:
     * Derby equivalent to RIGHT e.g. RIGHT(dname, 5) is SUBSTR e.g. SUBSTR(dname, LENGTH(dname) +1 - 5, 5).
     */
    protected static ExpressionOperator derbyRightOperator() {
        ExpressionOperator exOperator = new ExpressionOperator();
        exOperator.setType(ExpressionOperator.FunctionOperator);
        exOperator.setSelector(ExpressionOperator.Right);
        List<String> v = new ArrayList<>(3);
        v.add("SUBSTR(");
        v.add(", LENGTH(");
        v.add(") + 1 - ");
        v.add(", ");
        v.add(")");
        exOperator.printsAs(v);
        exOperator.bePrefix();
        int[] indices = { 0, 0, 1, 1 };
        exOperator.setArgumentIndices(indices);
        exOperator.setNodeClass(ClassConstants.FunctionExpression_Class);
        return exOperator;
    }

    // Derby does not suport native EXTRACT at all. There are specific functions for most of the date/time parts.
    // QUARTER part needs to be calculated from MONTH value.
    // SECOND retains the fractional part supported by Derby.
    private static final class DerbyExtractOperator extends ExtractOperator {

        // QUARTER emulation: ((MONTH(:first)+2)/3)
        private static final String[] QUARTER_STRINGS = new String[] {"((MONTH(", ")+2)/3)"};
        // Calendar arithmetic avoids TIMESTAMPDIFF's elapsed-time/DST behavior.
        // Each @ is printed independently so repeated parameters keep their normal binding metadata.
        private static final String[] WEEK_PARTS = isoWeek().split("@", -1);

        private static String daysInYear(String year) {
            return "(CASE WHEN MOD(" + year + ",4)=0 AND (MOD(" + year
                    + ",100)<>0 OR MOD(" + year + ",400)=0) THEN 366 ELSE 365 END)";
        }

        private static String isoWeek() {
            String year = "YEAR(@)";
            String previousYear = "(" + year + "-1)";
            String ordinal = "((367*MONTH(@)-362)/12+DAY(@)-(CASE WHEN MONTH(@)<=2 THEN 0 WHEN "
                    + daysInYear(year) + "=366 THEN 1 ELSE 2 END))";
            String weekday = "MOD(" + previousYear + "+" + previousYear + "/4-" + previousYear
                    + "/100+" + previousYear + "/400+" + ordinal + "-1,7)";
            String thursday = "(" + ordinal + "+3-" + weekday + ")";
            return "((CASE WHEN " + thursday + "<1 THEN " + thursday + "+" + daysInYear(previousYear)
                    + " WHEN " + thursday + ">" + daysInYear(year) + " THEN " + thursday + "-"
                    + daysInYear(year) + " ELSE " + thursday + " END+6)/7)";
        }
        // SECOND retains Derby's fractional seconds and supplies a floating-point result.
        private static final String[] SECOND_STRINGS = new String[] {"CAST(SECOND(", ") AS FLOAT)"};
        // DATE emulation: DATE(:first)
        private static final String[] DATE_STRINGS = new String[] {"DATE(", ")"};
        // TIME emulation: TIME(:first)
        private static final String[] TIME_STRINGS = new String[] {"TIME(", ")"};

        // Derby native database Strings to be printed for EXTRACT expression
        // Printing of prefix database String is set to be skipped for Derby
        private static List<String> derbyDbStrings() {
            final List<String> dbStrings = new ArrayList<>(2);
            dbStrings.add("(");
            dbStrings.add(")");
            return dbStrings;
        }

        private DerbyExtractOperator() {
            // Register custom native database Strings
            super(derbyDbStrings());
            // Skip prefix to be printed from database Strings
            bePostfix();
        }

        @Override
        protected void printQuarterSQL(final Expression first, Expression second, final ExpressionSQLPrinter printer) {
            printer.printString(QUARTER_STRINGS[0]);
            first.printSQL(printer);
            printer.printString(QUARTER_STRINGS[1]);
        }

        @Override
        protected void printQuarterJava(final Expression first, Expression second, final ExpressionJavaPrinter printer) {
            printer.printString(QUARTER_STRINGS[0]);
            first.printJava(printer);
            printer.printString(QUARTER_STRINGS[1]);
        }

        @Override
        protected void printSecondSQL(final Expression first, Expression second, final ExpressionSQLPrinter printer) {
            printer.printString(SECOND_STRINGS[0]);
            first.printSQL(printer);
            printer.printString(SECOND_STRINGS[1]);
        }

        @Override
        protected void printSecondJava(final Expression first, Expression second, final ExpressionJavaPrinter printer) {
            printer.printString(SECOND_STRINGS[0]);
            first.printJava(printer);
            printer.printString(SECOND_STRINGS[1]);
        }

        @Override
        protected void printWeekSQL(final Expression first, Expression second, final ExpressionSQLPrinter printer) {
            printer.printString(WEEK_PARTS[0]);
            for (int i = 1; i < WEEK_PARTS.length; i++) {
                first.printSQL(printer);
                printer.printString(WEEK_PARTS[i]);
            }
        }

        @Override
        protected void printWeekJava(final Expression first, Expression second, final ExpressionJavaPrinter printer) {
            printer.printString(WEEK_PARTS[0]);
            for (int i = 1; i < WEEK_PARTS.length; i++) {
                first.printJava(printer);
                printer.printString(WEEK_PARTS[i]);
            }
        }

        @Override
        protected void printDateSQL(final Expression first, Expression second, final ExpressionSQLPrinter printer) {
            printer.printString(DATE_STRINGS[0]);
            first.printSQL(printer);
            printer.printString(DATE_STRINGS[1]);
        }

        @Override
        protected void printDateJava(final Expression first, Expression second, final ExpressionJavaPrinter printer) {
            printer.printString(DATE_STRINGS[0]);
            first.printJava(printer);
            printer.printString(DATE_STRINGS[1]);
        }

        @Override
        protected void printTimeSQL(final Expression first, Expression second, final ExpressionSQLPrinter printer) {
            printer.printString(TIME_STRINGS[0]);
            first.printSQL(printer);
            printer.printString(TIME_STRINGS[1]);
        }

        @Override
        protected void printTimeJava(final Expression first, Expression second, final ExpressionJavaPrinter printer) {
            printer.printString(TIME_STRINGS[0]);
            first.printJava(printer);
            printer.printString(TIME_STRINGS[1]);
        }
    }

    // Create EXTRACT operator form Derby platform
    private static ExpressionOperator derbyExtractOperator() {
        return new DerbyExtractOperator();
    }

    /**
     * Derby requires that at least one argument be a known type
     * <p>
     * With binding enabled, Derby will throw an error:
     * <pre>ERROR 42X35: It is not allowed for both operands of '+' to be ? parameters.</pre>
     */
    protected ExpressionOperator addOperator() {
        ExpressionOperator operator = disableAtLeast1BindingExpression();
        ExpressionOperator.add().copyTo(operator);
        return operator;
    }

    /**
     * Derby requires that at least one argument be a known type
     * <p>
     * With binding enabled, Derby will throw an error:
     * <pre>ERROR 42X35: It is not allowed for both operands of '-' to be ? parameters.</pre>
     */
    protected ExpressionOperator subtractOperator() {
        ExpressionOperator operator = disableAtLeast1BindingExpression();
        ExpressionOperator.subtract().copyTo(operator);
        return operator;
    }

    /**
     * Set binding support to PARTIAL.
     * <p>
     * With binding enabled, Derby will throw an error:
     * <pre>ERROR 42X35: It is not allowed for both operands of '*' to be ? parameters.</pre>
     */
    protected ExpressionOperator multiplyOperator() {
        ExpressionOperator operator = disableAtLeast1BindingExpression();
        ExpressionOperator.multiply().copyTo(operator);
        return operator;
    }

    /**
     * Derby requires that at least one argument be a known type
     * <p>
     * With binding enabled, Derby will throw an error:
     * <pre>ERROR 42X35: It is not allowed for both operands of '/' to be ? parameters.</pre>
     */
    protected ExpressionOperator divideOperator() {
        ExpressionOperator operator = disableAtLeast1BindingExpression();
        ExpressionOperator.divide().copyTo(operator);
        return operator;
    }

    /**
     * Derby requires that at least one argument be a known type
     * <p>
     * With binding enabled, Derby will throw an error:
     * <pre>ERROR 42X35: It is not allowed for both operands of '||' to be ? parameters.</pre>
     */
    @Override
    protected ExpressionOperator concatOperator() {
        ExpressionOperator operatorS = super.concatOperator();
        ExpressionOperator operator = disableAtLeast1BindingExpression();
        operatorS.copyTo(operator);
        return operator;
    }

    /**
     * Enable binding since DB2 disables it
     * <p>
     * With binding enabled, Derby does not throw an exception
     */
    @Override
    protected ExpressionOperator trim2() {
        ExpressionOperator operatorS = super.trim2();
        ExpressionOperator operator = ExpressionOperator.trim2();
        operatorS.copyTo(operator);
        return operator;
    }

    /**
     * Derby requires that at least one argument be a known type
     * <p>
     * With binding enabled, Derby will throw an error:
     * <pre>ERROR 42X35: It is not allowed for both operands of 'mod' to be ? parameters.</pre>
     */
    protected ExpressionOperator modOperator() {
        ExpressionOperator operator = disableAtLeast1BindingExpression();
        ExpressionOperator.mod().copyTo(operator);
        return operator;
    }

    /**
     * Enable binding since DB2 disables it
     * <p>
     * With binding enabled, Derby does not throw an exception
     */
    @Override
    protected ExpressionOperator ltrim2Operator() {
        ExpressionOperator operatorS = super.ltrim2Operator();
        ExpressionOperator operator = ExpressionOperator.leftTrim2();
        operatorS.copyTo(operator);
        return operator;
    }

    /**
     * Enable binding since DB2 disables it
     * <p>
     * With binding enabled, Derby does not throw an exception
     */
    @Override
    protected ExpressionOperator rtrim2Operator() {
        ExpressionOperator operatorS = super.rtrim2Operator();
        ExpressionOperator operator = ExpressionOperator.rightTrim2();
        operatorS.copyTo(operator);
        return operator;
    }

    /**
     * Derby requires that at least one argument be a known type
     * <p>
     * With binding enabled, Derby will throw an error:
     * <pre>ERROR 42X35: It is not allowed for both operands of 'BETWEEN' to be ? parameters.</pre>
     */
    protected ExpressionOperator betweenOperator() {
        ExpressionOperator operator = disableAtLeast1BindingExpression();
        ExpressionOperator.between().copyTo(operator);
        return operator;
    }

    /**
     * Derby requires that at least one argument be a known type
     * <p>
     * With binding enabled, Derby will throw an error:
     * <pre>ERROR 42X35: It is not allowed for both operands of 'BETWEEN' to be ? parameters.</pre>
     */
    protected ExpressionOperator notBetweenOperator() {
        ExpressionOperator operator = disableAtLeast1BindingExpression();
        ExpressionOperator.notBetween().copyTo(operator);
        return operator;
    }

    /**
     * Derby requires that at least one argument be a known type
     * <p>
     * With binding enabled, Derby will throw an error:
     * <pre>ERROR 42X35: It is not allowed for both operands of 'IN' to be ? parameters.</pre>
     */
    protected ExpressionOperator inOperator() {
        ExpressionOperator operator = new ExpressionOperator() {
            @Override
            public void printDuo(Expression first, Expression second, ExpressionSQLPrinter printer) {
                if(!printer.getPlatform().shouldBindPartialParameters()) {
                    super.printDuo(first, second, printer);
                    return;
                }

                // If the first argument isn't a Constant/Parameter, this will suffice
                if(!first.isValueExpression() || (first.isConstantExpression() && !printer.getPlatform().shouldBindLiterals())) {
                    super.printDuo(first, second, printer);
                    return;
                }

                // Otherwise, we need to inspect the right, collection side of the IN expression
                boolean firstBound = true;
                if(second instanceof CollectionExpression) {
                    Object val = ((CollectionExpression) second).getValue();
                    if (val instanceof Collection values) {
                        firstBound = false;
                        for(Object value : values) {
                            // If the value isn't a Constant/Parameter, this will suffice and the first should bind
                            if(value instanceof Expression && !((Expression)value).isValueExpression()) {
                                firstBound = true;
                                break;
                            }

                            // If the value is a Constant and literal binding is disabled, this will suffice and the first should bind
                            if(value instanceof Expression && ((Expression)value).isConstantExpression() && !printer.getPlatform().shouldBindLiterals()) {
                                firstBound = true;
                                break;
                            }
                        }
                    }
                }

                if(first.isParameterExpression()) {
                    ((ParameterExpression) first).setCanBind(firstBound);
                } else if(first.isConstantExpression()) {
                    ((ConstantExpression) first).setCanBind(firstBound);
                }

                super.printDuo(first, second, printer);
            }

            @Override
            public void printJavaDuo(Expression first, Expression second, ExpressionJavaPrinter printer) {
                if(!printer.getPlatform().shouldBindPartialParameters()) {
                    super.printJavaDuo(first, second, printer);
                    return;
                }

                // If the first argument isn't a Constant/Parameter, this will suffice
                if(!first.isValueExpression() || (first.isConstantExpression() && !printer.getPlatform().shouldBindLiterals())) {
                    super.printJavaDuo(first, second, printer);
                    return;
                }

                // Otherwise, we need to inspect the right, collection side of the IN expression
                boolean firstBound = true;
                if(second instanceof CollectionExpression) {
                    Object val = ((CollectionExpression) second).getValue();
                    if (val instanceof Collection values) {
                        firstBound = false;
                        for(Object value : values) {
                            // If the value isn't a Constant/Parameter, this will suffice and the first should bind
                            if(value instanceof Expression && !((Expression)value).isValueExpression()) {
                                firstBound = true;
                                break;
                            }

                            // If the value is a Constant and literal binding is disabled, this will suffice and the first should bind
                            if(value instanceof Expression && ((Expression)value).isConstantExpression() && !printer.getPlatform().shouldBindLiterals()) {
                                firstBound = true;
                                break;
                            }
                        }
                    }
                }

                if(first.isParameterExpression()) {
                    ((ParameterExpression) first).setCanBind(firstBound);
                } else if(first.isConstantExpression()) {
                    ((ConstantExpression) first).setCanBind(firstBound);
                }

                super.printJavaDuo(first, second, printer);
            }
        };
        ExpressionOperator.in().copyTo(operator);
        return operator;
    }

    /**
     * Emulate ROUND as FLOOR((:x)*1e:n+0.5)/1e:n
     */
    @Override
    protected ExpressionOperator roundOperator() {
        ExpressionOperator operator = disableAllBindingExpression();
        ExpressionOperator.round().copyTo(operator);

        List<String> v = new ArrayList<>(4);
        v.add("FLOOR((");
        v.add(")*1e");
        v.add("+0.5)/1e");
        v.add("");
        operator.printsAs(v);
        int[] argumentIndices = new int[3];
        argumentIndices[0] = 0;
        argumentIndices[1] = 1;
        argumentIndices[2] = 1;
        operator.setArgumentIndices(argumentIndices);
        operator.setIsBindingSupported(false);
        return operator;
    }

    /**
     * INTERNAL:
     * Use the JDBC maxResults and firstResultIndex setting to compute a value to use when
     * limiting the results of a query in SQL.  These limits tend to be used in two ways.
     * <p>
     * 1. MaxRows is the index of the last row to be returned (like JDBC maxResults)
     * 2. MaxRows is the number of rows to be returned
     * <p>
     * Derby uses case #2 and therefore the maxResults has to be altered based on the firstResultIndex.
     */
    @Override
    public int computeMaxRowsForSQL(int firstResultIndex, int maxResults) {
        if (!isSequenceSupported) {
            return maxResults;
        }
        return maxResults - ((firstResultIndex >= 0) ? firstResultIndex : 0);
    }

    /**
     * INTERNAL:
     * Print the SQL representation of the statement on a stream, storing the fields
     * in the DatabaseCall.
     * <p>
     * Derby supports pagination through its "OFFSET n ROWS FETCH NEXT m ROWS" syntax.
     */
    @Override
    public void printSQLSelectStatement(DatabaseCall call, ExpressionSQLPrinter printer, SQLSelectStatement statement) {
        if (!statement.shouldDistinctBeUsed() || statement.getOrderByExpressions().stream().noneMatch(expression ->
                expression.isFunctionExpression() && (expression.getOperator().getSelector() == ExpressionOperator.NullsFirst
                        || expression.getOperator().getSelector() == ExpressionOperator.NullsLast))) {
            printSQLSelectStatementWithLimits(call, printer, statement);
            return;
        }
        List<?> originalFields = statement.getFields();
        int originalFieldCount = originalFields.size();
        List<Expression> originalOrderBy = statement.getOrderByExpressions();
        List<Expression> orderBy = new ArrayList<>(originalOrderBy);
        statement.setOrderByExpressions(orderBy);
        try {
            // Derby DISTINCT ordering ignores explicit null precedence. Rank the complete value.
            for (int index = 0; index < orderBy.size(); index++) {
                if (orderBy.get(index) instanceof FunctionExpression ordering) {
                    int selector = ordering.getOperator().getSelector();
                    if (selector == ExpressionOperator.NullsFirst || selector == ExpressionOperator.NullsLast) {
                        Expression sort = ordering.getBaseExpression();
                        Expression value = sort;
                        if (sort instanceof FunctionExpression direction) {
                            int sortSelector = direction.getOperator().getSelector();
                            if (sortSelector == ExpressionOperator.Ascending || sortSelector == ExpressionOperator.Descending) {
                                value = direction.getBaseExpression();
                            }
                        }
                        String nullRank = selector == ExpressionOperator.NullsFirst ? "0" : "1";
                        String valueRank = selector == ExpressionOperator.NullsFirst ? "1" : "0";
                        Expression rank = value.sql("(CASE WHEN ? IS NULL THEN " + nullRank
                                + " ELSE " + valueRank + " END)", List.of());
                        orderBy.set(index, rank);
                        orderBy.add(++index, sort);
                        statement.addField(rank);
                    }
                }
            }
            printSQLSelectStatementWithLimits(call, printer, statement);
            int additionalFieldCount = statement.getFields().size() - originalFieldCount;
            call.setFields(call.getFields().subList(0, call.getFields().size() - additionalFieldCount));
        } finally {
            try {
                while (originalFields.size() > originalFieldCount) {
                    originalFields.remove(originalFields.size() - 1);
                }
            } finally {
                statement.setOrderByExpressions(originalOrderBy);
            }
        }
    }

    private void printSQLSelectStatementWithLimits(DatabaseCall call, ExpressionSQLPrinter printer, SQLSelectStatement statement) {
        int max = 0;
        int firstRow = 0;

        if (statement.getQuery() != null) {
            max = statement.getQuery().getMaxRows();
            firstRow = statement.getQuery().getFirstResult();
        }

        if (!(shouldUseRownumFiltering()) || (!(max > 0) && !(firstRow > 0))) {
            call.setFields(statement.printSQL(printer));
            statement.appendForUpdateClause(printer);
            return;
        }

        statement.setUseUniqueFieldAliases(true);
        call.setFields(statement.printSQL(printer));

        // Derby Syntax:
        //   OFFSET { integer-literal | ? } {ROW | ROWS}
        //   FETCH { FIRST | NEXT } [integer-literal | ? ] {ROW | ROWS} ONLY
        printer.printString(" OFFSET ");

        if (isOffsetFetchParameterSupported) {
            // Parameter support added in 10.6.1
            if (max > 0) {
                printer.printParameter(DatabaseCall.FIRSTRESULT_FIELD);
                printer.printString(" ROWS FETCH NEXT ");
                printer.printParameter(DatabaseCall.MAXROW_FIELD);
                printer.printString(" ROWS ONLY ");
            } else {
                printer.printParameter(DatabaseCall.FIRSTRESULT_FIELD);
                printer.printString(" ROWS ");
            }
        } else {
            // Parameters not supported before 10.6.1
            String frStr = Integer.toString(firstRow);
            String maxStr = Integer.toString(max);

            if (max > 0) {
                printer.printString(frStr);
                printer.printString(" ROWS FETCH NEXT ");
                printer.printString(maxStr);
                printer.printString(" ROWS ONLY ");
            } else {
                printer.printString(frStr);
                printer.printString(" ROWS ");
            }
        }

        // Derby only accepts the locking clause after the pagination. As without row limits, it is printed even if
        // Derby rejects it (ERROR 42Y90, e.g. with ORDER BY or a join): an error is better than a silently lost lock.
        statement.appendForUpdateClause(printer);

        call.setIgnoreFirstRowSetting(true);
        call.setIgnoreMaxResultsSetting(true);
    }

    /**
     * INTERNAL:
     * Derby turns a NOT EXISTS sub-select into a join with the table being deleted from only if the sub-select
     * reads a single table. Otherwise it runs the sub-select for each row, and may scan a whole table each time.
     */
    @Override
    public boolean shouldCompareKeysOfAllTablesForDeleteAll() {
        return true;
    }

    /**
     * INTERNAL: Derby supports sequence objects as of 10.6.1.
     */
    @Override
    public boolean supportsSequenceObjects() {
        return this.isSequenceSupported;
    }

    /**
     * INTERNAL:
     */
    @Override
    public void initializeConnectionData(Connection connection) throws SQLException {
        if (isConnectionDataInitialized) {
            return;
        }

        String databaseVersion = connection.getMetaData().getDatabaseProductVersion();
        if (Helper.compareVersions(databaseVersion, "10.6.1") >= 0) {
            isSequenceSupported = true;
            isOffsetFetchParameterSupported = true;
        }

        isConnectionDataInitialized = true;
    }

    /**
     * INTERNAL
     * Set the parameter in the JDBC statement at the given index.
     * This support a wide range of different parameter types,
     * and is heavily optimized for common types.
     */
    @Override
    public void setParameterValueInDatabaseCall(Object parameter,
                                                PreparedStatement statement, int index, AbstractSession session)
            throws SQLException {
        if (parameter instanceof LocalTime) {
            statement.setTime(
                    index, java.sql.Time.valueOf((LocalTime) parameter));
            return;
        }
        super.setParameterValueInDatabaseCall(parameter, statement, index, session);
    }

    /**
     * INTERNAL
     * Set the parameter in the JDBC statement with the given name.
     * This support a wide range of different parameter types,
     * and is heavily optimized for common types.
     */
    @Override
    public void setParameterValueInDatabaseCall(Object parameter,
                                                CallableStatement statement, String name, AbstractSession session)
            throws SQLException {
        if (parameter instanceof LocalTime) {
            statement.setTime(
                    name, java.sql.Time.valueOf((LocalTime) parameter));
            return;
        }
        super.setParameterValueInDatabaseCall(parameter, statement, name, session);
    }

    /**
     * Returns the number of parameters that used binding.
     * Should only be called in case binding is not used.
     */
    @Override
    public int appendParameterInternal(Call call, Writer writer, Object parameter) {
        try {
            int nBoundParameters = 0;
            if (parameter instanceof LocalTime) {
                appendTime(java.sql.Time.valueOf((LocalTime) parameter), writer);
                return nBoundParameters;
            }
        } catch (IOException exception) {
            throw ValidationException.fileError(exception);
        }
        return super.appendParameterInternal(call, writer, parameter);
    }

    /*
                                 ____  ____  __
                                |    \|    \|  |
                                |  |  |  |  |  |__
                                |____/|____/|_____|
     */

    private static final FieldDefinition.DatabaseType DERBY_TYPE_FLOAT = new FieldDefinition.DatabaseType("FLOAT", false);
    private static final FieldDefinition.DatabaseType DERBY_TYPE_VARCHAR = TYPE_VARCHAR.ofSize(DEFAULT_VARCHAR_SIZE);;
    private static final FieldDefinition.DatabaseType DERBY_TYPE_BLOB = TYPE_BLOB.ofSize(MAX_BLOB);
    private static final FieldDefinition.DatabaseType DERBY_TYPE_CLOB = TYPE_CLOB.ofSize(MAX_CLOB);

    @Override
    protected Map<Class<?>, FieldDefinition.DatabaseType> buildDatabaseTypes() {
        Map<Class<?>, FieldDefinition.DatabaseType> fieldTypeMapping = super.buildDatabaseTypes();
        fieldTypeMapping.replace(Float.class, DERBY_TYPE_FLOAT);

        fieldTypeMapping.replace(String.class, DERBY_TYPE_VARCHAR);

        fieldTypeMapping.replace(Byte[].class, DERBY_TYPE_BLOB);
        fieldTypeMapping.replace(Character[].class, DERBY_TYPE_CLOB);
        fieldTypeMapping.replace(byte[].class, DERBY_TYPE_BLOB);
        fieldTypeMapping.replace(char[].class, DERBY_TYPE_CLOB);
        fieldTypeMapping.replace(java.sql.Blob.class, DERBY_TYPE_BLOB);
        fieldTypeMapping.replace(java.sql.Clob.class, DERBY_TYPE_CLOB);

        fieldTypeMapping.replace(java.time.LocalTime.class, TYPE_TIME);

        return fieldTypeMapping;
    }

    /**
     * INTERNAL: Derby supports sequence objects as of 10.6.1.
     */
    @Override
    public Writer buildSequenceObjectDeletionWriter(Writer writer, String fullSeqName) throws IOException {
        writer.write("DROP SEQUENCE ");
        writer.write(fullSeqName);
        writer.write(" RESTRICT");
        return writer;
    }

    @Override
    public String getProcedureEndString() {
        return getBatchEndString();
    }

    @Override
    public String getProcedureBeginString() {
        return getBatchBeginString();
    }

    @Override
    public String getInOutputProcedureToken() {
        return "INOUT";
    }

    @Override
    public boolean isAlterSequenceObjectSupported() {
        return false;
    }

    /**
     * INTERNAL:
     * Append the receiver's field 'identity' constraint clause to a writer.
     */
    @Override
    public void printFieldIdentityClause(Writer writer) throws ValidationException {
        try {
            writer.write(" GENERATED BY DEFAULT AS IDENTITY");
        } catch (IOException ioException) {
            throw ValidationException.fileError(ioException);
        }
    }

    @Override
    public boolean shouldPrintOutputTokenAtStart() {
        //TODO: Check with the reviewer where this is used
        return false;
    }

    @Override
    public boolean supportsFractionalTime() {
        return false;
    }

    @Override
    public boolean supportsSubSelectInOrderBy(boolean distinct) {
        return !distinct;
    }

    /**
     * INTERNAL:
     * Derby {@code CAST} cannot convert every type the Jakarta Persistence portable targets
     * require, so for these a Derby built-in function is printed instead:
     * <ul>
     * <li>a number to {@code STRING}: {@code CAST} accepts no floating point number to a
     * character type, and no number at all to {@code VARCHAR}, so the value is printed as
     * {@code RTRIM(CHAR(value))}. {@code CHAR} accepts every numeric type and {@code RTRIM}
     * returns a {@code VARCHAR} without the {@code CHAR} padding.</li>
     * <li>a character string to {@code DOUBLE} or {@code FLOAT}: {@code CAST} accepts no
     * character type to a floating point number, so the value is printed as
     * {@code DOUBLE(value)}, cast to {@code FLOAT} for {@code FLOAT}.</li>
     * </ul>
     * A {@code String} field or function cast to {@code STRING} is returned unchanged, so a
     * {@code CLOB} keeps its whole value, except a compared {@code CLOB}, see
     * {@link #isJPQLCastToStringUnchanged(Expression, String, Class, boolean)}. Any other value
     * is cast to the type {@link #getJPQLCastType(String)} returns, such as
     * {@code VARCHAR(32672)} for {@code STRING}.
     */
    @Override
    public Expression buildJPQLCast(Expression value, String type, Class<?> valueType, boolean lobComparison) {
        Class<?> objectType = valueType == null ? null : Helper.getObjectClass(valueType);
        String target = type == null ? "" : type.toUpperCase(Locale.ROOT);
        if (target.equals("STRING") && objectType != null && Number.class.isAssignableFrom(objectType)) {
            return value.getFunction("CHAR").rightTrim();
        }
        if (objectType == String.class || objectType == Character.class) {
            if (target.equals("DOUBLE")) {
                return value.getFunction("DOUBLE");
            }
            if (target.equals("FLOAT")) {
                return value.getFunction("DOUBLE").cast(getJPQLCastType(type));
            }
        }
        return super.buildJPQLCast(value, type, valueType, lobComparison);
    }

    /**
     * INTERNAL:
     * Derby cannot compare a {@code CLOB}, so a {@code CLOB} field cast to
     * {@code STRING} in a comparison is still cast to {@code VARCHAR(32672)}. {@code =},
     * {@code <>}, {@code IN} and {@code NOT IN} with values still compare the whole value, see
     * {@link #buildJPQLLobComparison(Expression, Expression, List, Expression, Expression, boolean)},
     * but {@code <}, {@code >}, {@code BETWEEN}, {@code ORDER BY}, {@code GROUP BY} and
     * {@code DISTINCT} only use the first 32,672 characters of a longer value. A {@code CLOB}
     * operand of {@code LIKE}, and one in a projection, is not cast, so it is matched or returned
     * whole.
     */
    @Override
    protected boolean isJPQLCastToStringUnchanged(Expression value, String type, Class<?> valueType, boolean lobComparison) {
        return !lobComparison && super.isJPQLCastToStringUnchanged(value, type, valueType, lobComparison);
    }

    /**
     * INTERNAL:
     * Derby cannot compare a {@code CLOB} with {@code =}, and a {@code CLOB} cast to
     * {@code VARCHAR(32672)} only keeps its first 32,672 characters, so the whole value is compared
     * with functions that accept a {@code CLOB}: the value equals the field when both have the same
     * length and the value starts at the first character of the field.
     * <ul>
     * <li>{@code =}: {@code LENGTH(field) = LENGTH(CAST(value AS CLOB)) AND LOCATE(CAST(value AS CLOB), field) = 1}</li>
     * <li>{@code <>}: {@code NOT} of that</li>
     * <li>{@code IN} and {@code NOT IN}: one {@code =} for each item, joined with {@code OR}, or one
     * {@code <>} for each item, joined with {@code AND}</li>
     * </ul>
     * The value is cast to {@code CLOB} because Derby does not accept a parameter in
     * {@code LENGTH}, and so that a value longer than 32,672 characters is not cut. A {@code null}
     * on either side makes {@code LENGTH} and {@code LOCATE} {@code null}, so the comparison is
     * {@code null} (unknown), as SQL compares a {@code null}. Unlike {@code =} of two
     * {@code VARCHAR} values in Derby, trailing spaces are not ignored.
     * <p>
     * The items of a collection-valued parameter are only known when the query runs, so they are
     * compared with the field cast to {@code VARCHAR(32672)}, and a longer field is treated as
     * unequal to all of them:
     * <ul>
     * <li>{@code IN}: {@code <positive> AND (LENGTH(field) <= 32672 OR <negative>)}</li>
     * <li>{@code NOT IN}: {@code <negative> OR (LENGTH(field) > 32672 AND <positive>)}</li>
     * </ul>
     * where {@code <positive>} is {@code CAST(field AS VARCHAR(32672)) IN} the items and
     * {@code <negative>} its opposite. This is not exact for an item longer than 32,672 characters,
     * or for {@code NOT IN} with a {@code null} item and an item equal to the first 32,672
     * characters of a longer field.
     */
    @Override
    public Expression buildJPQLLobComparison(Expression lobField, Expression castLobField, List<Expression> values,
                                             Expression positive, Expression negative, boolean not) {
        if (values.isEmpty()) {
            if (not) {
                return negative.or(lobField.length().greaterThan(32672).and(positive));
            }
            return positive.and(lobField.length().lessThanEqual(32672).or(negative));
        }
        Expression comparison = null;
        for (Expression value : values) {
            Expression clob = value.cast("CLOB");
            Expression equal = lobField.length().equal(clob.length()).and(lobField.locate(clob).equal(1));
            Expression item = not ? equal.not() : equal;
            comparison = comparison == null ? item : not ? comparison.and(item) : comparison.or(item);
        }
        return comparison;
    }

    /**
     * INTERNAL:
     * Derby evaluates a nested outer join by rebuilding the inner join for every outer row.
     */
    @Override
    public boolean shouldFlattenOuterJoinsToMultipleTables() {
        return true;
    }
}
