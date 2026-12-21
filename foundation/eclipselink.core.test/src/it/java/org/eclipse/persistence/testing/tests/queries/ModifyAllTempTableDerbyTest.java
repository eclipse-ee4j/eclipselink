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
import org.eclipse.persistence.internal.sessions.AbstractRecord;
import org.eclipse.persistence.logging.SessionLog;
import org.eclipse.persistence.mappings.DirectCollectionMapping;
import org.eclipse.persistence.mappings.OneToOneMapping;
import org.eclipse.persistence.queries.DeleteAllQuery;
import org.eclipse.persistence.queries.ModifyAllQuery;
import org.eclipse.persistence.queries.ReadAllQuery;
import org.eclipse.persistence.queries.SQLCall;
import org.eclipse.persistence.queries.UpdateAllQuery;
import org.eclipse.persistence.sessions.DatabaseLogin;
import org.eclipse.persistence.sessions.Project;
import org.eclipse.persistence.sessions.SessionEvent;
import org.eclipse.persistence.sessions.SessionEventAdapter;
import org.eclipse.persistence.sessions.server.ClientSession;
import org.eclipse.persistence.sessions.server.ServerSession;
import org.eclipse.persistence.testing.framework.TestCase;
import org.eclipse.persistence.testing.framework.TestErrorException;

/**
 * Checks the rows after queries that Derby runs with a temporary table for the keys or with flat outer joins.
 * <p>
 * The cases come from the review of PR 3220 by Robert Patrick.
 */
public class ModifyAllTempTableDerbyTest extends TestCase {

    enum Case {
        /** The application has a temporary table with the name that EclipseLink uses, and a key of another object in it. */
        EXISTING_TEMP_TABLE_UPDATE,
        EXISTING_TEMP_TABLE_DELETE,
        /** Same as above, but the update of two tables creates its first temporary table and fails on the second. */
        EXISTING_TEMP_TABLE_UPDATE_TWO_TABLES,
        /** The rows of a collection table refer to another field than the primary key. */
        COLLECTION_BY_ALTERNATE_KEY,
        /** The rows of a collection table refer to the key of a secondary table. */
        COLLECTION_BY_SECONDARY_TABLE_KEY,
        /** The new value comes from an outer joined object that is mapped to two tables. */
        VALUE_FROM_TWO_TABLES,
        /** The ON clause of an outer join has the type of the object, which is in its secondary table. */
        TYPE_IN_SECONDARY_TABLE,
        /** An event listener fails after the begin or before the commit of the transaction that the query started. */
        FAILED_BEGIN,
        FAILED_COMMIT,
        /** The transaction of the caller stays open after the query, and its rollback restores the rows. */
        UPDATE_IN_CALLER_TRANSACTION,
        DELETE_IN_CALLER_TRANSACTION,
        /** The transaction of the caller stays open if the query fails. */
        FAILED_QUERY_IN_CALLER_TRANSACTION;

        /** The item is mapped to one table in the other cases. */
        private boolean isInTwoTables() {
            return this == EXISTING_TEMP_TABLE_UPDATE_TWO_TABLES || this == COLLECTION_BY_SECONDARY_TABLE_KEY;
        }

        /** The column has the same name in the collection table: a statement could mix them up without an error. */
        private String labelReference() {
            return switch (this) {
                case COLLECTION_BY_ALTERNATE_KEY -> "CODE";
                case COLLECTION_BY_SECONDARY_TABLE_KEY -> "I_ID";
                default -> "ID";
            };
        }
    }

    private static final List<String> TABLES = List.of("MATT_LABEL", "MATT_ITEM2", "MATT_ITEM", "MATT_OTHER2", "MATT_OTHER");

    private final Case testCase;
    private ServerSession server;
    private List<?> readResult;

    private ModifyAllTempTableDerbyTest(Case testCase) {
        this.testCase = testCase;
        setName(getClass().getSimpleName() + " " + testCase);
        setDescription("Queries with outer joins modify only the matching rows");
    }

