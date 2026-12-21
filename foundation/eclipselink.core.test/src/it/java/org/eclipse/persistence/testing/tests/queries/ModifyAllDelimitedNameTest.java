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
package org.eclipse.persistence.testing.tests.queries;

import java.util.ArrayList;
import java.util.List;
import java.util.Vector;

import org.eclipse.persistence.descriptors.RelationalDescriptor;
import org.eclipse.persistence.exceptions.DatabaseException;
import org.eclipse.persistence.expressions.Expression;
import org.eclipse.persistence.expressions.ExpressionBuilder;
import org.eclipse.persistence.internal.databaseaccess.DatabasePlatform;
import org.eclipse.persistence.internal.helper.DatabaseTable;
import org.eclipse.persistence.internal.sessions.AbstractRecord;
import org.eclipse.persistence.logging.SessionLog;
import org.eclipse.persistence.queries.DeleteAllQuery;
import org.eclipse.persistence.queries.ModifyAllQuery;
import org.eclipse.persistence.queries.SQLCall;
import org.eclipse.persistence.queries.UpdateAllQuery;
import org.eclipse.persistence.sessions.DatabaseLogin;
import org.eclipse.persistence.sessions.Project;
import org.eclipse.persistence.sessions.server.ServerSession;
import org.eclipse.persistence.testing.framework.TestCase;

/**
 * Checks that DeleteAllQuery and UpdateAllQuery modify only the matching row, if the delimited name of the table has
 * characters or words that have a meaning in SQL.
 */
public class ModifyAllDelimitedNameTest extends TestCase {

    private final String name;
    private final boolean isDelete;
    /** SQL Server allows names in brackets too. */
    private final boolean isInBrackets;
    private ServerSession server;
    private DatabaseTable table;
    private Object count;

    private ModifyAllDelimitedNameTest(String name, boolean isDelete, boolean isInBrackets) {
        this.name = name;
        this.isDelete = isDelete;
        this.isInBrackets = isInBrackets;
        setName(getClass().getSimpleName() + (isDelete ? " delete " : " update ") + name + (isInBrackets ? " in brackets" : ""));
        setDescription("Bulk queries keep their WHERE clause for any table name");
    }

    public static Vector<ModifyAllDelimitedNameTest> buildTests() {
        Vector<ModifyAllDelimitedNameTest> tests = new Vector<>();
        for (String name : List.of("MADN Owner's", "MADN (Prior", "MADN WHERE x")) {
            for (boolean isDelete : new boolean[] {false, true}) {
                tests.add(new ModifyAllDelimitedNameTest(name, isDelete, false));
                tests.add(new ModifyAllDelimitedNameTest(name, isDelete, true));
            }
        }
        return tests;
    }

    @Override
    protected void setup() {
        if (isInBrackets && !getSession().getPlatform().isSQLServer()) {
            throwWarning("Only SQL Server has names in brackets.");
        }
        table = new DatabaseTable(name);
        table.setUseDelimiters(true);
        RelationalDescriptor descriptor = new RelationalDescriptor();
        descriptor.setJavaClass(Item.class);
        descriptor.addTable(table);
        descriptor.addPrimaryKeyFieldName("ID");
        descriptor.addDirectMapping("id", "ID");
        descriptor.addDirectMapping("name", "NAME");
        Project project = new Project((DatabaseLogin) getSession().getLogin().clone());
        project.addDescriptor(descriptor);
        if (isInBrackets) {
            // The clone of the login shares the platform with the other tests.
            DatabasePlatform platform = (DatabasePlatform) project.getDatasourceLogin().getDatasourcePlatform().clone();
            platform.setStartDelimiter("[");
            platform.setEndDelimiter("]");
            project.getDatasourceLogin().setDatasourcePlatform(platform);
        }
        server = (ServerSession) project.createServerSession();
        server.setSessionLog(getSession().getSessionLog());
        server.login();
        dropTable();
        server.executeNonSelectingSQL("CREATE TABLE " + delimitedName() + " (ID INTEGER NOT NULL PRIMARY KEY, NAME VARCHAR(10))");
        server.executeNonSelectingSQL("INSERT INTO " + delimitedName() + " VALUES (1, 'a')");
        server.executeNonSelectingSQL("INSERT INTO " + delimitedName() + " VALUES (2, 'b')");
    }

    @Override
    public void test() {
        ExpressionBuilder builder = new ExpressionBuilder();
        Expression criteria = builder.get("id").equal(1);
        ModifyAllQuery query;
        if (isDelete) {
            query = new DeleteAllQuery(Item.class, criteria);
        } else {
            UpdateAllQuery update = new UpdateAllQuery(Item.class, builder);
            update.setSelectionCriteria(criteria);
            update.addUpdate("name", "new");
            query = update;
        }
        count = server.acquireClientSession().executeQuery(query);
    }

    @Override
    protected void verify() {
        List<Object> names = new ArrayList<>();
        for (Object row : server.executeSelectingCall(new SQLCall("SELECT NAME FROM " + delimitedName() + " ORDER BY ID"))) {
            names.add(((AbstractRecord) row).getValues().get(0));
        }
        assertEquals("rows", isDelete ? List.of("b") : List.of("new", "b"), names);
        assertEquals("count", 1, count);
    }

    @Override
    public void reset() {
        if (server != null) {
            dropTable();
            server.logout();
            server = null;
        }
    }

    private String delimitedName() {
        return table.getQualifiedNameDelimited(server.getPlatform());
    }

    private void dropTable() {
        int logLevel = server.getLogLevel();
        server.setLogLevel(SessionLog.OFF);
        try {
            server.executeNonSelectingSQL("DROP TABLE " + delimitedName());
        } catch (DatabaseException exception) {
            // The table doesn't exist.
        }
        server.setLogLevel(logLevel);
    }

    public static class Item {
        public Integer id;
        public String name;
    }
}
