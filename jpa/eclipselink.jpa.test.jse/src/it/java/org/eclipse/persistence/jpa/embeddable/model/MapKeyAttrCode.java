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

// Contributors:
//     12/06/2026: Doug Clarke
//       - #2856: embeddable used as the map key of an element collection of embeddables
//         (with Claude Code (Anthropic) AI assistance)
package org.eclipse.persistence.jpa.embeddable.model;

import java.util.Objects;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;

@Embeddable
public class MapKeyAttrCode {

    @Column(name = "CODE_GROUP")
    private String group;

    @Column(name = "CODE_NAME")
    private String name;

    public MapKeyAttrCode() {
    }

    public MapKeyAttrCode(String group, String name) {
        this.group = group;
        this.name = name;
    }

    public String getGroup() {
        return group;
    }

    public String getName() {
        return name;
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof MapKeyAttrCode)) {
            return false;
        }
        MapKeyAttrCode code = (MapKeyAttrCode) other;
        return Objects.equals(group, code.group) && Objects.equals(name, code.name);
    }

    @Override
    public int hashCode() {
        return Objects.hash(group, name);
    }
}