    public static Vector<ModifyAllTempTableDerbyTest> buildTests() {
        Vector<ModifyAllTempTableDerbyTest> tests = new Vector<>();
        for (Case testCase : Case.values()) {
            tests.add(new ModifyAllTempTableDerbyTest(testCase));
        }
        return tests;
    }

    @Override
    protected void setup() {
        if (!getSession().getPlatform().isDerby()) {
            throwWarning("Only Derby uses the temporary table and the flat outer joins for these queries.");
        }
        Project project = new Project((DatabaseLogin) getSession().getLogin().clone());
        project.addDescriptor(buildItemDescriptor());
        project.addDescriptor(buildOtherDescriptor());
        project.addDescriptor(buildSpecialOtherDescriptor());
        server = (ServerSession) project.createServerSession();
        server.setSessionLog(getSession().getSessionLog());
        server.login();
        dropTables();
        for (String table : List.of(
                "MATT_OTHER (ID INTEGER NOT NULL PRIMARY KEY, NAME VARCHAR(10))",
                "MATT_OTHER2 (O_ID INTEGER NOT NULL PRIMARY KEY, TY VARCHAR(2), NOTE VARCHAR(10))",
                "MATT_ITEM (ID INTEGER NOT NULL PRIMARY KEY, CODE INTEGER, PARENT_ID INTEGER, OTHER_ID INTEGER, NAME VARCHAR(10), KIND VARCHAR(10))",
                "MATT_ITEM2 (I_ID INTEGER NOT NULL PRIMARY KEY, KIND VARCHAR(10))",
                "MATT_LABEL (" + testCase.labelReference() + " INTEGER, LABEL VARCHAR(10))")) {
            server.executeNonSelectingSQL("CREATE TABLE " + table);
        }
        // Only 1 has a parent without a name. The other object 20 has no row in the secondary table.
        for (String row : List.of("MATT_OTHER VALUES (10, 'ten')", "MATT_OTHER VALUES (11, 'eleven')", "MATT_OTHER VALUES (20, 'twenty')",
                "MATT_OTHER2 VALUES (10, 'O', 'n10')", "MATT_OTHER2 VALUES (11, 'S', 'n11')",
                "MATT_ITEM VALUES (1, 101, 3, 10, 'a', 'x')", "MATT_ITEM VALUES (2, 102, 2, 11, 'b', 'x')", "MATT_ITEM VALUES (3, 103, 2, 20, NULL, 'x')",
                "MATT_ITEM2 VALUES (1, 'x')", "MATT_ITEM2 VALUES (2, 'x')", "MATT_ITEM2 VALUES (3, 'x')")) {
            server.executeNonSelectingSQL("INSERT INTO " + row);
        }
        // The rows of the collection table have the ID, or the CODE.
        int offset = testCase == Case.COLLECTION_BY_ALTERNATE_KEY ? 100 : 0;
        for (int id = 1; id <= 3; id++) {
            server.executeNonSelectingSQL("INSERT INTO MATT_LABEL VALUES (" + (offset + id) + ", 'l')");
        }
    }

