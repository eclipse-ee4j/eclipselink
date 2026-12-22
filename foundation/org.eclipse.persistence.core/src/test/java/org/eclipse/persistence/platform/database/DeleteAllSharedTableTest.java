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
package org.eclipse.persistence.platform.database;

import java.io.ObjectStreamClass;
import java.math.BigDecimal;
import java.util.List;

import org.eclipse.persistence.descriptors.RelationalDescriptor;
import org.eclipse.persistence.expressions.Expression;
import org.eclipse.persistence.expressions.ExpressionBuilder;
import org.eclipse.persistence.internal.expressions.OuterJoinExpressionHolder;
import org.eclipse.persistence.internal.helper.DatabaseField;
import org.eclipse.persistence.internal.helper.DatabaseTable;
import org.eclipse.persistence.internal.queries.DatasourceCallQueryMechanism;
import org.eclipse.persistence.internal.queries.ExpressionQueryMechanism;
import org.eclipse.persistence.internal.sessions.DatabaseSessionImpl;
import org.eclipse.persistence.mappings.OneToOneMapping;
import org.eclipse.persistence.queries.DatabaseQuery;
import org.eclipse.persistence.queries.DeleteAllQuery;
import org.eclipse.persistence.queries.ModifyAllQuery;
import org.eclipse.persistence.queries.ReadAllQuery;
import org.eclipse.persistence.queries.ReportQuery;
import org.eclipse.persistence.queries.SQLCall;
import org.eclipse.persistence.queries.UpdateAllQuery;
import org.eclipse.persistence.sessions.DatabaseLogin;
import org.eclipse.persistence.sessions.DatabaseRecord;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests that DeleteAllQuery and UpdateAllQuery compare the key of the modified table with the alias
 * of the modified class, if a class referenced in the criteria is mapped to the same table.
 * On Derby, an outer join of such a class makes them use a temporary table.
 * Root is mapped to A and B, Other is mapped to B and D.
 */
public class DeleteAllSharedTableTest {

    @Test
    public void testDeleteAllWithOuterJoin() {
        assertRootAliasIsCompared(new DatabasePlatform(), deleteAll(true));
    }

    /** Derby selects the objects once into a temporary table, instead of running the outer join for each row. */
    @Test
    public void testDeleteAllWithOuterJoinOnDerby() {
        List<String> sql = sql(new DerbyPlatform(), deleteAll(true));
        assertTrue(sql.stream().anyMatch(each -> each.startsWith("INSERT INTO session.TL_A (ID) SELECT ")), sql.toString());
        assertTrue(sql.contains("DELETE FROM B WHERE EXISTS(SELECT ID FROM session.TL_A WHERE ID = B.ID)"), sql.toString());
    }

    @Test
    public void testUpdateAllWithOuterJoinOnDerby() {
        UpdateAllQuery query = new UpdateAllQuery(Root.class, criteria(true));
        query.addUpdate("kind", "x");
        List<String> sql = sql(new DerbyPlatform(), query);
        assertEquals(4, sql.size(), sql.toString());
        assertTrue(sql.get(0).startsWith("DECLARE GLOBAL TEMPORARY TABLE session.TL_B (ID INTEGER) "), sql.toString());
        assertTrue(sql.get(1).startsWith("INSERT INTO session.TL_B (ID) SELECT "), sql.toString());
        assertTrue(sql.get(2).startsWith("UPDATE B SET KIND = "), sql.toString());
        assertTrue(sql.get(2).endsWith(" WHERE EXISTS(SELECT ID FROM session.TL_B WHERE ID = B.ID)"), sql.toString());
        assertEquals("DROP TABLE session.TL_B", sql.get(3));
    }

    /** A value from an outer joined table is selected into the temporary table, which must not shorten it. */
    @Test
    public void testUpdateAllWithValueFromOuterJoinOnDerby() {
        ExpressionBuilder builder = new ExpressionBuilder();
        UpdateAllQuery query = new UpdateAllQuery(Root.class, builder);
        query.setSelectionCriteria(builder.getAllowingNull("other").get("name").isNull());
        query.addUpdate("kind", builder.getAllowingNull("other").get("name"));
        List<String> sql = sql(new DerbyPlatform(), query);
        assertTrue(sql.get(0).contains("session.TL_B (ID INTEGER, KIND VARCHAR(32672))"), sql.toString());
        assertEquals("UPDATE B SET KIND = (SELECT KIND FROM session.TL_B WHERE ID = B.ID)"
                + " WHERE EXISTS(SELECT ID FROM session.TL_B WHERE ID = B.ID)", sql.get(2));
    }

