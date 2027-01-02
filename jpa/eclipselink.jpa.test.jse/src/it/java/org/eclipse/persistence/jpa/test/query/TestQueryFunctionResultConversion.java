/*
 * Copyright (c) 2027 Contributors to the Eclipse Foundation. All rights reserved.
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
import java.time.Year;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.function.Function;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Converter;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * The selected value of CASE, COALESCE and NULLIF is converted like the attributes it comes from (issue #3120).
 * Row 1 has a value in every attribute, row 2 has none.
 */
@RunWith(EmfRunner.class)
public class TestQueryFunctionResultConversion {

    private static final String LITERAL = Status.class.getName() + ".";

    private static final List<String> SAME_VALUE = List.of("COALESCE(i.#, i.#)", "CASE WHEN i.id = 1 THEN i.# ELSE i.# END",
            "CASE i.id WHEN 1 THEN i.# ELSE NULL END", "COALESCE(NULLIF(i.#, i.#), i.#)");

    @Emf(createTables = DDLGen.DROP_CREATE, classes = { Item.class, Graded.class, MoneyConverter.class, CodeConverter.class,
            CentsConverter.class, HalfConverter.class, GradeConverter.class, DayConverter.class })
    private EntityManagerFactory emf;

    public enum Status { NEW, DONE }

    /** Has the names of Status. */
    public enum Phase { NEW, DONE }

    public record Money(long amount) {
    }

    public record Code(int value) {
    }

    public record Grade(char letter) {
    }

    /** A null column is not a null attribute. */
    @Converter
    public static class MoneyConverter implements AttributeConverter<Money, Long> {
        @Override
        public Long convertToDatabaseColumn(Money money) {
            return money == null ? null : money.amount() * 100;
        }

        @Override
        public Money convertToEntityAttribute(Long column) {
            return column == null ? new Money(-1) : new Money(column / 100);
        }
    }

    @Converter
    public static class CodeConverter implements AttributeConverter<Code, Integer> {
        @Override
        public Integer convertToDatabaseColumn(Code code) {
            return code == null ? null : code.value();
        }

        @Override
        public Code convertToEntityAttribute(Integer column) {
            return column == null ? null : new Code(column);
        }
    }

    @Converter
    public static class CentsConverter implements AttributeConverter<Integer, Integer> {
        @Override
        public Integer convertToDatabaseColumn(Integer price) {
            return price == null ? null : price * 100;
        }

        @Override
        public Integer convertToEntityAttribute(Integer column) {
            return column == null ? null : column / 100;
        }
    }

    /** The database returns a String for a CHAR column. */
    @Converter
    public static class GradeConverter implements AttributeConverter<Grade, Character> {
        @Override
        public Character convertToDatabaseColumn(Grade grade) {
            return grade == null ? null : grade.letter();
        }

        @Override
        public Grade convertToEntityAttribute(Character column) {
            return column == null ? null : new Grade(column);
        }
    }

    /** Fails for a text it has not written. */
    @Converter
    public static class DayConverter implements AttributeConverter<Date, String> {
        @Override
        public String convertToDatabaseColumn(Date date) {
            return date == null ? null : "T" + date.getTime();
        }

        @Override
        public Date convertToEntityAttribute(String column) {
            return column == null ? null : new Date(Long.parseLong(column.substring(1)));
        }
    }

    /** The column has decimals, which are lost if it is read with the type of the attribute. */
    @Converter
    public static class HalfConverter implements AttributeConverter<Integer, BigDecimal> {
        @Override
        public BigDecimal convertToDatabaseColumn(Integer value) {
            return value == null ? null : BigDecimal.valueOf(value * 5L, 1);
        }

        @Override
        public Integer convertToEntityAttribute(BigDecimal column) {
            return column == null ? null : column.multiply(BigDecimal.valueOf(2)).intValue();
        }
    }

