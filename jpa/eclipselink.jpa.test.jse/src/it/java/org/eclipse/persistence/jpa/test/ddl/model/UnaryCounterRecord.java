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

// Has the layout of a unary sequence table (one column, one row, named after its sequence), so that a test can use
// the same table for a sequence (see TestSchemaManagerTruncateUnarySequence).
@Entity
@Table(name = UnaryCounterRecord.TABLE)
public class UnaryCounterRecord {
    public static final String TABLE = "SM_UNARY_SEQ";
    public static final String COUNTER = "SEQ_COUNT";

    @Id
    @Column(name = COUNTER)
    public long count;
}
