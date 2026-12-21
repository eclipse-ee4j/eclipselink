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
import org.eclipse.persistence.expressions.ExpressionBuilder;
import org.eclipse.persistence.internal.databaseaccess.DatabasePlatform;
import org.eclipse.persistence.internal.sessions.AbstractRecord;
import org.eclipse.persistence.internal.sessions.DatabaseSessionImpl;
import org.eclipse.persistence.mappings.OneToOneMapping;
import org.eclipse.persistence.queries.DeleteAllQuery;
import org.eclipse.persistence.logging.SessionLog;
import org.eclipse.persistence.queries.SQLCall;
import org.eclipse.persistence.sessions.DatabaseLogin;
import org.eclipse.persistence.testing.framework.TestCase;
import org.eclipse.persistence.testing.framework.TestErrorException;

/**
 * Runs DeleteAllQuery on a class mapped to several tables, and checks the rows left in the database.
 * <p>
 * The cases come from the review of the change that compares the keys of all the tables on Derby and HSQLDB
 * (PR 3210, suggested by Robert Patrick). The cases that need a second schema run only on Derby and HSQLDB.
 */
public class DeleteAllMultipleTablesDatabaseTest extends TestCase {

    enum Case {
        /** The schema is set on the descriptor, and an empty table of the same name exists in the default schema. */
        SCHEMA_ON_DESCRIPTOR,
        /** The schema is set on the platform, and an empty table of the same name exists in the default schema. */
        SCHEMA_ON_PLATFORM,
        /** The schema is set on the descriptor, and the default schema has no table of the same name. */
        SCHEMA_WITHOUT_DEFAULT_TABLE,
        /** The schema is part of the table names in the mapping. */
        SCHEMA_IN_TABLE_NAMES,
        /** Both tables have the same name, in different schemas. */
        SAME_TABLE_NAME("damt_a", "DAMT_A"),
        /** Same as above, but the name of the second table is quoted. */
        SAME_TABLE_NAME_SECOND_QUOTED("damt_a", "\"DAMT_A\""),
        /** Same as above, but the name of the first table is quoted. */
        SAME_TABLE_NAME_FIRST_QUOTED("\"DAMT_A\"", "damt_a"),
        /** Same as above, but both names are quoted, so EclipseLink sees the tables as equal too. */
        SAME_TABLE_NAME_BOTH_QUOTED("\"DAMT_A\"", "\"DAMT_A\""),
        /** The names are equal only after conversion to upper case. */
        SAME_TABLE_NAME_IN_UPPER_CASE("damt_stra\u00dfe", "DAMT_STRASSE"),
        /** The first table has the name of a table alias, and the second has a column named as the key of the first. */
        TABLE_NAMED_AS_ALIAS("\"T0\"", "DAMT_B"),
        /** Same as above, but no object matches the criteria, so all the rows are kept. */
        TABLE_NAMED_AS_ALIAS_WITHOUT_MATCH("\"T0\"", "DAMT_B"),
        /** Joined inheritance, where the middle class references another class mapped to the table of the leaf class. */
        INHERITANCE;

        /** Names of the first table in the default schema, and of the second in the other schema. */
        private final String defaultSchemaTable;
        private final String otherSchemaTable;

        Case() {
            this(null, null);
        }

        Case(String defaultSchemaTable, String otherSchemaTable) {
            this.defaultSchemaTable = defaultSchemaTable;
            this.otherSchemaTable = otherSchemaTable;
        }

        private boolean isInTwoSchemas() {
            return defaultSchemaTable != null;
        }

        private boolean isTableNamedAsAlias() {
            return this == TABLE_NAMED_AS_ALIAS || this == TABLE_NAMED_AS_ALIAS_WITHOUT_MATCH;
        }
    }

    private static final String SCHEMA = "DAMT_S";

    private final Case testCase;
    private DatabaseSessionImpl session;
    private final List<String> tables = new ArrayList<>();

    public DeleteAllMultipleTablesDatabaseTest(Case testCase) {
        this.testCase = testCase;
        setName(getClass().getSimpleName() + " " + testCase);
        setDescription("DeleteAllQuery on a class mapped to several tables deletes only the matching rows");
    }

    public static Vector<DeleteAllMultipleTablesDatabaseTest> buildTests() {
        Vector<DeleteAllMultipleTablesDatabaseTest> tests = new Vector<>();
        for (Case testCase : Case.values()) {
            tests.add(new DeleteAllMultipleTablesDatabaseTest(testCase));
        }
        return tests;
    }

