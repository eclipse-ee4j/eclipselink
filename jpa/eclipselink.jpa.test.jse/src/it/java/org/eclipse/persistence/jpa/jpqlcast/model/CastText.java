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
//     12/03/2026-6.0 Doug Clarke
//       - 2776: a character string longer than 4000 characters, to check that CAST to STRING keeps it whole,
//         developed with assistance from Claude Code (Anthropic), per the Eclipse Foundation generative AI policy.
package org.eclipse.persistence.jpa.jpqlcast.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Its table can only be created on Oracle where MAX_STRING_SIZE is EXTENDED: otherwise VARCHAR2 holds 4000 bytes. */
@Entity(name = "CastText")
@Table(name = "JPA_CAST_TEXT")
public class CastText {
    public static final int LENGTH = 4500;

    @Id
    public Integer id;
    @Column(name = "CONTENT", length = LENGTH)
    public String content;

    public CastText() {
    }

    public CastText(Integer id, String content) {
        this.id = id;
        this.content = content;
    }
}