    @Entity(name = "ConvertedItem")
    @Table(name = "CONVERTED_RESULT_ITEM")
    public static class Item {
        @Id
        private int id;
        @Convert(converter = MoneyConverter.class)
        private Money money;
        @Convert(converter = MoneyConverter.class)
        private Money otherMoney;
        @Convert(converter = CodeConverter.class)
        private Code code;
        @Convert(converter = DayConverter.class)
        @Column(name = "DAY_VAL", length = 60)
        private Date day;
        @Convert(converter = CentsConverter.class)
        private Integer price;
        @Convert(converter = HalfConverter.class)
        @Column(name = "HALF_VAL", precision = 10, scale = 2)
        private Integer half;
        @Enumerated(EnumType.STRING)
        private Status status;
        @Enumerated(EnumType.STRING)
        private Status otherStatus;
        @Enumerated(EnumType.STRING)
        private Phase phase;
        @Enumerated(EnumType.ORDINAL)
        private Status ordinal;
        @Column(name = "YEAR_VAL")
        private Year since;
        @Column(name = "NUM_VAL")
        private Integer number;
        @ElementCollection
        @CollectionTable(name = "CONVERTED_RESULT_STATUS")
        @Enumerated(EnumType.STRING)
        private List<Status> history = new ArrayList<>();
    }

    /** Only queried, as the entity itself cannot be read: the converter gets a String. */
    @Entity(name = "GradedItem")
    @Table(name = "CONVERTED_RESULT_GRADED")
    public static class Graded {
        @Id
        private int id;
        @Convert(converter = GradeConverter.class)
        private Grade grade;
    }

    /** Needs the type of the attribute. */
    public static class Summary {
        private final Money money;
        private final Status status;

        public Summary(Money money, Status status) {
            this.money = money;
            this.status = status;
        }
    }

    public static class LastStatus {
        private final Status status;

        public LastStatus(Status status) {
            this.status = status;
        }
    }

    @Before
    public void createItems() {
        emf.runInTransaction(em -> {
            em.createQuery("SELECT i FROM ConvertedItem i", Item.class).getResultList().forEach(em::remove);
            em.flush();
            Item item = new Item();
            item.id = 1;
            item.money = new Money(5);
            item.otherMoney = new Money(7);
            item.code = new Code(3);
            item.day = new Date(5);
            item.price = 4;
            item.half = 3;
            item.status = Status.DONE;
            item.otherStatus = Status.NEW;
            item.phase = Phase.NEW;
            item.ordinal = Status.DONE;
            item.since = Year.of(2021);
            item.number = 9;
            item.history.add(Status.DONE);
            em.persist(item);
            Item empty = new Item();
            empty.id = 2;
            em.persist(empty);
        });
    }

    @Test
    public void convertedAttributes() {
        assertConverted("money", new Money(5));
        assertConverted("code", new Code(3));
        assertConverted("day", new Date(5));
        assertConverted("price", 4);
        assertConverted("half", 3);
    }

    @Test
    public void columnValueOfAnotherType() {
        emf.runInTransaction(em -> {
            em.createQuery("DELETE FROM GradedItem g").executeUpdate();
            Graded graded = new Graded();
            graded.id = 1;
            graded.grade = new Grade('B');
            em.persist(graded);
        });
        for (String function : List.of("COALESCE(g.grade, g.grade)", "MAX(g.grade)")) {
            assertEquals(function, List.of(new Grade('B')), list("SELECT " + function + " FROM GradedItem g"));
        }
    }

    @Test
    public void enumAttributes() {
        assertConverted("status", Status.DONE);
        assertConverted("ordinal", Status.DONE);
    }

    @Test
    public void basicAttributeWithAnotherColumnType() {
        assertConverted("since", Year.of(2021));
    }

    private void assertConverted(String attribute, Object value) {
        for (String template : SAME_VALUE) {
            String function = template.replace("#", attribute);
            // null stays null, the converter is not asked
            assertSelected(function, value, null);
            assertEquals(function, Arrays.asList(value, null), typed(function, value.getClass()));
        }
        assertSelected("NULLIF(i." + attribute + ", i." + attribute + ")", null, null);
        for (String aggregate : List.of("MAX(i.#)", "MAX(COALESCE(i.#, i.#))", "COALESCE(MAX(i.#), MIN(i.#))")) {
            String function = aggregate.replace("#", attribute);
            assertEquals(function, List.of(value), list("SELECT " + function + " FROM ConvertedItem i"));
        }
    }

