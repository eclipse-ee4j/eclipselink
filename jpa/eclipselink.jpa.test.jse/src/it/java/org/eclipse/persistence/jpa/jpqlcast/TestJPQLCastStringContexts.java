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
//     12/07/2026-5.0 Doug Clarke
//       - 2776: CAST to STRING of each kind of value in functions, conditions, ordering, grouping and subqueries,
//         developed with assistance from Claude Code (Anthropic), per the Eclipse Foundation generative AI policy.
//     12/08/2026-5.0 Doug Clarke
//       - 2776: =, <>, IN, NOT IN, LIKE and NOT LIKE of a long CLOB are exact on Derby and Oracle too,
//         developed with assistance from Claude Code (Anthropic), per the Eclipse Foundation generative AI policy.
package org.eclipse.persistence.jpa.jpqlcast;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Query;

import java.sql.Clob;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

import org.eclipse.persistence.internal.databaseaccess.DatabasePlatform;
import org.eclipse.persistence.jpa.JpaHelper;
import org.eclipse.persistence.jpa.jpqlcast.model.CastValue;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.platform.database.DerbyPlatform;
import org.eclipse.persistence.platform.database.OraclePlatform;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertTrue;

/**
 * Issue 2776: {@code CAST(x AS STRING)} of a character string, a short and a long {@code CLOB},
 * an integer and a floating point number, inside functions, conditions, {@code CASE},
 * {@code NULLIF}, {@code ORDER BY}, {@code GROUP BY}, aggregates and subqueries.
 * <p>
 * Each query must return what the same expression computes in Java from the value of
 * {@code SELECT CAST(x AS STRING)}, or fail, or return the same, as the query without the {@code CAST}.
 * The only other outcome allowed is the documented limit of a {@code CLOB} longer than the
 * {@code STRING} type of Derby and Oracle where it is ordered, grouped or compared with {@code <},
 * {@code >}, {@code BETWEEN} or a simple {@code CASE} (issue 3111). {@code =}, {@code <>},
 * {@code IN}, {@code NOT IN}, {@code LIKE}, {@code NOT LIKE} and {@code NULLIF} must be exact
 * there too. The outcome of every query is printed, one line each, starting with {@code CAST-CONTEXT}.
 */
@RunWith(EmfRunner.class)
public class TestJPQLCastStringContexts {

    private static final String LONG_VALUE = "b" + "x".repeat(32999);

    @Emf(name = "jpql-cast-contexts", createTables = DDLGen.DROP_CREATE, classes = {CastValue.class})
    private EntityManagerFactory emf;

    private record Source(String name, String field, List<Integer> ids) {
    }

    /**
     * A query with {@code $X} for {@code CAST(t.field AS STRING)}, {@code $Y} for
     * {@code CAST(u.field AS STRING)} and {@code $F} for the rows of the source; and the result
     * it must return, from the values of the rows in id order. {@code compared}: the database
     * compares the sized {@code STRING} value of a {@code CLOB} on Derby and Oracle, so a longer
     * one may hit the documented limit.
     */
    private record Context(String name, boolean compared, String jpql, Function<List<Row>, List<Object>> expected) {
    }

    /** A row of the source: its id, its text column and the value of the source cast to STRING. */
    private record Row(int id, String text, String value) {
    }

