/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License v. 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0,
 * or the Eclipse Distribution License v. 1.0 which is available at
 * http://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: EPL-2.0 OR BSD-3-Clause
 */

package org.eclipse.persistence.jpa.test.query;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.GregorianCalendar;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import jakarta.persistence.Entity;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Query;
import jakarta.persistence.TypedQuery;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.LocalDateTimeField;
import jakarta.persistence.criteria.ParameterExpression;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;

import org.eclipse.persistence.config.HintValues;
import org.eclipse.persistence.config.QueryHints;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.jpa.test.framework.Property;
import org.eclipse.persistence.jpa.test.query.model.DateTimeQueryEntity;
import org.eclipse.persistence.platform.database.DatabasePlatform;
import org.eclipse.persistence.sessions.Session;
import org.junit.After;
import org.junit.Assume;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertEquals;

/**
 * Comparisons of a LocalTime with EXTRACT(TIME FROM ...) on MySQL and MariaDB, in each form that JPQL and Criteria
 * allow. TestDateTimeFunctions has the comparisons that run on all databases.
 * The times include midnight, the last microsecond of the day, and fractions with and without trailing zeros.
 */
@RunWith(EmfRunner.class)
public class TestExtractTimeComparison {

    @Emf(createTables = DDLGen.DROP_CREATE, classes = {DateTimeQueryEntity.class},
            properties = {@Property(name = "eclipselink.cache.shared.default", value = "false")})
    private EntityManagerFactory emf;

    @Emf(name = "serverPreparedStatements", createTables = DDLGen.NONE, classes = {DateTimeQueryEntity.class},
            properties = {@Property(name = "eclipselink.cache.shared.default", value = "false"),
                    @Property(name = "eclipselink.jdbc.property.useServerPrepStmts", value = "true")})
    private EntityManagerFactory serverPreparedEmf;

    @Emf(name = "nativeLiterals", createTables = DDLGen.NONE, classes = {DateTimeQueryEntity.class},
            properties = {@Property(name = "eclipselink.cache.shared.default", value = "false"),
                    @Property(name = "eclipselink.jdbc.native-sql", value = "true"),
                    @Property(name = "eclipselink.jdbc.bind-parameters", value = "false")})
    private EntityManagerFactory nativeEmf;

    @Emf(name = "nativeBound", createTables = DDLGen.NONE, classes = {DateTimeQueryEntity.class},
            properties = {@Property(name = "eclipselink.cache.shared.default", value = "false"),
                    @Property(name = "eclipselink.jdbc.native-sql", value = "true")})
    private EntityManagerFactory nativeBoundEmf;

    @Emf(name = "timeInDateTimeColumn", createTables = DDLGen.NONE, classes = {TimeInDateTimeColumn.class},
            properties = {@Property(name = "eclipselink.cache.shared.default", value = "false")})
    private EntityManagerFactory dateTimeColumnEmf;

    private static final LocalTime[] TIMES = {
            LocalTime.MIDNIGHT,
            LocalTime.of(12, 32, 46, 123456000),
            LocalTime.of(14, 30, 25),
            LocalTime.of(14, 30, 25, 500000000),
            LocalTime.of(23, 59, 59, 999999000)
    };

    private static final LocalTime OTHER_TIME = LocalTime.of(11, 0);

    private static final String TIME = "EXTRACT(TIME FROM e.datetimeValue)";

    @Before
    public void setup() {
        Assume.assumeTrue("Tests the comparison of the MySQL platform", isMySQLOrMariaDB());
        inTransaction(em -> {
            for (int i = 0; i < TIMES.length; i++) {
                LocalDate date = LocalDate.of(2022, 3, 9);
                em.persist(new DateTimeQueryEntity(i, TIMES[i], date, LocalDateTime.of(date, TIMES[i])));
            }
        });
    }

    @After
    public void cleanup() {
        inTransaction(em -> em.createQuery("DELETE FROM DateTimeQueryEntity e").executeUpdate());
    }

