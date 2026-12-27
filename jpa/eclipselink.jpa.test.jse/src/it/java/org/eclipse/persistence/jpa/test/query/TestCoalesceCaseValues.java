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
//     12/22/2026: Doug Clarke
//       - #3159, #3194: values of COALESCE and CASE (with Claude Code (Anthropic) AI assistance)
package org.eclipse.persistence.jpa.test.query;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.TypedQuery;

import org.eclipse.persistence.internal.databaseaccess.DatabasePlatform;
import org.eclipse.persistence.jpa.JpaEntityManagerFactory;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.jpa.test.query.model.QuerySyntaxEntity;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

/**
 * COALESCE and CASE return the value they are given, also if all their arguments are parameters. Some databases cannot
 * type such a function, so its values are then printed into the SQL instead of bound, where a quote, a sign or a question
 * mark in a value could change the statement.
 */
@RunWith(EmfRunner.class)
public class TestCoalesceCaseValues {

    @Emf(createTables = DDLGen.DROP_CREATE, classes = { QuerySyntaxEntity.class })
    private EntityManagerFactory emf;

    @Before
    public void persistEntity() {
        try (EntityManager em = emf.createEntityManager()) {
            em.getTransaction().begin();
            if (em.find(QuerySyntaxEntity.class, 1L) == null) {
                QuerySyntaxEntity entity = new QuerySyntaxEntity(1L, "O'Brien");
                entity.setIntVal1(10);
                em.persist(entity);
            }
            em.getTransaction().commit();
        }
    }

    /** Every form runs twice with different values, because the second execution uses the prepared query of the first. */
    @Test
    public void testValues() {
        Map<String, Object[]> values = new LinkedHashMap<>();
        values.put("integer", new Object[] { -5, 0, Integer.MIN_VALUE, Integer.MAX_VALUE });
        values.put("long", new Object[] { Long.MAX_VALUE, -5L, -Long.MAX_VALUE });
        values.put("decimal", new Object[] { new BigDecimal("-1.25"), new BigDecimal("0.5") });
        values.put("string", new Object[] { "O'Brien", "''", "a?b", ":a ?1", "--x", "\u00e9", " " });
        values.put("date", new Object[] { LocalDate.of(2026, 2, 28), LocalDate.of(1900, 1, 15) });
        values.put("timestamp", new Object[] { LocalDateTime.of(2026, 12, 31, 23, 59, 58), LocalDateTime.of(1999, 1, 1, 0, 0) });

        List<String> failures = new ArrayList<>();
        boolean canTypeNull = canTypeNull();
        values.forEach((type, typeValues) -> {
            for (Object value : typeValues) {
                check(failures, "COALESCE(:a, :b)", value, value, typeValues[0]);
                check(failures, "COALESCE(COALESCE(:a, :b), :b)", value, value, typeValues[0]);
                check(failures, "CASE WHEN s.id = 1 THEN :a ELSE :b END", value, value, typeValues[0]);
                check(failures, "CASE WHEN s.id = 2 THEN :a ELSE :b END", value, typeValues[0], value);
                if (!canTypeNull) {
                    continue;
                }
                check(failures, "COALESCE(:a, :b)", value, value, null);
                check(failures, "COALESCE(:a, :b)", value, null, value);
                check(failures, "COALESCE(COALESCE(:a, :b), :b)", value, null, value);
                check(failures, "CASE WHEN s.id = 1 THEN :a ELSE :b END", value, value, null);
                check(failures, "CASE WHEN s.id = 2 THEN :a ELSE :b END", value, null, value);
            }
        });
        assertTrue(failures.size() + " failures\n" + String.join("\n", failures), failures.isEmpty());
    }

    /** The other databases, or their drivers, treat a NULL parameter as a string, which does not match a number or a date. */
    private boolean canTypeNull() {
        DatabasePlatform platform = platform();
        return platform.isH2() || platform.isMySQL() || platform.isMariaDB() || platform.isSQLServer();
    }

    private DatabasePlatform platform() {
        return emf.unwrap(JpaEntityManagerFactory.class).getServerSession().getPlatform();
    }

