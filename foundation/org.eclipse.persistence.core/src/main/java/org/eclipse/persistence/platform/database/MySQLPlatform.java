/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation. All rights reserved.
 * Copyright (c) 1998, 2026 Oracle and/or its affiliates. All rights reserved.
 * Copyright (c) 1998, 2024 IBM Corporation. All rights reserved.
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
//     Zoltan NAGY & tware - added implementation of updateMaxRowsForQuery
//     09/14/2011-2.3.1 Guy Pelletier
//       - 357533: Allow DDL queries to execute even when Multitenant entities are part of the PU
//     02/04/2013-2.5 Guy Pelletier
//       - 389090: JPA 2.1 DDL Generation Support
//     04/30/2014-2.6 Lukas Jungmann
//       - 380101: Invalid MySQL SQL syntax in query with LIMIT and FOR UPDATE
//     07/23/2014-2.6 Lukas Jungmann
//       - 440278: Support fractional seconds in time values
//     02/19/2015 - Rick Curtis
//       - 458877 : Add national character support
//     12/05/2023: Tomas Kraus
//       - New Jakarta Persistence 3.2 Features
//     12/01/2026: Doug Clarke
//       - #3076: DROP SCHEMA IF EXISTS syntax; CREATE SCHEMA IF NOT EXISTS; pin serialVersionUID
//         (with Claude Code (Anthropic) AI assistance)
//     12/02/2026-6.0 Doug Clarke
//       - 2776: map the Jakarta Persistence portable CAST targets to database types,
//         developed with assistance from Claude Code (Anthropic), per the Eclipse Foundation generative AI policy.
//     12/03/2026-6.0 Doug Clarke
//       - 2776: CAST to STRING without a collation conflict, keep serialVersionUID,
//         developed with assistance from Claude Code (Anthropic), per the Eclipse Foundation generative AI policy.
//     12/06/2026-6.0 Doug Clarke
//       - 2776: CAST to STRING of a character value with CONCAT, which keeps it whole,
//         developed with assistance from Claude Code (Anthropic), per the Eclipse Foundation generative AI policy.
//     12/07/2026-6.0 Doug Clarke
//       - 3060: keep FOR UPDATE on locking sub-selects, still appended after LIMIT on the top-level query;
//         queries with set operations print as before,
//         developed with assistance from Claude Code (Anthropic), per the Eclipse Foundation generative AI policy.
package org.eclipse.persistence.platform.database;

import org.eclipse.persistence.exceptions.DatabaseException;
import org.eclipse.persistence.exceptions.ValidationException;
import org.eclipse.persistence.expressions.Expression;
import org.eclipse.persistence.expressions.ExpressionOperator;
import org.eclipse.persistence.internal.databaseaccess.Accessor;
import org.eclipse.persistence.internal.databaseaccess.DatabaseCall;
import org.eclipse.persistence.internal.databaseaccess.DatasourceCall;
import org.eclipse.persistence.internal.databaseaccess.DatasourcePlatform;
import org.eclipse.persistence.internal.expressions.CollectionExpression;
import org.eclipse.persistence.internal.expressions.ConstantExpression;
import org.eclipse.persistence.internal.expressions.DateConstantExpression;
import org.eclipse.persistence.internal.expressions.ExpressionJavaPrinter;
import org.eclipse.persistence.internal.expressions.ExpressionSQLPrinter;
import org.eclipse.persistence.internal.expressions.ExtractOperator;
import org.eclipse.persistence.internal.expressions.FunctionExpression;
import org.eclipse.persistence.internal.expressions.LiteralExpression;
import org.eclipse.persistence.internal.expressions.ParameterExpression;
import org.eclipse.persistence.internal.expressions.SQLSelectStatement;
import org.eclipse.persistence.internal.expressions.SubSelectExpression;
import org.eclipse.persistence.internal.helper.ClassConstants;
import org.eclipse.persistence.internal.helper.DatabaseField;
import org.eclipse.persistence.internal.helper.DatabaseTable;
import org.eclipse.persistence.internal.helper.Helper;
import org.eclipse.persistence.internal.sessions.AbstractRecord;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.queries.DataReadQuery;
import org.eclipse.persistence.queries.DatabaseQuery;
import org.eclipse.persistence.queries.StoredProcedureCall;
import org.eclipse.persistence.queries.ValueReadQuery;
import org.eclipse.persistence.tools.schemaframework.FieldDefinition;
import org.eclipse.persistence.tools.schemaframework.TableDefinition;

import java.io.IOException;
import java.io.Serial;
import java.io.StringWriter;
import java.io.Writer;
import java.lang.reflect.Type;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.OffsetTime;
import java.time.temporal.Temporal;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collection;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * <p><b>Purpose</b>: Provides MySQL specific behavior.
 * <p><b>Responsibilities</b>:<ul>
 * <li> Native SQL for Date, Time, {@literal &} Timestamp.
 * <li> Native sequencing.
 * <li> Mapping of class types to database types for the schema framework.
 * <li> Pessimistic locking.
 *  <li> Platform specific operators.
 * </ul>
 *
 * @since OracleAS TopLink 10<i>g</i> (10.1.3)
 */
public class MySQLPlatform extends DatabasePlatform {

    /**
     * The value computed for this class before it declared one (issue 2776), so that a
     * serialized login, such as the one {@code RemoteSessionController.getLogin()} returns,
     * stays compatible with versions that computed it.
     */
    @Serial
    private static final long serialVersionUID = -155739356739806936L;

    private static final String LIMIT = " LIMIT ";
    private static final String OFFSET = " OFFSET ";

    private boolean isConnectionDataInitialized;
    private boolean supportsForUpdateNoWait;

    public MySQLPlatform(){
        super();
        this.pingSQL = "SELECT 1";
        this.startDelimiter = "`";
        this.endDelimiter = "`";
        this.supportsReturnGeneratedKeys = true;
        this.supportsForUpdateNoWait = false;
    }

    @Override
    protected boolean isUniqueConstraintViolation(SQLException exception) {
        return exception.getErrorCode() == 1062 || super.isUniqueConstraintViolation(exception);
    }

    /**
     * Return true if the given exception reports a row lock that was not obtained, and the transaction can go on:
     * 1205 (ER_LOCK_WAIT_TIMEOUT) when {@code innodb_lock_wait_timeout} expires, or
     * 3572 (ER_LOCK_NOWAIT) when {@code FOR UPDATE NOWAIT} finds the row locked. MariaDB reports 1205 for both.
     * It isn't a lock timeout if going on could lose data:
     * <ul>
     * <li>With {@code innodb_rollback_on_timeout=ON}, 1205 rolls back the whole transaction, not only the statement.</li>
     * <li>If the failed statement isn't a query, it is a pending batch, which runs before the query. Its changes were
     * lost.</li>
     * <li>If the query of a relationship failed, the entity that was locked is only partly built.</li>
     * </ul>
     */
    @Override
    public boolean isLockTimeoutException(DatabaseException e) {
        if (!(e.getInternalException() instanceof SQLException exception)
                || exception.getErrorCode() != 1205 && exception.getErrorCode() != 3572) {
            return false;
        }
        boolean select = e.getCall() instanceof DatasourceCall call && !call.isNothingReturned();
        if (!select || e.getQuery() != null && e.getQuery().getSourceMapping() != null) {
            return false;
        }
        return exception.getErrorCode() == 3572 || !isRolledBackOnLockTimeout(e.getAccessor());
    }

