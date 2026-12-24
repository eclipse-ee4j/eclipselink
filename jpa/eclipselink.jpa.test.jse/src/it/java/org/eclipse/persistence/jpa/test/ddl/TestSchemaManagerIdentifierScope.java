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
// Generated with the assistance of Claude Code (Anthropic)
package org.eclipse.persistence.jpa.test.ddl;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Map;

import jakarta.persistence.Entity;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PersistenceConfiguration;
import jakarta.persistence.PersistenceUnitTransactionType;
import jakarta.persistence.SchemaManager;
import jakarta.persistence.Table;
import jakarta.persistence.TableGenerator;

import org.eclipse.persistence.exceptions.QueryException;
import org.eclipse.persistence.jpa.JpaEntityManagerFactory;
import org.eclipse.persistence.jpa.test.ddl.model.SchemaCreateDropRecord;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.sessions.DatabaseSession;
import org.eclipse.persistence.tools.schemaframework.TableDefinition;
import org.junit.Assert;
import org.junit.Assume;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

/**
 * Schema operations must act only on the tables, indexes and counters of the persistence unit, with each name
 * delimited as it is mapped (Jakarta Persistence 3.2, section 2.15), and keep working on a reused manager.
 * Each test has its own in-memory H2 database, where an undelimited name is upper case, so a delimited mixed or
 * lower case name is another object. (Review of eclipse-ee4j/eclipselink#3239, by Robert Patrick.)
 */
@RunWith(EmfRunner.class)
public class TestSchemaManagerIdentifierScope {

    // Only to find out which database the run is for.
    @Emf(name = "IdentifierScopePlatform", classes = {SchemaCreateDropRecord.class}, createTables = DDLGen.NONE)
    private EntityManagerFactory emf;

    @Entity
    @Table(name = "ORDERS")
    public static class QuotedGeneratorTable {
        @Id
        @GeneratedValue(strategy = GenerationType.TABLE, generator = "quotedTable")
        @TableGenerator(name = "quotedTable", schema = "ACCOUNTING", table = "\"idGen\"", pkColumnName = "SEQ_NAME",
                valueColumnName = "SEQ_COUNT", pkColumnValue = "orders", allocationSize = 1)
        public long id;
    }

    @Entity
    @Table(name = "ORDERS")
    public static class QuotedGeneratorSchema {
        @Id
        @GeneratedValue(strategy = GenerationType.TABLE, generator = "quotedSchema")
        @TableGenerator(name = "quotedSchema", schema = "\"Accounting\"", table = "IDGEN", pkColumnName = "SEQ_NAME",
                valueColumnName = "SEQ_COUNT", pkColumnValue = "orders", allocationSize = 1)
        public long id;
    }

    @Entity
    @Table(name = "\"Order\"", schema = "sales")
    public static class QuotedTableInSchema {
        @Id
        public long id;
    }

    @Entity
    @Table(schema = "\"Mix3239\"", name = "T", indexes = @Index(name = "IDX3239", columnList = "V", unique = true))
    public static class IndexInQuotedSchema {
        @Id
        public long id;
        public int v;
    }

    @Entity
    @Table(name = "ORDERS")
    public static class AccountingOrder {
        @Id
        @GeneratedValue(strategy = GenerationType.TABLE, generator = "accounting")
        @TableGenerator(name = "accounting", schema = "ACCOUNTING", table = "IDS", pkColumnValue = "orders", allocationSize = 1)
        public long id;
    }

    @Entity
    @Table(name = "ORDERS")
    public static class IndexedGeneratorTable {
        @Id
        @GeneratedValue(strategy = GenerationType.TABLE, generator = "indexed")
        @TableGenerator(name = "indexed", schema = "ACCOUNTING", table = "IDS", pkColumnValue = "orders", allocationSize = 1,
                indexes = @Index(name = "IDX3239", columnList = "SEQ_COUNT"))
        public long id;
    }

    @Entity
    @Table(schema = "\"Mix3239\"", name = "orders")
    public static class PlainTableInQuotedSchema {
        @Id
        public long id;
    }

    @Entity
    @Table(schema = "\"SALES\"", name = "Orders")
    public static class PlainTableInUpperCaseSchema {
        @Id
        public long id;
    }

