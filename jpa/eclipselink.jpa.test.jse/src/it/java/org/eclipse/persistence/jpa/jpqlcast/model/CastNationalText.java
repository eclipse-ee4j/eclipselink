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
//       - 2776: an Oracle NVARCHAR2 value, to check that CAST to STRING keeps it whole,
//         developed with assistance from Claude Code (Anthropic), per the Eclipse Foundation generative AI policy.
package org.eclipse.persistence.jpa.jpqlcast.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * An Oracle {@code NVARCHAR2(1800)} column. Its table is created by the test, on Oracle only.
 * 1800 Chinese characters take 3600 bytes in the national character set (AL16UTF16), but 5400
 * in an AL32UTF8 database character set, more than a {@code VARCHAR2(4000)} holds.
 */
@Entity(name = "CastNationalText")
@Table(name = "JPA_CAST_NTEXT")
public class CastNationalText {
    public static final int LENGTH = 1800;
    public static final String DDL = "CREATE TABLE JPA_CAST_NTEXT (ID NUMBER(10) PRIMARY KEY, CONTENTS NVARCHAR2(" + LENGTH + "))";

    @Id
    public Integer id;
    @Column(name = "CONTENTS")
    public String contents;

    public CastNationalText() {
    }

    public CastNationalText(Integer id, String contents) {
        this.id = id;
        this.contents = contents;
    }
}
