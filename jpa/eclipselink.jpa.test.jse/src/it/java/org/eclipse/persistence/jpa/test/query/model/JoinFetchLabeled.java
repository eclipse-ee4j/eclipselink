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
import java.util.List;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.Table;

import org.eclipse.persistence.annotations.JoinFetch;
import org.eclipse.persistence.annotations.JoinFetchType;

/** Declares a fetch join of each kind of collection which has an order. */
@Entity
@Table(name = "JOIN_FETCH_LABELED")
public class JoinFetchLabeled {

    @Id
    private long id;

    @ElementCollection
    @CollectionTable(name = "JOIN_FETCH_LABEL", joinColumns = @JoinColumn(name = "LABELED_ID"))
    @Column(name = "LABEL")
    @OrderBy("DESC")
    @JoinFetch(JoinFetchType.OUTER)
    private List<String> labels = new ArrayList<>();

    @ElementCollection
    @CollectionTable(name = "JOIN_FETCH_RANKED", joinColumns = @JoinColumn(name = "LABELED_ID"))
    @Column(name = "RANKED")
    @OrderColumn(name = "POSITION_INDEX")
    @JoinFetch(JoinFetchType.OUTER)
    private List<String> ranked = new ArrayList<>();

    @ElementCollection
    @CollectionTable(name = "JOIN_FETCH_REMARK", joinColumns = @JoinColumn(name = "LABELED_ID"))
    @OrderBy("text DESC")
    @JoinFetch(JoinFetchType.OUTER)
    private List<Remark> remarks = new ArrayList<>();

    @ManyToMany
    @JoinTable(name = "JOIN_FETCH_LABELED_TARGET", joinColumns = @JoinColumn(name = "LABELED_ID"),
            inverseJoinColumns = @JoinColumn(name = "TARGET_ID"))
    @OrderBy("name DESC")
    @JoinFetch(JoinFetchType.OUTER)
    private List<Target> targets = new ArrayList<>();

    public JoinFetchLabeled() {
    }

    public JoinFetchLabeled(long id) {
        this.id = id;
    }

    public long getId() {
        return id;
    }

    public List<String> getLabels() {
        return labels;
    }

    public List<String> getRanked() {
        return ranked;
    }

    public List<Remark> getRemarks() {
        return remarks;
    }

    public List<Target> getTargets() {
        return targets;
    }

    @Embeddable
    public static class Remark {

        @Column(name = "REMARK_TEXT")
        private String text;

        public Remark() {
        }

        public Remark(String text) {
            this.text = text;
        }

        public String getText() {
            return text;
        }
    }

    @Entity(name = "JoinFetchTarget")
    @Table(name = "JOIN_FETCH_TARGET")
    public static class Target {

        @Id
        private long id;

        private String name;

        public Target() {
        }

        public Target(long id, String name) {
            this.id = id;
            this.name = name;
        }

        public String getName() {
            return name;
        }
    }
}