    @Entity
    @Table(name = "BILLS")
    public static class BillingBill {
        @Id
        @GeneratedValue(strategy = GenerationType.TABLE, generator = "billing")
        @TableGenerator(name = "billing", schema = "BILLING", table = "IDS", pkColumnValue = "bills", allocationSize = 1)
        public long id;
    }

    @Entity
    @Table(name = "R3239_PARENT")
    public static class Parent {
        @Id
        public long id;
    }

    @Entity
    @Table(name = "R3239_CHILD")
    public static class Child {
        @Id
        public long id;
        @ManyToOne
        @JoinColumn(name = "PARENT_ID")
        public Parent parent;
    }

    @Before
    public void onlyOnH2() {
        Assume.assumeTrue("Each test uses an in-memory H2 database",
                ((JpaEntityManagerFactory) emf).getDatabaseSession().getPlatform().isH2());
    }

    // drop(true) of ACCOUNTING."idGen" must not drop ACCOUNTING.IDGEN.
    @Test
    public void dropKeepsNamesakeOfDelimitedGeneratorTable() throws Exception {
        try (Database db = new Database()) {
            db.execute("CREATE SCHEMA ACCOUNTING",
                    "CREATE TABLE ACCOUNTING.\"idGen\" (SEQ_NAME VARCHAR(50) PRIMARY KEY, SEQ_COUNT BIGINT)",
                    "INSERT INTO ACCOUNTING.\"idGen\" VALUES ('orders', 12)",
                    "CREATE TABLE ACCOUNTING.IDGEN (ID INT PRIMARY KEY)", "INSERT INTO ACCOUNTING.IDGEN VALUES (712)",
                    "CREATE TABLE ORDERS (ID BIGINT PRIMARY KEY)");
            try (EntityManagerFactory factory = db.factory(QuotedGeneratorTable.class)) {
                factory.getSchemaManager().drop(true);
            }
            Assert.assertEquals("drop(true) must keep ACCOUNTING.IDGEN", 712, db.single("SELECT ID FROM ACCOUNTING.IDGEN"));
        }
    }

    // drop(true) of "Accounting".IDGEN must not drop ACCOUNTING.IDGEN.
    @Test
    public void dropKeepsNamesakeOfGeneratorTableInDelimitedSchema() throws Exception {
        try (Database db = new Database()) {
            db.execute("CREATE SCHEMA ACCOUNTING", "CREATE SCHEMA \"Accounting\"",
                    "CREATE TABLE \"Accounting\".IDGEN (SEQ_NAME VARCHAR(50) PRIMARY KEY, SEQ_COUNT BIGINT)",
                    "INSERT INTO \"Accounting\".IDGEN VALUES ('orders', 12)",
                    "CREATE TABLE ACCOUNTING.IDGEN (ID INT PRIMARY KEY)", "INSERT INTO ACCOUNTING.IDGEN VALUES (712)",
                    "CREATE TABLE ORDERS (ID BIGINT PRIMARY KEY)");
            try (EntityManagerFactory factory = db.factory(QuotedGeneratorSchema.class)) {
                factory.getSchemaManager().drop(true);
            }
            Assert.assertEquals("drop(true) must keep ACCOUNTING.IDGEN", 712, db.single("SELECT ID FROM ACCOUNTING.IDGEN"));
        }
    }

    // A delimited table name does not delimit its undelimited schema: sales."Order" is SALES."Order", not "sales"."Order".
    @Test
    public void delimitedTableKeepsItsSchemaUndelimited() throws Exception {
        try (Database db = new Database()) {
            db.execute("CREATE SCHEMA sales", "CREATE SCHEMA \"sales\"",
                    "CREATE TABLE sales.\"Order\" (ID BIGINT PRIMARY KEY)", "CREATE TABLE \"sales\".\"Order\" (ID BIGINT PRIMARY KEY)",
                    "INSERT INTO \"sales\".\"Order\" VALUES (712)");
            try (EntityManagerFactory factory = db.factory(QuotedTableInSchema.class)) {
                factory.getSchemaManager().drop(true);
            }
            Assert.assertEquals("drop(true) must keep \"sales\".\"Order\"", 712, db.single("SELECT ID FROM \"sales\".\"Order\""));
            Assert.assertEquals("drop(true) must drop SALES.\"Order\"", 0,
                    db.single("SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_SCHEMA = 'SALES' AND TABLE_NAME = 'Order'"));
        }
    }

