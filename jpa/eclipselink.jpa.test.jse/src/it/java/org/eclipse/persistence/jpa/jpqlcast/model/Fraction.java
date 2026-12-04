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
//     12/02/2026-6.0 Doug Clarke
//       - 2776: map the Jakarta Persistence portable CAST targets to database types,
//         developed with assistance from Claude Code (Anthropic), per the Eclipse Foundation generative AI policy.
//     12/03/2026-6.0 Doug Clarke
//       - 2776: add a double field for the CAST conversion matrix,
//         developed with assistance from Claude Code (Anthropic), per the Eclipse Foundation generative AI policy.
package org.eclipse.persistence.jpa.jpqlcast.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity(name = "CastFraction")
@Table(name = "JPA_CAST_FRACTION")
public class Fraction {
    @Id
    public Integer id;
    @Column(name = "NUMERATOR")
    public Integer numerator;
    @Column(name = "DENOMINATOR")
    public Integer denominator;
    @Column(name = "LABEL")
    public String label;
    @Column(name = "AMOUNT")
    public Double amount;

    public Fraction() {
    }

    public Fraction(Integer id, Integer numerator, Integer denominator, String label, Double amount) {
        this.id = id;
        this.numerator = numerator;
        this.denominator = denominator;
        this.label = label;
        this.amount = amount;
    }
}
