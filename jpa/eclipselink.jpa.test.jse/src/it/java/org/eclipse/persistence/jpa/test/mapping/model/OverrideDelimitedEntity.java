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
//     12/18/2026: Doug Clarke
//       - #3184: attribute override of a delimited column is ignored in an element collection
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
@Table(name = "OVERRIDE_DELIMITED")
public class OverrideDelimitedEntity {

    @Id
    private int id;

    @ElementCollection
    @CollectionTable(name = "CT_OVERRIDE_DELIMITED", joinColumns = @JoinColumn(name = "OWNER_ID"))
    @AttributeOverride(name = "value", column = @Column(name = "PART_OVERRIDE"))
    private List<OverrideDelimitedEmbeddable> parts;

    public OverrideDelimitedEntity() { }

    public OverrideDelimitedEntity(int id, List<OverrideDelimitedEmbeddable> parts) {
        this.id = id;
        this.parts = new ArrayList<>(parts);
    }

    public List<OverrideDelimitedEmbeddable> getParts() {
        return parts;
    }
}
