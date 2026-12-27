/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation.
 * Copyright (c) 1998, 2026 Oracle and/or its affiliates. All rights reserved.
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
//     Mike Keith
//
// Patterned after:
//   org.eclipse.persistence.platform.database.DB2MainframePlatform
//
//     09/14/2011-2.3.1 Guy Pelletier
//       - 357533: Allow DDL queries to execute even when Multitenant entities are part of the PU
//     12/03/2026: Doug Clarke
//       - #3076: CREATE SCHEMA IF NOT EXISTS; DROP SCHEMA ... RESTRICT
//         (with Claude Code (Anthropic) AI assistance)
//     12/03/2026-5.0 Doug Clarke
//       - 2776: map the Jakarta Persistence portable CAST targets to database types without truncating STRING,
//         developed with assistance from Claude Code (Anthropic), per the Eclipse Foundation generative AI policy.
//     12/06/2026-5.0 Doug Clarke
//       - 2776: CAST a character value to STRING too, as STRING holds any value,
//         developed with assistance from Claude Code (Anthropic), per the Eclipse Foundation generative AI policy.
//     12/12/2026-5.0 Doug Clarke
//       - 3127: honor eclipselink.jdbc.force-bind-parameters,
//       - 3159: identity columns on H2 2.x,
//         developed with assistance from Claude Code (Anthropic), per the Eclipse Foundation generative AI policy.
package org.eclipse.persistence.platform.database;

import org.eclipse.persistence.exceptions.DatabaseException;
import org.eclipse.persistence.exceptions.ValidationException;
import org.eclipse.persistence.expressions.ExpressionOperator;
import org.eclipse.persistence.internal.databaseaccess.DatabaseCall;
import org.eclipse.persistence.internal.expressions.ExpressionSQLPrinter;
import org.eclipse.persistence.internal.expressions.SQLSelectStatement;
import org.eclipse.persistence.expressions.Expression;
import org.eclipse.persistence.internal.expressions.ExpressionJavaPrinter;
import org.eclipse.persistence.internal.expressions.ExtractOperator;
import org.eclipse.persistence.internal.helper.ClassConstants;
import org.eclipse.persistence.internal.helper.DatabaseField;
import org.eclipse.persistence.internal.helper.DatabaseTable;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.queries.Call;
import org.eclipse.persistence.queries.ValueReadQuery;
import org.eclipse.persistence.tools.schemaframework.FieldDefinition;
import org.eclipse.persistence.tools.schemaframework.ForeignKeyReferences;
import org.eclipse.persistence.tools.schemaframework.TableDefinition;

