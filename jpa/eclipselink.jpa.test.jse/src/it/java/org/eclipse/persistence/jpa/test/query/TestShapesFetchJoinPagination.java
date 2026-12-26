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
//     12/26/2026: Doug Clarke
//       - #3295: Batch reads of shared targets that fetch join collections, in more mapping shapes (developed with AI assistance)
package org.eclipse.persistence.jpa.test.query;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.fail;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Collectors;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.PersistenceUnitUtil;
import jakarta.persistence.TypedQuery;

import org.eclipse.persistence.config.HintValues;
import org.eclipse.persistence.config.QueryHints;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.jpa.test.query.model.JoinFetchShapes;
import org.eclipse.persistence.jpa.test.query.model.JoinFetchShapes.Address;
import org.eclipse.persistence.jpa.test.query.model.JoinFetchShapes.Animal;
import org.eclipse.persistence.jpa.test.query.model.JoinFetchShapes.Coach;
import org.eclipse.persistence.jpa.test.query.model.JoinFetchShapes.Dog;
import org.eclipse.persistence.jpa.test.query.model.JoinFetchShapes.Member;
import org.eclipse.persistence.jpa.test.query.model.JoinFetchShapes.Person;
import org.eclipse.persistence.jpa.test.query.model.JoinFetchShapes.Player;
import org.eclipse.persistence.jpa.test.query.model.JoinFetchShapes.ShapeBadge;
import org.eclipse.persistence.jpa.test.query.model.JoinFetchShapes.Strict;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

/**
 * A page of clubs reads their many-to-many collections in batches. The targets are shared by clubs and fetch join their
 * own collections, so their rows repeat in the batch read (#3295). This covers the mapping shapes of the targets that
 * {@link TestNestedOrderedFetchJoinPagination} does not: JOINED and SINGLE_TABLE inheritance with the fetch join on a
 * subclass, a composite primary key, maps, an element collection of embeddables, an inner fetch join, and an ordered list
 * that holds a target more than once.
 */
@RunWith(EmfRunner.class)
public class TestShapesFetchJoinPagination {

    /** Pages of one, two and three clubs, one with room for all their rows, and no pagination (0). */
    private static final int[] PAGES = { 1, 2, 3, 100, 0 };

    private static final String[] BATCHED = { "people", "animals", "players", "byCode", "byId", "stricts", "repeats" };

    @Emf(createTables = DDLGen.DROP_CREATE, classes = { JoinFetchShapes.class, Person.class, Coach.class, Animal.class,
            Dog.class, Player.class, Member.class, Strict.class, ShapeBadge.class })
    private EntityManagerFactory emf;

