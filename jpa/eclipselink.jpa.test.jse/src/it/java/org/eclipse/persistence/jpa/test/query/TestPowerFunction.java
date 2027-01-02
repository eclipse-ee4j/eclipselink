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

import java.math.BigDecimal;
import java.util.List;
import java.util.function.Consumer;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.PersistenceException;
import jakarta.persistence.TypedQuery;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.ParameterExpression;
import jakarta.persistence.criteria.Root;

import org.eclipse.persistence.config.HintValues;
import org.eclipse.persistence.config.QueryHints;
import org.eclipse.persistence.jpa.test.criteria.model.NumberEntity;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.platform.database.DatabasePlatform;
import org.eclipse.persistence.sessions.Session;
import org.junit.After;
import org.junit.Assume;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;

/**
 * JPQL POWER with every sign of the base and the exponent, as columns and as parameters.
 * Derby has no POWER function, so its platform prints an emulation that has to handle each of these cases.
 */
@RunWith(EmfRunner.class)
public class TestPowerFunction {

    @Emf(createTables = DDLGen.DROP_CREATE, classes = {NumberEntity.class})
    private EntityManagerFactory emf;

    private static final double[] BASES = {2D, 0.5D, 1D, 2.5D, 0D, -1D, -2D, -0.5D, -2.5D};
    private static final double[] EXPONENTS = {0D, 1D, 2D, 3D, -1D, -2D, -3D, 0.5D, -1.5D};
    private static final int NULL_ID = 100;
    // A NULL base with a fractional exponent column
    private static final int NULL_BASE_HALF_ID = 101;
    private static final int NULL_BASE_MINUS_ONE_AND_HALF_ID = 102;

    // doubleValue is the base, bdValue the exponent, and longValue the base without its fraction
    @Before
    public void setup() {
        inTransaction(em -> {
            for (int i = 0; i < BASES.length; i++) {
                em.persist(new NumberEntity(i, (long) BASES[i], (float) BASES[i], BASES[i], BigDecimal.valueOf(EXPONENTS[i])));
            }
            em.persist(new NumberEntity(NULL_ID, null, null, null, null));
            em.persist(new NumberEntity(NULL_BASE_HALF_ID, null, null, null, new BigDecimal("0.5")));
            em.persist(new NumberEntity(NULL_BASE_MINUS_ONE_AND_HALF_ID, null, null, null, new BigDecimal("-1.5")));
        });
    }

    @After
    public void cleanup() {
        inTransaction(em -> em.createQuery("DELETE FROM NumberEntity e").executeUpdate());
    }

    @Test
    public void testColumnBaseWithParameterExponent() {
        try (EntityManager em = emf.createEntityManager()) {
            for (int i = 0; i < BASES.length; i++) {
                for (double exponent : EXPONENTS) {
                    if (isDefined(BASES[i], exponent)) {
                        assertPower(BASES[i], exponent, em.createQuery(
                                "SELECT POWER(e.doubleValue, :exponent) FROM NumberEntity e WHERE e.id = :id", Double.class)
                                .setParameter("exponent", exponent).setParameter("id", i).getSingleResult());
                    }
                }
            }
        }
    }

    // A fractional base must not be truncated to the type of a literal that it is compared with.
    @Test
    public void testParameterBaseWithColumnExponent() {
        try (EntityManager em = emf.createEntityManager()) {
            for (double base : BASES) {
                for (int i = 0; i < EXPONENTS.length; i++) {
                    if (isDefined(base, EXPONENTS[i])) {
                        assertPower(base, EXPONENTS[i], em.createQuery(
                                "SELECT POWER(:base, e.bdValue) FROM NumberEntity e WHERE e.id = :id", Double.class)
                                .setParameter("base", base).setParameter("id", i).getSingleResult());
                    }
                }
            }
        }
    }

    @Test
    public void testIntegerBaseColumn() {
        try (EntityManager em = emf.createEntityManager()) {
            for (int i = 0; i < BASES.length; i++) {
                for (int exponent = 0; exponent <= 3; exponent++) {
                    if (isDefined((long) BASES[i], exponent)) {
                        assertPower((long) BASES[i], exponent, em.createQuery(
                                "SELECT POWER(e.longValue, :exponent) FROM NumberEntity e WHERE e.id = :id", Double.class)
                                .setParameter("exponent", exponent).setParameter("id", i).getSingleResult());
                    }
                }
            }
        }
    }

