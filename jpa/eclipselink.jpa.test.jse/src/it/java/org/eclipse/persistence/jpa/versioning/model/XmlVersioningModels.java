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

/** The entities of the exclude-from-versioning tests, mapped with exclude-from-versioning.xml. */
public final class XmlVersioningModels {

    private XmlVersioningModels() {
    }

    public static class Record {
        public long id;
        public int version;
        public String name;
        public String note;
        public Place place;
        public Place hiddenPlace;
        public Item manyToOne;
        public Item oneToOne;
        public Item oneToOneTable;
        public List<Item> oneToManyTable = new ArrayList<>();
        public List<Item> oneToManyColumn = new ArrayList<>();
        public List<Item> manyToMany = new ArrayList<>();
        public Set<String> nicknames = new HashSet<>();
        public List<Place> visits = new ArrayList<>();
        public Map<String, String> settings = new HashMap<>();
        public Set<String> tags = new HashSet<>();
        public List<Item> links = new ArrayList<>();
    }

    public static class Item {
        public long id;
        public int version;
    }

    public static class Place {
        public String city;
        public String hint;

        public Place() {
        }

        public Place(String city, String hint) {
            this.city = city;
            this.hint = hint;
        }
    }
}