    @Test
    public void testExtractWithParameter() {
        assertComparisons(emf, false);
    }

    /** The parameter is typed when the server prepares the statement, and must keep its fraction. */
    @Test
    public void testExtractWithServerPreparedStatement() {
        assertComparisons(serverPreparedEmf, false);
    }

    @Test
    public void testExtractWithUnboundParameter() {
        assertComparisons(emf, true);
    }

    /** The value is printed as a MySQL literal, not in the JDBC escape syntax, and must keep its fraction. */
    @Test
    public void testExtractWithNativeLiteral() {
        assertComparisons(nativeEmf, false);
    }

    /** Without the fraction, the DELETE would remove the row of the whole second. */
    @Test
    public void testDelete() {
        Map<String, List<Integer>> remaining = new LinkedHashMap<>();
        remaining.put(TIME + " = :t", List.of(0, 1, 2, 4));
        remaining.put(TIME + " IN (COALESCE(:t, :u), :u)", List.of(0, 1, 2, 4));
        remaining.put("COALESCE(:t, :u) IN (" + TIME + ", :u)", List.of(0, 1, 2, 4));
        remaining.put(TIME + " IN (CASE WHEN e.id >= 0 THEN :t ELSE :u END, :u)", List.of(0, 1, 2, 4));
        remaining.put(TIME + " BETWEEN COALESCE(:t, :u) AND :t", List.of(0, 1, 2, 4));
        remaining.put(TIME + " > {t '14:30:24'}", List.of(0, 1));
        List<String> wrong = new ArrayList<>();
        factories().forEach((name, factory) -> remaining.forEach((condition, expected) -> {
            String result;
            try (EntityManager em = factory.createEntityManager()) {
                em.getTransaction().begin();
                try {
                    Query delete = em.createQuery("DELETE FROM DateTimeQueryEntity e WHERE " + condition);
                    delete.getParameters().forEach(parameter ->
                            delete.setParameter(parameter.getName(), parameter.getName().equals("t") ? TIMES[3] : OTHER_TIME));
                    delete.executeUpdate();
                    result = em.createQuery("SELECT e.id FROM DateTimeQueryEntity e ORDER BY e.id", Integer.class)
                            .getResultList().toString();
                } finally {
                    em.getTransaction().rollback();
                }
            } catch (RuntimeException e) {
                result = firstLines(e);
            }
            if (!result.equals(expected.toString())) {
                wrong.add(name + ", " + condition + ": expected " + expected + " to remain but was " + result);
            }
        }));
        assertEquals("", String.join("\n", wrong));
    }