    /**
     * Coach 1, dog 1, player a1, member 1 and strict 1 belong to clubs 1 and 2; coach 3, dog 3, player b1 and strict 2 do
     * too. Club 1 repeats member 1, and club 2 repeats member 2. Club 3 has the targets that fetch join nothing.
     */
    @Before
    public void persistClubs() throws SQLException {
        try (EntityManager em = emf.createEntityManager()) {
            em.getTransaction().begin();
            if (em.createQuery("SELECT COUNT(c) FROM JoinFetchShapes c", Long.class).getSingleResult() == 0) {
                dropPrimaryKey(em.unwrap(Connection.class), "JF_SHAPE_CLUB_REPEAT", "CLUB_ID", "MEMBER_ID");

                Coach c1 = coach(1);
                Person p2 = new Person(2);
                Coach c3 = coach(3);
                Dog d1 = dog(1);
                Animal a2 = new Animal(2);
                Dog d3 = dog(3);
                Player a1 = player("a", 1, 212, 211);
                Player a2p = player("a", 2);
                Player b1 = player("b", 1, 232, 231);
                Member m1 = member(1, 312, 311);
                Member m2 = member(2, 322, 321);
                Member m3 = member(3);
                Strict s1 = strict(1);
                Strict s2 = strict(2);
                for (Object target : List.of(c1, p2, c3, d1, a2, d3, a1, a2p, b1, m1, m2, m3, s1, s2)) {
                    em.persist(target);
                }

                JoinFetchShapes k1 = new JoinFetchShapes(1, "k1");
                k1.getPeople().addAll(List.of(c1, p2, c3));
                k1.getAnimals().addAll(List.of(d1, a2, d3));
                k1.getPlayers().addAll(List.of(a1, a2p, b1));
                k1.getByCode().putAll(Map.of("x", m1, "y", m2));
                k1.getById().putAll(Map.of(1L, m1, 3L, m3));
                k1.getStricts().addAll(List.of(s1, s2));
                k1.getRepeats().addAll(List.of(m1, m2, m1));

                JoinFetchShapes k2 = new JoinFetchShapes(2, "k2");
                k2.getPeople().addAll(List.of(c3, c1));
                k2.getAnimals().addAll(List.of(d3, d1));
                k2.getPlayers().addAll(List.of(b1, a1));
                k2.getByCode().putAll(Map.of("x", m2, "z", m1));
                k2.getById().putAll(Map.of(1L, m1, 2L, m2));
                k2.getStricts().addAll(List.of(s2, s1));
                k2.getRepeats().addAll(List.of(m2, m2));

                JoinFetchShapes k3 = new JoinFetchShapes(3, "k3");
                k3.getPeople().add(p2);
                k3.getAnimals().add(a2);
                k3.getPlayers().add(a2p);
                k3.getById().put(3L, m3);
                k3.getRepeats().add(m3);
                for (JoinFetchShapes club : List.of(k1, k2, k3)) {
                    em.persist(club);
                }
            }
            em.getTransaction().commit();
        }
    }

    /**
     * Lists may hold a target more than once only without the join table's primary key. MySQL and MariaDB need an index
     * on each of the given foreign key columns first.
     */
    static void dropPrimaryKey(Connection connection, String table, String... columns) throws SQLException {
        DatabaseMetaData metaData = connection.getMetaData();
        String name = metaData.storesLowerCaseIdentifiers() ? table.toLowerCase() : table;
        String constraint = null;
        try (ResultSet keys = metaData.getPrimaryKeys(connection.getCatalog(), null, name)) {
            while (keys.next()) {
                constraint = keys.getString("PK_NAME");
            }
        }
        try (Statement statement = connection.createStatement()) {
            if (constraint == null || "PRIMARY".equalsIgnoreCase(constraint)) {
                // MySQL and MariaDB keep the foreign keys' columns in the primary key's index until they have their own.
                for (int i = 0; i < columns.length; i++) {
                    statement.executeUpdate("CREATE INDEX " + table + "_X" + i + " ON " + table + " (" + columns[i] + ")");
                }
                statement.executeUpdate("ALTER TABLE " + table + " DROP PRIMARY KEY");
            } else {
                // Generated names, such as Derby's, need quotes.
                statement.executeUpdate("ALTER TABLE " + table + " DROP CONSTRAINT \"" + constraint + "\"");
            }
        }
    }

    private static Coach coach(long id) {
        Coach coach = new Coach(id);
        coach.getBadges().addAll(List.of(new ShapeBadge(id * 10 + 2), new ShapeBadge(id * 10 + 1)));
        return coach;
    }

    private static Dog dog(long id) {
        Dog dog = new Dog(id);
        dog.getTricks().addAll(List.of(new ShapeBadge(100 + id * 10 + 2), new ShapeBadge(100 + id * 10 + 1)));
        return dog;
    }

    private static Player player(String team, int shirt, long... badges) {
        Player player = new Player(team, shirt);
        for (long badge : badges) {
            player.getBadges().add(new ShapeBadge(badge));
        }
        return player;
    }

    private static Member member(long id, long... badges) {
        Member member = new Member(id);
        for (long badge : badges) {
            member.getBadges().add(new ShapeBadge(badge));
        }
        member.getAddresses().addAll(List.of(new Address("c" + id, 2), new Address("c" + id, 1)));
        return member;
    }

    private static Strict strict(long id) {
        Strict strict = new Strict(id);
        strict.getBadges().addAll(List.of(new ShapeBadge(400 + id * 10 + 2), new ShapeBadge(400 + id * 10 + 1)));
        return strict;
    }

