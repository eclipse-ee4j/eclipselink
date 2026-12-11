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
//     12/08/2026-6.0 Doug Clarke
//       - 2776: an enum stored by its ordinal and by its name, to check CAST to STRING of the column value,
//         developed with assistance from Claude Code (Anthropic), per the Eclipse Foundation generative AI policy.
package org.eclipse.persistence.jpa.jpqlcast.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** An enum stored as an {@code INTEGER} ordinal and as its name. */
@Entity(name = "CastStatus")
@Table(name = "JPA_CAST_STATUS")
public class CastStatus {
    public enum Status { OPEN, CLOSED, ARCHIVED }

    @Id
    public Integer id;
    @Enumerated(EnumType.ORDINAL)
    @Column(name = "STATUS")
    public Status status;
    @Enumerated(EnumType.STRING)
    @Column(name = "STATUS_NAME", length = 20)
    public Status statusName;

    public CastStatus() {
    }

    public CastStatus(Integer id, Status status) {
        this.id = id;
        this.status = status;
        this.statusName = status;
    }
}
