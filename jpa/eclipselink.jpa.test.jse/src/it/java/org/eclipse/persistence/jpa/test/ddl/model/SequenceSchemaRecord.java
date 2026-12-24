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
// Generated with the assistance of Claude Code (Anthropic)
package org.eclipse.persistence.jpa.test.ddl.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.SequenceGenerator;
import jakarta.persistence.Table;

// The table is in the default schema; only the sequence uses a schema, which the test sets
// to a run-unique name (see TestSchemaManagerSequenceSchema).
@Entity
@Table(name = "SM_SEQ_RECORD")
public class SequenceSchemaRecord {
    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "SM_SEQ_GEN")
    @SequenceGenerator(name = "SM_SEQ_GEN", sequenceName = "SM_SEQ", allocationSize = 1)
    @Column(name = "RECORD_ID")
    public long id;

    @Column(name = "RECORD_VALUE")
    public String value;

    public SequenceSchemaRecord() {
    }

    public SequenceSchemaRecord(String value) {
        this.value = value;
    }
}
