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
 */

// Contributors:
//     12/02/2026-5.0 Doug Clarke
//       - 2776: map the Jakarta Persistence portable CAST targets to database types,
//         developed with assistance from Claude Code (Anthropic), per the Eclipse Foundation generative AI policy.
//     12/03/2026-5.0 Doug Clarke
//       - 2776: STRING without truncation, Derby floating point and nested casts, MySQL STRING with CONCAT,
//         developed with assistance from Claude Code (Anthropic), per the Eclipse Foundation generative AI policy.
//     12/04/2026-5.0 Doug Clarke
//       - 2776: Oracle STRING as VARCHAR2(32767) where MAX_STRING_SIZE is EXTENDED,
//         developed with assistance from Claude Code (Anthropic), per the Eclipse Foundation generative AI policy.
//     12/06/2026-5.0 Doug Clarke
//       - 2776: when a character value cast to STRING is cast, a compared CLOB, HSQL, Oracle check after a failure,
//         developed with assistance from Claude Code (Anthropic), per the Eclipse Foundation generative AI policy.
//     12/07/2026-5.0 Doug Clarke
//       - 2776: a CLOB cast in a function, in parentheses, in NULLIF, CASE, ORDER BY, GROUP BY, DISTINCT or a subquery,
//         developed with assistance from Claude Code (Anthropic), per the Eclipse Foundation generative AI policy.
//     12/08/2026-5.0 Doug Clarke
//       - 2776: =, <>, IN and NOT IN of a compared CLOB compare the whole value, LIKE is not cast, Oracle check before 12c,
//         developed with assistance from Claude Code (Anthropic), per the Eclipse Foundation generative AI policy.
//     12/08/2026-5.0 Doug Clarke
//       - 2776: Derby compares the whole CLOB with LENGTH and LOCATE, two CLOBs and a compared NULLIF, ordinal enum,
//         developed with assistance from Claude Code (Anthropic), per the Eclipse Foundation generative AI policy.
//     12/08/2026-5.0 Doug Clarke
//       - 2776: Oracle binds a string longer than 32,767 bytes compared with DBMS_LOB.COMPARE as a CLOB,
//         developed with assistance from Claude Code (Anthropic), per the Eclipse Foundation generative AI policy.
package org.eclipse.persistence.testing.tests.junit.platform.database;

import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.sql.Clob;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BinaryOperator;
import java.util.function.Supplier;

import org.eclipse.persistence.descriptors.RelationalDescriptor;
import org.eclipse.persistence.internal.databaseaccess.ClobBindCallCustomParameter;
import org.eclipse.persistence.internal.databaseaccess.DatasourceCall;
import org.eclipse.persistence.internal.expressions.ParameterExpression;
import org.eclipse.persistence.internal.helper.DatabaseField;
import org.eclipse.persistence.internal.jpa.jpql.HermesParser;
import org.eclipse.persistence.internal.sessions.DatabaseSessionImpl;
import org.eclipse.persistence.mappings.DirectToFieldMapping;
import org.eclipse.persistence.mappings.converters.EnumTypeConverter;
import org.eclipse.persistence.platform.database.DB2Platform;
import org.eclipse.persistence.platform.database.DatabasePlatform;
import org.eclipse.persistence.platform.database.DerbyPlatform;
import org.eclipse.persistence.platform.database.H2Platform;
import org.eclipse.persistence.platform.database.HSQLPlatform;
import org.eclipse.persistence.platform.database.MariaDBPlatform;
import org.eclipse.persistence.platform.database.MySQLPlatform;
import org.eclipse.persistence.platform.database.Oracle23Platform;
import org.eclipse.persistence.platform.database.OraclePlatform;
import org.eclipse.persistence.platform.database.PostgreSQLPlatform;
import org.eclipse.persistence.platform.database.SQLServerPlatform;
import org.eclipse.persistence.queries.DatabaseQuery;
import org.eclipse.persistence.sessions.DatabaseLogin;
import org.eclipse.persistence.sessions.DatabaseRecord;
import org.junit.Assert;
import org.junit.Test;

/**
 * Issue 2776: the Jakarta Persistence portable CAST targets (STRING, INTEGER, LONG, FLOAT,
 * DOUBLE) must be printed as a type the database accepts, and any other CAST type must be
 * printed as written.
 */
public class JPQLCastTypeTest {

    private static final List<String> TARGETS = List.of("STRING", "INTEGER", "LONG", "FLOAT", "DOUBLE");

    @Test
    public void testDefaultPlatform() {
        assertCastTypes(DatabasePlatform::new, "VARCHAR(4000)", "INTEGER", "BIGINT", "FLOAT", "DOUBLE");
    }

    @Test
    public void testH2() {
        assertCastTypes(H2Platform::new, "VARCHAR", "INTEGER", "BIGINT", "FLOAT", "DOUBLE");
    }

    @Test
    public void testHSQL() {
        assertCastTypes(HSQLPlatform::new, "LONGVARCHAR", "INTEGER", "BIGINT", "FLOAT", "DOUBLE");
    }

