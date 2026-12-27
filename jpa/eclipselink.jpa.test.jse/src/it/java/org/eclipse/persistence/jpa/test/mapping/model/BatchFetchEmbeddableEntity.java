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

import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;

@Entity
public class BatchFetchEmbeddableEntity {
    @Id
    private int id;

    @Embedded
    private BatchFetchEmbeddable aggregateObjectMapping;

    public BatchFetchEmbeddableEntity() { }

    public BatchFetchEmbeddableEntity(int id, BatchFetchEmbeddable aggregateObjectMapping) {
        this.id = id;
        this.aggregateObjectMapping = aggregateObjectMapping;
    }

    public int getId() {
        return id;
    }
    public void setId(int id) {
        this.id = id;
    }

    public BatchFetchEmbeddable getAggregateObjectMapping() {
        return aggregateObjectMapping;
    }
    public void setAggregateObjectMapping(BatchFetchEmbeddable aggregateObjectMapping) {
        this.aggregateObjectMapping = aggregateObjectMapping;
    }
}
