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
package org.eclipse.persistence.internal.expressions;

import java.io.CharArrayWriter;
import java.io.ObjectStreamClass;
import java.io.StringWriter;
import java.io.Writer;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

import org.eclipse.persistence.descriptors.RelationalDescriptor;
import org.eclipse.persistence.exceptions.QueryException;
import org.eclipse.persistence.expressions.Expression;
import org.eclipse.persistence.expressions.ExpressionBuilder;
import org.eclipse.persistence.internal.databaseaccess.DatabaseCall;
import org.eclipse.persistence.internal.helper.DatabaseField;
import org.eclipse.persistence.internal.helper.DatabaseTable;
import org.eclipse.persistence.internal.queries.DatasourceCallQueryMechanism;
import org.eclipse.persistence.internal.sessions.DatabaseSessionImpl;
import org.eclipse.persistence.mappings.DirectToFieldMapping;
import org.eclipse.persistence.platform.database.DatabasePlatform;
import org.eclipse.persistence.platform.database.SQLServerPlatform;
import org.eclipse.persistence.queries.DeleteAllQuery;
import org.eclipse.persistence.queries.ModifyAllQuery;
import org.eclipse.persistence.queries.SQLCall;
import org.eclipse.persistence.queries.UpdateAllQuery;
import org.eclipse.persistence.sessions.DatabaseLogin;
import org.eclipse.persistence.sessions.DatabaseRecord;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests that DeleteAllQuery and UpdateAllQuery keep their WHERE clause, whatever the names of the tables and columns are.
 */
public class ModifyAllWhereClauseTest {

    @ParameterizedTest
    @ValueSource(strings = {"Items", "Owner's Items", "Items (Prior", "Items) Prior", "Items]] Prior", "A \"B", "A `B", "A WHERE B"})
    public void testNamesInBrackets(String name) {
        SQLServerPlatform platform = new SQLServerPlatform();
        platform.setStartDelimiter("[");
        platform.setEndDelimiter("]");
        assertWhereClauses(platform, name, "[" + name + "]");
    }

    @ParameterizedTest
    @ValueSource(strings = {"Items", "Owner's Items", "Items (Prior", "Items) Prior", "A [B", "A `B", "A WHERE B"})
    public void testNamesInQuotes(String name) {
        assertWhereClauses(new DatabasePlatform(), name, "\"" + name + "\"");
    }

    private static void assertWhereClauses(DatabasePlatform platform, String name, String delimited) {
        // The WHERE clause of the SELECT is used for the only table.
        assertSQL(List.of("DELETE FROM " + delimited + " WHERE (" + delimited + " = ?)"),
                platform, name, false, new DeleteAllQuery(Item.class, new ExpressionBuilder().get("name").equal("x")));
        assertSQL(List.of("UPDATE " + delimited + " SET " + delimited + " = ? WHERE (" + delimited + " = ?)"),
                platform, name, false, update(new ExpressionBuilder().get("name").equal("x"), "y"));
        // The SELECT is used in EXISTS, and the key is compared after its WHERE clause.
        String exists = " WHERE EXISTS(SELECT t0.ID FROM " + delimited + " t0, DETAIL t1 WHERE ((t0." + delimited + " = ?) AND (t1.ID = t0.ID)) AND ";
        assertSQL(List.of("UPDATE " + delimited + " SET " + delimited + " = ?" + exists + "t0.ID = " + delimited + ".ID)"),
                platform, name, true, update(new ExpressionBuilder().get("name").equal("x"), "y"));
        // The value is selected too.
        ExpressionBuilder builder = new ExpressionBuilder();
        assertSQL(List.of("UPDATE " + delimited + " SET " + delimited + " = (SELECT t1.TEXT FROM " + delimited
                        + " t0, DETAIL t1 WHERE (t1.ID = t0.ID) AND t0.ID = " + delimited + ".ID)" + exists + "t0.ID = " + delimited + ".ID)"),
                platform, name, true, update(builder.get("name").equal("x"), builder.get("text")));
    }

    /** A query without criteria has no WHERE clause. */
    @Test
    public void testNoCriteria() {
        assertSQL(List.of("DELETE FROM \"Owner's Items\""), new DatabasePlatform(), "Owner's Items", false, new DeleteAllQuery(Item.class));
        assertSQL(List.of("UPDATE \"Owner's Items\" SET \"Owner's Items\" = ?"), new DatabasePlatform(), "Owner's Items", false, update(null, "y"));
    }

    @Test
    public void testUnknownPositionIsRejected() {
        String sql = "SELECT ID FROM A WHERE (ID = 1)";
        assertTrue(new SQLSelectCallForModifyAll(new SQLCall(sql), sql.indexOf(" WHERE ")).hasWhereClause());
        assertFalse(new SQLSelectCallForModifyAll(new SQLCall("SELECT ID FROM A"), SQLSelectCallForModifyAll.NO_WHERE_CLAUSE).hasWhereClause());
        for (int index : new int[] {-2, 0, 1, sql.indexOf("WHERE"), sql.length() + 1}) {
            assertThrows(IllegalStateException.class, () -> new SQLSelectCallForModifyAll(new SQLCall(sql), index), "index " + index);
        }
    }

