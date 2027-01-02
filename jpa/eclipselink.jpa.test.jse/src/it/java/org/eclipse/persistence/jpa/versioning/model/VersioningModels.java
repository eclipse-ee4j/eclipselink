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
package org.eclipse.persistence.jpa.versioning.model;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import jakarta.persistence.AttributeOverride;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.ExcludedFromVersioning;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OneToOne;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

/** The entities of the exclude-from-versioning tests, mapped with annotations. */
public final class VersioningModels {

    private VersioningModels() {
    }

    @Entity(name = "AnnotatedRecord")
    @Table(name = "EV_RECORD")
    public static class Record {
        @Id
        public long id;
        @Version
        public int version;
        public String name;
        @ExcludedFromVersioning
        public String note;
        @Embedded
        public Place place;
        @ExcludedFromVersioning
        @Embedded
        @AttributeOverride(name = "city", column = @Column(name = "HIDDEN_CITY"))
        @AttributeOverride(name = "hint", column = @Column(name = "HIDDEN_HINT"))
        public Place hiddenPlace;
        @ExcludedFromVersioning
        @ManyToOne
        public Item manyToOne;
        @ExcludedFromVersioning
        @OneToOne
        public Item oneToOne;
        @ExcludedFromVersioning
        @OneToOne
        @JoinTable(name = "EV_ONE_TABLE")
        public Item oneToOneTable;
        @ExcludedFromVersioning
        @OneToMany
        @JoinTable(name = "EV_MANY_TABLE")
        public List<Item> oneToManyTable = new ArrayList<>();
        @ExcludedFromVersioning
        @OneToMany
        @JoinColumn(name = "RECORD_ID")
        public List<Item> oneToManyColumn = new ArrayList<>();
        @ExcludedFromVersioning
        @ManyToMany
        @JoinTable(name = "EV_MANY_MANY")
        @OrderColumn(name = "POS")
        public List<Item> manyToMany = new ArrayList<>();
        @ExcludedFromVersioning
        @ElementCollection
        @CollectionTable(name = "EV_NICK")
        public Set<String> nicknames = new HashSet<>();
        @ExcludedFromVersioning
        @ElementCollection
        @CollectionTable(name = "EV_VISIT")
        public List<Place> visits = new ArrayList<>();
        @ExcludedFromVersioning
        @ElementCollection
        @CollectionTable(name = "EV_SETTING")
        public Map<String, String> settings = new HashMap<>();
        @ElementCollection
        @CollectionTable(name = "EV_TAG")
        public Set<String> tags = new HashSet<>();
        @ManyToMany
        @JoinTable(name = "EV_LINK")
        public List<Item> links = new ArrayList<>();
    }

    @Entity(name = "AnnotatedItem")
    @Table(name = "EV_ITEM")
    public static class Item {
        @Id
        public long id;
        @Version
        public int version;
    }

    @Embeddable
    public static class Place {
        public String city;
        @ExcludedFromVersioning
        public String hint;

        public Place() {
        }

        public Place(String city, String hint) {
            this.city = city;
            this.hint = hint;
        }
    }
}
