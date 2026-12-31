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

// Contributors:
//     12/30/2026-6.0 Doug Clarke
//       - #3496: AS OF query hint values
//     12/31/2026-6.0 Doug Clarke
//       - #3496: a SQL date is its day; a query reference reads as of the last AS OF hint
// Generated with the assistance of Claude Code (Anthropic)
package org.eclipse.persistence.jpa.test.history;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import jakarta.persistence.Entity;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Id;
import jakarta.persistence.NamedQuery;
import jakarta.persistence.Query;
import jakarta.persistence.QueryHint;
import jakarta.persistence.Table;
import jakarta.persistence.TypedQuery;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Root;

import org.eclipse.persistence.config.QueryHints;
import org.eclipse.persistence.exceptions.ConversionException;
import org.eclipse.persistence.exceptions.QueryException;
import org.eclipse.persistence.history.AsOfClause;
import org.eclipse.persistence.history.HistoryPolicy;
import org.eclipse.persistence.internal.databaseaccess.DatabasePlatform;
import org.eclipse.persistence.internal.jpa.EntityManagerFactoryImpl;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.jpa.JpaQuery;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.jpa.test.framework.Property;
import org.eclipse.persistence.queries.ObjectLevelReadQuery;
import org.eclipse.persistence.queries.ReadAllQuery;
import org.eclipse.persistence.sessions.Session;
import org.eclipse.persistence.sessions.SessionCustomizer;
import org.eclipse.persistence.sessions.server.ClientSession;
import org.eclipse.persistence.sessions.server.Server;
import org.junit.After;
import org.junit.Assume;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

/**
 * Values of the {@link QueryHints#AS_OF} and {@link QueryHints#AS_OF_SCN} hints, which read a single query
 * as of a past time. A historical session, which reads every query as of one time, is the main way to
 * read the past; the hints must still accept every reasonable value and must never leave a query as of
 * a time it was no longer asked for.
 * <ul>
 * <li>the time hint takes a String (JDBC or ISO 8601 form) or a date and time object;
 * <li>null or an empty String sets no AS OF, and removes an AS OF set before on the same query;
 * <li>the SCN hint takes a number or a String of digits that can be larger than an int;
 * <li>other values are refused, and leave the query as it was;
 * <li>a historical session's time wins over the hint, whatever its value.
 * </ul>
 * On Oracle the same hints are run against Flashback, in a persistence unit without a history policy.
 */
@RunWith(EmfRunner.class)
public class TestAsOfQueryHints {

    @Emf(name = "asOfHints", createTables = DDLGen.NONE,
            classes = {AhEmployee.class},
            properties = {
                    @Property(name = "eclipselink.session.customizer", value = "org.eclipse.persistence.jpa.test.history.TestAsOfQueryHints$Customizer"),
                    @Property(name = "eclipselink.cache.shared.default", value = "false")})
    private EntityManagerFactory emf;

    @Emf(name = "asOfHintsUnbound", createTables = DDLGen.NONE,
            classes = {AhEmployee.class},
            properties = {
                    @Property(name = "eclipselink.session.customizer", value = "org.eclipse.persistence.jpa.test.history.TestAsOfQueryHints$Customizer"),
                    @Property(name = "eclipselink.jdbc.bind-parameters", value = "false"),
                    @Property(name = "eclipselink.cache.shared.default", value = "false")})
    private EntityManagerFactory unboundEmf;

    /** No history policy in the project: Oracle Flashback is used only when no class has one. */
    @Emf(name = "asOfHintsFlashback", createTables = DDLGen.NONE, classes = {AhFlashback.class},
            properties = {@Property(name = "eclipselink.cache.shared.default", value = "false")})
    private EntityManagerFactory flashbackEmf;

    @Emf(name = "asOfHintsFlashbackUnbound", createTables = DDLGen.NONE, classes = {AhFlashback.class},
            properties = {@Property(name = "eclipselink.jdbc.bind-parameters", value = "false"),
                    @Property(name = "eclipselink.cache.shared.default", value = "false")})
    private EntityManagerFactory flashbackUnboundEmf;

    private static final String[] TABLES = {"AH_EMP_HIST", "AH_EMP", "AH_FLASH"};

    /** The start of the version with salary 100, which ended when the salary became 200. */
    private Timestamp first;

    @Before
    public void createTables() {
        dropTables();
        String ts = timestampType();
        execute("CREATE TABLE AH_EMP (ID BIGINT NOT NULL, NAME VARCHAR(40), SALARY INTEGER, PRIMARY KEY (ID))");
        execute("CREATE TABLE AH_EMP_HIST (ID BIGINT NOT NULL, NAME VARCHAR(40), SALARY INTEGER, ROW_START " + ts
                + " NOT NULL, ROW_END " + ts + ", PRIMARY KEY (ID, ROW_START))");
        inTransaction(em -> em.persist(new AhEmployee(10, "Ann", 100)));
        pause();
        inTransaction(em -> em.find(AhEmployee.class, 10L).setSalary(200));
        first = toTimestamp(single("SELECT ROW_START FROM AH_EMP_HIST WHERE SALARY = 100"));
    }