    @Override
    public void test() {
        ClientSession client = server.acquireClientSession();
        try {
            switch (testCase) {
                case EXISTING_TEMP_TABLE_UPDATE -> testExistingTempTable(client, "MATT_ITEM", update("kind", "new"));
                case EXISTING_TEMP_TABLE_UPDATE_TWO_TABLES -> {
                    UpdateAllQuery query = update("kind", "new");
                    query.addUpdate("code", 7);
                    testExistingTempTable(client, "MATT_ITEM", query);
                    UpdateAllQuery otherTable = update("kind", "new2");
                    otherTable.addUpdate("code", 8);
                    testExistingTempTable(client, "MATT_ITEM2", otherTable);
                }
                case EXISTING_TEMP_TABLE_DELETE -> testExistingTempTable(client, "MATT_ITEM", new DeleteAllQuery(Item.class, criteria()));
                case COLLECTION_BY_ALTERNATE_KEY, COLLECTION_BY_SECONDARY_TABLE_KEY ->
                        client.executeQuery(new DeleteAllQuery(Item.class, criteria()));
                case VALUE_FROM_TWO_TABLES -> {
                    ExpressionBuilder builder = new ExpressionBuilder();
                    UpdateAllQuery query = new UpdateAllQuery(Item.class, builder);
                    query.addUpdate("kind", builder.getAllowingNull("other").get("note"));
                    client.executeQuery(query);
                }
                case TYPE_IN_SECONDARY_TABLE -> {
                    ReadAllQuery query = new ReadAllQuery(Item.class);
                    ExpressionBuilder builder = query.getExpressionBuilder();
                    Expression other = builder.getAllowingNull("other");
                    query.addNonFetchJoin(builder.leftJoin(other, other.type().equal(SpecialOther.class)));
                    query.setSelectionCriteria(other.get("name").isNull());
                    query.addAscendingOrdering("id");
                    readResult = ((List<?>) client.executeQuery(query)).stream().map(item -> ((Item) item).id).toList();
                }
                case FAILED_BEGIN, FAILED_COMMIT -> testFailingListener(client);
                case UPDATE_IN_CALLER_TRANSACTION -> testCallerTransaction(client, update("kind", "new"),
                        "SELECT ID FROM MATT_ITEM WHERE KIND = 'x' ORDER BY ID");
                case DELETE_IN_CALLER_TRANSACTION -> testCallerTransaction(client, new DeleteAllQuery(Item.class, criteria()),
                        "SELECT ID FROM MATT_ITEM ORDER BY ID");
                case FAILED_QUERY_IN_CALLER_TRANSACTION -> testFailureInCallerTransaction(client);
            }
        } finally {
            while (client.isInTransaction()) {
                client.rollbackTransaction();
            }
            client.release();
        }
    }

    /** Runs the query while the temporary table of the application has the key 2, and checks that the table is kept. */
    private void testExistingTempTable(ClientSession client, String table, ModifyAllQuery query) {
        String tempTable = "SESSION.TL_" + table;
        client.beginTransaction();
        client.executeNonSelectingSQL("DECLARE GLOBAL TEMPORARY TABLE " + tempTable
                + " (" + (table.equals("MATT_ITEM2") ? "I_ID" : "ID") + " INTEGER) ON COMMIT PRESERVE ROWS NOT LOGGED");
        client.executeNonSelectingSQL("INSERT INTO " + tempTable + " VALUES (2)");
        client.executeQuery(query);
        assertEquals("rows of the application's table", 1, client.executeSelectingCall(new SQLCall("SELECT * FROM " + tempTable)).size());
        client.executeNonSelectingSQL("DROP TABLE " + tempTable);
        client.commitTransaction();
    }

    private void testFailingListener(ClientSession client) {
        IllegalStateException failure = new IllegalStateException("listener");
        client.getEventManager().addListener(new SessionEventAdapter() {
            @Override
            public void postBeginTransaction(SessionEvent event) {
                if (testCase == Case.FAILED_BEGIN) {
                    throw failure;
                }
            }

            @Override
            public void preCommitTransaction(SessionEvent event) {
                if (testCase == Case.FAILED_COMMIT) {
                    throw failure;
                }
            }
        });
        try {
            client.executeQuery(update("kind", "new"));
        } catch (IllegalStateException exception) {
            assertEquals("exception", failure, exception);
            assertEquals("open transaction", false, client.isInTransaction());
            return;
        }
        throw new TestErrorException("The exception of the listener is lost");
    }

    /** The SQL selects the rows that the query doesn't modify. */
    private void testCallerTransaction(ClientSession client, ModifyAllQuery query, String sql) {
        client.beginTransaction();
        assertEquals("modified rows", 1, client.executeQuery(query));
        assertEquals("open transaction", true, client.isInTransaction());
        assertEquals("other rows", 2, client.executeSelectingCall(new SQLCall(sql)).size());
        client.rollbackTransaction();
    }

