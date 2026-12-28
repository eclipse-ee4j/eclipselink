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
package org.eclipse.persistence.jpa.test.query.model;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import jakarta.persistence.CascadeType;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.DiscriminatorColumn;
import jakarta.persistence.Embeddable;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Inheritance;
import jakarta.persistence.InheritanceType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinColumns;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.MapKey;
import jakarta.persistence.MapKeyColumn;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.Table;

import org.eclipse.persistence.annotations.JoinFetch;
import org.eclipse.persistence.annotations.JoinFetchType;

/**
 * A club whose many-to-many collections reach targets in other mapping shapes: JOINED and SINGLE_TABLE inheritance
 * with a fetch join on the subclass only, a composite primary key, maps keyed by a column and by an attribute, a
 * target that fetch joins with an inner join, and an ordered list that holds a target more than once. The targets
 * fetch join their own collections and are shared by clubs.
 */
@Entity
@Table(name = "JF_SHAPE_CLUB")
public class JoinFetchShapes {

    @Id
    private long id;

    private String name;

    @ManyToMany
    @JoinTable(name = "JF_SHAPE_CLUB_PERSON", joinColumns = @JoinColumn(name = "CLUB_ID"),
            inverseJoinColumns = @JoinColumn(name = "PERSON_ID"))
    @OrderColumn(name = "PERSON_POS")
    @JoinFetch(JoinFetchType.OUTER)
    private List<Person> people = new ArrayList<>();

    @ManyToMany
    @JoinTable(name = "JF_SHAPE_CLUB_ANIMAL", joinColumns = @JoinColumn(name = "CLUB_ID"),
            inverseJoinColumns = @JoinColumn(name = "ANIMAL_ID"))
    @OrderColumn(name = "ANIMAL_POS")
    @JoinFetch(JoinFetchType.OUTER)
    private List<Animal> animals = new ArrayList<>();

    @ManyToMany
    @JoinTable(name = "JF_SHAPE_CLUB_PLAYER", joinColumns = @JoinColumn(name = "CLUB_ID"),
            inverseJoinColumns = { @JoinColumn(name = "PLAYER_TEAM", referencedColumnName = "TEAM"),
                    @JoinColumn(name = "PLAYER_SHIRT", referencedColumnName = "SHIRT") })
    @OrderColumn(name = "PLAYER_POS")
    @JoinFetch(JoinFetchType.OUTER)
    private List<Player> players = new ArrayList<>();

    @ManyToMany
    @JoinTable(name = "JF_SHAPE_CLUB_CODE", joinColumns = @JoinColumn(name = "CLUB_ID"),
            inverseJoinColumns = @JoinColumn(name = "MEMBER_ID"))
    @MapKeyColumn(name = "MEMBER_CODE")
    @JoinFetch(JoinFetchType.OUTER)
    private Map<String, Member> byCode = new HashMap<>();

    @ManyToMany
    @JoinTable(name = "JF_SHAPE_CLUB_MEMBER", joinColumns = @JoinColumn(name = "CLUB_ID"),
            inverseJoinColumns = @JoinColumn(name = "MEMBER_ID"))
    @MapKey(name = "id")
    @JoinFetch(JoinFetchType.OUTER)
    private Map<Long, Member> byId = new HashMap<>();

    @ManyToMany
    @JoinTable(name = "JF_SHAPE_CLUB_STRICT", joinColumns = @JoinColumn(name = "CLUB_ID"),
            inverseJoinColumns = @JoinColumn(name = "STRICT_ID"))
    @OrderColumn(name = "STRICT_POS")
    @JoinFetch(JoinFetchType.OUTER)
    private List<Strict> stricts = new ArrayList<>();

    /** The test removes the primary key of this join table, so that the list can hold a member more than once. */
    @ManyToMany
    @JoinTable(name = "JF_SHAPE_CLUB_REPEAT", joinColumns = @JoinColumn(name = "CLUB_ID"),
            inverseJoinColumns = @JoinColumn(name = "MEMBER_ID"))
    @OrderColumn(name = "REPEAT_POS")
    @JoinFetch(JoinFetchType.OUTER)
    private List<Member> repeats = new ArrayList<>();

    public JoinFetchShapes() {
    }

    public JoinFetchShapes(long id, String name) {
        this.id = id;
        this.name = name;
    }

    public long getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public List<Person> getPeople() {
        return people;
    }

    public List<Animal> getAnimals() {
        return animals;
    }

    public List<Player> getPlayers() {
        return players;
    }

    public Map<String, Member> getByCode() {
        return byCode;
    }

    public Map<Long, Member> getById() {
        return byId;
    }

    public List<Strict> getStricts() {
        return stricts;
    }

    public List<Member> getRepeats() {
        return repeats;
    }

    /** JOINED inheritance; only the subclass fetch joins a collection. */
    @Entity(name = "ShapePerson")
    @Table(name = "JF_SHAPE_PERSON")
    @Inheritance(strategy = InheritanceType.JOINED)
    @DiscriminatorColumn(name = "KIND")
    public static class Person {

        @Id
        private long id;

        public Person() {
        }

        public Person(long id) {
            this.id = id;
        }

        public long getId() {
            return id;
        }
    }

    @Entity(name = "ShapeCoach")
    @Table(name = "JF_SHAPE_COACH")
    public static class Coach extends Person {

