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

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.PersistenceException;
import jakarta.persistence.Tuple;
import jakarta.persistence.TypedQuery;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.Root;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.util.List;

import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.jpa.test.query.model.ConstructorItem;
import org.eclipse.persistence.jpa.test.query.model.ConstructorItem.Choice;
import org.eclipse.persistence.jpa.test.query.model.ConstructorItem.Holder;
import org.eclipse.persistence.jpa.test.query.model.ConstructorItem.TextOnly;
import org.eclipse.persistence.jpa.test.query.model.ExactNumberEntity;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;

/**
 * The type of an argument is not always known before the query runs, then its value has to choose the constructor.
 * Each test uses several kinds of values, so that no order of the constructors is right by chance.
 */
@RunWith(EmfRunner.class)
public class TestConstructorChoice {

    private static final String CHOICE = "SELECT NEW " + Choice.class.getName();
    private static final String CASE = "CASE WHEN i.name = ?1 THEN ?2 ELSE ?3 END";

    @Emf(name = "constructor-choice", createTables = DDLGen.DROP_CREATE, classes = {ConstructorItem.class, ExactNumberEntity.class})
    private EntityManagerFactory emf;

    @Before
    public void seed() {
        emf.runInTransaction(em -> {
            em.createQuery("DELETE FROM ConstructorItem i").executeUpdate();
            em.persist(new ConstructorItem(1, "a", null));
            em.persist(new ConstructorItem(2, "b", 20));
        });
    }

    private static void assertText(String expected, Choice choice) {
        assertEquals(String.class, choice.getType());
        assertEquals(expected, choice.getValue());
    }

    /** The database decides which type a number has. */
    private static void assertNumber(double expected, Choice choice) {
        assertNotEquals(String.class, choice.getType());
        assertEquals(expected, ((Number) choice.getValue()).doubleValue(), 0);
    }

    private static <T> List<T> run(TypedQuery<T> query, Object... parameters) {
        for (int index = 0; index < parameters.length; index++) {
            query.setParameter(index + 1, parameters[index]);
        }
        return query.getResultList();
    }

    @Test
    public void caseWithParameters() {
        try (EntityManager em = emf.createEntityManager()) {
            // The same prepared query has to follow the type of the parameters
            String jpql = CHOICE + "(i.name, " + CASE + ") FROM ConstructorItem i ORDER BY i.id";
            List<Choice> texts = run(em.createQuery(jpql, Choice.class), "a", "x", "y");
            assertText("x", texts.get(0));
            assertText("y", texts.get(1));
            assertEquals("b", texts.get(1).getName());

            List<Choice> numbers = run(em.createQuery(jpql, Choice.class), "a", 1, 2);
            assertNumber(1, numbers.get(0));
            assertNumber(2, numbers.get(1));
        }
    }

    @Test
    public void constructorInTuple() {
        try (EntityManager em = emf.createEntityManager()) {
            String jpql = CHOICE + "(i.name, " + CASE + ") AS choice, i.name AS name FROM ConstructorItem i ORDER BY i.id";
            List<Tuple> texts = run(em.createQuery(jpql, Tuple.class), "a", "x", "y");
            assertText("x", texts.get(0).get("choice", Choice.class));
            assertText("y", texts.get(1).get("choice", Choice.class));
            assertEquals("b", texts.get(1).get("name"));

            List<Tuple> numbers = run(em.createQuery(jpql, Tuple.class), "a", 1, 2);
            assertNumber(1, numbers.get(0).get("choice", Choice.class));
            assertNumber(2, numbers.get(1).get("choice", Choice.class));
        }
    }

    @Test
    public void sumOfCase() {
        try (EntityManager em = emf.createEntityManager()) {
            String jpql = CHOICE + "('sum', SUM(" + CASE + ")) FROM ConstructorItem i";
            assertNumber(7, run(em.createQuery(jpql, Choice.class), "a", 3, 4).get(0));
            Choice fraction = run(em.createQuery(jpql, Choice.class), "a", 1.5d, 2d).get(0);
            assertEquals(Double.class, fraction.getType());
            assertEquals(3.5d, fraction.getValue());

            Choice nothing = run(em.createQuery(jpql + " WHERE i.id < 0", Choice.class), "a", 3, 4).get(0);
            assertNull(nothing.getValue());
        }
    }