    private void testFailureInCallerTransaction(ClientSession client) {
        client.beginTransaction();
        client.executeNonSelectingSQL("UPDATE MATT_ITEM SET NAME = 'kept' WHERE ID = 2");
        try {
            client.executeQuery(update("kind", "longer than the column"));
        } catch (DatabaseException exception) {
            assertEquals("open transaction", true, client.isInTransaction());
            client.commitTransaction();
            return;
        }
        throw new TestErrorException("The update should fail");
    }

    @Override
    protected void verify() {
        switch (testCase) {
            case EXISTING_TEMP_TABLE_UPDATE -> assertRows("[1]", "SELECT ID FROM MATT_ITEM WHERE KIND = 'new' ORDER BY ID");
            case EXISTING_TEMP_TABLE_UPDATE_TWO_TABLES -> {
                assertRows("[1]", "SELECT I_ID FROM MATT_ITEM2 WHERE KIND = 'new2' ORDER BY I_ID");
                assertRows("[1]", "SELECT ID FROM MATT_ITEM WHERE CODE = 8 ORDER BY ID");
            }
            case EXISTING_TEMP_TABLE_DELETE, COLLECTION_BY_ALTERNATE_KEY, COLLECTION_BY_SECONDARY_TABLE_KEY -> {
                assertRows("[2, 3]", "SELECT ID FROM MATT_ITEM ORDER BY ID");
                assertRows(testCase.isInTwoTables() ? "[2, 3]" : "[1, 2, 3]", "SELECT I_ID FROM MATT_ITEM2 ORDER BY I_ID");
                String reference = testCase.labelReference();
                assertRows(testCase == Case.COLLECTION_BY_ALTERNATE_KEY ? "[102, 103]" : "[2, 3]",
                        "SELECT " + reference + " FROM MATT_LABEL ORDER BY " + reference);
            }
            case VALUE_FROM_TWO_TABLES -> assertRows("[n10, n11, null]", "SELECT KIND FROM MATT_ITEM ORDER BY ID");
            case TYPE_IN_SECONDARY_TABLE -> assertEquals("read objects", List.of(1, 3), readResult);
            case UPDATE_IN_CALLER_TRANSACTION, DELETE_IN_CALLER_TRANSACTION -> {
                assertRows("[x, x, x]", "SELECT KIND FROM MATT_ITEM");
                assertRows("[1, 2, 3]", "SELECT ID FROM MATT_LABEL ORDER BY ID");
            }
            case FAILED_BEGIN, FAILED_COMMIT -> assertRows("[x, x, x]", "SELECT KIND FROM MATT_ITEM");
            case FAILED_QUERY_IN_CALLER_TRANSACTION -> assertRows("[kept]", "SELECT NAME FROM MATT_ITEM WHERE ID = 2");
        }
    }

    private void assertRows(String expected, String sql) {
        List<Object> values = new ArrayList<>();
        for (Object row : server.executeSelectingCall(new SQLCall(sql))) {
            values.add(((AbstractRecord) row).getValues().get(0));
        }
        assertEquals(sql, expected, values.toString());
    }

    @Override
    public void reset() {
        if (server != null) {
            dropTables();
            server.logout();
            server = null;
        }
    }

    private void dropTables() {
        int logLevel = server.getLogLevel();
        server.setLogLevel(SessionLog.OFF);
        for (String table : TABLES) {
            try {
                server.executeNonSelectingSQL("DROP TABLE " + table);
            } catch (DatabaseException exception) {
                // The table doesn't exist.
            }
        }
        server.setLogLevel(logLevel);
    }

    private static UpdateAllQuery update(String attribute, Object value) {
        UpdateAllQuery query = new UpdateAllQuery(Item.class, criteria());
        query.addUpdate(attribute, value);
        return query;
    }

    /** Matches 1. The outer join of the modified class makes Derby use a temporary table. */
    private static Expression criteria() {
        return new ExpressionBuilder().getAllowingNull("parent").get("name").isNull();
    }