    @Test
    public void testUnboundValues() {
        try (EntityManager em = emf.createEntityManager()) {
            for (double exponent : new double[] {2D, 3D, 0D, -1D}) {
                for (int i = 0; i < BASES.length; i++) {
                    if (isDefined(BASES[i], exponent)) {
                        TypedQuery<Double> query = em.createQuery(
                                "SELECT POWER(e.doubleValue, :exponent) FROM NumberEntity e WHERE e.id = :id", Double.class);
                        query.setHint(QueryHints.BIND_PARAMETERS, HintValues.FALSE);
                        assertPower(BASES[i], exponent,
                                query.setParameter("exponent", exponent).setParameter("id", i).getSingleResult());
                    }
                }
            }
        }
    }

    @Test
    public void testLiterals() {
        try (EntityManager em = emf.createEntityManager()) {
            double[][] values = {{0.5, 2}, {-0.5, 3}, {-2, 3}, {-2, 2}, {2, -1}, {0, 2}, {4, 0.5}};
            for (double[] value : values) {
                assertPower(value[0], value[1], em.createQuery("SELECT POWER(" + value[0] + ", " + value[1]
                        + ") FROM NumberEntity e WHERE e.id = 0", Double.class).getSingleResult());
            }
        }
    }

    // SQL Server rounds the result to the scale of a DECIMAL base, so these have enough decimals
    @Test
    public void testParameterTypesForBase() {
        try (EntityManager em = emf.createEntityManager()) {
            for (Number base : new Number[] {-3, -3L, 0.5F, -0.5F, 0.25D, new BigDecimal("0.50000000"), new BigDecimal("-2.50000000"), 0, 7}) {
                List<Double> result = em.createQuery("SELECT e.doubleValue FROM NumberEntity e WHERE e.id = 0 "
                                + "AND POWER(:base, 2) BETWEEN :low AND :high", Double.class)
                        .setParameter("base", base)
                        .setParameter("low", Math.pow(base.doubleValue(), 2) - 1e-6)
                        .setParameter("high", Math.pow(base.doubleValue(), 2) + 1e-6)
                        .getResultList();
                assertEquals(base.getClass() + " " + base, 1, result.size());
            }
        }
    }

    @Test
    public void testPowerParameterTypes() {
        try (EntityManager em = emf.createEntityManager()) {
            TypedQuery<Integer> query = em.createQuery(
                    "SELECT e.id FROM NumberEntity e WHERE POWER(:base, :exponent) = :result", Integer.class);
            assertEquals(Number.class, query.getParameter("base").getParameterType());
            assertEquals(Number.class, query.getParameter("exponent").getParameterType());
            assertEquals(Double.class, query.getParameter("result").getParameterType());
        }
    }

    @Test
    public void testCastParameterInPower() {
        try (EntityManager em = emf.createEntityManager()) {
            for (String target : List.of("INTEGER", "LONG", "FLOAT", "DOUBLE")) {
                String cast = "CAST(:text AS " + target + ")";
                assertPower(3, 2, em.createQuery("SELECT POWER(" + cast + ", 2) FROM NumberEntity e WHERE e.id = 0",
                        Double.class).setParameter("text", "3").getSingleResult());
                assertPower(2, 3, em.createQuery("SELECT POWER(e.doubleValue, " + cast + ") FROM NumberEntity e WHERE e.id = 0",
                        Double.class).setParameter("text", "3").getSingleResult());
            }
        }
    }

    @Test
    public void testCastParameterComparedWithPower() {
        try (EntityManager em = emf.createEntityManager()) {
            for (String target : List.of("INTEGER", "LONG", "FLOAT", "DOUBLE")) {
                String cast = "CAST(:text AS " + target + ")";
                String power = "POWER(e.doubleValue, 2)";
                for (String comparison : List.of(power + " = " + cast, cast + " = " + power)) {
                    assertEquals(comparison, List.of(0), em.createQuery(
                            "SELECT e.id FROM NumberEntity e WHERE e.id = 0 AND " + comparison, Integer.class)
                            .setParameter("text", "4").getResultList());
                }
            }
        }
    }