    /** The constructor is chosen by the value of the database, then the value is converted without a detour through double. */
    @Test
    public void exactNumber() {
        emf.runInTransaction(em -> {
            em.createQuery("DELETE FROM ExactNumberEntity e").executeUpdate();
            em.persist(new ExactNumberEntity(1, 9007199254740993L, new BigDecimal("0.1")));
        });
        try (EntityManager em = emf.createEntityManager()) {
            String jpql = "SELECT NEW " + ConstructorItem.amountClass().getName() + "(FUNCTION('ABS', e.%s)) FROM ExactNumberEntity e";
            assertEquals("[9007199254740993]", em.createQuery(jpql.formatted("largeValue")).getResultList().toString());
            assertEquals("[0.1]", em.createQuery(jpql.formatted("decimalValue")).getResultList().toString());
        }
    }

    @Test
    public void nullForWrapper() {
        try (EntityManager em = emf.createEntityManager()) {
            String jpql = "SELECT NEW " + ConstructorItem.amountClass().getName();
            assertEquals("[null, 20]", em.createQuery(jpql + "(i.amount) FROM ConstructorItem i ORDER BY i.id").getResultList().toString());
            assertEquals("[null]", em.createQuery(jpql + "(MAX(i.amount)) FROM ConstructorItem i WHERE i.id < 0").getResultList().toString());
        }
    }

    @Test
    public void nullForUnknownType() {
        try (EntityManager em = emf.createEntityManager()) {
            List<Choice> texts = em.createQuery(CHOICE + "(i.name, FUNCTION('NULLIF', i.name, 'a')) FROM ConstructorItem i ORDER BY i.id",
                    Choice.class).getResultList();
            assertText(null, texts.get(0));
            assertText("b", texts.get(1));
        }
    }

    @Test
    public void classThatIsNotPublic() {
        try (EntityManager em = emf.createEntityManager()) {
            String jpql = "SELECT NEW " + ConstructorItem.amountClass().getName() + "(FUNCTION('COALESCE', i.name, 'x')) FROM ConstructorItem i ORDER BY i.id";
            assertEquals("[a, b]", em.createQuery(jpql).getResultList().toString());
        }
    }

    @Test
    public void lessSpecificType() {
        try (EntityManager em = emf.createEntityManager()) {
            // Only a number is known, the constructors need more
            CriteriaBuilder builder = em.getCriteriaBuilder();
            CriteriaQuery<Choice> query = builder.createQuery(Choice.class);
            Root<ConstructorItem> item = query.from(ConstructorItem.class);
            query.select(builder.construct(Choice.class, item.get("name"),
                    builder.function("COALESCE", Number.class, item.get("amount"), builder.literal(7))));
            query.orderBy(builder.asc(item.get("id")));
            List<Choice> numbers = em.createQuery(query).getResultList();
            assertNumber(7, numbers.get(0));
            assertNumber(20, numbers.get(1));
        }
    }

    @Test
    public void singleConstructor() {
        try (EntityManager em = emf.createEntityManager()) {
            String jpql = "SELECT NEW " + TextOnly.class.getName() + "(" + CASE + ") FROM ConstructorItem i WHERE i.id = 1";
            assertEquals("1", run(em.createQuery(jpql, TextOnly.class), "a", 1, 2).get(0).getValue());
        }
    }

    @Test
    public void criteria() {
        try (EntityManager em = emf.createEntityManager()) {
            assertNumber(20, criteria(em, "amount", 0, false));
            assertText("b", criteria(em, "name", "", false));
            assertNumber(20, criteria(em, "amount", 0, true));
            assertText("b", criteria(em, "name", "", true));
        }
    }