    private RelationalDescriptor buildItemDescriptor() {
        RelationalDescriptor descriptor = new RelationalDescriptor();
        descriptor.setJavaClass(Item.class);
        descriptor.addTableName("MATT_ITEM");
        descriptor.addPrimaryKeyFieldName("MATT_ITEM.ID");
        if (testCase.isInTwoTables()) {
            descriptor.addTableName("MATT_ITEM2");
            descriptor.addForeignKeyFieldNameForMultipleTable("MATT_ITEM2.I_ID", "MATT_ITEM.ID");
        }
        descriptor.addDirectMapping("id", "MATT_ITEM.ID");
        descriptor.addDirectMapping("code", "MATT_ITEM.CODE");
        descriptor.addDirectMapping("name", "MATT_ITEM.NAME");
        descriptor.addDirectMapping("kind", testCase.isInTwoTables() ? "MATT_ITEM2.KIND" : "MATT_ITEM.KIND");
        OneToOneMapping parent = new OneToOneMapping();
        parent.setAttributeName("parent");
        parent.setReferenceClass(Item.class);
        parent.dontUseIndirection();
        parent.addForeignKeyFieldName("MATT_ITEM.PARENT_ID", "MATT_ITEM.ID");
        descriptor.addMapping(parent);
        OneToOneMapping other = new OneToOneMapping();
        other.setAttributeName("other");
        other.setReferenceClass(Other.class);
        other.dontUseIndirection();
        other.addForeignKeyFieldName("MATT_ITEM.OTHER_ID", "MATT_OTHER.ID");
        descriptor.addMapping(other);
        DirectCollectionMapping labels = new DirectCollectionMapping();
        labels.setAttributeName("labels");
        labels.dontUseIndirection();
        labels.setReferenceTableName("MATT_LABEL");
        labels.setDirectFieldName("MATT_LABEL.LABEL");
        labels.addReferenceKeyFieldName("MATT_LABEL." + testCase.labelReference(),
                (testCase == Case.COLLECTION_BY_SECONDARY_TABLE_KEY ? "MATT_ITEM2." : "MATT_ITEM.") + testCase.labelReference());
        descriptor.addMapping(labels);
        return descriptor;
    }

    private static RelationalDescriptor buildOtherDescriptor() {
        RelationalDescriptor descriptor = new RelationalDescriptor();
        descriptor.setJavaClass(Other.class);
        descriptor.addTableName("MATT_OTHER");
        descriptor.addTableName("MATT_OTHER2");
        descriptor.addPrimaryKeyFieldName("MATT_OTHER.ID");
        descriptor.addForeignKeyFieldNameForMultipleTable("MATT_OTHER2.O_ID", "MATT_OTHER.ID");
        descriptor.addDirectMapping("id", "MATT_OTHER.ID");
        descriptor.addDirectMapping("name", "MATT_OTHER.NAME");
        descriptor.addDirectMapping("note", "MATT_OTHER2.NOTE");
        descriptor.getInheritancePolicy().setClassIndicatorFieldName("MATT_OTHER2.TY");
        descriptor.getInheritancePolicy().addClassIndicator(Other.class, "O");
        descriptor.getInheritancePolicy().addClassIndicator(SpecialOther.class, "S");
        return descriptor;
    }

    private static RelationalDescriptor buildSpecialOtherDescriptor() {
        RelationalDescriptor descriptor = new RelationalDescriptor();
        descriptor.setJavaClass(SpecialOther.class);
        descriptor.getInheritancePolicy().setParentClass(Other.class);
        return descriptor;
    }

    public static class Item {
        public Integer id;
        public Integer code;
        public String name;
        public String kind;
        public Item parent;
        public Other other;
        public List<String> labels = new ArrayList<>();
    }

    public static class Other {
        public Integer id;
        public String name;
        public String note;
    }

    public static class SpecialOther extends Other {
    }
}
