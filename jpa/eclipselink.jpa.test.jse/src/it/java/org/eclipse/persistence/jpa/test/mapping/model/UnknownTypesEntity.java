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
package org.eclipse.persistence.jpa.test.mapping.model;

import java.io.Serializable;
import java.util.List;
import java.util.Map;

import jakarta.persistence.Access;
import jakarta.persistence.AccessType;
import jakarta.persistence.CascadeType;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.JoinTable;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Transient;

/** Attributes with wildcards or a recursive type: basic attributes, relationships and an element collection. */
@Entity
@Access(AccessType.FIELD)
public class UnknownTypesEntity extends UnknownTypesBase {

    @Id
    public int id;

    // No annotation, these are no relationships.
    public List<?> anyList;

    public Map<String, ?> anyValues;

    public RecursiveCode code;

    // These are relationships, only the type argument of the entity is unknown.
    public Map<String, Part<?>> parts;

    @OneToMany(cascade = CascadeType.PERSIST)
    @JoinTable(name = "ANNOTATED_PARTS")
    public Map<String, Part<?>> annotatedParts;

    @ElementCollection
    public Map<String, Size<?>> sizes;

    @Transient
    private Map<Integer, Part<?>> propertyParts;

    @Access(AccessType.PROPERTY)
    @JoinTable(name = "PROPERTY_PARTS")
    public Map<Integer, Part<?>> getPropertyParts() {
        return propertyParts;
    }

    public void setPropertyParts(Map<Integer, Part<?>> propertyParts) {
        this.propertyParts = propertyParts;
    }

    /** An entity with a type parameter. */
    @Entity(name = "UnknownTypesPart")
    public static class Part<T> {

        @Id
        public int id;

        public Part() {
        }

        public Part(int id) {
            this.id = id;
        }
    }

    /** An embeddable with a type parameter. */
    @Embeddable
    public static class Size<T> {

        public int width;

        public Size() {
        }

        public Size(int width) {
            this.width = width;
        }
    }

    /** It never ends to check if this is comparable to itself. */
    public static class RecursiveCode implements Comparable<Comparable<? super RecursiveCode>>, Serializable {

        private static final long serialVersionUID = 1L;

        public String code;

        public RecursiveCode() {
        }

        public RecursiveCode(String code) {
            this.code = code;
        }

        @Override
        public int compareTo(Comparable<? super RecursiveCode> other) {
            return 0;
        }
    }
}
