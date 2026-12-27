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
package org.eclipse.persistence.jpa.test.query.model;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Convert;
import jakarta.persistence.Converter;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Inheritance;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.NamedNativeQuery;
import jakarta.persistence.NamedQuery;
import jakarta.persistence.OneToMany;
import jakarta.persistence.QueryHint;
import jakarta.persistence.Table;
import jakarta.persistence.Tuple;

import java.util.ArrayList;
import java.util.List;

@Entity
@Inheritance
@Table(name = "TUPLE_ITEM")
@NamedQuery(name = "TupleItem.undeclared", query = "select i.id as itemId, i.name as name from TupleItem i order by i.id")
@NamedQuery(name = "TupleItem.declared", query = "select i.id as itemId, i.name as name from TupleItem i order by i.id",
        resultClass = Tuple.class)
@NamedQuery(name = "TupleItem.cached", query = "select i.id as itemId, i.name as name from TupleItem i order by i.id",
        hints = @QueryHint(name = "eclipselink.query-results-cache", value = "true"))
@NamedNativeQuery(name = "TupleItem.nativeUndeclared", query = "SELECT ID AS ITEMID, NAME FROM TUPLE_ITEM ORDER BY ID")
@NamedNativeQuery(name = "TupleItem.nativeDeclared", query = "SELECT ID AS ITEMID, NAME FROM TUPLE_ITEM ORDER BY ID",
        resultClass = Tuple.class)
@NamedNativeQuery(name = "TupleItem.nativeEntity", query = "SELECT ID, NAME, DTYPE FROM TUPLE_ITEM ORDER BY ID",
        resultClass = TupleItem.class)
public class TupleItem {

    @Id
    private int id;

    private String name;

    @OneToMany(mappedBy = "item")
    private List<Note> notes = new ArrayList<>();

    protected TupleItem() {
    }

    public TupleItem(int id, String name) {
        this.id = id;
        this.name = name;
    }

    public int getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public List<Note> getNotes() {
        return notes;
    }

    public void setName(String name) {
        this.name = name;
    }

    @Entity
    public static class Special extends TupleItem {

        protected Special() {
        }

        public Special(int id, String name) {
            super(id, name);
        }
    }

    public record Row(Integer id, String name) {
    }

    /** An entity with an id class, its attributes are not in the order of the key. */
    @Entity
    @IdClass(Part.Key.class)
    @Table(name = "TUPLE_PART")
    public static class Part {

        @Id
        private int position;

        @Id
        private String code;

        private String name;

        @Embedded
        private Size size = new Size(2, 3);

        @Convert(converter = PriceConverter.class)
        private Price price = new Price(10);

        protected Part() {
        }

        public Part(String code, int position, String name) {
            this.code = code;
            this.position = position;
            this.name = name;
        }

        public record Key(String code, int position) {
        }

        @Embeddable
        public record Size(int width, int height) {
        }

        public record Price(int amount) {
        }

        @Converter
        public static class PriceConverter implements AttributeConverter<Price, String> {

            @Override
            public String convertToDatabaseColumn(Price price) {
                return price == null ? null : "EUR " + price.amount();
            }

            @Override
            public Price convertToEntityAttribute(String column) {
                return column == null ? null : new Price(Integer.parseInt(column.substring(4)));
            }
        }
    }

    /** An entity whose id class contains the id of another entity. */
    @Entity
    @IdClass(Note.Key.class)
    @Table(name = "TUPLE_NOTE")
    public static class Note {

        @Id
        @ManyToOne
        private TupleItem item;

        @Id
        private int line;

        protected Note() {
        }

        public Note(TupleItem item, int line) {
            this.item = item;
            this.line = line;
        }

        public static class Key {

            private int item;

            private int line;

            public Key() {
            }

            public Key(int item, int line) {
                this.item = item;
                this.line = line;
            }

            @Override
            public boolean equals(Object other) {
                return other instanceof Key key && key.item == item && key.line == line;
            }

            @Override
            public int hashCode() {
                return 31 * item + line;
            }
        }
    }

    @Entity
    @Table(name = "TUPLE_PLACE")
    public static class Place {

        @EmbeddedId
        private Key key;

        protected Place() {
        }

        public Place(Key key) {
            this.key = key;
        }

        @Embeddable
        public record Key(int shelf, int box) {
        }
    }
}