    @Test
    public void testCastOfNumericExpressionWithNullParameter() {
        try (EntityManager em = emf.createEntityManager()) {
            TypedQuery<Integer> query = em.createQuery(
                    "SELECT e.id FROM NumberEntity e WHERE e.id = CAST(SQRT(:n) AS INTEGER)", Integer.class);
            assertEquals(List.of(), query.setParameter("n", null).getResultList());
            assertEquals(List.of(2), query.setParameter("n", 4).getResultList());
        }
    }

    @Test
    public void testCastParameterInLike() {
        try (EntityManager em = emf.createEntityManager()) {
            TypedQuery<Integer> query = em.createQuery(
                    "SELECT e.id FROM NumberEntity e WHERE e.id = 0 AND CAST(:text AS STRING) LIKE '3%'", Integer.class);
            assertEquals(List.of(0), query.setParameter(query.getParameter("text", String.class), "3").getResultList());
        }
    }

    @Test
    public void testNullParameter() {
        try (EntityManager em = emf.createEntityManager()) {
            assertEquals(List.of(), em.createQuery("SELECT e.id FROM NumberEntity e WHERE POWER(e.doubleValue, :exponent) >= 0",
                    Integer.class).setParameter("exponent", null).getResultList());
        }
    }

    @Test
    public void testGroupBy() {
        try (EntityManager em = emf.createEntityManager()) {
            List<Object[]> rows = em.createQuery("SELECT e.longValue, POWER(e.longValue, 3), COUNT(e) FROM NumberEntity e "
                    + "WHERE e.longValue IS NOT NULL GROUP BY e.longValue ORDER BY e.longValue", Object[].class).getResultList();
            assertEquals(5, rows.size());
            for (Object[] row : rows) {
                assertPower(((Number) row[0]).doubleValue(), 3D, ((Number) row[1]).doubleValue());
            }
        }
    }

    @Test
    public void testCriteria() {
        try (EntityManager em = emf.createEntityManager()) {
            CriteriaBuilder cb = em.getCriteriaBuilder();
            for (int i = 0; i < BASES.length; i++) {
                CriteriaQuery<Double> query = cb.createQuery(Double.class);
                Root<NumberEntity> root = query.from(NumberEntity.class);
                query.select(cb.power(root.<Double>get("doubleValue"), 3)).where(cb.equal(root.get("id"), i));
                assertPower(BASES[i], 3D, em.createQuery(query).getSingleResult());
                if (isDefined(BASES[i], EXPONENTS[i])) {
                    query.select(cb.power(root.<Double>get("doubleValue"), root.<BigDecimal>get("bdValue")));
                    assertPower(BASES[i], EXPONENTS[i], em.createQuery(query).getSingleResult());
                }
            }
        }
    }

    @Test
    public void testNullBaseOrExponent() {
        try (EntityManager em = emf.createEntityManager()) {
            for (String power : new String[] {"POWER(e.doubleValue, 2)", "POWER(e.doubleValue, 0)", "POWER(2, e.bdValue)",
                    "POWER(0, e.bdValue)", "POWER(-2, e.bdValue)", "POWER(e.doubleValue, e.bdValue)"}) {
                List<Double> result = em.createQuery(
                        "SELECT " + power + " FROM NumberEntity e WHERE e.id = " + NULL_ID, Double.class).getResultList();
                assertEquals(power, 1, result.size());
                assertNull(power, result.get(0));
            }
        }
    }

