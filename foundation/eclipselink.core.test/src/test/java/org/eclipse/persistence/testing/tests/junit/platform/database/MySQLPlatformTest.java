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
 * These regression tests were generated with assistance from OpenAI Codex.
 */
package org.eclipse.persistence.testing.tests.junit.platform.database;

import java.util.ArrayList;
import java.util.List;

import org.eclipse.persistence.descriptors.RelationalDescriptor;
import org.eclipse.persistence.expressions.Expression;
import org.eclipse.persistence.expressions.ExpressionBuilder;
import org.eclipse.persistence.expressions.ExpressionOperator;
import org.eclipse.persistence.internal.databaseaccess.DatabaseCall;
import org.eclipse.persistence.internal.expressions.ExpressionSQLPrinter;
import org.eclipse.persistence.internal.expressions.FunctionExpression;
import org.eclipse.persistence.internal.expressions.LiteralExpression;
import org.eclipse.persistence.internal.expressions.ParameterExpression;
import org.eclipse.persistence.internal.expressions.SQLSelectStatement;
import org.eclipse.persistence.internal.helper.DatabaseField;
import org.eclipse.persistence.internal.helper.DatabaseTable;
import org.eclipse.persistence.internal.jpa.jpql.HermesParser;
import org.eclipse.persistence.internal.sessions.DatabaseSessionImpl;
import org.eclipse.persistence.platform.database.MySQLPlatform;
import org.eclipse.persistence.queries.DatabaseQuery;
import org.eclipse.persistence.queries.ReadAllQuery;
import org.eclipse.persistence.queries.ReportQuery;
import org.eclipse.persistence.sessions.DatabaseLogin;
import org.eclipse.persistence.sessions.DatabaseRecord;
import org.junit.Assert;
import org.junit.Test;

public class MySQLPlatformTest {