    // drop(false) drops the index of "Mix3239".T and keeps the one of MIX3239.T.
    @Test
    public void dropKeepsIndexOfNamesakeTable() throws Exception {
        try (Database db = new Database()) {
            db.execute("CREATE SCHEMA MIX3239", "CREATE SCHEMA \"Mix3239\"",
                    "CREATE TABLE MIX3239.T (ID BIGINT PRIMARY KEY, V INT)", "CREATE TABLE \"Mix3239\".T (ID BIGINT PRIMARY KEY, V INT)",
                    "CREATE UNIQUE INDEX MIX3239.IDX3239 ON MIX3239.T(V)", "CREATE UNIQUE INDEX \"Mix3239\".IDX3239 ON \"Mix3239\".T(V)");
            try (EntityManagerFactory factory = db.factory(IndexInQuotedSchema.class)) {
                factory.getSchemaManager().drop(false);
            }
            Assert.assertEquals("drop(false) must keep the index of MIX3239.T", 1, db.indexes("MIX3239"));
            Assert.assertEquals("drop(false) must drop \"Mix3239\".T", 0,
                    db.single("SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_SCHEMA = 'Mix3239'"));
        }
    }

    // create(false) creates "Mix3239".T with its index, and leaves MIX3239.T alone.
    @Test
    public void createAddsIndexToMappedTableOnly() throws Exception {
        try (Database db = new Database()) {
            db.execute("CREATE SCHEMA MIX3239", "CREATE SCHEMA \"Mix3239\"", "CREATE TABLE MIX3239.T (ID BIGINT PRIMARY KEY, V INT)");
            try (EntityManagerFactory factory = db.factory(IndexInQuotedSchema.class)) {
                factory.getSchemaManager().create(false);
            }
            Assert.assertEquals("create(false) must not index MIX3239.T", 0, db.indexes("MIX3239"));
            Assert.assertEquals("create(false) must index \"Mix3239\".T", 1, db.indexes("Mix3239"));
        }
    }

    // Two generator tables of the same name in different schemas: drop(true) removes the counters of both.
    @Test
    public void dropRemovesGeneratorTablesOfTheSameNameInEachSchema() throws Exception {
        try (Database db = new Database()) {
            db.execute("CREATE SCHEMA ACCOUNTING", "CREATE SCHEMA BILLING");
            try (EntityManagerFactory factory = db.factory(AccountingOrder.class, BillingBill.class)) {
                factory.getSchemaManager().create(true);
                Assert.assertEquals(2, db.counters());
                factory.getSchemaManager().drop(true);
                Assert.assertEquals("drop(true) must remove the counters of both generators", 0, db.counters());
            }
        }
    }

    // truncate() after create(true) on the same manager empties a table that another one references.
    @Test
    public void truncateAfterCreateOnTheSameManager() throws Exception {
        try (Database db = new Database(); EntityManagerFactory factory = db.factory(Parent.class, Child.class)) {
            SchemaManager manager = factory.getSchemaManager();
            manager.create(true);
            String foreignKeys = "SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLE_CONSTRAINTS "
                    + "WHERE TABLE_NAME = 'R3239_CHILD' AND CONSTRAINT_TYPE = 'FOREIGN KEY'";
            Assert.assertEquals(1, db.single(foreignKeys));
            db.execute("INSERT INTO R3239_PARENT VALUES (1)", "INSERT INTO R3239_CHILD (ID, PARENT_ID) VALUES (2, 1)");

            manager.truncate();

            Assert.assertEquals("the foreign key must be created again", 1, db.single(foreignKeys));
            Assert.assertEquals(0, db.single("SELECT COUNT(*) FROM R3239_CHILD"));
            Assert.assertEquals("the referenced table must be emptied too", 0, db.single("SELECT COUNT(*) FROM R3239_PARENT"));
        }
    }