    @Override
    protected void setup() {
        DatabaseLogin login = (DatabaseLogin) getSession().getLogin().clone();
        DatabasePlatform platform = login.getPlatform();
        boolean usesSchema = testCase != Case.INHERITANCE;
        if (usesSchema && !platform.isDerby() && !platform.isHSQL()) {
            throwWarning("Creating a schema is tested only on Derby and HSQLDB.");
        }
        if (testCase == Case.SCHEMA_ON_PLATFORM) {
            login.setTableQualifier(SCHEMA);
        }
        session = new DatabaseSessionImpl(login);
        session.setSessionLog(getSession().getSessionLog());
        if (testCase == Case.INHERITANCE) {
            addInheritanceDescriptors();
        } else {
            session.addDescriptor(buildItemDescriptor());
        }
        session.login();
        if (usesSchema) {
            dropSchema();
            session.executeNonSelectingSQL(platform.isHSQL() ? "CREATE SCHEMA " + SCHEMA + " AUTHORIZATION DBA" : "CREATE SCHEMA " + SCHEMA);
            createItemTables();
        } else {
            createInheritanceTables();
        }
    }

    @Override
    public void test() {
        if (testCase == Case.INHERITANCE) {
            session.executeQuery(new DeleteAllQuery(Leaf.class, new ExpressionBuilder().get("label").equal("remove")));
        } else {
            String name = testCase == Case.TABLE_NAMED_AS_ALIAS_WITHOUT_MATCH ? "absent" : "remove";
            session.executeQuery(new DeleteAllQuery(Item.class, new ExpressionBuilder().get("name").equal(name)));
        }
    }

    @Override
    protected void verify() {
        if (testCase == Case.INHERITANCE) {
            for (String table : List.of("DAMT_C", "DAMT_A", "DAMT_B")) {
                assertKeys(List.of(2), table, "ID");
            }
        } else {
            List<Integer> expected = testCase == Case.TABLE_NAMED_AS_ALIAS_WITHOUT_MATCH ? List.of(1, 2, 3, 4, 5, 6) : List.of(2, 4, 6);
            assertKeys(expected, secondaryTable(), secondaryKey());
            assertKeys(expected, primaryTable(), "ID");
        }
    }

    @Override
    public void reset() {
        if (session != null) {
            for (String table : tables.reversed()) {
                dropTable(table);
            }
            tables.clear();
            if (testCase != Case.INHERITANCE) {
                dropSchema();
            }
            session.logout();
            session = null;
        }
    }

    private String primaryTable() {
        return testCase.isInTwoSchemas() ? testCase.defaultSchemaTable : SCHEMA + ".DAMT_A";
    }

    private String secondaryTable() {
        return SCHEMA + "." + (testCase.isInTwoSchemas() ? testCase.otherSchemaTable : "DAMT_B");
    }

    private String secondaryKey() {
        return testCase.isInTwoSchemas() && !testCase.isTableNamedAsAlias() ? "ID" : "A_ID";
    }

    private RelationalDescriptor buildItemDescriptor() {
        boolean qualifiedNames = testCase == Case.SCHEMA_IN_TABLE_NAMES || testCase.isInTwoSchemas();
        String a = qualifiedNames ? primaryTable() : "DAMT_A";
        String b = qualifiedNames ? secondaryTable() : "DAMT_B";
        RelationalDescriptor descriptor = new RelationalDescriptor();
        descriptor.setJavaClass(Item.class);
        descriptor.setTableNames(new Vector<>(List.of(a, b)));
        descriptor.addPrimaryKeyFieldName(a + ".ID");
        descriptor.addDirectMapping("id", a + ".ID");
        descriptor.addDirectMapping("name", a + ".NAME");
        if (secondaryKey().equals("A_ID")) {
            descriptor.addForeignKeyFieldNameForMultipleTable(b + ".A_ID", a + ".ID");
        }
        if (!qualifiedNames && testCase != Case.SCHEMA_ON_PLATFORM) {
            descriptor.setTableQualifier(SCHEMA);
        }
        return descriptor;
    }

    private void createItemTables() {
        createTable(primaryTable(), "ID INTEGER NOT NULL, NAME VARCHAR(12), PRIMARY KEY (ID)");
        createTable(secondaryTable(), secondaryKey() + " INTEGER NOT NULL, PRIMARY KEY (" + secondaryKey() + ")");
        if (testCase == Case.SCHEMA_ON_DESCRIPTOR || testCase == Case.SCHEMA_ON_PLATFORM || testCase == Case.SCHEMA_IN_TABLE_NAMES) {
            // An empty table that a statement missing the schema would read instead.
            createTable("DAMT_B", "A_ID INTEGER NOT NULL, PRIMARY KEY (A_ID)");
        }
        if (testCase.isTableNamedAsAlias()) {
            // Without this column, a wrong reference to the key of the first table fails instead of deleting rows.
            session.executeNonSelectingSQL("ALTER TABLE " + secondaryTable() + " ADD COLUMN ID INTEGER DEFAULT 0");
        }
        for (int i = 1; i <= 6; i++) {
            session.executeNonSelectingSQL("INSERT INTO " + primaryTable() + " (ID, NAME) VALUES (" + i + ", '" + (i % 2 == 1 ? "remove" : "keep") + "')");
            session.executeNonSelectingSQL("INSERT INTO " + secondaryTable() + " (" + secondaryKey() + ") VALUES (" + i + ")");
        }
    }