    @After
    public void dropTables() {
        for (String table : TABLES) {
            try {
                execute("DROP TABLE " + table);
            } catch (RuntimeException notThere) {
                // nothing to drop
            }
        }
    }

    /** Every String form and date and time type reads the version of that time, bound and unbound. */
    @Test
    public void testTimeValueTypes() {
        LocalDateTime local = first.toLocalDateTime();
        // a Date, a Calendar and a String with milliseconds hold no microseconds, so move past a start that has some
        Timestamp later = new Timestamp(first.getTime() + 1);
        Calendar calendar = Calendar.getInstance();
        calendar.setTimeInMillis(later.getTime());
        Calendar otherZone = Calendar.getInstance(java.util.TimeZone.getTimeZone("Pacific/Kiritimati"));
        otherZone.setTimeInMillis(later.getTime());
        Instant instant = first.toInstant();
        Object[] values = {first, new Date(later.getTime()), calendar, otherZone,
                local, instant, local.atZone(ZoneId.systemDefault()), local.atZone(ZoneId.systemDefault()).toOffsetDateTime(),
                // the same instant with another offset
                instant.atOffset(ZoneOffset.ofHours(14)), instant.atZone(ZoneId.of("America/St_Johns")),
                // JDBC forms, with spaces around, with '/' and with '-'
                first.toString(), " " + first + " ", first.toString().replace('-', '/'),
                // ISO 8601, local and with an offset
                local.toString(), instant.toString(), instant.atOffset(ZoneOffset.ofHours(-3)).toString()};
        for (EntityManagerFactory factory : factories()) {
            for (Object value : values) {
                assertEquals(value.getClass().getSimpleName() + " " + value, Integer.valueOf(100), salaryWithHint(factory, QueryHints.AS_OF, value));
            }
            // before the first version, and after the change
            assertNull(salaryWithHint(factory, QueryHints.AS_OF, new Timestamp(first.getTime() - 60_000)));
            assertNull("a date is its midnight, before the insert", salaryWithHint(factory, QueryHints.AS_OF, local.toLocalDate()));
            assertNull("a date is its midnight", salaryWithHint(factory, QueryHints.AS_OF, java.sql.Date.valueOf(local.toLocalDate())));
            assertNull("a date String is its midnight", salaryWithHint(factory, QueryHints.AS_OF, local.toLocalDate().toString()));
            assertEquals(Integer.valueOf(200), salaryWithHint(factory, QueryHints.AS_OF, LocalDateTime.now().plusMinutes(1)));
        }
    }

    // The next four tests are from the review of #3570.

    @Test
    public void testSqlDateWithTimeOfDay() {
        long millis = first.getTime() + 1;
        java.sql.Date day = new java.sql.Date(millis);
        for (EntityManagerFactory factory : factories()) {
            assertEquals(Integer.valueOf(100), salaryWithHint(factory, QueryHints.AS_OF, new Date(millis)));
            assertNull(salaryWithHint(factory, QueryHints.AS_OF, java.sql.Date.valueOf(day.toLocalDate())));
            assertNull("SQL DATE denotes midnight", salaryWithHint(factory, QueryHints.AS_OF, day));
        }
    }

    @Test
    public void testReferenceAfterClearingTimeWithScn() {
        try (EntityManager em = emf.createEntityManager()) {
            TypedQuery<AhEmployee> query = em.createQuery("SELECT e FROM AhEmployee e WHERE e.id = 10", AhEmployee.class)
                    .setHint(QueryHints.MAINTAIN_CACHE, "false").setHint(QueryHints.AS_OF, first.toString());
            assertEquals(Integer.valueOf(100), query.getSingleResult().salary);
            query.setHint(QueryHints.AS_OF_SCN, null);
            assertEquals(Integer.valueOf(200), query.getSingleResult().salary);
            var reference = emf.addNamedQuery("AhEmployee.clearedTime", query);
            assertEquals(Integer.valueOf(200), em.createNamedQuery("AhEmployee.clearedTime", AhEmployee.class).getSingleResult().salary);
            assertEquals("cleared time", Integer.valueOf(200), em.createQuery(reference).getSingleResult().salary);
        }
    }

    @Test
    public void testReferenceKeepsTimestampCopy() {
        try (EntityManager em = emf.createEntityManager()) {
            Timestamp time = Timestamp.from(first.toInstant());
            TypedQuery<AhEmployee> query = em.createQuery("SELECT e FROM AhEmployee e WHERE e.id = 10", AhEmployee.class)
                    .setHint(QueryHints.MAINTAIN_CACHE, "false").setHint(QueryHints.AS_OF, time);
            var reference = emf.addNamedQuery("AhEmployee.savedTime", query);
            time.setTime(first.getTime() - 60_000);
            assertEquals(Integer.valueOf(100), query.getSingleResult().salary);
            assertEquals(Integer.valueOf(100), em.createNamedQuery("AhEmployee.savedTime", AhEmployee.class).getSingleResult().salary);
            assertEquals("saved time", Integer.valueOf(100), em.createQuery(reference).getSingleResult().salary);
        }
    }

