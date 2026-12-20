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

import java.util.ArrayList;
import java.util.List;

import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;

import org.eclipse.persistence.annotations.JoinFetch;
import org.eclipse.persistence.annotations.JoinFetchType;

@Entity
@Table(name = "LAZY_JF_OUTER_OWNER")
public class LazyJoinFetchOuterOwner {
    @Id
    public int id;

    @OneToMany(fetch = FetchType.LAZY)
    @JoinColumn(name = "OUTER_OWNER_ID")
    @JoinFetch(JoinFetchType.OUTER)
    public List<LazyJoinFetchChild> children = new ArrayList<>();
}