    /**
     * Read {@code innodb_rollback_on_timeout} on the connection that failed. Other connections can use a server with
     * another value. If it can't be read, assume that the transaction was rolled back.
     */
    private static boolean isRolledBackOnLockTimeout(Accessor accessor) {
        Connection connection = accessor == null ? null : accessor.getConnection();
        if (connection == null) {
            return true;
        }
        try (Statement statement = connection.createStatement();
                ResultSet result = statement.executeQuery("SELECT @@innodb_rollback_on_timeout")) {
            return !result.next() || result.getInt(1) != 0;
        } catch (SQLException failure) {
            return true;
        }
    }

    @Override
    public void initializeConnectionData(Connection connection) throws SQLException {
        if (this.isConnectionDataInitialized) {
            return;
        }
        DatabaseMetaData dmd = connection.getMetaData();
        String databaseVersion = dmd.getDatabaseProductVersion();
        this.isFractionalTimeSupported = Helper.compareVersions(databaseVersion, "5.6.4") >= 0;
        // Driver 5.1 supports NVARCHAR
        this.driverSupportsNationalCharacterVarying = Helper.compareVersions(dmd.getDriverVersion(), "5.1.0") >= 0;
        // Database supports NOWAIT since 8.0.1
        this.supportsForUpdateNoWait = Helper.compareVersions(databaseVersion, "8.0.1") >= 0;
        this.isConnectionDataInitialized = true;
    }

    /**
     * Whether locking read concurrency with {@code NOWAIT} is supported.
     * Requires MySQL 8.0.1 or later.
     *
     * @return value of {@code true} when locking read concurrency with {@code NOWAIT}
     *         is supported or {@code false} otherwise
     */
    public boolean supportsForUpdateNoWait() {
        return supportsForUpdateNoWait;
    }

    /**
     * Appends an MySQL specific date if usesNativeSQL is true otherwise use the ODBC format.
     * Native FORMAT: 'YYYY-MM-DD'
     */
    @Override
    protected void appendDate(java.sql.Date date, Writer writer) throws IOException {
        if (usesNativeSQL()) {
            writer.write("'");
            writer.write(Helper.printDate(date));
            writer.write("'");
        } else {
            super.appendDate(date, writer);
        }
    }

    /**
     * Appends an MySQL specific time if usesNativeSQL is true otherwise use the ODBC format.
     * Native FORMAT: 'HH:MM:SS'.
     */
    @Override
    protected void appendTime(java.sql.Time time, Writer writer) throws IOException {
        if (usesNativeSQL()) {
            writer.write("'");
            writer.write(Helper.printTime(time));
            writer.write("'");
        } else {
            super.appendTime(time, writer);
        }
    }

    /**
     * Appends an MySQL specific Timestamp, if usesNativeSQL is true otherwise use the ODBC format.
     * Native Format: 'YYYY-MM-DD HH:MM:SS'
     */
    @Override
    protected void appendTimestamp(java.sql.Timestamp timestamp, Writer writer) throws IOException {
        if (usesNativeSQL()) {
            writer.write("'");
            writer.write(Helper.printTimestampWithoutNanos(timestamp));
            writer.write("'");
        } else {
            super.appendTimestamp(timestamp, writer);
        }
    }

    /**
     * Appends an MySQL specific Timestamp, if usesNativeSQL is true otherwise use the ODBC format.
     * Native Format: 'YYYY-MM-DD HH:MM:SS'
     */
    @Override
    protected void appendCalendar(Calendar calendar, Writer writer) throws IOException {
        if (usesNativeSQL()) {
            writer.write("'");
            writer.write(Helper.printCalendarWithoutNanos(calendar));
            writer.write("'");
        } else {
            super.appendCalendar(calendar, writer);
        }
    }

    @Override
    public int getJDBCType(Class<?> javaType) {
        if (javaType == ClassConstants.TIME_ODATETIME) {
            return Types.TIMESTAMP;
        } else if (javaType == ClassConstants.TIME_OTIME) {
            return Types.TIME;
        }
        return super.getJDBCType(javaType);
    }

    /**
     * INTERNAL:
     * Build the identity query for native sequencing.
     */
    @Override
    public ValueReadQuery buildSelectQueryForIdentity() {
        ValueReadQuery selectQuery = new ValueReadQuery();
        StringWriter writer = new StringWriter();
        writer.write("SELECT LAST_INSERT_ID()");
        selectQuery.setSQLString(writer.toString());
        return selectQuery;
    }

    /**
     * Return the stored procedure syntax for this platform.
     */
    @Override
    public String buildProcedureCallString(StoredProcedureCall call, AbstractSession session, AbstractRecord row) {
        return "{ " + super.buildProcedureCallString(call, session, row);
    }

    /**
     * INTERNAL:
     * Use the JDBC maxResults and firstResultIndex setting to compute a value to use when
     * limiting the results of a query in SQL.  These limits tend to be used in two ways.
     * <p>
     * 1. MaxRows is the index of the last row to be returned (like JDBC maxResults)
     * 2. MaxRows is the number of rows to be returned
     * <p>
     * MySQL uses case #2 and therefore the maxResults has to be altered based on the firstResultIndex
     *
     * @see MySQLPlatform
     */
    @Override
    public int computeMaxRowsForSQL(int firstResultIndex, int maxResults){
        return maxResults - Math.max(firstResultIndex, 0);
    }

    /**
     * INTERNAL:
     * Supports Batch Writing with Optimistic Locking.
     */
    @Override
    public boolean canBatchWriteWithOptimisticLocking(DatabaseCall call){
        return true;
    }

    /**
     * Used for stored function calls.
     */
    @Override
    public String getFunctionCallHeader() {
        return "? " + getAssignmentString() + getProcedureCallHeader();
        // different order -  CALL clause ^^^ comes AFTER assignment operator
    }

    /**
     * Used for sp calls.
     */
    @Override
    public String getProcedureCallTail() {
        return " }"; // case-sensitive
    }

    /**
     * INTERNAL:
     * Used for pessimistic locking.
     */
    @Override
    public String getSelectForUpdateString() {
        return " FOR UPDATE";
    }

    @Override
    public boolean isForUpdateCompatibleWithDistinct() {
        return false;
    }

    /**
     * INTERNAL:
     * This method returns the query to select the timestamp
     * from the server for MySQL.
     */
    @Override
    public ValueReadQuery getTimestampQuery() {
        if (timestampQuery == null) {
            timestampQuery = new ValueReadQuery();
            timestampQuery.setSQLString("SELECT NOW()");
            timestampQuery.setAllowNativeSQLQuery(true);
        }
        return timestampQuery;
    }

    /**
     * Answers whether platform is MySQL.
     */
    @Override
    public boolean isMySQL() {
        return true;
    }

