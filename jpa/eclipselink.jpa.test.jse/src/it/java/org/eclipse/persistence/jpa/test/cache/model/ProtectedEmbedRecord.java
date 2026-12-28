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

import java.util.List;

import jakarta.persistence.AttributeOverride;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToMany;

@Embeddable
public record ProtectedEmbedRecord(
        @Column(name = "RECORD_DATA") byte[] data,
        @OneToMany(cascade = CascadeType.ALL) @JoinColumn(name = "OWNER_ID") List<ProtectedEmbedChild> children,
        @Embedded @AttributeOverride(name = "value", column = @Column(name = "RECORD_VALUE"))
        @AttributeOverride(name = "note", column = @Column(name = "RECORD_NOTE")) ProtectedEmbedDetails extra) {
}