    // A NULL base is neither zero nor positive, so it must not reach the error for a negative base with a fractional exponent
    @Test
    public void testNullBaseWithFractionalExponent() {
        try (EntityManager em = emf.createEntityManager()) {
            for (String power : new String[] {"POWER(e.doubleValue, 0.5)", "POWER(e.doubleValue, -1.5)",
                    "POWER(e.longValue, 0.5)", "POWER(e.doubleValue, e.bdValue)"}) {
                for (int id : new int[] {NULL_BASE_HALF_ID, NULL_BASE_MINUS_ONE_AND_HALF_ID}) {
                    assertNullPower(power + " id " + id, em.createQuery(
                            "SELECT " + power + " FROM NumberEntity e WHERE e.id = " + id, Double.class));
                }
            }
            for (double exponent : new double[] {0.5D, -1.5D, 2D, -1D, 0D}) {
                assertNullPower("bound exponent " + exponent, em.createQuery(
                        "SELECT POWER(e.doubleValue, :exponent) FROM NumberEntity e WHERE e.id = " + NULL_ID, Double.class)
                        .setParameter("exponent", exponent));
                TypedQuery<Double> unbound = em.createQuery(
                        "SELECT POWER(e.doubleValue, :exponent) FROM NumberEntity e WHERE e.id = " + NULL_ID, Double.class);
                unbound.setHint(QueryHints.BIND_PARAMETERS, HintValues.FALSE);
                assertNullPower("unbound exponent " + exponent, unbound.setParameter("exponent", exponent));
            }
            for (int id : new int[] {NULL_BASE_HALF_ID, NULL_BASE_MINUS_ONE_AND_HALF_ID}) {
                assertNullPower("bound NULL base id " + id, em.createQuery(
                        "SELECT POWER(:base, e.bdValue) FROM NumberEntity e WHERE e.id = :id", Double.class)
                        .setParameter("base", (Double) null).setParameter("id", id));
            }
            // The same NULL base in CriteriaBuilder. (Not in a WHERE clause: SQL Server may evaluate POWER
            // on rows that the id filter excludes, such as zero to the power of -1.)
            CriteriaBuilder cb = em.getCriteriaBuilder();
            CriteriaQuery<Double> query = cb.createQuery(Double.class);
            Root<NumberEntity> root = query.from(NumberEntity.class);
            query.select(cb.power(root.<Double>get("doubleValue"), 0.5D)).where(cb.equal(root.get("id"), NULL_BASE_HALF_ID));
            assertNullPower("criteria", em.createQuery(query));
        }
    }

    // A negative base with a NULL exponent is NULL, also for a fractional base and for a bound base or exponent
    @Test
    public void testNegativeBaseWithNullExponent() {
        try (EntityManager em = emf.createEntityManager()) {
            for (String power : new String[] {"POWER(-2.5, e.bdValue)", "POWER(-0.5, e.bdValue)", "POWER(-3, e.bdValue)"}) {
                assertNullPower(power, em.createQuery(
                        "SELECT " + power + " FROM NumberEntity e WHERE e.id = " + NULL_ID, Double.class));
            }
            for (double base : new double[] {-2.5D, -2D, -0.5D}) {
                assertNullPower("bound base " + base, em.createQuery(
                        "SELECT POWER(:base, e.bdValue) FROM NumberEntity e WHERE e.id = " + NULL_ID, Double.class)
                        .setParameter("base", base));
            }
            for (int i = 0; i < BASES.length; i++) {
                assertNullPower("bound NULL exponent " + BASES[i], em.createQuery(
                        "SELECT POWER(e.doubleValue, :exponent) FROM NumberEntity e WHERE e.id = :id", Double.class)
                        .setParameter("exponent", (Double) null).setParameter("id", i));
            }
        }
    }

    @Test
    public void testCriteriaBoundNull() {
        try (EntityManager em = emf.createEntityManager()) {
            CriteriaBuilder cb = em.getCriteriaBuilder();
            CriteriaQuery<Double> query = cb.createQuery(Double.class);
            Root<NumberEntity> root = query.from(NumberEntity.class);
            ParameterExpression<Double> parameter = cb.parameter(Double.class);
            query.select(cb.power(parameter, root.<BigDecimal>get("bdValue")))
                    .where(cb.equal(root.get("id"), NULL_BASE_HALF_ID));
            assertNullPower("criteria NULL base", em.createQuery(query).setParameter(parameter, null));

            query.select(cb.power(root.<Double>get("doubleValue"), parameter))
                    .where(cb.equal(root.get("id"), 0));
            assertNullPower("criteria NULL exponent", em.createQuery(query).setParameter(parameter, null));
        }
    }

