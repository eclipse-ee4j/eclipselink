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
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.MapKeyColumn;
import jakarta.persistence.Table;

import org.eclipse.persistence.annotations.Multitenant;
import org.eclipse.persistence.annotations.MultitenantType;

@Entity
@Multitenant(MultitenantType.TABLE_PER_TENANT)
@Table(name = "JPA_TPT_TEAM")
public class TenantTeam {
    @Id
    private int id;
    private String name;
    @ManyToMany
    @JoinTable(name = "JPA_TPT_PARTNER", joinColumns = @JoinColumn(name = "TEAM_ID"),
            inverseJoinColumns = @JoinColumn(name = "PARTNER_ID"))
    private List<TenantTeam> partners = new ArrayList<>();
    @ManyToMany
    @JoinTable(name = "JPA_TPT_RIVAL", joinColumns = @JoinColumn(name = "TEAM_ID"),
            inverseJoinColumns = @JoinColumn(name = "RIVAL_ID"))
    @MapKeyColumn(name = "SPORT")
    private Map<String, TenantTeam> rivals = new HashMap<>();

    public TenantTeam() {
    }

    public TenantTeam(int id, String name) {
        this.id = id;
        this.name = name;
        partners.add(this);
        rivals.put(name, this);
    }

    public String getName() {
        return name;
    }

    public List<TenantTeam> getPartners() {
        return partners;
    }

    public Map<String, TenantTeam> getRivals() {
        return rivals;
    }
}