    @Test
    public void testIsoWeekAndScalarTypeContextForInheritedPlatforms() {
        for (var platform : List.of(new MySQLPlatform(), new org.eclipse.persistence.platform.database.MariaDBPlatform(),
                new MySQLPlatform() {
                    @Override
                    public boolean supportsFractionalTime() {
                        return true;
                    }
                }, new org.eclipse.persistence.platform.database.MariaDBPlatform() {
                    @Override
                    public boolean supportsFractionalTime() {
                        return true;
                    }
                })) {
            org.eclipse.persistence.internal.expressions.LiteralExpression value =
                    new org.eclipse.persistence.internal.expressions.LiteralExpression("STAMP", null) {
                        @Override
                        public void printJava(org.eclipse.persistence.internal.expressions.ExpressionJavaPrinter printer) {
                            printer.printString("STAMP");
                        }
                    };
            Expression field = new org.eclipse.persistence.internal.expressions.LiteralExpression("WEEK", null);
            ExpressionOperator operator = platform.getOperator(ExpressionOperator.Extract);
            java.io.StringWriter sql = new java.io.StringWriter();
            org.eclipse.persistence.internal.expressions.ExpressionSQLPrinter printer =
                    new org.eclipse.persistence.internal.expressions.ExpressionSQLPrinter(
                            new DatabaseSessionImpl(new DatabaseLogin(platform)), null,
                            new org.eclipse.persistence.queries.SQLCall(), false, null);
            printer.setWriter(sql);
            operator.printDuo(value, field, printer);
            Assert.assertEquals("WEEK(STAMP, 3)", sql.toString());
            sql.getBuffer().setLength(0);
            operator.printCollection(List.of(value, field), printer);
            Assert.assertEquals("WEEK(STAMP, 3)", sql.toString());
            java.io.StringWriter java = new java.io.StringWriter();
            operator.printJavaCollection(List.of(value, field),
                    new org.eclipse.persistence.internal.expressions.ExpressionJavaPrinter("builder", java, platform));
            Assert.assertEquals("WEEK(STAMP, 3)", java.toString());
            sql.getBuffer().setLength(0);
            platform.printExpressionTypeContext(value, java.time.LocalDateTime.class,
                    org.eclipse.persistence.internal.databaseaccess.DatabasePlatform.ExpressionTypeContext.TEMPORAL_RESULT, printer);
            Assert.assertEquals(platform.supportsFractionalTime() ? "CAST(STAMP AS DATETIME(6))"
                    : "CAST(STAMP AS DATETIME)", sql.toString());
            for (Class<?> type : List.of(java.time.LocalDate.class, java.time.LocalTime.class, java.time.LocalDateTime.class)) {
                sql.getBuffer().setLength(0);
                platform.printExpressionTypeContext(value.nullIf(new LiteralExpression("OTHER", null)), type,
                        org.eclipse.persistence.internal.databaseaccess.DatabasePlatform.ExpressionTypeContext.TEMPORAL_RESULT, printer);
                Assert.assertEquals("CASE WHEN STAMP = OTHER THEN NULL ELSE STAMP END", sql.toString());
            }
            DatabaseSessionImpl session = new DatabaseSessionImpl(new DatabaseLogin(platform));
            ExpressionBuilder builder = new ExpressionBuilder();
            builder.setSession(session);
            var call = new org.eclipse.persistence.queries.SQLCall();
            ExpressionSQLPrinter bound = new ExpressionSQLPrinter(session, null, call, false, null);
            java.io.StringWriter boundSql = new java.io.StringWriter();
            bound.setWriter(boundSql);
            platform.printExpressionTypeContext(builder.getParameter("first", java.time.LocalDateTime.class)
                            .nullIf(builder.getParameter("second", java.time.LocalDateTime.class)), java.time.LocalDateTime.class,
                    org.eclipse.persistence.internal.databaseaccess.DatabasePlatform.ExpressionTypeContext.TEMPORAL_RESULT, bound);
            Assert.assertEquals("CASE WHEN ? = ? THEN NULL ELSE ? END", boundSql.toString());
            Assert.assertEquals(3, call.getParameters().size());
            Assert.assertEquals(call.getParameters().get(0), call.getParameters().get(2));
            Assert.assertNotEquals(call.getParameters().get(0), call.getParameters().get(1));
            call = new org.eclipse.persistence.queries.SQLCall();
            bound = new ExpressionSQLPrinter(session, null, call, false, null);
            boundSql.getBuffer().setLength(0);
            bound.setWriter(boundSql);
            platform.printExpressionTypeContext(builder.coalesce(List.of(
                            builder.getParameter("first", java.time.LocalDateTime.class),
                            builder.getParameter("second", java.time.LocalDateTime.class))), java.time.LocalDateTime.class,
                    org.eclipse.persistence.internal.databaseaccess.DatabasePlatform.ExpressionTypeContext.TEMPORAL_RESULT, bound);
            Assert.assertEquals(platform.supportsFractionalTime() ? "CAST(COALESCE(?, ?) AS DATETIME(6))"
                    : "CAST(COALESCE(?, ?) AS DATETIME)", boundSql.toString());
            Assert.assertEquals(List.of("first", "second"), call.getParameters().stream()
                    .map(parameter -> ((ParameterExpression) parameter).getField().getName()).toList());
            call = new org.eclipse.persistence.queries.SQLCall();
            bound = new ExpressionSQLPrinter(session, null, call, false, null);
            boundSql.getBuffer().setLength(0);
            bound.setWriter(boundSql);
            builder.getParameter("text", String.class).nullIf(builder.getParameter("other", String.class)).printSQL(bound);
            Assert.assertEquals("NULLIF(?, ?)", boundSql.toString());
            Assert.assertEquals(List.of("text", "other"), call.getParameters().stream()
                    .map(parameter -> ((ParameterExpression) parameter).getField().getName()).toList());
        }
    }