    private void addInheritanceDescriptors() {
        RelationalDescriptor root = new RelationalDescriptor();
        root.setJavaClass(Root.class);
        root.setTableName("DAMT_A");
        root.addPrimaryKeyFieldName("DAMT_A.ID");
        root.addDirectMapping("id", "DAMT_A.ID");
        root.addDirectMapping("label", "DAMT_A.LABEL");
        root.getInheritancePolicy().setClassIndicatorFieldName("DAMT_A.TY");
        root.getInheritancePolicy().addClassIndicator(Root.class, "A");
        root.getInheritancePolicy().addClassIndicator(Middle.class, "B");
        root.getInheritancePolicy().addClassIndicator(Leaf.class, "C");

        RelationalDescriptor middle = new RelationalDescriptor();
        middle.setJavaClass(Middle.class);
        middle.setTableName("DAMT_B");
        middle.getInheritancePolicy().setParentClass(Root.class);
        middle.addDirectMapping("info", "DAMT_B.INFO");
        OneToOneMapping reference = new OneToOneMapping();
        reference.setAttributeName("reference");
        reference.setReferenceClass(Reference.class);
        reference.dontUseIndirection();
        reference.addForeignKeyFieldName("DAMT_B.REF_ID", "DAMT_C.ID");
        middle.addMapping(reference);
        // Makes the sub-select built for Middle join the table of the referenced object.
        middle.getQueryManager().setAdditionalJoinExpression(new ExpressionBuilder().get("reference").get("flags").equal(1));

        RelationalDescriptor leaf = new RelationalDescriptor();
        leaf.setJavaClass(Leaf.class);
        leaf.setTableName("DAMT_C");
        leaf.getInheritancePolicy().setParentClass(Middle.class);
        leaf.addDirectMapping("flags", "DAMT_C.FLAGS");

        RelationalDescriptor referenced = new RelationalDescriptor();
        referenced.setJavaClass(Reference.class);
        referenced.setTableName("DAMT_C");
        referenced.addPrimaryKeyFieldName("DAMT_C.ID");
        referenced.addDirectMapping("id", "DAMT_C.ID");
        referenced.addDirectMapping("flags", "DAMT_C.FLAGS");

        session.addDescriptors(List.of(root, middle, leaf, referenced));
    }

    private void createInheritanceTables() {
        createTable("DAMT_A", "ID INTEGER NOT NULL, TY VARCHAR(2), LABEL VARCHAR(12), PRIMARY KEY (ID)");
        createTable("DAMT_B", "ID INTEGER NOT NULL, INFO VARCHAR(8), REF_ID INTEGER, PRIMARY KEY (ID)");
        createTable("DAMT_C", "ID INTEGER NOT NULL, FLAGS INTEGER, PRIMARY KEY (ID)");
        // Both objects are leaves and reference the leaf 2, the only one with FLAGS = 1.
        for (String row : List.of("DAMT_A VALUES (1, 'C', 'remove')", "DAMT_A VALUES (2, 'C', 'keep')",
                "DAMT_B VALUES (1, 'one', 2)", "DAMT_B VALUES (2, 'two', 2)",
                "DAMT_C VALUES (1, 0)", "DAMT_C VALUES (2, 1)")) {
            session.executeNonSelectingSQL("INSERT INTO " + row);
        }
    }

    private void createTable(String table, String columns) {
        dropTable(table);
        session.executeNonSelectingSQL("CREATE TABLE " + table + " (" + columns + ")");
        tables.add(table);
    }

    private void dropTable(String table) {
        executeIgnoringErrors("DROP TABLE " + table);
    }

    /** Execute the statement without logging the error if the dropped object doesn't exist. */
    private void executeIgnoringErrors(String sql) {
        int logLevel = session.getLogLevel();
        session.setLogLevel(SessionLog.OFF);
        try {
            session.executeNonSelectingSQL(sql);
        } catch (DatabaseException exception) {
            // The object doesn't exist.
        } finally {
            session.setLogLevel(logLevel);
        }
    }

    private void dropSchema() {
        dropTable(primaryTable());
        dropTable(secondaryTable());
        dropTable("DAMT_B");
        executeIgnoringErrors(session.getPlatform().isHSQL() ? "DROP SCHEMA " + SCHEMA + " CASCADE" : "DROP SCHEMA " + SCHEMA + " RESTRICT");
    }

    private void assertKeys(List<Integer> expected, String table, String key) {
        List<Integer> keys = new ArrayList<>();
        for (Object row : session.executeSelectingCall(new SQLCall("SELECT " + key + " FROM " + table + " ORDER BY " + key))) {
            keys.add(((Number) ((AbstractRecord) row).getValues().get(0)).intValue());
        }
        if (!expected.equals(keys)) {
            throw new TestErrorException(testCase + ": " + table + " should keep the rows " + expected + " but has " + keys);
        }
    }

    public static class Item {
        public int id;
        public String name;
    }

    public static class Root {
        public int id;
        public String label;
    }

    public static class Middle extends Root {
        public Reference reference;
        public String info;
    }

    public static class Leaf extends Middle {
        public int flags;
    }

    public static class Reference {
        public int id;
        public int flags;
    }
}