    private static Choice criteria(EntityManager em, String attribute, Object other, boolean multiselect) {
        CriteriaBuilder builder = em.getCriteriaBuilder();
        CriteriaQuery<Choice> query = builder.createQuery(Choice.class);
        Root<ConstructorItem> item = query.from(ConstructorItem.class);
        Expression<Object> value = builder.function("COALESCE", Object.class, item.get(attribute), builder.literal(other));
        if (multiselect) {
            query.multiselect(item.get("name"), value);
        } else {
            query.select(builder.construct(Choice.class, item.get("name"), value));
        }
        query.where(builder.equal(item.get("id"), 2));
        return em.createQuery(query).getSingleResult();
    }

    @Test
    @SuppressWarnings("unchecked")
    public void nativeQuery() {
        try (EntityManager em = emf.createEntityManager()) {
            // The first row has no value to choose by, that must not decide for the others
            List<Choice> numbers = em.createNativeQuery("SELECT NAME, AMOUNT FROM CONSTRUCTOR_ITEM ORDER BY ID",
                    "ConstructorItem.anyType").getResultList();
            assertNull(numbers.get(0).getValue());
            assertNumber(20, numbers.get(1));

            List<Choice> texts = em.createNativeQuery("SELECT NAME, NAME AS AMOUNT FROM CONSTRUCTOR_ITEM ORDER BY ID",
                    "ConstructorItem.anyType").getResultList();
            assertText("a", texts.get(0));
        }
    }

    /** Returns the argument that the only row passes to the constructor. */
    private Object nativeValue(String mapping, String expression) {
        try (EntityManager em = emf.createEntityManager()) {
            return ((Holder) em.createNativeQuery("SELECT " + expression + " AS V FROM CONSTRUCTOR_ITEM WHERE ID = 1",
                    "ConstructorItem." + mapping).getSingleResult()).getValue();
        }
    }

    private void assertRejected(String mapping, String expression) {
        PersistenceException exception = assertThrows(PersistenceException.class, () -> nativeValue(mapping, expression));
        assertEquals(IllegalArgumentException.class, exception.getCause().getClass());
    }

    /** A value that the constructor takes as it is must not be converted, that could lose a part of it. */
    @Test
    public void nativeValueIsKept() {
        for (String mapping : List.of("date", "dateOrNumber")) {
            assertEquals(Timestamp.valueOf("2026-02-03 04:05:06.123456"),
                    nativeValue(mapping, "CAST('2026-02-03 04:05:06.123456' AS TIMESTAMP)"));
        }
        for (String mapping : List.of("number", "dateOrNumber")) {
            assertEquals(new BigDecimal("1.2300"), nativeValue(mapping, "CAST(1.23 AS DECIMAL(10, 4))"));
            assertEquals(4294967297L, nativeValue(mapping, "CAST(4294967297 AS BIGINT)"));
        }
    }

    @Test
    public void nativeValueIsNotCut() {
        for (String mapping : List.of("integer", "integerOrClass")) {
            assertEquals(1, nativeValue(mapping, "CAST(1 AS INTEGER)"));
            assertRejected(mapping, "CAST(4294967297 AS BIGINT)");
        }
        // No other constructor takes these values, and the conversion would lose a part of them
        assertRejected("dayOrDouble", "CAST(9007199254740993 AS BIGINT)");
        assertRejected("dayOrDouble", "CAST('2026-02-03 04:05:06' AS TIMESTAMP)");
        assertEquals(LocalDate.of(2026, 2, 3), nativeValue("dayOrDouble", "CAST('2026-02-03 00:00:00' AS TIMESTAMP)"));
        assertEquals(1.23d, nativeValue("dayOrDouble", "CAST(1.23 AS DECIMAL(10, 4))"));
    }

    @Test
    public void nativeTextIsNoClassName() {
        assertRejected("integerOrClass", "'java.lang.String'");
    }

    @Test
    public void nativeDeclaredTypeIsConverted() {
        assertEquals(7, nativeValue("declaredInteger", "CAST(7 AS BIGINT)"));
        assertEquals(new BigDecimal("1.23"), nativeValue("declaredNumber", "CAST(1.23 AS DECIMAL(10, 4))"));
    }
}