    /**
     * A String field or function cast to STRING is printed without a CAST on every platform, so a
     * CLOB or an Oracle NVARCHAR2 value is neither shortened nor rejected. A literal, a parameter
     * and any other value are still cast.
     */
    @Test
    public void testStringValueIsNotCast() {
        for (Supplier<DatabasePlatform> platform : List.<Supplier<DatabasePlatform>>of(DatabasePlatform::new,
                DB2Platform::new, DerbyPlatform::new, HSQLPlatform::new, OraclePlatform::new)) {
            Assert.assertFalse(platform.get().isJPQLCastToStringUnbounded());
            Map<String, String> expected = new LinkedHashMap<>();
            expected.put("CAST(i.code AS STRING)", "CODE");
            expected.put("CAST(i.code AS string)", "CODE");
            expected.put("CAST(i.text AS STRING)", "TEXT");
            expected.put("CAST(CAST(i.code AS STRING) AS STRING)", "CODE");
            assertSql(platform, expected);
        }

        String varchar2 = new OraclePlatform().getJPQLCastType("STRING");
        Map<String, String> expected = new LinkedHashMap<>();
        expected.put("CAST(UPPER(i.code) AS STRING)", "UPPER(CODE)");
        expected.put("CAST(SUBSTRING(i.code, 2) AS STRING)", "SUBSTR(CODE, 2)");
        expected.put("CAST('a' AS STRING)", "CAST('a' AS " + varchar2 + ")");
        expected.put("CAST(CAST(i.id AS STRING) AS STRING)", "CAST(ID AS " + varchar2 + ")");
        expected.put("CAST(i.created AS STRING)", "CAST(CREATED AS " + varchar2 + ")");
        expected.put("CAST(i.code AS VARCHAR(10))", "CAST(CODE AS VARCHAR(10))");
        assertSql(OraclePlatform::new, expected);
    }

    /**
     * Where the STRING type holds every character value (an unsized VARCHAR, NVARCHAR(MAX) or
     * MySQL CONCAT), a string field is cast too, which SQL Server needs to compare a CLOB (TEXT).
     */
    @Test
    public void testStringValueIsCastWhereUnbounded() {
        for (Supplier<DatabasePlatform> platform : List.<Supplier<DatabasePlatform>>of(
                H2Platform::new, PostgreSQLPlatform::new, SQLServerPlatform::new, MySQLPlatform::new, MariaDBPlatform::new)) {
            Assert.assertTrue(platform.get().isJPQLCastToStringUnbounded());
            String sql = platform.get() instanceof MySQLPlatform ? "CONCAT(%s)"
                    : "CAST(%s AS " + platform.get().getJPQLCastType("STRING") + ")";
            Map<String, String> expected = new LinkedHashMap<>();
            expected.put("CAST(i.code AS STRING)", sql.formatted("CODE"));
            expected.put("CAST(i.text AS STRING)", sql.formatted("TEXT"));
            assertSql(platform, expected);
            assertQuery(platform, "SELECT i.id FROM Item i WHERE CAST(i.text AS STRING) = 'abc'",
                    "SELECT ID FROM ITEM WHERE (" + sql.formatted("TEXT") + " = 'abc')");
        }
    }

