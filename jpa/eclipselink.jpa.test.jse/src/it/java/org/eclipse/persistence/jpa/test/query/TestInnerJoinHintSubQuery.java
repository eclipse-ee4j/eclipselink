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
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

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
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.MapKeyColumn;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Join;
import jakarta.persistence.criteria.Root;
import jakarta.persistence.criteria.Subquery;

import org.eclipse.persistence.config.QueryHints;
import org.eclipse.persistence.internal.databaseaccess.DatabasePlatform;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.sessions.server.ServerSession;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertEquals;

/**
 * Sub-queries that use a relationship of the outer query, with inner joins printed in the FROM clause
 * ({@link QueryHints#INNER_JOIN_IN_WHERE_CLAUSE} is {@code false}).
 * <p>
 * Person 1 has no friend, 2 is a friend of 1, 3 of 2 and 4 of 3. Persons 1 and 2 have tags and visited city 1,
 * person 1 also visited city 2, persons 1 and 4 have a phone. All live in city 1, only 4 lives in city 2. City 1 has a tag.
 * All but 1 are students, the mentor of 3 and 4 is 2. The pet of person n has the id 10 * n,
 * person 1 has a second pet with the id 11.
 */
@RunWith(EmfRunner.class)
public class TestInnerJoinHintSubQuery {

    @Entity(name = "HintPerson")
    @Table(name = "HINT_PERSON")
    @Inheritance(strategy = InheritanceType.JOINED)
    public static class HintPerson {
        @Id
        @Column(name = "PERSON_KEY")
        int id;
        String name;
        @ManyToOne(fetch = FetchType.LAZY)
        @JoinColumn(name = "FRIEND_KEY")
        HintPerson friend;
        @OneToMany(mappedBy = "friend")
        List<HintPerson> friends = new ArrayList<>();
        @ElementCollection
        @CollectionTable(name = "HINT_PERSON_TAG", joinColumns = @JoinColumn(name = "PERSON_FK"))
        Set<String> tags = new HashSet<>();
        @ElementCollection
        @CollectionTable(name = "HINT_PERSON_PHONE", joinColumns = @JoinColumn(name = "PERSON_FK"))
        @MapKeyColumn(name = "PHONE_KIND")
        @Column(name = "PHONE_NUMBER")
        Map<String, String> phones = new HashMap<>();
        @ManyToMany
        @JoinTable(name = "HINT_PERSON_CITY", joinColumns = @JoinColumn(name = "PERSON_FK"), inverseJoinColumns = @JoinColumn(name = "CITY_FK"))
        List<HintCity> visited = new ArrayList<>();
        @Embedded
        HintAddress address = new HintAddress();
        @OneToMany(mappedBy = "owner")
        List<HintPet> pets = new ArrayList<>();
    }

    @Entity(name = "HintStudent")
    @Table(name = "HINT_STUDENT")
    public static class HintStudent extends HintPerson {
        @ManyToOne(fetch = FetchType.LAZY)
        @JoinColumn(name = "MENTOR_KEY")
        HintPerson mentor;
    }

    @Embeddable
    public static class HintAddress {
        @ManyToOne(fetch = FetchType.LAZY)
        @JoinColumn(name = "CITY_KEY")
        HintCity city;
    }

    @Entity(name = "HintCity")
    @Table(name = "HINT_CITY")
    public static class HintCity {
        @Id
        @Column(name = "CITY_KEY")
        int id;
        @ElementCollection
        @CollectionTable(name = "HINT_CITY_TAG", joinColumns = @JoinColumn(name = "CITY_FK"))
        Set<String> tags = new HashSet<>();
    }

    @Entity(name = "HintPet")
    @Table(name = "HINT_PET")
    public static class HintPet {
        @Id
        int id;
        @ManyToOne(fetch = FetchType.LAZY)
        @JoinColumn(name = "OWNER_KEY")
        HintPerson owner;
    }

