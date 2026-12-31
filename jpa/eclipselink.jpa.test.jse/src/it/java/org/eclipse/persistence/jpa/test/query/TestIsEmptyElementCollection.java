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

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.Inheritance;
import jakarta.persistence.InheritanceType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.MapKeyColumn;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Join;
import jakarta.persistence.criteria.JoinType;
import jakarta.persistence.criteria.Path;
import jakarta.persistence.criteria.Root;

import org.eclipse.persistence.config.QueryHints;
import org.eclipse.persistence.expressions.Expression;
import org.eclipse.persistence.expressions.ExpressionBuilder;
import org.eclipse.persistence.jpa.JpaHelper;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.queries.ReadAllQuery;
import org.eclipse.persistence.queries.ReportQuery;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;

/**
 * {@code IS [NOT] EMPTY} and {@code SIZE} on element collections of an entity, of an embeddable
 * and of an embeddable inside an embeddable.
 * <p>
 * Every collection has one element in person 1, two in person 2 and none in persons 3 and 4.
 * Person 1 has no friend, 2 is a friend of 1, 3 of 2 and 4 of 3. All but 1 are students.
 */
@RunWith(EmfRunner.class)
public class TestIsEmptyElementCollection {

    private static final List<String> COLLECTIONS = List.of("names", "notes",
            "details.names", "details.labels", "details.notes", "details.inner.names", "details.inner.notes");

    @Embeddable
    public static class CountNote {
        @Column(name = "NOTE_TEXT")
        String text;

        public CountNote() {
        }

        CountNote(String text) {
            this.text = text;
        }
    }

    @Embeddable
    public static class CountInner {
        @Column(name = "INNER_CODE")
        String code;
        @ElementCollection
        @CollectionTable(name = "CNT_INNER_NAME", joinColumns = @JoinColumn(name = "PERSON_FK"))
        Set<String> names = new HashSet<>();
        @ElementCollection
        @CollectionTable(name = "CNT_INNER_NOTE", joinColumns = @JoinColumn(name = "PERSON_FK"))
        List<CountNote> notes = new ArrayList<>();
    }

    @Embeddable
    public static class CountDetails {
        @Column(name = "DETAILS_CODE")
        String code;
        @ElementCollection
        @CollectionTable(name = "CNT_DETAILS_NAME", joinColumns = @JoinColumn(name = "PERSON_FK"))
        Set<String> names = new HashSet<>();
        @ElementCollection
        @CollectionTable(name = "CNT_DETAILS_LABEL", joinColumns = @JoinColumn(name = "PERSON_FK"))
        @MapKeyColumn(name = "LABEL_KEY")
        @Column(name = "LABEL_TEXT")
        Map<String, String> labels = new HashMap<>();
        @ElementCollection
        @CollectionTable(name = "CNT_DETAILS_NOTE", joinColumns = @JoinColumn(name = "PERSON_FK"))
        List<CountNote> notes = new ArrayList<>();
        @Embedded
        CountInner inner = new CountInner();
    }

    @Entity(name = "CountPerson")
    @Table(name = "CNT_PERSON")
    @Inheritance(strategy = InheritanceType.JOINED)
    public static class CountPerson {
        @Id
        @Column(name = "PERSON_KEY")
        Integer id;
        String city;
        @ManyToOne(fetch = FetchType.LAZY)
        @JoinColumn(name = "FRIEND_KEY")
        CountPerson friend;
        @OneToMany(mappedBy = "friend")
        List<CountPerson> friends = new ArrayList<>();
        @ElementCollection
        @CollectionTable(name = "CNT_NAME", joinColumns = @JoinColumn(name = "PERSON_FK"))
        Set<String> names = new HashSet<>();
        @ElementCollection
        @CollectionTable(name = "CNT_NOTE", joinColumns = @JoinColumn(name = "PERSON_FK"))
        List<CountNote> notes = new ArrayList<>();
        @Embedded
        CountDetails details = new CountDetails();
    }

