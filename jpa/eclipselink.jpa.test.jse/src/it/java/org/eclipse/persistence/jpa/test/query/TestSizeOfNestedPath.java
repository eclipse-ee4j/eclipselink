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
import java.util.HashSet;
import java.util.List;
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
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Root;

import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;

/**
 * {@code SIZE} of a collection behind a to-one relationship.
 * <p>
 * Person 1 has no friend. Persons 2, 3 and 4 are friends of 1, 5 is a friend of 2.
 * Person 1 has one tag, 2 has two and 3 has three. Person 1 visited both cities, 2 visited city 2.
 * Persons 1 and 2 live in city 1, the others in city 2. City 1 has one label, city 2 has two.
 * The pet of person n has the id 10 * n.
 */
@RunWith(EmfRunner.class)
public class TestSizeOfNestedPath {

    @Entity(name = "SizePerson")
    @Table(name = "SIZE_PERSON")
    public static class SizePerson {
        @Id
        @Column(name = "PERSON_KEY")
        int id;
        @ManyToOne(fetch = FetchType.LAZY)
        @JoinColumn(name = "FRIEND_KEY")
        SizePerson friend;
        @OneToMany(mappedBy = "friend")
        List<SizePerson> friends = new ArrayList<>();
        @ElementCollection
        @CollectionTable(name = "SIZE_TAG", joinColumns = @JoinColumn(name = "PERSON_FK"))
        Set<String> tags = new HashSet<>();
        @ManyToMany
        @JoinTable(name = "SIZE_VISIT", joinColumns = @JoinColumn(name = "PERSON_FK"), inverseJoinColumns = @JoinColumn(name = "CITY_FK"))
        List<SizeCity> visited = new ArrayList<>();
        @Embedded
        SizeAddress address = new SizeAddress();
    }

    @Embeddable
    public static class SizeAddress {
        @ManyToOne(fetch = FetchType.LAZY)
        @JoinColumn(name = "CITY_KEY")
        SizeCity city;
    }

    @Entity(name = "SizeCity")
    @Table(name = "SIZE_CITY")
    public static class SizeCity {
        @Id
        @Column(name = "CITY_KEY")
        int id;
        @OneToMany(mappedBy = "address.city")
        List<SizePerson> residents = new ArrayList<>();
        @ElementCollection
        @CollectionTable(name = "SIZE_LABEL", joinColumns = @JoinColumn(name = "CITY_FK"))
        Set<String> labels = new HashSet<>();
    }

    @Entity(name = "SizePet")
    @Table(name = "SIZE_PET")
    public static class SizePet {
        @Id
        int id;
        @ManyToOne(fetch = FetchType.LAZY)
        @JoinColumn(name = "OWNER_KEY")
        SizePerson owner;
    }

    @Emf(createTables = DDLGen.DROP_CREATE, classes = {SizePerson.class, SizeAddress.class, SizeCity.class, SizePet.class})
    private EntityManagerFactory emf;

    @Before
    public void setUp() {
        emf.runInTransaction(em -> {
            SizeCity[] cities = {new SizeCity(), new SizeCity()};
            for (int i = 0; i < 2; i++) {
                cities[i].id = i + 1;
                for (int k = 0; k <= i; k++) {
                    cities[i].labels.add("l" + k);
                }
                em.persist(cities[i]);
            }
            int[] friends = {0, 0, 1, 1, 1, 2};
            SizePerson[] persons = new SizePerson[6];
            for (int i = 1; i <= 5; i++) {
                SizePerson person = new SizePerson();
                persons[i] = person;
                person.id = i;
                person.friend = persons[friends[i]];
                person.address.city = cities[i <= 2 ? 0 : 1];
                for (int k = 0; i <= 3 && k < i; k++) {
                    person.tags.add("t" + k);
                }
                if (i <= 2) {
                    person.visited.addAll(List.of(cities).subList(i - 1, 2));
                }
                em.persist(person);
                SizePet pet = new SizePet();
                pet.id = i * 10;
                pet.owner = person;
                em.persist(pet);
            }
        });
    }

    @After
    public void tearDown() {
        emf.runInTransaction(em -> {
            em.createQuery("DELETE FROM SizePet p").executeUpdate();
            for (SizePerson person : em.createQuery("SELECT p FROM SizePerson p ORDER BY p.id DESC", SizePerson.class).getResultList()) {
                em.remove(person);
                em.flush();
            }
            em.createQuery("SELECT c FROM SizeCity c", SizeCity.class).getResultList().forEach(em::remove);
        });
    }

    @Test
    public void testOneToMany() {
        assertRows("SELECT p.id FROM SizePerson p WHERE SIZE(p.friend.friends) = 3 ORDER BY p.id", 2, 3, 4);
        assertRows("SELECT p.id FROM SizePerson p WHERE SIZE(p.friend.friends) < 3 ORDER BY p.id", 5);
        assertRows("SELECT p.id FROM SizePerson p WHERE SIZE(p.friend.friends) > SIZE(p.friends) + 1 ORDER BY p.id", 2, 3, 4);
    }

    @Test
    public void testManyToMany() {
        assertRows("SELECT p.id FROM SizePerson p WHERE SIZE(p.friend.visited) = 2 ORDER BY p.id", 2, 3, 4);
        assertRows("SELECT p.id FROM SizePerson p WHERE SIZE(p.friend.visited) = 1 ORDER BY p.id", 5);
    }

