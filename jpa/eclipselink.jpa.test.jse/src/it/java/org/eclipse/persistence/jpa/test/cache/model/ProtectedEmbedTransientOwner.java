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

package org.eclipse.persistence.jpa.test.cache.model;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Transient;

import org.eclipse.persistence.annotations.Cache;
import org.eclipse.persistence.annotations.CacheIsolationType;

@Entity
@Cache(isolation = CacheIsolationType.PROTECTED)
public class ProtectedEmbedTransientOwner {
    @Id
    private int id;

    @Embedded
    private Payload payload;

    protected ProtectedEmbedTransientOwner() {
    }

    public ProtectedEmbedTransientOwner(int id, Payload payload) {
        this.id = id;
        this.payload = payload;
    }

    public Payload getPayload() {
        return payload;
    }

    @Embeddable
    public record Payload(@Column(name = "RECORD_TEXT") String text,
            @Column(name = "RECORD_NULLABLE") String nullableText,
            @Transient int marker, @Transient String label,
            @Embedded OptionalNumber number, @Embedded ProtectedEmbedDetails details,
            @ManyToOne(fetch = FetchType.EAGER) @JoinColumn(name = "EAGER_CHILD_ID") ProtectedEmbedChild related) {
    }

    @Embeddable
    public record OptionalNumber(@Column(name = "OPTIONAL_NUMBER") int value) {
    }
}