    @Entity(name = "CountStudent")
    @Table(name = "CNT_STUDENT")
    public static class CountStudent extends CountPerson {
        String school;
        @ElementCollection
        @CollectionTable(name = "CNT_SKILL", joinColumns = @JoinColumn(name = "PERSON_FK"))
        Set<String> skills = new HashSet<>();
    }

    @Entity(name = "CountTeam")
    @Table(name = "CNT_TEAM")
    public static class CountTeam {
        @Id
        @Column(name = "TEAM_KEY")
        Integer id;
        // Differs only in case from the root of a query without identification variable.
        @Embedded
        CountNote This = new CountNote("a");
        @ElementCollection
        @CollectionTable(name = "CNT_TEAM_NOTE", joinColumns = @JoinColumn(name = "TEAM_FK"))
        List<CountNote> notes = new ArrayList<>();
    }

    @Emf(createTables = DDLGen.DROP_CREATE, classes = {CountPerson.class, CountStudent.class, CountDetails.class,
            CountInner.class, CountNote.class, CountTeam.class})
    private EntityManagerFactory emf;

    @Before
    public void setUp() {
        emf.runInTransaction(em -> {
            CountPerson friend = null;
            for (int i = 1; i <= 4; i++) {
                CountPerson person = i == 1 ? new CountPerson() : new CountStudent();
                person.id = i;
                person.city = "c" + i;
                person.friend = friend;
                person.details.code = "d" + i;
                person.details.inner.code = "i" + i;
                em.persist(person);
                friend = person;
            }
        });
        // A new entity cannot be persisted with embeddables in a collection of an embeddable, so they are added later.
        emf.runInTransaction(em -> {
            for (int i = 1; i <= 2; i++) {
                CountPerson person = em.find(CountPerson.class, i);
                for (int element = 1; element <= i; element++) {
                    String text = "e" + element;
                    person.names.add(text);
                    person.notes.add(new CountNote(text));
                    person.details.names.add(text);
                    person.details.labels.put(text, text);
                    person.details.notes.add(new CountNote(text));
                    person.details.inner.names.add(text);
                    person.details.inner.notes.add(new CountNote(text));
                    if (person instanceof CountStudent student) {
                        student.skills.add(text);
                    }
                }
            }
        });
        emf.getCache().evictAll();
    }

    @After
    public void tearDown() {
        emf.runInTransaction(em -> {
            for (CountPerson person : em.createQuery("SELECT p FROM CountPerson p ORDER BY p.id DESC", CountPerson.class).getResultList()) {
                em.remove(person);
                em.flush();
            }
        });
    }

    @Test
    public void testWhere() {
        for (String collection : COLLECTIONS) {
            assertIds(collection, "SELECT p.id FROM CountPerson p WHERE p." + collection + " IS EMPTY ORDER BY p.id", 3, 4);
            assertIds(collection, "SELECT p.id FROM CountPerson p WHERE p." + collection + " IS NOT EMPTY ORDER BY p.id", 1, 2);
        }
    }

    @Test
    public void testWhereBehindToOne() {
        for (String collection : COLLECTIONS) {
            assertIds(collection, "SELECT p.id FROM CountPerson p WHERE p.friend." + collection + " IS EMPTY ORDER BY p.id", 4);
            assertIds(collection, "SELECT p.id FROM CountPerson p WHERE p.friend." + collection + " IS NOT EMPTY ORDER BY p.id", 2, 3);
        }
    }

    @Test
    public void testOnClause() {
        for (String collection : COLLECTIONS) {
            assertRows(collection, "SELECT p.id, f.id FROM CountPerson p LEFT JOIN p.friends f ON p." + collection + " IS EMPTY ORDER BY p.id",
                    "1-null", "2-null", "3-4", "4-null");
            assertRows(collection, "SELECT p.id, f.id FROM CountPerson p LEFT JOIN p.friends f ON p." + collection + " IS NOT EMPTY ORDER BY p.id",
                    "1-2", "2-3", "3-null", "4-null");
            assertRows(collection, "SELECT p.id, f.id FROM CountPerson p LEFT JOIN p.friends f ON f." + collection + " IS NOT EMPTY ORDER BY p.id",
                    "1-2", "2-null", "3-null", "4-null");
            assertRows(collection, "SELECT p.id, f.id FROM CountPerson p JOIN p.friends f ON f." + collection + " IS EMPTY ORDER BY p.id",
                    "2-3", "3-4");
        }
    }