    @Emf(createTables = DDLGen.DROP_CREATE, classes = {HintPerson.class, HintStudent.class, HintAddress.class, HintCity.class, HintPet.class})
    private EntityManagerFactory emf;

    @Before
    public void setUp() {
        emf.runInTransaction(em -> {
            HintCity[] cities = {new HintCity(), new HintCity()};
            for (int i = 0; i < 2; i++) {
                cities[i].id = i + 1;
                em.persist(cities[i]);
            }
            cities[0].tags.add("capital");
            HintPerson[] persons = new HintPerson[5];
            for (int i = 1; i <= 4; i++) {
                HintPerson person = i == 1 ? new HintPerson() : new HintStudent();
                persons[i] = person;
                person.id = i;
                person.name = "n" + i;
                person.friend = persons[i - 1];
                person.address.city = cities[i == 4 ? 1 : 0];
                if (i <= 2) {
                    person.tags.add("a" + i);
                    person.tags.add("b" + i);
                    person.visited.add(cities[0]);
                } else {
                    ((HintStudent) person).mentor = persons[2];
                }
                if (i == 1 || i == 4) {
                    person.phones.put("home", "555" + i);
                }
                em.persist(person);
                persistPet(em, i * 10, person);
            }
            persistPet(em, 11, persons[1]);
            persons[1].visited.add(cities[1]);
        });
    }

    private static void persistPet(EntityManager em, int id, HintPerson owner) {
        HintPet pet = new HintPet();
        pet.id = id;
        pet.owner = owner;
        em.persist(pet);
    }

    @After
    public void tearDown() {
        emf.runInTransaction(em -> {
            em.createQuery("SELECT p FROM HintPet p", HintPet.class).getResultList().forEach(em::remove);
            em.createQuery("SELECT p FROM HintPerson p", HintPerson.class).getResultList().forEach(em::remove);
            em.createQuery("SELECT c FROM HintCity c", HintCity.class).getResultList().forEach(em::remove);
        });
    }

    @Test
    public void testIsEmptyInOnClause() {
        assertIds("SELECT f.id FROM HintPerson p JOIN p.friends f ON p.tags IS NOT EMPTY ORDER BY f.id", 2, 3);
        assertIds("SELECT f.id FROM HintPerson p JOIN p.friends f ON f.tags IS NOT EMPTY ORDER BY f.id", 2);
        assertIds("SELECT f.id FROM HintPerson p JOIN p.friends f ON f.friends IS EMPTY ORDER BY f.id", 4);
        assertIds("SELECT p.id FROM HintPet t JOIN HintPerson p ON p = t.owner AND p.tags IS EMPTY ORDER BY p.id", 3, 4);
    }

    @Test
    public void testIsEmptyInWhereClause() {
        assertIds("SELECT p.id FROM HintPerson p WHERE p.tags IS NOT EMPTY ORDER BY p.id", 1, 2);
        assertIds("SELECT p.id FROM HintPerson p WHERE p.tags IS EMPTY ORDER BY p.id", 3, 4);
        assertIds("SELECT p.id FROM HintPerson p WHERE p.phones IS NOT EMPTY ORDER BY p.id", 1, 4);
        assertIds("SELECT p.id FROM HintPerson p WHERE p.friends IS EMPTY ORDER BY p.id", 4);
        assertIds("SELECT p.id FROM HintPerson p WHERE p.visited IS EMPTY ORDER BY p.id", 3, 4);
    }

    @Test
    public void testIsEmptyBehindToOne() {
        assertIds("SELECT p.id FROM HintPerson p WHERE p.friend.tags IS NOT EMPTY ORDER BY p.id", 2, 3);
        assertIds("SELECT p.id FROM HintPerson p WHERE p.friend.friend.friends IS NOT EMPTY ORDER BY p.id", 3, 4);
        assertIds("SELECT p.id FROM HintPerson p WHERE p.address.city.tags IS EMPTY ORDER BY p.id", 4);
        assertIds("SELECT p.id FROM HintPerson p JOIN p.friend f WHERE f.tags IS EMPTY ORDER BY p.id", 4);
    }