    @Test
    public void testReferenceAfterRejectedTime() {
        try (EntityManager em = emf.createEntityManager()) {
            TypedQuery<AhEmployee> query = em.createQuery("SELECT e FROM AhEmployee e WHERE e.id = 10", AhEmployee.class)
                    .setHint(QueryHints.MAINTAIN_CACHE, "false").setHint(QueryHints.AS_OF, first.toString());
            try {
                query.setHint(QueryHints.AS_OF, "garbage");
                fail("invalid time accepted");
            } catch (ConversionException expected) {
                assertEquals(ConversionException.INCORRECT_TIMESTAMP_FORMAT, expected.getErrorCode());
            }
            var reference = emf.addNamedQuery("AhEmployee.validTime", query);
            assertEquals(Integer.valueOf(100), query.getSingleResult().salary);
            assertEquals("last valid time", Integer.valueOf(100), em.createQuery(reference).getSingleResult().salary);
        }
    }

    /** A Timestamp keeps its nanoseconds: a time just before the start of a version is not in it. */
    @Test
    public void testTimestampKeepsItsFraction() {
        Timestamp before = new Timestamp(first.getTime());
        before.setNanos(first.getNanos());
        assertEquals(Integer.valueOf(100), salaryWithHint(emf, QueryHints.AS_OF, before));
        // the hint keeps its own copy of the Timestamp
        Timestamp changed = new Timestamp(first.getTime());
        changed.setNanos(first.getNanos());
        try (EntityManager em = emf.createEntityManager()) {
            Query query = em.createQuery("SELECT e FROM AhEmployee e WHERE e.id = 10")
                    .setHint(QueryHints.MAINTAIN_CACHE, "false").setHint(QueryHints.AS_OF, changed);
            changed.setTime(first.getTime() - 60_000);
            assertEquals(Integer.valueOf(100), ((AhEmployee) query.getSingleResult()).salary);
        }
        Assume.assumeTrue("the column holds a fraction", first.getNanos() > 0);
        Timestamp justBefore = Timestamp.from(first.toInstant().minusNanos(1000));
        assertNull(salaryWithHint(emf, QueryHints.AS_OF, justBefore));
        assertNull(salaryWithHint(emf, QueryHints.AS_OF, justBefore.toLocalDateTime()));
    }

    /**
     * A SQL date is a day: it reads as of its midnight, whatever time its milliseconds hold. A
     * {@link java.util.Date} keeps its time.
     */
    @Test
    public void testSqlDateIsItsDay() {
        java.time.LocalDate day = first.toLocalDateTime().toLocalDate();
        for (EntityManagerFactory factory : factories()) {
            assertNull("midnight, before the insert", salaryWithHint(factory, QueryHints.AS_OF, new java.sql.Date(first.getTime() + 1)));
            assertNull("midnight, before the insert", salaryWithHint(factory, QueryHints.AS_OF, java.sql.Date.valueOf(day)));
            java.sql.Date tomorrowWithTime = new java.sql.Date(Timestamp.valueOf(day.plusDays(1).atTime(23, 59)).getTime());
            assertEquals("midnight of tomorrow", Integer.valueOf(200), salaryWithHint(factory, QueryHints.AS_OF, tomorrowWithTime));
            assertEquals("a java.util.Date keeps its time", Integer.valueOf(100),
                    salaryWithHint(factory, QueryHints.AS_OF, new Date(first.getTime() + 1)));
        }
    }