    @Test
    public void testMappedFetchJoins() {
        for (int max : PAGES) {
            for (boolean readOnly : new boolean[] { false, true }) {
                check("page " + max + ", read-only " + readOnly, 1, max, keepsRepeats(max), query -> {
                    query.setHint(QueryHints.READ_ONLY, readOnly);
                    if (max > 0) {
                        query.setMaxResults(max);
                    }
                });
            }
        }
    }

    @Test
    public void testFirstResult() {
        check("first 1", 2, 2, true, query -> query.setFirstResult(1).setMaxResults(2));
    }

    @Test
    public void testBatchHint() {
        for (String type : new String[] { "JOIN", "EXISTS", "IN" }) {
            for (int max : new int[] { 2, 0 }) {
                check("batch " + type + ", page " + max, 1, max, keepsRepeats(max), query -> {
                    query.setHint(QueryHints.BATCH_TYPE, type);
                    for (String attribute : BATCHED) {
                        query.setHint(QueryHints.BATCH, "c." + attribute);
                    }
                    if (max > 0) {
                        query.setMaxResults(max);
                    }
                });
            }
        }
    }

    /** A second page read finds the clubs' targets in the shared cache, and a refresh reads them again. */
    @Test
    public void testCachedAndRefreshed() {
        emf.getCache().evictAll();
        try (EntityManager em = emf.createEntityManager()) {
            assertClubs("cold", 1, 100, true, read(em, query -> query.setMaxResults(100)));
        }
        try (EntityManager em = emf.createEntityManager()) {
            assertClubs("cached", 1, 100, true, read(em, query -> query.setMaxResults(100)));
            assertClubs("refreshed", 1, 100, true, read(em, query -> query.setMaxResults(100).setHint(QueryHints.REFRESH, HintValues.TRUE)));
        }
    }

    /** An unpaged read can drop the repeated elements of a list and change its order, whatever its hints (#3324). */
    private static boolean keepsRepeats(int max) {
        return max > 0;
    }

    private void check(String context, int first, int max, boolean repeats, Consumer<TypedQuery<JoinFetchShapes>> configure) {
        emf.getCache().evictAll();
        try (EntityManager em = emf.createEntityManager()) {
            assertClubs(context, first, max, repeats, read(em, configure));
        }
    }

    private static List<JoinFetchShapes> read(EntityManager em, Consumer<TypedQuery<JoinFetchShapes>> configure) {
        TypedQuery<JoinFetchShapes> query = em.createQuery("SELECT c FROM JoinFetchShapes c ORDER BY c.id", JoinFetchShapes.class);
        configure.accept(query);
        return query.getResultList();
    }