    /** With an inner join the value stays in the update: the temporary table would miss the objects without a referenced one. */
    @Test
    public void testUpdateAllWithValueFromInnerJoinOnDerby() {
        ExpressionBuilder builder = new ExpressionBuilder();
        UpdateAllQuery query = new UpdateAllQuery(Root.class, builder);
        query.setSelectionCriteria(builder.getAllowingNull("other").get("name").isNull());
        // On the same builder get("other") would make the join of the criteria an inner join too.
        query.addUpdate("kind", new ExpressionBuilder().get("other").get("name"));
        List<String> sql = sql(new DerbyPlatform(), query);
        assertTrue(sql.get(1).startsWith("INSERT INTO session.TL_B (ID) SELECT "), sql.toString());
        assertTrue(sql.get(2).startsWith("UPDATE B SET KIND = (SELECT t"), sql.toString());
    }

    /** Without a known exact type of the key there is no temporary table. */
    @Test
    public void testExactTempTableTypesOnDerby() {
        DerbyPlatform platform = new DerbyPlatform();
        assertTrue(platform.shouldUseTempStorageForModifyAllWithOuterJoinedSharedTable(List.of(field(Long.class, null), field(String.class, "CHAR(3)"),
                field(String.class, "INTEGER"), field(Integer.class, "DECIMAL(9,2) NOT NULL"))));
        for (DatabaseField field : List.of(field(null, null), field(byte[].class, null), field(BigDecimal.class, null),
                field(String.class, "CLOB"), field(String.class, "CHAR(3) FOR BIT DATA"), field(Integer.class, "DECIMAL"))) {
            assertFalse(platform.shouldUseTempStorageForModifyAllWithOuterJoinedSharedTable(List.of(field)), field.getType() + " " + field.getColumnDefinition());
        }
        DatabaseField decimal = field(BigDecimal.class, null);
        decimal.setPrecision(10);
        decimal.setScale(2);
        assertEquals("DECIMAL(31,2)", platform.buildTempTableFieldDefinition(decimal).getTypeName());
        assertEquals("INTEGER", platform.buildTempTableFieldDefinition(field(String.class, "INTEGER NOT NULL")).getTypeName());
    }

    private static DatabaseField field(Class<?> type, String columnDefinition) {
        DatabaseField field = new DatabaseField("B.F");
        field.setType(type);
        if (columnDefinition != null) {
            field.setColumnDefinition(columnDefinition);
        }
        return field;
    }

    /** A secondary table joined to another secondary table stays nested: the flat form could not refer to it. */
    @Test
    public void testReadAllWithSecondaryTableJoinedToSecondaryTableOnDerby() {
        ReadAllQuery query = new ReadAllQuery(Root.class);
        query.setSelectionCriteria(query.getExpressionBuilder().getAllowingNull("chained").get("label").isNull());
        prepare(new DerbyPlatform(), query);
        String sql = query.getSQLString();
        assertFalse(sql.contains("EXISTS"), sql);
        assertTrue(sql.contains(" LEFT OUTER JOIN ("), sql);
    }

    /** A criteria whose sub-select has an outer join does not use a temporary table on Derby: INSERT ... SELECT fails there. */
    @Test
    public void testDeleteAllWithOuterJoinInSubSelectOnDerby() {
        ExpressionBuilder builder = new ExpressionBuilder();
        ExpressionBuilder subBuilder = new ExpressionBuilder(Root.class);
        ReportQuery subQuery = new ReportQuery(Root.class, subBuilder);
        subQuery.addAttribute("id");
        subQuery.setSelectionCriteria(subBuilder.get("id").equal(builder.get("id"))
                .and(subBuilder.getAllowingNull("other").get("name").isNull()));
        List<String> sql = sql(new DerbyPlatform(), new DeleteAllQuery(Root.class, builder.notExists(subQuery).and(criteria(true))));
        assertTrue(sql.stream().noneMatch(each -> each.contains("TL_")), sql.toString());
    }

    /** Derby joins the tables of an outer joined class one after another, not nested. */
    @Test
    public void testReadAllWithOuterJoinOnDerby() {
        String sql = readSql(new DerbyPlatform());
        assertTrue(sql.contains(" LEFT OUTER JOIN B t0 ON ((t0.ID = t2.OTHER_ID) AND EXISTS (SELECT 1 FROM D t1 WHERE (t1.ID = t0.ID)))"
                + " LEFT OUTER JOIN D t1 ON (t1.ID = t0.ID)"), sql);
    }