    /** A value inside another expression is converted like a single value, with each way to send it. */
    @Test
    public void testExtractWithNestedParameter() {
        Map<String, String> forms = new LinkedHashMap<>();
        forms.put(TIME + " = %s", "=");
        forms.put("%s = " + TIME, "=");
        forms.put(TIME + " <> %s", "<>");
        forms.put(TIME + " > %s", ">");
        forms.put(TIME + " <= %s", "<=");
        forms.put(TIME + " IN (%s, :u)", "=");
        forms.put(TIME + " NOT IN (%s, :u)", "<>");
        forms.put("%s IN (" + TIME + ", :u)", "=");
        forms.put(TIME + " BETWEEN %s AND :t", "=");
        forms.put(TIME + " BETWEEN :t AND %s", "=");
        forms.put(TIME + " NOT BETWEEN %s AND :t", "<>");
        List<String> values = List.of("COALESCE(:t, :u)", "COALESCE(NULL, :t)", "COALESCE(:t, e.timeValue)",
                "CASE WHEN e.id >= 0 THEN :t ELSE :u END", "CASE WHEN e.id < 0 THEN :u ELSE :t END",
                "CASE e.id WHEN -1 THEN :u ELSE :t END", "CASE :t WHEN :t THEN :t ELSE :u END",
                "NULLIF(:t, :u)", "COALESCE(NULLIF(:t, :u), :u)", "FUNCTION('IFNULL', :t, :u)");
        List<String> wrong = new ArrayList<>();
        factories().forEach((name, factory) -> {
            for (boolean unbound : new boolean[] {false, true}) {
                for (String value : values) {
                    forms.forEach((form, relation) -> {
                        for (int i = 0; i < TIMES.length; i++) {
                            String condition = form.formatted(value);
                            List<Integer> expected = expected(relation, i);
                            String result;
                            try (EntityManager em = factory.createEntityManager()) {
                                TypedQuery<Integer> query = em.createQuery(
                                        "SELECT e.id FROM DateTimeQueryEntity e WHERE " + condition + " ORDER BY e.id", Integer.class);
                                query.setParameter("t", TIMES[i]);
                                if (condition.contains(":u")) {
                                    query.setParameter("u", OTHER_TIME);
                                }
                                if (unbound) {
                                    query.setHint(QueryHints.BIND_PARAMETERS, HintValues.FALSE);
                                }
                                result = query.getResultList().toString();
                            } catch (RuntimeException e) {
                                result = firstLines(e);
                            }
                            if (!result.equals(expected.toString())) {
                                wrong.add(name + (unbound ? ", hint, " : ", ") + condition + " with " + TIMES[i]
                                        + ": expected " + expected + " but was " + result);
                            }
                        }
                    });
                }
            }
        });
        assertEquals("", String.join("\n", wrong));
    }

    /** In native SQL, a condition inside CASE still compares whole seconds, like any other comparison with a column. */
    @Test
    public void testConditionInsideCaseWithNativeLiteral() {
        try (EntityManager em = nativeEmf.createEntityManager()) {
            assertEquals(List.of(2), em.createQuery("SELECT e.id FROM DateTimeQueryEntity e WHERE " + TIME
                            + " = CASE WHEN e.datetimeValue = :dateTime THEN :t ELSE :u END ORDER BY e.id", Integer.class)
                    .setParameter("dateTime", LocalDate.of(2022, 3, 9).atTime(TIMES[3]))
                    .setParameter("t", TIMES[2]).setParameter("u", OTHER_TIME).getResultList());
        }
    }

    /** The values in the SELECT clause of a subquery have whole seconds in native SQL, so they are not converted. */
    @Test
    public void testNativeLiteralInsideSubquery() {
        try (EntityManager em = nativeEmf.createEntityManager()) {
            List<Integer> ids = em.createQuery("SELECT e.id FROM DateTimeQueryEntity e WHERE " + TIME
                            + " IN ((SELECT COALESCE(:t, x.timeValue) FROM DateTimeQueryEntity x WHERE x.id = 0), :u)", Integer.class)
                    .setParameter("t", TIMES[3]).setParameter("u", OTHER_TIME).getResultList();
            DatabasePlatform platform = emf.unwrap(Session.class).getPlatform();
            assertEquals(platform.isMariaDB() ? List.of(2) : List.of(), ids);
        }
    }

    private Map<String, EntityManagerFactory> factories() {
        return Map.of("bound", emf, "server prepared", serverPreparedEmf, "native", nativeEmf, "native and bound", nativeBoundEmf);
    }

