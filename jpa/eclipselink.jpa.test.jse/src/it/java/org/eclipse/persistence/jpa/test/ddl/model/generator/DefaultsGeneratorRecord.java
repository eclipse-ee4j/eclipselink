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
package org.eclipse.persistence.jpa.test.ddl.model.generator;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

// No generator is declared; the schema comes from the persistence unit defaults in
// META-INF/generator-schema-defaults.xml.
@Entity
@Table(name = "SM_DEFAULTS_GEN_RECORD")
public class DefaultsGeneratorRecord {
    @Id
    @GeneratedValue(strategy = GenerationType.TABLE)
    @Column(name = "RECORD_ID")
    public long id;

    @Column(name = "RECORD_VALUE")
    public String value;

    public DefaultsGeneratorRecord() {
    }

    public DefaultsGeneratorRecord(String value) {
        this.value = value;
    }
}