    /**
     * The query keeps only the AS OF hint applied last, as the two replace each other, so a reference
     * to the query, which applies the hints again, reads as of the same time as the query. A value that
     * was refused is not kept.
     */
    @Test
    public void testReferenceReadsAsOfTheLastHint() {
        record Step(String hint, Object value) {}
        Object[][] cases = {
                // steps, then the salary the query, the named query and the reference read
                {List.of(new Step(QueryHints.AS_OF, first), new Step(QueryHints.AS_OF_SCN, null)), 200},
                {List.of(new Step(QueryHints.AS_OF, first), new Step(QueryHints.AS_OF_SCN, "")), 200},
                {List.of(new Step(QueryHints.AS_OF_SCN, null), new Step(QueryHints.AS_OF, first)), 100},
                {List.of(new Step(QueryHints.AS_OF, first), new Step(QueryHints.AS_OF, "")), 200},
                {List.of(new Step(QueryHints.AS_OF, first), new Step(QueryHints.AS_OF, null)), 200},
                {List.of(new Step(QueryHints.AS_OF, ""), new Step(QueryHints.AS_OF, first.toString())), 100},
                // refused values: the query keeps its AS OF, and the value is not applied again
                {List.of(new Step(QueryHints.AS_OF, first), new Step(QueryHints.AS_OF, "garbage")), 100},
                {List.of(new Step(QueryHints.AS_OF, first), new Step(QueryHints.AS_OF, 42)), 100},
                {List.of(new Step(QueryHints.AS_OF, first), new Step(QueryHints.AS_OF_SCN, "1.5")), 100},
                {List.of(new Step(QueryHints.AS_OF, "garbage")), 200}};
        int n = 0;
        for (EntityManagerFactory factory : factories()) {
            for (Object[] c : cases) {
                @SuppressWarnings("unchecked")
                List<Step> steps = (List<Step>) c[0];
                Integer expected = (Integer) c[1];
                String name = "AhEmployee.ref" + n++;
                try (EntityManager em = factory.createEntityManager()) {
                    TypedQuery<AhEmployee> query = em.createQuery("SELECT e FROM AhEmployee e WHERE e.id = 10", AhEmployee.class)
                            .setHint(QueryHints.MAINTAIN_CACHE, "false");
                    for (Step step : steps) {
                        try {
                            query.setHint(step.hint(), step.value());
                        } catch (IllegalArgumentException | ConversionException | QueryException refused) {
                            // the query keeps what it had
                        }
                    }
                    Map<String, Object> hints = query.getHints();
                    assertFalse(steps + " " + hints, hints.containsKey(QueryHints.AS_OF) && hints.containsKey(QueryHints.AS_OF_SCN));
                    assertEquals(steps + " query", expected, query.getSingleResult().salary);
                    var reference = factory.addNamedQuery(name, query);
                    assertEquals(steps + " reference", expected, em.createQuery(reference).getSingleResult().salary);
                    assertEquals(steps + " named query", expected,
                            em.createNamedQuery(name, AhEmployee.class).getSingleResult().salary);
                }
            }
        }
    }

    /** The query keeps its own copy of a mutable time, so a reference reads as of the time that was set. */
    @Test
    public void testReferenceKeepsItsOwnTime() {
        Timestamp timestamp = new Timestamp(first.getTime());
        timestamp.setNanos(first.getNanos());
        Date date = new Date(first.getTime() + 1);
        java.sql.Date sqlDate = new java.sql.Date(Timestamp.valueOf(LocalDateTime.now().plusDays(1)).getTime());
        Calendar calendar = Calendar.getInstance();
        calendar.setTimeInMillis(first.getTime() + 1);
        Object[][] cases = {{timestamp, 100}, {date, 100}, {calendar, 100}, {sqlDate, 200}};
        int n = 0;
        for (Object[] c : cases) {
            Object value = c[0];
            Integer expected = (Integer) c[1];
            String name = "AhEmployee.mutable" + n++;
            try (EntityManager em = emf.createEntityManager()) {
                TypedQuery<AhEmployee> query = em.createQuery("SELECT e FROM AhEmployee e WHERE e.id = 10", AhEmployee.class)
                        .setHint(QueryHints.MAINTAIN_CACHE, "false").setHint(QueryHints.AS_OF, value);
                move(value);
                Object kept = query.getHints().get(QueryHints.AS_OF);
                assertFalse(value.getClass().getSimpleName(), kept == value);
                var reference = emf.addNamedQuery(name, query);
                move(value);
                String type = value.getClass().getSimpleName();
                assertEquals(type + " query", expected, query.getSingleResult().salary);
                assertEquals(type + " reference", expected, em.createQuery(reference).getSingleResult().salary);
                assertEquals(type + " named query", expected, em.createNamedQuery(name, AhEmployee.class).getSingleResult().salary);
            }
        }
    }

    /** Moves a mutable time to before the first version. */
    private void move(Object value) {
        long before = first.getTime() - 86_400_000L * 2;
        if (value instanceof Date date) {
            date.setTime(before);
        } else if (value instanceof Calendar calendar) {
            calendar.setTimeInMillis(before);
        }
    }

    /** Null or an empty String sets no AS OF: the query reads the current data. */
    @Test
    public void testNullAndEmptySetNoAsOf() {
        for (String hint : List.of(QueryHints.AS_OF, QueryHints.AS_OF_SCN)) {
            assertEquals(hint, Integer.valueOf(200), salaryWithHint(emf, hint, null));
            assertEquals(hint, Integer.valueOf(200), salaryWithHint(emf, hint, ""));
            try (EntityManager em = emf.createEntityManager()) {
                // no maintain-cache hint needed, as there is no AS OF
                Query query = em.createQuery("SELECT e FROM AhEmployee e WHERE e.id = 10").setHint(hint, "");
                assertFalse(hint, asOfQuery(query).hasAsOfClause());
                assertEquals(hint, 200, ((AhEmployee) query.getSingleResult()).salary.intValue());
            }
        }
    }