    @Test
    public void attributesWithTheSameConversion() {
        assertSelected("COALESCE(NULLIF(i.money, i.money), i.otherMoney)", new Money(7), null);
        assertSelected("COALESCE(i.status, i.otherStatus)", Status.DONE, null);
        assertSelected("COALESCE((SELECT MAX(x.status) FROM ConvertedItem x), i.status)", Status.DONE, Status.DONE);
    }

    @Test
    public void attributesWithDifferentConversions() {
        // No conversion fits both, so the column value is returned
        assertEquals(500, ((Number) select("COALESCE(i.money, i.code)").get(0)).intValue());
        assertEquals(400, ((Number) select("COALESCE(i.price, i.number)").get(0)).intValue());
        assertEquals("DONE", select("COALESCE(i.status, UPPER(i.status))").get(0));
        // Two enums are different even if their constants have the same names
        assertEquals("DONE", select("COALESCE(i.status, i.phase)").get(0));
        assertEquals("NEW", select("COALESCE(i.phase, i.status)").get(0));
    }

    /** A value beside an aggregate or a subquery is not converted to a column value, so the result must not be converted either. */
    @Test
    public void valueBesideAggregateOrSubquery() {
        String noRow = " FROM ConvertedItem i WHERE i.id = 99";
        for (String function : List.of("COALESCE(MAX(i.price), 3)", "COALESCE(3, MAX(i.price))",
                "CASE WHEN COUNT(i) = 0 THEN 3 ELSE MAX(i.price) END", "COALESCE(MIN(i.price), COALESCE(MAX(i.price), 3))")) {
            assertEquals(function, 3, ((Number) list("SELECT " + function + noRow).get(0)).intValue());
        }
        assertEquals(List.of(3), inEntityManager(em -> em.createQuery("SELECT COALESCE(MAX(i.price), 3)" + noRow, Integer.class).getResultList()));
        assertEquals(3, ((Number) select("COALESCE((SELECT x.price FROM ConvertedItem x WHERE x.id = 99), 3)").get(0)).intValue());
        // With an attribute beside it the value is converted
        assertSelected("COALESCE(i.price, (SELECT x.price FROM ConvertedItem x WHERE x.id = 99), 3)", 4, 3);
        // NULL needs no conversion
        assertEquals(List.of(4), list("SELECT CASE WHEN COUNT(i) > 0 THEN MAX(i.price) ELSE NULL END FROM ConvertedItem i"));
    }

    /** The type of a parameter is not known when the query is prepared, and a number of another type is bound as it is. */
    @Test
    public void numberParameter() {
        for (Object value : List.of(3, 3L, new BigDecimal(3))) {
            for (String function : List.of("COALESCE(i.price, :value)", "CASE WHEN i.id = 1 THEN i.price ELSE :value END")) {
                List<?> values = inEntityManager(em -> em.createQuery("SELECT " + function + " FROM ConvertedItem i ORDER BY i.id")
                        .setParameter("value", value).getResultList());
                assertEquals(function, 400, ((Number) values.get(0)).intValue());
                // An Integer is converted to the column value
                assertEquals(function + value.getClass(), value instanceof Integer ? 300 : 3, ((Number) values.get(1)).intValue());
            }
        }
    }

    @Test
    public void dateBesideAttributeWithConverter() {
        assertEquals("T5", inEntityManager(em -> em.createQuery("SELECT COALESCE(i.day, :day) FROM ConvertedItem i ORDER BY i.id")
                .setParameter("day", new Date(7)).getResultList()).get(0));
        assertEquals("T5", inEntityManager(em -> {
            var builder = em.getCriteriaBuilder();
            var query = builder.createQuery();
            var item = query.from(Item.class);
            query.select(builder.coalesce(item.<Date>get("day"), new Date(7))).orderBy(builder.asc(item.get("id")));
            return em.createQuery(query).getResultList();
        }).get(0));
    }

