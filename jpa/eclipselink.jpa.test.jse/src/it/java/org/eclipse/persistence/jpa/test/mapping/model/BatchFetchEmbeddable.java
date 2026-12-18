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

import jakarta.persistence.AssociationOverride;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;

import org.eclipse.persistence.annotations.BatchFetch;
import org.eclipse.persistence.annotations.BatchFetchType;

@Embeddable
public class BatchFetchEmbeddable implements Serializable {
    private String embeddedField;

    @ManyToOne
    @BatchFetch(BatchFetchType.IN)
    @JoinColumn(name = "REFERENCE_ID")
    private BatchFetchReference reference;

    @ManyToOne(fetch = FetchType.LAZY)
    @BatchFetch(BatchFetchType.IN)
    @JoinColumn(name = "LAZY_REFERENCE_ID")
    private BatchFetchReference lazyReference;

    @Embedded
    @AssociationOverride(name = "reference", joinColumns = @JoinColumn(name = "NESTED_REFERENCE_ID"))
    private BatchFetchNestedEmbeddable nested;

    public BatchFetchEmbeddable() { }

    public BatchFetchEmbeddable(String embeddedField, BatchFetchReference reference, BatchFetchReference lazyReference) {
        this.embeddedField = embeddedField;
        this.reference = reference;
        this.lazyReference = lazyReference;
    }

    public String getEmbeddedField() {
        return embeddedField;
    }
    public void setEmbeddedField(String embeddedField) {
        this.embeddedField = embeddedField;
    }

    public BatchFetchReference getReference() {
        return reference;
    }
    public void setReference(BatchFetchReference reference) {
        this.reference = reference;
    }

    public BatchFetchReference getLazyReference() {
        return lazyReference;
    }
    public void setLazyReference(BatchFetchReference lazyReference) {
        this.lazyReference = lazyReference;
    }

    public BatchFetchNestedEmbeddable getNested() {
        return nested;
    }
    public void setNested(BatchFetchNestedEmbeddable nested) {
        this.nested = nested;
    }
}
