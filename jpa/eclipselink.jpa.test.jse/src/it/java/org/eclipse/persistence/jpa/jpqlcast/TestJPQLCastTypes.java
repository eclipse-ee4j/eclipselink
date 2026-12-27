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
//       - 2776: conversion matrix with exact result types, STRING without truncation, one-sided MySQL comparison,
//         developed with assistance from Claude Code (Anthropic), per the Eclipse Foundation generative AI policy.
//     12/04/2026-5.0 Doug Clarke
//       - 2776: run the long STRING test on Oracle where MAX_STRING_SIZE is EXTENDED,
//         developed with assistance from Claude Code (Anthropic), per the Eclipse Foundation generative AI policy.
//     12/06/2026-5.0 Doug Clarke
//       - 2776: CAST to STRING keeps a CLOB and an Oracle NVARCHAR2 value whole, and compares a CLOB,
//         developed with assistance from Claude Code (Anthropic), per the Eclipse Foundation generative AI policy.
//     12/07/2026-5.0 Doug Clarke
//       - 2776: a CLOB cast to STRING in LENGTH, in parentheses, in NULLIF, CASE, ORDER BY and DISTINCT,
//         developed with assistance from Claude Code (Anthropic), per the Eclipse Foundation generative AI policy.
//     12/08/2026-5.0 Doug Clarke
//       - 2776: =, <>, IN, NOT IN and LIKE of a CLOB longer than the STRING type compare the whole value, run the
//         Db2-only skips on Db2 only (not on Derby),
//         developed with assistance from Claude Code (Anthropic), per the Eclipse Foundation generative AI policy.
//     12/08/2026-5.0 Doug Clarke
//       - 2776: bind the whole stored value, NOT IN with a null item, a compared NULLIF, two CLOBs, an ordinal enum,
//         developed with assistance from Claude Code (Anthropic), per the Eclipse Foundation generative AI policy.
//     12/08/2026-5.0 Doug Clarke
//       - 2776: bind a value longer than 32,767 bytes, ASCII and multi-byte, also on Oracle,
//         developed with assistance from Claude Code (Anthropic), per the Eclipse Foundation generative AI policy.
//     12/13/2026-5.0 Doug Clarke
//       - 3109: CAST to STRING with columns of another collation, on MySQL and MariaDB,
//         developed with assistance from Claude Code (Anthropic), per the Eclipse Foundation generative AI policy.
package org.eclipse.persistence.jpa.jpqlcast;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Query;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import org.eclipse.persistence.internal.databaseaccess.DatabasePlatform;
import org.eclipse.persistence.jpa.JpaHelper;
import org.eclipse.persistence.jpa.jpqlcast.model.CastCollation;
import org.eclipse.persistence.jpa.jpqlcast.model.CastLob;
import org.eclipse.persistence.jpa.jpqlcast.model.CastNationalText;
import org.eclipse.persistence.jpa.jpqlcast.model.CastStatus;
import org.eclipse.persistence.jpa.jpqlcast.model.CastText;
import org.eclipse.persistence.jpa.jpqlcast.model.Fraction;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.platform.database.DB2Platform;
import org.eclipse.persistence.platform.database.DerbyPlatform;
import org.eclipse.persistence.platform.database.MySQLPlatform;
import org.eclipse.persistence.platform.database.OraclePlatform;
import org.junit.After;
import org.junit.Assume;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * Issue 2776: JPQL CAST to the Jakarta Persistence portable targets STRING, INTEGER, LONG,
 * FLOAT and DOUBLE must run on every database, in the WHERE and the SELECT clause.
 */
@RunWith(EmfRunner.class)
public class TestJPQLCastTypes {

    @Emf(name = "jpql-cast-types", createTables = DDLGen.DROP_CREATE, classes = {Fraction.class})
    private EntityManagerFactory emf;

    /** Separate, as its table cannot be created on Oracle, see {@link CastText}. */
    @Emf(name = "jpql-cast-long-string", createTables = DDLGen.DROP_CREATE, classes = {CastText.class})
    private EntityManagerFactory textEmf;

    @Emf(name = "jpql-cast-lob", createTables = DDLGen.DROP_CREATE, classes = {CastLob.class})
    private EntityManagerFactory lobEmf;

    @Emf(name = "jpql-cast-status", createTables = DDLGen.DROP_CREATE, classes = {CastStatus.class})
    private EntityManagerFactory statusEmf;

    /** Its table is created by {@link #testStringTargetKeepsNationalCharacterValue()}, on Oracle only. */
    @Emf(name = "jpql-cast-national-text", createTables = DDLGen.NONE, classes = {CastNationalText.class})
    private EntityManagerFactory nationalEmf;

    /** Its table is created by {@link #testStringTargetKeepsCollation()}, on MySQL and MariaDB only. */
    @Emf(name = "jpql-cast-collation", createTables = DDLGen.NONE, classes = {CastCollation.class})
    private EntityManagerFactory collationEmf;

    @Before
    public void seed() {
        cleanup();
        emf.runInTransaction(em -> {
            em.persist(new Fraction(1, 3, 4, "3", 3.0));
            em.persist(new Fraction(2, 6, 4, "6", 6.0));
            em.persist(new Fraction(3, 9, 4, "9", 9.0));
        });
    }

    @After
    public void cleanup() {
        emf.runInTransaction(em -> em.createQuery("delete from CastFraction").executeUpdate());
        emf.getCache().evictAll();
    }

    /** The query from the issue: CAST(... AS Double) in a WHERE clause compared with a parameter. */
    @Test
    public void testCastAsDoubleInWhere() {
        try (EntityManager em = emf.createEntityManager()) {
            List<Fraction> results = em.createQuery(
                    "SELECT f FROM CastFraction f WHERE CAST(f.numerator AS Double) > :lo ORDER BY f.id", Fraction.class)
                    .setParameter("lo", 4.0)
                    .getResultList();
            assertEquals(List.of(2, 3), results.stream().map(f -> f.id).toList());
        }
    }

    @Test
    public void testNumericTargetsInWhere() {
        try (EntityManager em = emf.createEntityManager()) {
            for (String target : List.of("INTEGER", "LONG", "FLOAT", "DOUBLE", "integer", "long", "float", "double")) {
                Long count = em.createQuery("SELECT COUNT(f) FROM CastFraction f WHERE CAST(f.numerator AS "
                        + target + ") > 4", Long.class).getSingleResult();
                assertEquals(target, Long.valueOf(2), count);
            }
        }
    }

