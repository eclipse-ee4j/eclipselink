/*
 * Copyright (c) 2026 Oracle and/or its affiliates. All rights reserved.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License v. 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0,
 * or the Eclipse Distribution License v. 1.0 which is available at
 * http://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: EPL-2.0 OR BSD-3-Clause
 */

package org.eclipse.persistence.jpa.test.lifecycle.dec4;

import java.util.ArrayList;
import java.util.List;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.PostUpdate;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import jakarta.persistence.Version;

@Entity
@Table(name = "CB_UPDATE_NODE")
public class UpdateCallbackNode {
    @Id
    private int id;

    @Version
    int version;

    private String label;

    @ManyToMany
    @JoinTable(name = "CB_UPDATE_EDGE", joinColumns = @JoinColumn(name = "SOURCE_ID"),
            inverseJoinColumns = @JoinColumn(name = "TARGET_ID"))
    private List<UpdateCallbackNode> targets = new ArrayList<>();

    @ManyToMany(mappedBy = "targets")
    private List<UpdateCallbackNode> sources = new ArrayList<>();

    @ManyToMany
    @JoinTable(name = "CB_UPDATE_EMBED_EDGE", joinColumns = @JoinColumn(name = "SOURCE_ID"),
            inverseJoinColumns = @JoinColumn(name = "TARGET_ID"))
    private List<UpdateCallbackNode> embeddedTargets = new ArrayList<>();

    @Embedded
    private Details details = new Details();

    @ElementCollection
    @CollectionTable(name = "CB_UPDATE_TAG", joinColumns = @JoinColumn(name = "NODE_ID"))
    @Column(name = "TAG_VALUE")
    private List<String> tags = new ArrayList<>();

    @Transient
    final List<String> callbacks = new ArrayList<>();

    public UpdateCallbackNode() {
    }

    UpdateCallbackNode(int id) {
        this.id = id;
    }

    void addTarget(UpdateCallbackNode target) {
        targets.add(target);
    }

    void addSource(UpdateCallbackNode source) {
        sources.add(source);
    }

    Details details() {
        return details;
    }

    void setLabel(String value) {
        label = value;
    }

    void addTag(String tag) {
        tags.add(tag);
    }

    @PreUpdate
    void preUpdate() {
        callbacks.add("pre");
    }

    @PostUpdate
    void postUpdate() {
        callbacks.add("post");
    }

    @Embeddable
    public static class Details {
        @Column(name = "DETAIL_VALUE")
        private String value = "initial";

        @ManyToMany(mappedBy = "embeddedTargets")
        private List<UpdateCallbackNode> sources = new ArrayList<>();

        void addSource(UpdateCallbackNode source) {
            sources.add(source);
        }

        void setValue(String value) {
            this.value = value;
        }
    }
}
