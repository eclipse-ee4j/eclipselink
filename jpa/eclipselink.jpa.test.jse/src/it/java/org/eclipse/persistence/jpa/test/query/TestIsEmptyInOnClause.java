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
import jakarta.persistence.Entity;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.Inheritance;
import jakarta.persistence.InheritanceType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Join;
import jakarta.persistence.criteria.JoinType;
import jakarta.persistence.criteria.Root;

import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertEquals;

/**
 * {@code IS [NOT] EMPTY} on a collection behind a to-one relationship in the ON clause of a join.
 * <p>
 * Person 1 has no friend, 2 is a friend of 1, 3 of 2 and 4 of 3. Persons 1 and 2 have tags.
 * All but 1 are students. The pet of person n has the id 10 * n.
 */
@RunWith(EmfRunner.class)
public class TestIsEmptyInOnClause {

    @Entity(name = "OnClausePerson")
    @Table(name = "ON_CLAUSE_PERSON")
    @Inheritance(strategy = InheritanceType.JOINED)
    public static class OnClausePerson {
        @Id
        @Column(name = "PERSON_KEY")
        int id;
        @ManyToOne(fetch = FetchType.LAZY)
        @JoinColumn(name = "FRIEND_KEY")
        OnClausePerson friend;
        @OneToMany(mappedBy = "friend")
        List<OnClausePerson> friends = new ArrayList<>();
        @ElementCollection
        @CollectionTable(name = "ON_CLAUSE_TAG", joinColumns = @JoinColumn(name = "PERSON_FK"))
        Set<String> tags = new HashSet<>();
    }

    @Entity(name = "OnClauseStudent")
    @Table(name = "ON_CLAUSE_STUDENT")
    public static class OnClauseStudent extends OnClausePerson {
        String school;
    }

    @Entity(name = "OnClausePet")
    @Table(name = "ON_CLAUSE_PET")
    public static class OnClausePet {
        @Id
        int id;
        @ManyToOne(fetch = FetchType.LAZY)
        @JoinColumn(name = "OWNER_KEY")
        OnClausePerson owner;
    }

    @Emf(createTables = DDLGen.DROP_CREATE, classes = {OnClausePerson.class, OnClauseStudent.class, OnClausePet.class})
    private EntityManagerFactory emf;

    @Before
    public void setUp() {
        emf.runInTransaction(em -> {
            OnClausePerson friend = null;
            for (int i = 1; i <= 4; i++) {
                OnClausePerson person = i == 1 ? new OnClausePerson() : new OnClauseStudent();
                person.id = i;
                person.friend = friend;
                if (i <= 2) {
                    person.tags.add("a" + i);
                    person.tags.add("b" + i);
                }
                em.persist(person);
                OnClausePet pet = new OnClausePet();
                pet.id = i * 10;
                pet.owner = person;
                em.persist(pet);
                friend = person;
            }
        });
    }

    @After
    public void tearDown() {
        emf.runInTransaction(em -> {
            em.createQuery("DELETE FROM OnClausePet p").executeUpdate();
            for (OnClausePerson person : em.createQuery("SELECT p FROM OnClausePerson p ORDER BY p.id DESC", OnClausePerson.class).getResultList()) {
                em.remove(person);
                em.flush();
            }
        });
    }

    @Test
    public void testElementCollection() {
        assertRows("SELECT p.id, f.id FROM OnClausePerson p LEFT JOIN p.friends f ON f.friend.tags IS NOT EMPTY ORDER BY p.id",
                "1-2", "2-3", "3-null", "4-null");
        assertRows("SELECT p.id, f.id FROM OnClausePerson p LEFT JOIN p.friends f ON f.friend.tags IS EMPTY ORDER BY p.id",
                "1-null", "2-null", "3-4", "4-null");
    }

    @Test
    public void testOneToMany() {
        assertRows("SELECT p.id, f.id FROM OnClausePerson p LEFT JOIN p.friends f ON f.friend.friends IS NOT EMPTY ORDER BY p.id",
                "1-2", "2-3", "3-4", "4-null");
        assertRows("SELECT p.id, f.id FROM OnClausePerson p LEFT JOIN p.friends f ON f.friend.friends IS EMPTY ORDER BY p.id",
                "1-null", "2-null", "3-null", "4-null");
    }

