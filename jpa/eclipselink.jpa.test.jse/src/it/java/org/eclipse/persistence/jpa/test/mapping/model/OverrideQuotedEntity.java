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
//     12/19/2026: Doug Clarke
//       - #3184: an attribute override of an element collection does not apply to the columns of its collection table
//         (with Claude Code (Anthropic) AI assistance)
package org.eclipse.persistence.jpa.test.mapping.model;

import java.util.ArrayList;
import java.util.List;

import jakarta.persistence.AttributeOverride;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Table;

@Entity
@Table(name = "OVERRIDE_QUOTED")
public class OverrideQuotedEntity {

    @Id
    private int id;

    @ElementCollection
    @CollectionTable(name = "CT_OVERRIDE_QUOTED", joinColumns = @JoinColumn(name = "OWNER_ID"))
    @AttributeOverride(name = "unquoted", column = @Column(name = "OTHER_OVERRIDE"))
    private List<OverrideQuotedEmbeddable> parts = new ArrayList<>();

    public OverrideQuotedEntity() { }

    public OverrideQuotedEntity(int id) {
        this.id = id;
    }

    public List<OverrideQuotedEmbeddable> getParts() {
        return parts;
    }
}
