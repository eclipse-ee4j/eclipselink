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
//     12/02/2026-6.0 Doug Clarke
//       - 2776: map the Jakarta Persistence portable CAST targets to database types,
//         developed with assistance from Claude Code (Anthropic), per the Eclipse Foundation generative AI policy.
package org.eclipse.persistence.jpa.jpqlcast;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;

import java.util.List;

import org.eclipse.persistence.jpa.jpqlcast.model.Fraction;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.junit.After;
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

    @Before
    public void seed() {
        cleanup();
        emf.runInTransaction(em -> {
            em.persist(new Fraction(1, 3, 4, "3"));
            em.persist(new Fraction(2, 6, 4, "6"));
            em.persist(new Fraction(3, 9, 4, "9"));
        });
    }

    @After
    public void cleanup() {
        emf.runInTransaction(em -> em.createStatement("delete from CastFraction").execute());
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
            // Both sides are cast: on MySQL a CAST result takes the connection collation, and comparing it
            // with a column of another collation fails with error 1267 (illegal mix of collations)
            Long count = em.createQuery("SELECT COUNT(f) FROM CastFraction f"
                    + " WHERE CAST(f.numerator AS String) = CAST(f.label AS STRING)", Long.class).getSingleResult();
            assertEquals(Long.valueOf(3), count);
            Long typed = em.createQuery("SELECT COUNT(f) FROM CastFraction f WHERE CAST(f.label AS INTEGER) = f.numerator",
                    Long.class).getSingleResult();
            assertEquals(Long.valueOf(3), typed);
        }
    }
}