    /** The to-one starts at the other side of the join. Person 1 has no friend, so there are no tags. */
    @Test
    public void testPathFromJoinSource() {
        assertRows("SELECT p.id, f.id FROM OnClausePerson p LEFT JOIN p.friends f ON p.friend.tags IS NOT EMPTY ORDER BY p.id",
                "1-null", "2-3", "3-4", "4-null");
        assertRows("SELECT p.id, f.id FROM OnClausePerson p LEFT JOIN p.friends f ON p.friend.tags IS EMPTY ORDER BY p.id",
                "1-2", "2-null", "3-null", "4-null");
    }

    @Test
    public void testTwoToOnes() {
        assertRows("SELECT p.id, f.id FROM OnClausePerson p LEFT JOIN p.friends f ON f.friend.friend.tags IS NOT EMPTY ORDER BY p.id",
                "1-null", "2-3", "3-4", "4-null");
    }

    @Test
    public void testEntityJoin() {
        assertRows("SELECT p.id, t.id FROM OnClausePerson p LEFT JOIN OnClausePet t ON t.owner = p AND t.owner.tags IS NOT EMPTY ORDER BY p.id",
                "1-10", "2-20", "3-null", "4-null");
        assertRows("SELECT p.id, t.id FROM OnClausePerson p LEFT JOIN OnClausePet t ON t.owner = p AND t.owner.friends IS EMPTY ORDER BY p.id",
                "1-null", "2-null", "3-null", "4-40");
    }

    /** The WHERE clause joins the same to-one, that join is not visible in the ON clause. */
    @Test
    public void testSamePathInOnAndWhere() {
        assertRows("SELECT p.id, f.id FROM OnClausePerson p LEFT JOIN p.friends f ON f.friend.tags IS NOT EMPTY WHERE f.friend.tags IS NOT EMPTY ORDER BY p.id",
                "1-2", "2-3");
        assertRows("SELECT p.id, f.id FROM OnClausePerson p LEFT JOIN p.friends f ON p.friend.friends IS NOT EMPTY WHERE p.friend.tags IS NOT EMPTY ORDER BY p.id",
                "2-3", "3-4");
        assertRows("SELECT p.id, t.id FROM OnClausePerson p LEFT JOIN OnClausePet t ON t.owner = p AND t.owner.tags IS NOT EMPTY WHERE t.owner.tags IS NOT EMPTY ORDER BY p.id",
                "1-10", "2-20");
    }

    @Test
    public void testSamePathInOnAndSelect() {
        assertRows("SELECT p.id, f.friend.id FROM OnClausePerson p LEFT JOIN p.friends f ON f.friend.tags IS NOT EMPTY WHERE f.id > 0 ORDER BY p.id",
                "1-1", "2-2");
    }

    /** The to-one is also an explicit inner join, which is printed in the WHERE clause. */
    @Test
    public void testExplicitInnerJoin() {
        assertRows("SELECT p.id, f.id FROM OnClausePerson p JOIN p.friend g LEFT JOIN p.friends f ON g.tags IS NOT EMPTY ORDER BY p.id",
                "2-3", "3-4", "4-null");
    }

    /** An explicit outer join is visible in the ON clause of a later join. */
    @Test
    public void testExplicitOuterJoin() {
        assertRows("SELECT p.id, f.id FROM OnClausePerson p LEFT JOIN p.friend g LEFT JOIN p.friends f ON g.tags IS NOT EMPTY ORDER BY p.id",
                "1-null", "2-3", "3-4", "4-null");
    }

    /** The left side of the outer join is itself reached through a to-one, it is visible in the ON clause. */
    @Test
    public void testToOneAsLeftSide() {
        assertRows("SELECT t.id, f.id FROM OnClausePet t JOIN t.owner p LEFT JOIN p.friends f ON p.tags IS NOT EMPTY ORDER BY t.id",
                "10-2", "20-3", "30-null", "40-null");
        assertRows("SELECT t.id, f.id FROM OnClausePet t JOIN t.owner p LEFT JOIN p.friends f ON p.tags IS EMPTY ORDER BY t.id",
                "10-null", "20-null", "30-4", "40-null");
        assertRows("SELECT t.id, f.id FROM OnClausePet t LEFT JOIN t.owner.friends f ON t.owner.friends IS NOT EMPTY ORDER BY t.id",
                "10-2", "20-3", "30-4", "40-null");
    }