    // The tables of the subclass are not visible in the ON clause.
    @Test
    public void testOnClauseOfSubclass() {
        assertRows("skills", "SELECT p.id, f.id FROM CountStudent p LEFT JOIN p.friends f ON p.skills IS NOT EMPTY ORDER BY p.id",
                "2-3", "3-null", "4-null");
        for (String collection : COLLECTIONS) {
            assertRows(collection, "SELECT p.id, f.id FROM CountStudent p LEFT JOIN p.friends f ON p." + collection + " IS EMPTY ORDER BY p.id",
                    "2-null", "3-4", "4-null");
        }
    }

    @Test
    public void testSubquery() {
        for (String collection : COLLECTIONS) {
            assertIds(collection, "SELECT p.id FROM CountPerson p WHERE EXISTS (SELECT f.id FROM CountPerson f WHERE f.friend = p AND f."
                    + collection + " IS NOT EMPTY) ORDER BY p.id", 1);
            assertIds(collection, "SELECT p.id FROM CountPerson p WHERE EXISTS (SELECT f.id FROM CountPerson f WHERE f.friend = p AND p."
                    + collection + " IS NOT EMPTY) ORDER BY p.id", 1, 2);
        }
    }

    @Test
    public void testHaving() {
        for (String collection : COLLECTIONS) {
            assertIds(collection, "SELECT p.id FROM CountPerson p GROUP BY p.id HAVING p." + collection + " IS EMPTY ORDER BY p.id", 3, 4);
            assertIds(collection, "SELECT p.id FROM CountPerson p GROUP BY p.id HAVING COUNT(p) = 1 AND p." + collection + " IS NOT EMPTY ORDER BY p.id", 1, 2);
            assertIds(collection, "SELECT f.id FROM CountPerson p JOIN p.friend f GROUP BY f.id HAVING f." + collection + " IS NOT EMPTY ORDER BY f.id", 1, 2);
        }
    }

    @Test
    public void testInnerJoinInFromClause() {
        for (String collection : COLLECTIONS) {
            try (EntityManager em = emf.createEntityManager()) {
                assertEquals(collection, List.of(2, 3), em.createQuery("SELECT p.id FROM CountPerson p WHERE p.friend." + collection + " IS NOT EMPTY ORDER BY p.id", Integer.class)
                        .setHint(QueryHints.INNER_JOIN_IN_WHERE_CLAUSE, "false")
                        .getResultList());
            }
        }
    }

    @Test
    public void testSize() {
        for (String collection : COLLECTIONS) {
            assertIds(collection, "SELECT p.id FROM CountPerson p WHERE SIZE(p." + collection + ") = 1 ORDER BY p.id", 1);
            assertIds(collection, "SELECT p.id FROM CountPerson p WHERE SIZE(p." + collection + ") = 2 ORDER BY p.id", 2);
            assertIds(collection, "SELECT p.id FROM CountPerson p ORDER BY SIZE(p." + collection + ") DESC, p.id", 2, 1, 3, 4);
            assertIds(collection, "SELECT p.id FROM CountPerson p WHERE SIZE(p.friend." + collection + ") = 2 ORDER BY p.id", 3);
        }
    }