    @Test
    public void testLengthCountsCharacters() {
        DatabaseSessionImpl session = session(new MySQLPlatform());
        SQLSelectStatement statement = statement(session);
        statement.addField(statement.getBuilder().getField("NAME").length());
        statement.addField(statement.getBuilder().value("\u00e9\uD83D\uDE00 ").length());
        assertRenderedTwice(session, statement,
                "SELECT ID, CHAR_LENGTH(NAME), CHAR_LENGTH('\u00e9\uD83D\uDE00 ') FROM ITEM", false);
    }

    @Test
    public void testDefaultNullsFirst() {
        assertNullOrdering("", true);
    }

    @Test
    public void testDefaultNullsLast() {
        assertNullOrdering("", false);
    }

    @Test
    public void testAscendingNullsFirst() {
        assertNullOrdering(" ASC", true);
    }

    @Test
    public void testAscendingNullsLast() {
        assertNullOrdering(" ASC", false);
    }

    @Test
    public void testDescendingNullsFirst() {
        assertNullOrdering(" DESC", true);
    }

    @Test
    public void testDescendingNullsLast() {
        assertNullOrdering(" DESC", false);
    }

    @Test
    public void testComposedAndMultipleOrderings() {
        DatabaseSessionImpl session = session(new MySQLPlatform());
        SQLSelectStatement statement = statement(session);
        ExpressionBuilder builder = statement.getBuilder();
        statement.getOrderByExpressions().add(builder.getField("NAME").toUpperCase().descending().nullsLast());
        statement.getOrderByExpressions().add(builder.getField("ID").ascending());
        statement.getOrderByExpressions().add(builder.getField("CODE").nullsFirst());
        assertRenderedTwice(session, statement,
                "SELECT ID FROM ITEM ORDER BY (CASE WHEN UPPER(NAME) IS NULL THEN 1 ELSE 0 END), UPPER(NAME) DESC, "
                        + "ID ASC, (CASE WHEN CODE IS NULL THEN 0 ELSE 1 END), CODE", false);
    }

    @Test
    public void testPaginationKeepsNullOrdering() {
        for (boolean useLimits : List.of(false, true)) {
            for (int first : List.of(0, 2)) {
                for (int max : List.of(0, 7)) {
                    DatabaseSessionImpl session = session(new MySQLPlatform());
                    session.getPlatform().setShouldUseRownumFiltering(useLimits);
                    SQLSelectStatement statement = statement(session);
                    statement.getOrderByExpressions().add(statement.getBuilder().getField("NAME").descending().nullsLast());
                    statement.setQuery(pagedQuery(first, max));
                    boolean paged = useLimits && max > 0;
                    String sql = "SELECT ID FROM ITEM ORDER BY (CASE WHEN NAME IS NULL THEN 1 ELSE 0 END), NAME DESC"
                            + (paged ? " LIMIT ? OFFSET ?" : "");
                    assertRenderedTwice(session, statement, sql, paged);
                }
            }
        }
    }

    @Test
    public void testPlainOrderingAndEmptyOrderingRemainUnchanged() {
        DatabaseSessionImpl session = session(new MySQLPlatform());
        SQLSelectStatement statement = statement(session);
        statement.setQuery(pagedQuery(2, 7));
        assertRenderedTwice(session, statement, "SELECT ID FROM ITEM LIMIT ? OFFSET ?", true);
        statement.getOrderByExpressions().add(statement.getBuilder().getField("ID").descending());
        assertRenderedTwice(session, statement, "SELECT ID FROM ITEM ORDER BY ID DESC LIMIT ? OFFSET ?", true);
    }