    /**
     * Oracle and Derby cannot compare a CLOB, so a CLOB field cast to STRING in a comparison is
     * still cast to the sized STRING type, while a projection, and any other string value, is not.
     * {@code =}, {@code <>}, {@code IN} and {@code NOT IN} still compare the whole value: with
     * {@code DBMS_LOB.COMPARE} on Oracle, and on Derby with {@code LENGTH} and {@code LOCATE}, so
     * that a value longer than {@code VARCHAR(32672)} is compared whole, also with another CLOB.
     * {@code LIKE} matches the CLOB without a CAST. Db2 compares a CLOB, so it is not cast there.
     */
    @Test
    public void testComparedLobIsCast() {
        record Case(Supplier<DatabasePlatform> platform, String text, String equal, String notEqual, String in,
                    String notIn, String inParameter) {
        }
        String derby = "CAST(TEXT AS VARCHAR(32672))";
        BinaryOperator<String> derbyEqual = JPQLCastTypeTest::derbyEqual;
        List<Case> cases = List.of(
                new Case(OraclePlatform::new, "CAST(TEXT AS VARCHAR2(4000))",
                        "(DBMS_LOB.COMPARE(TEXT, 'abc') = 0)",
                        "(DBMS_LOB.COMPARE(TEXT, 'abc') <> 0)",
                        "((DBMS_LOB.COMPARE(TEXT, 'a') = 0) OR (DBMS_LOB.COMPARE(TEXT, 'b') = 0))",
                        "((DBMS_LOB.COMPARE(TEXT, 'a') <> 0) AND (DBMS_LOB.COMPARE(TEXT, 'b') <> 0))",
                        "(CAST(TEXT AS VARCHAR2(4000)) IN ?)"),
                new Case(() -> {
                    OraclePlatform platform = new OraclePlatform();
                    platform.setSupportsExtendedStringSize(true);
                    return platform;
                }, "CAST(TEXT AS VARCHAR2(32767))",
                        "(DBMS_LOB.COMPARE(TEXT, 'abc') = 0)",
                        "(DBMS_LOB.COMPARE(TEXT, 'abc') <> 0)",
                        "((DBMS_LOB.COMPARE(TEXT, 'a') = 0) OR (DBMS_LOB.COMPARE(TEXT, 'b') = 0))",
                        "((DBMS_LOB.COMPARE(TEXT, 'a') <> 0) AND (DBMS_LOB.COMPARE(TEXT, 'b') <> 0))",
                        "(CAST(TEXT AS VARCHAR2(32767)) IN ?)"),
                new Case(DerbyPlatform::new, derby,
                        derbyEqual.apply("TEXT", "'abc'"),
                        "NOT (" + derbyEqual.apply("TEXT", "'abc'") + ")",
                        "(" + derbyEqual.apply("TEXT", "'a'") + " OR " + derbyEqual.apply("TEXT", "'b'") + ")",
                        "(NOT (" + derbyEqual.apply("TEXT", "'a'") + ") AND NOT (" + derbyEqual.apply("TEXT", "'b'") + "))",
                        "((" + derby + " IN ?) AND ((LENGTH(TEXT) <= 32672) OR (" + derby + " NOT IN ?)))"),
                new Case(DB2Platform::new, "TEXT", "(TEXT = 'abc')", "(TEXT <> 'abc')", "(TEXT IN ('a', 'b'))",
                        "(TEXT NOT IN ('a', 'b'))", "(TEXT IN ?)"));
        for (Case c : cases) {
            String text = c.text();
            assertQuery(c.platform(), "SELECT CAST(i.text AS STRING) FROM Item i WHERE CAST(i.text AS STRING) = 'abc'",
                    "SELECT TEXT FROM ITEM WHERE " + c.equal());
            // the CLOB is compared first where it is compared whole, and otherwise as written
            assertQuery(c.platform(), "SELECT i.id FROM Item i WHERE 'abc' = CAST(i.text AS STRING)",
                    "SELECT ID FROM ITEM WHERE " + (text.equals("TEXT") ? "('abc' = TEXT)" : c.equal()));
            assertQuery(c.platform(), "SELECT i.id FROM Item i WHERE CAST(i.text AS STRING) <> 'abc'",
                    "SELECT ID FROM ITEM WHERE " + c.notEqual());
            assertQuery(c.platform(), "SELECT i.id FROM Item i WHERE NOT (CAST(i.text AS STRING) = 'abc')",
                    "SELECT ID FROM ITEM WHERE NOT (" + c.equal() + ")");
            assertQuery(c.platform(), "SELECT i.id FROM Item i WHERE CAST(i.text AS STRING) IN ('a', 'b')",
                    "SELECT ID FROM ITEM WHERE " + c.in());
            assertQuery(c.platform(), "SELECT i.id FROM Item i WHERE CAST(i.text AS STRING) NOT IN ('a', 'b')",
                    "SELECT ID FROM ITEM WHERE " + c.notIn());
            assertQuery(c.platform(), "SELECT i.id FROM Item i WHERE CAST(i.text AS STRING) IN :codes",
                    "SELECT ID FROM ITEM WHERE " + c.inParameter());
            // LIKE matches the whole CLOB
            assertQuery(c.platform(), "SELECT i.id FROM Item i WHERE CAST(i.text AS STRING) LIKE 'a%'",
                    "SELECT ID FROM ITEM WHERE TEXT LIKE 'a%'");
            assertQuery(c.platform(), "SELECT i.id FROM Item i WHERE CAST(i.text AS STRING) NOT LIKE 'a!%%' ESCAPE '!'",
                    "SELECT ID FROM ITEM WHERE NOT (TEXT LIKE 'a!%%' ESCAPE '!')");
            // other comparisons compare the cast value
            assertQuery(c.platform(), "SELECT i.id FROM Item i WHERE CAST(i.text AS STRING) BETWEEN 'a' AND 'b'",
                    "SELECT ID FROM ITEM WHERE (" + text + " BETWEEN 'a' AND 'b')");
            assertQuery(c.platform(), "SELECT i.id FROM Item i WHERE CAST(i.text AS STRING) > 'a'",
                    "SELECT ID FROM ITEM WHERE (" + text + " > 'a')");
            // two CLOBs are compared whole, also as an IN item
            assertQuery(c.platform(), "SELECT i.id FROM Item i WHERE CAST(i.text AS STRING) = CAST(i.text AS STRING)",
                    "SELECT ID FROM ITEM WHERE " + c.equal().replace("'abc'", "TEXT"));
            assertQuery(c.platform(), "SELECT i.id FROM Item i WHERE CAST(i.text AS STRING) IN (CAST(i.text AS STRING), 'b')",
                    "SELECT ID FROM ITEM WHERE " + c.in().replace("'a'", "TEXT"));
            // a subquery is compared cast
            assertQuery(c.platform(), "SELECT i.id FROM Item i WHERE CAST(i.text AS STRING) = (SELECT MAX(j.code) FROM Item j)",
                    "SELECT t0.ID FROM ITEM t0 WHERE (" + text.replace("TEXT", "t0.TEXT") + " = (SELECT MAX(t1.CODE) FROM ITEM t1))");
            // a string that is not a LOB is not cast
            assertQuery(c.platform(), "SELECT i.id FROM Item i WHERE CAST(i.code AS STRING) = 'abc'",
                    "SELECT ID FROM ITEM WHERE (CODE = 'abc')");
        }
    }

