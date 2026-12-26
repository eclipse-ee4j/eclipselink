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
//     12/24/2026: Doug Clarke
//       - #3295: Paginate an ordered collection whose elements fetch join their own collections (developed with AI assistance)
package org.eclipse.persistence.jpa.test.query;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.PersistenceUnitUtil;
import jakarta.persistence.TypedQuery;

import org.eclipse.persistence.config.QueryHints;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.jpa.test.query.model.JoinFetchRoster;
import org.eclipse.persistence.jpa.test.query.model.JoinFetchRoster.Badge;
import org.eclipse.persistence.jpa.test.query.model.JoinFetchRoster.Member;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

/**
 * A page of rosters reads their collections in batches. The elements fetch join their own collections, so their rows
 * repeat in the batch read, and the duplicates must not end the read or be lost (#3295). Reported by Robert Patrick in
 * the review of #3266.
 */
@RunWith(EmfRunner.class)
public class TestNestedOrderedFetchJoinPagination {

    /** Pages of one, two and three rosters, one with room for all their rows, and no pagination (0). */
    private static final int[] PAGES = { 1, 2, 3, 100, 0 };

    @Emf(createTables = DDLGen.DROP_CREATE, classes = { JoinFetchRoster.class, Member.class, Badge.class })
    private EntityManagerFactory emf;

    /**
     * Roster 1 has two members, inserted in the reverse of their id order, each with two aliases and two badges, and two
     * sorted members with two aliases each. Roster 2 has one member and one sorted member without aliases or badges.
     * Roster 3 has nothing. Member 12 mentors rosters 1 and 2, and member 111 is a guest of both.
     */
    @Before
    public void persistRosters() {
        try (EntityManager em = emf.createEntityManager()) {
            em.getTransaction().begin();
            if (em.createQuery("SELECT COUNT(r) FROM JoinFetchRoster r", Long.class).getSingleResult() == 0) {
                JoinFetchRoster first = new JoinFetchRoster(1);
                for (long id : new long[] { 12, 11 }) {
                    Member member = new Member(id, "m" + id);
                    member.getAliases().addAll(Set.of("a" + id, "b" + id));
                    member.getBadges().add(new Badge(id * 10 + 2));
                    member.getBadges().add(new Badge(id * 10 + 1));
                    first.getMembers().add(member);
                    Member sorted = new Member(id + 100, "s" + id);
                    sorted.getAliases().addAll(Set.of("c" + id, "d" + id));
                    first.getSorted().add(sorted);
                }
                Member m12 = first.getMembers().get(0);
                Member m11 = first.getMembers().get(1);
                Member s11 = first.getSorted().get(1);
                JoinFetchRoster second = new JoinFetchRoster(2);
                Member m21 = new Member(21, "m21");
                Member s21 = new Member(121, "s21");
                second.getMembers().add(m21);
                second.getSorted().add(s21);

                first.getMentors().addAll(List.of(m12, m21));
                second.getMentors().addAll(List.of(m11, m12));
                first.getGuests().addAll(List.of(s11, s21));
                second.getGuests().add(s11);
                first.getByName().put(m12.getName(), m12);
                first.getByName().put(m11.getName(), m11);
                second.getByName().put(m21.getName(), m21);
                first.setCaptain(m11);
                second.setCaptain(m12);
                em.persist(first);
                em.persist(second);
                em.persist(new JoinFetchRoster(3));
            }
            em.getTransaction().commit();
        }
    }

    @Test
    public void testMappedFetchJoins() {
        for (int max : PAGES) {
            for (boolean readOnly : new boolean[] { false, true }) {
                emf.getCache().evictAll();
                try (EntityManager em = emf.createEntityManager()) {
                    TypedQuery<JoinFetchRoster> query = em.createQuery("SELECT r FROM JoinFetchRoster r ORDER BY r.id",
                            JoinFetchRoster.class).setHint(QueryHints.READ_ONLY, readOnly);
                    assertRosters(max + ", " + readOnly, 1, max, (max == 0 ? query : query.setMaxResults(max)).getResultList());
                }
            }
        }
    }

    @Test
    public void testFirstResult() {
        emf.getCache().evictAll();
        try (EntityManager em = emf.createEntityManager()) {
            assertRosters("first 1", 2, 2, em.createQuery("SELECT r FROM JoinFetchRoster r ORDER BY r.id", JoinFetchRoster.class)
                    .setFirstResult(1).setMaxResults(2).getResultList());
        }
    }

    /**
     * A page of an explicit fetch join counts the rows of the join, as before, so only a page with room for all of them,
     * and no pagination, are checked.
     */
    @Test
    public void testExplicitFetchJoin() {
        for (int max : new int[] { 100, 0 }) {
            emf.getCache().evictAll();
            try (EntityManager em = emf.createEntityManager()) {
                TypedQuery<JoinFetchRoster> query = em.createQuery(
                        "SELECT DISTINCT r FROM JoinFetchRoster r LEFT JOIN FETCH r.members ORDER BY r.id", JoinFetchRoster.class);
                assertRosters("explicit " + max, 1, max, (max == 0 ? query : query.setMaxResults(max)).getResultList());
            }
        }
    }