    @Test
    public void testNumericTargetsInSelect() {
        try (EntityManager em = emf.createEntityManager()) {
            for (String target : List.of("INTEGER", "LONG", "FLOAT", "DOUBLE")) {
                Object value = em.createQuery("SELECT CAST(f.numerator AS " + target
                        + ") FROM CastFraction f WHERE f.id = 2").getSingleResult();
                assertTrue(target + ": " + value, value instanceof Number);
                assertEquals(target, 6.0, ((Number) value).doubleValue(), 0.0);
            }
            Object half = em.createQuery("SELECT CAST(f.numerator AS DOUBLE) / f.denominator"
                    + " FROM CastFraction f WHERE f.id = 2").getSingleResult();
            assertEquals(1.5, ((Number) half).doubleValue(), 1e-9);
        }
    }

    @Test
    public void testStringTarget() {
        try (EntityManager em = emf.createEntityManager()) {
            Object value = em.createQuery("SELECT CAST(f.numerator AS STRING) FROM CastFraction f WHERE f.id = 2")
                    .getSingleResult();
            // no CHAR padding: Derby trims the CHAR it needs for numbers
            assertEquals("6", value);
            Object label = em.createQuery("SELECT CAST(f.label AS STRING) FROM CastFraction f WHERE f.id = 3")
                    .getSingleResult();
            assertEquals("9", label);
            Long literal = em.createQuery("SELECT COUNT(f) FROM CastFraction f WHERE CAST(f.numerator AS String) = '6'",
                    Long.class).getSingleResult();
            assertEquals(Long.valueOf(1), literal);
            // On MySQL a CAST(x AS CHAR) has the connection collation, and comparing it with a column of
            // another collation fails with error 1267 (illegal mix of collations)
            Long count = em.createQuery("SELECT COUNT(f) FROM CastFraction f WHERE CAST(f.numerator AS String) = f.label",
                    Long.class).getSingleResult();
            assertEquals(Long.valueOf(3), count);
            Long reversed = em.createQuery("SELECT COUNT(f) FROM CastFraction f WHERE f.label = CAST(f.numerator AS STRING)",
                    Long.class).getSingleResult();
            assertEquals(Long.valueOf(3), reversed);
            Long both = em.createQuery("SELECT COUNT(f) FROM CastFraction f"
                    + " WHERE CAST(f.numerator AS String) = CAST(f.label AS STRING)", Long.class).getSingleResult();
            assertEquals(Long.valueOf(3), both);
            Long typed = em.createQuery("SELECT COUNT(f) FROM CastFraction f WHERE CAST(f.label AS INTEGER) = f.numerator",
                    Long.class).getSingleResult();
            assertEquals(Long.valueOf(3), typed);
        }
    }

    /**
     * Each portable target from a string, an integer and a double field and from a nested CAST, in
     * the SELECT clause (the exact Java type and the value) and in the WHERE clause. The string
     * values are valid numbers, as Jakarta Persistence requires for a string to number conversion.
     */
    @Test
    public void testConversionMatrix() {
        Map<String, String> inputs = new LinkedHashMap<>();
        inputs.put("string field", "f.label");
        inputs.put("integer field", "f.numerator");
        inputs.put("double field", "f.amount");
        inputs.put("nested CAST of a string to INTEGER", "CAST(f.label AS INTEGER)");
        inputs.put("nested CAST of an integer to STRING", "CAST(f.numerator AS STRING)");
        Map<String, Class<?>> targets = new LinkedHashMap<>();
        targets.put("STRING", String.class);
        targets.put("INTEGER", Integer.class);
        targets.put("LONG", Long.class);
        targets.put("FLOAT", Float.class);
        targets.put("DOUBLE", Double.class);
        List<String> failures = new ArrayList<>();
        try (EntityManager em = emf.createEntityManager()) {
            inputs.forEach((input, path) -> targets.forEach((target, type) -> {
                String cast = "CAST(" + path + " AS " + target + ")";
                try {
                    Object value = em.createQuery("SELECT " + cast + " FROM CastFraction f WHERE f.id = 2")
                            .getSingleResult();
                    if (value == null || value.getClass() != type) {
                        failures.add(input + ", " + cast + ": expected a " + type.getSimpleName() + " but was "
                                + (value == null ? "null" : value.getClass().getName() + " " + value));
                    } else if (value instanceof String text) {
                        // a double has no portable text: Db2 prints 6.0E0, Oracle uses the session's decimal sign
                        boolean equal = path.equals("f.amount")
                                ? Double.parseDouble(text.replace(',', '.')) == 6.0 : text.equals("6");
                        if (!equal) {
                            failures.add(input + ", " + cast + ": expected 6 but was '" + text + "'");
                        }
                    } else if (((Number) value).doubleValue() != 6.0) {
                        failures.add(input + ", " + cast + ": expected 6 but was " + value);
                    }
                    String where = type == String.class ? (path.equals("f.amount") ? null : cast + " = '6'") : cast + " > 5";
                    if (where != null) {
                        Long count = em.createQuery("SELECT COUNT(f) FROM CastFraction f WHERE " + where, Long.class)
                                .getSingleResult();
                        long expected = type == String.class ? 1 : 2;
                        if (count != expected) {
                            failures.add(input + ", WHERE " + where + ": expected " + expected + " rows but was " + count);
                        }
                    }
                } catch (RuntimeException e) {
                    Throwable cause = e;
                    while (cause.getCause() != null) {
                        cause = cause.getCause();
                    }
                    failures.add(input + ", " + cast + ": " + cause);
                }
            }));
        }
        assertTrue(String.join("\n", failures), failures.isEmpty());
    }

