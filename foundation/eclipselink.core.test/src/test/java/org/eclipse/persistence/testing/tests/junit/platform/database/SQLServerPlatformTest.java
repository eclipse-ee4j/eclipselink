/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation. All rights reserved.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License v. 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0,
 * or the Eclipse Distribution License v. 1.0 which is available at
 * http://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: EPL-2.0 OR BSD-3-Clause
 *
 * The null-ordering regression tests were generated with assistance from OpenAI Codex.
 * Existing tests and licensing are retained.
 */
package org.eclipse.persistence.testing.tests.junit.platform.database;

import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.SQLException;
import java.sql.Types;
import java.time.OffsetDateTime;
import java.time.OffsetTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.eclipse.persistence.descriptors.RelationalDescriptor;
import org.eclipse.persistence.expressions.Expression;
import org.eclipse.persistence.expressions.ExpressionBuilder;
import org.eclipse.persistence.expressions.ExpressionMath;
import org.eclipse.persistence.expressions.ExpressionOperator;
import org.eclipse.persistence.internal.databaseaccess.DatabaseCall;
import org.eclipse.persistence.internal.databaseaccess.DatasourceCall.ParameterType;
import org.eclipse.persistence.internal.expressions.ExpressionSQLPrinter;
import org.eclipse.persistence.internal.expressions.FunctionExpression;
import org.eclipse.persistence.internal.expressions.LiteralExpression;
import org.eclipse.persistence.internal.expressions.ParameterExpression;
import org.eclipse.persistence.internal.expressions.SQLSelectStatement;
import org.eclipse.persistence.internal.helper.DatabaseField;
import org.eclipse.persistence.internal.helper.DatabaseTable;
import org.eclipse.persistence.internal.jpa.jpql.HermesParser;
import org.eclipse.persistence.internal.sessions.DatabaseSessionImpl;
import org.eclipse.persistence.platform.database.SQLServerPlatform;
import org.eclipse.persistence.queries.DataReadQuery;
import org.eclipse.persistence.queries.DatabaseQuery;
import org.eclipse.persistence.queries.ReadAllQuery;
import org.eclipse.persistence.queries.ReportQuery;
import org.eclipse.persistence.sessions.DatabaseLogin;
import org.eclipse.persistence.sessions.DatabaseRecord;
import org.junit.Assert;
import org.junit.Test;

public class SQLServerPlatformTest {

    @Test
    public void testMaxParameterCountMatchesStatementLimit() {
        Assert.assertEquals(2100, new SQLServerPlatform().getMaxParameterCount());
    }

    @Test
    public void testReservedParameterCountLeavesRoomForTheDriver() {
        SQLServerPlatform platform = new SQLServerPlatform();
        Assert.assertEquals(2100, platform.getMaxParameterCount());
        Assert.assertEquals(2, platform.getReservedParameterCount());
        Assert.assertEquals(2098, platform.maximumStatementParameters(0));
        Assert.assertEquals(2097, platform.maximumStatementParameters(1));
    }

    @Test
    public void testNullOffsetTemporalUsesTimestamp() {
        SQLServerPlatform platform = new SQLServerPlatform();
        platform.setDriverSupportsOffsetDateTime(false);

        Assert.assertEquals(Types.TIMESTAMP, platform.getJDBCTypeForSetNull(fieldWithType(OffsetDateTime.class)));
        Assert.assertEquals(Types.TIMESTAMP, platform.getJDBCTypeForSetNull(fieldWithType(OffsetTime.class)));
    }

    @Test
    public void testNullOffsetTemporalUsesTimezone() {
        SQLServerPlatform platform = new SQLServerPlatform();
        platform.setDriverSupportsOffsetDateTime(true);

        Assert.assertEquals(Types.TIMESTAMP_WITH_TIMEZONE,
                platform.getJDBCTypeForSetNull(fieldWithType(OffsetDateTime.class)));
        Assert.assertEquals(Types.TIME_WITH_TIMEZONE,
                platform.getJDBCTypeForSetNull(fieldWithType(OffsetTime.class)));
    }

    @Test
    public void testExplicitNullSqlTypeIsPreserved() {
        SQLServerPlatform platform = new SQLServerPlatform();
        platform.setDriverSupportsOffsetDateTime(false);

        DatabaseField field = fieldWithType(OffsetDateTime.class);
        field.setSqlType(Types.OTHER);

        Assert.assertEquals(Types.OTHER, platform.getJDBCTypeForSetNull(field));
    }

    @Test
    public void testCharacterTrimUsesNativeSyntaxAndPreservesOperands() throws SQLException {
        DatabaseSessionImpl session = session(14);
        SQLSelectStatement statement = statement(session);
        Expression source = statement.getBuilder().getField("NAME");
        FunctionExpression trim = (FunctionExpression) source.trim('x');
        List<Expression> originalChildren = new ArrayList<>(trim.getChildren());
        statement.getFields().clear();
        statement.addField(trim);

        for (int attempt = 0; attempt < 2; attempt++) {
            DatabaseCall call = statement.buildCall(session, null);
            Assert.assertEquals("SELECT TRIM('x' FROM NAME) FROM ITEM", call.getSQLString());
            Assert.assertSame(source, trim.getBaseExpression());
            Assert.assertEquals(originalChildren.size(), trim.getChildren().size());
            for (int index = 0; index < originalChildren.size(); index++) {
                Assert.assertSame(originalChildren.get(index), trim.getChildren().get(index));
            }
        }
    }