    private void assertClubs(String context, int first, int max, boolean repeats, List<JoinFetchShapes> clubs) {
        int last = max == 0 ? 3 : Math.min(3, first + max - 1);
        assertEquals(context + ": clubs", range(first, last), ids(clubs, JoinFetchShapes::getId));
        PersistenceUnitUtil util = emf.getPersistenceUnitUtil();
        List<String> errors = new ArrayList<>();
        for (JoinFetchShapes club : clubs) {
            String at = context + ", club " + club.getId();
            for (String attribute : BATCHED) {
                if (!util.isLoaded(club, attribute)) {
                    errors.add(at + ": " + attribute + " not loaded");
                }
            }
            long id = club.getId();
            expect(errors, at + ": people", id == 1 ? List.of(1L, 2L, 3L) : id == 2 ? List.of(3L, 1L) : List.of(2L), ids(club.getPeople(), Person::getId));
            expect(errors, at + ": animals", id == 1 ? List.of(1L, 2L, 3L) : id == 2 ? List.of(3L, 1L) : List.of(2L), ids(club.getAnimals(), Animal::getId));
            expect(errors, at + ": players", id == 1 ? List.of("a1", "a2", "b1") : id == 2 ? List.of("b1", "a1") : List.of("a2"),
                    ids(club.getPlayers(), player -> player.getTeam() + player.getShirt()));
            expect(errors, at + ": by code", id == 1 ? Map.of("x", 1L, "y", 2L) : id == 2 ? Map.of("x", 2L, "z", 1L) : Map.of(),
                    club.getByCode().entrySet().stream().collect(Collectors.toMap(Map.Entry::getKey, entry -> entry.getValue().getId())));
            expect(errors, at + ": by id", id == 1 ? Map.of(1L, 1L, 3L, 3L) : id == 2 ? Map.of(1L, 1L, 2L, 2L) : Map.of(3L, 3L),
                    club.getById().entrySet().stream().collect(Collectors.toMap(Map.Entry::getKey, entry -> entry.getValue().getId())));
            expect(errors, at + ": stricts", id == 1 ? List.of(1L, 2L) : id == 2 ? List.of(2L, 1L) : List.of(), ids(club.getStricts(), Strict::getId));
            List<Long> repeated = id == 1 ? List.of(1L, 2L, 1L) : id == 2 ? List.of(2L, 2L) : List.of(3L);
            List<Long> read = ids(club.getRepeats(), Member::getId);
            if (repeats) {
                expect(errors, at + ": repeats", repeated, read);
            } else {
                expect(errors, at + ": distinct repeats", distinct(repeated), distinct(read));
            }

            for (Person person : club.getPeople()) {
                if (person instanceof Coach coach) {
                    expect(errors, at + ": coach " + coach.getId(), List.of(coach.getId() * 10 + 2, coach.getId() * 10 + 1), badges(coach.getBadges()));
                } else {
                    expect(errors, at + ": person class", Person.class, person.getClass());
                }
            }
            for (Animal animal : club.getAnimals()) {
                if (animal instanceof Dog dog) {
                    expect(errors, at + ": dog " + dog.getId(), List.of(100 + dog.getId() * 10 + 2, 100 + dog.getId() * 10 + 1), badges(dog.getTricks()));
                } else {
                    expect(errors, at + ": animal class", Animal.class, animal.getClass());
                }
            }
            for (Player player : club.getPlayers()) {
                String key = player.getTeam() + player.getShirt();
                expect(errors, at + ": player " + key, key.equals("a1") ? List.of(212L, 211L) : key.equals("b1") ? List.of(232L, 231L) : List.of(),
                        badges(player.getBadges()));
            }
            List<Member> members = new ArrayList<>(club.getRepeats());
            members.addAll(club.getByCode().values());
            members.addAll(club.getById().values());
            for (Member member : members) {
                long m = member.getId();
                expect(errors, at + ": member " + m, m == 3 ? List.of() : List.of(300 + m * 10 + 2, 300 + m * 10 + 1), badges(member.getBadges()));
                expect(errors, at + ": member " + m + " addresses", List.of("c" + m + "2", "c" + m + "1"),
                        member.getAddresses().stream().map(Address::toString).collect(Collectors.toList()));
            }
            for (Strict strict : club.getStricts()) {
                expect(errors, at + ": strict " + strict.getId(), List.of(400 + strict.getId() * 10 + 2, 400 + strict.getId() * 10 + 1),
                        badges(strict.getBadges()));
            }
        }
        if (!errors.isEmpty()) {
            fail(errors.size() + " mismatches:\n  " + String.join("\n  ", errors));
        }
    }

    private static void expect(List<String> errors, String what, Object expected, Object actual) {
        if (!expected.equals(actual)) {
            errors.add(what + ": expected " + expected + " but was " + actual);
        }
    }

    private static <T, K> List<K> ids(List<T> list, Function<T, K> id) {
        return list.stream().map(id).collect(Collectors.toList());
    }

    private static List<Long> distinct(List<Long> ids) {
        return ids.stream().distinct().sorted().collect(Collectors.toList());
    }

    private static List<Long> badges(List<ShapeBadge> badges) {
        return ids(badges, ShapeBadge::getId);
    }

    private static List<Long> range(int first, int last) {
        List<Long> ids = new ArrayList<>();
        for (long id = first; id <= last; id++) {
            ids.add(id);
        }
        return ids;
    }
}