    /**
     * NULL stays NULL, and signs and the largest values are kept, from a field, a parameter and a literal. The parameter is
     * NULL first, because the next execution uses the prepared query with the column type of the first result.
     */
    @Test
    public void testNullAndEdgeValues() {
        emf.runInTransaction(em -> {
            em.persist(new Fraction(4, null, 4, null, null));
            em.persist(new Fraction(5, -6, 4, "-6", -6.5));
            em.persist(new Fraction(6, Integer.MIN_VALUE, 4, Long.toString(Long.MAX_VALUE), 0.0));
        });
        List<String> failures = new ArrayList<>();
        for (String target : List.of("STRING", "INTEGER", "LONG", "FLOAT", "DOUBLE")) {
            for (String path : List.of("f.numerator", "f.label", "f.amount")) {
                checkCast(failures, "CAST(" + path + " AS " + target + ")", 4, null, null);
            }
            checkCast(failures, "CAST(:value AS " + target + ")", 1, null, "null");
            checkCast(failures, "CAST(NULLIF(f.label, '-6') AS " + target + ")", 5, null, null);
            checkCast(failures, "CAST(f.numerator AS " + target + ")", 5, "-6", null);
            checkCast(failures, "CAST(f.label AS " + target + ")", 5, "-6", null);
            checkCast(failures, "CAST(-6 AS " + target + ")", 1, "-6", null);
            checkCast(failures, "CAST('-6' AS " + target + ")", 1, "-6", null);
            checkCast(failures, "CAST(:value AS " + target + ")", 1, "-6", -6);
            checkCast(failures, "CAST(:value AS " + target + ")", 1, "-6", "-6");
        }
        for (String target : List.of("STRING", "INTEGER", "LONG")) {
            checkCast(failures, "CAST(f.numerator AS " + target + ")", 6, "-2147483648", null);
        }
        for (String target : List.of("STRING", "LONG")) {
            checkCast(failures, "CAST(f.label AS " + target + ")", 6, "9223372036854775807", null);
            checkCast(failures, "CAST(:value AS " + target + ")", 1, "9223372036854775807", Long.MAX_VALUE);
        }
        checkCast(failures, "CAST(:value AS STRING)", 1, "O'Brien ?1 :x", "O'Brien ?1 :x");
        checkCast(failures, "CAST('O''Brien' AS STRING)", 1, "O'Brien", null);
        assertTrue(failures.size() + " failures\n" + String.join("\n", failures), failures.isEmpty());
    }

    /** The value "null" stands for a parameter that is NULL, and null for an expression without a parameter. */
    private void checkCast(List<String> failures, String cast, int id, String expected, Object value) {
        String test = cast + " with " + value + " of " + id;
        try (EntityManager em = emf.createEntityManager()) {
            Query query = em.createQuery("SELECT " + cast + " FROM CastFraction f WHERE f.id = " + id);
            if (value != null) {
                query.setParameter("value", "null".equals(value) ? null : value);
            }
            Object actual = query.getSingleResult();
            boolean equal = expected == null || actual == null ? expected == actual
                    : actual instanceof Number number
                            ? new BigDecimal(expected).compareTo(new BigDecimal(number.toString())) == 0
                            : expected.equals(actual);
            if (!equal) {
                failures.add(test + ": expected " + expected + " but was " + actual);
            }
        } catch (RuntimeException e) {
            Throwable cause = e;
            while (cause.getCause() != null) {
                cause = cause.getCause();
            }
            failures.add(test + ": " + cause.toString().replace('\n', ' '));
        }
    }

    /** CAST to STRING keeps a value longer than 4000 characters whole. */
    @Test
    public void testStringTargetKeepsLongValue() {
        Assume.assumeFalse("an Oracle VARCHAR2 holds at most 4000 bytes unless MAX_STRING_SIZE is EXTENDED",
                JpaHelper.getDatabaseSession(textEmf).getPlatform() instanceof OraclePlatform oracle
                        && !oracle.supportsExtendedStringSize());
        StringBuilder builder = new StringBuilder();
        while (builder.length() < CastText.LENGTH) {
            // no blank, which could end the value: LENGTH is LEN on SQL Server and ignores trailing blanks
            builder.append(builder.length()).append(',');
        }
        String content = builder.substring(0, CastText.LENGTH);
        textEmf.runInTransaction(em -> {
            em.createQuery("delete from CastText").executeUpdate();
            em.persist(new CastText(1, content));
        });
        try (EntityManager em = textEmf.createEntityManager()) {
            Object value = em.createQuery("SELECT CAST(t.content AS STRING) FROM CastText t WHERE t.id = 1")
                    .getSingleResult();
            assertEquals(content, value);
            Object[] lengths = (Object[]) em.createQuery(
                    "SELECT LENGTH(t.content), LENGTH(CAST(t.content AS STRING)) FROM CastText t WHERE t.id = 1")
                    .getSingleResult();
            assertEquals(((Number) lengths[0]).longValue(), ((Number) lengths[1]).longValue());
            assertEquals(CastText.LENGTH, ((Number) lengths[1]).intValue());
            Long count = em.createQuery("SELECT COUNT(t) FROM CastText t WHERE CAST(t.content AS STRING) = t.content",
                    Long.class).getSingleResult();
            assertEquals(Long.valueOf(1), count);
        } finally {
            textEmf.runInTransaction(em -> em.createQuery("delete from CastText").executeUpdate());
        }
    }

    /**
     * CAST to STRING keeps a CLOB longer than the longest Db2 and Derby VARCHAR (32672) and than
     * any Oracle VARCHAR2 whole. It is a plain projection, so no LOB comparison is involved.
     */
    @Test
    public void testStringTargetKeepsLobValue() {
        StringBuilder builder = new StringBuilder();
        while (builder.length() < CastLob.LENGTH) {
            builder.append(builder.length()).append(' ');
        }
        String content = builder.substring(0, CastLob.LENGTH);
        lobEmf.runInTransaction(em -> {
            em.createQuery("delete from CastLob").executeUpdate();
            em.persist(new CastLob(1, content));
        });
        lobEmf.getCache().evictAll();
        try (EntityManager em = lobEmf.createEntityManager()) {
            assertStoredValue(content, em.createQuery("SELECT t.contents FROM CastLob t WHERE t.id = 1")
                    .getSingleResult(), "SELECT t.contents");
            assertStoredValue(content, em.createQuery("SELECT CAST(t.contents AS STRING) FROM CastLob t WHERE t.id = 1")
                    .getSingleResult(), "SELECT CAST(t.contents AS STRING)");
        } finally {
            lobEmf.runInTransaction(em -> em.createQuery("delete from CastLob").executeUpdate());
        }
    }