    @Test
    public void testSize() {
        assertIds("SELECT p.id FROM HintPerson p WHERE SIZE(p.friends) = 1 ORDER BY p.id", 1, 2, 3);
        assertIds("SELECT p.id FROM HintPerson p WHERE SIZE(p.tags) = 0 ORDER BY p.id", 3, 4);
    }

    @Test
    public void testPathOfOuterQueryInSubQuery() {
        assertIds("SELECT p.id FROM HintPerson p WHERE EXISTS (SELECT t.id FROM HintPet t WHERE t.owner = p AND p.friend.name = 'n1') ORDER BY p.id", 2);
        assertIds("SELECT p.id FROM HintPerson p WHERE EXISTS (SELECT t.id FROM HintPet t WHERE t.owner = p AND p.friend.friend.name = 'n1') ORDER BY p.id", 3);
        assertIds("SELECT p.id FROM HintPerson p WHERE EXISTS (SELECT t.id FROM HintPet t WHERE t.owner = p AND p.address.city.tags IS NOT EMPTY) ORDER BY p.id", 1, 2, 3);
        assertIds("SELECT p.id FROM HintPerson p WHERE EXISTS (SELECT t.id FROM HintPet t WHERE t.owner = p AND p.friend.tags IS NOT EMPTY) ORDER BY p.id", 2, 3);
        assertIds("SELECT p.id FROM HintPerson p WHERE EXISTS (SELECT f.id FROM HintPerson f WHERE f = p.friend.friend) ORDER BY p.id", 3, 4);
    }

    @Test
    public void testTreatOfOuterQueryInSubQuery() {
        assertIds("SELECT p.id FROM HintPerson p WHERE EXISTS (SELECT t.id FROM HintPet t WHERE t.owner = p AND TREAT(p AS HintStudent).mentor.name = 'n2') ORDER BY p.id", 3, 4);
    }

    @Test
    public void testCollectionOfOuterQueryInSubQuery() {
        assertIds("SELECT p.id FROM HintPerson p WHERE EXISTS (SELECT f.id FROM p.friends f WHERE f.name = 'n3') ORDER BY p.id", 2);
        assertIds("SELECT p.id FROM HintPerson p WHERE EXISTS (SELECT f.id FROM p.friends f WHERE f.tags IS NOT EMPTY) ORDER BY p.id", 1);
        assertIds("SELECT p.id FROM HintPerson p WHERE EXISTS (SELECT g.id FROM p.friends f JOIN f.friends g WHERE g.name = 'n4') ORDER BY p.id", 2);
        assertIds("SELECT p.id FROM HintPerson p WHERE NOT EXISTS (SELECT c.id FROM p.visited c) ORDER BY p.id", 3, 4);
        assertIds("SELECT p.id FROM HintPerson p WHERE (SELECT COUNT(f) FROM p.friends f) = 0 ORDER BY p.id", 4);
        assertIds("SELECT p.id FROM HintPerson p WHERE EXISTS (SELECT f.id FROM p.friend.friends f) ORDER BY p.id", 2, 3, 4);
    }

