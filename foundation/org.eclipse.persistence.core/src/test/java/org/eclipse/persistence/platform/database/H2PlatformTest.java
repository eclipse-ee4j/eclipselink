/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation.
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
//     12/12/2026 - Doug Clarke
//       - Issue 3127: honor eclipselink.jdbc.force-bind-parameters on H2,
//         developed with assistance from Claude Code (Anthropic), per the Eclipse Foundation generative AI policy.
package org.eclipse.persistence.platform.database;

import java.io.StringWriter;

import org.eclipse.persistence.expressions.Expression;
import org.eclipse.persistence.expressions.ExpressionBuilder;
import org.eclipse.persistence.internal.expressions.ExpressionSQLPrinter;
import org.eclipse.persistence.internal.sessions.DatabaseSessionImpl;
import org.eclipse.persistence.queries.SQLCall;
import org.eclipse.persistence.sessions.DatabaseLogin;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class H2PlatformTest {

    @Test
    public void testFunctionOfValuesDisablesBindingByDefault() {
        H2Platform platform = new H2Platform();
        assertTrue(platform.isDynamicSQLRequiredForFunctions());

        SQLCall call = printFunctionOfValues(platform);
        assertTrue(call.isUsesBindingSet());
        assertFalse(call.usesBinding());
    }

    @Test
    public void testForceBindParametersKeepsBinding() {
        H2Platform platform = new H2Platform();
        platform.setShouldForceBindAllParameters(true);
        assertFalse(platform.isDynamicSQLRequiredForFunctions());

        SQLCall call = printFunctionOfValues(platform);
        assertFalse(call.isUsesBindingSet());
    }

    /** Print UPPER(?), a function whose only argument is a parameter. */
    private static SQLCall printFunctionOfValues(H2Platform platform) {
        DatabaseSessionImpl session = new DatabaseSessionImpl(new DatabaseLogin(platform));
        SQLCall call = new SQLCall();
        Expression upper = new ExpressionBuilder().getParameter("name").toUpperCase();
        ExpressionSQLPrinter printer = new ExpressionSQLPrinter(session, null, call, false, new ExpressionBuilder());
        printer.setWriter(new StringWriter());
        upper.printSQL(printer);
        return call;
    }
}