    /**
     * A CLOB field cast to STRING can be compared on every database, with a literal or a
     * parameter on either side, and with IN and LIKE, although Oracle, Derby and SQL Server
     * cannot compare the CLOB itself.
     */
    @Test
    public void testStringTargetComparesLobValue() {
        lobEmf.runInTransaction(em -> {
            em.createQuery("delete from CastLob").executeUpdate();
            em.persist(new CastLob(1, "abc"));
            em.persist(new CastLob(2, "abcd"));
        });
        lobEmf.getCache().evictAll();
        try (EntityManager em = lobEmf.createEntityManager()) {
            Map<String, String> queries = new LinkedHashMap<>();
            queries.put("CAST = literal", "SELECT t.id FROM CastLob t WHERE CAST(t.contents AS STRING) = 'abc'");
            queries.put("CAST = parameter", "SELECT t.id FROM CastLob t WHERE CAST(t.contents AS STRING) = :p");
            queries.put("literal = CAST", "SELECT t.id FROM CastLob t WHERE 'abc' = CAST(t.contents AS STRING)");
            queries.put("IN", "SELECT t.id FROM CastLob t WHERE CAST(t.contents AS STRING) IN ('abc', 'x')");
            queries.put("LIKE", "SELECT t.id FROM CastLob t WHERE CAST(t.contents AS STRING) LIKE 'abc'");
            List<String> failures = new ArrayList<>();
            queries.forEach((name, jpql) -> {
                try {
                    jakarta.persistence.Query query = em.createQuery(jpql);
                    if (jpql.contains(":p")) {
                        query.setParameter("p", "abc");
                    }
                    List<?> ids = query.getResultList();
                    if (!List.of(1).equals(ids)) {
                        failures.add(name + ": expected [1] but was " + ids);
                    }
                } catch (RuntimeException e) {
                    Throwable cause = e;
                    while (cause.getCause() != null) {
                        cause = cause.getCause();
                    }
                    failures.add(name + ": " + cause);
                }
            });
            assertTrue(String.join("\n", failures), failures.isEmpty());
        } finally {
            lobEmf.runInTransaction(em -> em.createQuery("delete from CastLob").executeUpdate());
        }
    }

    /**
     * {@code =}, {@code <>}, {@code IN}, {@code NOT IN} and {@code LIKE} of a CLOB field cast to
     * STRING compare the whole value, also where the CLOB is longer than the STRING type of Derby
     * ({@code VARCHAR(32672)}) or Oracle ({@code VARCHAR2(4000)}): such a value is not equal to its
     * first characters, a {@code null} value is in neither {@code =} nor {@code <>}, and
     * {@code LIKE} matches the end of a 33,000-character value. A parameter bound to the whole stored
     * value finds it, {@code NOT IN} with a {@code null} item is never true, a compared
     * {@code NULLIF} compares the whole value, and so do two CLOBs.
     * <p>
     * Db2 compares a {@code CLOB} without a {@code CAST}, but not one longer than 32,672 characters
     * (SQLCODE -433), with or without the {@code CAST}, so this test does not run there. On Oracle
     * the items of a collection-valued parameter are only known when the query runs, so
     * {@code IN :list} compares the cast value, and fails with ORA-22835 for a longer value (issue
     * 3111); it is not run there.
     */
    @Test
    public void testStringTargetComparesWholeLobValue() {
        DatabasePlatform platform = JpaHelper.getDatabaseSession(lobEmf).getPlatform();
        Assume.assumeFalse("Db2 cannot compare a CLOB longer than 32672 characters", isDb2(platform));
        boolean oracle = platform instanceof OraclePlatform;
        String prefix = "p".repeat(oracle ? 4000 : 32672);
        String longer = prefix + "y".repeat(96);
        String longest = "b" + "x".repeat(CastLob.LENGTH - 5) + "%end";
        lobEmf.runInTransaction(em -> {
            em.createQuery("delete from CastLob").executeUpdate();
            em.persist(new CastLob(1, "abc"));
            em.persist(new CastLob(2, prefix));
            em.persist(new CastLob(3, longer));
            em.persist(new CastLob(4, null));
            em.persist(new CastLob(5, longest));
        });
        lobEmf.getCache().evictAll();
        List<String> failures = new ArrayList<>();
        try (EntityManager em = lobEmf.createEntityManager()) {
            String select = "SELECT t.id FROM CastLob t WHERE ";
            check(failures, "= 'abc'", List.of(1), () -> em.createQuery(
                    select + "CAST(t.contents AS STRING) = 'abc' ORDER BY t.id").getResultList());
            check(failures, "= :p", List.of(2), () -> em.createQuery(
                    select + "CAST(t.contents AS STRING) = :p ORDER BY t.id").setParameter("p", prefix).getResultList());
            check(failures, ":p = CAST", List.of(2), () -> em.createQuery(
                    select + ":p = CAST(t.contents AS STRING) ORDER BY t.id").setParameter("p", prefix).getResultList());
            check(failures, "<> :p", List.of(1, 3, 5), () -> em.createQuery(
                    select + "CAST(t.contents AS STRING) <> :p ORDER BY t.id").setParameter("p", prefix).getResultList());
            check(failures, "NOT (= :p)", List.of(1, 3, 5), () -> em.createQuery(
                    select + "NOT (CAST(t.contents AS STRING) = :p) ORDER BY t.id").setParameter("p", prefix).getResultList());
            check(failures, "IN (:p, 'abc')", List.of(1, 2), () -> em.createQuery(
                    select + "CAST(t.contents AS STRING) IN (:p, 'abc') ORDER BY t.id").setParameter("p", prefix).getResultList());
            check(failures, "NOT IN (:p, 'abc')", List.of(3, 5), () -> em.createQuery(
                    select + "CAST(t.contents AS STRING) NOT IN (:p, 'abc') ORDER BY t.id").setParameter("p", prefix).getResultList());
            if (!oracle) {
                check(failures, "IN :list", List.of(1, 2), () -> em.createQuery(
                        select + "CAST(t.contents AS STRING) IN :list ORDER BY t.id")
                        .setParameter("list", List.of(prefix, "abc")).getResultList());
                check(failures, "NOT IN :list", List.of(3, 5), () -> em.createQuery(
                        select + "CAST(t.contents AS STRING) NOT IN :list ORDER BY t.id")
                        .setParameter("list", List.of(prefix, "abc")).getResultList());
            }
            check(failures, "LIKE 'b%'", List.of(5), () -> em.createQuery(
                    select + "CAST(t.contents AS STRING) LIKE 'b%' ORDER BY t.id").getResultList());
            check(failures, "LIKE :pattern ESCAPE", List.of(5), () -> em.createQuery(
                    select + "CAST(t.contents AS STRING) LIKE :pattern ESCAPE '!' ORDER BY t.id")
                    .setParameter("pattern", "%!%end").getResultList());
            check(failures, "NOT LIKE 'p%'", List.of(1, 5), () -> em.createQuery(
                    select + "CAST(t.contents AS STRING) NOT LIKE 'p%' ORDER BY t.id").getResultList());
            // the whole stored value bound as the parameter
            check(failures, "= :p (whole value)", List.of(3), () -> em.createQuery(
                    select + "CAST(t.contents AS STRING) = :p ORDER BY t.id").setParameter("p", longer).getResultList());
            check(failures, "<> :p (whole value)", List.of(1, 2, 5), () -> em.createQuery(
                    select + "CAST(t.contents AS STRING) <> :p ORDER BY t.id").setParameter("p", longer).getResultList());
            check(failures, "IN (:p, 'abc') (whole value)", List.of(1, 3), () -> em.createQuery(
                    select + "CAST(t.contents AS STRING) IN (:p, 'abc') ORDER BY t.id").setParameter("p", longer).getResultList());
            check(failures, "= :p (33,000 characters)", List.of(5), () -> em.createQuery(
                    select + "CAST(t.contents AS STRING) = :p ORDER BY t.id").setParameter("p", longest).getResultList());
            check(failures, ":p = CAST (33,000 characters)", List.of(5), () -> em.createQuery(
                    select + ":p = CAST(t.contents AS STRING) ORDER BY t.id").setParameter("p", longest).getResultList());
            check(failures, "<> :p (33,000 characters)", List.of(1, 2, 3), () -> em.createQuery(
                    select + "CAST(t.contents AS STRING) <> :p ORDER BY t.id").setParameter("p", longest).getResultList());
            check(failures, "NOT IN (:p, 'abc') (33,000 characters)", List.of(2, 3), () -> em.createQuery(
                    select + "CAST(t.contents AS STRING) NOT IN (:p, 'abc') ORDER BY t.id")
                    .setParameter("p", longest).getResultList());
            // a null item: NOT IN is never true, IN only for an equal item
            check(failures, "IN (:p, :missing)", List.of(2), () -> em.createQuery(
                    select + "CAST(t.contents AS STRING) IN (:p, :missing) ORDER BY t.id")
                    .setParameter("p", prefix).setParameter("missing", null).getResultList());
            check(failures, "NOT IN (:p, :missing)", List.of(), () -> em.createQuery(
                    select + "CAST(t.contents AS STRING) NOT IN (:p, :missing) ORDER BY t.id")
                    .setParameter("p", prefix).setParameter("missing", null).getResultList());
            check(failures, "NOT IN ('abc', :missing)", List.of(), () -> em.createQuery(
                    select + "CAST(t.contents AS STRING) NOT IN ('abc', :missing) ORDER BY t.id")
                    .setParameter("missing", null).getResultList());
            // a compared NULLIF compares the whole value
            check(failures, "NULLIF(CAST, 'short') = :p", List.of(2), () -> em.createQuery(
                    select + "NULLIF(CAST(t.contents AS STRING), 'short') = :p ORDER BY t.id")
                    .setParameter("p", prefix).getResultList());
            check(failures, "NULLIF(CAST, 'abc') <> :p", List.of(3, 5), () -> em.createQuery(
                    select + "NULLIF(CAST(t.contents AS STRING), 'abc') <> :p ORDER BY t.id")
                    .setParameter("p", prefix).getResultList());
            // Derby receives the parameters of a query with a CASE as literals, at most 32,672 characters
            boolean derby = platform instanceof DerbyPlatform;
            check(failures, "NULLIF(CAST, :p) IN ('abc', :q)", derby ? List.of(1, 2) : List.of(1, 3), () -> em.createQuery(
                    select + "NULLIF(CAST(t.contents AS STRING), :p) IN ('abc', :q) ORDER BY t.id")
                    .setParameter("p", derby ? "short" : prefix).setParameter("q", derby ? prefix : longer).getResultList());
            if (derby) {
                try {
                    List<?> rows = em.createQuery(select + "NULLIF(CAST(t.contents AS STRING), :p) IN ('abc', :q) ORDER BY t.id")
                            .setParameter("p", prefix).setParameter("q", longer).getResultList();
                    failures.add("NULLIF(CAST, :p) IN ('abc', :q) longer than a Derby literal: expected an error but was " + rows);
                } catch (RuntimeException expected) {
                    // the query fails: Derby rejects a string literal longer than 32,672 characters
                }
            }
            // two CLOBs
            check(failures, "CAST = CAST", List.of(3), () -> em.createQuery(
                    "SELECT t.id FROM CastLob t, CastLob u WHERE u.id = 3"
                    + " AND CAST(t.contents AS STRING) = CAST(u.contents AS STRING) ORDER BY t.id").getResultList());
            check(failures, "CAST NOT IN (CAST, 'abc')", List.of(3, 5), () -> em.createQuery(
                    "SELECT t.id FROM CastLob t, CastLob u WHERE u.id = 2"
                    + " AND CAST(t.contents AS STRING) NOT IN (CAST(u.contents AS STRING), 'abc') ORDER BY t.id").getResultList());
        } finally {
            lobEmf.runInTransaction(em -> em.createQuery("delete from CastLob").executeUpdate());
        }
        assertTrue(String.join("\n", failures), failures.isEmpty());
    }

