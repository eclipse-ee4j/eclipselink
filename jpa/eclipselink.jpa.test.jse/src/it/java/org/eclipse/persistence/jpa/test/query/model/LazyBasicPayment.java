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

import jakarta.persistence.Basic;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.Inheritance;
import jakarta.persistence.InheritanceType;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.MapKeyColumn;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.Table;

import org.eclipse.persistence.annotations.JoinFetch;
import org.eclipse.persistence.annotations.JoinFetchType;

/** An entity whose relationships lead to entities with a lazy basic attribute. */
@Entity
@Table(name = "JFLB_PAYMENT")
public class LazyBasicPayment {

    @Id
    private int id;

    private String note;

    private int amount;

    @ManyToOne(fetch = FetchType.LAZY)
    private Owner owner;

    @ManyToOne(fetch = FetchType.LAZY)
    private Method method;

    @ManyToMany
    @OrderColumn(name = "POSITION_NR")
    @JoinTable(name = "JFLB_PAYMENT_LABEL")
    private List<Label> labels = new ArrayList<>();

    @ManyToMany
    @MapKeyColumn(name = "LABEL_KEY")
    @JoinTable(name = "JFLB_PAYMENT_KEYED")
    private Map<String, Label> keyedLabels = new HashMap<>();

    public LazyBasicPayment() {
    }

    public LazyBasicPayment(int id, String note, int amount, Owner owner, Method method) {
        this.id = id;
        this.note = note;
        this.amount = amount;
        this.owner = owner;
        this.method = method;
    }

    public Owner getOwner() {
        return owner;
    }

    public Method getMethod() {
        return method;
    }

    public List<Label> getLabels() {
        return labels;
    }

    public Map<String, Label> getKeyedLabels() {
        return keyedLabels;
    }

    @Entity(name = "LazyBasicOwner")
    @Table(name = "JFLB_OWNER")
    public static class Owner {

        @Id
        private int id;

        private String name;

        @Basic(fetch = FetchType.LAZY)
        private String memo;

        @ManyToOne(fetch = FetchType.LAZY)
        private Label label;

        public Owner() {
        }

        public Owner(int id, String name, String memo, Label label) {
            this.id = id;
            this.name = name;
            this.memo = memo;
            this.label = label;
        }

        public String getName() {
            return name;
        }

        public String getMemo() {
            return memo;
        }

        public Label getLabel() {
            return label;
        }
    }

    @Entity(name = "LazyBasicLabel")
    @Table(name = "JFLB_LABEL")
    public static class Label {

        @Id
        private int id;

        private String name;

        @Basic(fetch = FetchType.LAZY)
        private String memo;

        public Label() {
        }

        public Label(int id, String name) {
            this.id = id;
            this.name = name;
            this.memo = name + " memo";
        }

        public String getName() {
            return name;
        }
    }

    @Entity(name = "LazyBasicMethod")
    @Table(name = "JFLB_METHOD")
    @Inheritance(strategy = InheritanceType.JOINED)
    public static class Method {

        @Id
        private int id;

        @Basic(fetch = FetchType.LAZY)
        private String memo;

        public Method() {
        }

        public Method(int id, String memo) {
            this.id = id;
            this.memo = memo;
        }
    }

    @Entity(name = "LazyBasicCard")
    @Table(name = "JFLB_CARD")
    public static class Card extends Method {

        private String brand;

        public Card() {
        }

        public Card(int id, String memo, String brand) {
            super(id, memo);
            this.brand = brand;
        }

        public String getBrand() {
            return brand;
        }
    }

    /** Has a lazy basic attribute itself, a relationship which is always joined, and maps whose key is an object. */
    @Entity(name = "LazyBasicStore")
    @Table(name = "JFLB_STORE")
    public static class Store {

        @Id
        private int id;

        private String note;

        private int amount;

        @Basic(fetch = FetchType.LAZY)
        private String memo;

        @ManyToOne
        @JoinFetch(JoinFetchType.OUTER)
        private Owner keeper;

        @ManyToOne(fetch = FetchType.LAZY)
        private Owner owner;

        @ManyToMany
        @JoinTable(name = "JFLB_STORE_SLOT")
        private Map<Slot, Label> labelsBySlot = new HashMap<>();

        @ManyToMany
        @JoinTable(name = "JFLB_STORE_OWNER")
        private Map<Owner, Label> labelsByOwner = new HashMap<>();

        public Store() {
        }

        public Store(int id, String note, int amount, Owner keeper, Owner owner) {
            this.id = id;
            this.note = note;
            this.amount = amount;
            this.memo = note + " memo";
            this.keeper = keeper;
            this.owner = owner;
        }

        public Owner getKeeper() {
            return keeper;
        }

        public Owner getOwner() {
            return owner;
        }

        public Map<Slot, Label> getLabelsBySlot() {
            return labelsBySlot;
        }

        public Map<Owner, Label> getLabelsByOwner() {
            return labelsByOwner;
        }
    }

    @Embeddable
    public static class Slot {

        private String shelf;

        private int place;

        public Slot() {
        }

        public Slot(String shelf, int place) {
            this.shelf = shelf;
            this.place = place;
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Slot slot && slot.place == place && Objects.equals(slot.shelf, shelf);
        }

        @Override
        public int hashCode() {
            return Objects.hash(shelf, place);
        }

        @Override
        public String toString() {
            return shelf + place;
        }
    }
}