    // The alias stands for one joined row, not for any row of the relationship.
    @Test
    public void testAliasOfOuterQueryInSubQuery() {
        assertIdsWithHint("SELECT p.id FROM HintPerson p JOIN p.pets t WHERE EXISTS (SELECT x.id FROM HintPet x WHERE x = t AND x.id = 11) ORDER BY p.id", 1);
        assertIdsWithHint("SELECT p.id FROM HintPerson p JOIN p.pets t WHERE EXISTS (SELECT x.id FROM HintPet x WHERE t = x AND x.id = 11) ORDER BY p.id", 1);
        assertIdsWithHint("SELECT p.id FROM HintPerson p JOIN p.pets t WHERE EXISTS (SELECT x.id FROM HintPet x WHERE x <> t AND x.id = 11) ORDER BY p.id", 1, 2, 3, 4);
        assertIdsWithHint("SELECT p.id FROM HintPerson p JOIN p.visited c WHERE EXISTS (SELECT x.id FROM HintCity x WHERE x = c AND x.id = 1) ORDER BY p.id", 1, 2);
        assertIdsWithHint("SELECT p.id FROM HintPerson p JOIN p.visited c WHERE EXISTS (SELECT x.id FROM HintCity x WHERE x <> c AND x.id = 1) ORDER BY p.id", 1);
        assertIdsWithHint("SELECT p.id FROM HintPerson p JOIN p.friends f JOIN f.pets t WHERE EXISTS (SELECT x.id FROM HintPet x WHERE x = t AND x.id = 20) ORDER BY p.id", 1);
        assertIdsWithHint("SELECT p.id FROM HintPerson p LEFT JOIN p.friends f WHERE NOT EXISTS (SELECT x.id FROM HintPerson x WHERE x = f) ORDER BY p.id", 4);
        assertIdsWithHint("SELECT p.id FROM HintPerson p LEFT JOIN p.friend f WHERE EXISTS (SELECT x.id FROM HintPerson x WHERE x = f AND x.name = 'n1') ORDER BY p.id", 2);
        assertIdsWithHint("SELECT p.id FROM HintPerson p JOIN TREAT(p.friends AS HintStudent) s WHERE EXISTS (SELECT x.id FROM HintPerson x WHERE x = s AND x.id = 3) ORDER BY p.id", 2);
    }

    @Test
    public void testSamePathInTwoSubQueries() {
        assertIds("SELECT p.id FROM HintPerson p WHERE EXISTS (SELECT x.id FROM HintPerson x WHERE x = p.friend)"
                + " AND EXISTS (SELECT x.id FROM HintPerson x WHERE x = p.friend AND x.id < 3) ORDER BY p.id", 2, 3);
    }

    @Test
    public void testCriteriaWithJoinOfOuterQuery() {
        try (EntityManager em = emf.createEntityManager()) {
            CriteriaBuilder cb = em.getCriteriaBuilder();
            CriteriaQuery<Integer> query = cb.createQuery(Integer.class);
            Root<HintPerson> person = query.from(HintPerson.class);
            Join<HintPerson, HintPet> pet = person.join("pets");
            Subquery<Integer> pets = query.subquery(Integer.class);
            Root<HintPet> other = pets.from(HintPet.class);
            pets.select(other.get("id")).where(cb.equal(other, pet), cb.equal(other.get("id"), 11));
            query.select(person.get("id")).where(cb.exists(pets));
            assertEquals(List.of(1), em.createQuery(query).setHint(QueryHints.INNER_JOIN_IN_WHERE_CLAUSE, "false").getResultList());
        }
    }

    @Test
    public void testCriteria() {
        try (EntityManager em = emf.createEntityManager()) {
            CriteriaBuilder cb = em.getCriteriaBuilder();
            CriteriaQuery<Integer> query = cb.createQuery(Integer.class);
            Root<HintPerson> person = query.from(HintPerson.class);
            Join<HintPerson, HintPerson> friends = person.join("friends");
            friends.on(cb.isNotEmpty(person.<Set<String>>get("tags")));
            Subquery<Integer> pets = query.subquery(Integer.class);
            Root<HintPet> pet = pets.from(HintPet.class);
            pets.select(pet.get("id")).where(cb.equal(pet.get("owner"), person), cb.equal(person.get("friend").get("name"), "n1"));
            query.select(friends.get("id")).where(cb.exists(pets));
            assertEquals(List.of(3), em.createQuery(query).setHint(QueryHints.INNER_JOIN_IN_WHERE_CLAUSE, "false").getResultList());
        }
    }

