/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation.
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
//     10/10/2022 - Hans Pikkemaat
//       - 1728: Original reproducer, https://github.com/thehpi/eclipselink-cache-evict-bug
//     12/01/2026 - Jonathan S. Fisher
//       - 1728: Cacheable child for the child eviction test
//     12/08/2026 - Jonathan S. Fisher
//       - 1728: Protected foreign key to a non-cacheable tag
package org.eclipse.persistence.jpa.test.cache;

import javax.persistence.Entity;
import javax.persistence.Id;
import javax.persistence.ManyToOne;

@Entity
public class EvictionChild {
    @Id
    int id;

    String label;

    @ManyToOne
    EvictionParent parent;

    @ManyToOne
    IsolatedTag tag;
}
