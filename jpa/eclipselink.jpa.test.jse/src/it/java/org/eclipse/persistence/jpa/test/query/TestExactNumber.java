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

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;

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

/**
 * Values read or written as {@link Number} must be exact, also where a double can't hold them.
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
        emf.runInTransaction(em -> em.persist(new ExactNumberEntity(1, LARGE, TENTH, LARGE)));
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
    public void testNumberAttribute() {
        // the value in the database, read without a conversion to Number
        try (EntityManager em = emf.createEntityManager()) {
            Object stored = em.createNativeQuery(
                    "SELECT NUMBER_VALUE FROM EXACT_NUMBER", BigDecimal.class).getSingleResult();
            assertEquals(0, LARGE_DECIMAL.compareTo((BigDecimal) stored));

            Number read = em.find(ExactNumberEntity.class, 1).getNumberValue();
            assertEquals(LARGE_DECIMAL, read);
        }
    }

    @Test
    public void testNumberIdInDoubleColumn() {
        assertOneInstancePerRow(new NumberDoubleIdEntity(TENTH), TENTH);
    }

    @Test
    public void testNumberIdInDecimalColumnWithScale() {
        assertOneInstancePerRow(new NumberDecimalIdEntity(1), 1);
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