    /** On a query used again, null or an empty String removes the AS OF set before, by either hint. */
    @Test
    public void testNullAndEmptyRemoveTheEarlierAsOf() {
        for (EntityManagerFactory factory : factories()) {
            try (EntityManager em = factory.createEntityManager()) {
                TypedQuery<AhEmployee> query = em.createQuery("SELECT e FROM AhEmployee e WHERE e.id = 10", AhEmployee.class)
                        .setHint(QueryHints.MAINTAIN_CACHE, "false").setHint(QueryHints.AS_OF, first);
                assertEquals(Integer.valueOf(100), query.getSingleResult().salary);
                query.setHint(QueryHints.AS_OF, "");
                assertEquals("empty", Integer.valueOf(200), query.getSingleResult().salary);
                query.setHint(QueryHints.AS_OF, first);
                assertEquals(Integer.valueOf(100), query.getSingleResult().salary);
                query.setHint(QueryHints.AS_OF, null);
                assertEquals("null", Integer.valueOf(200), query.getSingleResult().salary);
                query.setHint(QueryHints.AS_OF, first.toString());
                assertEquals(Integer.valueOf(100), query.getSingleResult().salary);
                // the SCN hint replaces the query's AS OF too
                query.setHint(QueryHints.AS_OF_SCN, null);
                assertEquals("SCN null", Integer.valueOf(200), query.getSingleResult().salary);
                query.setHint(QueryHints.AS_OF, first);
                query.setHint(QueryHints.AS_OF_SCN, "");
                assertEquals("SCN empty", Integer.valueOf(200), query.getSingleResult().salary);
            }
        }
    }

    /** The scenario of the review of #3548: the empty hint on a query that was read as of a time. */
    @Test
    public void testEmptyHintOnReusedQuery() {
        try (EntityManager em = emf.createEntityManager()) {
            var query = em.createQuery("SELECT e FROM AhEmployee e WHERE e.id = 10", AhEmployee.class)
                    .setHint(QueryHints.MAINTAIN_CACHE, "false").setHint(QueryHints.AS_OF, first);
            assertEquals(Integer.valueOf(100), query.getSingleResult().salary);
            query.setHint(QueryHints.AS_OF, "");
            assertEquals(Integer.valueOf(200), query.getSingleResult().salary);
        }
    }

    /** Values that are not a time are refused, and the query keeps the AS OF it had. */
    @Test
    public void testBadTimeValuesAreRefused() {
        Object[] conversion = {" ", "garbage", "2026-01-15T25:00:00", "2026-01-15Tnoon", "T10:00"};
        Object[] illegal = {42, 42L, 1.5, Boolean.TRUE, new java.sql.Time(first.getTime()), java.time.LocalTime.NOON,
                java.time.Duration.ofHours(1), new Object()};
        try (EntityManager em = emf.createEntityManager()) {
            TypedQuery<AhEmployee> query = em.createQuery("SELECT e FROM AhEmployee e WHERE e.id = 10", AhEmployee.class)
                    .setHint(QueryHints.MAINTAIN_CACHE, "false").setHint(QueryHints.AS_OF, first);
            for (Object bad : conversion) {
                try {
                    query.setHint(QueryHints.AS_OF, bad);
                    fail("[" + bad + "]");
                } catch (ConversionException expected) {
                    assertEquals("[" + bad + "]", ConversionException.INCORRECT_TIMESTAMP_FORMAT, expected.getErrorCode());
                }
                assertEquals("[" + bad + "] kept the AS OF", Integer.valueOf(100), query.getSingleResult().salary);
            }
            for (Object bad : illegal) {
                try {
                    query.setHint(QueryHints.AS_OF, bad);
                    fail("[" + bad + "]");
                } catch (IllegalArgumentException expected) {
                    assertTrue(expected.getMessage(), expected.getMessage().contains(QueryHints.AS_OF));
                }
                assertEquals("[" + bad + "] kept the AS OF", Integer.valueOf(100), query.getSingleResult().salary);
            }
        }
    }

