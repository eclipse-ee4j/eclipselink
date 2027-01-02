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
package org.eclipse.persistence.jpa.test.mapping.model;

import java.util.HashMap;
import java.util.Map;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.MapKeyColumn;
import jakarta.persistence.MapKeyJoinColumn;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;

/**
 * Entities with maps whose key column has the same name as a column of another table.
 */
public final class SameMapKeyColumn {

    private SameMapKeyColumn() {
    }

    @Entity(name = "SmkTarget")
    @Table(name = "SMK_TARGET")
    public static class Target {

        @Id
        public int id;

        public Target() {
        }

        public Target(int id) {
            this.id = id;
        }

        @Override
        public String toString() {
            return "target" + id;
        }
    }

    @Entity(name = "SmkDay")
    @Table(name = "SMK_DAY")
    public static class Day {

        @Id
        public int id;

        public Day() {
        }

        public Day(int id) {
            this.id = id;
        }

        @Override
        public String toString() {
            return "day" + id;
        }
    }

    @Embeddable
    public static class Amount {

        @Column(name = "AMOUNT_VALUE")
        public int amount;

        public Amount() {
        }

        public Amount(int amount) {
            this.amount = amount;
        }

        @Override
        public String toString() {
            return "amount" + amount;
        }
    }

    @Entity(name = "SmkTwoJoinTables")
    @Table(name = "SMK_TWO_JOIN_TABLES")
    public static class TwoJoinTables {

        @Id
        public int id;

        @ManyToMany
        @JoinTable(name = "SMK_FIRST")
        @MapKeyColumn(name = "WEEKDAY")
        public Map<String, Target> first = new HashMap<>();

        @ManyToMany
        @JoinTable(name = "SMK_SECOND")
        @MapKeyColumn(name = "WEEKDAY")
        public Map<String, Target> second = new HashMap<>();
    }

    @Entity(name = "SmkJoinAndCollectionTable")
    @Table(name = "SMK_JOIN_AND_COLLECTION")
    public static class JoinAndCollectionTable {

        @Id
        public int id;

        @ManyToMany
        @JoinTable(name = "SMK_JOINED")
        @MapKeyColumn(name = "WEEKDAY")
        public Map<String, Target> first = new HashMap<>();

        @ElementCollection
        @CollectionTable(name = "SMK_AMOUNTS")
        @MapKeyColumn(name = "WEEKDAY")
        public Map<String, Amount> second = new HashMap<>();
    }

    @Entity(name = "SmkOwnColumn")
    @Table(name = "SMK_OWN_COLUMN")
    public static class OwnColumn {

        @Id
        public int id;

        @Column(name = "WEEKDAY")
        public String weekday;

        @ManyToMany
        @JoinTable(name = "SMK_OWN_COLUMN_MAP")
        @MapKeyColumn(name = "WEEKDAY")
        public Map<String, Target> first = new HashMap<>();
    }

    @Entity(name = "SmkEntityKeys")
    @Table(name = "SMK_ENTITY_KEYS")
    public static class EntityKeys {

        @Id
        public int id;

        @ManyToOne
        @JoinColumn(name = "KEY_ID")
        public Day day;

        @ManyToMany
        @JoinTable(name = "SMK_ENTITY_FIRST")
        @MapKeyJoinColumn(name = "KEY_ID")
        public Map<Day, Target> first = new HashMap<>();

        @ManyToMany
        @JoinTable(name = "SMK_ENTITY_SECOND")
        @MapKeyJoinColumn(name = "KEY_ID")
        public Map<Day, Target> second = new HashMap<>();
    }

    @Entity(name = "SmkForeignKey")
    @Table(name = "SMK_FOREIGN_KEY")
    public static class ForeignKey {

        @Id
        public int id;

        @Column(name = "WEEKDAY")
        public String weekday;

        @OneToMany(mappedBy = "owner")
        @MapKeyColumn(name = "WEEKDAY")
        public Map<String, Child> first = new HashMap<>();
    }

    @Entity(name = "SmkChild")
    @Table(name = "SMK_CHILD")
    public static class Child {

        @Id
        public int id;

        @ManyToOne
        public ForeignKey owner;

        @Override
        public String toString() {
            return "child" + id;
        }
    }
}