    /** A platform may print the SELECT into its own writer, and add something to it. */
    @ParameterizedTest
    @ValueSource(strings = {"", "/* it's WHERE ( */ "})
    public void testPlatformWithOwnWriter(String prefix) {
        for (Supplier<Writer> writers : List.<Supplier<Writer>>of(StringWriter::new, CharArrayWriter::new)) {
            DatabasePlatform platform = new DatabasePlatform() {
                @Override
                public void printSQLSelectStatement(DatabaseCall call, ExpressionSQLPrinter printer, SQLSelectStatement statement) {
                    Writer original = printer.getWriter();
                    printer.setWriter(writers.get());
                    super.printSQLSelectStatement(call, printer, statement);
                    String sql = printer.getWriter().toString();
                    printer.setWriter(original);
                    printer.printString(prefix + sql);
                }
            };
            assertSQL(List.of("DELETE FROM \"Owner's (\" WHERE (\"Owner's (\" = ?)"),
                    platform, "Owner's (", false, new DeleteAllQuery(Item.class, new ExpressionBuilder().get("name").equal("x")));
            assertSQL(List.of("UPDATE \"Owner's (\" SET \"Owner's (\" = ? WHERE (\"Owner's (\" = ?)"),
                    platform, "Owner's (", false, update(new ExpressionBuilder().get("name").equal("x"), "y"));
            assertSQL(List.of("DELETE FROM \"Owner's (\""), platform, "Owner's (", false, new DeleteAllQuery(Item.class));
        }
    }

    /** The query must fail if the platform doesn't print the WHERE clause, or prints it twice. */
    @ParameterizedTest
    @ValueSource(ints = {0, 2})
    public void testWhereClauseNotPrintedOnce(int times) {
        DatabasePlatform platform = new DatabasePlatform() {
            @Override
            public void printSQLSelectStatement(DatabaseCall call, ExpressionSQLPrinter printer, SQLSelectStatement statement) {
                printer.printString("SELECT 1 FROM A");
                for (int i = 0; i < times; i++) {
                    super.printSQLSelectStatement(call, printer, statement);
                }
            }
        };
        String message = assertThrows(QueryException.class, () -> assertSQL(List.of(), platform, "Items", false,
                new DeleteAllQuery(Item.class, new ExpressionBuilder().get("name").equal("x")))).getMessage();
        assertTrue(message.contains("The position of the WHERE clause is not known"), message);
        assertFalse(message.contains("\0"), message);
    }

    /** The position belongs to the call, so printing the statement again, for example in a debugger, doesn't change it. */
    @Test
    public void testPrintingTheStatementAgain() {
        DatabasePlatform platform = new DatabasePlatform();
        platform.setStartDelimiter("<<<");
        platform.setEndDelimiter(">>>");
        DatabaseSessionImpl session = new DatabaseSessionImpl(new DatabaseLogin(platform));
        DatabaseTable table = new DatabaseTable("My Items");
        table.setUseDelimiters(true);
        DatabaseField id = new DatabaseField("ID", table);
        SQLSelectStatement statement = new SQLSelectStatement();
        statement.setWhereClause(new ExpressionBuilder().getField(id).equal(1));
        statement.addTable(table);
        statement.addField(id);
        statement.normalize(session, null);

        SQLSelectCallForModifyAll select = statement.buildCallForModifyAll(session);
        assertFalse(statement.toString().contains("\0"));
        String sql = select.call().getSQLString();
        assertEquals(sql, ((SQLCall) statement.buildCall(session)).getSQLString());
        assertEquals(sql.indexOf(" WHERE "), select.whereIndex());
        assertTrue(select.hasWhereClause());
    }

    /** Statements serialized before these classes declared a serialVersionUID can still be read. */
    @Test
    public void testSerialVersionUIDs() {
        assertEquals(174051038250299770L, ObjectStreamClass.lookup(SQLDeleteAllStatement.class).getSerialVersionUID());
        assertEquals(2080363487848526910L, ObjectStreamClass.lookup(SQLUpdateAllStatement.class).getSerialVersionUID());
    }

    private static UpdateAllQuery update(Expression criteria, Object value) {
        UpdateAllQuery query = new UpdateAllQuery(Item.class, criteria == null ? new ExpressionBuilder() : criteria.getBuilder());
        query.setSelectionCriteria(criteria);
        query.addUpdate("name", value);
        return query;
    }

    /** The name is used for the table and for one of its columns. */
    private static void assertSQL(List<String> expected, DatabasePlatform platform, String name, boolean hasSecondTable, ModifyAllQuery query) {
        DatabaseTable table = new DatabaseTable(name);
        table.setUseDelimiters(true);
        DatabaseField column = new DatabaseField(name, table);
        column.setUseDelimiters(true);
        RelationalDescriptor descriptor = new RelationalDescriptor();
        descriptor.setJavaClass(Item.class);
        descriptor.addTable(table);
        descriptor.addPrimaryKeyField(new DatabaseField("ID", table));
        descriptor.addDirectMapping("id", "ID");
        DirectToFieldMapping nameMapping = new DirectToFieldMapping();
        nameMapping.setAttributeName("name");
        nameMapping.setField(column);
        descriptor.addMapping(nameMapping);
        if (hasSecondTable) {
            descriptor.addTableName("DETAIL");
            descriptor.addDirectMapping("text", "DETAIL.TEXT");
        }
        DatabaseSessionImpl session = new DatabaseSessionImpl(new DatabaseLogin(platform));
        session.dontLogMessages();
        session.addDescriptor(descriptor);
        session.initializeDescriptors();
        query.prepareCall(session, new DatabaseRecord());
        DatasourceCallQueryMechanism mechanism = (DatasourceCallQueryMechanism) query.getQueryMechanism();
        List<String> actual = new ArrayList<>();
        for (Object call : mechanism.hasMultipleCalls() ? mechanism.getCalls() : List.of(mechanism.getCall())) {
            String sql = ((SQLCall) call).getSQLString();
            actual.add(sql);
            assertEquals(sql.chars().filter(c -> c == '?').count(), ((SQLCall) call).getParameters().size(), sql);
        }
        assertEquals(expected, actual);
    }

    public static class Item {
        public int id;
        public String name;
        public String text;
    }
}