    @Test
    public void testWhereAndOrderBy() {
        try (EntityManager em = emf.createEntityManager()) {
            List<Double> bases = em.createQuery(
                    "SELECT e.doubleValue FROM NumberEntity e WHERE POWER(e.doubleValue, 3) < :limit "
                            + "ORDER BY POWER(e.doubleValue, 3)", Double.class)
                    .setParameter("limit", 1.5D).getResultList();
            assertEquals(List.of(-2.5D, -2D, -1D, -0.5D, 0D, 0.5D, 1D), bases);
        }
    }

    @Test
    public void testAggregateArgument() {
        try (EntityManager em = emf.createEntityManager()) {
            double sum = 0D;
            for (double base : BASES) {
                sum += base;
            }
            assertPower(sum, 2D, em.createQuery(
                    "SELECT POWER(SUM(e.doubleValue), 2) FROM NumberEntity e", Double.class).getSingleResult());
            assertPower(-2.5D, 3D, em.createQuery(
                    "SELECT POWER(MIN(e.doubleValue), 3) FROM NumberEntity e HAVING POWER(MIN(e.doubleValue), 3) < 0",
                    Double.class).getSingleResult());
        }
    }

    @Test
    public void testNested() {
        try (EntityManager em = emf.createEntityManager()) {
            for (int i = 0; i < BASES.length; i++) {
                assertPower(BASES[i], 27D, em.createQuery(
                        "SELECT POWER(POWER(POWER(e.doubleValue, 3), 3), 3) FROM NumberEntity e WHERE e.id = :id", Double.class)
                        .setParameter("id", i).getSingleResult());
            }
            // On Derby, a nested exponent can be off in the last digit, so it only works for a positive base
            assertPower(2D, 9D, em.createQuery(
                    "SELECT POWER(e.doubleValue, POWER(3, 2)) FROM NumberEntity e WHERE e.id = 0", Double.class).getSingleResult());
        }
    }

    @Test
    public void testUpdate() {
        inTransaction(em -> assertEquals(1, em.createQuery(
                "UPDATE NumberEntity e SET e.doubleValue = POWER(e.doubleValue, 3) WHERE e.id = 6").executeUpdate()));
        try (EntityManager em = emf.createEntityManager()) {
            assertPower(-2D, 3D, em.find(NumberEntity.class, 6).getDoubleValue());
        }
    }

    // Databases differ here: some return NULL, NaN or infinity. The Derby emulation must not return a number.
    @Test
    public void testUndefinedOnDerby() {
        DatabasePlatform platform = (DatabasePlatform) emf.unwrap(Session.class).getPlatform();
        Assume.assumeTrue("Derby only", platform.isDerby());
        for (int i = 0; i < BASES.length; i++) {
            for (double exponent : EXPONENTS) {
                if (!isDefined(BASES[i], exponent)) {
                    int id = i;
                    try (EntityManager em = emf.createEntityManager()) {
                        TypedQuery<Double> query = em.createQuery(
                                "SELECT POWER(e.doubleValue, :exponent) FROM NumberEntity e WHERE e.id = :id", Double.class)
                                .setParameter("exponent", exponent).setParameter("id", id);
                        assertThrows(BASES[i] + " ^ " + exponent, PersistenceException.class, query::getSingleResult);
                    }
                }
            }
        }
    }

    private boolean isDefined(double base, double exponent) {
        // Db2 returns NaN for 0 to the power of 0
        return Double.isFinite(Math.pow(base, exponent)) && !(base == 0D && exponent == 0D && isDb2());
    }

    private boolean isDb2() {
        DatabasePlatform platform = (DatabasePlatform) emf.unwrap(Session.class).getPlatform();
        return platform.isDB2() && !platform.isDerby();
    }

    private static void assertNullPower(String message, TypedQuery<Double> query) {
        List<Double> result = query.getResultList();
        assertEquals(message, 1, result.size());
        assertNull(message, result.get(0));
    }

    private static void assertPower(double base, double exponent, Double result) {
        String message = base + " ^ " + exponent;
        double expected = Math.pow(base, exponent);
        assertNotNull(message, result);
        assertEquals(message, expected, result, Math.abs(expected) * 1e-10);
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
}