    /**
     * Initialize any platform-specific operators.
     */
    @Override
    protected void initializePlatformOperators() {
        super.initializePlatformOperators();
        addOperator(currentTimeStamp());
        addOperator(today());
        addOperator(currentTime());
        addOperator(localTime());
        addOperator(localDateTime());
        addOperator(logOperator());
        // LENGTH counts bytes in MySQL; the expression contract counts characters.
        addOperator(ExpressionOperator.simpleFunction(ExpressionOperator.Length, "CHAR_LENGTH"));
        addOperator(ExpressionOperator.simpleTwoArgumentFunction(ExpressionOperator.Atan2, "ATAN2"));
        addOperator(ExpressionOperator.simpleTwoArgumentFunction(ExpressionOperator.Concat, "CONCAT"));
        addOperator(toNumberOperator());
        addOperator(toCharOperator());
        addOperator(toDateOperator());
        addOperator(dateToStringOperator());
        addOperator(ExpressionOperator.simpleTwoArgumentFunction(ExpressionOperator.Nvl, "IFNULL"));
        addOperator(ExpressionOperator.simpleTwoArgumentFunction(ExpressionOperator.Trunc, "TRUNCATE"));
        addOperator(leftTrim2());
        addOperator(rightTrim2());
        addOperator(mysqlExtractOperator());
        for (ExpressionOperator comparison : List.of(ExpressionOperator.equal(), ExpressionOperator.notEqual(),
                ExpressionOperator.lessThan(), ExpressionOperator.lessThanEqual(),
                ExpressionOperator.greaterThan(), ExpressionOperator.greaterThanEqual(),
                ExpressionOperator.between(), ExpressionOperator.in(), ExpressionOperator.notIn())) {
            addOperator(new TimeComparisonOperator(comparison));
        }
    }

    /**
     * INTERNAL:
     * MySQL specific {@code currentTimeStamp} operator.
     *
     * @return new {@link ExpressionOperator} instance with {@code currentTimeStamp}
     */
    public static ExpressionOperator currentTimeStamp() {
        return ExpressionOperator.simpleFunctionNoParentheses(
                ExpressionOperator.Today,  "CURRENT_TIMESTAMP(6)");
    }

    /**
     * INTERNAL:
     * MySQL specific {@code today} operator.
     *
     * @return new {@link ExpressionOperator} instance with {@code today}
     */
    public static ExpressionOperator today() {
        return currentTimeStamp();
    }

    /**
     * INTERNAL:
     * MySQL specific {@code currentTime} operator.
     *
     * @return new {@link ExpressionOperator} instance with {@code currentTime}
     */
    public static ExpressionOperator currentTime() {
        return ExpressionOperator.simpleFunctionNoParentheses(
                ExpressionOperator.CurrentTime, "CURRENT_TIME(6)");
    }

    /**
     * INTERNAL:
     * MySQL specific {@code localTime} operator.
     *
     * @return new {@link ExpressionOperator} instance with {@code localTime}
     */
    public static ExpressionOperator localTime() {
        return ExpressionOperator.simpleFunctionNoParentheses(
                ExpressionOperator.LocalTime, "CURRENT_TIME(6)");
    }

    /**
     * INTERNAL:
     * MySQL specific {@code localDateTime} operator.
     *
     * @return new {@link ExpressionOperator} instance with {@code localDateTime}
     */
    public static ExpressionOperator localDateTime() {
        return ExpressionOperator.simpleFunctionNoParentheses(
                ExpressionOperator.LocalDateTime,  "CURRENT_TIMESTAMP(6)");
    }

    /**
     * INTERNAL:
     * Create the 10 based log operator for this platform.
     */
    protected ExpressionOperator logOperator() {
        ExpressionOperator result = new ExpressionOperator();
        result.setSelector(ExpressionOperator.Log);
        List<String> v = new ArrayList<>(2);
        v.add("LOG(10, ");
        v.add(")");
        result.printsAs(v);
        result.bePrefix();
        result.setNodeClass(FunctionExpression.class);
        return result;

    }

    /**
     * INTERNAL:
     * Build MySQL equivalent to TO_NUMBER.
     */
    protected ExpressionOperator toNumberOperator() {
        ExpressionOperator exOperator = new ExpressionOperator();
        exOperator.setType(ExpressionOperator.FunctionOperator);
        exOperator.setSelector(ExpressionOperator.ToNumber);
        List<String> v = new ArrayList<>(2);
        v.add("CONVERT(");
        v.add(", SIGNED)");
        exOperator.printsAs(v);
        exOperator.bePrefix();
        exOperator.setNodeClass(ClassConstants.FunctionExpression_Class);
        return exOperator;
    }

    /**
     * INTERNAL:
     * Build MySQL equivalent to TO_DATE.
     */
    protected ExpressionOperator toDateOperator() {
        ExpressionOperator exOperator = new ExpressionOperator();
        exOperator.setType(ExpressionOperator.FunctionOperator);
        exOperator.setSelector(ExpressionOperator.ToDate);
        List<String> v = new ArrayList<>(2);
        v.add("CONVERT(");
        v.add(", DATETIME)");
        exOperator.printsAs(v);
        exOperator.bePrefix();
        exOperator.setNodeClass(ClassConstants.FunctionExpression_Class);
        return exOperator;
    }

    /**
     * INTERNAL:
     * Build MySQL equivalent to TO_CHAR.
     */
    protected ExpressionOperator toCharOperator() {
        ExpressionOperator exOperator = new ExpressionOperator();
        exOperator.setType(ExpressionOperator.FunctionOperator);
        exOperator.setSelector(ExpressionOperator.ToChar);
        List<String> v = new ArrayList<>(2);
        v.add("CONVERT(");
        v.add(", CHAR)");
        exOperator.printsAs(v);
        exOperator.bePrefix();
        exOperator.setNodeClass(ClassConstants.FunctionExpression_Class);
        return exOperator;
    }

    /**
     * INTERNAL:
     * Build MySQL equivalent to TO_CHAR.
     */
    protected ExpressionOperator dateToStringOperator() {
        ExpressionOperator exOperator = new ExpressionOperator();
        exOperator.setType(ExpressionOperator.FunctionOperator);
        exOperator.setSelector(ExpressionOperator.DateToString);
        List<String> v = new ArrayList<>(2);
        v.add("CONVERT(");
        v.add(", CHAR)");
        exOperator.printsAs(v);
        exOperator.bePrefix();
        exOperator.setNodeClass(ClassConstants.FunctionExpression_Class);
        return exOperator;
    }

    /**
     * INTERNAL:
     * Build MySQL equivalent to LTRIM(string_exp, character).
     * MySQL: TRIM(LEADING character FROM string_exp)
     */
    protected ExpressionOperator leftTrim2() {
        ExpressionOperator exOperator = new ExpressionOperator();
        exOperator.setType(ExpressionOperator.FunctionOperator);
        exOperator.setSelector(ExpressionOperator.LeftTrim2);
        List<String> v = new ArrayList<>(5);
        v.add("TRIM(LEADING ");
        v.add(" FROM ");
        v.add(")");
        exOperator.printsAs(v);
        exOperator.bePrefix();
        int[] indices = {1, 0};
        exOperator.setArgumentIndices(indices);
        exOperator.setNodeClass(ClassConstants.FunctionExpression_Class);
        return exOperator;
    }

    /**
     * INTERNAL:
     * Build MySQL equivalent to RTRIM(string_exp, character).
     * MySQL: TRIM(TRAILING character FROM string_exp)
     */
    protected ExpressionOperator rightTrim2() {
        ExpressionOperator exOperator = new ExpressionOperator();
        exOperator.setType(ExpressionOperator.FunctionOperator);
        exOperator.setSelector(ExpressionOperator.RightTrim2);
        List<String> v = new ArrayList<>(5);
        v.add("TRIM(TRAILING ");
        v.add(" FROM ");
        v.add(")");
        exOperator.printsAs(v);
        exOperator.bePrefix();
        int[] indices = {1, 0};
        exOperator.setArgumentIndices(indices);
        exOperator.setNodeClass(ClassConstants.FunctionExpression_Class);
        return exOperator;
    }

