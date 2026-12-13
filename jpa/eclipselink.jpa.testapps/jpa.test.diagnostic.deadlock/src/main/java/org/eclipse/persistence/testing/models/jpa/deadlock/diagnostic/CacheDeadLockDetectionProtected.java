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
//     12/13/2026-6.0 Doug Clarke
//       - Protected entity for the post-commit cache recovery tests (follow-up to issue 2861), developed with
//         assistance from Claude Code (Anthropic), per the Eclipse Foundation generative AI policy.
package org.eclipse.persistence.testing.models.jpa.deadlock.diagnostic;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import org.eclipse.persistence.annotations.Cache;
import org.eclipse.persistence.annotations.CacheIsolationType;

/** An entity cached in both the client session and the server session. */
@Entity
@Table(name = "CACHEDEADLOCK_PROTECTED")
@Cache(isolation = CacheIsolationType.PROTECTED)
public class CacheDeadLockDetectionProtected {

    @Id
    @Column(name = "ID")
    private long id;

    @Column(name = "NAME")
    private String name;

    @ManyToOne
    @JoinColumn(name = "CACHEDEADLOCK_MASTER_FK")
    private CacheDeadLockDetectionMaster master;

    public CacheDeadLockDetectionProtected() {
    }

    public CacheDeadLockDetectionProtected(long id, String name) {
        this.id = id;
        this.name = name;
    }

    public long getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public CacheDeadLockDetectionMaster getMaster() {
        return master;
    }

    public void setMaster(CacheDeadLockDetectionMaster master) {
        this.master = master;
    }
}
