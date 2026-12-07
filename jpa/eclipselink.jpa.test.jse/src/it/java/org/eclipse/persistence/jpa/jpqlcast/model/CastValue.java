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
//     12/07/2026-6.0 Doug Clarke
//       - 2776: values of each kind, to cast to STRING in functions, conditions, ordering and grouping,
//         developed with assistance from Claude Code (Anthropic), per the Eclipse Foundation generative AI policy.
package org.eclipse.persistence.jpa.jpqlcast.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Lob;
import jakarta.persistence.Table;

/** A character string, a {@code CLOB}, an integer and a floating point number. */
@Entity(name = "CastValue")
@Table(name = "JPA_CAST_VALUE")
public class CastValue {

    @Id
    public Integer id;
    @Column(name = "VAL_TEXT", length = 40)
    public String text;
    @Lob
    @Column(name = "VAL_LOB", length = 64000)
    public String lob;
    @Column(name = "VAL_NUMBER")
    public Integer number;
    @Column(name = "VAL_RATIO")
    public Double ratio;

    public CastValue() {
    }

    public CastValue(Integer id, String text, String lob, Integer number, Double ratio) {
        this.id = id;
        this.text = text;
        this.lob = lob;
        this.number = number;
        this.ratio = ratio;
    }
}
