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
//     12/18/2026 - Doug Clarke
//       - Issue 3192: do not change the operator shared by all threads when COALESCE/CASE is printed
//         (with Claude Code (Anthropic) AI assistance)
package org.eclipse.persistence.testing.tests.junit.expressions;

import org.eclipse.persistence.expressions.Expression;
import org.eclipse.persistence.expressions.ExpressionBuilder;
import org.eclipse.persistence.expressions.ExpressionOperator;
import org.eclipse.persistence.expressions.ListExpressionOperator;
import org.eclipse.persistence.internal.databaseaccess.DatabaseCall;
import org.eclipse.persistence.internal.databaseaccess.DatabasePlatform;
import org.eclipse.persistence.internal.expressions.ArgumentListFunctionExpression;
import org.eclipse.persistence.internal.expressions.SQLSelectStatement;
import org.eclipse.persistence.internal.helper.DatabaseTable;
import org.eclipse.persistence.internal.sessions.DatabaseSessionImpl;
import org.eclipse.persistence.platform.database.DB2Platform;
import org.eclipse.persistence.platform.database.DerbyPlatform;
import org.eclipse.persistence.platform.database.H2Platform;
import org.eclipse.persistence.platform.database.MaxDBPlatform;
import org.eclipse.persistence.platform.database.MySQLPlatform;
import org.eclipse.persistence.platform.database.OraclePlatform;
import org.eclipse.persistence.platform.database.PostgreSQLPlatform;
import org.eclipse.persistence.platform.database.SQLServerPlatform;
import org.eclipse.persistence.platform.database.SymfowarePlatform;
import org.eclipse.persistence.sessions.DatabaseLogin;
import org.eclipse.persistence.sessions.Project;
import org.junit.Assert;
import org.junit.Test;

/**
 * COALESCE and CASE are printed with the operator of the platform, which all threads of a session share. Printing must
 * therefore only read it: when the strings were replaced on every print, another thread could see an array before its
 * content and fail with a NullPointerException. No database is needed.
 */
public class ArgumentListFunctionSharedOperatorTest {

    private static final DatabasePlatform[] PLATFORMS = {
            new org.eclipse.persistence.platform.database.DatabasePlatform(), new DB2Platform(), new DerbyPlatform(), new H2Platform(), new MaxDBPlatform(),
            new MySQLPlatform(), new OraclePlatform(), new PostgreSQLPlatform(), new SQLServerPlatform(),
            new SymfowarePlatform() };

    @Test
    public void coalesceDoesNotChangeSharedOperator() {
        for (DatabasePlatform platform : PLATFORMS) {
            ExpressionBuilder item = new ExpressionBuilder();
            ArgumentListFunctionExpression coalesce = item.getField("ITEM.A").coalesce();
            coalesce.addChild(item.getField("ITEM.A"));
            coalesce.addChild(item.getField("ITEM.B"));
            assertOperatorUnchanged(platform, ExpressionOperator.Coalesce, item, coalesce);
        }
    }

    @Test
    public void caseDoesNotChangeSharedOperator() {
        for (DatabasePlatform platform : PLATFORMS) {
            ExpressionBuilder item = new ExpressionBuilder();
            ArgumentListFunctionExpression simple = item.getField("ITEM.A").caseStatement();
            simple.addChild(item.getField("ITEM.A"));
            simple.addChild(item.getField("ITEM.B"));
            simple.addChild(item.getField("ITEM.C"));
            simple.addRightMostChild(item.getField("ITEM.D"));
            assertOperatorUnchanged(platform, ExpressionOperator.Case, item, simple);
        }
    }

    @Test
    public void searchedCaseDoesNotChangeSharedOperator() {
        for (DatabasePlatform platform : PLATFORMS) {
            ExpressionBuilder item = new ExpressionBuilder();
            ArgumentListFunctionExpression searched = item.getField("ITEM.A").caseConditionStatement();
            searched.addChild(item.getField("ITEM.A").equal(item.getField("ITEM.B")));
            searched.addChild(item.getField("ITEM.C"));
            searched.addRightMostChild(item.getField("ITEM.D"));
            assertOperatorUnchanged(platform, ExpressionOperator.CaseCondition, item, searched);
        }
    }

    /** MaxDB prints VALUE instead of COALESCE (bug 316774). */
    @Test
    public void platformOverrideIsPrinted() {
        ExpressionBuilder item = new ExpressionBuilder();
        ArgumentListFunctionExpression coalesce = item.getField("ITEM.A").coalesce();
        coalesce.addChild(item.getField("ITEM.A"));
        coalesce.addChild(item.getField("ITEM.B"));
        String sql = print(new MaxDBPlatform(), item, coalesce).getSQLString();
        Assert.assertTrue(sql, sql.contains("VALUE("));
        Assert.assertFalse(sql, sql.contains("COALESCE("));
    }

    /** Symfoware does not support parameters in COALESCE. */
    @Test
    public void platformBindingSettingIsKept() {
        DatabasePlatform platform = new SymfowarePlatform();
        ExpressionBuilder item = new ExpressionBuilder();
        ArgumentListFunctionExpression coalesce = item.getField("ITEM.A").coalesce();
        coalesce.addChild(item.getField("ITEM.A"));
        coalesce.addChild(item.getField("ITEM.B"));
        print(platform, item, coalesce);
        Assert.assertEquals(Boolean.FALSE, platform.getOperator(ExpressionOperator.Coalesce).isBindingSupported());
    }

    private static void assertOperatorUnchanged(DatabasePlatform platform, int selector, ExpressionBuilder item, Expression function) {
        String name = platform.getClass().getSimpleName();
        ListExpressionOperator shared = (ListExpressionOperator) platform.getOperator(selector);
        String[] start = shared.getStartStrings();
        String[] separators = shared.getSeparators();
        String[] termination = shared.getTerminationStrings();
        String sql = print(platform, item, function).getSQLString();
        Assert.assertTrue(name + ": " + sql, sql.contains(start[0].trim()));
        // The same arrays, not equal ones: a replaced array is what another thread can see without its content.
        Assert.assertSame(name, start, shared.getStartStrings());
        Assert.assertSame(name, separators, shared.getSeparators());
        Assert.assertSame(name, termination, shared.getTerminationStrings());
    }

    private static DatabaseCall print(DatabasePlatform platform, ExpressionBuilder item, Expression function) {
        DatabaseLogin login = new DatabaseLogin();
        login.setPlatform(platform);
        DatabaseSessionImpl session = new DatabaseSessionImpl(new Project(login));
        item.setSession(session);
        SQLSelectStatement statement = new SQLSelectStatement();
        statement.setBuilder(item);
        statement.addField(function);
        statement.addTable(new DatabaseTable("ITEM"));
        statement.computeTablesFromTables();
        return statement.buildCall(session, null);
    }
}