    @Test
    public void testStringContexts() {
        emf.runInTransaction(em -> {
            em.createQuery("delete from CastValue").executeUpdate();
            em.persist(new CastValue(1, "abc", "abc", 7, 2.5));
            em.persist(new CastValue(2, "abcd", LONG_VALUE, 12, 0.125));
            em.persist(new CastValue(3, null, null, null, null));
            em.persist(new CastValue(4, "b", "abcd", 30, 10.5));
        });
        emf.getCache().evictAll();

        DatabasePlatform platform = JpaHelper.getDatabaseSession(emf).getPlatform();
        boolean sizedLobCast = platform instanceof OraclePlatform || platform instanceof DerbyPlatform;
        List<Source> sources = List.of(
                new Source("String", "text", List.of(1, 2, 3, 4)),
                new Source("short @Lob", "lob", List.of(1, 3, 4)),
                new Source("33,000-char @Lob", "lob", List.of(2, 3)),
                new Source("Integer", "number", List.of(1, 2, 3, 4)),
                new Source("Double", "ratio", List.of(1, 2, 3, 4)));
        Map<Integer, String> texts = Map.of(1, "abc", 2, "abcd", 4, "b");

        List<String> failures = new ArrayList<>();
        List<String> limits = new ArrayList<>();
        try (EntityManager em = emf.createEntityManager()) {
            for (Source source : sources) {
                String in = source.ids().toString().replace('[', '(').replace(']', ')');
                List<Row> rows = new ArrayList<>();
                try {
                    List<?> values = em.createQuery("SELECT t.id, CAST(t." + source.field() + " AS STRING) FROM CastValue t"
                            + " WHERE t.id IN " + in + " ORDER BY t.id").getResultList();
                    for (Object value : values) {
                        Object[] row = (Object[]) value;
                        int id = ((Number) row[0]).intValue();
                        rows.add(new Row(id, texts.get(id), text(row[1])));
                    }
                } catch (RuntimeException e) {
                    failures.add(source.name() + " | SELECT CAST | " + rootCause(e));
                    continue;
                }
                for (Context context : contexts()) {
                    String jpql = context.jpql().replace("$X", "CAST(t." + source.field() + " AS STRING)")
                            .replace("$Y", "CAST(u." + source.field() + " AS STRING)").replace("$F", "t.id IN " + in);
                    String uncast = context.jpql().replace("$X", "t." + source.field())
                            .replace("$Y", "u." + source.field()).replace("$F", "t.id IN " + in);
                    List<Object> expected = context.expected().apply(rows);
                    String outcome;
                    String detail;
                    try {
                        List<Object> actual = run(em, jpql, rows);
                        if (expected.equals(actual)) {
                            outcome = "OK";
                            detail = "";
                        } else {
                            detail = "expected " + abbreviate(expected) + " but was " + abbreviate(actual);
                            List<Object> uncastResult;
                            try {
                                uncastResult = run(em, uncast, rows);
                            } catch (RuntimeException uncastException) {
                                uncastResult = null;
                            }
                            // The same wrong result without the CAST is not a fault of the CAST
                            outcome = actual.equals(uncastResult) ? "SAME RESULT AS WITHOUT CAST" : "WRONG";
                        }
                    } catch (RuntimeException e) {
                        String error = rootCause(e);
                        String uncastError;
                        try {
                            run(em, uncast, rows);
                            uncastError = null;
                        } catch (RuntimeException uncastException) {
                            uncastError = rootCause(uncastException);
                        }
                        if (errorCode(error).equals(errorCode(uncastError))) {
                            outcome = "SAME ERROR AS WITHOUT CAST";
                        } else {
                            outcome = "ERROR";
                        }
                        detail = error + (uncastError == null ? " (works without CAST)" : " (without CAST: " + uncastError + ")");
                    }
                    if (!outcome.equals("OK") && !outcome.startsWith("SAME")) {
                        if (sizedLobCast && source.name().startsWith("33,000") && context.compared()) {
                            outcome = "LIMIT (#3111) " + outcome;
                            limits.add(source.name() + " | " + context.name() + " | " + detail);
                        } else {
                            failures.add(source.name() + " | " + context.name() + " | " + outcome + " | " + detail);
                        }
                    }
                    System.out.println("CAST-CONTEXT " + platform.getClass().getSimpleName() + " | " + source.name()
                            + " | " + context.name() + " | " + outcome + (detail.isEmpty() ? "" : " | " + detail));
                }
            }
        } finally {
            emf.runInTransaction(em -> em.createQuery("delete from CastValue").executeUpdate());
        }
        assertTrue(String.join("\n", failures), failures.isEmpty());
    }

