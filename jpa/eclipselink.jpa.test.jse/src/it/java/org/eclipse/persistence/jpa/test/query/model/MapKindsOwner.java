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
package org.eclipse.persistence.jpa.test.query.model;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Inheritance;
import jakarta.persistence.InheritanceType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.MapKey;
import jakarta.persistence.MapKeyColumn;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.Table;

/** An entity with a map of every kind and with ordered lists. */
@Entity
@Table(name = "MKO_OWNER")
public class MapKindsOwner {

    @Id
    public int id;

    public String note;

    @ManyToMany
    @JoinTable(name = "MKO_BASIC")
    @MapKeyColumn(name = "ITEM_KEY")
    public Map<String, Item> basicToEntity = new HashMap<>();

    @ManyToMany
    @JoinTable(name = "MKO_ENTITY")
    public Map<Place, Item> entityToEntity = new HashMap<>();

    @ManyToMany
    @JoinTable(name = "MKO_EMBEDDABLE")
    public Map<Code, Item> embeddableToEntity = new HashMap<>();

    @ManyToMany
    @JoinTable(name = "MKO_ATTRIBUTE")
    @MapKey(name = "name")
    public Map<String, Item> attributeToEntity = new HashMap<>();

    @OneToMany(mappedBy = "owner")
    @MapKey(name = "name")
    public Map<String, Part> attributeToPart = new HashMap<>();

    @ElementCollection
    @CollectionTable(name = "MKO_BASIC_BASIC")
    @MapKeyColumn(name = "BASIC_KEY")
    public Map<String, String> basicToBasic = new HashMap<>();

    @ElementCollection
    @CollectionTable(name = "MKO_ENTITY_BASIC")
    public Map<Place, String> entityToBasic = new HashMap<>();

    @ElementCollection
    @CollectionTable(name = "MKO_BASIC_EMB")
    @MapKeyColumn(name = "SIZE_KEY")
    public Map<String, Size> basicToEmbeddable = new HashMap<>();

    @ElementCollection
    @CollectionTable(name = "MKO_EMB_BASIC")
    public Map<Code, String> embeddableToBasic = new HashMap<>();

    @ManyToMany
    @JoinTable(name = "MKO_LIST")
    @OrderColumn(name = "POS")
    public List<Item> orderedEntities = new ArrayList<>();

    @ElementCollection
    @CollectionTable(name = "MKO_BASIC_LIST")
    @OrderColumn(name = "POS")
    public List<String> orderedBasics = new ArrayList<>();

    @Entity(name = "MapKindsPlace")
    @Table(name = "MKO_PLACE")
    public static class Place {

        @Id
        public int id;

        public String city;

        @Override
        public String toString() {
            return "Place " + city;
        }
    }

    @Entity(name = "MapKindsItem")
    @Table(name = "MKO_ITEM")
    @Inheritance(strategy = InheritanceType.JOINED)
    public static class Item {

        @Id
        public int id;

        public String name;

        @ManyToOne
        @JoinColumn(name = "PLACE_ID")
        public Place place;
    }

    @Entity(name = "MapKindsSpecialItem")
    @Table(name = "MKO_SPECIAL_ITEM")
    public static class SpecialItem extends Item {

        public String extra;

        @Override
        public String toString() {
            return "Item " + name + " " + extra;
        }
    }

    @Entity(name = "MapKindsPart")
    @Table(name = "MKO_PART")
    public static class Part {

        @Id
        public int id;

        public String name;

        @ManyToOne
        @JoinColumn(name = "OWNER_ID")
        public MapKindsOwner owner;

        @Override
        public String toString() {
            return "Part " + name;
        }
    }

    @Embeddable
    public static class Code {

        @Column(name = "CODE_A")
        public String a;

        @Column(name = "CODE_B")
        public String b;

        public Code() {
        }

        public Code(String a, String b) {
            this.a = a;
            this.b = b;
        }

        @Override
        public boolean equals(Object object) {
            return object instanceof Code other && Objects.equals(a, other.a) && Objects.equals(b, other.b);
        }

        @Override
        public int hashCode() {
            return Objects.hash(a, b);
        }

        @Override
        public String toString() {
            return "Code " + a + b;
        }
    }

    @Embeddable
    public static class Size {

        public int width;

        public int height;

        public Size() {
        }

        public Size(int width, int height) {
            this.width = width;
            this.height = height;
        }

        @Override
        public String toString() {
            return "Size " + width + "x" + height;
        }
    }
}