    @Test
    public void testDistinctProjectionThroughNormalQueryPreparation() {
        for (String selection : List.of("i.name", "UPPER(i.name)", "i.name, i.code", "i")) {
            for (String direction : List.of("", " ASC", " DESC")) {
                for (String precedence : List.of(" FIRST", " LAST")) {
                    for (boolean paged : List.of(false, true)) {
                        CapturingMySQLPlatform platform = new CapturingMySQLPlatform();
                        DatabaseSessionImpl session = mappedSession(platform);
                        String sort = selection.equals("UPPER(i.name)") ? selection : "i.name";
                        DatabaseQuery query = new HermesParser().buildQuery("SELECT DISTINCT " + selection
                                + " FROM Item i ORDER BY " + sort + direction + " NULLS" + precedence, session);
                        if (paged) {
                            ((ReadAllQuery) query).setFirstResult(1);
                            ((ReadAllQuery) query).setMaxRows(4);
                        }
                        query.prepareCall(session, new DatabaseRecord());
                        int columns = selection.equals("i") ? 3 : selection.contains(",") ? 2 : 1;
                        assertDistinctProjection(query.getCall(), 1, platform.originalFieldCount);
                        String sql = query.getCall().getSQLString();
                        Assert.assertEquals(paged, sql.contains(" LIMIT "));
                        for (int attempt = 0; attempt < 2; attempt++) {
                            DatabaseCall repeated = platform.statement.buildCall(session, query);
                            assertDistinctProjection(repeated, 1, platform.originalFieldCount);
                            Assert.assertEquals(withoutGeneratedAliases(sql), withoutGeneratedAliases(repeated.getSQLString()));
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

    @Test
    public void testDistinctMultipleOrderingsKeepParametersAndVisibleFields() {
        CapturingMySQLPlatform platform = new CapturingMySQLPlatform();
        DatabaseSessionImpl session = mappedSession(platform);
        platform.setShouldBindAllParameters(true);
        DatabaseQuery query = new HermesParser().buildQuery("SELECT DISTINCT i.name, i.code FROM Item i "
                + "WHERE i.id > :minimum AND i.code <> :excluded "
                + "ORDER BY i.name DESC NULLS LAST, i.code ASC NULLS FIRST", session);
        query.prepareCall(session, new DatabaseRecord());
        DatabaseCall prepared = query.getCall();
        assertDistinctProjection(prepared, 2, 2);
        for (int attempt = 0; attempt < 2; attempt++) {
            DatabaseCall repeated = platform.statement.buildCall(session, query);
            assertDistinctProjection(repeated, 2, 2);
            Assert.assertEquals(prepared.getSQLString(), repeated.getSQLString());
            Assert.assertEquals(2, repeated.getParameters().size());
            Assert.assertEquals("minimum", ((ParameterExpression) repeated.getParameters().get(0)).getField().getName());
            Assert.assertEquals("excluded", ((ParameterExpression) repeated.getParameters().get(1)).getField().getName());
        }
        Assert.assertEquals(2, ((ReportQuery) query).getItems().size());
    }

    @Test
    public void testOrderingExpressionKeepsEveryParameterOccurrence() {
        CapturingMySQLPlatform platform = new CapturingMySQLPlatform();
        DatabaseSessionImpl session = mappedSession(platform);
        platform.setShouldBindAllParameters(true);
        DatabaseQuery query = new HermesParser().buildQuery("SELECT DISTINCT COALESCE(i.name, :fallback) FROM Item i "
                + "WHERE i.id > :minimum ORDER BY COALESCE(i.name, :fallback) DESC NULLS LAST", session);
        query.prepareCall(session, new DatabaseRecord());
        DatabaseCall prepared = query.getCall();
        for (int attempt = 0; attempt < 2; attempt++) {
            DatabaseCall repeated = platform.statement.buildCall(session, query);
            assertDistinctProjection(repeated, 1, platform.originalFieldCount);
            Assert.assertEquals(withoutGeneratedAliases(prepared.getSQLString()), withoutGeneratedAliases(repeated.getSQLString()));
            List<String> parameters = repeated.getParameters().stream()
                    .map(parameter -> ((ParameterExpression) parameter).getField().getName()).toList();
            // Query normalization already includes the composed ordering value
            // in the DISTINCT projection; its existing binding is retained too.
            Assert.assertEquals(List.of("fallback", "fallback", "fallback", "minimum", "fallback", "fallback"), parameters);
            Assert.assertEquals(parameters.size(), repeated.getSQLString().chars().filter(value -> value == '?').count());
        }
        Assert.assertEquals(1, ((ReportQuery) query).getItems().size());
    }

    @Test
    public void testStatementRestoredAfterRenderingFailure() {
        for (boolean distinct : List.of(false, true)) {
            CapturingMySQLPlatform platform = new CapturingMySQLPlatform();
            DatabaseSessionImpl session = session(platform);
            SQLSelectStatement statement = statement(session);
            if (distinct) statement.useDistinct();
            IllegalStateException failure = new IllegalStateException("Rendering failed");
            Expression field = new LiteralExpression("NAME", statement.getBuilder()) {
                @Override
                public void printSQL(ExpressionSQLPrinter printer) {
                    throw failure;
                }
            };
            Expression sort = field.descending();
            Expression ordering = sort.nullsLast();
            statement.getOrderByExpressions().add(ordering);
            statement.setQuery(pagedQuery(2, 7));
            for (int attempt = 0; attempt < 2; attempt++) {
                try {
                    statement.buildCall(session, statement.getQuery());
                    Assert.fail("Expected rendering to fail");
                } catch (IllegalStateException actual) {
                    Assert.assertSame(failure, actual);
                }
                Assert.assertSame(sort, ((FunctionExpression) ordering).getBaseExpression());
                Assert.assertSame(field, ((FunctionExpression) sort).getBaseExpression());
                Assert.assertEquals(ExpressionOperator.NullsLast, ordering.getOperator().getSelector());
                Assert.assertEquals(ExpressionOperator.Descending, sort.getOperator().getSelector());
            }
        }
    }

    private void assertNullOrdering(String direction, boolean first) {
        DatabaseSessionImpl session = session(new MySQLPlatform());
        SQLSelectStatement statement = statement(session);
        Expression field = statement.getBuilder().getField("NAME");
        Expression sort = switch (direction) {
            case " ASC" -> field.ascending();
            case " DESC" -> field.descending();
            default -> field;
        };
        Expression ordering = first ? sort.nullsFirst() : sort.nullsLast();
        statement.getOrderByExpressions().add(ordering);
        assertRenderedTwice(session, statement, "SELECT ID FROM ITEM ORDER BY (CASE WHEN NAME IS NULL THEN "
                + (first ? "0 ELSE 1" : "1 ELSE 0") + " END), NAME" + direction, false);
        Assert.assertSame(sort, ((FunctionExpression) ordering).getBaseExpression());
    }

    private void assertRenderedTwice(DatabaseSessionImpl session, SQLSelectStatement statement,
                                     String expected, boolean paged) {
        List<Expression> ordering = statement.getOrderByExpressions();
        List<Expression> original = new ArrayList<>(ordering);
        List<?> fields = statement.getFields();
        List<?> originalFields = new ArrayList<>(fields);
        for (int attempt = 0; attempt < 2; attempt++) {
            DatabaseCall call = statement.buildCall(session, statement.getQuery());
            Assert.assertEquals(expected, withoutGeneratedAliases(call.getSQLString()));
            Assert.assertEquals(paged, call.shouldIgnoreFirstRowSetting());
            Assert.assertEquals(paged, call.shouldIgnoreMaxResultsSetting());
            Assert.assertSame(ordering, statement.getOrderByExpressions());
            Assert.assertSame(fields, statement.getFields());
            assertElementsUnchanged(ordering, original);
            assertElementsUnchanged(fields, originalFields);
        }
    }

    private void assertDistinctProjection(DatabaseCall call, int helpers, int visible) {
        String sql = call.getSQLString();
        String projection = sql.substring(0, sql.indexOf(" FROM "));
        Assert.assertEquals(sql, helpers, projection.split("CASE WHEN", -1).length - 1);
        Assert.assertFalse(sql, sql.contains(" NULLS "));
        Assert.assertEquals(sql, visible, call.getFields().size());
        Assert.assertEquals(sql, visible, call.getFieldsArray().length);
    }

    private static String withoutGeneratedAliases(String sql) {
        // Paginated statements allocate a fresh projection alias on each buildCall.
        return sql.replaceAll(" AS a\\d+\\b", "");
    }

    private static void assertElementsUnchanged(List<?> actual, List<?> expected) {
        Assert.assertEquals(expected.size(), actual.size());
        for (int index = 0; index < expected.size(); index++) {
            Assert.assertSame(expected.get(index), actual.get(index));
        }
    }

    /**
     * Issue 3060: a locking IN or EXISTS sub-select keeps its own FOR UPDATE clause on MySQL and MariaDB, while the
     * top-level clause is still printed last, after LIMIT/OFFSET (bug 380101).
     */
    @Test
    public void testLockingSubSelectKeepsForUpdateClause() {
        for (MySQLPlatform platform : platforms()) {
            for (boolean exists : List.of(false, true)) {
                for (boolean lockOuter : List.of(false, true)) {
                    for (boolean paged : List.of(false, true)) {
                        ExpressionBuilder outer = new ExpressionBuilder(Item.class);
                        ExpressionBuilder sub = new ExpressionBuilder(Item.class);
                        ReportQuery subQuery = idQuery(sub, exists ? sub.get("id").equal(outer.get("id")) : sub.get("id").equal(1));
                        subQuery.acquireLocks();
                        ReadAllQuery query = new ReadAllQuery(Item.class, outer);
                        query.setSelectionCriteria(exists ? outer.exists(subQuery) : outer.get("id").in(subQuery));
                        if (lockOuter) {
                            query.acquireLocks();
                        }
                        if (paged) {
                            query.setFirstResult(1);
                            query.setMaxRows(4);
                        }
                        query.prepareCall(mappedSession(platform), new DatabaseRecord());
                        String sql = query.getCall().getSQLString();
                        String message = platform.getClass().getSimpleName() + ", exists=" + exists + ", lockOuter="
                                + lockOuter + ", paged=" + paged + ": " + sql;
                        Assert.assertTrue(message, sql.contains(exists
                                ? " EXISTS (SELECT t1.ID FROM ITEM t1 WHERE (t1.ID = t0.ID) FOR UPDATE)"
                                : " IN (SELECT t1.ID FROM ITEM t1 WHERE (t1.ID = 1) FOR UPDATE)"));
                        String tail = (paged ? ") LIMIT ? OFFSET ?" : ")") + (lockOuter ? " FOR UPDATE" : "");
                        Assert.assertTrue(message, sql.endsWith(tail));
                        Assert.assertEquals(message, lockOuter ? 2 : 1, sql.split(" FOR UPDATE", -1).length - 1);
                    }
                }
            }
        }
    }

    /**
     * Issue 3060: a query with a set operation anywhere in it prints as before: no statement prints its own locking
     * clause, and only the top-level clause is appended, after the set operation and LIMIT/OFFSET. Locking the
     * members of a set operation individually is left to a separate change.
     */
    @Test
    public void testSetOperationLockingUnchanged() {
        String a = "SELECT t0.ID FROM ITEM t0 WHERE (t0.ID = 1)";
        String b = "SELECT t1.ID FROM ITEM t1 WHERE (t1.ID = 2)";
        for (MySQLPlatform platform : platforms()) {
            // Top-level UNION, with locks on the statement and the member.
            ExpressionBuilder builder = new ExpressionBuilder(Item.class);
            ReportQuery query = idQuery(builder, builder.get("id").equal(1));
            ReportQuery member = idQuery(new ExpressionBuilder(Item.class), 2);
            member.acquireLocks();
            query.union(member);
            query.acquireLocks();
            query.prepareCall(mappedSession(platform), new DatabaseRecord());
            Assert.assertEquals("(" + a + " UNION (" + b + ")) FOR UPDATE", query.getCall().getSQLString());

            // Paginated INTERSECT: the clause still follows LIMIT/OFFSET.
            builder = new ExpressionBuilder(Item.class);
            query = idQuery(builder, builder.get("id").equal(1));
            query.intersect(idQuery(new ExpressionBuilder(Item.class), 2));
            query.acquireLocks();
            query.setFirstResult(1);
            query.setMaxRows(4);
            query.prepareCall(mappedSession(platform), new DatabaseRecord());
            Assert.assertEquals("(SELECT t0.ID AS a1 FROM ITEM t0 WHERE (t0.ID = 1) INTERSECT (" + b + ")) LIMIT ? OFFSET ? FOR UPDATE",
                    query.getCall().getSQLString());

            // A locking IN sub-select that is a UNION, and a locking IN sub-select beside it: neither prints a clause.
            ExpressionBuilder outer = new ExpressionBuilder(Item.class);
            ExpressionBuilder sub = new ExpressionBuilder(Item.class);
            ReportQuery unionSubQuery = idQuery(sub, sub.get("id").equal(1));
            unionSubQuery.union(idQuery(new ExpressionBuilder(Item.class), 2));
            unionSubQuery.acquireLocks();
            ExpressionBuilder sub2 = new ExpressionBuilder(Item.class);
            ReportQuery plainSubQuery = idQuery(sub2, sub2.get("id").equal(3));
            plainSubQuery.acquireLocks();
            ReadAllQuery readAll = new ReadAllQuery(Item.class, outer);
            readAll.setSelectionCriteria(outer.get("id").in(unionSubQuery).or(outer.get("id").in(plainSubQuery)));
            readAll.prepareCall(mappedSession(platform), new DatabaseRecord());
            String sql = readAll.getCall().getSQLString();
            Assert.assertFalse(platform.getClass().getSimpleName() + ": " + sql, sql.contains("FOR UPDATE"));
        }
    }

    /**
     * Issue 3060: a UNION in a LEFT JOIN ... ON predicate prints as before. A locking UNION prints no FOR UPDATE
     * (which MySQL would reject before UNION), and a locking IN sub-select beside an unlocked UNION prints none either.
     */
    @Test
    public void testSetOperationInJoinOnClauseLockingUnchanged() {
        for (MySQLPlatform platform : platforms()) {
            for (boolean lockUnion : List.of(true, false)) {
                ExpressionBuilder outer = new ExpressionBuilder(Item.class);
                ExpressionBuilder joined = new ExpressionBuilder(Item.class);
                ReadAllQuery query = new ReadAllQuery(Item.class, outer);
                outer.leftJoin(joined, joined.get("id").equal(outer.get("id")).and(joined.get("id").in(unionQuery(lockUnion))));
                query.addNonFetchJoin(joined);
                if (!lockUnion) {
                    query.setSelectionCriteria(outer.get("id").in(lockingIdQuery(3)));
                }
                query.prepareCall(mappedSession(platform), new DatabaseRecord());
                String sql = query.getCall().getSQLString();
                String message = platform.getClass().getSimpleName() + ", lockUnion=" + lockUnion + ": " + sql;
                Assert.assertTrue(message, sql.contains(" LEFT OUTER JOIN ITEM t0 ON "));
                Assert.assertTrue(message, sql.contains(" UNION "));
                Assert.assertFalse(message, sql.contains("FOR UPDATE"));
            }
        }
    }

    /**
     * Issue 3060: a UNION used as a derived table in the FROM clause, with an alias not referenced elsewhere, prints
     * as before. A locking UNION prints no FOR UPDATE, and a locking IN sub-select beside an unlocked UNION prints
     * none either.
     */
    @Test
    public void testSetOperationInFromClauseLockingUnchanged() {
        for (MySQLPlatform platform : platforms()) {
            for (boolean lockUnion : List.of(true, false)) {
                ExpressionBuilder outer = new ExpressionBuilder(Item.class);
                ReportQuery query = new ReportQuery(Item.class, outer);
                query.addAttribute("id");
                query.addNonFetchJoin(outer.getAlias(outer.subQuery(unionQuery(lockUnion))));
                Expression criteria = outer.get("id").greaterThan(0);
                if (!lockUnion) {
                    criteria = criteria.and(outer.get("id").in(lockingIdQuery(3)));
                }
                query.setSelectionCriteria(criteria);
                query.prepareCall(mappedSession(platform), new DatabaseRecord());
                String sql = query.getCall().getSQLString();
                String message = platform.getClass().getSimpleName() + ", lockUnion=" + lockUnion + ": " + sql;
                Assert.assertTrue(message, sql.contains(" FROM ((SELECT t0.ID FROM ITEM t0 WHERE (t0.ID = 1) UNION "));
                Assert.assertFalse(message, sql.contains("FOR UPDATE"));
            }
        }
    }

    /** {@code SELECT ID FROM ITEM WHERE ID = 1 UNION (SELECT ID FROM ITEM WHERE ID = 2)}, locked or not. */
    private static ReportQuery unionQuery(boolean lock) {
        ExpressionBuilder builder = new ExpressionBuilder(Item.class);
        ReportQuery query = idQuery(builder, builder.get("id").equal(1));
        query.union(idQuery(new ExpressionBuilder(Item.class), 2));
        if (lock) {
            query.acquireLocks();
        }
        return query;
    }

    private static ReportQuery lockingIdQuery(int id) {
        ReportQuery query = idQuery(new ExpressionBuilder(Item.class), id);
        query.acquireLocks();
        return query;
    }

    /**
     * Issue 3060: MySQLPlatform and SQLSelectStatement keep the serialVersionUID they had before the change, so
     * instances serialized by an earlier build still deserialize.
     */
    @Test
    public void testSerialVersionUIDsUnchanged() {
        Assert.assertEquals(-155739356739806936L, java.io.ObjectStreamClass.lookup(MySQLPlatform.class).getSerialVersionUID());
        Assert.assertEquals(4580036545497034086L, java.io.ObjectStreamClass.lookup(SQLSelectStatement.class).getSerialVersionUID());
    }

    private static List<MySQLPlatform> platforms() {
        return List.of(new MySQLPlatform(), new org.eclipse.persistence.platform.database.MariaDBPlatform());
    }

    private static ReportQuery idQuery(ExpressionBuilder builder, int id) {
        return idQuery(builder, builder.get("id").equal(id));
    }

    private static ReportQuery idQuery(ExpressionBuilder builder, Expression criteria) {
        ReportQuery query = new ReportQuery(Item.class, builder);
        query.addAttribute("id");
        query.setSelectionCriteria(criteria);
        return query;
    }

    private static class CapturingMySQLPlatform extends MySQLPlatform {
        private SQLSelectStatement statement;
        private int originalFieldCount;

        @Override
        public void printSQLSelectStatement(DatabaseCall call, ExpressionSQLPrinter printer, SQLSelectStatement statement) {
            this.statement = statement;
            List<?> fields = statement.getFields();
            originalFieldCount = fields.size();
            List<?> originalFields = new ArrayList<>(fields);
            List<Expression> ordering = statement.getOrderByExpressions();
            List<Expression> originalOrdering = new ArrayList<>(ordering);
            try {
                super.printSQLSelectStatement(call, printer, statement);
            } finally {
                Assert.assertSame(fields, statement.getFields());
                Assert.assertSame(ordering, statement.getOrderByExpressions());
                assertElementsUnchanged(fields, originalFields);
                assertElementsUnchanged(ordering, originalOrdering);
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

    private DatabaseSessionImpl session(MySQLPlatform platform) {
        platform.setShouldBindAllParameters(false);
        platform.setShouldBindLiterals(false);
        return new DatabaseSessionImpl(new DatabaseLogin(platform));
    }

    private DatabaseSessionImpl mappedSession(MySQLPlatform platform) {
        DatabaseSessionImpl session = session(platform);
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

    public static class Item {
        public Integer id;
        public String name;
        public String code;

        public Item() {
        }
    }
}