    // A generator's own schema wins over the default schema of the persistence unit: SM3089_GEN.IDS is not its table.
    @Test
    public void dropUsesTheSchemaOfTheGeneratorAndNotTheDefaultSchema() throws Exception {
        for (boolean dropSchemas : new boolean[] {false, true}) {
            try (Database db = new Database()) {
                db.execute("CREATE SCHEMA ACCOUNTING", "CREATE SCHEMA SM3089_GEN");
                db.counterTable("ACCOUNTING.IDS", 12);
                db.counterTable("SM3089_GEN.IDS", 712);
                try (EntityManagerFactory factory = db.factory("META-INF/generator-schema-defaults.xml", AccountingOrder.class)) {
                    factory.getSchemaManager().drop(dropSchemas);
                    factory.getSchemaManager().drop(dropSchemas);
                }
                Assert.assertEquals("drop(" + dropSchemas + ") must keep SM3089_GEN.IDS", 712, db.single("SELECT SEQ_COUNT FROM SM3089_GEN.IDS"));
                assertDeclaredCounterDropped(db, "ACCOUNTING", "IDS", dropSchemas);
            }
        }
    }

    // The namesake has the structure of a generator table and a counter of the same name.
    @Test
    public void dropKeepsCounterInNamesakeOfDelimitedGeneratorTable() throws Exception {
        for (boolean dropSchemas : new boolean[] {false, true}) {
            try (Database db = new Database()) {
                db.execute("CREATE SCHEMA ACCOUNTING");
                db.counterTable("ACCOUNTING.\"idGen\"", 12);
                db.counterTable("ACCOUNTING.IDGEN", 712);
                try (EntityManagerFactory factory = db.factory(QuotedGeneratorTable.class)) {
                    factory.getSchemaManager().drop(dropSchemas);
                    factory.getSchemaManager().drop(dropSchemas);
                }
                Assert.assertEquals("drop(" + dropSchemas + ") must keep the counter", 712, db.single("SELECT SEQ_COUNT FROM ACCOUNTING.IDGEN"));
                assertDeclaredCounterDropped(db, "ACCOUNTING", "idGen", dropSchemas);
            }
        }
    }

    @Test
    public void dropKeepsCounterInNamesakeOfDelimitedGeneratorSchema() throws Exception {
        for (boolean dropSchemas : new boolean[] {false, true}) {
            try (Database db = new Database()) {
                db.execute("CREATE SCHEMA ACCOUNTING", "CREATE SCHEMA \"Accounting\"");
                db.counterTable("\"Accounting\".IDGEN", 12);
                db.counterTable("ACCOUNTING.IDGEN", 712);
                try (EntityManagerFactory factory = db.factory(QuotedGeneratorSchema.class)) {
                    factory.getSchemaManager().drop(dropSchemas);
                    factory.getSchemaManager().drop(dropSchemas);
                }
                Assert.assertEquals("drop(" + dropSchemas + ") must keep the counter", 712, db.single("SELECT SEQ_COUNT FROM ACCOUNTING.IDGEN"));
                assertDeclaredCounterDropped(db, "Accounting", "IDGEN", dropSchemas);
                Assert.assertEquals("only drop(true) drops the schema", dropSchemas ? 0 : 1, db.schemas("Accounting"));
            }
        }
    }

    // drop(true) drops the empty schema "Accounting", and not the empty schema ACCOUNTING.
    @Test
    public void dropKeepsEmptyNamesakeOfDelimitedGeneratorSchema() throws Exception {
        try (Database db = new Database()) {
            db.execute("CREATE SCHEMA ACCOUNTING", "CREATE SCHEMA \"Accounting\"");
            db.counterTable("\"Accounting\".IDGEN", 12);
            try (EntityManagerFactory factory = db.factory(QuotedGeneratorSchema.class)) {
                factory.getSchemaManager().drop(true);
            }
            Assert.assertEquals("drop(true) must keep ACCOUNTING", 1, db.schemas("ACCOUNTING"));
            Assert.assertEquals("drop(true) must drop \"Accounting\"", 0, db.schemas("Accounting"));
        }
    }