    /** The other types that have a fraction, as a parameter and as a Criteria literal, with each way to send the value. */
    @Test
    public void testExtractWithOtherTypes() {
        LocalDateTime dateTime = LocalDateTime.of(LocalDate.of(2022, 3, 9), TIMES[3]);
        Calendar calendar = GregorianCalendar.from(dateTime.atZone(ZoneId.systemDefault()));
        List<String> wrong = new ArrayList<>();
        for (Object value : List.of(TIMES[3], dateTime, Timestamp.valueOf(dateTime), Timestamp.valueOf(dateTime).toInstant(), calendar)) {
            factories().forEach((name, factory) -> {
                for (boolean unbound : new boolean[] {false, true}) {
                    for (boolean literal : new boolean[] {false, true}) {
                        String result;
                        try (EntityManager em = factory.createEntityManager()) {
                            result = idsWithTime(em, value, literal, unbound).toString();
                        } catch (RuntimeException e) {
                            result = e.toString().lines().findFirst().orElse("");
                        }
                        if (!result.equals("[3]")) {
                            wrong.add(value.getClass().getSimpleName() + (literal ? " literal, " : " parameter, ") + name
                                    + (unbound ? ", hint: " : ": ") + result);
                        }
                    }
                }
            });
        }
        assertEquals("", String.join("\n", wrong));
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static List<Integer> idsWithTime(EntityManager em, Object value, boolean literal, boolean unbound) {
        CriteriaBuilder cb = em.getCriteriaBuilder();
        CriteriaQuery<Integer> query = cb.createQuery(Integer.class);
        Root<DateTimeQueryEntity> root = query.from(DateTimeQueryEntity.class);
        Expression time = cb.extract(LocalDateTimeField.TIME, root.<LocalDateTime>get("datetimeValue"));
        ParameterExpression parameter = cb.parameter(value.getClass(), "t");
        query.select(root.get("id")).where(cb.equal(time, literal ? cb.literal(value) : parameter));
        TypedQuery<Integer> typed = em.createQuery(query);
        if (!literal) {
            typed.setParameter("t", value);
        }
        if (unbound) {
            typed.setHint(QueryHints.BIND_PARAMETERS, HintValues.FALSE);
        }
        return typed.getResultList();
    }

    private void assertComparisons(EntityManagerFactory factory, boolean unbound) {
        Map<String, String> forms = new LinkedHashMap<>();
        forms.put(TIME + " = :t", "=");
        forms.put(":t = " + TIME, "=");
        forms.put(TIME + " IN (:t)", "=");
        forms.put(TIME + " IN (:t, :t)", "=");
        forms.put(TIME + " BETWEEN :t AND :t", "=");
        forms.put("NOT (" + TIME + " <> :t)", "=");
        forms.put("CASE WHEN " + TIME + " = :t THEN 1 ELSE 0 END = 1", "=");
        forms.put(TIME + " = :t AND " + TIME + " = e.timeValue", "=");
        forms.put(TIME + " IN (e.timeValue) AND " + TIME + " = :t", "=");
        forms.put(TIME + " <> :t", "<>");
        forms.put(":t <> " + TIME, "<>");
        forms.put(TIME + " NOT IN (:t)", "<>");
        forms.put(TIME + " NOT BETWEEN :t AND :t", "<>");
        forms.put("NOT (" + TIME + " = :t)", "<>");
        forms.put(TIME + " < :t", "<");
        forms.put(":t > " + TIME, "<");
        forms.put(TIME + " <= :t", "<=");
        forms.put(":t >= " + TIME, "<=");
        forms.put(TIME + " > :t", ">");
        forms.put(":t < " + TIME, ">");
        forms.put(TIME + " >= :t", ">=");
        forms.put(":t <= " + TIME, ">=");

        List<String> wrong = new ArrayList<>();
        forms.forEach((condition, relation) -> {
            for (int i = 0; i < TIMES.length; i++) {
                check(factory, wrong, condition, expected(relation, i), TIMES[i], unbound);
            }
        });
        assertEquals("", String.join("\n", wrong));
    }

    @Test
    public void testExtractWithLiteral() {
        Map<String, List<Integer>> forms = new LinkedHashMap<>();
        forms.put(TIME + " = {t '14:30:25'}", List.of(2));
        forms.put(TIME + " = {t '14:30:25.5'}", List.of(3));
        forms.put(TIME + " = {ts '2022-03-09 14:30:25.5'}", List.of(3));
        forms.put(TIME + " <> {t '14:30:25'}", List.of(0, 1, 3, 4));
        forms.put(TIME + " > {t '14:30:25'}", List.of(3, 4));
        forms.put("{t '14:30:25'} >= " + TIME, List.of(0, 1, 2));
        forms.put(TIME + " BETWEEN {t '14:30:25'} AND {t '14:30:25.5'}", List.of(2, 3));
        forms.put(TIME + " = COALESCE({t '14:30:25.5'}, e.timeValue)", List.of(3));
        forms.put(TIME + " IN ({t '14:30:25'}, {t '00:00:00'})", List.of(0, 2));
        forms.put(TIME + " NOT IN ({t '14:30:25'}, {t '00:00:00'})", List.of(1, 3, 4));
        List<String> wrong = new ArrayList<>();
        factories().forEach((name, factory) -> {
            List<String> wrongHere = new ArrayList<>();
            forms.forEach((condition, expected) -> {
                check(factory, wrongHere, condition, expected, null, false);
                check(factory, wrongHere, condition, expected, null, true);
            });
            wrongHere.forEach(message -> wrong.add(name + ", " + message));
        });
        assertEquals("", String.join("\n", wrong));
    }

    /** MySQL compares the values as text, because they are added after the SQL is printed. MariaDB compares them as TIME. */
    @Test
    public void testExtractWithCollectionParameter() {
        DatabasePlatform platform = emf.unwrap(Session.class).getPlatform();
        Assume.assumeFalse("Not supported on MySQL", platform.isMySQL() && !platform.isMariaDB());
        try (EntityManager em = emf.createEntityManager()) {
            assertEquals(List.of(0, 2), em.createQuery(
                    "SELECT e.id FROM DateTimeQueryEntity e WHERE " + TIME + " IN :times ORDER BY e.id", Integer.class)
                    .setParameter("times", List.of(TIMES[0], TIMES[2])).getResultList());
            assertEquals(List.of(1, 3, 4), em.createQuery(
                    "SELECT e.id FROM DateTimeQueryEntity e WHERE " + TIME + " NOT IN :times ORDER BY e.id", Integer.class)
                    .setParameter("times", List.of(TIMES[0], TIMES[2])).getResultList());
        }
    }

    @Test
    public void testHavingAndSubquery() {
        List<String> wrong = new ArrayList<>();
        try (EntityManager em = emf.createEntityManager()) {
            for (int i = 0; i < TIMES.length; i++) {
                List<Integer> ids = em.createQuery("SELECT e.id FROM DateTimeQueryEntity e GROUP BY e.id, e.datetimeValue HAVING "
                        + TIME + " = :t", Integer.class).setParameter("t", TIMES[i]).getResultList();
                if (!ids.equals(List.of(i))) {
                    wrong.add("HAVING " + TIMES[i] + ": " + ids);
                }
            }
        }
        check(wrong, TIME + " = (SELECT x.timeValue FROM DateTimeQueryEntity x WHERE x.id = 2)", List.of(2), null, false);
        check(wrong, TIME + " IN (SELECT x.timeValue FROM DateTimeQueryEntity x WHERE x.id IN (0, 2))", List.of(0, 2), null, false);
        assertEquals("", String.join("\n", wrong));
    }

    @Test
    public void testCriteria() {
        List<String> wrong = new ArrayList<>();
        try (EntityManager em = emf.createEntityManager()) {
            CriteriaBuilder cb = em.getCriteriaBuilder();
            for (int i = 0; i < TIMES.length; i++) {
                LocalTime value = TIMES[i];
                for (int form = 0; form < 6; form++) {
                    CriteriaQuery<Integer> query = cb.createQuery(Integer.class);
                    Root<DateTimeQueryEntity> root = query.from(DateTimeQueryEntity.class);
                    Expression<LocalTime> time = cb.extract(LocalDateTimeField.TIME, root.<LocalDateTime>get("datetimeValue"));
                    ParameterExpression<LocalTime> parameter = cb.parameter(LocalTime.class, "t");
                    Predicate predicate = switch (form) {
                        case 0 -> cb.equal(time, value);
                        case 1 -> cb.equal(cb.literal(value), time);
                        case 2 -> cb.between(time, value, value);
                        case 3 -> time.in(value);
                        case 4 -> cb.equal(time, parameter);
                        default -> cb.lessThanOrEqualTo(time, value);
                    };
                    query.select(root.<Integer>get("id")).where(predicate).orderBy(cb.asc(root.get("id")));
                    TypedQuery<Integer> typed = em.createQuery(query);
                    if (form == 4) {
                        typed.setParameter("t", value);
                    }
                    List<Integer> expected = expected(form == 5 ? "<=" : "=", i);
                    try {
                        List<Integer> ids = typed.getResultList();
                        if (!ids.equals(expected)) {
                            wrong.add("form " + form + " with " + value + ": expected " + expected + " but was " + ids);
                        }
                    } catch (RuntimeException e) {
                        wrong.add("form " + form + " with " + value + ": " + firstLines(e));
                    }
                }
            }
        }
        assertEquals("", String.join("\n", wrong));
    }

    /** A comparison with a null parameter is unknown, so it finds nothing. */
    @Test
    public void testNullParameter() {
        List<String> wrong = new ArrayList<>();
        for (String condition : new String[] {" = :t", " <> :t", " BETWEEN :t AND :t"}) {
            try (EntityManager em = emf.createEntityManager()) {
                List<Integer> ids = em.createQuery("SELECT e.id FROM DateTimeQueryEntity e WHERE " + TIME + condition,
                        Integer.class).setParameter("t", null).getResultList();
                if (!ids.isEmpty()) {
                    wrong.add(condition + ": " + ids);
                }
            } catch (RuntimeException e) {
                wrong.add(condition + ": " + firstLines(e));
            }
        }
        assertEquals("", String.join("\n", wrong));
    }

    /** A row or a list value that is NULL makes the comparison unknown. */
    @Test
    public void testNullRowsAndListValues() {
        LocalDate date = LocalDate.of(2022, 3, 9);
        inTransaction(em -> {
            em.persist(new DateTimeQueryEntity(5, null, date, LocalDateTime.of(date, TIMES[2])));
            em.persist(new DateTimeQueryEntity(6, TIMES[2], date, null));
        });
        List<String> wrong = new ArrayList<>();
        for (boolean unbound : new boolean[] {false, true}) {
            check(wrong, TIME + " = :t", List.of(2, 5), TIMES[2], unbound);
            check(wrong, TIME + " <> :t", List.of(0, 1, 3, 4), TIMES[2], unbound);
            check(wrong, "NOT (" + TIME + " = :t)", List.of(0, 1, 3, 4), TIMES[2], unbound);
            check(wrong, TIME + " NOT BETWEEN :t AND :t", List.of(0, 1, 3, 4), TIMES[2], unbound);
            check(wrong, TIME + " NOT IN (:t)", List.of(0, 1, 3, 4), TIMES[2], unbound);
            check(wrong, TIME + " IN (:t, NULL)", List.of(2, 5), TIMES[2], unbound);
            check(wrong, TIME + " NOT IN (:t, NULL)", List.of(), TIMES[2], unbound);
            check(wrong, TIME + " IN (e.timeValue, :t)", List.of(0, 1, 2, 3, 4, 5), TIMES[2], unbound);
            check(wrong, TIME + " NOT IN (e.timeValue, :t)", List.of(), TIMES[2], unbound);
            check(wrong, ":t IN (" + TIME + ", e.timeValue)", List.of(2, 5, 6), TIMES[2], unbound);
            check(wrong, ":t BETWEEN " + TIME + " AND " + TIME, List.of(2, 5), TIMES[2], unbound);
            check(wrong, TIME + " IS NULL OR " + TIME + " = :t", List.of(2, 5, 6), TIMES[2], unbound);
        }
        assertEquals("", String.join("\n", wrong));
    }

    @Test
    public void testJoinConditionAndQuantifiedSubquery() {
        List<String> wrong = new ArrayList<>();
        try (EntityManager em = emf.createEntityManager()) {
            assertEquals(List.of(2), em.createQuery("SELECT x.id FROM DateTimeQueryEntity e JOIN DateTimeQueryEntity x ON "
                    + "x.id = e.id AND EXTRACT(TIME FROM x.datetimeValue) = :t", Integer.class)
                    .setParameter("t", TIMES[2]).getResultList());
            assertEquals(List.of(2), em.createQuery("SELECT x.id FROM DateTimeQueryEntity e LEFT JOIN DateTimeQueryEntity x ON "
                    + "x.id = e.id AND EXTRACT(TIME FROM x.datetimeValue) IN (:t) WHERE x.id IS NOT NULL", Integer.class)
                    .setParameter("t", TIMES[2]).getResultList());
        }
        check(wrong, TIME + " = ANY (SELECT x.timeValue FROM DateTimeQueryEntity x WHERE x.id IN (0, 2))", List.of(0, 2), null, false);
        check(wrong, TIME + " >= ALL (SELECT x.timeValue FROM DateTimeQueryEntity x WHERE x.id IN (0, 3))", List.of(3, 4), null, false);
        check(wrong, "EXISTS (SELECT x FROM DateTimeQueryEntity x WHERE x.id = e.id AND EXTRACT(TIME FROM x.datetimeValue) = :t)",
                List.of(2), TIMES[2], false);
        assertEquals("", String.join("\n", wrong));
    }

    @Test
    public void testBulkUpdateAndDelete() {
        inTransaction(em -> assertEquals(1, em.createQuery("UPDATE DateTimeQueryEntity e SET e.dateValue = NULL WHERE " + TIME + " = :t")
                .setParameter("t", TIMES[3]).executeUpdate()));
        inTransaction(em -> assertEquals(2, em.createQuery("DELETE FROM DateTimeQueryEntity e WHERE " + TIME + " IN (:t, :u)")
                .setParameter("t", TIMES[0]).setParameter("u", TIMES[3]).executeUpdate()));
        List<String> wrong = new ArrayList<>();
        check(wrong, "e.id >= 0", List.of(1, 2, 4), null, false);
        assertEquals("", String.join("\n", wrong));
    }

    /** The column has fewer fraction digits than TIME(6). */
    @Test
    public void testColumnPrecision() {
        List<String> wrong = new ArrayList<>();
        try {
            for (int digits : new int[] {3, 0}) {
                inTransaction(em -> {
                    em.createQuery("DELETE FROM DateTimeQueryEntity e WHERE e.id IN (1, 3, 4)").executeUpdate();
                    em.createNativeQuery("ALTER TABLE DATETIMEQUERYENTITY MODIFY DATETIMEVALUE DATETIME(" + digits + ")").executeUpdate();
                });
                for (String condition : new String[] {" = :t", " IN (:t)", " IN (:t, :t)", " BETWEEN :t AND :t"}) {
                    check(wrong, TIME + condition, List.of(2), TIMES[2], false);
                }
            }
        } finally {
            inTransaction(em -> em.createNativeQuery("ALTER TABLE DATETIMEQUERYENTITY MODIFY DATETIMEVALUE DATETIME(6)").executeUpdate());
        }
        assertEquals("", String.join("\n", wrong));
    }

    @Test
    public void testUpdateAndReadTimeColumn() {
        for (LocalTime time : TIMES) {
            for (String bind : new String[] {HintValues.TRUE, HintValues.FALSE}) {
                inTransaction(em -> assertEquals(1, em.createQuery("UPDATE DateTimeQueryEntity e SET e.timeValue = :t WHERE e.id = 1")
                        .setParameter("t", time).setHint(QueryHints.BIND_PARAMETERS, bind).executeUpdate()));
                try (EntityManager em = emf.createEntityManager()) {
                    assertEquals(time, em.find(DateTimeQueryEntity.class, 1).getTimeValue());
                }
            }
        }
    }

    /** A LocalTime can be mapped to an existing DATETIME column. */
    @Test
    public void testLocalTimeInDateTimeColumn() {
        inTransaction(em -> {
            em.createNativeQuery("DROP TABLE IF EXISTS TIME_IN_DATETIME").executeUpdate();
            em.createNativeQuery("CREATE TABLE TIME_IN_DATETIME (ID INTEGER PRIMARY KEY, TIMEVALUE DATETIME(6))").executeUpdate();
        });
        try (EntityManager em = dateTimeColumnEmf.createEntityManager()) {
            em.getTransaction().begin();
            for (int i = 0; i < TIMES.length; i++) {
                em.persist(new TimeInDateTimeColumn(i, TIMES[i]));
            }
            em.getTransaction().commit();
            em.clear();
            for (int i = 0; i < TIMES.length; i++) {
                assertEquals(TIMES[i], em.find(TimeInDateTimeColumn.class, i).timeValue);
                assertEquals(List.of(i), em.createQuery("SELECT e.id FROM TimeInDateTimeColumn e WHERE e.timeValue = :t", Integer.class)
                        .setParameter("t", TIMES[i]).getResultList());
            }
        } finally {
            inTransaction(em -> em.createNativeQuery("DROP TABLE TIME_IN_DATETIME").executeUpdate());
        }
    }

    private boolean isMySQLOrMariaDB() {
        DatabasePlatform platform = emf.unwrap(Session.class).getPlatform();
        return platform.isMySQL() || platform.isMariaDB();
    }

    private void check(List<String> wrong, String condition, List<Integer> expected, LocalTime value, boolean unbound) {
        check(emf, wrong, condition, expected, value, unbound);
    }

    private static void check(EntityManagerFactory factory, List<String> wrong, String condition, List<Integer> expected,
            LocalTime value, boolean unbound) {
        String message = condition + (value == null ? "" : " with " + value) + ": ";
        try (EntityManager em = factory.createEntityManager()) {
            TypedQuery<Integer> query = em.createQuery(
                    "SELECT e.id FROM DateTimeQueryEntity e WHERE " + condition + " ORDER BY e.id", Integer.class);
            if (value != null) {
                query.setParameter("t", value);
            }
            if (unbound) {
                query.setHint(QueryHints.BIND_PARAMETERS, HintValues.FALSE);
            }
            List<Integer> ids = query.getResultList();
            if (!ids.equals(expected)) {
                wrong.add(message + "expected " + expected + " but was " + ids);
            }
        } catch (RuntimeException e) {
            wrong.add(message + firstLines(e));
        }
    }

    private static String firstLines(RuntimeException e) {
        return e.toString().lines().filter(line -> !line.isBlank()).limit(3).toList().toString();
    }

    // TIMES is in ascending order and the index is the id
    private static List<Integer> expected(String relation, int index) {
        List<Integer> ids = new ArrayList<>();
        for (int id = 0; id < TIMES.length; id++) {
            boolean matches = switch (relation) {
                case "=" -> id == index;
                case "<>" -> id != index;
                case "<" -> id < index;
                case "<=" -> id <= index;
                case ">" -> id > index;
                default -> id >= index;
            };
            if (matches) {
                ids.add(id);
            }
        }
        return ids;
    }

    private void inTransaction(Consumer<EntityManager> work) {
        try (EntityManager em = emf.createEntityManager()) {
            em.getTransaction().begin();
            try {
                work.accept(em);
                em.getTransaction().commit();
            } finally {
                if (em.getTransaction().isActive()) {
                    em.getTransaction().rollback();
                }
            }
        }
    }

    @Entity(name = "TimeInDateTimeColumn")
    @Table(name = "TIME_IN_DATETIME")
    public static class TimeInDateTimeColumn {
        @Id
        private int id;

        private LocalTime timeValue;

        public TimeInDateTimeColumn() {
        }

        TimeInDateTimeColumn(int id, LocalTime timeValue) {
            this.id = id;
            this.timeValue = timeValue;
        }
    }
}
