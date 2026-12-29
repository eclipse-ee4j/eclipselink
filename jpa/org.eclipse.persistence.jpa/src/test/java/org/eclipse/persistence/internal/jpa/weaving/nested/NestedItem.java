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

package org.eclipse.persistence.internal.jpa.weaving.nested;

import java.io.Serializable;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.util.function.Consumer;
import java.util.function.Function;

import jakarta.persistence.Basic;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Transient;

/**
 * Entity with all kinds of nested classes which access its private fields.
 */
@Entity
public class NestedItem extends NestedBase {

    @Id
    private long id;
    private String name;
    private long price;
    private double rate;
    private boolean active;
    private byte[] data;
    @Transient
    private String remark;
    @ManyToOne(fetch = FetchType.LAZY)
    private NestedOwner owner;
    @Basic(fetch = FetchType.LAZY)
    private String note;
    @Embedded
    private Address address = new Address();

    public void setAddress(Address address) {
        this.address = address;
    }

    public Address getAddress() {
        return address;
    }

    public String getRemark() {
        return remark;
    }

    Consumer<String> anonymousClass() {
        return new Consumer<>() {
            @Override
            public void accept(String value) {
                name = value;
            }
        };
    }

    Consumer<String> localClass() {
        class Local implements Consumer<String> {
            @Override
            public void accept(String value) {
                name = value;
            }
        }
        return new Local();
    }

    /** The entity accesses the embeddable which is nested in it. */
    void street(String value) {
        address.street = value;
    }

    class Inner {
        void name(String value) {
            name = value;
        }
    }

    static class Editor implements Serializable {

        private final transient NestedItem item;

        Editor(NestedItem item) {
            this.item = item;
        }

        /** Writes in a constructor. */
        Editor(NestedItem item, String name) {
            this(item);
            item.name = name;
        }

        void all(String value) {
            item.name = value;
            item.price += 5;
            item.rate = item.price > 0 ? 1.5d : 2.5d;
            item.active = !item.active;
            item.data = new byte[] {1};
            item.remark = value;
        }

        void inherited(String value) {
            item.code = value;
        }

        Runnable lambda(String value) {
            return () -> item.name = value;
        }

        class Deeper {
            void name(String value) {
                item.name = value;
            }
        }
    }

    static class Builder {

        private final NestedItem item = new NestedItem();

        Builder name(String value) {
            item.name = value;
            return this;
        }

        Builder owner(NestedOwner value) {
            item.owner = value;
            return this;
        }

        NestedItem build() {
            return item;
        }
    }

    @Retention(RetentionPolicy.RUNTIME)
    public @interface Marked {
    }

    record View(NestedItem item, @Marked String text) implements Function<NestedItem, Object> {

        void write() {
            item.name = text;
        }

        @Override
        public Object apply(NestedItem other) {
            return other.owner;
        }
    }

    interface Renamer {

        static void rename(NestedItem item, String value) {
            item.name = value;
        }

        default void renameDefault(NestedItem item, String value) {
            item.name = value;
        }
    }

    enum Mode {
        UPPER {
            @Override
            void write(NestedItem item, String value) {
                item.name = value;
            }
        };

        abstract void write(NestedItem item, String value);
    }

    static final class Reader {

        static Object owner(NestedItem item) {
            return item.owner;
        }

        static Object note(NestedItem item) {
            return item.note;
        }
    }

    @Embeddable
    public static class Address {

        private String street;

        public String getStreet() {
            return street;
        }

        static final class AddressEditor {
            static void street(Address address, String value) {
                address.street = value;
            }
        }
    }

    /** Another managed class in the same nest. */
    @Entity
    public static class Part {

        @Id
        private long id;
        private String name;

        static void item(NestedItem item, String value) {
            item.name = value;
        }
    }
}