    /** A join on a foreign key in a secondary table of the target stays nested: the flat form could not refer to it. */
    @Test
    public void testReadAllWithOuterJoinOnSecondaryTableKeyOnDerby() {
        ReadAllQuery query = new ReadAllQuery(Root.class);
        query.setSelectionCriteria(query.getExpressionBuilder().getAllowingNull("managed").get("name").isNull());
        prepare(new DerbyPlatform(), query);
        String sql = query.getSQLString();
        assertTrue(sql.contains(" LEFT OUTER JOIN (B t0 JOIN D t1 ON (t1.ID = t0.ID)) ON (t1.MANAGER_ID = t2.ID)"), sql);
    }

    @Test
    public void testReadAllWithOuterJoin() {
        String sql = readSql(new DatabasePlatform());
        assertTrue(sql.contains(" LEFT OUTER JOIN (B t0 JOIN D t1 ON (t1.ID = t0.ID)) ON (t0.ID = t2.OTHER_ID)"), sql);
        assertFalse(sql.contains("EXISTS"), sql);
    }

    @Test
    public void testTempTableForDelimitedName() {
        DerbyPlatform platform = new DerbyPlatform();
        assertEquals("session.TL_B", platform.getTempTableForTable(new DatabaseTable("B")).getQualifiedNameDelimited(platform));
        assertEquals("\"SESSION\".\"TL_bq\"", platform.getTempTableForTable(new DatabaseTable("\"bq\"")).getQualifiedNameDelimited(platform));
        DatabaseTable delimited = new DatabaseTable("\"bq\"", "\"", "\"");
        assertEquals("\"SESSION\".\"TL_bq\"", platform.getTempTableForTable(delimited).getQualifiedNameDelimited(platform));
        MySQLPlatform mySQL = new MySQLPlatform();
        assertEquals("`TL_bq`", mySQL.getTempTableForTable(new DatabaseTable("`bq`")).getQualifiedNameDelimited(mySQL));
    }

    @Test
    public void testTempTableForDelimitedNameOnDB2() {
        DB2Platform platform = new DB2Platform();
        assertEquals("session.TL_B", platform.getTempTableForTable(new DatabaseTable("B")).getQualifiedNameDelimited(platform));
        assertEquals("\"SESSION\".\"TL_bq\"", platform.getTempTableForTable(new DatabaseTable("\"bq\"")).getQualifiedNameDelimited(platform));
    }

    @Test
    public void testDeleteAllWithInnerJoin() {
        assertRootAliasIsCompared(new DatabasePlatform(), deleteAll(false));
    }

    @Test
    public void testDeleteAllWithInnerJoinOnDerby() {
        assertRootAliasIsCompared(new DerbyPlatform(), deleteAll(false));
    }

    @Test
    public void testUpdateAllWithOuterJoin() {
        UpdateAllQuery query = new UpdateAllQuery(Root.class, criteria(true));
        query.addUpdate("kind", "x");
        assertRootAliasIsCompared(new DatabasePlatform(), query);
    }

    /** Objects serialized before these classes declared a serialVersionUID can still be read. */
    @Test
    public void testSerialVersionUIDs() {
        assertEquals(-3677952007222288914L, ObjectStreamClass.lookup(OuterJoinExpressionHolder.class).getSerialVersionUID());
        assertEquals(-6879043666594138628L, ObjectStreamClass.lookup(DatasourceCallQueryMechanism.class).getSerialVersionUID());
        assertEquals(-5567657753086799892L, ObjectStreamClass.lookup(ExpressionQueryMechanism.class).getSerialVersionUID());
    }

    /** The alias of B joined with the key of A is the one of Root. */
    private static void assertRootAliasIsCompared(DatabasePlatform platform, ModifyAllQuery query) {
        String sql = sqlForTableB(platform, query);
        String alias = null;
        for (String candidate : List.of("t0", "t1", "t2", "t3")) {
            if (sql.contains("B " + candidate) && sql.contains("(" + candidate + ".ID = " + aliasOfA(sql) + ".ID)")) {
                alias = candidate;
            }
        }
        assertTrue(alias != null && sql.contains(" AND " + alias + ".ID = B.ID"), sql);
    }

    private static String aliasOfA(String sql) {
        int index = sql.indexOf("A t");
        return sql.substring(index + 2, index + 4);
    }

    private static DeleteAllQuery deleteAll(boolean useOuterJoin) {
        return new DeleteAllQuery(Root.class, criteria(useOuterJoin));
    }

