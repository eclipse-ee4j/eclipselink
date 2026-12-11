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
//     12/08/2026-6.0 Doug Clarke
//       - 2776: bind a string as a CLOB, for a value compared with a CLOB that is too long to bind as a string,
//         developed with assistance from Claude Code (Anthropic), per the Eclipse Foundation generative AI policy.
package org.eclipse.persistence.internal.databaseaccess;

import java.io.Serial;
import java.io.StringReader;
import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.SQLException;

import org.eclipse.persistence.internal.sessions.AbstractSession;

/**
 * INTERNAL:
 * A string bound as a {@code CLOB}, with {@code setClob}, rather than with {@code setString}.
 * Oracle rejects a string longer than 32,767 bytes bound in a SQL statement (ORA-01460), but
 * accepts a {@code CLOB}, such as the second argument of {@code DBMS_LOB.COMPARE}.
 */
public class ClobBindCallCustomParameter extends BindCallCustomParameter {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * INTERNAL:
     * @param value the string to bind
     */
    public ClobBindCallCustomParameter(String value) {
        super(value);
    }

    @Override
    public void set(DatabasePlatform platform, PreparedStatement statement, int parameterIndex, AbstractSession session) throws SQLException {
        String value = (String) obj;
        statement.setClob(parameterIndex, new StringReader(value), value.length());
    }

    @Override
    public void set(DatabasePlatform platform, CallableStatement statement, String parameterName, AbstractSession session) throws SQLException {
        String value = (String) obj;
        statement.setClob(parameterName, new StringReader(value), value.length());
    }
}
