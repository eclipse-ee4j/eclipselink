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

package org.eclipse.persistence.jpa.test.weave.model;

import jakarta.persistence.Basic;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;

/**
 * Entity with nested classes which access its private fields directly.
 */
@Entity
public class NestedAccessEntity {

    @Id
    private long id;
    private String name;
    @Basic(fetch = FetchType.LAZY)
    private String note;
    @ManyToOne(fetch = FetchType.LAZY)
    private NestedAccessEntity parent;

    public String getName() {
        return name;
    }

    public Runnable renameLater(String newName) {
        return new Runnable() {
            @Override
            public void run() {
                name = newName;
            }
        };
    }

    public static class Editor {

        private final NestedAccessEntity entity;

        public Editor(NestedAccessEntity entity) {
            this.entity = entity;
        }

        public Editor name(String name) {
            entity.name = name;
            return this;
        }

        public NestedAccessEntity parent() {
            return entity.parent;
        }

        public String note() {
            return entity.note;
        }
    }

    public static class Builder {

        private final NestedAccessEntity entity = new NestedAccessEntity();

        public Builder(long id, String name) {
            entity.id = id;
            entity.name = name;
            entity.note = "note of " + name;
        }

        public Builder parent(NestedAccessEntity parent) {
            entity.parent = parent;
            return this;
        }

        public NestedAccessEntity build() {
            return entity;
        }
    }

    public record Rename(NestedAccessEntity entity, String name) {

        public void apply() {
            entity.name = name;
        }
    }
}