    /**
     * A string longer than 32,767 bytes bound as a parameter, compared with a CLOB cast to STRING:
     * Oracle binds it as a CLOB, as it rejects a longer string (ORA-01460), counted in bytes, so a
     * multi-byte value fails below 32,767 characters (a Chinese one on Oracle only, as a SQL Server
     * {@code TEXT} column keeps only the characters of its code page). Short and long values are bound in one
     * query, and in one statement one after the other. Db2 cannot compare a CLOB this long.
     */
    @Test
    public void testStringTargetComparesLongBoundValue() {
        DatabasePlatform platform = JpaHelper.getDatabaseSession(lobEmf).getPlatform();
        Assume.assumeFalse("Db2 cannot compare a CLOB longer than 32672 characters", isDb2(platform));
        boolean derby = platform instanceof DerbyPlatform;
        boolean oracle = platform instanceof OraclePlatform;
        String ascii = "b" + "x".repeat(39995) + "%end";
        // two UTF-8 bytes a character, in the character set of each database (SQL Server TEXT included)
        String accented = "\u00e9".repeat(16500);
        String accentedShorter = "\u00e9".repeat(16383);
        // three UTF-8 bytes a character, Oracle only
        String chinese = "\u4e2d".repeat(11000);
        lobEmf.runInTransaction(em -> {
            em.createQuery("delete from CastLob").executeUpdate();
            em.persist(new CastLob(1, "abc"));
            em.persist(new CastLob(2, ascii));
            em.persist(new CastLob(3, accented));
            em.persist(new CastLob(4, null));
            em.persist(new CastLob(5, accentedShorter));
            if (oracle) {
                em.persist(new CastLob(6, chinese));
            }
        });
        lobEmf.getCache().evictAll();
        List<String> failures = new ArrayList<>();
        try (EntityManager em = lobEmf.createEntityManager()) {
            String select = "SELECT t.id FROM CastLob t WHERE ";
            check(failures, "= :p (40,000 ASCII characters)", List.of(2), () -> em.createQuery(
                    select + "CAST(t.contents AS STRING) = :p ORDER BY t.id").setParameter("p", ascii).getResultList());
            check(failures, "= :p (16,500 characters, 33,000 bytes)", List.of(3), () -> em.createQuery(
                    select + "CAST(t.contents AS STRING) = :p ORDER BY t.id").setParameter("p", accented).getResultList());
            check(failures, "= :p (16,383 characters, 32,766 bytes)", List.of(5), () -> em.createQuery(
                    select + "CAST(t.contents AS STRING) = :p ORDER BY t.id").setParameter("p", accentedShorter).getResultList());
            if (oracle) {
                check(failures, "= :p (11,000 characters, 33,000 bytes)", List.of(6), () -> em.createQuery(
                        select + "CAST(t.contents AS STRING) = :p ORDER BY t.id").setParameter("p", chinese).getResultList());
            }
            check(failures, ":p = CAST (40,000)", List.of(2), () -> em.createQuery(
                    select + ":p = CAST(t.contents AS STRING) ORDER BY t.id").setParameter("p", ascii).getResultList());
            check(failures, "<> :p (33,000 bytes)", oracle ? List.of(1, 2, 5, 6) : List.of(1, 2, 5), () -> em.createQuery(
                    select + "CAST(t.contents AS STRING) <> :p ORDER BY t.id").setParameter("p", accented).getResultList());
            check(failures, "IN ('abc', :p, :q) (two long)", List.of(1, 2, 3), () -> em.createQuery(
                    select + "CAST(t.contents AS STRING) IN ('abc', :p, :q) ORDER BY t.id")
                    .setParameter("p", ascii).setParameter("q", accented).getResultList());
            check(failures, "IN (:s, :p) (short and long)", List.of(1, 3), () -> em.createQuery(
                    select + "CAST(t.contents AS STRING) IN (:s, :p) ORDER BY t.id")
                    .setParameter("s", "abc").setParameter("p", accented).getResultList());
            check(failures, "NOT IN (:p, :q)", oracle ? List.of(1, 3, 6) : List.of(1, 3), () -> em.createQuery(
                    select + "CAST(t.contents AS STRING) NOT IN (:p, :q) ORDER BY t.id")
                    .setParameter("p", ascii).setParameter("q", accentedShorter).getResultList());
            check(failures, "NOT IN (:p, :missing)", List.of(), () -> em.createQuery(
                    select + "CAST(t.contents AS STRING) NOT IN (:p, :missing) ORDER BY t.id")
                    .setParameter("p", ascii).setParameter("missing", null).getResultList());
            check(failures, "NULLIF(CAST, 'abc') = :p", List.of(3), () -> em.createQuery(
                    select + "NULLIF(CAST(t.contents AS STRING), 'abc') = :p ORDER BY t.id")
                    .setParameter("p", accented).getResultList());
            if (!derby) {
                // Derby receives the parameters of a query with a CASE as literals, at most 32,672 characters
                check(failures, "NULLIF(CAST, :p) IS NULL", List.of(2, 4), () -> em.createQuery(
                        select + "NULLIF(CAST(t.contents AS STRING), :p) IS NULL ORDER BY t.id")
                        .setParameter("p", ascii).getResultList());
            }
            // one statement, bound with a short, a long, and a short value again
            for (String value : List.of("abc", ascii, "abc", accented, accentedShorter)) {
                List<Integer> expected = List.of(value.equals("abc") ? 1 : value.equals(ascii) ? 2 : value.equals(accented) ? 3 : 5);
                check(failures, "= :p, statement reused (" + value.length() + ")", expected, () -> em.createQuery(
                        select + "CAST(t.contents AS STRING) = :p ORDER BY t.id").setParameter("p", value).getResultList());
            }
        } finally {
            lobEmf.runInTransaction(em -> em.createQuery("delete from CastLob").executeUpdate());
        }
        assertTrue(String.join("\n", failures), failures.isEmpty());
    }