    @Test
    public void testCharacterTrimParametersRetainSqlBindingOrderAndNulls() throws SQLException {
        DatabaseSessionImpl session = session(14);
        session.getPlatform().setShouldBindAllParameters(true);
        SQLSelectStatement statement = statement(session);
        ExpressionBuilder builder = statement.getBuilder();
        Expression source = builder.getParameter("source", String.class);
        Expression character = builder.getParameter("character", Character.class);
        statement.getFields().clear();
        statement.addField(source.trim(character));

        for (int attempt = 0; attempt < 2; attempt++) {
            DatabaseCall call = statement.buildCall(session, null);
            Assert.assertEquals("SELECT TRIM(? FROM ?) FROM ITEM", call.getSQLString());
            Assert.assertEquals(2, call.getParameters().size());
            Assert.assertEquals("character", ((ParameterExpression) call.getParameters().get(0)).getField().getName());
            Assert.assertEquals("source", ((ParameterExpression) call.getParameters().get(1)).getField().getName());

            call.setQuery(new ReportQuery());
            call.prepare(session);
            for (boolean nullCharacter : List.of(false, true)) {
                for (boolean nullSource : List.of(false, true)) {
                    DatabaseRecord values = new DatabaseRecord();
                    values.put("character", nullCharacter ? null : ']');
                    values.put("source", nullSource ? null : "]]Ab]]");
                    DatabaseCall execution = (DatabaseCall) call.clone();
                    execution.translate(values, null, session);
                    Assert.assertEquals(2, execution.getParameters().size());
                    if (nullCharacter) {
                        Assert.assertEquals("character", ((DatabaseField) execution.getParameters().get(0)).getName());
                    } else {
                        Assert.assertEquals("]", String.valueOf(execution.getParameters().get(0)));
                    }
                    if (nullSource) {
                        Assert.assertEquals("source", ((DatabaseField) execution.getParameters().get(1)).getName());
                    } else {
                        Assert.assertEquals("]]Ab]]", execution.getParameters().get(1));
                    }
                }
            }
        }
    }

    @Test
    public void testDefaultSpaceTrimKeepsLegacySql() throws SQLException {
        DatabaseSessionImpl session = session(10);
        SQLSelectStatement statement = statement(session);
        statement.getFields().clear();
        statement.addField(statement.getBuilder().getField("NAME").trim());

        Assert.assertEquals("SELECT RTRIM(LTRIM(NAME)) FROM ITEM", statement.buildCall(session, null).getSQLString());
    }

    @Test
    public void testStringLengthAndSubstringRetainTrailingSpaceSqlAndOriginalOperands() throws SQLException {
        for (int version : List.of(10, 11, 13, 14, 16)) {
            DatabaseSessionImpl session = session(version);
            SQLSelectStatement statement = statement(session);
            Expression source = statement.getBuilder().getField("NAME");
            FunctionExpression length = (FunctionExpression) source.length();
            FunctionExpression substring = (FunctionExpression) source.substring(2);
            List<Expression> lengthChildren = new ArrayList<>(length.getChildren());
            List<Expression> substringChildren = new ArrayList<>(substring.getChildren());
            statement.getFields().clear();
            statement.addField(length);
            statement.addField(substring);
            for (int attempt = 0; attempt < 2; attempt++) {
                DatabaseCall call = statement.buildCall(session, null);
                Assert.assertEquals("SELECT CASE WHEN NAME IS NULL THEN CAST(NULL AS INTEGER) ELSE "
                        + "CONVERT(int, LEN(CONVERT(nvarchar(max), NAME) + N'#') - 1) END, "
                        + "SUBSTRING(NAME,2, CONVERT(int, LEN(CONVERT(nvarchar(max), NAME) + N'#') - 1)) FROM ITEM", call.getSQLString());
                Assert.assertEquals(lengthChildren, length.getChildren());
                Assert.assertEquals(substringChildren, substring.getChildren());
                Assert.assertSame(source, length.getBaseExpression());
                Assert.assertSame(source, substring.getBaseExpression());
            }
        }
    }

    @Test
    public void testStringLengthAndSubstringEscapeLiterals() throws SQLException {
        DatabaseSessionImpl session = session(14);
        SQLSelectStatement statement = statement(session);
        Expression source = statement.getBuilder().value("a'  ");
        statement.getFields().clear();
        statement.addField(source.length());
        statement.addField(source.substring(2));
        Assert.assertEquals("SELECT CASE WHEN 'a''  ' IS NULL THEN CAST(NULL AS INTEGER) ELSE "
                + "CONVERT(int, LEN(CONVERT(nvarchar(max), 'a''  ') + N'#') - 1) END, "
                + "SUBSTRING('a''  ',2, CONVERT(int, LEN(CONVERT(nvarchar(max), 'a''  ') + N'#') - 1)) FROM ITEM",
                statement.buildCall(session, null).getSQLString());
    }