    /** The SCN hint takes a long, as a number or digits, and refuses anything else. */
    @Test
    public void testScnValues() {
        try (EntityManager em = emf.createEntityManager()) {
            Query query = em.createQuery("SELECT e FROM AhEmployee e WHERE e.id = 10");
            Object[][] values = {{7, 7L}, {3_000_000_000L, 3_000_000_000L}, {"3000000000", 3_000_000_000L},
                    {" 12 ", 12L}, {Long.MAX_VALUE, Long.MAX_VALUE}, {BigInteger.valueOf(5), 5L}, {new BigDecimal("6"), 6L},
                    {(short) 8, 8L}, {"0", 0L}};
            for (Object[] value : values) {
                query.setHint(QueryHints.AS_OF_SCN, value[0]);
                AsOfClause clause = asOfQuery(query).getAsOfClause();
                assertTrue(String.valueOf(value[0]), asOfQuery(query).hasAsOfClause());
                assertEquals(String.valueOf(value[0]), value[1], clause.getValue());
            }
            for (Object bad : new Object[] {" ", "garbage", "1.5", 1.5, "99999999999999999999",
                    BigInteger.TEN.pow(20), "0x10", Boolean.TRUE}) {
                query.setHint(QueryHints.AS_OF_SCN, 9L);
                try {
                    query.setHint(QueryHints.AS_OF_SCN, bad);
                    fail("[" + bad + "]");
                } catch (QueryException expected) {
                    assertEquals(QueryException.QUERY_HINT_CONTAINED_INVALID_INTEGER_VALUE, expected.getErrorCode());
                }
                assertEquals("[" + bad + "] kept the SCN", 9L, asOfQuery(query).getAsOfClause().getValue());
            }
            query.setHint(QueryHints.AS_OF_SCN, null);
            assertFalse(asOfQuery(query).hasAsOfClause());
        }
    }

    /** A hint in a named query; removing it from one query leaves the named query as it was. */
    @Test
    public void testNamedQueryHint() {
        try (EntityManager em = emf.createEntityManager()) {
            assertTrue("as of 2000, before the insert", em.createNamedQuery("AhEmployee.asOf2000").getResultList().isEmpty());
            Query query = em.createNamedQuery("AhEmployee.asOf2000").setHint(QueryHints.AS_OF, "");
            assertEquals(1, query.getResultList().size());
            assertTrue("the named query keeps its hint", em.createNamedQuery("AhEmployee.asOf2000").getResultList().isEmpty());
            assertEquals(1, em.createNamedQuery("AhEmployee.asOf2000").setHint(QueryHints.AS_OF, first).getResultList().size());
        }
        try (EntityManager em = emf.createEntityManager()) {
            assertTrue("another entity manager", em.createNamedQuery("AhEmployee.asOf2000").getResultList().isEmpty());
        }
    }

    /** The hints on find, a criteria query and a report query. */
    @Test
    public void testFindCriteriaAndReportQuery() {
        try (EntityManager em = emf.createEntityManager()) {
            AhEmployee found = em.find(AhEmployee.class, 10L, Map.of(QueryHints.AS_OF, first.toLocalDateTime(), QueryHints.MAINTAIN_CACHE, "false"));
            assertEquals(Integer.valueOf(100), found.salary);
        }
        try (EntityManager em = emf.createEntityManager()) {
            Map<String, Object> current = new java.util.HashMap<>();
            current.put(QueryHints.AS_OF, null);
            assertEquals(Integer.valueOf(200), em.find(AhEmployee.class, 10L, current).salary);
        }
        try (EntityManager em = emf.createEntityManager()) {
            CriteriaBuilder cb = em.getCriteriaBuilder();
            CriteriaQuery<AhEmployee> criteria = cb.createQuery(AhEmployee.class);
            Root<AhEmployee> root = criteria.from(AhEmployee.class);
            criteria.where(cb.equal(root.get("id"), 10L));
            TypedQuery<AhEmployee> query = em.createQuery(criteria).setHint(QueryHints.MAINTAIN_CACHE, "false")
                    .setHint(QueryHints.AS_OF, first.toInstant());
            assertEquals(Integer.valueOf(100), query.getSingleResult().salary);
            query.setHint(QueryHints.AS_OF, "");
            assertEquals(Integer.valueOf(200), query.getSingleResult().salary);
        }
        try (EntityManager em = emf.createEntityManager()) {
            Query report = em.createQuery("SELECT e.salary FROM AhEmployee e WHERE e.id = 10")
                    .setHint(QueryHints.MAINTAIN_CACHE, "false").setHint(QueryHints.AS_OF, first);
            assertEquals(100, ((Number) report.getSingleResult()).intValue());
            report.setHint(QueryHints.AS_OF, null);
            assertEquals(200, ((Number) report.getSingleResult()).intValue());
        }
    }

    /** The hint replaces an AS OF written in the JPQL; null or an empty String removes it. */
    @Test
    public void testHintReplacesJpqlAsOf() {
        try (EntityManager em = emf.createEntityManager()) {
            Query query = em.createQuery("SELECT e FROM AhEmployee e AS OF :t WHERE e.id = 10").setParameter("t", first);
            assertEquals(Integer.valueOf(100), ((AhEmployee) query.getSingleResult()).salary);
            query.setHint(QueryHints.AS_OF, "2000/01/01 00:00:00");
            assertTrue(query.getResultList().isEmpty());
            query.setHint(QueryHints.AS_OF, null);
            assertEquals(Integer.valueOf(200), ((AhEmployee) query.getSingleResult()).salary);
        }
    }