    @Test
    public void constantsAndParameters() {
        assertSelected("COALESCE(i.status, " + LITERAL + "NEW)", Status.DONE, Status.NEW);
        assertSelected("CASE WHEN i.id = 1 THEN i.ordinal ELSE " + LITERAL + "NEW END", Status.DONE, Status.NEW);
        assertSelected("COALESCE(i.status, CASE WHEN i.id = 1 THEN " + LITERAL + "NEW ELSE " + LITERAL + "DONE END)",
                Status.DONE, Status.DONE);
        assertSelected("COALESCE(i.price, 3)", 4, 3);
        assertEquals(List.of(new Money(5), new Money(8)), inEntityManager(em -> em.createQuery(
                "SELECT COALESCE(i.money, :money) FROM ConvertedItem i ORDER BY i.id").setParameter("money", new Money(8)).getResultList()));
    }

    @Test
    public void nullIfWithAnotherConversion() {
        assertSelected("NULLIF(i.money, i.code)", new Money(5), null);
        assertSelected("NULLIF(i.status, " + LITERAL + "NEW)", Status.DONE, null);
    }

    @Test
    public void plainNumbersArePromoted() {
        List<?> values = select("COALESCE(i.number, 1.5)");
        assertTrue("value is " + values, values.stream().noneMatch(Integer.class::isInstance));
        assertEquals(400, ((Number) select("COALESCE(i.price, 1.5)").get(0)).intValue());
    }

    @Test
    public void elementCollection() {
        for (String function : List.of("COALESCE(h, h)", "COALESCE(h, i.status)", "MAX(h)", "MAX(COALESCE(h, h))")) {
            assertEquals(function, List.of(Status.DONE), list("SELECT " + function + " FROM ConvertedItem i JOIN i.history h"));
            List<?> results = list("SELECT NEW " + LastStatus.class.getName() + "(" + function + ") FROM ConvertedItem i JOIN i.history h");
            assertEquals(function, Status.DONE, ((LastStatus) results.get(0)).status);
        }
    }

    @Test
    public void constructorExpression() {
        List<?> results = select("NEW " + Summary.class.getName() + "(COALESCE(i.money, i.otherMoney), CASE WHEN i.id = 1 THEN i.status ELSE NULL END)");
        Summary summary = (Summary) results.get(0);
        assertEquals(new Money(5), summary.money);
        assertEquals(Status.DONE, summary.status);
        assertEquals(null, ((Summary) results.get(1)).money);
    }

    @Test
    public void criteria() {
        assertEquals(List.of(Status.DONE, Status.NEW), inEntityManager(em -> {
            var builder = em.getCriteriaBuilder();
            var query = builder.createQuery(Status.class);
            var item = query.from(Item.class);
            query.select(builder.coalesce(item.<Status>get("status"), Status.NEW)).orderBy(builder.asc(item.get("id")));
            return em.createQuery(query).getResultList();
        }));
        assertEquals(List.of(new Money(5), new Money(1)), inEntityManager(em -> {
            var builder = em.getCriteriaBuilder();
            var query = builder.createQuery(Money.class);
            var item = query.from(Item.class);
            query.select(builder.<Money>selectCase().when(builder.equal(item.get("id"), 1), item.<Money>get("money"))
                    .otherwise(new Money(1))).orderBy(builder.asc(item.get("id")));
            return em.createQuery(query).getResultList();
        }));
    }

    private void assertSelected(String function, Object... expected) {
        assertEquals(function, Arrays.asList(expected), select(function));
    }

    private List<?> select(String function) {
        return list("SELECT " + function + " FROM ConvertedItem i ORDER BY i.id");
    }

    private List<?> typed(String function, Class<?> type) {
        return inEntityManager(em -> em.createQuery("SELECT " + function + " FROM ConvertedItem i ORDER BY i.id", type).getResultList());
    }

    private List<?> list(String query) {
        return inEntityManager(em -> em.createQuery(query).getResultList());
    }

    private List<?> inEntityManager(Function<EntityManager, List<?>> action) {
        try (EntityManager em = emf.createEntityManager()) {
            return action.apply(em);
        }
    }
}