    @Test
    public void testToOneOfLeftSide() {
        assertRows("SELECT t.id, f.id FROM OnClausePet t JOIN t.owner p LEFT JOIN p.friends f ON p.friend.tags IS NOT EMPTY ORDER BY t.id",
                "10-null", "20-3", "30-4", "40-null");
    }

    /** The first join source is visible in the ON clause of each outer join that follows. */
    @Test
    public void testChainedOuterJoins() {
        assertRows("SELECT t.id, g.id FROM OnClausePet t JOIN t.owner p LEFT JOIN p.friends f LEFT JOIN f.friends g ON p.tags IS NOT EMPTY ORDER BY t.id",
                "10-3", "20-4", "30-null", "40-null");
    }

    /** The condition is true for each friend, so the outer join has to keep all persons. */
    @Test
    public void testTreat() {
        assertRows("SELECT p.id, f.id FROM OnClausePerson p LEFT JOIN TREAT(p.friends AS OnClauseStudent) f ON f.friend.friends IS NOT EMPTY ORDER BY p.id",
                "1-2", "2-3", "3-4", "4-null");
    }

    @Test
    public void testInnerJoin() {
        assertRows("SELECT p.id, f.id FROM OnClausePerson p JOIN p.friends f ON f.friend.tags IS NOT EMPTY ORDER BY p.id",
                "1-2", "2-3");
    }

    @Test
    public void testInSubquery() {
        assertRows("SELECT p.id, p.id FROM OnClausePerson p WHERE p.id IN "
                + "(SELECT f.id FROM OnClausePerson q LEFT JOIN q.friends f ON f.friend.tags IS NOT EMPTY) ORDER BY p.id",
                "2-2", "3-3");
    }

    @Test
    public void testCriteria() {
        try (EntityManager em = emf.createEntityManager()) {
            CriteriaBuilder cb = em.getCriteriaBuilder();
            CriteriaQuery<Object[]> query = cb.createQuery(Object[].class);
            Root<OnClausePerson> person = query.from(OnClausePerson.class);
            Join<OnClausePerson, OnClausePerson> friends = person.join("friends", JoinType.LEFT);
            friends.on(cb.isNotEmpty(friends.get("friend").<Set<String>>get("tags")));
            query.multiselect(person.get("id"), friends.get("id")).orderBy(cb.asc(person.get("id")));
            assertRows(em.createQuery(query).getResultList(), "1-2", "2-3", "3-null", "4-null");
        }
    }

    @Test
    public void testCriteriaToOneAsLeftSide() {
        try (EntityManager em = emf.createEntityManager()) {
            CriteriaBuilder cb = em.getCriteriaBuilder();
            CriteriaQuery<Object[]> query = cb.createQuery(Object[].class);
            Root<OnClausePet> pet = query.from(OnClausePet.class);
            Join<OnClausePet, OnClausePerson> owner = pet.join("owner");
            Join<OnClausePerson, OnClausePerson> friends = owner.join("friends", JoinType.LEFT);
            friends.on(cb.isNotEmpty(owner.<Set<String>>get("tags")));
            query.multiselect(pet.get("id"), friends.get("id")).orderBy(cb.asc(pet.get("id")));
            assertRows(em.createQuery(query).getResultList(), "10-2", "20-3", "30-null", "40-null");
        }
    }

    private void assertRows(String jpql, String... expected) {
        try (EntityManager em = emf.createEntityManager()) {
            assertRows(em.createQuery(jpql, Object[].class).getResultList(), expected);
        }
    }

    private static void assertRows(List<Object[]> rows, String... expected) {
        // The ids are ints, so the query returns 0 instead of null for a missing row. No person or pet has the id 0.
        assertEquals(List.of(expected), rows.stream().map(r -> r[0] + "-" + (Integer.valueOf(0).equals(r[1]) ? null : r[1])).toList());
    }
}