    /** The hints are for read queries only, also with null. */
    @Test
    public void testHintsOnOtherQueriesAreRefused() {
        try (EntityManager em = emf.createEntityManager()) {
            for (String hint : List.of(QueryHints.AS_OF, QueryHints.AS_OF_SCN)) {
                for (Object value : new Object[] {null, "", first.toString()}) {
                    for (Query query : List.of(em.createQuery("UPDATE AhEmployee e SET e.salary = 1"),
                            em.createNativeQuery("SELECT ID FROM AH_EMP"))) {
                        try {
                            query.setHint(hint, value);
                            fail(hint + " [" + value + "]");
                        } catch (IllegalArgumentException expected) {
                            // not a read of objects
                        }
                    }
                }
            }
        }
        assertEquals(200, ((Number) single("SELECT SALARY FROM AH_EMP WHERE ID = 10")).intValue());
    }

    /** A historical session reads every query as of its time, whatever AS OF hint the query has. */
    @Test
    public void testHistoricalSessionWinsOverTheHint() {
        ClientSession client = ((Server) session(emf)).acquireClientSession();
        try {
            Session historical = client.acquireHistoricalSession(new AsOfClause(first));
            try (EntityManager em = emf.createEntityManager()) {
                for (Object value : new Object[] {null, "", new Timestamp(first.getTime() - 60_000), LocalDateTime.now().plusMinutes(1)}) {
                    Query query = em.createQuery("SELECT e FROM AhEmployee e WHERE e.id = 10").setHint(QueryHints.AS_OF, value);
                    ObjectLevelReadQuery databaseQuery = (ObjectLevelReadQuery) asOfQuery(query).clone();
                    Object result = historical.executeQuery(databaseQuery);
                    AhEmployee employee = (AhEmployee) (result instanceof List<?> list ? list.get(0) : result);
                    assertEquals("[" + value + "]", Integer.valueOf(100), employee.salary);
                }
            }
            ReadAllQuery all = new ReadAllQuery(AhEmployee.class);
            all.setAsOfClause(AsOfClause.NO_CLAUSE);
            assertEquals(Integer.valueOf(100), ((AhEmployee) ((List<?>) historical.executeQuery(all)).get(0)).salary);
        } finally {
            client.release();
        }
    }

    /** Oracle Flashback, in a persistence unit without a history policy, with each hint and its values. */
    @Test
    public void testOracleFlashback() throws Exception {
        Assume.assumeTrue("Oracle Flashback", platform().isOracle());
        execute("CREATE TABLE AH_FLASH (ID NUMBER(19) NOT NULL, SALARY INTEGER, PRIMARY KEY (ID))");
        // Flashback can't read a table as of a time a few seconds after its creation (ORA-01466)
        Thread.sleep(8000);
        execute("INSERT INTO AH_FLASH (ID, SALARY) VALUES (10, 100)");
        // the SCN of the insert's commit, which needs no privilege to read
        Number scn = (Number) single("SELECT ORA_ROWSCN FROM AH_FLASH WHERE ID = 10");
        // Flashback maps a time to an SCN only to a few seconds: take a time it already reads the insert at
        Timestamp time = null;
        for (int attempt = 0; (time == null) && (attempt < 30); attempt++) {
            Thread.sleep(1000);
            Timestamp candidate = toTimestamp(single("SELECT LOCALTIMESTAMP FROM DUAL"));
            try {
                Object salary = single("SELECT SALARY FROM AH_FLASH AS OF TIMESTAMP TO_TIMESTAMP('" + candidate
                        + "', 'YYYY-MM-DD HH24:MI:SS.FF') WHERE ID = 10");
                time = ((Number) salary).intValue() == 100 ? candidate : null;
            } catch (RuntimeException | AssertionError notYet) {
                // ORA-01466 or ORA-08176 while the time maps to before the table, or no row yet
            }
        }
        assertTrue("Flashback reads the insert", time != null);
        Thread.sleep(1000);
        execute("UPDATE AH_FLASH SET SALARY = 200 WHERE ID = 10");
        for (EntityManagerFactory factory : List.of(flashbackEmf, flashbackUnboundEmf)) {
            for (Object value : new Object[] {scn.longValue(), scn.toString(), scn}) {
                assertEquals(String.valueOf(value), Integer.valueOf(100), flashbackSalary(factory, QueryHints.AS_OF_SCN, value));
            }
            for (Object value : new Object[] {time, time.toLocalDateTime(), time.toString(), time.toLocalDateTime().toString()}) {
                assertEquals(String.valueOf(value), Integer.valueOf(100), flashbackSalary(factory, QueryHints.AS_OF, value));
            }
            for (String hint : List.of(QueryHints.AS_OF, QueryHints.AS_OF_SCN)) {
                assertEquals(Integer.valueOf(200), flashbackSalary(factory, hint, null));
                assertEquals(Integer.valueOf(200), flashbackSalary(factory, hint, ""));
            }
            try (EntityManager em = factory.createEntityManager()) {
                TypedQuery<AhFlashback> query = em.createQuery("SELECT f FROM AhFlashback f WHERE f.id = 10", AhFlashback.class)
                        .setHint(QueryHints.MAINTAIN_CACHE, "false").setHint(QueryHints.AS_OF_SCN, scn.longValue());
                assertEquals(Integer.valueOf(100), query.getSingleResult().salary);
                query.setHint(QueryHints.AS_OF_SCN, "");
                assertEquals(Integer.valueOf(200), query.getSingleResult().salary);
            }
        }
    }

