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

import java.util.ArrayList;
import java.util.List;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embeddable;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;

@Embeddable
public class CollectionEmbeddable {
    private String embeddedField;

    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "COLLECTION_EMBEDDABLE_TAG", joinColumns = @JoinColumn(name = "OWNER_ID"))
    @Column(name = "TAG")
    private List<String> tags = new ArrayList<>();

    public CollectionEmbeddable() { }

    public CollectionEmbeddable(String embeddedField, String tag) {
        this.embeddedField = embeddedField;
        this.tags.add(tag);
    }

    public String getEmbeddedField() {
        return embeddedField;
    }

    public List<String> getTags() {
        return tags;
    }
}
