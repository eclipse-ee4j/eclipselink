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

import org.eclipse.persistence.jpa.JpaEntityManagerFactory;
import org.eclipse.persistence.jpa.test.ddl.model.SchemaCreateDropRecord;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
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

    /** A private in-memory H2 database, discarded when its last connection is closed. */
    private static final class Database implements AutoCloseable {
        private final String url = "jdbc:h2:mem:scope" + System.nanoTime();
        private final Connection connection;

        Database() throws SQLException {
            connection = DriverManager.getConnection(url);
        }

        EntityManagerFactory factory(Class<?>... classes) {
            PersistenceConfiguration configuration = new PersistenceConfiguration("scope" + System.nanoTime())
                    .provider("org.eclipse.persistence.jpa.PersistenceProvider")
                    .transactionType(PersistenceUnitTransactionType.RESOURCE_LOCAL)
                    .property(PersistenceConfiguration.JDBC_URL, url)
                    .property(PersistenceConfiguration.JDBC_DRIVER, "org.h2.Driver")
                    .property("eclipselink.weaving", "false")
                    .property("eclipselink.logging.level", "OFF");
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
