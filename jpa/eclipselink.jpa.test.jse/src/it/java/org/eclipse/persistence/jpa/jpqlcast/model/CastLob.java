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
//     12/06/2026-6.0 Doug Clarke
//       - 2776: a LOB character string longer than any VARCHAR, to check that CAST to STRING keeps it whole,
//         developed with assistance from Claude Code (Anthropic), per the Eclipse Foundation generative AI policy.
package org.eclipse.persistence.jpa.jpqlcast.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Lob;
import jakarta.persistence.Table;

/** A {@code CLOB} value longer than the longest Db2 and Derby {@code VARCHAR} (32672) and any Oracle {@code VARCHAR2}. */
@Entity(name = "CastLob")
@Table(name = "JPA_CAST_LOB")
public class CastLob {
    public static final int LENGTH = 33000;

    @Id
    public Integer id;
    @Lob
    @Column(name = "CONTENTS", length = 64000)
    public String contents;

    public CastLob() {
    }

    public CastLob(Integer id, String contents) {
        this.id = id;
        this.contents = contents;
    }
}
