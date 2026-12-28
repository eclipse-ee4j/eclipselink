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
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Converter;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Inheritance;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.MapKey;
import jakarta.persistence.NamedNativeQuery;
import jakarta.persistence.NamedQuery;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OneToOne;
import jakarta.persistence.QueryHint;
import jakarta.persistence.Table;
import jakarta.persistence.Tuple;
import jakarta.persistence.Version;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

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
@NamedNativeQuery(name = "TupleItem.nativeLabels", query = "SELECT ID, NAME, DTYPE, 'x' AS EXTRA, 'y' AS \"a.key\""
        + " FROM TUPLE_ITEM ORDER BY ID", resultClass = TupleItem.class)
@NamedNativeQuery(name = "TupleItem.nativeNames", query = "SELECT A.ID, A.NAME, B.NAME FROM TUPLE_ITEM A, TUPLE_ITEM B"
        + " WHERE A.ID = 1 AND B.ID = 2", resultClass = TupleItem.class)
@NamedNativeQuery(name = "TupleItem.nativeEntity", query = "SELECT ID, NAME, DTYPE FROM TUPLE_ITEM ORDER BY ID",
        resultClass = TupleItem.class)
public class TupleItem {

    @Id
    private int id;

    private String name;

    @OneToMany(mappedBy = "item")
    private List<Note> notes = new ArrayList<>();

    @OneToMany(mappedBy = "item")
    @MapKey(name = "line")
    private Map<Integer, Note> notesByLine = new HashMap<>();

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

    public record Names(Integer id, String name, String other) {
    }

    /** An entity whose id class has a single attribute. */
    @Entity
    @IdClass(Single.Key.class)
    @Table(name = "TUPLE_SINGLE")
    @NamedNativeQuery(name = "Single.native", query = "SELECT CODE, DAY1 FROM TUPLE_SINGLE", resultClass = Single.class)
    public static class Single {

        @Id
        private int code;

        @Column(name = "DAY1")
        private LocalDate day = LocalDate.of(2026, 12, 28);

        protected Single() {
        }

        public Single(int code) {
            this.code = code;
        }

        public record Key(int code) {
        }
    }

    /** An entity whose id is another entity, the id class is the one of that entity. */
    @Entity
    @IdClass(Single.Key.class)
    @Table(name = "TUPLE_DEPENDENT")
    public static class Dependent {

        @Id
        @OneToOne
        private Single single;

        protected Dependent() {
        }

        public Dependent(Single single) {
            this.single = single;
        }
    }

    /** An entity whose id is another entity with a composite key. */
    @Entity
    @IdClass(Part.Key.class)
    @Table(name = "TUPLE_PART_DETAIL")
    public static class PartDetail {

        @Id
        @OneToOne
        private Part part;

        protected PartDetail() {
        }

        public PartDetail(Part part) {
            this.part = part;
        }
    }

    /** An entity whose relationship writes the columns of its id. */
    @Entity
    @IdClass(Part.Key.class)
    @Table(name = "TUPLE_PART_LABEL")
    public static class PartLabel {

        @Id
        @Column(name = "PART_CODE", insertable = false, updatable = false)
        private String code;

        @Id
        @Column(name = "PART_POSITION", insertable = false, updatable = false)
        private int position;

        @OneToOne
        @JoinColumn(name = "PART_CODE", referencedColumnName = "CODE")
        @JoinColumn(name = "PART_POSITION", referencedColumnName = "POSITION")
        private Part part;

        protected PartLabel() {
        }

        public PartLabel(String code, int position, Part part) {
            this.code = code;
            this.position = position;
            this.part = part;
        }
    }

    /** An entity whose id is another entity with a simple id. */
    @Entity
    @Table(name = "TUPLE_DETAIL")
    public static class Detail {

        @Id
        @OneToOne
        private TupleItem item;

        protected Detail() {
        }

        public Detail(TupleItem item) {
            this.item = item;
        }
    }

    /** An entity with an embedded id which has a single attribute. */
    @Entity
    @Table(name = "TUPLE_EMBEDDED")
    public static class Embedded1 {

        @EmbeddedId
        private Key id;

        protected Embedded1() {
        }

        public Embedded1(int code) {
            this.id = new Key(code);
        }

        /** A class, because an entity agent copies an embeddable, but not a record. */
        @Embeddable
        public static class Key {

            private int code;

            protected Key() {
            }

            public Key(int code) {
                this.code = code;
            }

            @Override
            public boolean equals(Object other) {
                return other instanceof Key key && key.code == code;
            }

            @Override
            public int hashCode() {
                return code;
            }
        }
    }

    /** An entity whose id are two other entities, the first one has a composite key. */
    @Entity
    @IdClass(Pair.Key.class)
    @Table(name = "TUPLE_PAIR")
    public static class Pair {

        @Id
        @ManyToOne
        private Part part;

        @Id
        @ManyToOne
        private TupleItem item;

        protected Pair() {
        }

        public Pair(Part part, TupleItem item) {
            this.part = part;
            this.item = item;
        }

        public record Key(Part.Key part, int item) {
        }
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

        @Version
        private int version;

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

        public void setName(String name) {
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

        /** Its column is selected before the ones of the key. */
        private String area;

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

    /** An entity whose id is another entity with an embedded id. */
    @Entity
    @IdClass(Place.Key.class)
    @Table(name = "TUPLE_PLACE_DETAIL")
    public static class PlaceDetail {

        @Id
        @OneToOne
        private Place place;

        protected PlaceDetail() {
        }

        public PlaceDetail(Place place) {
            this.place = place;
        }
    }
}