    @Test
    public void testStringLengthAndSubstringRetainRepeatedBindingsAndNulls() throws SQLException {
        for (boolean partial : List.of(false, true)) {
            DatabaseSessionImpl session = session(14);
            session.getPlatform().setShouldBindAllParameters(true);
            session.getPlatform().setShouldBindPartialParameters(partial);
            SQLSelectStatement statement = statement(session);
            Expression source = statement.getBuilder().getParameter("source", String.class);
            Expression start = statement.getBuilder().getParameter("start", Integer.class);
            statement.getFields().clear();
            statement.addField(source.length());
            statement.addField(source.substring(start));
            DatabaseCall call = statement.buildCall(session, null);
            Assert.assertEquals("SELECT CASE WHEN ? IS NULL THEN CAST(NULL AS INTEGER) ELSE "
                    + "CONVERT(int, LEN(CONVERT(nvarchar(max), ?) + N'#') - 1) END, "
                    + "SUBSTRING(?,?, CONVERT(int, LEN(CONVERT(nvarchar(max), ?) + N'#') - 1)) FROM ITEM", call.getSQLString());
            Assert.assertEquals(List.of("source", "source", "source", "start", "source"), call.getParameters().stream()
                    .map(parameter -> ((ParameterExpression) parameter).getField().getName()).toList());
            call.setQuery(new ReportQuery());
            call.prepare(session);
            List<String> values = new ArrayList<>(List.of("a  ", "  ", "", "A\uD83D\uDE00  ", "x".repeat(8000) + "  ", "a  "));
            values.add(null);
            for (String value : values) {
                DatabaseRecord record = new DatabaseRecord();
                record.put("source", value);
                record.put("start", 2);
                DatabaseCall execution = (DatabaseCall) call.clone();
                execution.translate(record, null, session);
                Assert.assertEquals(5, execution.getParameters().size());
                Assert.assertEquals(2, execution.getParameters().get(3));
                for (int index : new int[]{0, 1, 2, 4}) {
                    if (value == null) {
                        Assert.assertEquals("source", ((DatabaseField) execution.getParameters().get(index)).getName());
                    } else {
                        Assert.assertEquals(value, execution.getParameters().get(index));
                    }
                }
            }
        }
    }

    @Test
    public void testDefaultNullsFirst() throws SQLException {
        assertNullOrdering("", true);
    }

    @Test
    public void testDefaultNullsLast() throws SQLException {
        assertNullOrdering("", false);
    }

    @Test
    public void testAscendingNullsFirst() throws SQLException {
        assertNullOrdering(" ASC", true);
    }

    @Test
    public void testAscendingNullsLast() throws SQLException {
        assertNullOrdering(" ASC", false);
    }

    @Test
    public void testDescendingNullsFirst() throws SQLException {
        assertNullOrdering(" DESC", true);
    }

    @Test
    public void testDescendingNullsLast() throws SQLException {
        assertNullOrdering(" DESC", false);
    }

    @Test
    public void testNullOrderingWithComposedExpression() throws SQLException {
        DatabaseSessionImpl session = session(11);
        SQLSelectStatement statement = statement(session);
        statement.getOrderByExpressions().add(statement.getBuilder().getField("NAME").toUpperCase().descending().nullsLast());

        assertRenderedTwice(session, statement,
                "SELECT ID FROM ITEM ORDER BY (CASE WHEN UPPER(NAME) IS NULL THEN 1 ELSE 0 END), UPPER(NAME) DESC", false);
    }

    @Test
    public void testMultipleOrderTermsKeepDirectionAndPrecedence() throws SQLException {
        DatabaseSessionImpl session = session(11);
        SQLSelectStatement statement = statement(session);
        ExpressionBuilder builder = statement.getBuilder();
        statement.getOrderByExpressions().add(builder.getField("NAME").ascending().nullsLast());
        statement.getOrderByExpressions().add(builder.getField("ID").descending());
        statement.getOrderByExpressions().add(builder.getField("CODE").descending().nullsFirst());

        assertRenderedTwice(session, statement,
                "SELECT ID FROM ITEM ORDER BY (CASE WHEN NAME IS NULL THEN 1 ELSE 0 END), NAME ASC, ID DESC, "
                        + "(CASE WHEN CODE IS NULL THEN 0 ELSE 1 END), CODE DESC", false);
    }

    @Test
    public void testPagedNullOrderingDoesNotMutateStatement() throws SQLException {
        DatabaseSessionImpl session = session(11);
        SQLSelectStatement statement = statement(session);
        statement.getOrderByExpressions().add(statement.getBuilder().getField("NAME").descending().nullsLast());
        statement.setQuery(pagedQuery(2, 7));

        assertRenderedTwice(session, statement,
                "SELECT ID FROM ITEM ORDER BY (CASE WHEN NAME IS NULL THEN 1 ELSE 0 END), NAME DESC "
                        + "OFFSET ? ROWS FETCH NEXT ? ROWS ONLY", true);
    }

    @Test
    public void testPagedEmptyOrderingDoesNotMutateStatement() throws SQLException {
        DatabaseSessionImpl session = session(11);
        SQLSelectStatement statement = statement(session);
        statement.setQuery(pagedQuery(2, 7));

        assertRenderedTwice(session, statement,
                "SELECT ID FROM ITEM ORDER BY ROW_NUMBER() OVER (ORDER BY (SELECT null)) "
                        + "OFFSET ? ROWS FETCH NEXT ? ROWS ONLY", true);
    }

    @Test
    public void testOffsetWithoutLimitDoesNotMutateStatement() throws SQLException {
        DatabaseSessionImpl session = session(11);
        SQLSelectStatement statement = statement(session);
        statement.getOrderByExpressions().add(statement.getBuilder().getField("NAME").ascending().nullsFirst());
        statement.setQuery(pagedQuery(2, 0));

        assertRenderedTwice(session, statement,
                "SELECT ID FROM ITEM ORDER BY (CASE WHEN NAME IS NULL THEN 0 ELSE 1 END), NAME ASC OFFSET ? ROWS", true);
    }

    @Test
    public void testVersion10FallsBackWithoutPagination() throws SQLException {
        DatabaseSessionImpl session = session(10);
        SQLSelectStatement statement = statement(session);
        statement.getOrderByExpressions().add(statement.getBuilder().getField("NAME").descending().nullsFirst());
        statement.setQuery(pagedQuery(2, 7));

        assertRenderedTwice(session, statement,
                "SELECT ID FROM ITEM ORDER BY (CASE WHEN NAME IS NULL THEN 0 ELSE 1 END), NAME DESC", false);
    }