    // The generator SQL still ignores delimiters and prefers the default schema (issue 3263). Whatever table it uses,
    // create, persist and drop must keep working one after the other, and ids must stay unique.
    @Test
    public void generatorsKeepWorkingThroughCreateAndDrop() throws Exception {
        for (Class<?> type : new Class<?>[] {QuotedGeneratorTable.class, QuotedGeneratorSchema.class, AccountingOrder.class}) {
            try (Database db = new Database()) {
                db.execute("CREATE SCHEMA ACCOUNTING", "CREATE SCHEMA SM3089_GEN");
                try (EntityManagerFactory factory = type == AccountingOrder.class
                        ? db.factory("META-INF/generator-schema-defaults.xml", type) : db.factory(type)) {
                    for (int round = 0; round < 2; round++) {
                        factory.getSchemaManager().create(false);
                        factory.runInTransaction(em -> {
                            em.persist(newInstance(type));
                            em.persist(newInstance(type));
                        });
                        Assert.assertEquals(Long.valueOf(2), factory.callInTransaction(em ->
                                em.createQuery("SELECT COUNT(e) FROM " + factory.getMetamodel().entity(type).getName() + " e", Long.class)
                                        .getSingleResult()));
                        factory.getSchemaManager().drop(false);
                    }
                }
            }
        }
    }

    // A delimited schema does not delimit the undelimited table name: "Mix3239".orders is "Mix3239".ORDERS.
    @Test
    public void delimitedSchemaKeepsItsTableUndelimited() throws Exception {
        for (boolean schemas : new boolean[] {false, true}) {
            try (Database db = new Database()) {
                db.execute("CREATE SCHEMA \"Mix3239\"", "CREATE TABLE \"Mix3239\".\"orders\" (ID BIGINT PRIMARY KEY)",
                        "INSERT INTO \"Mix3239\".\"orders\" VALUES (712)");
                try (EntityManagerFactory factory = db.factory(PlainTableInQuotedSchema.class)) {
                    factory.getSchemaManager().create(schemas);
                    Assert.assertEquals("create(" + schemas + ") must create \"Mix3239\".ORDERS", 1, db.tables("Mix3239", "ORDERS"));
                    factory.getSchemaManager().drop(schemas);
                    factory.getSchemaManager().drop(schemas);
                }
                Assert.assertEquals("\"Mix3239\".\"orders\" must keep its row", 712, db.single("SELECT ID FROM \"Mix3239\".\"orders\""));
                Assert.assertEquals("drop(" + schemas + ") must drop \"Mix3239\".ORDERS", 0, db.tables("Mix3239", "ORDERS"));
            }
        }
    }

    // "SALES" is stored the same with and without delimiters. DDL always reached it and wrote "Orders" as the queries
    // read it, so such a mapping must keep working.
    @Test
    public void tableInDelimitedSchemaOfTheStoredCaseWorksAsBefore() throws Exception {
        for (boolean schemas : new boolean[] {false, true}) {
            try (Database db = new Database()) {
                db.execute("CREATE SCHEMA SALES", "CREATE TABLE SALES.ORDERS (ID BIGINT PRIMARY KEY)", "INSERT INTO SALES.ORDERS VALUES (712)");
                try (EntityManagerFactory factory = db.factory(PlainTableInUpperCaseSchema.class)) {
                    for (int round = 0; round < 2; round++) {
                        factory.getSchemaManager().create(schemas);
                        factory.runInTransaction(em -> em.persist(new PlainTableInUpperCaseSchema()));
                        Assert.assertEquals(1, db.single("SELECT COUNT(*) FROM SALES.\"Orders\""));
                        factory.getSchemaManager().drop(schemas);
                        Assert.assertEquals(0, db.tables("SALES", "Orders"));
                    }
                }
                Assert.assertEquals("SALES.ORDERS must keep its row", 712, db.single("SELECT ID FROM SALES.ORDERS"));
            }
        }
    }