    /**
     * Bound parameters, and literals. On SQL Server a {ts} literal is a DATETIME, which rounds to 1/300 of a
     * second, so a literal time can fall before the start it was read from; that is the platform's literal,
     * not the hint, and is left out here.
     */
    private List<EntityManagerFactory> factories() {
        return platform().isSQLServer() ? List.of(emf) : List.of(emf, unboundEmf);
    }

    private Integer flashbackSalary(EntityManagerFactory factory, String hint, Object value) {
        try (EntityManager em = factory.createEntityManager()) {
            List<?> result = em.createQuery("SELECT f FROM AhFlashback f WHERE f.id = 10").setHint(hint, value)
                    .setHint(QueryHints.MAINTAIN_CACHE, "false").getResultList();
            return result.isEmpty() ? null : ((AhFlashback) result.get(0)).salary;
        }
    }

    private static Integer salaryWithHint(EntityManagerFactory factory, String hint, Object value) {
        try (EntityManager em = factory.createEntityManager()) {
            List<?> result = em.createQuery("SELECT e FROM AhEmployee e WHERE e.id = 10").setHint(hint, value)
                    .setHint(QueryHints.MAINTAIN_CACHE, "false").getResultList();
            return result.isEmpty() ? null : ((AhEmployee) result.get(0)).salary;
        }
    }

    private static ObjectLevelReadQuery asOfQuery(Query query) {
        return (ObjectLevelReadQuery) query.unwrap(JpaQuery.class).getDatabaseQuery();
    }

    private static Timestamp toTimestamp(Object value) {
        if (value instanceof LocalDateTime dateTime) {
            return Timestamp.valueOf(dateTime);
        }
        if (value instanceof Timestamp timestamp) {
            return timestamp;
        }
        try {
            // Oracle's own TIMESTAMP type
            return (Timestamp) value.getClass().getMethod("timestampValue").invoke(value);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(value.getClass().getName(), e);
        }
    }

    private Object single(String sql) {
        try (EntityManager em = emf.createEntityManager()) {
            List<?> rows = em.createNativeQuery(sql).getResultList();
            assertEquals(sql, 1, rows.size());
            Object row = rows.get(0);
            return row instanceof Object[] array ? array[0] : row;
        }
    }

    private void execute(String sql) {
        // Oracle has no BIGINT
        String ddl = platform().isOracle() ? sql.replace(" BIGINT", " NUMBER(19)") : sql;
        inTransaction(em -> em.createNativeQuery(ddl).executeUpdate());
    }

    private DatabasePlatform platform() {
        return session(emf).getPlatform();
    }

    private String timestampType() {
        DatabasePlatform platform = platform();
        return platform.isMySQL() || platform.isMariaDB() ? "DATETIME(6)" : platform.isSQLServer() ? "DATETIME2" : "TIMESTAMP";
    }

    private static AbstractSession session(EntityManagerFactory factory) {
        return factory.unwrap(EntityManagerFactoryImpl.class).getDatabaseSession();
    }

    /** Lets the clock move on. */
    private static void pause() {
        try {
            Thread.sleep(50);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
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

    /** History for the employee, with the local clock. */
    public static class Customizer implements SessionCustomizer {
        @Override
        public void customize(Session session) {
            HistoryPolicy policy = new HistoryPolicy();
            policy.addHistoryTableName("AH_EMP", "AH_EMP_HIST");
            policy.addStartFieldName("ROW_START");
            policy.addEndFieldName("ROW_END");
            session.getDescriptor(AhEmployee.class).setHistoryPolicy(policy);
        }
    }

    @Entity(name = "AhEmployee")
    @Table(name = "AH_EMP")
    @NamedQuery(name = "AhEmployee.asOf2000", query = "SELECT e FROM AhEmployee e WHERE e.id = 10",
            hints = {@QueryHint(name = QueryHints.AS_OF, value = "2000/01/01 00:00:00"),
                    @QueryHint(name = QueryHints.MAINTAIN_CACHE, value = "false")})
    public static class AhEmployee {
        @Id
        Long id;
        String name;
        Integer salary;

        public AhEmployee() {
        }

        AhEmployee(long id, String name, int salary) {
            this.id = id;
            this.name = name;
            this.salary = salary;
        }

        void setSalary(int salary) {
            this.salary = salary;
        }
    }

    /** No history policy: only Oracle Flashback reads its past. */
    @Entity(name = "AhFlashback")
    @Table(name = "AH_FLASH")
    public static class AhFlashback {
        @Id
        Long id;
        Integer salary;
    }
}