    /**
     * INTERNAL:
     * Create the current date operator for this platform.
     */
    protected ExpressionOperator currentDateOperator() {
        return ExpressionOperator.simpleFunctionNoParentheses(ExpressionOperator.CurrentDate, "CURRENT_DATE");
    }

    // MySQL EXTRACT SECOND operator need more complex statement to join values of SECOND and MICROSECOND
    private static final class MySQLExtractOperator extends ExtractOperator {

        // SECOND emulation: (EXTRACT(MICROSECOND FROM date)/1e6+EXTRACT(SECOND FROM date))
        private static final String[] SECOND_STRINGS = new String[] {"(EXTRACT(MICROSECOND FROM ", ")/1e6+EXTRACT(SECOND FROM ", "))"};
        // DATE emulation: DATE(:first)
        private static final String[] DATE_STRINGS = new String[] {"DATE(", ")"};
        // TIME emulation: TIME(:first)
        private static final String[] TIME_STRINGS = new String[] {"TIME(", ")"};


        private MySQLExtractOperator() {
            super();
        }

        @Override
        protected void printWeekSQL(final Expression first, Expression second, final ExpressionSQLPrinter printer) {
            printer.printString("WEEK(");
            first.printSQL(printer);
            printer.printString(", 3)");
        }

        @Override
        protected void printWeekJava(final Expression first, Expression second, final ExpressionJavaPrinter printer) {
            printer.printString("WEEK(");
            first.printJava(printer);
            printer.printString(", 3)");
        }

        @Override
        protected void printSecondSQL(final Expression first, Expression second, final ExpressionSQLPrinter printer) {
            printer.printString(SECOND_STRINGS[0]);
            first.printSQL(printer);
            printer.printString(SECOND_STRINGS[1]);
            first.printSQL(printer);
            printer.printString(SECOND_STRINGS[2]);
        }

