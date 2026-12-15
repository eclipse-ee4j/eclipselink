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
public class CollectionEmbeddableEntity {
    @Id
    private int id;

    @Embedded
    private CollectionEmbeddable aggregateObjectMapping;

    public CollectionEmbeddableEntity() { }

    public CollectionEmbeddableEntity(int id, CollectionEmbeddable aggregateObjectMapping) {
        this.id = id;
        this.aggregateObjectMapping = aggregateObjectMapping;
    }

    public int getId() {
        return id;
    }

    public CollectionEmbeddable getAggregateObjectMapping() {
        return aggregateObjectMapping;
    }
}
