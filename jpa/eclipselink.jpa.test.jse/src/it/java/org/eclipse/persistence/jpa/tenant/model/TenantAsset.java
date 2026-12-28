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
import jakarta.persistence.DiscriminatorColumn;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Inheritance;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Table;

import org.eclipse.persistence.annotations.Multitenant;
import org.eclipse.persistence.annotations.MultitenantType;

@Entity
@Multitenant(MultitenantType.TABLE_PER_TENANT)
@Table(name = "JPA_TPT_ASSET")
@Inheritance
@DiscriminatorColumn(name = "KIND")
public class TenantAsset {
    @Id
    private int id;
    private String name;
    @ElementCollection
    @CollectionTable(name = "JPA_TPT_OWNER", joinColumns = @JoinColumn(name = "ASSET_ID"))
    private List<String> owners = new ArrayList<>();

    public TenantAsset() {
    }

    public TenantAsset(int id, String name) {
        this.id = id;
        this.name = name;
        owners.add(name);
    }

    public String getName() {
        return name;
    }

    public List<String> getOwners() {
        return owners;
    }
}