        @Override
        protected void printSecondJava(final Expression first, Expression second, final ExpressionJavaPrinter printer) {
            printer.printString(SECOND_STRINGS[0]);
            first.printJava(printer);
            printer.printString(SECOND_STRINGS[1]);
            first.printJava(printer);
            printer.printString(SECOND_STRINGS[2]);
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

    /**
     * A value that is converted to TIME(6). In native SQL, {@link #appendTimestamp} prints a date-time without its
     * fraction, because it can be compared with a column of whole seconds. There is no such column here, so this
     * parameter has the fraction. A bound value is not changed.
     */
    private static final class TimeParameter extends ParameterExpression {

        private final ParameterExpression parameter;
        private final Object constant;

        private TimeParameter(ParameterExpression parameter) {
            super(parameter.getField());
            this.parameter = parameter;
            this.constant = null;
            setType(parameter.getType());
            setCanBind(parameter.canBind());
        }

        private TimeParameter(Object constant, Boolean canBind) {
            this.parameter = null;
            this.constant = constant;
            setCanBind(canBind);
        }

        @Override
        public void printSQL(ExpressionSQLPrinter printer) {
            if (this.parameter == null) {
                printer.printParameter(this);
            } else {
                super.printSQL(printer);
            }
        }

        @Override
        public Object getValue(AbstractRecord translationRow, DatabaseQuery query, AbstractSession session) {
            Object time = this.parameter == null ? this.constant : this.parameter.getValue(translationRow, query, session);
            boolean bound = query == null || query.shouldIgnoreBindAllParameters()
                    ? session.getPlatform().shouldBindAllParameters() : query.shouldBindAllParameters();
            return bound && !Boolean.FALSE.equals(canBind()) ? time : withFraction(time);
        }

        @Override
        public DatabaseField getNullValueField(AbstractRecord translationRow) {
            return this.parameter.getNullValueField(translationRow);
        }

        private static Object withFraction(Object value) {
            if (value instanceof Calendar calendar) {
                return withFraction(Helper.printCalendarWithoutNanos(calendar), calendar.get(Calendar.MILLISECOND) * 1000);
            }
            Timestamp timestamp;
            if (value instanceof Timestamp sqlTimestamp) {
                timestamp = sqlTimestamp;
            } else if (value instanceof LocalTime time) {
                timestamp = Timestamp.valueOf(time.atDate(LocalDate.EPOCH));
            } else if (value instanceof OffsetTime time) {
                timestamp = Timestamp.valueOf(time.toLocalTime().atDate(LocalDate.EPOCH));
            } else if (value instanceof LocalDateTime dateTime) {
                timestamp = Timestamp.valueOf(dateTime);
            } else if (value instanceof OffsetDateTime dateTime) {
                timestamp = Timestamp.from(dateTime.toInstant());
            } else if (value instanceof Instant instant) {
                timestamp = Timestamp.from(instant);
            } else if (value != null && value.getClass() == java.util.Date.class) {
                timestamp = Helper.timestampFromDate((java.util.Date) value);
            } else {
                return value;
            }
            return withFraction(Helper.printTimestampWithoutNanos(timestamp), timestamp.getNanos() / 1000);
        }

        private static String withFraction(String seconds, int micros) {
            return micros == 0 ? seconds : seconds + "." + Helper.buildZeroPrefixAndTruncTrailZeros(micros, 6);
        }
    }

    /**
     * Comparison that converts values compared with {@code EXTRACT(TIME FROM <date-time>)} to TIME.
     * <p>
     * A LocalTime is sent as a string, with a date and without trailing zeros in the fraction. MySQL converts
     * a string that is compared with a column, but compares it as text with the result of a function, so it would
     * never be equal to TIME(). In an IN list, MySQL also needs the same number of fraction digits on both sides.
     * <p>
     * A collection that is one parameter, {@code IN :times}, gets its values after the SQL is printed, so they
     * are not converted.
     */
    private static final class TimeComparisonOperator extends ExpressionOperator {

        private TimeComparisonOperator(ExpressionOperator comparison) {
            comparison.copyTo(this);
        }

        @Override
        public void printDuo(Expression first, Expression second, ExpressionSQLPrinter printer) {
            if (hasSubqueryValue(first, printer) || hasSubqueryValue(second, printer)) {
                super.printDuo(first, second, printer);
            } else if (getSelector() == ExpressionOperator.In || getSelector() == ExpressionOperator.NotIn) {
                if (second instanceof CollectionExpression list && list.getValue() instanceof Collection<?> values
                        && !values.isEmpty() && (isExtractTime(first) || values.stream().anyMatch(TimeComparisonOperator::isExtractTime))) {
                    printIn(first, values, printer);
                } else {
                    super.printDuo(first, second, printer);
                }
            } else if (isExtractTime(first) || isExtractTime(second)) {
                super.printCollection(List.of(asTime(first, printer), asTime(second, printer)), printer);
            } else {
                super.printDuo(first, second, printer);
            }
        }

        @Override
        public void printCollection(List<Expression> items, ExpressionSQLPrinter printer) {
            if (items.stream().anyMatch(TimeComparisonOperator::isExtractTime)
                    && items.stream().noneMatch(item -> hasSubqueryValue(item, printer))) {
                super.printCollection(items.stream().map(item -> asTime(item, printer)).toList(), printer);
            } else {
                super.printCollection(items, printer);
            }
        }

        private void printIn(Expression first, Collection<?> values, ExpressionSQLPrinter printer) {
            cast(first, printer).printSQL(printer);
            printer.printString(getDatabaseStrings()[0]);
            String separator = "(";
            for (Object value : values) {
                printer.printString(separator);
                cast(value instanceof Expression item ? item : new ConstantExpression(value, first), printer).printSQL(printer);
                separator = ", ";
            }
            printer.printString(")");
        }

        private static String timeType(ExpressionSQLPrinter printer) {
            return ((MySQLPlatform) printer.getPlatform()).supportsFractionalTime() ? " AS TIME(6))" : " AS TIME)";
        }

        // Criteria adds a type context to each operand
        private static Object operand(Object expression) {
            return expression instanceof FunctionExpression function
                    && function.getOperator() instanceof ExpressionTypeContextOperator ? function.getChildren().get(0) : expression;
        }

        private static boolean isExtractTime(Object expression) {
            return operand(expression) instanceof FunctionExpression function
                    && function.getOperator().getSelector() == ExpressionOperator.Extract
                    && function.getChildren().size() == 2
                    && function.getChildren().get(1) instanceof LiteralExpression part
                    && "TIME".equalsIgnoreCase(part.getValue());
        }

        // MariaDB finds wrong rows if only one end of BETWEEN is converted, so this includes COALESCE(?, ?)
        private static Expression asTime(Expression expression, ExpressionSQLPrinter printer) {
            return hasValue(expression) && !isExtractTime(expression) ? cast(expression, printer) : expression;
        }

        // TIME(?) without a precision loses the fraction of a parameter in a MariaDB server-side prepared statement
        private static Expression cast(Expression expression, ExpressionSQLPrinter printer) {
            Expression value = (Expression) operand(expression);
            // MySQL 8.0 returns NULL for CAST(NULLIF('10:00:00', '11:00:00') AS TIME)
            boolean nullIf = value instanceof FunctionExpression function && function.getOperator().getSelector() == ExpressionOperator.NullIf;
            ExpressionOperator cast = new ExpressionOperator();
            cast.setType(ExpressionOperator.FunctionOperator);
            cast.printsAs(nullIf ? List.of("CAST(COALESCE(", ")" + timeType(printer)) : List.of("CAST(", timeType(printer)));
            cast.bePrefix();
            cast.setNodeClass(FunctionExpression.class);
            return cast.expressionFor(withFraction(value, printer));
        }

        private static Expression withFraction(Expression value, ExpressionSQLPrinter printer) {
            return printsWholeSeconds(printer) ? withFraction(value) : value;
        }

        private static boolean printsWholeSeconds(ExpressionSQLPrinter printer) {
            MySQLPlatform platform = (MySQLPlatform) printer.getPlatform();
            return platform.usesNativeSQL() && platform.supportsFractionalTime();
        }

        private static Expression withFraction(Expression value) {
            if (value instanceof ParameterExpression parameter && parameter.getField() != null) {
                return new TimeParameter(parameter);
            }
            // The value of a JDBC literal, {t '10:00:00'}, is SQL and not data
            if (value instanceof ConstantExpression constant && !(value instanceof DateConstantExpression)
                    && constant.getValue() != null) {
                Object time = constant.getLocalBase() == null ? constant.getValue()
                        : constant.getLocalBase().getFieldValue(constant.getValue(), constant.getSession());
                return isDateTime(time) ? new TimeParameter(time, constant.canBind()) : value;
            }
            return value instanceof FunctionExpression function ? withFraction(function) : value;
        }

        /**
         * Copies the function with the values it can return, such as those of COALESCE or after THEN. The conditions
         * of CASE stay the same, because they can compare a value with a column of whole seconds.
         */
        private static Expression withFraction(FunctionExpression function) {
            if (function.getOperator().isComparisonOperator()) {
                return function;
            }
            List<Expression> arguments = function.getChildren();
            List<Expression> results = new ArrayList<>(arguments);
            Map<Expression, Expression> sameArguments = new IdentityHashMap<>();
            boolean changed = false;
            for (int i = 0; i < arguments.size(); i++) {
                Expression argument = arguments.get(i);
                sameArguments.put(argument, argument);
                if (isResult(function, i)) {
                    results.set(i, withFraction(argument));
                    changed |= results.get(i) != argument;
                }
            }
            if (!changed) {
                return function;
            }
            // Only the function itself is copied. An argument can be both a condition and a result, so set them by position.
            FunctionExpression copy = (FunctionExpression) function.copiedVersionFrom(sameArguments);
            for (int i = 0; i < results.size(); i++) {
                copy.getChildren().set(i, results.get(i));
            }
            return copy;
        }

        private static boolean isResult(FunctionExpression function, int index) {
            return switch (function.getOperator().getSelector()) {
                case ExpressionOperator.Case -> index == function.getChildren().size() - 1 || index > 0 && index % 2 == 0;
                case ExpressionOperator.CaseCondition -> index == function.getChildren().size() - 1 || index % 2 == 1;
                default -> true;
            };
        }

        private static boolean isDateTime(Object value) {
            return value instanceof java.util.Date || value instanceof Calendar || value instanceof Temporal;
        }

        private static boolean hasValue(Expression expression) {
            return expression != null && (expression.isParameterExpression() || expression.isConstantExpression()
                    || expression instanceof FunctionExpression function && !isQuantifier(function)
                            && function.getChildren().stream().anyMatch(TimeComparisonOperator::hasValue)
                    || subqueryHasValue(expression));
        }

        // ALL (SELECT ...) is only valid after the comparison operator, so it can't be converted
        private static boolean isQuantifier(FunctionExpression function) {
            return switch (function.getOperator().getSelector()) {
                case ExpressionOperator.All, ExpressionOperator.Any, ExpressionOperator.Some -> true;
                default -> false;
            };
        }

        private static boolean subqueryHasValue(Expression expression) {
            return expression instanceof SubSelectExpression subquery && subquery.getSubQuery() != null
                    && subquery.getSubQuery().getItems().stream().anyMatch(item -> hasValue(item.getAttributeExpression()));
        }

        // A subquery prints its own values, in whole seconds. If they were converted, they could be equal to another row.
        private static boolean hasSubqueryValue(Object expression, ExpressionSQLPrinter printer) {
            if (!printsWholeSeconds(printer)) {
                return false;
            }
            if (expression instanceof CollectionExpression list && list.getValue() instanceof Collection<?> values) {
                return values.stream().anyMatch(value -> hasSubqueryValue(value, printer));
            }
            return expression instanceof FunctionExpression function
                    ? function.getChildren().stream().anyMatch(child -> hasSubqueryValue(child, printer))
                    : expression instanceof Expression subquery && subqueryHasValue(subquery);
        }
    }

    // Create EXTRACT operator form MySQL platform
    private static ExpressionOperator mysqlExtractOperator() {
        return new MySQLExtractOperator();
    }

    /**
     * INTERNAL:
     * JDBC defines an outer join syntax which many drivers do not support. So we normally avoid it.
     */
    @Override
    public boolean shouldUseJDBCOuterJoinSyntax() {
        return false;
    }

    /**
     * INTERNAL:
     * Indicates whether the platform supports identity.
     * MySQL supports native sequencing through AUTO_INCREMENT field types.
     */
    @Override
    public boolean supportsIdentity() {
        return true;
    }

    /**
     * INTERNAL:
     * Indicates whether the platform supports the count distinct function with multiple fields.
     */
    @Override
    public boolean supportsCountDistinctWithMultipleFields() {
        return true;
    }

    /**
     * INTERNAL:
     * Return if this database requires the table name when dropping an index.
     */
    @Override
    public boolean requiresTableInIndexDropDDL() {
        return true;
    }

    /**
     * INTERNAL:
     * MySQL supports temp tables for update-all, delete-all queries.
     */
    @Override
    public boolean supportsGlobalTempTables() {
        return true;
    }

    /**
     * INTERNAL:
     * Indicates whether locking clause could be selectively applied only to some tables in a ReadQuery.
     * Example: the following locks the rows in SALARY table, doesn't lock the rows in EMPLOYEE table:
     *   on Oracle platform (method returns true):
     *     SELECT t0.EMP_ID..., t1.SALARY FROM EMPLOYEE t0, SALARY t1 WHERE ... FOR UPDATE t1.SALARY
     *   on SQLServer platform (method returns true):
     *     SELECT t0.EMP_ID..., t1.SALARY FROM EMPLOYEE t0, SALARY t1 WITH (UPDLOCK) WHERE ...
     */
    @Override
    public boolean supportsIndividualTableLocking() {
        return false;
    }

    @Override
    public boolean supportsStoredFunctions() {
        return true;
    }

    /**
     * Some db allow VARCHAR db field to be used in arithmetic operations automatically converting them to numeric:
     * UPDATE OL_PHONE SET PHONE_ORDER_VARCHAR = (PHONE_ORDER_VARCHAR + 1) WHERE ...
     * SELECT ... WHERE  ... t0.MANAGED_ORDER_VARCHAR BETWEEN 1 AND 4 ...
     */
    @Override
    public boolean supportsAutoConversionToNumericForArithmeticOperations() {
        return true;
    }

    /**
     * INTERNAL:
     * MySQL temp table syntax, used for update-all, delete-all queries.
     */
    @Override
    protected String getCreateTempTableSqlPrefix() {
        return "CREATE TEMPORARY TABLE IF NOT EXISTS ";
    }

    /**
     * INTERNAL:
     * MySQL supports temp tables for update-all, delete-all queries.
     */
    @Override
    public boolean shouldAlwaysUseTempStorageForModifyAll() {
        return true;
    }

    /**
     * INTERNAL:
     * MySQL stored procedure calls do not require the argument name be printed in the call string
     * e.g. call MyStoredProc(?) instead of call MyStoredProc(myvariable = ?)
     */
    @Override
    public boolean shouldPrintStoredProcedureArgumentNameInCall(){
        return false;
    }

    /**
     * INTERNAL:
     * Used for stored procedure calls.
     */
    @Override
    public String getProcedureCallHeader() {
        return "CALL ";
    }


    /**
     * INTERNAL:
     * Writes MySQL specific SQL for accessing temp tables for update-all queries.
     */
    @Override
    public void writeUpdateOriginalFromTempTableSql(Writer writer, DatabaseTable table,
                                                    Collection<DatabaseField> pkFields,
                                                    Collection<DatabaseField> assignedFields) throws IOException
    {
        writer.write("UPDATE ");
        String tableName = table.getQualifiedNameDelimited(this);
        writer.write(tableName);
        writer.write(", ");
        String tempTableName = getTempTableForTable(table).getQualifiedNameDelimited(this);
        writer.write(tempTableName);
        writeAutoAssignmentSetClause(writer, tableName, tempTableName, assignedFields, this);
        writeAutoJoinWhereClause(writer, tableName, tempTableName, pkFields, this);
    }

    /**
     * INTERNAL:
     * Writes MySQL specific SQL for accessing temp tables for delete-all queries.
     */
    @Override
    public void writeDeleteFromTargetTableUsingTempTableSql(Writer writer, DatabaseTable table, DatabaseTable targetTable,
                                                            Collection<DatabaseField> pkFields,
                                                            Collection<DatabaseField> targetPkFields, DatasourcePlatform platform) throws IOException
    {
        writer.write("DELETE FROM ");
        String targetTableName = targetTable.getQualifiedNameDelimited(this);
        writer.write(targetTableName);
        writer.write(" USING ");
        writer.write(targetTableName);
        writer.write(", ");
        String tempTableName = getTempTableForTable(table).getQualifiedNameDelimited(this);
        writer.write(tempTableName);
        writeJoinWhereClause(writer, targetTableName, tempTableName, targetPkFields, pkFields, this);
    }

    @Override
    public void writeDeleteFromTargetTableUsingTempTableSql(Writer writer, DatabaseTable table, Collection<DatabaseField> pkFields,
                                                            DatabaseTable sourceTable, Collection<DatabaseField> sourcePkFields,
                                                            Collection<DatabaseField> sourceFields,
                                                            DatabaseTable targetTable, Collection<DatabaseField> targetFields) throws IOException {
        String targetTableName = targetTable.getQualifiedNameDelimited(this);
        String sourceTableName = sourceTable.getQualifiedNameDelimited(this);
        String tempTableName = getTempTableForTable(table).getQualifiedNameDelimited(this);
        writer.write("DELETE FROM ");
        writer.write(targetTableName);
        writer.write(" USING ");
        writer.write(targetTableName);
        writer.write(", ");
        writer.write(sourceTableName);
        writer.write(", ");
        writer.write(tempTableName);
        writeJoinWhereClause(writer, sourceTableName, tempTableName, sourcePkFields, pkFields, this);
        writer.write(" AND ");
        writeFields(writer, targetTableName, sourceTableName, targetFields, sourceFields, " AND ", this);
    }

    @Override
    public void writeParameterMarker(Writer writer, ParameterExpression expression, AbstractRecord record, DatabaseCall call) throws IOException {
        // JSON values need cast in SQL statement.
        if (expression.getType() instanceof Type type) {
            switch (type.getTypeName()) {
                case "jakarta.json.JsonValue":
                case "jakarta.json.JsonArray":
                case "jakarta.json.JsonObject":
                    writer.write("CAST(? AS JSON)");
                    return;
            }
        }
        super.writeParameterMarker(writer, expression, record, call);
    }

    @Override
    public void printSQLSelectStatement(DatabaseCall call, ExpressionSQLPrinter printer, SQLSelectStatement statement) {
        List<?> originalFields = statement.getFields();
        int originalFieldCount = originalFields.size();
        List<Expression> additionalFields = new ArrayList<>();
        List<Expression> originalOrderBy = statement.getOrderByExpressions();
        List<Expression> orderBy = new ArrayList<>(originalOrderBy);
        statement.setOrderByExpressions(orderBy);
        try {
            // MySQL has no NULLS FIRST/LAST syntax. Rank nulls independently of
            // the requested value ordering, retaining its ASC/DESC expression.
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
                        if (statement.shouldDistinctBeUsed()) {
                            // Keep the same scalar rank in the projection and ordering.
                            additionalFields.add(rank);
                        }
                    }
                }
            }
            statement.getFields().addAll(additionalFields);
            printSQLSelectStatementWithLimits(call, printer, statement);
            int additionalFieldCount = statement.getFields().size() - originalFieldCount;
            if (additionalFieldCount > 0) {
                // Every appended rank/sort key is scalar; original entity selections may expand.
                call.setFields(call.getFields().subList(0, call.getFields().size() - additionalFieldCount));
            }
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
        // A query with a set operation (UNION, INTERSECT, EXCEPT) anywhere in it prints only the top-level locking
        // clause, after the set operation, as it did before sub-selects kept their locking clause (issue 3060).
        // Locking the members of a set operation individually is left to a separate change.
        printer.setShouldPrintNestedLockingClauses(!statement.hasUnionExpressions() && !statement.hasNestedSetOperation());
        int max = 0;
        if (statement.getQuery() != null) {
            max = statement.getQuery().getMaxRows();
        }