    @Test
    public void testUnpagedQueryDoesNotMutateStatement() throws SQLException {
        DatabaseSessionImpl session = session(11);
        SQLSelectStatement statement = statement(session);
        statement.getOrderByExpressions().add(statement.getBuilder().getField("NAME").ascending().nullsLast());
        statement.setQuery(pagedQuery(0, 0));

        assertRenderedTwice(session, statement,
                "SELECT ID FROM ITEM ORDER BY (CASE WHEN NAME IS NULL THEN 1 ELSE 0 END), NAME ASC", false);
    }

    @Test
    public void testDisabledRownumFilteringKeepsNullOrdering() throws SQLException {
        DatabaseSessionImpl session = session(11);
        session.getPlatform().setShouldUseRownumFiltering(false);
        SQLSelectStatement statement = statement(session);
        statement.getOrderByExpressions().add(statement.getBuilder().getField("NAME").nullsLast());
        statement.setQuery(pagedQuery(2, 7));

        assertRenderedTwice(session, statement,
                "SELECT ID FROM ITEM ORDER BY (CASE WHEN NAME IS NULL THEN 1 ELSE 0 END), NAME", false);
    }

    @Test
    public void testOrderByRestoredAfterRenderingFailure() throws SQLException {
        DatabaseSessionImpl session = session(11);
        SQLSelectStatement statement = statement(session);
        IllegalStateException failure = new IllegalStateException("Rendering failed");
        Expression field = new LiteralExpression("NAME", statement.getBuilder()) {
            @Override
            public void printSQL(ExpressionSQLPrinter printer) {
                throw failure;
            }
        };
        Expression sort = field.descending();
        Expression ordering = sort.nullsLast();
        List<Expression> originalOrderBy = statement.getOrderByExpressions();
        originalOrderBy.add(ordering);
        statement.setQuery(pagedQuery(2, 7));

        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                statement.buildCall(session, statement.getQuery());
                Assert.fail("Expected rendering to fail");
            } catch (IllegalStateException actual) {
                Assert.assertSame(failure, actual);
            }
            Assert.assertSame(originalOrderBy, statement.getOrderByExpressions());
            Assert.assertEquals(1, originalOrderBy.size());
            Assert.assertSame(ordering, originalOrderBy.get(0));
            Assert.assertSame(sort, ((FunctionExpression) ordering).getBaseExpression());
            Assert.assertSame(field, ((FunctionExpression) sort).getBaseExpression());
            Assert.assertEquals(ExpressionOperator.NullsLast, ordering.getOperator().getSelector());
            Assert.assertEquals(ExpressionOperator.Descending, sort.getOperator().getSelector());
        }
    }

    @Test
    public void testPreparedPaginationUsesCurrentExecutionValues() throws SQLException {
        for (boolean binding : List.of(false, true)) {
            DatabaseSessionImpl session = mappedSession(11, new SQLServerPlatform());
            session.getPlatform().setShouldBindAllParameters(binding);
            ReadAllQuery query = (ReadAllQuery) new HermesParser().buildQuery(
                    "SELECT i FROM Item i ORDER BY i.id", session);
            query.setFirstResult(1);
            query.setMaxRows(2);
            query.prepareCall(session, new DatabaseRecord());
            DatabaseCall prepared = query.getCall();
            assertPaginationTranslation(session, query, binding, 1, 1);

            query.setFirstResult(0);
            query.setMaxRows(2);
            Assert.assertTrue(query.isPrepared());
            Assert.assertSame(prepared, query.getCall());
            assertPaginationTranslation(session, query, binding, 0, 2);

            query.setFirstResult(2);
            query.setMaxRows(5);
            assertPaginationTranslation(session, query, binding, 2, 3);
            query.setMaxRows(3);
            assertPaginationTranslation(session, query, binding, 2, 1);
            assertPaginationTranslation(session, query, binding, 2, 1);
        }
    }

    @Test
    public void testPreparedOffsetOnlyUsesCurrentExecutionValue() throws SQLException {
        for (boolean binding : List.of(false, true)) {
            DatabaseSessionImpl session = mappedSession(11, new SQLServerPlatform());
            session.getPlatform().setShouldBindAllParameters(binding);
            ReadAllQuery query = (ReadAllQuery) new HermesParser().buildQuery(
                    "SELECT i FROM Item i ORDER BY i.id", session);
            query.setFirstResult(2);
            query.prepareCall(session, new DatabaseRecord());
            DatabaseCall prepared = query.getCall();
            assertPaginationTranslation(session, query, binding, 2, 0);
            query.setFirstResult(0);
            Assert.assertTrue(query.isPrepared());
            Assert.assertSame(prepared, query.getCall());
            assertPaginationTranslation(session, query, binding, 0, 0);
            query.setMaxRows(2);
            Assert.assertFalse(query.isPrepared());
            query.prepareCall(session, new DatabaseRecord());
            assertPaginationTranslation(session, query, binding, 0, 2);
        }
    }

    private void assertPaginationTranslation(DatabaseSessionImpl session, ReadAllQuery query,
                                             boolean binding, int offset, int limit) {
        ReadAllQuery execution = (ReadAllQuery) query.clone();
        execution.setSession(session);
        execution.setTranslationRow(new DatabaseRecord());
        execution.prepareForExecution();
        DatabaseCall call = (DatabaseCall) query.getCall().clone();
        call.translate(execution.getTranslationRow(), null, session);
        if (binding) {
            Assert.assertEquals(limit == 0 ? List.of(offset) : List.of(offset, limit), call.getParameters());
        } else {
            String pagination = " OFFSET " + offset + " ROWS";
            if (limit > 0) {
                pagination += " FETCH NEXT " + limit + " ROWS ONLY";
            }
            Assert.assertTrue(call.getSQLString(), call.getSQLString().endsWith(pagination));
        }
    }

    @Test
    public void testDistinctProjectionThroughNormalQueryPreparation() throws SQLException {
        for (int version : List.of(10, 11)) {
            for (String selection : List.of("i.name", "i.name, i.code", "i")) {
                for (String direction : List.of("", " ASC", " DESC")) {
                    for (String precedence : List.of(" FIRST", " LAST")) {
                        for (boolean paged : List.of(false, true)) {
                            CapturingSQLServerPlatform platform = new CapturingSQLServerPlatform();
                            DatabaseSessionImpl session = mappedSession(version, platform);
                            DatabaseQuery query = new HermesParser().buildQuery("SELECT DISTINCT " + selection
                                    + " FROM Item i ORDER BY i.name" + direction + " NULLS" + precedence, session);
                            if (paged) {
                                ((ReadAllQuery) query).setFirstResult(1);
                                ((ReadAllQuery) query).setMaxRows(4);
                            }
                            query.prepareCall(session, new DatabaseRecord());
                            int columns = selection.equals("i") ? 3 : selection.contains(",") ? 2 : 1;
                            assertDistinctProjection(query.getCall(), 1, columns);
                            SQLSelectStatement statement = platform.statement;
                            for (int attempt = 0; attempt < 2; attempt++) {
                                assertDistinctProjection(statement.buildCall(session, query), 1, columns);
                            }
                            if (query instanceof ReportQuery report) {
                                Assert.assertEquals(columns, report.getItems().size());
                                for (int index = 0; index < columns; index++) {
                                    Assert.assertEquals(index, report.getItems().get(index).getResultIndex());
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    @Test
    public void testDistinctMultipleOrderingsKeepVisibleResultFields() throws SQLException {
        CapturingSQLServerPlatform platform = new CapturingSQLServerPlatform();
        DatabaseSessionImpl session = mappedSession(11, platform);
        platform.setShouldBindAllParameters(true);
        DatabaseQuery query = new HermesParser().buildQuery("SELECT DISTINCT UPPER(i.name), i.code FROM Item i "
                + "WHERE i.id > :minimum AND i.code <> :excluded "
                + "ORDER BY UPPER(i.name) DESC NULLS LAST, i.code ASC NULLS FIRST", session);
        query.prepareCall(session, new DatabaseRecord());
        DatabaseCall prepared = query.getCall();
        assertDistinctProjection(prepared, 2, 3);
        for (int attempt = 0; attempt < 2; attempt++) {
            DatabaseCall repeated = platform.statement.buildCall(session, query);
            assertDistinctProjection(repeated, 2, 3);
            Assert.assertEquals(prepared.getSQLString(), repeated.getSQLString());
            Assert.assertEquals(2, repeated.getParameters().size());
            Assert.assertEquals("minimum", ((ParameterExpression) repeated.getParameters().get(0)).getField().getName());
            Assert.assertEquals("excluded", ((ParameterExpression) repeated.getParameters().get(1)).getField().getName());
        }
        Assert.assertEquals(2, ((ReportQuery) query).getItems().size());
    }

    @Test
    public void testDistinctFieldsRestoredAfterRenderingFailure() throws SQLException {
        CapturingSQLServerPlatform platform = new CapturingSQLServerPlatform();
        DatabaseSessionImpl session = session(11, platform);
        SQLSelectStatement statement = statement(session);
        statement.useDistinct();
        IllegalStateException failure = new IllegalStateException("Rendering failed");
        Expression field = new LiteralExpression("NAME", statement.getBuilder()) {
            @Override
            public void printSQL(ExpressionSQLPrinter printer) {
                throw failure;
            }
        };
        statement.getOrderByExpressions().add(field.descending().nullsLast());
        statement.setQuery(pagedQuery(2, 7));
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                statement.buildCall(session, statement.getQuery());
                Assert.fail("Expected rendering to fail");
            } catch (IllegalStateException actual) {
                Assert.assertSame(failure, actual);
            }
        }
    }

    private void assertDistinctProjection(DatabaseCall call, int helpers, int visibleColumns) {
        String sql = call.getSQLString();
        String projection = sql.substring(0, sql.indexOf(" FROM "));
        Assert.assertEquals(sql, helpers, projection.split("CASE WHEN", -1).length - 1);
        Assert.assertEquals(sql, visibleColumns, call.getFields().size());
        Assert.assertEquals(sql, visibleColumns, call.getFieldsArray().length);
    }

    private DatabaseSessionImpl mappedSession(int version, SQLServerPlatform platform) throws SQLException {
        DatabaseSessionImpl session = session(version, platform);
        RelationalDescriptor descriptor = new RelationalDescriptor();
        descriptor.setJavaClass(Item.class);
        descriptor.setAlias("Item");
        descriptor.addTableName("ITEM");
        descriptor.addPrimaryKeyFieldName("ITEM.ID");
        descriptor.addDirectMapping("id", "ITEM.ID");
        descriptor.addDirectMapping("name", "ITEM.NAME");
        descriptor.addDirectMapping("code", "ITEM.CODE");
        session.addDescriptor(descriptor);
        session.initializeDescriptors();
        return session;
    }

    private static class CapturingSQLServerPlatform extends SQLServerPlatform {
        private SQLSelectStatement statement;

        @Override
        public void printSQLSelectStatement(DatabaseCall call, ExpressionSQLPrinter printer, SQLSelectStatement statement) {
            this.statement = statement;
            List<?> fields = statement.getFields();
            List<?> fieldSnapshot = new ArrayList<>(fields);
            List<Expression> ordering = statement.getOrderByExpressions();
            List<Expression> orderSnapshot = new ArrayList<>(ordering);
            try {
                super.printSQLSelectStatement(call, printer, statement);
            } finally {
                Assert.assertSame(fields, statement.getFields());
                Assert.assertSame(ordering, statement.getOrderByExpressions());
                assertElementsUnchanged(fields, fieldSnapshot);
                assertElementsUnchanged(ordering, orderSnapshot);
            }
        }

        private void assertElementsUnchanged(List<?> actual, List<?> expected) {
            Assert.assertEquals(expected.size(), actual.size());
            for (int index = 0; index < expected.size(); index++) {
                Assert.assertSame(expected.get(index), actual.get(index));
            }
        }
    }

    public static class Item {
        public Integer id;
        public String name;
        public String code;

        public Item() {
        }
    }

    private void assertNullOrdering(String direction, boolean nullsFirst) throws SQLException {
        DatabaseSessionImpl session = session(11);
        SQLSelectStatement statement = statement(session);
        Expression field = statement.getBuilder().getField("NAME");
        Expression sort = switch (direction) {
            case " ASC" -> field.ascending();
            case " DESC" -> field.descending();
            default -> field;
        };
        Expression ordering = nullsFirst ? sort.nullsFirst() : sort.nullsLast();
        statement.getOrderByExpressions().add(ordering);

        String values = nullsFirst ? "0 ELSE 1" : "1 ELSE 0";
        assertRenderedTwice(session, statement,
                "SELECT ID FROM ITEM ORDER BY (CASE WHEN NAME IS NULL THEN " + values + " END), NAME" + direction, false);
        Assert.assertSame(sort, ((FunctionExpression) ordering).getBaseExpression());
        Assert.assertEquals(nullsFirst ? ExpressionOperator.NullsFirst : ExpressionOperator.NullsLast,
                ordering.getOperator().getSelector());
        if (!direction.isEmpty()) {
            Assert.assertSame(field, ((FunctionExpression) sort).getBaseExpression());
            Assert.assertEquals(direction.equals(" ASC") ? ExpressionOperator.Ascending : ExpressionOperator.Descending,
                    sort.getOperator().getSelector());
        }
    }

    private void assertRenderedTwice(DatabaseSessionImpl session, SQLSelectStatement statement, String expectedSql,
                                     boolean pagedInSql) {
        List<Expression> originalOrderBy = statement.getOrderByExpressions();
        List<Expression> originalExpressions = new ArrayList<>(originalOrderBy);
        for (int attempt = 0; attempt < 2; attempt++) {
            DatabaseCall call = statement.buildCall(session, statement.getQuery());
            Assert.assertEquals(expectedSql, call.getSQLString());
            Assert.assertEquals(pagedInSql, call.shouldIgnoreFirstRowSetting());
            Assert.assertEquals(pagedInSql, call.shouldIgnoreMaxResultsSetting());
            Assert.assertSame(originalOrderBy, statement.getOrderByExpressions());
            Assert.assertEquals(originalExpressions.size(), originalOrderBy.size());
            for (int index = 0; index < originalExpressions.size(); index++) {
                Assert.assertSame(originalExpressions.get(index), originalOrderBy.get(index));
            }
        }
    }

    private SQLSelectStatement statement(DatabaseSessionImpl session) {
        ExpressionBuilder builder = new ExpressionBuilder();
        builder.setSession(session);
        SQLSelectStatement statement = new SQLSelectStatement();
        statement.setBuilder(builder);
        statement.addField(new DatabaseField("ID"));
        statement.addTable(new DatabaseTable("ITEM"));
        statement.computeTablesFromTables();
        return statement;
    }

    private ReadAllQuery pagedQuery(int first, int max) {
        ReadAllQuery query = new ReadAllQuery();
        query.setFirstResult(first);
        query.setMaxRows(max);
        return query;
    }

    private DatabaseSessionImpl session(int databaseMajorVersion) throws SQLException {
        return session(databaseMajorVersion, new SQLServerPlatform());
    }

    private DatabaseSessionImpl session(int databaseMajorVersion, SQLServerPlatform platform) throws SQLException {
        DatabaseMetaData metadata = (DatabaseMetaData) Proxy.newProxyInstance(DatabaseMetaData.class.getClassLoader(),
                new Class<?>[] {DatabaseMetaData.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "getDriverName" -> "Microsoft JDBC Driver";
                    case "getDriverVersion" -> "12.0.0";
                    case "getDatabaseMajorVersion" -> databaseMajorVersion;
                    default -> throw new UnsupportedOperationException(method.getName());
                });
        Connection connection = (Connection) Proxy.newProxyInstance(Connection.class.getClassLoader(),
                new Class<?>[] {Connection.class}, (proxy, method, args) -> {
                    if (method.getName().equals("getMetaData")) {
                        return metadata;
                    }
                    throw new UnsupportedOperationException(method.getName());
                });
        platform.initializeConnectionData(connection);
        platform.setShouldBindAllParameters(false);
        platform.setShouldBindLiterals(false);
        return new DatabaseSessionImpl(new DatabaseLogin(platform));
    }

    @Test
    public void testOrderByValuesAndDirections() {
        for (boolean bind : new boolean[] {true, false}) {
            SQLServerPlatform platform = new SQLServerPlatform();
            platform.setShouldBindLiterals(bind);
            DatabaseSessionImpl session = orderSession(platform);
            ExpressionBuilder builder = orderBuilder(session);
            for (Object value : Arrays.asList(1, 2, 0, -1, Integer.MIN_VALUE, Integer.MAX_VALUE, 1.5, null)) {
                Expression literal = builder.value(value);
                List<Expression> orders = List.of(literal, literal.ascending(), literal.descending());
                for (int i = 0; i < orders.size(); i++) {
                    DatabaseCall call = orderStatement(builder, orders.get(i)).buildCall(session, new DataReadQuery());
                    String direction = i == 0 ? "" : i == 1 ? " ASC" : " DESC";
                    Assert.assertEquals("SELECT VALUE FROM TEST_TABLE ORDER BY (SELECT "
                            + (bind ? "?" : value == null ? "NULL" : value) + ")" + direction, call.getSQLString());
                    Assert.assertEquals(bind ? Arrays.asList(value) : List.of(), call.getParameters());
                    Assert.assertEquals(bind ? List.of(ParameterType.LITERAL) : List.of(), call.getParameterTypes());
                }
            }
        }
    }

    @Test
    public void testOrderByParameterTranslationAndReuse() {
        DatabaseSessionImpl session = orderSession(new SQLServerPlatform());
        ExpressionBuilder builder = orderBuilder(session);
        ParameterExpression parameter = (ParameterExpression) builder.getParameter("sort", Integer.class);
        parameter.getField().setType(Integer.class);
        Expression original = parameter.descending();
        SQLSelectStatement statement = orderStatement(builder, original);
        statement.setWhereClause(builder.getField("VALUE").greaterThan(parameter));
        String expected = "SELECT VALUE FROM TEST_TABLE WHERE (VALUE > ?) ORDER BY (SELECT ?) DESC";
        DatabaseCall prepared = statement.buildCall(session, new DataReadQuery());
        Assert.assertEquals(expected, prepared.getSQLString());
        Assert.assertEquals(List.of(ParameterType.TRANSLATION, ParameterType.TRANSLATION), prepared.getParameterTypes());
        Assert.assertSame(parameter, prepared.getParameters().get(0));
        Assert.assertSame(parameter, prepared.getParameters().get(1));
        Assert.assertEquals(Arrays.asList(null, null), prepared.getParameterBindings());
        Assert.assertSame(parameter, ((FunctionExpression) original).getBaseExpression());
        Assert.assertEquals(expected, statement.buildCall(session, new DataReadQuery()).getSQLString());
        Assert.assertEquals("SELECT VALUE FROM TEST_TABLE ORDER BY (SELECT ?) DESC",
                orderStatement(builder, original).buildCall(session, new DataReadQuery()).getSQLString());

        prepared.prepare(session);
        for (Integer value : Arrays.asList(1, 2, null, -1)) {
            DatabaseRecord row = new DatabaseRecord();
            row.put(parameter.getField(), value);
            DatabaseCall execution = (DatabaseCall) prepared.clone();
            execution.translate(row, new DatabaseRecord(), session);
            Assert.assertEquals(expected, execution.getSQLString());
            if (value == null) {
                Assert.assertEquals(2, execution.getParameters().size());
                for (Object bound : execution.getParameters()) {
                    Assert.assertTrue(bound instanceof DatabaseField);
                    Assert.assertEquals(Integer.class, ((DatabaseField) bound).getType());
                }
            } else {
                Assert.assertEquals(List.of(value, value), execution.getParameters());
            }
            Assert.assertSame(parameter, prepared.getParameters().get(1));
        }
    }

    @Test
    public void testOrderByNullPrecedence() {
        DatabaseSessionImpl session = orderSession(new SQLServerPlatform());
        ExpressionBuilder builder = orderBuilder(session);
        Expression parameter = builder.getParameter("sort", Integer.class);
        List<Expression> orders = List.of(parameter, parameter.ascending(), parameter.descending());
        for (boolean first : new boolean[] {true, false}) {
            for (int i = 0; i < orders.size(); i++) {
                Expression order = first ? orders.get(i).nullsFirst() : orders.get(i).nullsLast();
                SQLSelectStatement statement = orderStatement(builder, order);
                String expected = "SELECT VALUE FROM TEST_TABLE ORDER BY (CASE WHEN (SELECT ?) IS NULL THEN "
                        + (first ? "0 ELSE 1" : "1 ELSE 0") + " END), (SELECT ?)"
                        + (i == 0 ? "" : i == 1 ? " ASC" : " DESC");
                DatabaseCall call = statement.buildCall(session, new DataReadQuery());
                Assert.assertEquals(expected, call.getSQLString());
                Assert.assertEquals(List.of(parameter, parameter), call.getParameters());
                Assert.assertEquals(expected, statement.buildCall(session, new DataReadQuery()).getSQLString());
                Assert.assertEquals(expected, orderStatement(builder, order).buildCall(session, new DataReadQuery()).getSQLString());
            }
        }
    }

    @Test
    public void testOrderByPagination() throws Exception {
        SQLServerPlatform platform = new SQLServerPlatform();
        DatabaseMetaData metadata = (DatabaseMetaData) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[] {DatabaseMetaData.class}, (proxy, method, arguments) -> switch (method.getName()) {
                    case "getDriverName" -> "Microsoft JDBC Driver";
                    case "getDatabaseMajorVersion" -> 16;
                    case "getDriverVersion" -> "13.6.2";
                    default -> throw new UnsupportedOperationException(method.getName());
                });
        Connection connection = (Connection) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[] {Connection.class}, (proxy, method, arguments) -> {
                    if ("getMetaData".equals(method.getName())) {
                        return metadata;
                    }
                    throw new UnsupportedOperationException(method.getName());
                });
        platform.initializeConnectionData(connection);
        DatabaseSessionImpl session = orderSession(platform);
        ExpressionBuilder builder = orderBuilder(session);
        Expression parameter = builder.getParameter("sort", Integer.class);
        for (int max : new int[] {0, 3}) {
            SQLSelectStatement statement = orderStatement(builder, parameter.ascending());
            statement.getOrderByExpressions().add(builder.getField("VALUE").descending());
            DataReadQuery query = new DataReadQuery();
            query.setFirstResult(1);
            query.setMaxRows(max);
            statement.setQuery(query);
            DatabaseCall call = statement.buildCall(session, query);
            Assert.assertEquals("SELECT VALUE FROM TEST_TABLE ORDER BY (SELECT ?) ASC, VALUE DESC OFFSET ? ROWS"
                    + (max == 0 ? "" : " FETCH NEXT ? ROWS ONLY"), call.getSQLString());
            Assert.assertSame(parameter, call.getParameters().get(0));
            // OFFSET/FETCH values are bound from the row-limit parameters at execution time.
            Assert.assertEquals(max == 0 ? List.of(DatabaseCall.FIRSTRESULT_FIELD)
                    : List.of(DatabaseCall.FIRSTRESULT_FIELD, DatabaseCall.MAXROW_FIELD),
                    paginationFields(call.getParameters().subList(1, call.getParameters().size())));
            Assert.assertTrue(call.shouldIgnoreFirstRowSetting());
            Assert.assertTrue(call.shouldIgnoreMaxResultsSetting());
        }
        SQLSelectStatement unordered = orderStatement(builder, parameter);
        unordered.getOrderByExpressions().clear();
        DataReadQuery query = new DataReadQuery();
        query.setFirstResult(1);
        query.setMaxRows(3);
        unordered.setQuery(query);
        DatabaseCall call = unordered.buildCall(session, query);
        Assert.assertEquals("SELECT VALUE FROM TEST_TABLE ORDER BY ROW_NUMBER() OVER (ORDER BY (SELECT null))"
                + " OFFSET ? ROWS FETCH NEXT ? ROWS ONLY", call.getSQLString());
        Assert.assertEquals(List.of(DatabaseCall.FIRSTRESULT_FIELD, DatabaseCall.MAXROW_FIELD),
                paginationFields(call.getParameters()));
        Assert.assertTrue(call.shouldIgnoreFirstRowSetting());
        Assert.assertTrue(call.shouldIgnoreMaxResultsSetting());
    }

    @Test
    public void testOrderByExcludedExpressionsAndStatements() {
        SQLServerPlatform platform = new SQLServerPlatform();
        DatabaseSessionImpl session = orderSession(platform);
        ExpressionBuilder builder = orderBuilder(session);
        Expression parameter = builder.getParameter("sort", Integer.class);
        Expression field = builder.getField("VALUE");
        List<Expression> orders = List.of(field, ExpressionMath.abs(parameter),
                ExpressionMath.add(parameter, field), ExpressionMath.add(field, parameter),
                ExpressionMath.add(parameter, parameter), builder.literal("1"), parameter.sql("ABS(?)", List.of()));
        List<String> expected = List.of("VALUE", "ABS(?)", "(? + VALUE)", "(VALUE + ?)", "(? + ?)", "1", "ABS(?)");
        for (int i = 0; i < orders.size(); i++) {
            SQLSelectStatement statement = orderStatement(builder, orders.get(i));
            Assert.assertEquals("SELECT VALUE FROM TEST_TABLE ORDER BY " + expected.get(i),
                    statement.buildCall(session, new DataReadQuery()).getSQLString());
            Assert.assertSame(orders.get(i), statement.getOrderByExpressions().get(0));
        }
        SQLSelectStatement distinct = orderStatement(builder, parameter.ascending());
        distinct.useDistinct();
        Assert.assertEquals("SELECT DISTINCT VALUE FROM TEST_TABLE ORDER BY ? ASC",
                distinct.buildCall(session, new DataReadQuery()).getSQLString());
        for (String operation : List.of("UNION", "INTERSECT", "EXCEPT")) {
            SQLSelectStatement union = orderStatement(builder, parameter.descending());
            union.setUnionExpressions(List.of(builder.literal(operation + " SELECT VALUE FROM TEST_TABLE")));
            Assert.assertEquals("(SELECT VALUE FROM TEST_TABLE ORDER BY ? DESC " + operation + " SELECT VALUE FROM TEST_TABLE)",
                    union.buildCall(session, new DataReadQuery()).getSQLString());
        }
        platform.setShouldBindLiterals(false);
        SQLSelectStatement literalDistinct = orderStatement(builder, builder.value(1));
        literalDistinct.useDistinct();
        literalDistinct.addField(builder.value(1));
        Assert.assertEquals("SELECT DISTINCT VALUE, 1 FROM TEST_TABLE ORDER BY 1",
                literalDistinct.buildCall(session, new DataReadQuery()).getSQLString());
    }

    private List<DatabaseField> paginationFields(List<?> parameters) {
        List<DatabaseField> fields = new ArrayList<>();
        for (Object parameter : parameters) {
            fields.add(((ParameterExpression) parameter).getField());
        }
        return fields;
    }

    private DatabaseSessionImpl orderSession(SQLServerPlatform platform) {
        platform.setShouldBindAllParameters(true);
        DatabaseLogin login = new DatabaseLogin();
        login.setPlatform(platform);
        return new DatabaseSessionImpl(login);
    }

    private ExpressionBuilder orderBuilder(DatabaseSessionImpl session) {
        ExpressionBuilder builder = new ExpressionBuilder();
        builder.setSession(session);
        return builder;
    }

    private SQLSelectStatement orderStatement(ExpressionBuilder builder, Expression order) {
        SQLSelectStatement statement = new SQLSelectStatement();
        statement.setBuilder(builder);
        statement.addField(new DatabaseField("VALUE"));
        statement.addTable(new DatabaseTable("TEST_TABLE"));
        statement.computeTablesFromTables();
        statement.getOrderByExpressions().add(order);
        return statement;
    }

    private DatabaseField fieldWithType(Class<?> type) {
        DatabaseField field = new DatabaseField("OFFSET_DATE_TIME");
        field.setType(type);
        return field;
    }
}