    private static List<Context> contexts() {
        List<Context> contexts = new ArrayList<>();
        // functions receive the whole value
        contexts.add(perRow("LENGTH", false, "LENGTH($X)", value -> value.length()));
        contexts.add(perRow("UPPER", false, "UPPER($X)", value -> value.toUpperCase(Locale.ROOT)));
        contexts.add(perRow("LOWER", false, "LOWER($X)", value -> value.toLowerCase(Locale.ROOT)));
        contexts.add(perRow("TRIM", false, "TRIM($X)", String::trim));
        contexts.add(perRow("SUBSTRING", false, "SUBSTRING($X, 1, 2)", value -> value.substring(0, Math.min(2, value.length()))));
        contexts.add(perRow("CONCAT", false, "CONCAT($X, '!')", value -> value + "!"));
        contexts.add(new Context("COALESCE", false, "SELECT COALESCE($X, 'z') FROM CastValue t WHERE $F ORDER BY t.id",
                rows -> map(rows, row -> row.value() == null ? "z" : row.value())));
        contexts.add(new Context("NULLIF", false, "SELECT NULLIF($X, 'abc') FROM CastValue t WHERE $F ORDER BY t.id",
                rows -> map(rows, row -> "abc".equals(row.value()) ? null : row.value())));
        contexts.add(new Context("simple CASE", true, "SELECT CASE $X WHEN 'abc' THEN 1 ELSE 0 END FROM CastValue t WHERE $F ORDER BY t.id",
                rows -> map(rows, row -> "abc".equals(row.value()) ? 1 : 0)));
        contexts.add(new Context("searched CASE", false, "SELECT CASE WHEN $X = 'abc' THEN 1 ELSE 0 END FROM CastValue t WHERE $F ORDER BY t.id",
                rows -> map(rows, row -> "abc".equals(row.value()) ? 1 : 0)));
        // conditions
        // =, <>, IN, NOT IN, LIKE and NOT LIKE compare the whole value on every database
        contexts.add(ids("= 'abc'", false, "$X = 'abc'", value -> value.equals("abc")));
        contexts.add(ids("<> 'abc'", false, "$X <> 'abc'", value -> !value.equals("abc")));
        contexts.add(ids("LIKE", false, "$X LIKE 'a%'", value -> value.startsWith("a")));
        contexts.add(ids("NOT LIKE", false, "$X NOT LIKE '%x'", value -> !value.endsWith("x")));
        contexts.add(ids("IN", false, "$X IN ('abc', '7')", value -> value.equals("abc") || value.equals("7")));
        contexts.add(ids("NOT IN", false, "$X NOT IN ('abc', '7')", value -> !value.equals("abc") && !value.equals("7")));
        contexts.add(ids("BETWEEN", true, "$X BETWEEN 'a' AND 'b'", value -> value.compareTo("a") >= 0 && value.compareTo("b") <= 0));
        contexts.add(new Context("LENGTH() = n", false, "SELECT t.id FROM CastValue t WHERE $F AND LENGTH($X) = :n ORDER BY t.id",
                rows -> {
                    int longest = rows.stream().filter(row -> row.value() != null).mapToInt(row -> row.value().length()).max().orElse(0);
                    return map(rows.stream().filter(row -> row.value() != null && row.value().length() == longest).toList(), Row::id);
                }));
        // ordering, grouping and aggregates
        contexts.add(new Context("ORDER BY", true, "SELECT t.id FROM CastValue t WHERE $F AND $X IS NOT NULL ORDER BY $X, t.id",
                rows -> map(rows.stream().filter(row -> row.value() != null)
                        .sorted(Comparator.comparing(Row::value)).toList(), Row::id)));
        contexts.add(new Context("GROUP BY / HAVING", true, "SELECT $X, COUNT(t) FROM CastValue t WHERE $F GROUP BY $X HAVING COUNT(t) > 0",
                rows -> map(sortedValues(rows), value -> List.of(value == null ? "<null>" : value, 1))));
        contexts.add(new Context("DISTINCT", true, "SELECT DISTINCT $X FROM CastValue t WHERE $F",
                rows -> map(sortedValues(rows), value -> value == null ? "<null>" : value)));
        contexts.add(new Context("MIN / MAX", false, "SELECT MIN($X), MAX($X) FROM CastValue t WHERE $F",
                rows -> {
                    List<String> values = rows.stream().map(Row::value).filter(Objects::nonNull).sorted().toList();
                    return List.of(List.of(values.get(0), values.get(values.size() - 1)));
                }));
        // subqueries
        contexts.add(new Context("subquery SELECT", false,
                "SELECT t.id FROM CastValue t WHERE $F AND t.text IN (SELECT $Y FROM CastValue u WHERE u.id = t.id) ORDER BY t.id",
                rows -> map(rows.stream().filter(row -> row.value() != null && row.value().equals(row.text())).toList(), Row::id)));
        contexts.add(new Context("EXISTS", false,
                "SELECT t.id FROM CastValue t WHERE $F AND EXISTS (SELECT u.id FROM CastValue u WHERE u.id = t.id AND $Y = 'abc') ORDER BY t.id",
                rows -> map(rows.stream().filter(row -> "abc".equals(row.value())).toList(), Row::id)));
        return contexts;
    }