        // MySQL requires FOR UPDATE to be the last clause of a query, after LIMIT (bug 380101), so this
        // statement's locking clause is left out and appended at the end. Sub-selects are printed by the
        // statement itself and keep their own locking clause in place (issue 3060).
        if (max <= 0 || !(this.shouldUseRownumFiltering())) {
            call.setFields(statement.printSQL(printer, false));
            statement.appendForUpdateClause(printer);
            return;
        }
        statement.setUseUniqueFieldAliases(true);
        call.setFields(statement.printSQL(printer, false));
        printer.printString(LIMIT);
        printer.printParameter(DatabaseCall.MAXROW_FIELD);
        printer.printString(OFFSET);
        printer.printParameter(DatabaseCall.FIRSTRESULT_FIELD);
        statement.appendForUpdateClause(printer);
        call.setIgnoreFirstRowSetting(true);
        call.setIgnoreMaxResultsSetting(true);
    }

    /**
     * Used for stored procedure creation: MySQL platforms need brackets around arguments declaration even if no arguments exist.
     */
    @Override
    public boolean requiresProcedureBrackets() {
        return true;
    }

    /**
     * INTERNAL:
     * Prints return keyword for StoredFunctionDefinition:
     *    CREATE FUNCTION StoredFunction_In (P_IN BIGINT)
     *      RETURN  BIGINT
     * The method was introduced because MySQL requires "RETURNS" instead:
     *    CREATE FUNCTION StoredFunction_In (P_IN BIGINT)
     *      RETURNS  BIGINT
     */
    @Override
    public void printStoredFunctionReturnKeyWord(Writer writer) throws IOException {
        writer.write("\n\t RETURNS ");
    }

