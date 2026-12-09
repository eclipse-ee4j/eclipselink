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
//     12/09/2026: Renat Safiullin
//       - 2759 / 3103: Entity mapped to a non-default schema for truncate()
package org.eclipse.persistence.testing.models.jpa.persistence32;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * Single entity mapped into schema {@code EL_TQ}. The truncate tests create a
 * same-named table in the connection's default schema: {@code truncate()} must
 * empty only {@code EL_TQ.PERSISTENCE32_TQ} and leave the default-schema twin
 * untouched.
 */
public class TruncateQualifiedSchemaModel {

    private TruncateQualifiedSchemaModel() {
    }

    @Entity
    @Table(name = "PERSISTENCE32_TQ", schema = "EL_TQ")
    public static class TruncateQualified {

        @Id
        @Column(name = "ID")
        private int id;

        @Column(name = "NAME")
        private String name;

        public TruncateQualified() {
        }

        public TruncateQualified(int id, String name) {
            this.id = id;
            this.name = name;
        }

        public int getId() {
            return id;
        }

        public String getName() {
            return name;
        }
    }
}
