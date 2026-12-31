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
package org.eclipse.persistence.testing.models.jpa.batchfetch;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.eclipse.persistence.annotations.Mutable;
import org.eclipse.persistence.annotations.ReadTransformer;
import org.eclipse.persistence.annotations.WriteTransformer;
import org.eclipse.persistence.sessions.DataRecord;
import org.eclipse.persistence.sessions.Session;

/** An entity with a unique column that a method writes, and that {@link Visit} references. */
@Entity
@Table(name = "BATCH_IN_CACHE_TOKEN")
public class Token {
    @Id
    @Column(name = "ID")
    private long id;

    @Mutable(false)
    @ReadTransformer(method = "readCode")
    @WriteTransformer(method = "writeCode", column = @Column(name = "CODE", unique = true))
    private String code;

    public Token() {
    }

    public Token(long id, String code) {
        this.id = id;
        this.code = code;
    }

    public long getId() {
        return id;
    }

    public String readCode(DataRecord row, Session session) {
        return (String) row.get("CODE");
    }

    public String writeCode() {
        return code;
    }
}