import java.io.IOException;
import java.io.Serial;
import java.io.Writer;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public class H2Platform extends DatabasePlatform {
    @Serial
    private static final long serialVersionUID = -2935483687958482934L;

    public H2Platform() {
        super();
        setPingSQL("SELECT 1");
        // H2 2.x has no IDENTITY() function, so read the generated key from the insert
        setSupportsReturnGeneratedKeys(true);
    }

    /**
     * Print the pagination SQL using H2 syntax " LIMIT {@literal <max> OFFSET <first>}".
     */
    @Override
    public void printSQLSelectStatement(DatabaseCall call, ExpressionSQLPrinter printer, SQLSelectStatement statement) {
        int max = 0;
        if (statement.getQuery() != null) {
            max = statement.getQuery().getMaxRows();
        }
        if (max <= 0  || !(this.shouldUseRownumFiltering())) {
            super.printSQLSelectStatement(call, printer, statement);
            return;
        }
        statement.setUseUniqueFieldAliases(true);
        call.setFields(statement.printSQL(printer));
        printer.printString(" LIMIT ");
        printer.printParameter(DatabaseCall.MAXROW_FIELD);
        printer.printString(" OFFSET ");
        printer.printParameter(DatabaseCall.FIRSTRESULT_FIELD);
        call.setIgnoreFirstRowSetting(true);
        call.setIgnoreMaxResultsSetting(true);
    }

    /**
     * INTERNAL:
     * Use the JDBC maxResults and firstResultIndex setting to compute a value to use when
     * limiting the results of a query in SQL.  These limits tend to be used in two ways.
     * <p>
     * 1. MaxRows is the index of the last row to be returned (like JDBC maxResults)
     * 2. MaxRows is the number of rows to be returned
     * <p>
     * H2 uses case #2 and therefore the maxResults has to be altered based on the firstResultIndex.
     */
    @Override
    public int computeMaxRowsForSQL(int firstResultIndex, int maxResults){
        return maxResults - ((firstResultIndex >= 0) ? firstResultIndex : 0);
    }

    @Override
    protected Map<Class<?>, FieldDefinition.DatabaseType> buildDatabaseTypes() {
        Map<Class<?>, FieldDefinition.DatabaseType> fieldTypeMapping = super.buildDatabaseTypes();
        fieldTypeMapping.put(Boolean.class, new FieldDefinition.DatabaseType("BOOLEAN", false));

        fieldTypeMapping.put(Integer.class, new FieldDefinition.DatabaseType("INTEGER", false));
        fieldTypeMapping.put(Long.class, new FieldDefinition.DatabaseType("BIGINT", false));
        fieldTypeMapping.put(Float.class, new FieldDefinition.DatabaseType("DOUBLE", false));
        fieldTypeMapping.put(Double.class, new FieldDefinition.DatabaseType("DOUBLE", false));
        fieldTypeMapping.put(Short.class, new FieldDefinition.DatabaseType("SMALLINT", false));
        fieldTypeMapping.put(Byte.class, new FieldDefinition.DatabaseType("SMALLINT", false));
        fieldTypeMapping.put(BigInteger.class, TYPE_NUMERIC.ofSize(38));
        fieldTypeMapping.put(BigDecimal.class, new FieldDefinition.DatabaseType("NUMERIC", 38, 0, 38, -19, 19));
        fieldTypeMapping.put(Number.class, new FieldDefinition.DatabaseType("NUMERIC", 38, 0, 38, -19, 19));
        fieldTypeMapping.put(Byte[].class, new FieldDefinition.DatabaseType("LONGVARBINARY", false));
        fieldTypeMapping.put(Character[].class, new FieldDefinition.DatabaseType("LONGVARCHAR", false));
        fieldTypeMapping.put(byte[].class, new FieldDefinition.DatabaseType("LONGVARBINARY", false));
        fieldTypeMapping.put(char[].class, new FieldDefinition.DatabaseType("LONGVARCHAR", false));
        fieldTypeMapping.put(java.sql.Blob.class, new FieldDefinition.DatabaseType("BLOB", false));
        fieldTypeMapping.put(java.sql.Clob.class, new FieldDefinition.DatabaseType("CLOB", false));

        fieldTypeMapping.put(java.sql.Date.class, new FieldDefinition.DatabaseType("DATE", false));
        fieldTypeMapping.put(java.sql.Timestamp.class, new FieldDefinition.DatabaseType("TIMESTAMP", false));
        fieldTypeMapping.put(java.sql.Time.class, new FieldDefinition.DatabaseType("TIME", false));
        fieldTypeMapping.put(java.util.Calendar.class, new FieldDefinition.DatabaseType("TIMESTAMP", false));
        fieldTypeMapping.put(java.util.Date.class, new FieldDefinition.DatabaseType("TIMESTAMP", false));
        fieldTypeMapping.put(java.util.UUID.class, new FieldDefinition.DatabaseType("BINARY", 16));

        return fieldTypeMapping;
    }

    @Override
    public boolean isAlterSequenceObjectSupported() {
        return true;
    }

    /**
     * INTERNAL
     * H2 has some issues with using parameters on certain functions and relations.
     * This allows statements to disable binding only in these cases.
     * Binding stays enabled if the user forces it with {@code eclipselink.jdbc.force-bind-parameters}.
     */
    @Override
    public boolean isDynamicSQLRequiredForFunctions() {
        return !shouldForceBindAllParameters();
    }

    @Override
    public boolean allowBindingForSelectClause() {
        return false;
    }

    @Override
    public ValueReadQuery buildSelectQueryForSequenceObject(String seqName, Integer size) {
        return new ValueReadQuery(new StringBuilder(20 + seqName.length()).append("CALL NEXT VALUE FOR ").append(seqName).toString());
    }

    @Override
    public boolean supportsIdentity() {
        return true;
    }

    @Override
    public boolean supportsSequenceObjects() {
        return true;
    }

    @Override
    public ValueReadQuery buildSelectQueryForIdentity() {
        return new ValueReadQuery("CALL IDENTITY()");
    }

    @Override
    public void printFieldIdentityClause(Writer writer) throws ValidationException {
        try {
            writer.append(" GENERATED BY DEFAULT AS IDENTITY");
        } catch (IOException e) {
            throw ValidationException.logIOError(e);
        }
    }

    @Override
    public boolean supportsForeignKeyConstraints() {
        return true;
    }

    @Override
    public boolean supportsGlobalTempTables() {
        return true;
    }

    @Override
    protected String getCreateTempTableSqlPrefix() {
        return "CREATE TEMPORARY TABLE IF NOT EXISTS ";
    }

    /**
     * H2 does not allow using () in the update if only one field.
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
        if (assignedFields.size() > 1) {
            writer.write("(");
        }
        writeFieldsList(writer, assignedFields, this);
        if (assignedFields.size() > 1) {
            writer.write(")");
        }
        writer.write(" = (SELECT ");
        writeFieldsList(writer, assignedFields, this);
        writer.write(" FROM ");
        String tempTableName = getTempTableForTable(table).getQualifiedNameDelimited(this);
        writer.write(tempTableName);
        writeAutoJoinWhereClause(writer, null, tableName, pkFields, this);
        writer.write(") WHERE EXISTS(SELECT ");
        writer.write(pkFields.iterator().next().getNameDelimited(this));
        writer.write(" FROM ");
        writer.write(tempTableName);
        writeAutoJoinWhereClause(writer, null, tableName, pkFields, this);
        writer.write(")");
    }

    @Override
    public boolean supportsStoredFunctions() {
        return true;
    }

    @Override
    public ValueReadQuery getTimestampQuery() {
        if (timestampQuery == null) {
            timestampQuery = new ValueReadQuery();
            timestampQuery.setSQLString("SELECT CURRENT_TIMESTAMP()");
            timestampQuery.setAllowNativeSQLQuery(true);
        }
        return timestampQuery;
    }

    @Override
    protected void initializePlatformOperators() {
        super.initializePlatformOperators();
        addOperator(ExpressionOperator.simpleMath(ExpressionOperator.Concat, "||"));
        addOperator(ExpressionOperator.simpleFunction(ExpressionOperator.Ceil, "CEILING"));
        addOperator(ExpressionOperator.simpleTwoArgumentFunction(ExpressionOperator.Nvl, "IFNULL"));
        addOperator(toNumberOperator());
        addOperator(monthsBetweenOperator());
        addOperator(h2ExtractOperator());
    }

    /**
     * INTERNAL:
     * Use CONVERT function for toNumber.
     */
    public static ExpressionOperator toNumberOperator() {
        ExpressionOperator exOperator = new ExpressionOperator();
        exOperator.setType(ExpressionOperator.FunctionOperator);
        exOperator.setSelector(ExpressionOperator.ToNumber);
        List<String> v = new ArrayList<>(2);
        v.add("CONVERT(");
        v.add(",DECIMAL)");
        exOperator.printsAs(v);
        exOperator.bePrefix();
        exOperator.setNodeClass(ClassConstants.FunctionExpression_Class);
        return exOperator;
    }

    /**
     * INTERNAL:
     * Use MONTH function for MONTH_BETWEEN.
     */
    public static ExpressionOperator monthsBetweenOperator() {
        ExpressionOperator exOperator = new ExpressionOperator();
        exOperator.setType(ExpressionOperator.FunctionOperator);
        exOperator.setSelector(ExpressionOperator.MonthsBetween);
        List<String> v = new ArrayList<>(2);
        v.add("(MONTH(");
        v.add(") - MONTH(");
        v.add("))");
        exOperator.printsAs(v);
        exOperator.bePrefix();
        exOperator.setNodeClass(ClassConstants.FunctionExpression_Class);
        return exOperator;
    }
     /**
     * Help to generate SQL like WHERE (REDUCED = TRUE) instead of 
     * WHERE (REDUCED = 1), which is compatible with H2's strict type system
     * @param bool
     * @param writer
     * @throws IOException
     */
    @Override
    protected void appendBoolean(Boolean bool, Writer writer) throws IOException {
        if (bool) {
            writer.write("TRUE");
        } else {
            writer.write("FALSE");
        }
    }

    @Override
    public boolean isH2() {
        return true;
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
     * INTERNAL
     * Set the parameter in the JDBC statement at the given index.
     * H2 requires {@link java.time.LocalTime} to be bound via {@code setTime()} rather than
     * {@code setTimestamp()} (the base-class default). Binding as a TIMESTAMP causes H2 to
     * compare a TIME column result against a TIMESTAMP value, which never matches.
     */
    @Override
    public void setParameterValueInDatabaseCall(Object parameter,
                                                PreparedStatement statement, int index, AbstractSession session)
            throws SQLException {
        if (parameter instanceof LocalTime) {
            statement.setTime(index, java.sql.Time.valueOf((LocalTime) parameter));
            return;
        }
        super.setParameterValueInDatabaseCall(parameter, statement, index, session);
    }

    /**
     * INTERNAL
     * Set the parameter in the JDBC callable statement with the given name.
     * Same LocalTime fix as the indexed variant above.
     */
    @Override
    public void setParameterValueInDatabaseCall(Object parameter,
                                                CallableStatement statement, String name, AbstractSession session)
            throws SQLException {
        if (parameter instanceof LocalTime) {
            statement.setTime(name, java.sql.Time.valueOf((LocalTime) parameter));
            return;
        }
        super.setParameterValueInDatabaseCall(parameter, statement, name, session);
    }

    /**
     * INTERNAL
     * Print a {@link java.time.LocalTime} as the TIME that {@link #setParameterValueInDatabaseCall} would bind if
     * the statement does not use binding only because all arguments of a COALESCE or CASE are values. A TIMESTAMP
     * (the base-class default) never matches a TIME. Otherwise the base-class default is kept, as a LocalTime may be
     * stored in a TIMESTAMP column.
     */
    @Override
    public int appendParameterInternal(Call call, Writer writer, Object parameter) {
        if (parameter instanceof LocalTime time && isBindingDisabledForFunctionOfValues(call)) {
            try {
                appendTime(java.sql.Time.valueOf(time), writer);
            } catch (IOException e) {
                throw ValidationException.fileError(e);
            }
            return 0;
        }
        return super.appendParameterInternal(call, writer, parameter);
    }

    // H2 does not accept EXTRACT(DATE FROM ...) or EXTRACT(TIME FROM ...) because
    // DATE and TIME are not valid single-field datetime specifiers in H2's EXTRACT().
    // We emulate them with CAST(col AS DATE) and CAST(col AS TIME) instead,
    // which H2 supports natively and returns java.sql.Date / java.sql.Time respectively.
    private static final class H2ExtractOperator extends ExtractOperator {

        // DATE emulation: CAST(:first AS DATE)
        private static final String[] DATE_STRINGS = new String[] {"CAST(", " AS DATE)"};
        // TIME emulation: CAST(:first AS TIME)
        private static final String[] TIME_STRINGS = new String[] {"CAST(", " AS TIME)"};

        private H2ExtractOperator() {
            super();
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

    private static ExpressionOperator h2ExtractOperator() {
        return new H2ExtractOperator();
    }

    /**
     * Does not fail when the schema already exists.
     */
    @Override
    public String getCreateDatabaseSchemaString(String schema) {
        return "CREATE SCHEMA IF NOT EXISTS " + schema;
    }

    /**
     * Refuses to drop a schema that still holds objects, also on a database that runs with
     * DROP_RESTRICT=FALSE, where a plain DROP SCHEMA drops everything in the schema.
     */
    @Override
    public String getDropDatabaseSchemaString(String schema) {
        return "DROP SCHEMA " + schema + " RESTRICT";
    }

    /**
     * INTERNAL:
     * An H2 {@code VARCHAR} without a length holds the longest character string H2 allows,
     * so {@code STRING} is printed as {@code VARCHAR} and no value is truncated.
     */
    @Override
    public String getJPQLCastType(String type) {
        if (type == null) {
            return null;
        }
        return switch (type.toUpperCase(Locale.ROOT)) {
            case "STRING" -> "VARCHAR";
            default -> super.getJPQLCastType(type);
        };
    }

    /**
     * INTERNAL:
     * An unsized H2 {@code VARCHAR} holds a {@code CLOB} value too, and casting it
     * keeps the whole value, so a character value cast to {@code STRING} is cast too.
     */
    @Override
    public boolean isJPQLCastToStringUnbounded() {
        return true;
    }

    /**
     * INTERNAL:
     * H2 rejects {@code TRUNCATE TABLE} on a table referenced by a foreign key,
     * a self reference included, while it accepts a {@code DELETE FROM} of a
     * self referencing table: only the platform's own foreign keys therefore
     * prevent a table from being truncated, a self reference included.
     */
    @Override
    protected boolean supportsTruncateSelfReference() {
        return false;
    }

    /**
     * INTERNAL:
     * Empty the tables with {@code TRUNCATE TABLE} statements while the
     * referential integrity of the referenced tables is off: H2 rejects
     * truncating a table referenced by a foreign key, a self referencing table
     * included, even when the referencing tables are empty, and a
     * {@code DELETE FROM} fallback would cascade into a referencing table
     * whose foreign key the metadata read cannot see. Truncation with the
     * integrity off does not cascade, so rows of such a table survive.
     * <p>
     * The flag is a connection setting, so the whole sequence relies on the
     * session executing every statement on one and the same connection. Every
     * switched table is switched back in a {@code finally} block; failing to
     * restore it is reported like a failing truncation, because a connection
     * returned to a pool with the integrity off stops enforcing foreign keys
     * for its next user. Note that switching the flag back on does not validate
     * rows left behind by a truncation that failed halfway.
     */
    @Override
    public void truncateTables(List<TableDefinition> tables, ForeignKeyReferences foreignKeys, AbstractSession session) {
        checkTruncateRequest(tables, foreignKeys);
        if (foreignKeys.hasExternalReferences()) {
            // A visible outside reference is handled by the default checked
            // path: a cascading one is rejected there, and a referencing
            // outside row blocks the deletion instead of being cascaded into.
            super.truncateTables(tables, foreignKeys, session);
            return;
        }
        List<String> switched = new ArrayList<>(tables.size());
        DatabaseException failure = null;
        for (TableDefinition table : tables) {
            String name = getTruncationTableName(table);
            if (foreignKeys.isReferencedIncludingSelf(name)) {
                // The referenced table of every constraint blocking the truncation,
                // a self reference included, must accept the truncation of its rows.
                switched.add(name);
                failure = executeTruncationStatement("ALTER TABLE " + name + " SET REFERENTIAL_INTEGRITY FALSE", session, failure);
            }
        }
        try {
            for (TableDefinition table : tables) {
                failure = truncateTable(table, session, failure);
            }
        } finally {
            for (String name : switched) {
                failure = executeTruncationStatement("ALTER TABLE " + name + " SET REFERENTIAL_INTEGRITY TRUE", session, failure);
            }
        }
        if (failure != null) {
            throw failure;
        }
    }
}