    /**
     * Oracle rejects a string longer than 32,767 bytes bound in SQL (ORA-01460), so a parameter
     * compared with {@code DBMS_LOB.COMPARE} binds a longer string, counted in UTF-8 bytes, as a
     * {@code CLOB}; a shorter one, and a {@code null}, as before. Other parameters, and the
     * parameters of other databases, are not changed.
     */
    @Test
    public void testOracleBindsLongStringComparedWithLobAsClob() {
        String[] compared = {
                "CAST(i.text AS STRING) = :p",
                ":p = CAST(i.text AS STRING)",
                "CAST(i.text AS STRING) <> :p",
                "CAST(i.text AS STRING) IN ('a', :p)",
                "CAST(i.text AS STRING) NOT IN (:p, 'a')",
                "NULLIF(CAST(i.text AS STRING), :p) IS NULL",
                "NULLIF(CAST(i.text AS STRING), 'a') = :p"};
        for (String where : compared) {
            List<Bound> parameters = parameters(OraclePlatform::new, where);
            Assert.assertFalse(where, parameters.isEmpty());
            for (Bound bound : parameters) {
                ParameterExpression parameter = bound.parameter();
                Assert.assertTrue(where, parameter.getType() instanceof ParameterExpression.ClobComparedType);
                // up to 32,767 UTF-8 bytes: the string itself; longer: a CLOB
                Assert.assertEquals(where, "a".repeat(32767), value(bound, "a".repeat(32767)));
                assertClob(where, bound, "a".repeat(32768));
                assertClob(where, bound, "b" + "x".repeat(39995) + "%end");
                Assert.assertEquals(where, "\u4e2d".repeat(10922), value(bound, "\u4e2d".repeat(10922)));
                assertClob(where, bound, "\u4e2d".repeat(10923));
                Assert.assertEquals(where, "\u00e9".repeat(16383), value(bound, "\u00e9".repeat(16383)));
                assertClob(where, bound, "\u00e9".repeat(16384));
                Assert.assertEquals(where, "\ud83d\ude00".repeat(8191), value(bound, "\ud83d\ude00".repeat(8191)));
                assertClob(where, bound, "\ud83d\ude00".repeat(8192));
                Assert.assertNull(where, value(bound, null));
                // a null is typed as it would be without the CLOB binding
                ParameterExpression plain = (ParameterExpression) parameter.shallowClone();
                plain.setType(((ParameterExpression.ClobComparedType) parameter.getType()).type());
                DatabaseField nullField = parameter.getNullValueField(new DatabaseRecord());
                DatabaseField plainNullField = plain.getNullValueField(new DatabaseRecord());
                Assert.assertEquals(where, plainNullField.getType(), nullField.getType());
                Assert.assertEquals(where, plainNullField.getSqlType(), nullField.getSqlType());
            }
        }
        // not compared with DBMS_LOB.COMPARE, or not on Oracle: unchanged
        String longString = "a".repeat(40000);
        for (String where : new String[] {"CAST(i.text AS STRING) > :p", "CAST(i.text AS STRING) LIKE :p",
                "CAST(i.text AS STRING) IN :p", "i.code = :p", "CAST(i.code AS STRING) = :p"}) {
            for (Bound bound : parameters(OraclePlatform::new, where)) {
                Assert.assertFalse(where, bound.parameter().getType() instanceof ParameterExpression.ClobComparedType);
                Assert.assertSame(where, longString, value(bound, longString));
            }
        }
        for (Supplier<DatabasePlatform> platform : List.<Supplier<DatabasePlatform>>of(DerbyPlatform::new, DB2Platform::new,
                H2Platform::new, HSQLPlatform::new, MySQLPlatform::new, PostgreSQLPlatform::new, SQLServerPlatform::new)) {
            for (String where : compared) {
                for (Bound bound : parameters(platform, where)) {
                    Assert.assertFalse(where, bound.parameter().getType() instanceof ParameterExpression.ClobComparedType);
                    Assert.assertSame(where, longString, value(bound, longString));
                }
            }
        }
    }

    private static void assertClob(String where, Bound bound, String string) {
        Object value = value(bound, string);
        Assert.assertTrue(where + ": " + string.length(), value instanceof ClobBindCallCustomParameter);
        Assert.assertEquals(where, string, value.toString());
    }

    /** A parameter of a query and the session of the query. */
    private record Bound(ParameterExpression parameter, DatabaseSessionImpl session) {
    }

    /** The value bound for the parameter. */
    private static Object value(Bound bound, Object value) {
        DatabaseRecord row = new DatabaseRecord();
        row.put(bound.parameter().getField(), value);
        return bound.parameter().getValue(row, null, bound.session());
    }

    /** The parameters of the query, as its call binds them. */
    private static List<Bound> parameters(Supplier<? extends DatabasePlatform> platform, String where) {
        DatabaseSessionImpl session = session(platform.get());
        session.getPlatform().setShouldBindAllParameters(true);
        DatabaseQuery query = new HermesParser().buildQuery("SELECT i.id FROM Item i WHERE " + where, session);
        DatabaseRecord row = new DatabaseRecord();
        row.put("p", "a");
        query.prepareCall(session, row);
        List<Bound> parameters = new java.util.ArrayList<>();
        for (Object parameter : ((DatasourceCall) query.getCall()).getParameters()) {
            if (parameter instanceof ParameterExpression expression) {
                parameters.add(new Bound(expression, session));
            }
        }
        return parameters;
    }