    @Test
    public void testElementCollection() {
        assertRows("SELECT p.id FROM SizePerson p WHERE SIZE(p.friend.tags) > 0 ORDER BY p.id", 2, 3, 4, 5);
        assertRows("SELECT p.id FROM SizePerson p WHERE SIZE(p.friend.tags) = 1 ORDER BY p.id", 2, 3, 4);
        assertRows("SELECT p.id FROM SizePerson p WHERE SIZE(p.friend.tags) = 2 ORDER BY p.id", 5);
    }

    @Test
    public void testLongerPaths() {
        assertRows("SELECT p.id FROM SizePerson p WHERE SIZE(p.friend.friend.friends) = 3 ORDER BY p.id", 5);
        assertRows("SELECT t.id FROM SizePet t WHERE SIZE(t.owner.friend.friends) = 1 ORDER BY t.id", 50);
        assertRows("SELECT p.id FROM SizePerson p WHERE SIZE(p.address.city.residents) = 3 ORDER BY p.id", 3, 4, 5);
        assertRows("SELECT p.id FROM SizePerson p WHERE SIZE(p.friend.address.city.residents) = 2 ORDER BY p.id", 2, 3, 4, 5);
        assertRows("SELECT p.id FROM SizePerson p WHERE SIZE(p.address.city.labels) = 2 ORDER BY p.id", 3, 4, 5);
    }

    @Test
    public void testOrderBy() {
        assertRows("SELECT p.id FROM SizePerson p WHERE p.friend IS NOT NULL ORDER BY SIZE(p.friend.friends), p.id", 5, 2, 3, 4);
        assertRows("SELECT p.id FROM SizePerson p WHERE p.friend IS NOT NULL ORDER BY SIZE(p.friend.tags) DESC, p.id", 5, 2, 3, 4);
    }

    @Test
    public void testHaving() {
        assertRows("SELECT p.friend.id FROM SizePerson p GROUP BY p.friend.id HAVING SIZE(p.friend.friends) = 3", 1);
        assertRows("SELECT p.friend.id FROM SizePerson p GROUP BY p.friend.id HAVING SIZE(p.friend.tags) = 2", 2);
    }

    @Test
    public void testSubquery() {
        assertRows("SELECT p.id FROM SizePerson p WHERE EXISTS (SELECT t.id FROM SizePet t WHERE t.owner = p AND SIZE(t.owner.friend.friends) = 1) ORDER BY p.id", 5);
        assertRows("SELECT p.id FROM SizePerson p WHERE EXISTS (SELECT t.id FROM SizePet t WHERE t.owner = p AND SIZE(p.friend.friends) = 3) ORDER BY p.id", 2, 3, 4);
        assertRows("SELECT p.id FROM SizePerson p WHERE EXISTS (SELECT t.id FROM SizePet t WHERE t.owner = p AND SIZE(p.friend.tags) = 2) ORDER BY p.id", 5);
    }

    @Test
    public void testOnClause() {
        assertRows("SELECT f.id FROM SizePerson p JOIN p.friends f ON SIZE(f.friend.friends) = 3 ORDER BY f.id", 2, 3, 4);
        assertRows("SELECT p.id FROM SizePerson p LEFT JOIN p.friends f ON SIZE(p.friend.friends) = 3 WHERE f.id IS NOT NULL ORDER BY p.id", 2);
        assertRows("SELECT f.id FROM SizePerson p LEFT JOIN p.friends f ON SIZE(f.friend.tags) = 2 WHERE f.id IS NOT NULL ORDER BY f.id", 5);
        assertRows("SELECT p.id FROM SizePerson p LEFT JOIN p.friends f ON SIZE(f.friend.friends) = 1 WHERE f.id IS NULL ORDER BY p.id", 1, 3, 4, 5);
    }

    // Only the friend of the owner of pet 50 has exactly one friend.
    @Test
    public void testBulkStatements() {
        for (String root : List.of("", "this.", "THIS.")) {
            String wrong = "DELETE FROM SizePet WHERE SIZE(" + root + "owner.freind.friends) = 1";
            try (EntityManager em = emf.createEntityManager()) {
                assertThrows(wrong, IllegalArgumentException.class, () -> em.createStatement(wrong));
            }
        }
        for (String delete : List.of("DELETE FROM SizePet t WHERE SIZE(t.owner.friend.friends) = 1",
                "DELETE FROM SizePet WHERE SIZE(owner.friend.friends) = 1", "DELETE FROM SizePet WHERE SIZE(THIS.owner.friend.friends) = 1")) {
            try (EntityManager em = emf.createEntityManager()) {
                em.getTransaction().begin();
                try {
                    assertEquals(delete, 1, em.createStatement(delete).execute());
                    assertEquals(delete, List.of(10, 20, 30, 40),
                            em.createQuery("SELECT t.id FROM SizePet t ORDER BY t.id", Integer.class).getResultList());
                } finally {
                    em.getTransaction().rollback();
                }
            }
        }
    }

    @Test
    public void testCriteria() {
        try (EntityManager em = emf.createEntityManager()) {
            CriteriaBuilder cb = em.getCriteriaBuilder();
            CriteriaQuery<Integer> query = cb.createQuery(Integer.class);
            Root<SizePerson> person = query.from(SizePerson.class);
            query.select(person.get("id"))
                    .where(cb.equal(cb.size(person.get("friend").<List<SizePerson>>get("friends")), 3))
                    .orderBy(cb.asc(person.get("id")));
            assertEquals(List.of(2, 3, 4), em.createQuery(query).getResultList());
        }
    }

    private void assertRows(String jpql, Integer... expected) {
        try (EntityManager em = emf.createEntityManager()) {
            assertEquals(jpql, List.of(expected), em.createQuery(jpql, Integer.class).getResultList());
        }
    }
}
