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
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.SQLException;

import org.eclipse.persistence.expressions.Expression;
import org.eclipse.persistence.expressions.ExpressionBuilder;
import org.eclipse.persistence.internal.expressions.ExpressionSQLPrinter;
import org.eclipse.persistence.internal.helper.DatabaseField;
import org.eclipse.persistence.internal.sessions.DatabaseSessionImpl;
import org.eclipse.persistence.queries.SQLCall;
import org.eclipse.persistence.sessions.DatabaseLogin;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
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

    @ParameterizedTest
    @CsvSource({"storesUpperCaseIdentifiers, MY_ID", "storesLowerCaseIdentifiers, my_id", "storesMixedCaseIdentifiers, My_Id"})
    public void testGeneratedKeyColumnName(String storedAs, String expected) throws SQLException {
        H2Platform platform = new H2Platform();
        DatabaseMetaData metaData = proxy(DatabaseMetaData.class, (proxy, method, args) -> method.getName().equals(storedAs));
        Connection connection = proxy(Connection.class, (proxy, method, args) -> metaData);
        for (String name : new String[] {"My_Id", "`My_Id`"}) {
            assertEquals(expected, platform.getGeneratedKeyColumnName(new DatabaseField(name), connection));
        }
        // a doubled backtick is one backtick, and the name changes case like one without quotes
        assertEquals(expected.replace('_', '`'), platform.getGeneratedKeyColumnName(new DatabaseField("`My``Id`"), connection));
        // brackets keep the case, like double quotes
        assertEquals("My_Id", platform.getGeneratedKeyColumnName(new DatabaseField("[My_Id]"), connection));
        assertEquals("My\"Id", platform.getGeneratedKeyColumnName(new DatabaseField("[My\"Id]"), connection));
        // too short to be in quotes
        assertEquals("``", platform.getGeneratedKeyColumnName(new DatabaseField("``"), connection));
        // a descriptor built in code can keep the double quotes in the name; they keep the case
        assertEquals("My_Id", platform.getGeneratedKeyColumnName(new DatabaseField("\"My_Id\""), connection));
        assertEquals("My\"Id", platform.getGeneratedKeyColumnName(new DatabaseField("\"My\"\"Id\""), connection));
        assertEquals("*Id", platform.getGeneratedKeyColumnName(new DatabaseField("\"*Id\""), connection));
        DatabaseField delimited = new DatabaseField("Id");
        delimited.setUseDelimiters(true);
        assertEquals("Id", platform.getGeneratedKeyColumnName(delimited, connection));
        delimited.setName("Id\"\"No");
        assertEquals("Id\"No", platform.getGeneratedKeyColumnName(delimited, connection));
    }

    private static <T> T proxy(Class<T> type, InvocationHandler handler) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, handler));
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
