/*
 * Copyright (c) 2027 Contributors to the Eclipse Foundation. All rights reserved.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License v. 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0,
 * or the Eclipse Distribution License v. 1.0 which is available at
 * http://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: EPL-2.0 OR BSD-3-Clause
 */
package org.eclipse.persistence.testing.models.jpa.batchfetch;

import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;

/** An entity whose unique column {@link Visit} references, and which has its value from an eager relationship. */
@Entity
@Table(name = "BATCH_IN_CACHE_DESK")
public class Desk {
    @Id
    private long id;

    @OneToOne(fetch = FetchType.EAGER)
    @JoinColumn(name = "BADGE_OWNER_ID", referencedColumnName = "OWNER_ID", unique = true)
    private Badge badge;

    public Desk() {
    }

    public Desk(long id, Badge badge) {
        this.id = id;
        this.badge = badge;
    }

    public long getId() {
        return id;
    }

    public Badge getBadge() {
        return badge;
    }
}