    @Test
    public void testBulkStatements() {
        for (String collection : COLLECTIONS) {
            emf.runInTransaction(em -> {
                assertEquals(collection, 2, em.createStatement("UPDATE CountPerson p SET p.city = 'x' WHERE p." + collection + " IS NOT EMPTY").execute());
                assertEquals(collection, 0, em.createStatement("DELETE FROM CountPerson p WHERE p.id > 100 AND p." + collection + " IS EMPTY").execute());
                for (String root : List.of("", "this.", "THIS.")) {
                    assertEquals(root + collection, 2, em.createStatement("UPDATE CountPerson SET city = 'y' WHERE " + root + collection + " IS EMPTY").execute());
                    assertEquals(root + collection, 0, em.createStatement("DELETE FROM CountPerson WHERE id > 100 AND " + root + collection + " IS NOT EMPTY").execute());
                }
            });
        }
    }

    // The rows of the collection table are deleted, too, but only those of the deleted owners.
    @Test
    public void testDelete() {
        for (String statement : List.of("DELETE FROM CountTeam t WHERE t.", "DELETE FROM CountTeam WHERE ",
                "DELETE FROM CountTeam WHERE this.", "DELETE FROM CountTeam WHERE THIS.")) {
            assertDelete(statement + "notes IS NOT EMPTY", 2, List.of(3, 4), List.of());
            assertDelete(statement + "notes IS EMPTY", 2, List.of(1, 2), List.of(1, 2, 2));
        }
        assertDelete("DELETE FROM CountTeam t WHERE SIZE(t.notes) = 2", 1, List.of(1, 3, 4), List.of(1));
    }

    // Team 1 has one note, 2 has two, 3 and 4 have none.
    private void assertDelete(String jpql, int count, List<Integer> teams, List<Integer> notes) {
        emf.runInTransaction(em -> {
            for (int i = 1; i <= 4; i++) {
                CountTeam team = new CountTeam();
                team.id = i;
                for (int note = 1; note <= i && i <= 2; note++) {
                    team.notes.add(new CountNote("e" + note));
                }
                em.persist(team);
            }
        });
        emf.runInTransaction(em -> assertEquals(jpql, count, em.createStatement(jpql).execute()));
        emf.getCache().evictAll();
        emf.runInTransaction(em -> {
            assertEquals(jpql, teams, numbers(em, "SELECT TEAM_KEY FROM CNT_TEAM ORDER BY TEAM_KEY"));
            assertEquals(jpql, notes, numbers(em, "SELECT TEAM_FK FROM CNT_TEAM_NOTE ORDER BY TEAM_FK"));
            em.createQuery("SELECT t FROM CountTeam t", CountTeam.class).getResultList().forEach(em::remove);
        });
    }

    private static List<Integer> numbers(EntityManager em, String sql) {
        List<?> result = em.createNativeQuery(sql).getResultList();
        return result.stream().map(number -> ((Number) number).intValue()).toList();
    }

    @Test
    public void testAttributeNamedThis() {
        emf.runInTransaction(em -> {
            CountTeam team = new CountTeam();
            team.id = 1;
            em.persist(team);
            em.flush();
            assertEquals(List.of(1), em.createQuery("SELECT id FROM CountTeam WHERE This.text = 'a'", Integer.class).getResultList());
            assertEquals(1, em.createStatement("UPDATE CountTeam SET This.text = 'b' WHERE This.text = 'a'").execute());
            em.remove(team);
        });
    }

