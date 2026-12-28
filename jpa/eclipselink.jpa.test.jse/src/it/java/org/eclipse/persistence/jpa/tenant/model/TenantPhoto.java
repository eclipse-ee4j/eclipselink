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
import jakarta.persistence.JoinColumn;

import org.eclipse.persistence.annotations.Multitenant;
import org.eclipse.persistence.annotations.MultitenantType;

@Entity
@Multitenant(MultitenantType.TABLE_PER_TENANT)
public class TenantPhoto extends TenantAsset {
    @ElementCollection
    @CollectionTable(name = "JPA_TPT_LENS", joinColumns = @JoinColumn(name = "PHOTO_ID"))
    private List<String> lenses = new ArrayList<>();

    public TenantPhoto() {
    }

    public TenantPhoto(int id, String name) {
        super(id, name);
        lenses.add(name);
    }

    public List<String> getLenses() {
        return lenses;
    }
}