    /**
     * Only a {@code CAST} that the database compares as it is, is cast on Oracle and Derby: not one
     * in a function such as {@code LENGTH}, or in the SELECT clause of a subquery. Parentheses do
     * not change that. {@code NULLIF} of such a {@code CAST} returns the whole {@code CLOB}.
     */
    @Test
    public void testComparedLobContexts() {
        record Case(Supplier<DatabasePlatform> platform, String text, String length, String upper, String nullIf,
                    BinaryOperator<String> equal) {
        }
        List<Case> cases = List.of(
                new Case(OraclePlatform::new, "CAST(TEXT AS VARCHAR2(4000))", "LENGTH(TEXT)", "UPPER(TEXT)",
                        "CASE  WHEN (DBMS_LOB.COMPARE(TEXT, 'abc') = 0) THEN NULL ELSE TEXT END",
                        (lob, value) -> "(DBMS_LOB.COMPARE(" + lob + ", " + value + ") = 0)"),
                new Case(() -> {
                    OraclePlatform platform = new OraclePlatform();
                    platform.setSupportsExtendedStringSize(true);
                    return platform;
                }, "CAST(TEXT AS VARCHAR2(32767))", "LENGTH(TEXT)", "UPPER(TEXT)",
                        "CASE  WHEN (DBMS_LOB.COMPARE(TEXT, 'abc') = 0) THEN NULL ELSE TEXT END",
                        (lob, value) -> "(DBMS_LOB.COMPARE(" + lob + ", " + value + ") = 0)"),
                new Case(DerbyPlatform::new, "CAST(TEXT AS VARCHAR(32672))", "LENGTH(TEXT)", "UCASE(TEXT)",
                        "CASE  WHEN " + derbyEqual("TEXT", "'abc'") + " THEN NULL ELSE TEXT END",
                        JPQLCastTypeTest::derbyEqual),
                new Case(DB2Platform::new, "TEXT", "LENGTH(TEXT)", "UCASE(TEXT)",
                        "NULLIF(TEXT, 'abc')", (lob, value) -> "(" + lob + " = " + value + ")"));
        for (Case c : cases) {
            String text = c.text();
            // = compares the whole value, as the condition of NULLIF does
            String equal = c.nullIf().startsWith("CASE  WHEN ")
                    ? c.nullIf().substring("CASE  WHEN ".length(), c.nullIf().indexOf(" THEN NULL"))
                    : "(" + text + " = 'abc')";
            // a function receives the whole value
            assertQuery(c.platform(), "SELECT i.id FROM Item i WHERE LENGTH(CAST(i.text AS STRING)) = 5",
                    "SELECT ID FROM ITEM WHERE (" + c.length() + " = 5)");
            assertQuery(c.platform(), "SELECT i.id FROM Item i WHERE UPPER(CAST(i.text AS STRING)) = 'ABC'",
                    "SELECT ID FROM ITEM WHERE (" + c.upper() + " = 'ABC')");
            // parentheses
            assertQuery(c.platform(), "SELECT i.id FROM Item i WHERE CAST((i.text) AS STRING) = 'abc'",
                    "SELECT ID FROM ITEM WHERE " + equal);
            assertQuery(c.platform(), "SELECT i.id FROM Item i WHERE (CAST(i.text AS STRING)) = 'abc'",
                    "SELECT ID FROM ITEM WHERE " + equal);
            // NULLIF returns the whole value, unless it is compared itself
            assertQuery(c.platform(), "SELECT NULLIF(CAST(i.text AS STRING), 'abc') FROM Item i",
                    "SELECT " + c.nullIf() + " FROM ITEM");
            assertQuery(c.platform(), "SELECT i.id FROM Item i WHERE NULLIF(CAST(i.text AS STRING), 'abc') IS NULL",
                    "SELECT ID FROM ITEM WHERE (" + c.nullIf() + " IS NULL)");
            // a compared NULLIF is compared whole with =, and as the NULLIF of the cast field otherwise
            assertQuery(c.platform(), "SELECT i.id FROM Item i WHERE NULLIF(CAST(i.text AS STRING), 'abc') = 'abcd'",
                    "SELECT ID FROM ITEM WHERE " + c.equal().apply(text.equals("TEXT") ? "NULLIF(TEXT, 'abc')" : c.nullIf(), "'abcd'"));
            assertQuery(c.platform(), "SELECT i.id FROM Item i WHERE NULLIF(CAST(i.text AS STRING), 'abc') > 'abcd'",
                    "SELECT ID FROM ITEM WHERE (NULLIF(" + text + ", 'abc') > 'abcd')");
            assertQuery(c.platform(), "SELECT NULLIF('abc', CAST(i.text AS STRING)) FROM Item i",
                    "SELECT NULLIF('abc', " + text + ") FROM ITEM");
            // CASE
            assertQuery(c.platform(), "SELECT CASE CAST(i.text AS STRING) WHEN 'abc' THEN 1 ELSE 0 END FROM Item i",
                    "SELECT CASE " + text + " WHEN 'abc' THEN 1 ELSE 0 END FROM ITEM");
            assertQuery(c.platform(), "SELECT CASE WHEN CAST(i.text AS STRING) = 'abc' THEN 1 ELSE 0 END FROM Item i",
                    "SELECT CASE  WHEN " + equal + " THEN 1 ELSE 0 END FROM ITEM");
            // ORDER BY, GROUP BY and DISTINCT
            assertQuery(c.platform(), "SELECT i.id FROM Item i ORDER BY CAST(i.text AS STRING) DESC",
                    "SELECT ID FROM ITEM ORDER BY " + text + " DESC");
            assertQuery(c.platform(), "SELECT CAST(i.text AS STRING) AS t FROM Item i ORDER BY t",
                    "SELECT TEXT FROM ITEM ORDER BY " + text);
            assertQuery(c.platform(), "SELECT CAST(i.text AS STRING), COUNT(i) FROM Item i GROUP BY CAST(i.text AS STRING)",
                    "SELECT " + text + ", COUNT(ID) FROM ITEM GROUP BY " + text);
            assertQuery(c.platform(), "SELECT DISTINCT CAST(i.text AS STRING) FROM Item i",
                    "SELECT DISTINCT " + text + " FROM ITEM");
            // subqueries
            assertQuery(c.platform(), "SELECT i.id FROM Item i WHERE i.code IN (SELECT CAST(j.text AS STRING) FROM Item j)",
                    "SELECT t0.ID FROM ITEM t0 WHERE t0.CODE IN (SELECT t1.TEXT FROM ITEM t1)");
            assertQuery(c.platform(), "SELECT i.id FROM Item i WHERE EXISTS (SELECT j FROM Item j WHERE CAST(j.text AS STRING) = 'abc')",
                    "SELECT t0.ID FROM ITEM t0 WHERE EXISTS (SELECT 1 FROM ITEM t1 WHERE " + equal.replace("TEXT", "t1.TEXT") + ")");
            // a projection is returned whole
            assertQuery(c.platform(), "SELECT CAST(i.text AS STRING) FROM Item i", "SELECT TEXT FROM ITEM");
        }
    }

    @Test
    public void testDB2() {
        assertCastTypes(DB2Platform::new, "VARCHAR(32672)", "INTEGER", "BIGINT", "FLOAT", "DOUBLE");
    }

    @Test
    public void testDerby() {
        assertCastTypes(DerbyPlatform::new, "VARCHAR(32672)", "INTEGER", "BIGINT", "FLOAT", "DOUBLE");
    }