    @Test
    public void ddlGenerationInDelimitedSchemaOfTheStoredCaseWorksAsBefore() throws Exception {
        for (String action : new String[] {"create-tables", "drop-and-create-tables", "create-or-extend-tables"}) {
            try (Database db = new Database()) {
                db.execute("CREATE SCHEMA SALES");
                for (int deployment = 0; deployment < 2; deployment++) {
                    try (EntityManagerFactory factory = db.factory(null, Map.of("eclipselink.ddl-generation", action),
                            PlainTableInUpperCaseSchema.class)) {
                        PlainTableInUpperCaseSchema entity = new PlainTableInUpperCaseSchema();
                        entity.id = action.startsWith("drop") ? 0 : deployment;
                        factory.runInTransaction(em -> em.persist(entity));
                    }
                }
                Assert.assertEquals(action, action.startsWith("drop") ? 1 : 2, db.single("SELECT COUNT(*) FROM SALES.\"Orders\""));
            }
        }
    }

    // The mapped table does not exist, but another table in its schema has an index of the mapped name.
    @Test
    public void dropKeepsIndexOfAnotherTableInTheSchema() throws Exception {
        for (boolean dropSchemas : new boolean[] {false, true}) {
            try (Database db = new Database()) {
                db.execute("CREATE SCHEMA \"Mix3239\"", "CREATE TABLE \"Mix3239\".OTHER (V INT)",
                        "CREATE UNIQUE INDEX \"Mix3239\".IDX3239 ON \"Mix3239\".OTHER(V)");
                try (EntityManagerFactory factory = db.factory(IndexInQuotedSchema.class)) {
                    factory.getSchemaManager().drop(dropSchemas);
                }
                Assert.assertEquals("drop(" + dropSchemas + ") must keep the index of OTHER", 1, db.indexes("Mix3239"));
            }
        }
    }

    // drop(false) only deletes the generator's row, so the table keeps its index. drop(true) without the table must
    // not drop the index of another one.
    @Test
    public void dropKeepsIndexesOfGeneratorTableAndItsNeighbours() throws Exception {
        try (Database db = new Database()) {
            db.execute("CREATE SCHEMA ACCOUNTING");
            db.counterTable("ACCOUNTING.IDS", 12);
            db.execute("CREATE INDEX ACCOUNTING.IDX3239 ON ACCOUNTING.IDS(SEQ_COUNT)");
            try (EntityManagerFactory factory = db.factory(IndexedGeneratorTable.class)) {
                factory.getSchemaManager().drop(false);
                Assert.assertEquals("drop(false) must keep the index of the generator table", 1, db.indexes("ACCOUNTING"));
                db.execute("DROP TABLE ACCOUNTING.IDS", "CREATE TABLE ACCOUNTING.OTHER (V INT)",
                        "CREATE INDEX ACCOUNTING.IDX3239 ON ACCOUNTING.OTHER(V)");
                factory.getSchemaManager().drop(true);
                Assert.assertEquals("drop(true) must keep the index of OTHER", 1, db.indexes("ACCOUNTING"));
            }
        }
    }

    // The restriction on native SQL is for the application, not for the statements of the schema manager.
    @Test
    public void schemaOperationsWorkWithNativeQueriesDisabled() throws Exception {
        try (Database db = new Database()) {
            db.execute("CREATE SCHEMA \"Mix3239\"");
            try (EntityManagerFactory factory = db.factory(null, Map.of("eclipselink.jdbc.allow-native-sql-queries", "false"),
                    IndexInQuotedSchema.class)) {
                factory.getSchemaManager().create(true);
                Assert.assertEquals(1, db.indexes("Mix3239"));
                DatabaseSession session = ((JpaEntityManagerFactory) factory).getDatabaseSession();
                TableDefinition table = new TableDefinition();
                table.setName("T");
                table.setQualifier("\"Mix3239\"");
                Assert.assertTrue("the existing table must be found",
                        new org.eclipse.persistence.tools.schemaframework.SchemaManager(session).checkTableExists(table));
                factory.getSchemaManager().truncate();
                factory.getSchemaManager().drop(true);
                Assert.assertEquals(0, db.schemas("Mix3239"));
                QueryException refused = Assert.assertThrows(QueryException.class, () -> session.executeSQL("SELECT 1"));
                Assert.assertEquals(QueryException.NATIVE_SQL_QUERIES_ARE_DISABLED, refused.getErrorCode());
            }
        }
    }

    private static Object newInstance(Class<?> type) {
        try {
            return type.getConstructor().newInstance();
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError(failure);
        }
    }

