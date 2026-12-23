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
//     12/22/2026-6.0 Doug Clarke
//       - initial API and implementation (issue 3166), developed with assistance from Claude Code (Anthropic), per
//         the Eclipse Foundation generative AI policy.
package org.eclipse.persistence.jpa.test.cache.model;

import jakarta.persistence.Id;
import jakarta.persistence.MappedSuperclass;

/**
 * A node of a chain in a size-limited cache (issue 3166). Each subclass refers eagerly to the
 * previous node of its own type, so reading a node builds and locks the rest of the chain.
 */
@MappedSuperclass
public abstract class LruNode {
    @Id
    private long id;
    private String name;

    public long getId() {
        return id;
    }

    public void setId(long id) {
        this.id = id;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public abstract LruNode getPrevious();

    public abstract void setPrevious(LruNode previous);
}
