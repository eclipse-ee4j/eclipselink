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

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Vector;

import jakarta.persistence.Entity;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.PersistenceConfiguration;
import jakarta.persistence.PersistenceUnitTransactionType;
import jakarta.persistence.SequenceGenerator;
import jakarta.persistence.Table;
import jakarta.persistence.TableGenerator;

import org.eclipse.persistence.jpa.JpaEntityManagerFactory;
import org.eclipse.persistence.jpa.test.ddl.model.SchemaCreateDropRecord;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.sessions.DatabaseLogin;
import org.eclipse.persistence.sessions.DatabaseSession;
import org.junit.After;
import org.junit.Assert;
import org.junit.Assume;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

/**
 * {@link TestSchemaManagerIdentifierScope} for PostgreSQL, where an undelimited name is lower case, and which looks up
 * its catalog before it creates a schema. Uses the schemas "Mix3239" and mix3239, which must not exist before.
 * (Review of eclipse-ee4j/eclipselink#3239, by Robert Patrick.)
 */
@RunWith(EmfRunner.class)
public class TestSchemaManagerPostgreSQLIdentifierScope {

    // Supplies the connection settings; its own tables are never created.
    @Emf(name = "PostgreSQLIdentifierScope", classes = {SchemaCreateDropRecord.class}, createTables = DDLGen.NONE)
    private EntityManagerFactory emf;

    private DatabaseSession session;
    private boolean ownsSchemas;

    @Entity
    @Table(schema = "\"Mix3239\"", name = "ORDERS", indexes = @Index(name = "IDX3239", columnList = "V", unique = true))
    public static class PlainTableInQuotedSchema {
        @Id
        public long id;
        public int v;
    }

    @Entity
    @Table(schema = "\"mix3239\"", name = "ORDERS")
    public static class PlainTableInLowerCaseSchema {
        @Id
        public long id;
    }

    @Entity
    @Table(schema = "mix3239", name = "bills")
    public static class QuotedGenerator {
        @Id
        @GeneratedValue(strategy = GenerationType.TABLE, generator = "quoted")
        @TableGenerator(name = "quoted", schema = "\"Mix3239\"", table = "\"IDS\"", pkColumnValue = "orders", allocationSize = 1)
        public long id;
    }