    /**
     * A CLOB cast to STRING, in the review of 12/06 and next to it: LENGTH receives the whole
     * value, parentheses around the field do not change the CAST, NULLIF returns the whole value
     * and compares it with its second operand, and a simple CASE, ORDER BY and DISTINCT compare it.
     * <p>
     * Db2 compares a {@code CLOB} without a {@code CAST}, but not one longer than 32,672
     * characters (SQLCODE -433), and cannot order or group by one (SQLCODE -134), with or without
     * the {@code CAST}, so on Db2 only the queries without those run here.
     * {@code TestJPQLCastStringContexts} checks that Db2 then fails as it does without the {@code CAST}.
     */
    @Test
    public void testStringTargetLobInFunctionsAndNullIf() {
        String longValue = "b" + "x".repeat(CastLob.LENGTH - 1);
        lobEmf.runInTransaction(em -> {
            em.createQuery("delete from CastLob").executeUpdate();
            em.persist(new CastLob(1, "abc"));
            em.persist(new CastLob(2, "abcd"));
            em.persist(new CastLob(3, longValue));
            em.persist(new CastLob(4, null));
        });
        lobEmf.getCache().evictAll();
        boolean db2 = isDb2(JpaHelper.getDatabaseSession(lobEmf).getPlatform());
        List<String> failures = new ArrayList<>();
        try (EntityManager em = lobEmf.createEntityManager()) {
            check(failures, "LENGTH = :n", List.of(3), () -> em.createQuery(
                    "SELECT t.id FROM CastLob t WHERE LENGTH(CAST(t.contents AS STRING)) = :n")
                    .setParameter("n", CastLob.LENGTH).getResultList());
            // A simple CASE cannot compare the long value on Oracle, see #3111, so it is left out of the CASE;
            // testStringTargetComparesWholeLobValue compares it with =
            check(failures, "CAST((field)) = 'abc'", List.of(1), () -> em.createQuery(
                    "SELECT t.id FROM CastLob t WHERE t.id <> 3 AND CAST((t.contents) AS STRING) = 'abc'").getResultList());
            check(failures, "(CAST(field)) = 'abc'", List.of(1), () -> em.createQuery(
                    "SELECT t.id FROM CastLob t WHERE t.id <> 3 AND (CAST(t.contents AS STRING)) = 'abc'").getResultList());
            check(failures, "simple CASE", List.of(1, 0, 0), () -> em.createQuery(
                    "SELECT CASE CAST(t.contents AS STRING) WHEN 'abc' THEN 1 ELSE 0 END FROM CastLob t"
                    + " WHERE t.id <> 3 ORDER BY t.id").getResultList());
            if (!db2) {
                check(failures, "NULLIF(CAST, 'abc')", Arrays.asList(null, "abcd", longValue, null), () -> em.createQuery(
                        "SELECT NULLIF(CAST(t.contents AS STRING), 'abc') FROM CastLob t ORDER BY t.id").getResultList());
                check(failures, "NULLIF(CAST, :p)", Arrays.asList("abc", null, longValue, null), () -> em.createQuery(
                        "SELECT NULLIF(CAST(t.contents AS STRING), :p) FROM CastLob t ORDER BY t.id")
                        .setParameter("p", "abcd").getResultList());
                check(failures, "NULLIF(CAST, :p) IS NULL", List.of(1, 4), () -> em.createQuery(
                        "SELECT t.id FROM CastLob t WHERE NULLIF(CAST(t.contents AS STRING), :p) IS NULL ORDER BY t.id")
                        .setParameter("p", "abc").getResultList());
                check(failures, "ORDER BY CAST", List.of(2, 1), () -> em.createQuery(
                        "SELECT t.id FROM CastLob t WHERE t.id IN (1, 2) ORDER BY CAST(t.contents AS STRING) DESC")
                        .getResultList());
                check(failures, "ORDER BY result variable", List.of("abc", "abcd"), () -> em.createQuery(
                        "SELECT CAST(t.contents AS STRING) AS c FROM CastLob t WHERE t.id IN (1, 2) ORDER BY c").getResultList());
                check(failures, "DISTINCT", List.of("abc", "abcd"), () -> sorted(em.createQuery(
                        "SELECT DISTINCT CAST(t.contents AS STRING) FROM CastLob t WHERE t.id IN (1, 2)").getResultList()));
                check(failures, "GROUP BY", List.of("abc", "abcd"), () -> sorted(em.createQuery(
                        "SELECT CAST(t.contents AS STRING) FROM CastLob t WHERE t.id IN (1, 2)"
                        + " GROUP BY CAST(t.contents AS STRING)").getResultList()));
            }
        } finally {
            lobEmf.runInTransaction(em -> em.createQuery("delete from CastLob").executeUpdate());
        }
        assertTrue(String.join("\n", failures), failures.isEmpty());
    }

