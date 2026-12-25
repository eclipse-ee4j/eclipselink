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

// Contributors:
//     12/14/2026: Doug Clarke
//       - #3162, #3147: Read a to-many fetch join apart from a hierarchical or paginated query (developed with AI assistance)
package org.eclipse.persistence.jpa.test.query.model;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Table;

import org.eclipse.persistence.annotations.JoinFetch;
import org.eclipse.persistence.annotations.JoinFetchType;

/** Declares a fetch join of a collection whose foreign key has two columns. */
@Entity
@IdClass(JoinFetchKeyParent.Key.class)
@Table(name = "JOIN_FETCH_KEY_PARENT")
public class JoinFetchKeyParent {

    @Id
    @Column(name = "ID_A")
    private long a;

    @Id
    @Column(name = "ID_B")
    private long b;

    @ElementCollection
    @CollectionTable(name = "JOIN_FETCH_KEY_TAG", joinColumns = {
            @JoinColumn(name = "PARENT_A", referencedColumnName = "ID_A"),
            @JoinColumn(name = "PARENT_B", referencedColumnName = "ID_B") })
    @Column(name = "TAG")
    @JoinFetch(JoinFetchType.INNER)
    private Set<String> tags = new HashSet<>();

    @ElementCollection
    @CollectionTable(name = "JOIN_FETCH_KEY_NOTE", joinColumns = {
            @JoinColumn(name = "PARENT_A", referencedColumnName = "ID_A"),
            @JoinColumn(name = "PARENT_B", referencedColumnName = "ID_B") })
    @JoinFetch(JoinFetchType.INNER)
    private List<Note> notes = new ArrayList<>();

    public JoinFetchKeyParent() {
    }

    public JoinFetchKeyParent(long a, long b) {
        this.a = a;
        this.b = b;
    }

    public long getB() {
        return b;
    }

    public Set<String> getTags() {
        return tags;
    }

    public List<Note> getNotes() {
        return notes;
    }

    @Embeddable
    public static class Note {

        @Column(name = "NOTE_TEXT")
        private String text;

        public Note() {
        }

        public Note(String text) {
            this.text = text;
        }

        public String getText() {
            return text;
        }
    }

    public static class Key {

        public long a;

        public long b;

        @Override
        public boolean equals(Object other) {
            return other instanceof Key key && key.a == a && key.b == b;
        }

        @Override
        public int hashCode() {
            return Objects.hash(a, b);
        }
    }
}