    /**
     * Derby cannot CAST a number to VARCHAR, or a floating point number to CHAR, so a number cast
     * to STRING is printed as RTRIM(CHAR(value)); a string is not cast, and any other value is
     * cast to VARCHAR(32672).
     */
    @Test
    public void testDerbyString() {
        Map<String, String> expected = new LinkedHashMap<>();
        expected.put("CAST(i.id AS STRING)", "RTRIM(CHAR(ID))");
        expected.put("CAST(i.total AS string)", "RTRIM(CHAR(TOTAL))");
        expected.put("CAST(i.ratio AS String)", "RTRIM(CHAR(RATIO))");
        expected.put("CAST(i.amount AS STRING)", "RTRIM(CHAR(AMOUNT))");
        expected.put("CAST(i.code AS STRING)", "CODE");
        expected.put("CAST(i.created AS STRING)", "CAST(CREATED AS VARCHAR(32672))");
        expected.put("CAST(CAST(i.code AS INTEGER) AS STRING)", "RTRIM(CHAR(CAST(CODE AS INTEGER)))");
        expected.put("CAST(CAST(i.code AS DOUBLE) AS STRING)", "RTRIM(CHAR(DOUBLE(CODE)))");
        // an enum is cast by its column: an ordinal is a number
        expected.put("CAST(i.status AS STRING)", "RTRIM(CHAR(STATUS))");
        expected.put("CAST(i.statusName AS STRING)", "CAST(STATUS_NAME AS VARCHAR(32672))");
        assertSql(DerbyPlatform::new, expected);
    }

    /**
     * Derby cannot CAST a character string to a floating point number, so it is printed as
     * DOUBLE(value), cast to FLOAT for FLOAT; a number is still cast.
     */
    @Test
    public void testDerbyFloatingPoint() {
        Map<String, String> expected = new LinkedHashMap<>();
        expected.put("CAST(i.code AS DOUBLE)", "DOUBLE(CODE)");
        expected.put("CAST(i.code AS double)", "DOUBLE(CODE)");
        expected.put("CAST(i.code AS FLOAT)", "CAST(DOUBLE(CODE) AS FLOAT)");
        expected.put("CAST(i.code AS INTEGER)", "CAST(CODE AS INTEGER)");
        expected.put("CAST(i.code AS LONG)", "CAST(CODE AS BIGINT)");
        expected.put("CAST(i.id AS DOUBLE)", "CAST(ID AS DOUBLE)");
        expected.put("CAST(i.ratio AS FLOAT)", "CAST(RATIO AS FLOAT)");
        expected.put("CAST(CAST(i.id AS STRING) AS DOUBLE)", "DOUBLE(RTRIM(CHAR(ID)))");
        assertSql(DerbyPlatform::new, expected);
    }

    /**
     * A CAST(value AS CHAR) has the connection collation, which conflicts with a column of another
     * collation, so MySQL casts to STRING with CONCAT(value); a binary value is cast to CHAR, and
     * a string field is not cast.
     */
    @Test
    public void testMySQLString() {
        Map<String, String> expected = new LinkedHashMap<>();
        expected.put("CAST(i.id AS STRING)", "CONCAT(ID)");
        expected.put("CAST(i.ratio AS string)", "CONCAT(RATIO)");
        expected.put("CAST(i.code AS String)", "CONCAT(CODE)");
        expected.put("CAST('6' AS STRING)", "CONCAT('6')");
        expected.put("CAST(i.created AS STRING)", "CONCAT(CREATED)");
        expected.put("CAST(i.data AS STRING)", "CAST(DATA AS CHAR)");
        expected.put("CAST(CAST(i.code AS INTEGER) AS STRING)", "CONCAT(CAST(CODE AS SIGNED))");
        // MariaDB returns a binary string from CONCAT(?) if the parameter is NULL
        expected.put("CAST(:value AS STRING)", "CONCAT(?, '')");
        assertSql(MySQLPlatform::new, expected);
        assertSql(MariaDBPlatform::new, expected);
    }

    /** The inner CAST of a nested CAST has the Java type of its target. */
    @Test
    public void testNestedCast() {
        Map<String, String> expected = new LinkedHashMap<>();
        expected.put("CAST(CAST(i.code AS INTEGER) AS STRING)", "CAST(CAST(CODE AS INTEGER) AS VARCHAR)");
        expected.put("CAST(CAST(i.ratio AS STRING) AS DOUBLE)", "CAST(CAST(RATIO AS VARCHAR) AS DOUBLE PRECISION)");
        assertSql(PostgreSQLPlatform::new, expected);
    }

    @Test
    public void testPostgreSQL() {
        assertCastTypes(PostgreSQLPlatform::new, "VARCHAR", "INTEGER", "BIGINT", "FLOAT", "DOUBLE PRECISION");
    }

    @Test
    public void testOracle() {
        assertCastTypes(OraclePlatform::new, "VARCHAR2(4000)", "INTEGER", "NUMBER(19)", "FLOAT", "BINARY_DOUBLE");
        assertCastTypes(Oracle23Platform::new, "VARCHAR2(4000)", "INTEGER", "NUMBER(19)", "FLOAT", "BINARY_DOUBLE");
    }

    /** Where MAX_STRING_SIZE is EXTENDED a VARCHAR2 holds 32767 bytes, so STRING is VARCHAR2(32767). */
    @Test
    public void testOracleExtendedStringSize() {
        Supplier<OraclePlatform> extended = () -> {
            OraclePlatform platform = new OraclePlatform();
            platform.setSupportsExtendedStringSize(true);
            return platform;
        };
        assertCastTypes(extended, "VARCHAR2(32767)", "INTEGER", "NUMBER(19)", "FLOAT", "BINARY_DOUBLE");
    }

    /**
     * The first connection finds out whether MAX_STRING_SIZE is EXTENDED: a CAST to VARCHAR2(4001)
     * fails with ORA-00910 where it is STANDARD. Later connections do not ask again.
     */
    @Test
    public void testOracleExtendedStringSizeProbe() {
        int[] probes = new int[1];
        OraclePlatform standard = new OraclePlatform();
        standard.initializeExtendedStringSize(connection(probes, STANDARD));
        standard.initializeExtendedStringSize(connection(probes, EXTENDED));
        Assert.assertEquals(1, probes[0]);
        Assert.assertFalse(standard.supportsExtendedStringSize());
        Assert.assertEquals("VARCHAR2(4000)", standard.getJPQLCastType("STRING"));

        OraclePlatform extended = new OraclePlatform();
        extended.initializeExtendedStringSize(connection(probes, EXTENDED));
        Assert.assertEquals(2, probes[0]);
        Assert.assertTrue(extended.supportsExtendedStringSize());
        Assert.assertEquals("VARCHAR2(32767)", extended.getJPQLCastType("string"));

        Assert.assertFalse(new OraclePlatform().supportsExtendedStringSize());
    }