    /**
     * INTERNAL:
     * This method returns the query to select the UUID
     * from the server for MySQL.
     */
    @Override
    public ValueReadQuery getUUIDQuery() {
        if (uuidQuery == null) {
            uuidQuery = new ValueReadQuery();
            uuidQuery.setSQLString("SELECT UUID()");
            uuidQuery.setAllowNativeSQLQuery(true);
        }
        return uuidQuery;
    }

    /*
                                 ____  ____  __
                                |    \|    \|  |
                                |  |  |  |  |  |__
                                |____/|____/|_____|
     */

    private static final FieldDefinition.DatabaseType MYSQL_TYPE_BOOLEAN = new FieldDefinition.DatabaseType("TINYINT(1) default 0", false);
    private static final FieldDefinition.DatabaseType MYSQL_TYPE_BIGINT = new FieldDefinition.DatabaseType("BIGINT", false);
    private static final FieldDefinition.DatabaseType MYSQL_TYPE_INTEGER = new FieldDefinition.DatabaseType("INTEGER", false);
    private static final FieldDefinition.DatabaseType MYSQL_TYPE_FLOAT = new FieldDefinition.DatabaseType("FLOAT", false);
    private static final FieldDefinition.DatabaseType MYSQL_TYPE_DOUBLE = new FieldDefinition.DatabaseType("DOUBLE", false);
    private static final FieldDefinition.DatabaseType MYSQL_TYPE_SMALLINT = new FieldDefinition.DatabaseType("SMALLINT", false);
    private static final FieldDefinition.DatabaseType MYSQL_TYPE_TINYINT = new FieldDefinition.DatabaseType("TINYINT", false);
    private static final FieldDefinition.DatabaseType MYSQL_TYPE_DECIMAL = new FieldDefinition.DatabaseType("DECIMAL", 38);
    private static final FieldDefinition.DatabaseType MYSQL_TYPE_CHAR = TYPE_CHAR.ofSize(1);
    private static final FieldDefinition.DatabaseType MYSQL_TYPE_VARCHAR = TYPE_VARCHAR.ofSize(DEFAULT_VARCHAR_SIZE);
    private static final FieldDefinition.DatabaseType MYSQL_TYPE_NVARCHAR = new FieldDefinition.DatabaseType("NVARCHAR", DEFAULT_VARCHAR_SIZE);
    private static final FieldDefinition.DatabaseType MYSQL_TYPE_LONGBLOB = new FieldDefinition.DatabaseType("LONGBLOB", false);
    private static final FieldDefinition.DatabaseType MYSQL_TYPE_LONGTEXT = new FieldDefinition.DatabaseType("LONGTEXT", false);
    private static final FieldDefinition.DatabaseType MYSQL_TYPE_TIMESTAMP = TYPE_TIMESTAMP.ofNoSize();
    private static final FieldDefinition.DatabaseType MYSQL_TYPE_TIME = TYPE_TIME.ofNoSize(); //no timezone info
    private static final FieldDefinition.DatabaseType MYSQL_TYPE_TIME_6 = TYPE_TIME.ofSize(6); //no timezone info
    private static final FieldDefinition.DatabaseType MYSQL_TYPE_DATE = TYPE_DATE.ofNoSize();
    private static final FieldDefinition.DatabaseType MYSQL_TYPE_DATETIME_DEF = new FieldDefinition.DatabaseType("DATETIME");
    private static final FieldDefinition.DatabaseType MYSQL_TYPE_DATETIME = MYSQL_TYPE_DATETIME_DEF.ofNoSize(); //no timezone info
    private static final FieldDefinition.DatabaseType MYSQL_TYPE_DATETIME_6 = MYSQL_TYPE_DATETIME_DEF.ofSize(6); //no timezone info
    private static final FieldDefinition.DatabaseType MYSQL_TYPE_BINARY = new FieldDefinition.DatabaseType("BINARY", 16);

    /** Support fractional seconds in time values since MySQL v. 5.6.4. */
    private boolean isFractionalTimeSupported;