    @Test
    public void testCriteria() {
        CriteriaBuilder builder = emf.getCriteriaBuilder();
        for (String collection : COLLECTIONS) {
            if (collection.equals("details.labels")) {
                // CriteriaBuilder accepts a Collection only, not a Map.
                continue;
            }
            for (String owner : List.of("", "friend.")) {
                CriteriaQuery<Integer> empty = builder.createQuery(Integer.class);
                Root<CountPerson> person = empty.from(CountPerson.class);
                empty.select(person.get("id")).orderBy(builder.asc(person.get("id")));
                empty.where(builder.isEmpty(path(person, owner + collection)));
                assertEquals(owner + collection, owner.isEmpty() ? List.of(3, 4) : List.of(4), run(empty));
                empty.where(builder.isNotEmpty(path(person, owner + collection)));
                assertEquals(owner + collection, owner.isEmpty() ? List.of(1, 2) : List.of(2, 3), run(empty));
                empty.where(builder.equal(builder.size(TestIsEmptyElementCollection.<Collection<?>>path(person, owner + collection)), 2));
                assertEquals(owner + collection, owner.isEmpty() ? List.of(2) : List.of(3), run(empty));
            }
            CriteriaQuery<Object[]> joined = builder.createQuery(Object[].class);
            Root<CountPerson> person = joined.from(CountPerson.class);
            Join<CountPerson, CountPerson> friend = person.join("friends", JoinType.LEFT);
            friend.on(builder.isNotEmpty(path(friend, collection)));
            joined.multiselect(person.get("id"), friend.get("id")).orderBy(builder.asc(person.get("id")));
            assertEquals(collection, List.of("1-2", "2-null", "3-null", "4-null"), rows(run(joined)));
        }
    }

    // The outer statement joins the collection table for the selected size, the sub-select needs its own.
    @Test
    public void testSizeSelectedAndCompared() {
        CriteriaBuilder builder = emf.getCriteriaBuilder();
        for (String collection : COLLECTIONS) {
            if (collection.equals("details.labels")) {
                continue;
            }
            CriteriaQuery<Integer> query = builder.createQuery(Integer.class);
            Root<CountPerson> person = query.from(CountPerson.class);
            jakarta.persistence.criteria.Expression<Integer> size = builder.size(TestIsEmptyElementCollection.<Collection<?>>path(person, collection));
            query.select(size).where(builder.equal(size, 2));
            assertEquals(collection, List.of(2), run(query));
        }
    }

    @Test
    public void testExpressionBuilder() {
        for (String collection : COLLECTIONS) {
            try (EntityManager em = emf.createEntityManager()) {
                ReadAllQuery query = new ReadAllQuery(CountPerson.class);
                ExpressionBuilder builder = query.getExpressionBuilder();
                Expression owner = builder;
                String[] path = collection.split("\\.");
                for (int i = 0; i < path.length - 1; i++) {
                    owner = owner.get(path[i]);
                }
                query.setSelectionCriteria(owner.size(path[path.length - 1]).equal(2));
                // Twice, the second execution uses the prepared query.
                for (int i = 0; i < 2; i++) {
                    List<?> result = (List<?>) JpaHelper.getEntityManager(em).getActiveSession().executeQuery(query);
                    assertEquals(collection, List.of(2), result.stream().map(person -> ((CountPerson) person).id).toList());
                }
            }
        }
    }

    // Each count needs a join of its own, also if the query has the default builder.
    @Test
    public void testSeveralConditions() {
        for (String collection : List.of("names", "notes")) {
            assertPersons(collection, builder -> builder.notEmpty(collection).and(builder.notEmpty(collection)), 1, 2);
            assertPersons(collection, builder -> builder.isEmpty(collection).or(builder.size(collection).equal(2)), 2, 3, 4);
            assertPersons(collection, builder -> {
                Expression element = builder.anyOf(collection);
                return (collection.equals("notes") ? element.get("text") : element).equal("e2").and(builder.notEmpty(collection));
            }, 2);
        }
    }

    // The sub-query looks like a generated count, but it is not one. Only person 2 has the name "e2".
    @Test
    public void testSubqueryOfTheUser() {
        assertPersons("exists", builder -> builder.exists(personsInCityOfName(builder)), 2);
        assertPersons("not exists", builder -> builder.notExists(personsInCityOfName(builder)), 1, 3, 4);
    }

    private ReportQuery personsInCityOfName(ExpressionBuilder outer) {
        emf.runInTransaction(em -> em.find(CountPerson.class, 4).city = "e2");
        ExpressionBuilder person = new ExpressionBuilder(CountPerson.class);
        ReportQuery query = new ReportQuery(person);
        query.addAttribute("id", person.get("id"));
        query.setSelectionCriteria(person.get("city").equal(outer.anyOf("names")));
        return query;
    }