    /**
     * Any failure other than ORA-00910, such as a broken connection, leaves the result unknown:
     * STRING is VARCHAR2(4000) meanwhile, and the next connection checks again.
     */
    @Test
    public void testOracleExtendedStringSizeProbeAfterFailure() {
        int[] probes = new int[1];
        OraclePlatform platform = new OraclePlatform();
        platform.initializeExtendedStringSize(connection(probes, BROKEN));
        Assert.assertEquals(1, probes[0]);
        Assert.assertFalse(platform.supportsExtendedStringSize());
        Assert.assertEquals("VARCHAR2(4000)", platform.getJPQLCastType("STRING"));

        platform.initializeExtendedStringSize(connection(probes, EXTENDED));
        Assert.assertEquals(2, probes[0]);
        Assert.assertTrue(platform.supportsExtendedStringSize());
        Assert.assertEquals("VARCHAR2(32767)", platform.getJPQLCastType("STRING"));

        platform.initializeExtendedStringSize(connection(probes, BROKEN));
        Assert.assertEquals(2, probes[0]);
        Assert.assertTrue(platform.supportsExtendedStringSize());
    }

    /**
     * Oracle Database 11g has no EXTENDED size, so it is not checked; and a result set before the
     * first connection, such as by a session customizer, is not checked either.
     */
    @Test
    public void testOracleExtendedStringSizeNotChecked() {
        int[] probes = new int[1];
        OraclePlatform oracle11 = new OraclePlatform();
        oracle11.initializeExtendedStringSize(connection(probes, EXTENDED, 11));
        Assert.assertEquals(0, probes[0]);
        Assert.assertFalse(oracle11.supportsExtendedStringSize());
        Assert.assertEquals("VARCHAR2(4000)", oracle11.getJPQLCastType("STRING"));

        OraclePlatform set = new OraclePlatform();
        set.setSupportsExtendedStringSize(true);
        set.initializeExtendedStringSize(connection(probes, STANDARD));
        Assert.assertEquals(0, probes[0]);
        Assert.assertTrue(set.supportsExtendedStringSize());

        OraclePlatform oracle12 = new OraclePlatform();
        oracle12.initializeExtendedStringSize(connection(probes, EXTENDED, 12));
        Assert.assertEquals(1, probes[0]);
        Assert.assertTrue(oracle12.supportsExtendedStringSize());
    }

    private static final int STANDARD = 0;
    private static final int EXTENDED = 1;
    private static final int BROKEN = 2;

    /**
     * A connection whose CAST(NULL AS VARCHAR2(4001)) query succeeds (EXTENDED), fails with
     * ORA-00910 (STANDARD) or fails because the connection was closed (BROKEN).
     */
    private static Connection connection(int[] probes, int mode) {
        return connection(probes, mode, 19);
    }

    /** As {@link #connection(int[], int)}, to an Oracle Database of the given major version. */
    private static Connection connection(int[] probes, int mode, int majorVersion) {
        DatabaseMetaData metaData = (DatabaseMetaData) Proxy.newProxyInstance(JPQLCastTypeTest.class.getClassLoader(),
                new Class<?>[] {DatabaseMetaData.class},
                (proxy, method, args) -> method.getName().equals("getDatabaseMajorVersion") ? majorVersion : null);
        ResultSet result = (ResultSet) Proxy.newProxyInstance(JPQLCastTypeTest.class.getClassLoader(),
                new Class<?>[] {ResultSet.class}, (proxy, method, args) -> null);
        PreparedStatement statement = (PreparedStatement) Proxy.newProxyInstance(JPQLCastTypeTest.class.getClassLoader(),
                new Class<?>[] {PreparedStatement.class}, (proxy, method, args) -> {
                    if (method.getName().equals("executeQuery")) {
                        if (mode == STANDARD) {
                            throw new SQLException("ORA-00910: specified length too long for its datatype", "42000", 910);
                        }
                        if (mode == BROKEN) {
                            throw new SQLException("ORA-17008: Closed connection", "08003", 17008);
                        }
                        return result;
                    }
                    return null;
                });
        return (Connection) Proxy.newProxyInstance(JPQLCastTypeTest.class.getClassLoader(),
                new Class<?>[] {Connection.class}, (proxy, method, args) -> {
                    if (method.getName().equals("getMetaData")) {
                        return metaData;
                    }
                    if (method.getName().equals("prepareStatement")) {
                        probes[0]++;
                        Assert.assertEquals("SELECT CAST(NULL AS VARCHAR2(4001)) FROM DUAL", args[0]);
                        return statement;
                    }
                    return null;
                });
    }

    @Test
    public void testSQLServer() {
        assertCastTypes(SQLServerPlatform::new, "NVARCHAR(MAX)", "INTEGER", "BIGINT", "FLOAT", "FLOAT");
    }

    @Test
    public void testMySQL() {
        assertCastTypes(MySQLPlatform::new, "CHAR", "SIGNED", "SIGNED", "FLOAT", "DOUBLE");
        assertCastTypes(MariaDBPlatform::new, "CHAR", "SIGNED", "SIGNED", "FLOAT", "DOUBLE");
    }

    @Test
    public void testOtherTypesArePrintedAsWritten() {
        for (Supplier<DatabasePlatform> platform : List.<Supplier<DatabasePlatform>>of(
                PostgreSQLPlatform::new, OraclePlatform::new, SQLServerPlatform::new, MySQLPlatform::new)) {
            for (String type : List.of("VARCHAR(20)", "DECIMAL(10,2)", "TIMESTAMP")) {
                Assert.assertEquals(type, platform.get().getJPQLCastType(type));
                assertTranslation(platform.get(), type, type);
            }
        }
    }

