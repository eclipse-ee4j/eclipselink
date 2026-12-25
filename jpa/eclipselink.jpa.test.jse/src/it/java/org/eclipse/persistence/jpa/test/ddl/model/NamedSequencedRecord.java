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
import jakarta.persistence.Table;
import jakarta.persistence.TableGenerator;

// Takes its id from a named table generator whose table has the layout of SequenceTableRecord. The test
// puts the generator table in a schema (see TestSchemaManagerTruncateSchema).
@Entity
@Table(name = "SM_TSEQ_NAMED_USER")
@TableGenerator(name = NamedSequencedRecord.GENERATOR, table = "SM_TSEQ", pkColumnName = "SEQ_NAME",
        valueColumnName = "SEQ_COUNT", pkColumnValue = "SM_TSEQ_NAMED", allocationSize = 1)
public class NamedSequencedRecord {
    public static final String GENERATOR = "SM_TSEQ_NAMED";

    @Id
    @GeneratedValue(strategy = GenerationType.TABLE, generator = GENERATOR)
    @Column(name = "RECORD_ID")
    public long id;
}