    // The hint applies to the query and its direct sub-queries, the setting of the platform to all levels.
    @Test
    public void testPlatformSetting() {
        DatabasePlatform platform = emf.unwrap(ServerSession.class).getPlatform();
        boolean inWhereClause = platform.shouldPrintInnerJoinInWhereClause(null);
        platform.setPrintInnerJoinInWhereClause(false);
        try (EntityManager em = emf.createEntityManager()) {
            // Issue 1522
            assertEquals(List.of(4), em.createQuery("SELECT p.id FROM HintPerson p WHERE p.friends IS EMPTY", Integer.class).getResultList());
            assertEquals(List.of(1), em.createQuery("SELECT p.id FROM HintPerson p WHERE EXISTS (SELECT f.id FROM p.friends f WHERE f.tags IS NOT EMPTY)"
                    + " AND EXISTS (SELECT f.id FROM p.friends f WHERE EXISTS (SELECT t.id FROM HintPet t WHERE t.owner = f AND f.friend.name = 'n1')) ORDER BY p.id", Integer.class).getResultList());
            assertEquals(List.of(1), em.createQuery("SELECT p.id FROM HintPerson p JOIN p.pets t WHERE EXISTS (SELECT y.id FROM HintPerson y WHERE y = p"
                    + " AND EXISTS (SELECT x.id FROM HintPet x WHERE x = t AND x.id = 11))", Integer.class).getResultList());
        } finally {
            platform.setPrintInnerJoinInWhereClause(inWhereClause);
        }
    }

    // The ON clause of the left join uses an alias before the last one, so both joins stay in the FROM clause.
    @Test
    public void testOnClauseOfJoinsOfOuterQuery() {
        assertIdsWithHint("SELECT p.id FROM HintPerson p WHERE EXISTS (SELECT t.id FROM HintPet t JOIN p.friends f JOIN f.friends g LEFT JOIN g.pets h ON h.id > f.id WHERE t.owner = g) ORDER BY p.id", 1, 2);
    }

    @Test
    public void testUpdateAndDeleteWithPlatformSetting() {
        DatabasePlatform platform = emf.unwrap(ServerSession.class).getPlatform();
        boolean inWhereClause = platform.shouldPrintInnerJoinInWhereClause(null);
        platform.setPrintInnerJoinInWhereClause(false);
        try (EntityManager em = emf.createEntityManager()) {
            em.getTransaction().begin();
            try {
                assertEquals(1, em.createQuery("DELETE FROM HintPet t WHERE EXISTS (SELECT x.id FROM HintPerson x WHERE x = t.owner AND x.name = 'n2')").executeUpdate());
                assertEquals(List.of(10, 11, 30, 40), em.createQuery("SELECT t.id FROM HintPet t ORDER BY t.id", Integer.class).getResultList());
                assertEquals(2, em.createQuery("UPDATE HintPet t SET t.owner = NULL WHERE EXISTS (SELECT x.id FROM HintPerson x WHERE x = t.owner AND x.name = 'n1')").executeUpdate());
                assertEquals(List.of(30, 40), em.createQuery("SELECT t.id FROM HintPet t WHERE t.owner IS NOT NULL ORDER BY t.id", Integer.class).getResultList());
            } finally {
                em.getTransaction().rollback();
            }
        } finally {
            platform.setPrintInnerJoinInWhereClause(inWhereClause);
        }
    }

    private void assertIds(String jpql, Integer... expected) {
        try (EntityManager em = emf.createEntityManager()) {
            assertEquals(jpql, List.of(expected), em.createQuery(jpql, Integer.class).getResultList());
        }
        assertIdsWithHint(jpql, expected);
    }

    private void assertIdsWithHint(String jpql, Integer... expected) {
        try (EntityManager em = emf.createEntityManager()) {
            assertEquals(jpql + " with the hint", List.of(expected), em.createQuery(jpql, Integer.class).setHint(QueryHints.INNER_JOIN_IN_WHERE_CLAUSE, "false").getResultList());
        }
    }
}