    /** Db2 LUW, not Derby, whose platform extends the Db2 platform. */
    private static boolean isDb2(DatabasePlatform platform) {
        return platform instanceof DB2Platform && !(platform instanceof DerbyPlatform);
    }

    /**
     * Jakarta Persistence allows a CAST of any scalar expression to STRING, so an enum field is cast
     * by the value of its column: the ordinal of an {@code ORDINAL} enum, an {@code INTEGER}, gives
     * its digits, and a {@code STRING} enum gives its name. Derby casts a number to a string with
     * {@code CHAR}, so it must know that the column of the enum holds a number.
     */
    @Test
    public void testStringTargetOfEnum() {
        statusEmf.runInTransaction(em -> {
            em.createQuery("delete from CastStatus").executeUpdate();
            em.persist(new CastStatus(1, CastStatus.Status.CLOSED));
            em.persist(new CastStatus(2, CastStatus.Status.ARCHIVED));
            em.persist(new CastStatus(3, CastStatus.Status.OPEN));
            em.persist(new CastStatus(4, null));
        });
        List<String> failures = new ArrayList<>();
        try (EntityManager em = statusEmf.createEntityManager()) {
            check(failures, "CAST(ordinal AS STRING)", Arrays.asList("1", "2", "0", null), () -> em.createQuery(
                    "SELECT CAST(t.status AS STRING) FROM CastStatus t ORDER BY t.id").getResultList());
            check(failures, "CAST(name AS STRING)", Arrays.asList("CLOSED", "ARCHIVED", "OPEN", null), () -> em.createQuery(
                    "SELECT CAST(t.statusName AS STRING) FROM CastStatus t ORDER BY t.id").getResultList());
            check(failures, "CAST(ordinal AS STRING) = '2'", List.of(2), () -> em.createQuery(
                    "SELECT t.id FROM CastStatus t WHERE CAST(t.status AS STRING) = '2'").getResultList());
            check(failures, "CAST(ordinal AS INTEGER) + 1", Arrays.asList(2, 3, 1), () -> em.createQuery(
                    "SELECT CAST(t.status AS INTEGER) + 1 FROM CastStatus t WHERE t.id < 4 ORDER BY t.id").getResultList());
        } finally {
            statusEmf.runInTransaction(em -> em.createQuery("delete from CastStatus").executeUpdate());
        }
        assertTrue(String.join("\n", failures), failures.isEmpty());
    }

    private static List<?> sorted(List<?> values) {
        List<String> result = new ArrayList<>();
        values.forEach(value -> result.add((String) value));
        result.sort(null);
        return result;
    }

    private static void check(List<String> failures, String name, List<?> expected, Supplier<List<?>> query) {
        try {
            List<?> actual = query.get();
            if (!expected.equals(normalize(actual))) {
                failures.add(name + ": expected " + abbreviate(expected) + " but was " + abbreviate(actual));
            }
        } catch (RuntimeException e) {
            Throwable cause = e;
            while (cause.getCause() != null) {
                cause = cause.getCause();
            }
            failures.add(name + ": " + cause);
        }
    }

    /** Numbers as Integer, as databases return COUNT, CASE and ids as different number types. */
    private static List<Object> normalize(List<?> values) {
        List<Object> result = new ArrayList<>();
        for (Object value : values) {
            result.add(value instanceof Number number && !(value instanceof Double) ? Integer.valueOf(number.intValue()) : value);
        }
        return result;
    }

    private static String abbreviate(List<?> values) {
        List<String> result = new ArrayList<>();
        for (Object value : values) {
            String text = String.valueOf(value);
            result.add(text.length() > 20 ? text.substring(0, 10) + "...(" + text.length() + " chars)" : text);
        }
        return result.toString();
    }

