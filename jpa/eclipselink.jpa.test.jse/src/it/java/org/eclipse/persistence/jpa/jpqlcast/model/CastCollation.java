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
//     12/13/2026-5.0 Doug Clarke
//       - 3109: columns whose collation is not the one of the connection, to check CAST to STRING on MySQL and MariaDB,
//         developed with assistance from Claude Code (Anthropic), per the Eclipse Foundation generative AI policy.
package org.eclipse.persistence.jpa.jpqlcast.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Lob;
import jakarta.persistence.Table;

/**
 * Columns with an explicit collation. Its table is created by the test, on MySQL and MariaDB only.
 * {@code LABEL} ignores case, with a collation that is the default of neither the server nor the
 * connection. {@code NOTE} and {@code CONTENTS} compare case, unlike those defaults.
 */
@Entity(name = "CastCollation")
@Table(name = "JPA_CAST_COLLATION")
public class CastCollation {
    /** Longer than a {@code TEXT} column holds (65,535 bytes). */
    public static final int LENGTH = 70000;
    public static final String DDL = "CREATE TABLE JPA_CAST_COLLATION (ID INTEGER PRIMARY KEY, AMOUNT INTEGER,"
            + " LABEL VARCHAR(50) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci,"
            + " NOTE TEXT CHARACTER SET utf8mb4 COLLATE utf8mb4_bin,"
            + " CONTENTS LONGTEXT CHARACTER SET utf8mb4 COLLATE utf8mb4_bin)";

    @Id
    public Integer id;
    public Integer amount;
    public String label;
    public String note;
    @Lob
    @Column(name = "CONTENTS")
    public String contents;

    public CastCollation() {
    }

    public CastCollation(Integer id, Integer amount, String label, String note, String contents) {
        this.id = id;
        this.amount = amount;
        this.label = label;
        this.note = note;
        this.contents = contents;
    }
}