        @OneToMany(cascade = CascadeType.ALL)
        @JoinColumn(name = "COACH_ID")
        @OrderColumn(name = "COACH_POS")
        @JoinFetch(JoinFetchType.OUTER)
        private List<ShapeBadge> badges = new ArrayList<>();

        public Coach() {
        }

        public Coach(long id) {
            super(id);
        }

        public List<ShapeBadge> getBadges() {
            return badges;
        }
    }

    /** SINGLE_TABLE inheritance; only the subclass fetch joins a collection. */
    @Entity(name = "ShapeAnimal")
    @Table(name = "JF_SHAPE_ANIMAL")
    @Inheritance(strategy = InheritanceType.SINGLE_TABLE)
    @DiscriminatorColumn(name = "KIND")
    public static class Animal {

        @Id
        private long id;

        public Animal() {
        }

        public Animal(long id) {
            this.id = id;
        }

        public long getId() {
            return id;
        }
    }

    @Entity(name = "ShapeDog")
    public static class Dog extends Animal {

        @OneToMany(cascade = CascadeType.ALL)
        @JoinColumn(name = "DOG_ID")
        @OrderColumn(name = "DOG_POS")
        @JoinFetch(JoinFetchType.OUTER)
        private List<ShapeBadge> tricks = new ArrayList<>();

        public Dog() {
        }

        public Dog(long id) {
            super(id);
        }

        public List<ShapeBadge> getTricks() {
            return tricks;
        }
    }

    public static class PlayerId implements Serializable {

        private static final long serialVersionUID = 1L;

        private String team;
        private int shirt;

        public PlayerId() {
        }

        public PlayerId(String team, int shirt) {
            this.team = team;
            this.shirt = shirt;
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof PlayerId id && Objects.equals(team, id.team) && shirt == id.shirt;
        }

        @Override
        public int hashCode() {
            return Objects.hash(team, shirt);
        }
    }

    /** A composite primary key. */
    @Entity(name = "ShapePlayer")
    @Table(name = "JF_SHAPE_PLAYER")
    @IdClass(PlayerId.class)
    public static class Player {

        @Id
        private String team;

        @Id
        private int shirt;

        @OneToMany(cascade = CascadeType.ALL)
        @JoinColumns({ @JoinColumn(name = "PLAYER_TEAM", referencedColumnName = "TEAM"),
                @JoinColumn(name = "PLAYER_SHIRT", referencedColumnName = "SHIRT") })
        @OrderColumn(name = "PLAYER_POS")
        @JoinFetch(JoinFetchType.OUTER)
        private List<ShapeBadge> badges = new ArrayList<>();

        public Player() {
        }

        public Player(String team, int shirt) {
            this.team = team;
            this.shirt = shirt;
        }

        public String getTeam() {
            return team;
        }

        public int getShirt() {
            return shirt;
        }

        public List<ShapeBadge> getBadges() {
            return badges;
        }
    }

    @Embeddable
    public static class Address {

        private String city;
        private int zip;

        public Address() {
        }

        public Address(String city, int zip) {
            this.city = city;
            this.zip = zip;
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Address address && Objects.equals(city, address.city) && zip == address.zip;
        }

        @Override
        public int hashCode() {
            return Objects.hash(city, zip);
        }

        @Override
        public String toString() {
            return city + zip;
        }
    }

    /** Fetch joins an ordered collection of entities and an ordered collection of embeddables. */
    @Entity(name = "ShapeMember")
    @Table(name = "JF_SHAPE_MEMBER")
    public static class Member {

        @Id
        private long id;

        @OneToMany(cascade = CascadeType.ALL)
        @JoinColumn(name = "MEMBER_ID")
        @OrderColumn(name = "MEMBER_POS")
        @JoinFetch(JoinFetchType.OUTER)
        private List<ShapeBadge> badges = new ArrayList<>();

        @ElementCollection
        @CollectionTable(name = "JF_SHAPE_ADDRESS", joinColumns = @JoinColumn(name = "MEMBER_ID"))
        @OrderColumn(name = "ADDRESS_POS")
        @JoinFetch(JoinFetchType.OUTER)
        private List<Address> addresses = new ArrayList<>();

        public Member() {
        }

        public Member(long id) {
            this.id = id;
        }

        public long getId() {
            return id;
        }

        public List<ShapeBadge> getBadges() {
            return badges;
        }

        public List<Address> getAddresses() {
            return addresses;
        }
    }

    /** Fetch joins its collection with an inner join. */
    @Entity(name = "ShapeStrict")
    @Table(name = "JF_SHAPE_STRICT")
    public static class Strict {

        @Id
        private long id;

        @OneToMany(cascade = CascadeType.ALL)
        @JoinColumn(name = "STRICT_ID")
        @OrderColumn(name = "STRICT_POS")
        @JoinFetch(JoinFetchType.INNER)
        private List<ShapeBadge> badges = new ArrayList<>();

        public Strict() {
        }

        public Strict(long id) {
            this.id = id;
        }

        public long getId() {
            return id;
        }

        public List<ShapeBadge> getBadges() {
            return badges;
        }
    }

    @Entity(name = "ShapeBadge")
    @Table(name = "JF_SHAPE_BADGE")
    public static class ShapeBadge {

        @Id
        private long id;

        public ShapeBadge() {
        }

        public ShapeBadge(long id) {
            this.id = id;
        }

        public long getId() {
            return id;
        }
    }
}
