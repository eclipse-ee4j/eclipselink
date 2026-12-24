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
package org.eclipse.persistence.jpa.test.ddl.model.mapping;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.SequenceGenerator;
import jakarta.persistence.Table;

/** In schema SM3076_MAPB, with a sequence object in that schema. */
@Entity
@Table(name = "SM_MAP_PART", schema = MapSchemas.B)
public class MapPart {
    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "SM_MAP_PART_GEN")
    @SequenceGenerator(name = "SM_MAP_PART_GEN", sequenceName = "SM_MAP_PART_SEQ", schema = MapSchemas.B,
            allocationSize = 1)
    @Column(name = "ID")
    public long id;

    @Column(name = "LABEL")
    public String label;
}
