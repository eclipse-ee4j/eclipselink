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
package org.eclipse.persistence.jpa.test.query;

import java.math.BigDecimal;
import java.sql.Connection;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Parameter;
import jakarta.persistence.ParameterMode;
import jakarta.persistence.StoredProcedureQuery;

import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.jpa.test.framework.Property;
import org.eclipse.persistence.jpa.test.query.model.ExactNumberEntity;
import org.eclipse.persistence.jpa.test.query.model.NumberDecimalIdEntity;
import org.eclipse.persistence.jpa.test.query.model.NumberDoubleIdEntity;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assume.assumeTrue;

/**
 * Query results of type {@link Number} must be exact, also where a double can't hold them.
 */
@RunWith(EmfRunner.class)
public class TestExactNumber {

    // the first long that a double can't hold
    private static final long LARGE = 9007199254740993L;
    private static final BigDecimal LARGE_DECIMAL = BigDecimal.valueOf(LARGE);
    private static final BigDecimal TENTH = new BigDecimal("0.1");

    @Emf(name = "ExactNumberPersistenceUnit",
            createTables = DDLGen.DROP_CREATE,
            classes = {ExactNumberEntity.class, NumberDoubleIdEntity.class, NumberDecimalIdEntity.class},
            properties = {@Property(name = "eclipselink.cache.shared.default", value = "false")})
    private EntityManagerFactory emf;

    @Before
    public void insert() {
        emf.runInTransaction(em -> em.persist(new ExactNumberEntity(1, LARGE, TENTH)));
    }

    @After
    public void delete() {
        emf.runInTransaction(em -> em.createQuery("DELETE FROM ExactNumberEntity e").executeUpdate());
    }

    @Test
    public void testNativeQueryWithNumberClass() {
        try (EntityManager em = emf.createEntityManager()) {
            assertEquals(LARGE_DECIMAL,
                    em.createNativeQuery("SELECT LARGE_VALUE FROM EXACT_NUMBER", Number.class).getSingleResult());
            assertEquals(TENTH,
                    em.createNativeQuery("SELECT DECIMAL_VALUE FROM EXACT_NUMBER", Number.class).getSingleResult());
        }
    }

    @Test
    public void testColumnResultOfTypeNumber() {
        try (EntityManager em = emf.createEntityManager()) {
            Object result = em.createNativeQuery(
                    "SELECT LARGE_VALUE, DECIMAL_VALUE FROM EXACT_NUMBER", "ExactNumber.columns").getSingleResult();
            assertArrayEquals(new Object[] {LARGE_DECIMAL, TENTH}, (Object[]) result);
        }
    }

    @Test
    public void testConstructorResultWithNumbers() {
        try (EntityManager em = emf.createEntityManager()) {
            assertEquals(new ExactNumberEntity.Numbers(LARGE_DECIMAL, TENTH), em.createNativeQuery(
                    "SELECT LARGE_VALUE, DECIMAL_VALUE FROM EXACT_NUMBER", "ExactNumber.constructor").getSingleResult());
        }
    }

    @Test
    public void testConstructorExpressionWithNumbers() {
        // the type of a function result is not known, so the parameter type of the constructor is used
        try (EntityManager em = emf.createEntityManager()) {
            assertEquals(new ExactNumberEntity.Numbers(LARGE_DECIMAL, TENTH), em.createQuery(
                    "SELECT NEW " + ExactNumberEntity.class.getName() + "$Numbers(FUNCTION('ABS', e.largeValue), FUNCTION('ABS', e.decimalValue))"
                            + " FROM ExactNumberEntity e")
                    .getSingleResult());
        }
    }

    @Test
    public void testStoredFunctionWithNumberResult() {
        String database = emf.callInTransaction(em -> em.callWithConnection(
                (Connection connection) -> connection.getMetaData().getDatabaseProductName()));
        assumeTrue("The function is an H2 alias of a Java method", "H2".equals(database));

        execute("CREATE ALIAS EXACT_NUMBER_ABS FOR \"java.lang.Math.abs(long)\"");
        try (EntityManager em = emf.createEntityManager();
             StoredProcedureQuery query = em.createStoredProcedureQuery("EXACT_NUMBER_ABS")) {
            Parameter<Number> result = query.registerResultParameter(Number.class);
            query.registerParameter(1, Long.class, ParameterMode.IN);
            query.setParameter(1, -LARGE);
            query.execute();
            assertEquals(LARGE_DECIMAL, query.getOutputParameterValue(result));
        } finally {
            execute("DROP ALIAS EXACT_NUMBER_ABS");
        }
    }

    @Test
    public void testExactlyRepresentableDoubleId() {
        BigDecimal id = new BigDecimal("1000000000000000.125");
        assertEquals(id, new BigDecimal(id.doubleValue()));
        assertOneInstancePerRow(new NumberDoubleIdEntity(id), id);
    }

    @Test
    public void testNumberIdInDoubleColumn() {
        // the first three are stored rounded, a double holds the others exactly
        // the Derby client accepts only 31 digits, also after the rounding
        for (String value : new String[] {"9007199254740993", "1000000000000000.1", "123456789012345.67",
                "0.5", "-1000000000000000.125", "1152921504606846976"}) {
            BigDecimal id = new BigDecimal(value);
            assertOneInstancePerRow(new NumberDoubleIdEntity(id), id);
        }
    }

    @Test
    public void testNumberIdInDecimalColumnWithScale() {
        assertOneInstancePerRow(new NumberDecimalIdEntity(1), 1);
    }

    private void execute(String sql) {
        emf.runInTransaction(em -> em.createNativeQuery(sql).executeUpdate());
    }

    /**
     * The id in the application and the id read from the column must be the same key.
     */
    private void assertOneInstancePerRow(Object entity, Object id) {
        try (EntityManager em = emf.createEntityManager()) {
            em.getTransaction().begin();
            try {
                em.persist(entity);
                em.flush();
                Class<?> type = entity.getClass();
                assertSame(entity, em.find(type, id));
                assertSame(entity, em.createQuery("SELECT e FROM " + type.getSimpleName() + " e", type).getSingleResult());
            } finally {
                em.getTransaction().rollback();
            }
        }
    }
}
