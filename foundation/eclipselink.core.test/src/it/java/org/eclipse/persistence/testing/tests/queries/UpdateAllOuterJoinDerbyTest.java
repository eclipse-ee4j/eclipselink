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

import java.math.BigDecimal;
import java.util.List;
import java.util.Vector;

import org.eclipse.persistence.descriptors.RelationalDescriptor;
import org.eclipse.persistence.exceptions.DatabaseException;
import org.eclipse.persistence.expressions.ExpressionBuilder;
import org.eclipse.persistence.internal.sessions.AbstractRecord;
import org.eclipse.persistence.logging.SessionLog;
import org.eclipse.persistence.mappings.OneToOneMapping;
import org.eclipse.persistence.queries.SQLCall;
import org.eclipse.persistence.queries.UpdateAllQuery;
import org.eclipse.persistence.sessions.DatabaseLogin;
import org.eclipse.persistence.sessions.Project;
import org.eclipse.persistence.sessions.server.ClientSession;
import org.eclipse.persistence.sessions.server.ServerSession;
import org.eclipse.persistence.testing.framework.TestCase;
import org.eclipse.persistence.testing.framework.TestErrorException;

/**
 * Runs UpdateAllQuery with a criteria that outer joins the updated class to itself, and checks the stored values.
 * Derby selects the keys of the updated objects into a temporary table for it.
 */
public class UpdateAllOuterJoinDerbyTest extends TestCase {

    private static final String LONG_TEXT = "x".repeat(300);

    private final String attribute;
    private final Object value;
    private final String expectedCondition;
    private final boolean useTransaction;
    private ServerSession server;

    /**
     * @param expectedCondition condition that is true only for the updated rows
     */
    private UpdateAllOuterJoinDerbyTest(String attribute, Object value, String expectedCondition, boolean useTransaction) {
        this.attribute = attribute;
        this.value = value;
        this.expectedCondition = expectedCondition;
        this.useTransaction = useTransaction;
        setName(getClass().getSimpleName() + " " + attribute + (useTransaction ? "" : " without transaction"));
        setDescription("UpdateAllQuery with an outer join to the updated table stores the exact value");
    }

    public static Vector<UpdateAllOuterJoinDerbyTest> buildTests() {
        return new Vector<>(List.of(
                new UpdateAllOuterJoinDerbyTest("price", new BigDecimal("12.34"), "PRICE = 12.34", true),
                new UpdateAllOuterJoinDerbyTest("text", LONG_TEXT, "TEXT = '" + LONG_TEXT + "'", true),
                new UpdateAllOuterJoinDerbyTest("active", Boolean.TRUE, "ACTIVE", true),
                // The mapping of a String to an INTEGER column has no column definition.
                new UpdateAllOuterJoinDerbyTest("code", "7", "CODE = 7", true),
                // ClientSession runs the query in a transaction that it begins itself.
                new UpdateAllOuterJoinDerbyTest("price", new BigDecimal("12.34"), "PRICE = 12.34", false)));
    }

    @Override
    protected void setup() {
        if (!getSession().getPlatform().isDerby()) {
            throwWarning("Only Derby uses the temporary table for this query.");
        }
        DatabaseLogin login = (DatabaseLogin) getSession().getLogin().clone();
        // Without binding a boolean is printed as 1, which Derby doesn't store in a BOOLEAN column.
        login.setShouldBindAllParameters(true);
        Project project = new Project(login);
        project.addDescriptor(buildDescriptor());
        server = (ServerSession) project.createServerSession();
        server.setSessionLog(getSession().getSessionLog());
        server.login();
        dropTable();
        // Derby allows no CLOB columns in temporary tables.
        server.executeNonSelectingSQL("CREATE TABLE UAOJ_ITEM (ID INTEGER NOT NULL, PARENT_ID INTEGER, NAME VARCHAR(10),"
                + " PRICE DECIMAL(10,2), TEXT VARCHAR(1000), ACTIVE BOOLEAN, CODE INTEGER, NOTES CLOB, PRIMARY KEY (ID))");
        // The parent of 1 and 3 has no name, 2 has no parent.
        for (String row : List.of("(1, 3, 'a')", "(2, NULL, 'b')", "(3, 3, NULL)", "(4, 1, 'd')")) {
            server.executeNonSelectingSQL("INSERT INTO UAOJ_ITEM (ID, PARENT_ID, NAME) VALUES " + row);
        }
    }

    @Override
    public void test() {
        ExpressionBuilder builder = new ExpressionBuilder();
        UpdateAllQuery query = new UpdateAllQuery(Item.class, builder);
        query.setSelectionCriteria(builder.getAllowingNull("parent").get("name").isNull());
        query.addUpdate(attribute, value);
        ClientSession client = server.acquireClientSession();
        try {
            if (useTransaction) {
                client.beginTransaction();
            }
            Object count = client.executeQuery(query);
            if (useTransaction) {
                client.commitTransaction();
            }
            if (!Integer.valueOf(3).equals(count)) {
                throw new TestErrorException("3 rows should be updated, but the count is " + count);
            }
        } finally {
            if (client.isInTransaction()) {
                client.rollbackTransaction();
            }
            client.release();
        }
    }

    @Override
    protected void verify() {
        List<Integer> ids = ((List<?>) server.executeSelectingCall(
                new SQLCall("SELECT ID FROM UAOJ_ITEM WHERE " + expectedCondition + " ORDER BY ID"))).stream()
                .map(row -> ((Number) ((AbstractRecord) row).get("ID")).intValue()).toList();
        if (!List.of(1, 2, 3).equals(ids)) {
            throw new TestErrorException("The rows 1, 2 and 3 should have the new value, but it is in " + ids);
        }
    }

    @Override
    public void reset() {
        if (server != null) {
            dropTable();
            server.logout();
            server = null;
        }
    }

    private void dropTable() {
        int logLevel = server.getLogLevel();
        server.setLogLevel(SessionLog.OFF);
        try {
            server.executeNonSelectingSQL("DROP TABLE UAOJ_ITEM");
        } catch (DatabaseException exception) {
            // The table doesn't exist.
        } finally {
            server.setLogLevel(logLevel);
        }
    }

    private static RelationalDescriptor buildDescriptor() {
        RelationalDescriptor descriptor = new RelationalDescriptor();
        descriptor.setJavaClass(Item.class);
        descriptor.setTableName("UAOJ_ITEM");
        descriptor.addPrimaryKeyFieldName("UAOJ_ITEM.ID");
        descriptor.addDirectMapping("id", "UAOJ_ITEM.ID");
        descriptor.addDirectMapping("name", "UAOJ_ITEM.NAME");
        descriptor.addDirectMapping("price", "UAOJ_ITEM.PRICE");
        descriptor.addDirectMapping("text", "UAOJ_ITEM.TEXT");
        descriptor.addDirectMapping("active", "UAOJ_ITEM.ACTIVE");
        descriptor.addDirectMapping("code", "UAOJ_ITEM.CODE");
        descriptor.addDirectMapping("notes", "UAOJ_ITEM.NOTES");
        OneToOneMapping parent = new OneToOneMapping();
        parent.setAttributeName("parent");
        parent.setReferenceClass(Item.class);
        parent.dontUseIndirection();
        parent.addForeignKeyFieldName("UAOJ_ITEM.PARENT_ID", "UAOJ_ITEM.ID");
        descriptor.addMapping(parent);
        return descriptor;
    }

    public static class Item {
        /** Mapped to an INTEGER column. */
        public String id;
        public String name;
        public BigDecimal price;
        public String text;
        public Boolean active;
        public String code;
        public char[] notes;
        public Item parent;
    }
}