    /**
     * Checks the platform mapping and the SQL generated from JPQL for each portable target,
     * in upper, lower and mixed case, in both the SELECT and the WHERE clause.
     */
    private static void assertCastTypes(Supplier<? extends DatabasePlatform> platform, String... expected) {
        Map<String, String> types = new LinkedHashMap<>();
        for (int index = 0; index < TARGETS.size(); index++) {
            types.put(TARGETS.get(index), expected[index]);
        }
        types.forEach((target, databaseType) -> {
            String mixed = target.charAt(0) + target.substring(1).toLowerCase();
            for (String written : List.of(target, target.toLowerCase(), mixed)) {
                Assert.assertEquals(written, databaseType, platform.get().getJPQLCastType(written));
                // Derby and MySQL build some casts from the value's type, see testDerbyString,
                // testDerbyFloatingPoint and testMySQLString
                if (!(platform.get() instanceof DerbyPlatform && !target.equals("INTEGER") && !target.equals("LONG"))
                        && !(platform.get() instanceof MySQLPlatform && target.equals("STRING"))) {
                    assertTranslation(platform.get(), written, databaseType);
                }
            }
        });
    }

    /**
     * Checks the SQL generated for each JPQL select item, used in both the SELECT and the WHERE clause.
     */
    private static void assertSql(Supplier<? extends DatabasePlatform> platform, Map<String, String> expected) {
        expected.forEach((jpql, sql) -> {
            DatabaseSessionImpl session = session(platform.get());
            DatabaseQuery query = new HermesParser().buildQuery("SELECT " + jpql + " FROM Item i WHERE "
                    + jpql + " IS NOT NULL", session);
            query.prepareCall(session, new DatabaseRecord());
            String generated = query.getCall().getSQLString();
            Assert.assertEquals(jpql, "SELECT " + sql + " FROM ITEM WHERE (" + sql + " IS NOT NULL)", generated);
        });
    }

    private static void assertQuery(Supplier<? extends DatabasePlatform> platform, String jpql, String sql) {
        DatabaseSessionImpl session = session(platform.get());
        DatabaseQuery query = new HermesParser().buildQuery(jpql, session);
        query.prepareCall(session, new DatabaseRecord());
        Assert.assertEquals(platform.get().getClass().getSimpleName() + ": " + jpql, sql, query.getCall().getSQLString());
    }

    private static void assertTranslation(DatabasePlatform platform, String written, String databaseType) {
        DatabaseSessionImpl session = session(platform);
        DatabaseQuery query = new HermesParser().buildQuery("SELECT CAST(i.id AS " + written
                + ") FROM Item i WHERE CAST(i.total AS " + written + ") IS NOT NULL", session);
        query.prepareCall(session, new DatabaseRecord());
        String sql = query.getCall().getSQLString();
        String cast = " AS " + databaseType + ")";
        int select = sql.indexOf(cast);
        Assert.assertTrue(platform.getClass().getSimpleName() + ": " + sql, select > 0);
        Assert.assertTrue(platform.getClass().getSimpleName() + ": " + sql,
                sql.indexOf(cast, select + cast.length()) > sql.indexOf(" WHERE "));
    }

    private static DatabaseSessionImpl session(DatabasePlatform platform) {
        platform.setShouldBindAllParameters(false);
        platform.setShouldBindLiterals(false);
        DatabaseSessionImpl session = new DatabaseSessionImpl(new DatabaseLogin(platform));
        RelationalDescriptor descriptor = new RelationalDescriptor();
        descriptor.setJavaClass(Item.class);
        descriptor.setAlias("Item");
        descriptor.addTableName("ITEM");
        descriptor.addPrimaryKeyFieldName("ITEM.ID");
        descriptor.addDirectMapping("id", "ITEM.ID");
        descriptor.addDirectMapping("code", "ITEM.CODE");
        descriptor.addDirectMapping("total", "ITEM.TOTAL");
        descriptor.addDirectMapping("ratio", "ITEM.RATIO");
        descriptor.addDirectMapping("amount", "ITEM.AMOUNT");
        descriptor.addDirectMapping("created", "ITEM.CREATED");
        descriptor.addDirectMapping("data", "ITEM.DATA");
        // an @Lob String
        ((DirectToFieldMapping) descriptor.addDirectMapping("text", "ITEM.TEXT")).setFieldClassification(Clob.class);
        // an enum by its ordinal and by its name
        DirectToFieldMapping status = (DirectToFieldMapping) descriptor.addDirectMapping("status", "ITEM.STATUS");
        status.setConverter(new EnumTypeConverter(status, Status.class, true));
        DirectToFieldMapping statusName = (DirectToFieldMapping) descriptor.addDirectMapping("statusName", "ITEM.STATUS_NAME");
        statusName.setConverter(new EnumTypeConverter(statusName, Status.class, false));
        session.addDescriptor(descriptor);
        session.initializeDescriptors();
        return session;
    }

    public static class Item {
        public Integer id;
        public String code;
        public Long total;
        public Double ratio;
        public BigDecimal amount;
        public Date created;
        public byte[] data;
        public String text;
        public Status status;
        public Status statusName;

        public Item() {
        }
    }

    public enum Status { OPEN, CLOSED }

    /**
     * The Derby comparison of the whole CLOB {@code lob} with {@code value}, see
     * {@link DerbyPlatform#buildJPQLLobComparison}.
     */
    private static String derbyEqual(String lob, String value) {
        return "((LENGTH(" + lob + ") = LENGTH(CAST(" + value + " AS CLOB))) AND (LOCATE(CAST("
                + value + " AS CLOB), " + lob + ") = 1))";
    }
}