    // A selected collection still uses the join of the condition if the query has the default builder.
    @Test
    public void testReportQueryWithDefaultBuilder() {
        ExpressionBuilder person = new ExpressionBuilder();
        ReportQuery query = new ReportQuery(CountPerson.class, person);
        query.setSelectionCriteria(person.anyOf("names").equal("e2"));
        query.addAttribute("name", person.anyOf("names"));
        query.returnSingleAttribute();
        try (EntityManager em = emf.createEntityManager()) {
            assertEquals(List.of("e2"), JpaHelper.getEntityManager(em).getActiveSession().executeQuery(query));
        }
    }

    // A wrong segment must not be left out, the condition would select other rows.
    @Test
    public void testWrongPath() {
        for (String root : List.of("", "this.", "THIS.")) {
            for (String condition : List.of("friend.freind.names IS NOT EMPTY", "friend.freind.names IS EMPTY",
                    "friend.details.xx.names IS NOT EMPTY", "friend.freind IS NOT NULL", "friend.details.xx IS NOT NULL")) {
                String jpql = "UPDATE CountPerson SET city = 'x' WHERE " + root + condition;
                try (EntityManager em = emf.createEntityManager()) {
                    assertThrows(jpql, IllegalArgumentException.class, () -> em.createStatement(jpql));
                }
            }
        }
    }

    private void assertPersons(String message, Function<ExpressionBuilder, Expression> condition, Integer... expected) {
        ReadAllQuery query = new ReadAllQuery(CountPerson.class);
        query.setSelectionCriteria(condition.apply(query.getExpressionBuilder()));
        query.addOrdering(query.getExpressionBuilder().get("id"));
        try (EntityManager em = emf.createEntityManager()) {
            List<?> result = (List<?>) JpaHelper.getEntityManager(em).getActiveSession().executeQuery(query);
            assertEquals(message, List.of(expected), result.stream().map(person -> ((CountPerson) person).id).distinct().toList());
        }
    }

    // The batch query uses the criteria of the first query again.
    @Test
    public void testBatchReading() {
        for (String type : List.of("JOIN", "EXISTS", "IN")) {
            for (String collection : COLLECTIONS) {
                emf.getCache().evictAll();
                try (EntityManager em = emf.createEntityManager()) {
                    List<CountPerson> persons = em.createQuery("SELECT p FROM CountPerson p WHERE p." + collection + " IS NOT EMPTY ORDER BY p.id", CountPerson.class)
                            .setHint(QueryHints.BATCH_TYPE, type)
                            .setHint(QueryHints.BATCH, "p.friends")
                            .getResultList();
                    assertEquals(type + " " + collection, List.of("1: [2]", "2: [3]"), persons.stream()
                            .map(person -> person.id + ": " + person.friends.stream().map(friend -> friend.id).toList()).toList());
                }
            }
        }
    }

    @SuppressWarnings("unchecked")
    private static <T> Path<T> path(Path<?> root, String attributes) {
        Path<?> path = root;
        for (String attribute : attributes.split("\\.")) {
            path = path.get(attribute);
        }
        return (Path<T>) path;
    }

    private <T> List<T> run(CriteriaQuery<T> query) {
        try (EntityManager em = emf.createEntityManager()) {
            return em.createQuery(query).getResultList();
        }
    }

    private void assertIds(String message, String jpql, Integer... expected) {
        try (EntityManager em = emf.createEntityManager()) {
            assertEquals(message, List.of(expected), em.createQuery(jpql, Integer.class).getResultList());
        }
    }

    private void assertRows(String message, String jpql, String... expected) {
        try (EntityManager em = emf.createEntityManager()) {
            assertEquals(message, List.of(expected), rows(em.createQuery(jpql, Object[].class).getResultList()));
        }
    }

    private static List<String> rows(List<Object[]> result) {
        return result.stream().map(row -> row[0] + "-" + row[1]).toList();
    }
}
