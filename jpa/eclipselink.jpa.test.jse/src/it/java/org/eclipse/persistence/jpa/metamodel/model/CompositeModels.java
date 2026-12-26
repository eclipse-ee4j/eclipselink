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
package org.eclipse.persistence.jpa.metamodel.model;

import java.util.List;

import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.MappedSuperclass;
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;

/** The classes of two members of a composite persistence unit. {@link Named} belongs to both. */
public class CompositeModels {

    @MappedSuperclass
    public abstract static class Named {
        @Id
        public int id;
        public String name;
    }

    /** First member. */
    @Entity(name = "CompositeCountry")
    @Table(name = "CM_COUNTRY")
    public static class Country extends Named {
        @Embedded
        public Area area;
        @ElementCollection
        public List<String> languages;
        /** In the second member. */
        @OneToOne
        public City capital;
    }

    /** First member. */
    @Embeddable
    public static class Area {
        public int land;
        public int water;
    }

    /** Second member. */
    @Entity(name = "CompositeCity")
    @Table(name = "CM_CITY")
    public static class City extends Named {
        public int inhabitants;
    }
}
