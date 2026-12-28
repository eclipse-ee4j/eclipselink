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
package org.eclipse.persistence.jpa.tenant.model;

import java.util.ArrayList;
import java.util.List;

import jakarta.persistence.Basic;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;

import org.eclipse.persistence.annotations.Multitenant;
import org.eclipse.persistence.annotations.MultitenantType;

@Entity
@Multitenant(MultitenantType.TABLE_PER_TENANT)
@Table(name = "JPA_TPT_FOLDER")
public class TenantFolder {
    @Id
    private int id;
    private String name;
    @Basic(fetch = FetchType.LAZY)
    private String notes;
    @ElementCollection
    @CollectionTable(name = "JPA_TPT_TAG")
    private List<String> tags = new ArrayList<>();
    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "JPA_TPT_LABEL")
    private List<String> labels = new ArrayList<>();
    @ManyToOne(fetch = FetchType.LAZY)
    private TenantFolder parent;
    @OneToMany(mappedBy = "parent")
    private List<TenantFolder> children = new ArrayList<>();

    public TenantFolder() {
    }

    public TenantFolder(int id, TenantFolder parent) {
        this.id = id;
        this.parent = parent;
        name = "name " + id;
        notes = "notes " + id;
        tags.add("tag " + id);
        labels.add("label " + id);
    }

    public List<String> getTags() {
        return tags;
    }
}
