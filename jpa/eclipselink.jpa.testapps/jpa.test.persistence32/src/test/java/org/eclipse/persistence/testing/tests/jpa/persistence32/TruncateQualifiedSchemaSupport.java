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
//       - 2759 / 3103: Schema-qualified table plus a default-schema namesake
package org.eclipse.persistence.testing.tests.jpa.persistence32;

import org.eclipse.persistence.jpa.JpaEntityManagerFactory;

/**
 * Creates schema {@code EL_TQ}, the mapped table inside it, and a same-named
 * table in the connection's default schema for the qualified-truncate test.
 */
final class TruncateQualifiedSchemaSupport {

    static final String SCHEMA = "EL_TQ";
    static final String TABLE = "PERSISTENCE32_TQ";
    static final String QUALIFIED = SCHEMA + "." + TABLE;

    private TruncateQualifiedSchemaSupport() {
    }

    /**
     * @return {@code true} when the database accepted the schema and both tables
     */
    static boolean create(JpaEntityManagerFactory emf, TruncateSchemaSupport.Fixture fixture) {
        fixture.createSchema(emf, SCHEMA);
        try {
            fixture.createTable(emf, QUALIFIED, " (ID INTEGER NOT NULL, NAME VARCHAR(50), PRIMARY KEY (ID))");
            fixture.createTable(emf, TABLE, " (ID INTEGER NOT NULL, NAME VARCHAR(50), PRIMARY KEY (ID))");
            TruncateSchemaSupport.execute(emf,
                    "INSERT INTO " + QUALIFIED + " (ID, NAME) VALUES (1, 'qualified')");
            TruncateSchemaSupport.execute(emf,
                    "INSERT INTO " + TABLE + " (ID, NAME) VALUES (1, 'default-schema')");
            return true;
        } catch (RuntimeException ex) {
            return false;
        }
    }

    static long countQualified(JpaEntityManagerFactory emf) {
        return TruncateSchemaSupport.count(emf, QUALIFIED);
    }

    static long countDefaultSchema(JpaEntityManagerFactory emf) {
        return TruncateSchemaSupport.count(emf, TABLE);
    }
}
