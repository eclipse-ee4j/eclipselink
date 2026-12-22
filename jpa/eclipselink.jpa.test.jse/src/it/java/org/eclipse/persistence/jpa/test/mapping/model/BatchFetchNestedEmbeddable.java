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

package org.eclipse.persistence.jpa.test.mapping.model;

import java.io.Serializable;

import jakarta.persistence.Embeddable;
import jakarta.persistence.FetchType;
import jakarta.persistence.ManyToOne;

import org.eclipse.persistence.annotations.BatchFetch;
import org.eclipse.persistence.annotations.BatchFetchType;

@Embeddable
public class BatchFetchNestedEmbeddable implements Serializable {
    private int ownerId;

    @ManyToOne(fetch = FetchType.LAZY)
    @BatchFetch(BatchFetchType.IN)
    private BatchFetchReference reference;

    public BatchFetchNestedEmbeddable() { }

    public BatchFetchNestedEmbeddable(int ownerId, BatchFetchReference reference) {
        this.ownerId = ownerId;
        this.reference = reference;
    }

    public int getOwnerId() {
        return ownerId;
    }

    public BatchFetchReference getReference() {
        return reference;
    }
}
