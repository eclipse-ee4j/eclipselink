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
import jakarta.persistence.Id;
import jakarta.persistence.Table;

// The test sets a run-unique, undelimited schema on the descriptor, with the same spelling as the
// delimited schema of DelimitedSchemaRecord (see TestSchemaManagerQuotedAndPlainSchema).
@Entity
@Table(name = "SM_PLAIN")
public class PlainSchemaRecord {
    @Id
    @Column(name = "RECORD_ID")
    public long id;

    @Column(name = "RECORD_VALUE")
    public String value;

    public PlainSchemaRecord() {
    }

    public PlainSchemaRecord(long id, String value) {
        this.id = id;
        this.value = value;
    }
}
