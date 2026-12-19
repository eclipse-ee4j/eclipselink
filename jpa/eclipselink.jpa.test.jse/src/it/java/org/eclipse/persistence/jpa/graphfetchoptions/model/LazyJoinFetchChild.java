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
//       - #3050: a LAZY option of a load graph also applies to a relationship with a mapping-level join fetch
//         (with Claude Code (Anthropic) AI assistance)
package org.eclipse.persistence.jpa.graphfetchoptions.model;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "LAZY_JF_CHILD")
public class LazyJoinFetchChild {
    @Id
    public int id;

    public LazyJoinFetchChild() {
    }

    public LazyJoinFetchChild(int id) {
        this.id = id;
    }
}
