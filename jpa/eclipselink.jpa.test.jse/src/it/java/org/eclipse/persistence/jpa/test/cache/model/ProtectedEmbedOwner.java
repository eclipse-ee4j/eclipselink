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

// Contributors:
//     12/02/2026 - Jonathan S. Fisher
//       - 3092: Under PROTECTED isolation, a working copy shares its @Embedded instance with the shared cache original
package org.eclipse.persistence.jpa.test.cache.model;

import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;

import org.eclipse.persistence.annotations.Cache;
import org.eclipse.persistence.annotations.CacheIsolationType;

@Entity
@Cache(isolation = CacheIsolationType.PROTECTED)
public class ProtectedEmbedOwner {
    @Id
    private int id;

    @Embedded
    private ProtectedEmbedDetails details;

    @Embedded
    private ProtectedEmbedRecord recordValue;

    public ProtectedEmbedRecord getRecordValue() {
        return recordValue;
    }

    public void setRecordValue(ProtectedEmbedRecord recordValue) {
        this.recordValue = recordValue;
    }

    public int getId() {
        return id;
    }

    public void setId(int id) {
        this.id = id;
    }

    public ProtectedEmbedDetails getDetails() {
        return details;
    }

    public void setDetails(ProtectedEmbedDetails details) {
        this.details = details;
    }
}