    /**
     * On Oracle, CAST to STRING keeps an NVARCHAR2 value whole, even where it needs more bytes in
     * the database character set than any VARCHAR2 holds: 1800 Chinese characters take 3600
     * bytes in NVARCHAR2(1800) but 5400 in AL32UTF8, and a CAST to VARCHAR2(4000) fails with
     * ORA-01401 on a database whose MAX_STRING_SIZE is STANDARD.
     */
    @Test
    public void testStringTargetKeepsNationalCharacterValue() {
        Assume.assumeTrue("NVARCHAR2 is an Oracle type",
                JpaHelper.getDatabaseSession(nationalEmf).getPlatform() instanceof OraclePlatform);
        StringBuilder builder = new StringBuilder();
        for (int index = 0; index < CastNationalText.LENGTH; index++) {
            builder.append((char) (0x4E00 + index));
        }
        String content = builder.toString();
        dropNationalTextTable();
        nationalEmf.runInTransaction(em -> em.createNativeQuery(CastNationalText.DDL).executeUpdate());
        try {
            nationalEmf.runInTransaction(em -> em.persist(new CastNationalText(1, content)));
            nationalEmf.getCache().evictAll();
            try (EntityManager em = nationalEmf.createEntityManager()) {
                assertStoredValue(content, em.createQuery("SELECT t.contents FROM CastNationalText t WHERE t.id = 1")
                        .getSingleResult(), "SELECT t.contents");
                assertStoredValue(content, em.createQuery(
                        "SELECT CAST(t.contents AS STRING) FROM CastNationalText t WHERE t.id = 1")
                        .getSingleResult(), "SELECT CAST(t.contents AS STRING)");
                Long count = em.createQuery("SELECT COUNT(t) FROM CastNationalText t"
                        + " WHERE CAST(t.contents AS STRING) = t.contents", Long.class).getSingleResult();
                assertEquals(Long.valueOf(1), count);
            }
        } finally {
            dropNationalTextTable();
        }
    }

    private void dropNationalTextTable() {
        try {
            nationalEmf.runInTransaction(em -> em.createNativeQuery("DROP TABLE JPA_CAST_NTEXT").executeUpdate());
        } catch (RuntimeException e) {
            // ORA-00942: the table does not exist yet
        }
    }

    /**
     * On MySQL and MariaDB, whose platform extends the MySQL platform, CAST to STRING of a number can
     * be compared with a column of any collation, and a character column, including a {@code TEXT} or
     * {@code LONGTEXT} one, keeps its collation and its whole value. {@code CAST(x AS CHAR)} has the
     * collation of the connection instead.
     */
    @Test
    public void testStringTargetKeepsCollation() {
        Assume.assumeTrue("the collations are MySQL and MariaDB ones",
                JpaHelper.getDatabaseSession(collationEmf).getPlatform() instanceof MySQLPlatform);
        String content = "x".repeat(CastCollation.LENGTH - 3) + "End";
        List<String> failures = new ArrayList<>();
        dropCollationTable();
        collationEmf.runInTransaction(em -> em.createNativeQuery(CastCollation.DDL).executeUpdate());
        try {
            collationEmf.runInTransaction(em -> {
                em.persist(new CastCollation(1, 6, "6", "6", "6"));
                em.persist(new CastCollation(2, 7, "Abc", "Abc", "Abc"));
                em.persist(new CastCollation(3, 8, "abc", "abc", content));
            });
            collationEmf.getCache().evictAll();
            try (EntityManager em = collationEmf.createEntityManager()) {
                Map<String, List<Integer>> conditions = new LinkedHashMap<>();
                // a number has no collation, so the one of the column is used
                for (String field : List.of("label", "note", "contents")) {
                    conditions.put("CAST(t.amount AS STRING) = t." + field, List.of(1));
                    conditions.put("t." + field + " = CAST(t.amount AS STRING)", List.of(1));
                    conditions.put("CAST(t.amount AS STRING) = CAST(t." + field + " AS STRING)", List.of(1));
                    conditions.put("CAST(t." + field + " AS STRING) = t." + field, List.of(1, 2, 3));
                }
                // LABEL ignores case
                conditions.put("CAST(t.label AS STRING) = 'ABC'", List.of(2, 3));
                conditions.put("CAST(t.label AS STRING) IN ('ABC', 'x')", List.of(2, 3));
                conditions.put("CAST(t.label AS STRING) LIKE 'AB%'", List.of(2, 3));
                // NOTE and CONTENTS do not
                for (String field : List.of("note", "contents")) {
                    conditions.put("CAST(t." + field + " AS STRING) = 'Abc'", List.of(2));
                    conditions.put("CAST(t." + field + " AS STRING) = 'ABC'", List.of());
                    conditions.put("CAST(t." + field + " AS STRING) IN ('Abc', 'ABC')", List.of(2));
                    conditions.put("CAST(t." + field + " AS STRING) LIKE 'Ab%'", List.of(2));
                    conditions.put("CAST(t." + field + " AS STRING) LIKE 'AB%'", List.of());
                }
                conditions.put("CAST(t.contents AS STRING) LIKE '%End'", List.of(3));
                conditions.put("LENGTH(CAST(t.contents AS STRING)) = " + CastCollation.LENGTH, List.of(3));
                conditions.forEach((condition, ids) -> check(failures, condition, ids, () -> em.createQuery(
                        "SELECT t.id FROM CastCollation t WHERE " + condition + " ORDER BY t.id").getResultList()));
                check(failures, "CAST(t.contents AS STRING) = :whole", List.of(3), () -> em.createQuery(
                        "SELECT t.id FROM CastCollation t WHERE CAST(t.contents AS STRING) = :whole")
                        .setParameter("whole", content).getResultList());
                assertStoredValue(content, em.createQuery(
                        "SELECT CAST(t.contents AS STRING) FROM CastCollation t WHERE t.id = 3").getSingleResult(),
                        "SELECT CAST(t.contents AS STRING)");
            }
        } finally {
            dropCollationTable();
        }
        assertTrue(String.join("\n", failures), failures.isEmpty());
    }

    private void dropCollationTable() {
        collationEmf.runInTransaction(em -> em.createNativeQuery("DROP TABLE IF EXISTS JPA_CAST_COLLATION").executeUpdate());
    }

    /** Compares the whole value, reporting the lengths rather than both strings. */
    private static void assertStoredValue(String expected, Object value, String query) {
        assertTrue(query + ": " + (value == null ? "null" : value.getClass().getName()), value instanceof String);
        String text = (String) value;
        assertEquals(query + ": length", expected.length(), text.length());
        assertTrue(query + ": the value differs from the stored value", expected.equals(text));
    }
}