    private void check(List<String> failures, String expression, Object expected, Object a, Object b) {
        String jpql = "SELECT " + expression + " FROM QuerySyntaxEntity s WHERE s.id = 1";
        try (EntityManager em = emf.createEntityManager()) {
            Object actual = em.createQuery(jpql, Object.class).setParameter("a", a).setParameter("b", b).getSingleResult();
            if (!isEqual(expected, actual)) {
                failures.add(expression + " with " + a + ", " + b + " returned " + actual);
            }
        } catch (RuntimeException e) {
            Throwable cause = e;
            while (cause.getCause() != null) {
                cause = cause.getCause();
            }
            failures.add(expression + " with " + a + ", " + b + ": " + cause.toString().replace('\n', ' '));
        }
    }

    private boolean isEqual(Object expected, Object actual) {
        if (actual == null) {
            return false;
        }
        if (expected instanceof Number && actual instanceof Number) {
            return new BigDecimal(expected.toString()).compareTo(new BigDecimal(actual.toString())) == 0;
        }
        if ((expected instanceof LocalDate || expected instanceof LocalDateTime)
                && actual.toString().replace(' ', 'T').startsWith(expected.toString())) {
            // MySQL, MariaDB and Db2 return a string if they cannot tell the type of the parameters, and Oracle its own type.
            return true;
        }
        if (expected instanceof LocalDate date) {
            return date.equals(actual) || java.sql.Date.valueOf(date).equals(actual)
                    || Timestamp.valueOf(date.atStartOfDay()).equals(actual);
        }
        if (expected instanceof LocalDateTime time) {
            return time.equals(actual) || Timestamp.valueOf(time).equals(actual);
        }
        // Derby and Db2 pad the shorter one of two strings with spaces.
        return expected.equals(actual) || expected instanceof String text && actual instanceof String padded
                && (platform().isDerby() || platform().isDB2())
                && padded.startsWith(text) && padded.substring(text.length()).chars().allMatch(c -> c == ' ');
    }

    /** A minus before a negative value must not become a comment. */
    @Test
    public void testSubtractNegativeValue() {
        try (EntityManager em = emf.createEntityManager()) {
            for (int value : new int[] { -3, 3 }) {
                Number difference = (Number) em.createQuery("SELECT s.intVal1 - COALESCE(:a, :b) FROM QuerySyntaxEntity s WHERE s.id = 1")
                        .setParameter("a", null).setParameter("b", value).getSingleResult();
                assertEquals(10 - value, difference.intValue());
            }
        }
    }

    @Test
    public void testWhere() {
        String jpql = "SELECT COUNT(s) FROM QuerySyntaxEntity s WHERE s.strVal1 = COALESCE(:a, :b)";
        try (EntityManager em = emf.createEntityManager()) {
            assertEquals(1L, count(em, jpql, null, "O'Brien"));
            assertEquals(0L, count(em, jpql, "another", "O'Brien"));
            assertEquals(1L, count(em, jpql, "O'Brien", "another"));
        }
    }

    private static long count(EntityManager em, String jpql, Object a, Object b) {
        TypedQuery<Long> query = em.createQuery(jpql, Long.class);
        return query.setParameter("a", a).setParameter("b", b).getSingleResult();
    }

    /** Threads share the operator of the platform and the prepared query, but each must get its own value. */
    @Test
    public void testConcurrentValues() throws Exception {
        int threads = 4;
        ExecutorService executor = Executors.newFixedThreadPool(threads);
        try {
            List<Callable<Void>> tasks = new ArrayList<>();
            for (int thread = 0; thread < threads; thread++) {
                int base = thread * 1000;
                tasks.add(() -> {
                    try (EntityManager em = emf.createEntityManager()) {
                        for (int value = base; value < base + 250; value++) {
                            for (String expression : List.of("COALESCE(:a, :b)", "CASE WHEN s.id = 1 THEN :a ELSE :b END")) {
                                Number read = (Number) em.createQuery("SELECT " + expression + " FROM QuerySyntaxEntity s WHERE s.id = 1")
                                        .setParameter("a", value).setParameter("b", -1).getSingleResult();
                                assertEquals(expression, value, read.intValue());
                            }
                        }
                    }
                    return null;
                });
            }
            for (Future<Void> result : executor.invokeAll(tasks)) {
                result.get();
            }
        } finally {
            executor.shutdownNow();
        }
    }
}