    private static Expression criteria(boolean useOuterJoin) {
        ExpressionBuilder builder = new ExpressionBuilder();
        return (useOuterJoin ? builder.getAllowingNull("other") : builder.get("other")).get("name").isNull();
    }

    private static String sqlForTableB(DatabasePlatform platform, ModifyAllQuery query) {
        return sql(platform, query).stream()
                .filter(sql -> sql.startsWith("DELETE FROM B ") || sql.startsWith("UPDATE B "))
                .findFirst().orElseThrow();
    }

    private static String readSql(DatabasePlatform platform) {
        ReadAllQuery query = new ReadAllQuery(Root.class);
        query.setSelectionCriteria(query.getExpressionBuilder().getAllowingNull("other").get("name").isNull());
        prepare(platform, query);
        return query.getSQLString();
    }

    private static DatabaseSessionImpl prepare(DatabasePlatform platform, DatabaseQuery query) {
        DatabaseSessionImpl session = new DatabaseSessionImpl(new DatabaseLogin(platform));
        session.dontLogMessages();
        session.addDescriptor(root());
        session.addDescriptor(other());
        session.addDescriptor(chained());
        session.initializeDescriptors();
        query.prepareCall(session, new DatabaseRecord());
        return session;
    }

    private static List<String> sql(DatabasePlatform platform, ModifyAllQuery query) {
        prepare(platform, query);
        DatasourceCallQueryMechanism mechanism = (DatasourceCallQueryMechanism) query.getQueryMechanism();
        List<?> calls = mechanism.hasMultipleCalls() ? mechanism.getCalls() : List.of(mechanism.getCall());
        return calls.stream().map(call -> ((SQLCall) call).getSQLString()).toList();
    }

    private static RelationalDescriptor root() {
        RelationalDescriptor descriptor = new RelationalDescriptor();
        descriptor.setJavaClass(Root.class);
        descriptor.addTableName("A");
        descriptor.addTableName("B");
        descriptor.addPrimaryKeyFieldName("A.ID");
        descriptor.addDirectMapping("id", "A.ID");
        descriptor.addDirectMapping("kind", "B.KIND");
        OneToOneMapping mapping = new OneToOneMapping();
        mapping.setAttributeName("other");
        mapping.setReferenceClass(Other.class);
        mapping.dontUseIndirection();
        mapping.addForeignKeyFieldName("A.OTHER_ID", "B.ID");
        descriptor.addMapping(mapping);
        OneToOneMapping managed = new OneToOneMapping();
        managed.setAttributeName("managed");
        managed.setReferenceClass(Other.class);
        managed.dontUseIndirection();
        managed.addTargetForeignKeyFieldName("D.MANAGER_ID", "A.ID");
        descriptor.addMapping(managed);
        OneToOneMapping chained = new OneToOneMapping();
        chained.setAttributeName("chained");
        chained.setReferenceClass(Chained.class);
        chained.dontUseIndirection();
        chained.addForeignKeyFieldName("A.CHAINED_ID", "F.ID");
        descriptor.addMapping(chained);
        return descriptor;
    }

    /** G is joined to F, and H is joined to G. */
    private static RelationalDescriptor chained() {
        RelationalDescriptor descriptor = new RelationalDescriptor();
        descriptor.setJavaClass(Chained.class);
        descriptor.addTableName("F");
        descriptor.addTableName("G");
        descriptor.addTableName("H");
        descriptor.addPrimaryKeyFieldName("F.ID");
        descriptor.addDirectMapping("id", "F.ID");
        descriptor.addDirectMapping("label", "H.LABEL");
        descriptor.addForeignKeyFieldNameForMultipleTable("G.F_ID", "F.ID");
        descriptor.addForeignKeyFieldNameForMultipleTable("H.G_KEY", "G.G_KEY");
        return descriptor;
    }

    private static RelationalDescriptor other() {
        RelationalDescriptor descriptor = new RelationalDescriptor();
        descriptor.setJavaClass(Other.class);
        descriptor.addTableName("B");
        descriptor.addTableName("D");
        descriptor.addPrimaryKeyFieldName("B.ID");
        descriptor.addDirectMapping("id", "B.ID");
        descriptor.addDirectMapping("name", "D.NAME");
        return descriptor;
    }

    public static class Root {
        public int id;
        public String kind;
        public Other other;
        public Other managed;
        public Chained chained;
    }

    public static class Chained {
        public int id;
        public String label;
    }

    public static class Other {
        public int id;
        public String name;
    }
}
