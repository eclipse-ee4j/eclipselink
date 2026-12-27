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
//     12/27/2026 - Andreas Lemmer
//       - 2885: objects changed while an eager batch is read must not be cached outdated
package org.eclipse.persistence.testing.models.jpa.batchfetch;

import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import org.eclipse.persistence.annotations.BatchFetch;
import org.eclipse.persistence.annotations.BatchFetchType;

import java.util.ArrayList;
import java.util.List;

/**
 * A tree, the same relationship is batch fetched eagerly on each level. There is no reference back.
 */
@Entity
@Table(name = "BATCH_IN_EAGER_NODE")
public class EagerNode {
    @Id
    private long id;

    /** The converter allows a test to act while the node is built. */
    @Convert(converter = EagerNameConverter.class)
    private String name;

    @OneToMany(fetch = FetchType.EAGER)
    @JoinColumn(name = "PARENT_ID")
    @BatchFetch(value = BatchFetchType.IN)
    private List<EagerNode> children = new ArrayList<>();

    public EagerNode() {
    }

    public EagerNode(long id, String name) {
        this.id = id;
        this.name = name;
    }

    public long getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public List<EagerNode> getChildren() {
        return children;
    }
}
