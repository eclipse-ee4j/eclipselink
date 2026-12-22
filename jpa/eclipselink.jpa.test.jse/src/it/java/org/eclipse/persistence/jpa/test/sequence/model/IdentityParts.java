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
package org.eclipse.persistence.jpa.test.sequence.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrimaryKeyJoinColumn;
import jakarta.persistence.SecondaryTable;
import jakarta.persistence.Table;

/** An IDENTITY entity with a secondary table that uses the generated id. */
@Entity
@Table(name = "IDENTITY_PARTS")
@SecondaryTable(name = "IDENTITY_PARTS_DETAIL", pkJoinColumns = @PrimaryKeyJoinColumn(name = "PARTS_ID", referencedColumnName = "ID"))
public class IdentityParts {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String name;

    @Column(table = "IDENTITY_PARTS_DETAIL")
    private String detail;

    public IdentityParts() {
    }

    public IdentityParts(String name, String detail) {
        this.name = name;
        this.detail = detail;
    }

    public Long getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public String getDetail() {
        return detail;
    }
}
