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
package org.eclipse.persistence.testing.models.jpa.batchfetch;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

import java.io.Serializable;
import java.util.Objects;

/** An entity with an embedded id. */
@Entity
@Table(name = "BATCH_IN_CACHE_PLACE")
public class Place {
    @EmbeddedId
    private PlaceId id;

    public Place() {
    }

    public Place(PlaceId id) {
        this.id = id;
    }

    public PlaceId getId() {
        return id;
    }

    @Embeddable
    public static class PlaceId implements Serializable {
        private static final long serialVersionUID = 1L;

        @Column(name = "COUNTRY")
        private String country;

        @Column(name = "NUM")
        private long number;

        public PlaceId() {
        }

        public PlaceId(String country, long number) {
            this.country = country;
            this.number = number;
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof PlaceId id && Objects.equals(country, id.country) && number == id.number;
        }

        @Override
        public int hashCode() {
            return Objects.hash(country, number);
        }
    }
}