    // drop(true) drops the generator table the mapping declares, drop(false) only its row.
    private static void assertDeclaredCounterDropped(Database db, String schema, String table, boolean dropSchemas) throws SQLException {
        Assert.assertEquals("drop(" + dropSchemas + "): " + schema + "." + table, dropSchemas ? 0 : 1, db.tables(schema, table));
        if (!dropSchemas) {
            Assert.assertEquals(0, db.single("SELECT COUNT(*) FROM \"" + schema + "\".\"" + table + "\""));
        }
    }

    /** A private in-memory H2 database, discarded when its last connection is closed. */
    private static final class Database implements AutoCloseable {
        private final String url = "jdbc:h2:mem:scope" + System.nanoTime();
        private final Connection connection;

        Database() throws SQLException {
            connection = DriverManager.getConnection(url);
        }

        EntityManagerFactory factory(Class<?>... classes) {
            return factory(null, Map.of(), classes);
        }

        EntityManagerFactory factory(String mappingFile, Class<?>... classes) {
            return factory(mappingFile, Map.of(), classes);
        }

        EntityManagerFactory factory(String mappingFile, Map<String, ?> properties, Class<?>... classes) {
            PersistenceConfiguration configuration = new PersistenceConfiguration("scope" + System.nanoTime())
                    .provider("org.eclipse.persistence.jpa.PersistenceProvider")
                    .transactionType(PersistenceUnitTransactionType.RESOURCE_LOCAL)
                    .property(PersistenceConfiguration.JDBC_URL, url)
                    .property(PersistenceConfiguration.JDBC_DRIVER, "org.h2.Driver")
                    // The connection above has no user. Don't fall back to the user of the test run.
                    .property(PersistenceConfiguration.JDBC_USER, "")
                    .property(PersistenceConfiguration.JDBC_PASSWORD, "")
                    .property("eclipselink.weaving", "false")
                    .property("eclipselink.logging.level", "OFF");
            if (mappingFile != null) {
                configuration.mappingFile(mappingFile);
            }
            properties.forEach(configuration::property);
            for (Class<?> type : classes) {
                configuration.managedClass(type);
            }
            return configuration.createEntityManagerFactory();
        }

        void execute(String... statements) throws SQLException {
            try (Statement statement = connection.createStatement()) {
                for (String sql : statements) {
                    statement.execute(sql);
                }
            }
        }

        int single(String query) throws SQLException {
            try (Statement statement = connection.createStatement(); ResultSet rows = statement.executeQuery(query)) {
                Assert.assertTrue(rows.next());
                int value = rows.getInt(1);
                Assert.assertFalse(rows.next());
                return value;
            }
        }

        void counterTable(String table, int count) throws SQLException {
            execute("CREATE TABLE " + table + " (SEQ_NAME VARCHAR(50) PRIMARY KEY, SEQ_COUNT BIGINT)",
                    "INSERT INTO " + table + " VALUES ('orders', " + count + ")");
        }

        int tables(String schema, String table) throws SQLException {
            return single("SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_SCHEMA = '" + schema
                    + "' AND TABLE_NAME = '" + table + "'");
        }

        int schemas(String schema) throws SQLException {
            return single("SELECT COUNT(*) FROM INFORMATION_SCHEMA.SCHEMATA WHERE SCHEMA_NAME = '" + schema + "'");
        }

        int indexes(String schema) throws SQLException {
            return single("SELECT COUNT(*) FROM INFORMATION_SCHEMA.INDEXES WHERE INDEX_NAME = 'IDX3239' AND INDEX_SCHEMA = '"
                    + schema + "'");
        }

        // The counter rows left in ACCOUNTING.IDS and BILLING.IDS: none if a table was dropped.
        int counters() throws SQLException {
            int total = 0;
            for (String schema : new String[] {"ACCOUNTING", "BILLING"}) {
                if (single("SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_SCHEMA = '" + schema
                        + "' AND TABLE_NAME = 'IDS'") == 1) {
                    total += single("SELECT COUNT(*) FROM " + schema + ".IDS");
                }
            }
            return total;
        }

        @Override
        public void close() throws SQLException {
            connection.close();
        }
    }
}