    @Entity
    @Table(schema = "mix3239", name = "seq_bills")
    public static class SequenceUser {
        @Id
        @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "sequence")
        @SequenceGenerator(name = "sequence", schema = "mix3239", sequenceName = "bill_seq", allocationSize = 1)
        public long id;
    }

    @Before
    public void createSchemas() {
        session = ((JpaEntityManagerFactory) emf).getDatabaseSession();
        Assume.assumeTrue("PostgreSQL only", session.getPlatform().isPostgreSQL());
        Assert.assertEquals("the schemas already exist; refusing to touch them", 0, count("pg_catalog.pg_namespace WHERE nspname IN ('mix3239', 'Mix3239')"));
        ownsSchemas = true;
        execute("CREATE SCHEMA mix3239", "CREATE SCHEMA \"Mix3239\"");
    }

    @After
    public void dropSchemas() {
        if (ownsSchemas) {
            execute("DROP SCHEMA IF EXISTS mix3239 CASCADE", "DROP SCHEMA IF EXISTS \"Mix3239\" CASCADE");
        }
    }

    // "Mix3239".ORDERS is "Mix3239".orders, and not "Mix3239"."ORDERS".
    @Test
    public void delimitedSchemaKeepsItsTableUndelimited() {
        execute("CREATE TABLE \"Mix3239\".\"ORDERS\" (id BIGINT PRIMARY KEY)", "INSERT INTO \"Mix3239\".\"ORDERS\" VALUES (712)");
        for (boolean schemas : new boolean[] {false, true}) {
            try (EntityManagerFactory factory = factory(true, PlainTableInQuotedSchema.class)) {
                factory.getSchemaManager().create(schemas);
                Assert.assertEquals("create must create orders", 0, count("\"Mix3239\".orders"));
                factory.getSchemaManager().drop(schemas);
            }
            Assert.assertEquals("drop must drop orders", 0, count("pg_catalog.pg_tables WHERE schemaname = 'Mix3239' AND tablename = 'orders'"));
            Assert.assertEquals("\"ORDERS\" must keep its row", 1, count("\"Mix3239\".\"ORDERS\" WHERE id = 712"));
        }
    }

    // "mix3239" is stored the same with and without delimiters. DDL always reached it and wrote "ORDERS" as the queries
    // read it, so such a mapping must keep working.
    @Test
    public void tableInDelimitedSchemaOfTheStoredCaseWorksAsBefore() {
        execute("CREATE TABLE mix3239.orders (id BIGINT PRIMARY KEY)", "INSERT INTO mix3239.orders VALUES (712)");
        try (EntityManagerFactory factory = factory(true, PlainTableInLowerCaseSchema.class)) {
            factory.getSchemaManager().create(false);
            factory.runInTransaction(em -> em.persist(new PlainTableInLowerCaseSchema()));
            Assert.assertEquals(1, count("mix3239.\"ORDERS\""));
            factory.getSchemaManager().drop(false);
        }
        Assert.assertEquals(0, count("pg_catalog.pg_tables WHERE schemaname = 'mix3239' AND tablename = 'ORDERS'"));
        Assert.assertEquals("orders must keep its row", 1, count("mix3239.orders WHERE id = 712"));
    }

    @Test
    public void dropKeepsIndexOfAnotherTableInTheSchema() {
        execute("CREATE TABLE \"Mix3239\".other (v INT)", "CREATE UNIQUE INDEX idx3239 ON \"Mix3239\".other(v)");
        try (EntityManagerFactory factory = factory(true, PlainTableInQuotedSchema.class)) {
            factory.getSchemaManager().drop(false);
            factory.getSchemaManager().drop(true);
        }
        Assert.assertEquals(1, count("pg_catalog.pg_indexes WHERE schemaname = 'Mix3239' AND indexname = 'idx3239'"));
    }

    @Test
    public void dropKeepsCounterInNamesakeOfDelimitedGenerator() {
        for (String table : new String[] {"mix3239.ids", "\"Mix3239\".ids", "mix3239.\"IDS\"", "\"Mix3239\".\"IDS\""}) {
            execute("CREATE TABLE " + table + " (seq_name VARCHAR(50) PRIMARY KEY, seq_count BIGINT)",
                    "INSERT INTO " + table + " VALUES ('orders', 712)");
        }
        try (EntityManagerFactory factory = factory(true, QuotedGenerator.class)) {
            factory.getSchemaManager().drop(false);
            Assert.assertEquals("drop(false) must delete the declared counter", 0, count("\"Mix3239\".\"IDS\""));
            factory.getSchemaManager().drop(true);
        }
        Assert.assertEquals("drop(true) must drop the declared table", 0, count("pg_catalog.pg_tables WHERE schemaname = 'Mix3239' AND tablename = 'IDS'"));
        for (String table : new String[] {"mix3239.ids", "\"Mix3239\".ids", "mix3239.\"IDS\""}) {
            Assert.assertEquals(table + " must keep its counter", 1, count(table + " WHERE seq_count = 712"));
        }
    }

    // The restriction on native SQL is for the application, not for the statements of the schema manager.
    @Test
    public void schemaOperationsWorkWithNativeQueriesDisabled() {
        for (Class<?> type : new Class<?>[] {PlainTableInQuotedSchema.class, SequenceUser.class}) {
            try (EntityManagerFactory factory = factory(false, type)) {
                factory.getSchemaManager().create(true);
                factory.getSchemaManager().create(true);
                factory.getSchemaManager().truncate();
                factory.getSchemaManager().drop(false);
                factory.getSchemaManager().create(false);
                factory.getSchemaManager().drop(true);
            }
            Assert.assertEquals("drop(true) must drop the empty schema", 0, count("pg_catalog.pg_namespace WHERE nspname = '"
                    + (type == SequenceUser.class ? "mix3239" : "Mix3239") + "'"));
        }
    }

    private EntityManagerFactory factory(boolean allowNativeQueries, Class<?>... classes) {
        DatabaseLogin login = (DatabaseLogin) session.getLogin();
        Map<String, Object> properties = new HashMap<>(emf.getProperties());
        properties.keySet().removeIf(name -> !name.startsWith("jakarta.persistence.jdbc."));
        PersistenceConfiguration configuration = new PersistenceConfiguration("pgscope" + System.nanoTime())
                .provider("org.eclipse.persistence.jpa.PersistenceProvider")
                .transactionType(PersistenceUnitTransactionType.RESOURCE_LOCAL)
                .property(PersistenceConfiguration.JDBC_URL, login.getConnectionString())
                .property(PersistenceConfiguration.JDBC_DRIVER, login.getDriverClassName())
                .property(PersistenceConfiguration.JDBC_USER, login.getUserName())
                .property("eclipselink.weaving", "false")
                .property("eclipselink.jdbc.allow-native-sql-queries", String.valueOf(allowNativeQueries))
                .property("eclipselink.logging.level", "OFF");
        properties.forEach(configuration::property);
        for (Class<?> type : classes) {
            configuration.managedClass(type);
        }
        return configuration.createEntityManagerFactory();
    }

    private void execute(String... statements) {
        for (String sql : statements) {
            session.executeNonSelectingSQL(sql);
        }
    }

    private long count(String from) {
        List<?> rows = (Vector<?>) session.executeSQL("SELECT COUNT(*) AS N FROM " + from);
        return ((Number) ((org.eclipse.persistence.sessions.DataRecord) rows.get(0)).get("N")).longValue();
    }
}