    /** Batch reads every relationship of the rosters, with and without pagination. */
    @Test
    public void testBatchHint() {
        for (String type : new String[] { "JOIN", "EXISTS", "IN" }) {
            for (int max : new int[] { 2, 0 }) {
                emf.getCache().evictAll();
                try (EntityManager em = emf.createEntityManager()) {
                    TypedQuery<JoinFetchRoster> query = em.createQuery("SELECT r FROM JoinFetchRoster r ORDER BY r.id",
                            JoinFetchRoster.class).setHint(QueryHints.BATCH_TYPE, type);
                    for (String attribute : new String[] { "members", "sorted", "mentors", "guests", "byName", "captain" }) {
                        query.setHint(QueryHints.BATCH, "r." + attribute);
                    }
                    assertRosters(type + ", " + max, 1, max, (max == 0 ? query : query.setMaxResults(max)).getResultList());
                }
            }
        }
    }

    /**
     * Reads roster 2 alone, whose mentor 12 and guest 111 are also roster 1's. Without pagination, a WHERE clause leaves
     * the collections unloaded (#3297), so only pages are checked.
     */
    @Test
    public void testSharedTargets() {
        for (int max : new int[] { 1, 2, 100 }) {
            emf.getCache().evictAll();
            try (EntityManager em = emf.createEntityManager()) {
                TypedQuery<JoinFetchRoster> query = em.createQuery(
                        "SELECT r FROM JoinFetchRoster r WHERE r.id > 1 ORDER BY r.id", JoinFetchRoster.class);
                assertRosters("shared " + max, 2, max, (max == 0 ? query : query.setMaxResults(max)).getResultList());
            }
        }
    }

    /** Checks the rosters from firstId on, at most max of them (0 for all), and that their collections are loaded. */
    private void assertRosters(String context, long firstId, int max, List<JoinFetchRoster> rosters) {
        int expected = (int) Math.min(max == 0 ? 3 : max, 4 - firstId);
        assertEquals(context, expected, rosters.size());
        PersistenceUnitUtil util = emf.getPersistenceUnitUtil();
        for (int i = 0; i < rosters.size(); i++) {
            JoinFetchRoster roster = rosters.get(i);
            long id = firstId + i;
            assertEquals(context, id, roster.getId());
            assertTrue(context + ", roster " + id, util.isLoaded(roster, "members"));
            assertTrue(context + ", roster " + id, util.isLoaded(roster, "sorted"));
            assertTrue(context + ", roster " + id, util.isLoaded(roster, "mentors"));
            assertTrue(context + ", roster " + id, util.isLoaded(roster, "guests"));
            assertTrue(context + ", roster " + id, util.isLoaded(roster, "byName"));
            if (id == 1) {
                assertEquals(context, List.of(12L, 11L), ids(roster.getMembers()));
                assertEquals(context, List.of(112L, 111L), ids(roster.getSorted()));
                for (Member member : roster.getMembers()) {
                    // The aliases are read when they are first used: a mapping fetch join is not nested in another join.
                    assertEquals(context, Set.of("a" + member.getId(), "b" + member.getId()), member.getAliases());
                    assertEquals(context, List.of(member.getId() * 10 + 2, member.getId() * 10 + 1), badgeIds(member));
                }
                for (Member member : roster.getSorted()) {
                    long base = member.getId() - 100;
                    assertEquals(context, Set.of("c" + base, "d" + base), member.getAliases());
                }
                assertEquals(context, List.of(12L, 21L), ids(roster.getMentors()));
                assertEquals(context, Set.of(111L, 121L), Set.copyOf(ids(roster.getGuests())));
                assertEquals(context, Map.of("m12", 12L, "m11", 11L), ids(roster.getByName()));
                assertEquals(context, 11L, roster.getCaptain().getId());
                assertEquals(context, Set.of("a12", "b12"), roster.getMentors().get(0).getAliases());
                assertEquals(context, List.of(122L, 121L), badgeIds(roster.getMentors().get(0)));
            } else if (id == 2) {
                assertEquals(context, List.of(21L), ids(roster.getMembers()));
                assertEquals(context, Set.of(), roster.getMembers().get(0).getAliases());
                assertEquals(context, List.of(), roster.getMembers().get(0).getBadges());
                assertEquals(context, List.of(121L), ids(roster.getSorted()));
                assertEquals(context, List.of(11L, 12L), ids(roster.getMentors()));
                assertEquals(context, List.of(111L), ids(roster.getGuests()));
                assertEquals(context, Map.of("m21", 21L), ids(roster.getByName()));
                assertEquals(context, 12L, roster.getCaptain().getId());
                assertEquals(context, Set.of("a12", "b12"), roster.getCaptain().getAliases());
                assertEquals(context, List.of(122L, 121L), badgeIds(roster.getMentors().get(1)));
                assertEquals(context, List.of(112L, 111L), badgeIds(roster.getMentors().get(0)));
                assertEquals(context, Set.of("c11", "d11"), roster.getGuests().get(0).getAliases());
            } else {
                assertEquals(context, List.of(), roster.getMembers());
                assertEquals(context, List.of(), roster.getSorted());
                assertEquals(context, List.of(), roster.getMentors());
                assertEquals(context, List.of(), roster.getGuests());
                assertEquals(context, Map.of(), roster.getByName());
                assertEquals(context, null, roster.getCaptain());
            }
        }
    }

    private static List<Long> ids(List<Member> members) {
        return members.stream().map(Member::getId).collect(Collectors.toList());
    }

    private static List<Long> badgeIds(Member member) {
        return member.getBadges().stream().map(Badge::getId).collect(Collectors.toList());
    }

    private static Map<String, Long> ids(Map<String, Member> members) {
        return members.entrySet().stream().collect(Collectors.toMap(Map.Entry::getKey, e -> e.getValue().getId()));
    }
}