    @Override
    protected Map<Class<?>, FieldDefinition.DatabaseType> buildDatabaseTypes() {
        Map<Class<?>, FieldDefinition.DatabaseType> fieldTypeMapping = new HashMap<>();
        fieldTypeMapping.put(Boolean.class, MYSQL_TYPE_BOOLEAN);

        fieldTypeMapping.put(Integer.class, MYSQL_TYPE_INTEGER);
        fieldTypeMapping.put(Long.class, MYSQL_TYPE_BIGINT);
        fieldTypeMapping.put(Float.class, MYSQL_TYPE_FLOAT);
        fieldTypeMapping.put(Double.class, MYSQL_TYPE_DOUBLE);
        fieldTypeMapping.put(Short.class, MYSQL_TYPE_SMALLINT);
        fieldTypeMapping.put(Byte.class, MYSQL_TYPE_TINYINT);
        fieldTypeMapping.put(BigInteger.class, MYSQL_TYPE_BIGINT);
        fieldTypeMapping.put(BigDecimal.class, MYSQL_TYPE_DECIMAL);
        fieldTypeMapping.put(Number.class, MYSQL_TYPE_DECIMAL);

        if(getUseNationalCharacterVaryingTypeForString()){
            fieldTypeMapping.put(String.class, MYSQL_TYPE_NVARCHAR);
        } else {
            fieldTypeMapping.put(String.class, MYSQL_TYPE_VARCHAR);
        }
        fieldTypeMapping.put(Character.class, MYSQL_TYPE_CHAR);

        fieldTypeMapping.put(Byte[].class, MYSQL_TYPE_LONGBLOB);
        fieldTypeMapping.put(Character[].class, MYSQL_TYPE_LONGTEXT);
        fieldTypeMapping.put(byte[].class, MYSQL_TYPE_LONGBLOB);
        fieldTypeMapping.put(char[].class, MYSQL_TYPE_LONGTEXT);
        fieldTypeMapping.put(java.sql.Blob.class, MYSQL_TYPE_LONGBLOB);
        fieldTypeMapping.put(java.sql.Clob.class, MYSQL_TYPE_LONGTEXT);

        if (supportsFractionalTime()) {
            fieldTypeMapping.put(java.sql.Time.class, TYPE_TIME);
            fieldTypeMapping.put(java.sql.Timestamp.class, MYSQL_TYPE_DATETIME_DEF);
            fieldTypeMapping.put(java.time.LocalDateTime.class, MYSQL_TYPE_DATETIME_6);
            fieldTypeMapping.put(java.time.LocalTime.class, MYSQL_TYPE_TIME_6);
            fieldTypeMapping.put(java.time.OffsetDateTime.class, MYSQL_TYPE_DATETIME_6);
            fieldTypeMapping.put(java.time.OffsetTime.class, MYSQL_TYPE_TIME_6);
        } else {
            fieldTypeMapping.put(java.sql.Time.class, MYSQL_TYPE_TIME);
            fieldTypeMapping.put(java.sql.Timestamp.class, MYSQL_TYPE_DATETIME);
            fieldTypeMapping.put(java.time.LocalDateTime.class, MYSQL_TYPE_DATETIME);
            fieldTypeMapping.put(LocalTime.class, MYSQL_TYPE_TIME);
            fieldTypeMapping.put(java.time.OffsetDateTime.class, MYSQL_TYPE_DATETIME);
            fieldTypeMapping.put(java.time.OffsetTime.class, MYSQL_TYPE_TIME);
        }
        fieldTypeMapping.put(java.sql.Date.class, MYSQL_TYPE_DATE);
        fieldTypeMapping.put(java.time.LocalDate.class, TYPE_DATE);

        fieldTypeMapping.put(java.time.Instant.class, MYSQL_TYPE_TIMESTAMP);
        fieldTypeMapping.put(java.util.UUID.class, MYSQL_TYPE_BINARY);
        // Mapping for JSON type.
        getJsonPlatform().updateFieldTypes(fieldTypeMapping);
        return fieldTypeMapping;
    }

    @Override
    public boolean checkTableExists(final AbstractSession session,
                                    final TableDefinition table, final boolean suppressLogging) {
        try {
            session.setLoggingOff(suppressLogging);
            final List<?> result = (List<?>)session.executeQuery(getTableExistsQuery(table));
            return !result.isEmpty();
        } catch (Exception notFound) {
            return false;
        }
    }

    @Override
    public String getConstraintDeletionString() {
        return " DROP FOREIGN KEY ";
    }

    /**
     * Does not fail when the schema already exists (MariaDB inherits this).
     */
    @Override
    public String getCreateDatabaseSchemaString(String schema) {
        return "CREATE SCHEMA IF NOT EXISTS " + schema;
    }

    @Override
    public String getDropDatabaseSchemaString(String schema) {
        return "DROP SCHEMA IF EXISTS " + schema;
    }

    @Override
    public String getInOutputProcedureToken() {
        return "INOUT";
    }

    @Override
    public String getProcedureAsString() {
        return "";
    }

    @Override
    public String getProcedureBeginString() {
        return "BEGIN ";
    }

    @Override
    public String getProcedureEndString() {
        return "END";
    }

    // Value of shouldCheckResultTableExistsQuery must be true.
    @Override
    protected DataReadQuery getTableExistsQuery(final TableDefinition table) {
        final DataReadQuery query = new DataReadQuery("SHOW TABLES LIKE '" + table.getFullName() + "'");
        query.setMaxRows(1);
        return query;
    }

    @Override
    public String getUniqueConstraintDeletionString() {
        return " DROP KEY ";
    }

    @Override
    public void printFieldIdentityClause(Writer writer) throws ValidationException {
        try {
            writer.write(" AUTO_INCREMENT");
        } catch (IOException ioException) {
            throw ValidationException.fileError(ioException);
        }
    }

    @Override
    public boolean shouldPrintOutputTokenAtStart() {
        return true;
    }

    @Override
    public void printExpressionTypeContext(Expression value, Class<?> type,
            ExpressionTypeContext context, ExpressionSQLPrinter printer) {
        if (context == ExpressionTypeContext.TEMPORAL_RESULT) {
            if (value instanceof FunctionExpression function && function.getOperator().getSelector() == ExpressionOperator.NullIf) {
                // MySQL's native NULLIF can lose fractions when consumed as a temporal value.
                List<Expression> arguments = function.getChildren();
                printer.printString("CASE WHEN ");
                arguments.get(0).printSQL(printer);
                printer.printString(" = ");
                arguments.get(1).printSQL(printer);
                printer.printString(" THEN NULL ELSE ");
                arguments.get(0).printSQL(printer);
                printer.printString(" END");
            } else {
                printTemporalTypeContext(value, type, printer);
            }
        } else {
            super.printExpressionTypeContext(value, type, context, printer);
        }
    }

    @Override
    public boolean supportsFractionalTime() {
        return isFractionalTimeSupported;
    }


    @Override
    public boolean supportsSubSelectInOrderBy(boolean distinct) {
        return !distinct;
    }

    /**
     * INTERNAL:
     * MySQL {@code CAST} only accepts {@code CHAR} for character results and {@code SIGNED}
     * for integer results, so {@code STRING} is printed as {@code CHAR} and {@code INTEGER} and
     * {@code LONG} as {@code SIGNED} (a 64 bit integer).
     */
    @Override
    public String getJPQLCastType(String type) {
        if (type == null) {
            return null;
        }
        return switch (type.toUpperCase(Locale.ROOT)) {
            case "STRING" -> "CHAR";
            case "INTEGER" -> "SIGNED";
            case "LONG" -> "SIGNED";
            default -> super.getJPQLCastType(type);
        };
    }

    /**
     * INTERNAL:
     * A {@code CAST(value AS CHAR)} result has the connection collation and the same
     * coercibility as a column, so comparing it with a column of another collation fails with
     * error 1267 (illegal mix of collations). A value cast to {@code STRING} is therefore
     * printed as {@code CONCAT(value)}, which gives the same text:
     * <ul>
     * <li>a number or temporal value becomes a string as coercible as a literal, so a
     * comparison uses the collation of the other operand, as it does for {@code '6'};</li>
     * <li>a character string keeps its own collation and coercibility, so a comparison is the
     * same as one without the {@code CAST}, and its whole value, including a {@code TEXT}
     * value.</li>
     * </ul>
     * Binary values are still cast to {@code CHAR}, as {@code CONCAT} would return a binary string.
     */
    @Override
    public Expression buildJPQLCast(Expression value, String type, Class<?> valueType, boolean lobComparison) {
        if ("STRING".equalsIgnoreCase(type) && valueType != byte[].class && valueType != Byte[].class
                && (valueType == null || !java.sql.Blob.class.isAssignableFrom(valueType))) {
            return value.getFunction("CONCAT");
        }
        return super.buildJPQLCast(value, type, valueType, lobComparison);
    }

    /**
     * INTERNAL:
     * {@code CONCAT(value)} returns the whole value of any character string, so a
     * {@code String} value cast to {@code STRING} is printed as {@code CONCAT(value)} too.
     */
    @Override
    public boolean isJPQLCastToStringUnbounded() {
        return true;
    }
}