    private static Context perRow(String name, boolean compared, String expression, Function<String, Object> function) {
        return new Context(name, compared, "SELECT " + expression + " FROM CastValue t WHERE $F ORDER BY t.id",
                rows -> map(rows, row -> row.value() == null ? null : function.apply(row.value())));
    }

    private static Context ids(String name, boolean compared, String condition, Function<String, Boolean> function) {
        return new Context(name, compared, "SELECT t.id FROM CastValue t WHERE $F AND " + condition + " ORDER BY t.id",
                rows -> map(rows.stream().filter(row -> row.value() != null && function.apply(row.value())).toList(), Row::id));
    }

    private static <T> List<Object> map(List<T> values, Function<T, Object> function) {
        List<Object> result = new ArrayList<>();
        for (T value : values) {
            result.add(function.apply(value));
        }
        return result;
    }

    private static List<String> sortedValues(List<Row> rows) {
        List<String> values = new ArrayList<>(rows.stream().map(Row::value).distinct().toList());
        values.sort(Comparator.nullsFirst(Comparator.naturalOrder()));
        return values;
    }

    /** Runs the query; a GROUP BY or DISTINCT result is sorted, as its order is not defined. */
    private static List<Object> run(EntityManager em, String jpql, List<Row> rows) {
        Query query = em.createQuery(jpql);
        if (jpql.contains(":n")) {
            query.setParameter("n", rows.stream().filter(row -> row.value() != null)
                    .mapToInt(row -> row.value().length()).max().orElse(0));
        }
        List<Object> result = new ArrayList<>();
        for (Object value : query.getResultList()) {
            result.add(value instanceof Object[] array ? normalize(Arrays.asList(array)) : normalizeValue(value));
        }
        if (jpql.contains("GROUP BY") || jpql.contains("DISTINCT")) {
            result.replaceAll(value -> value == null ? "<null>" : value);
            result.sort(Comparator.comparing(value -> String.valueOf(value instanceof List<?> list ? list.get(0) : value)));
            result.sort(Comparator.comparing(value -> !"<null>".equals(value instanceof List<?> list ? list.get(0) : value)));
        }
        return result;
    }

    private static List<Object> normalize(List<?> values) {
        List<Object> result = new ArrayList<>();
        for (Object value : values) {
            Object normalized = normalizeValue(value);
            result.add(normalized == null ? "<null>" : normalized);
        }
        return result;
    }

    /** An integral number as Integer and a CLOB as String, as databases return them differently. */
    private static Object normalizeValue(Object value) {
        if (value instanceof Number number && !(value instanceof Double) && !(value instanceof Float)) {
            return number.intValue();
        }
        return value instanceof Clob ? text(value) : value;
    }

    private static String text(Object value) {
        if (value instanceof Clob clob) {
            try {
                return clob.getSubString(1, (int) clob.length());
            } catch (SQLException e) {
                throw new IllegalStateException(e);
            }
        }
        return value == null ? null : value.toString();
    }

    private static String rootCause(Throwable e) {
        Throwable cause = e;
        while (cause.getCause() != null) {
            cause = cause.getCause();
        }
        String message = String.valueOf(cause.getMessage()).replace('\n', ' ');
        String code = cause instanceof SQLException sql ? sql.getSQLState() + "/" + sql.getErrorCode() + " " : "";
        return cause.getClass().getSimpleName() + " " + code + (message.length() > 160 ? message.substring(0, 160) + "..." : message);
    }

    /** The SQLState and vendor code of an error, or the error itself. */
    private static String errorCode(String error) {
        if (error == null) {
            return "none";
        }
        String[] words = error.split(" ");
        return words.length > 1 && words[1].contains("/") ? words[1] : error;
    }

    private static String abbreviate(List<?> values) {
        List<String> result = new ArrayList<>();
        for (Object value : values) {
            String text = String.valueOf(value);
            result.add(text.length() > 24 ? text.substring(0, 12) + "...(" + text.length() + " chars)" : text);
        }
        return result.toString();
    }
}
