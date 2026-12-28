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

import jakarta.persistence.CollectionTable;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.Table;

import org.eclipse.persistence.annotations.Multitenant;
import org.eclipse.persistence.annotations.MultitenantType;
import org.eclipse.persistence.annotations.TenantTableDiscriminator;
import org.eclipse.persistence.annotations.TenantTableDiscriminatorType;

/** Each tenant has its own schema. */
@Entity
@Multitenant(MultitenantType.TABLE_PER_TENANT)
@TenantTableDiscriminator(type = TenantTableDiscriminatorType.SCHEMA)
@Table(name = "JPA_TPT_OFFICE")
public class TenantOffice {
    @Id
    private int id;
    private String name;
    @ElementCollection
    @CollectionTable(name = "JPA_TPT_PHONE", joinColumns = @JoinColumn(name = "OFFICE_ID"))
    private List<String> phones = new ArrayList<>();
    @ManyToMany
    @JoinTable(name = "JPA_TPT_BRANCH", joinColumns = @JoinColumn(name = "OFFICE_ID"),
            inverseJoinColumns = @JoinColumn(name = "BRANCH_ID"))
    private List<TenantOffice> branches = new ArrayList<>();

    public TenantOffice() {
    }

    public TenantOffice(int id, String name) {
        this.id = id;
        this.name = name;
        phones.add(name);
        branches.add(this);
    }

    public String getName() {
        return name;
    }

    public List<String> getPhones() {
        return phones;
    }

    public List<TenantOffice> getBranches() {
        return branches;
    }
}
