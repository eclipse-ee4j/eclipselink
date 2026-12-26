/*
 * Copyright (c) 2026 Oracle and/or its affiliates. All rights reserved.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License v. 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0,
 * or the Eclipse Distribution License v. 1.0 which is available at
 * http://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: EPL-2.0 OR BSD-3-Clause
 */
package org.eclipse.persistence.jpa.test.ddl;

import java.io.StringWriter;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.UUID;

import jakarta.persistence.Basic;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.PersistenceConfiguration;
import jakarta.persistence.SchemaManagementAction;
import jakarta.persistence.SecondaryTable;
import jakarta.persistence.Table;
import jakarta.persistence.TableGenerator;
import org.eclipse.persistence.config.PersistenceUnitProperties;
import org.eclipse.persistence.sequencing.TableSequence;
import org.eclipse.persistence.sessions.SessionCustomizer;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class TestDelimitedIndexes {

    @Entity
    @Table(schema = "\"Mixed\"", name = "Item", indexes = @Index(name = "IDX_TABLE", columnList = "ID"))
    @SecondaryTable(schema = "\"Mixed\"", name = "Detail")
    public static class IndexedItem {
        @Id
        public int id;
        @Basic
        @org.eclipse.persistence.annotations.Index(name = "IDX_ANNOTATION")
        public int val;
        @Column(table = "Detail", name = "EXTRA")
        public int extra;
    }

    @Entity
    @Table(name = "GENERATED_ITEM")
    @TableGenerator(name = "ids", schema = "\"Mixed\"", table = "IdTable",
            pkColumnName = "SEQ_NAME", valueColumnName = "SEQ_COUNT",
            indexes = @Index(name = "IDX_GENERATOR", columnList = "SEQ_COUNT"))
    public static class GeneratedItem {
        @Id
        @GeneratedValue(strategy = GenerationType.TABLE, generator = "ids")
        public int id;
    }

    @Entity
    @Table(name = "UPGRADE_ITEM")
    @TableGenerator(name = "upgradeIds", table = "\"LegacyCounter\"", pkColumnValue = "upgrade",
            pkColumnName = "SEQ_NAME", valueColumnName = "SEQ_COUNT", allocationSize = 1,
            indexes = @Index(name = "IDX_UPGRADE", columnList = "SEQ_COUNT"))
    public static class UpgradeItem {
        @Id
        @GeneratedValue(strategy = GenerationType.TABLE, generator = "upgradeIds")
        public long id;
    }

    @Test
    public void addingIndexReusesLegacyCounter() throws SQLException {
        String url = "jdbc:h2:mem:" + UUID.randomUUID();
        try (var connection = DriverManager.getConnection(url); var sql = connection.createStatement()) {
            // Reproduce the physical layout and existing counter from an older release.
            var legacy = configuration(url, UpgradeItem.class, null)
                    .property(PersistenceUnitProperties.SESSION_CUSTOMIZER, (SessionCustomizer) session -> {
                        var sequence = new TableSequence("upgrade", 1, 42);
                        sequence.setTableName("LegacyCounter");
                        session.getPlatform().addSequence(sequence);
                    });
            try (var emf = legacy.createEntityManagerFactory()) {
                emf.getSchemaManager().create(false);
                var item = new UpgradeItem();
                emf.runInTransaction(em -> em.persist(item));
                assertEquals(42L, item.id);
                assertNull(indexedTable(sql, "IDX_UPGRADE", "PUBLIC"));
            }

            // Apply only the new index DDL to the existing database, as in a schema migration.
            var create = new StringWriter();
            configuration(url, UpgradeItem.class, null)
                    .schemaManagementDatabaseAction(SchemaManagementAction.NONE)
                    .schemaManagementScriptsAction(SchemaManagementAction.CREATE)
                    .property(PersistenceUnitProperties.SCHEMA_GENERATION_SCRIPTS_CREATE_TARGET, create)
                    .exportSchema();
            var indexes = create.toString().lines().filter(line -> line.startsWith("CREATE INDEX IDX_UPGRADE ")).toList();
            assertEquals(create.toString(), 1, indexes.size());
            sql.execute(indexes.getFirst());
            assertEquals("LEGACYCOUNTER", indexedTable(sql, "IDX_UPGRADE", "PUBLIC"));

            try (var emf = configuration(url, UpgradeItem.class, null)
                    .schemaManagementDatabaseAction(SchemaManagementAction.CREATE).createEntityManagerFactory()) {
                var item = new UpgradeItem();
                emf.runInTransaction(em -> em.persist(item));
                assertEquals(43L, item.id);
                try (var rows = sql.executeQuery("SELECT SEQ_COUNT FROM LegacyCounter WHERE SEQ_NAME = 'upgrade'")) {
                    assertTrue(rows.next());
                    assertEquals(43L, rows.getLong(1));
                }
                try (var rows = sql.executeQuery("SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES "
                        + "WHERE TABLE_SCHEMA = 'PUBLIC' AND UPPER(TABLE_NAME) = 'LEGACYCOUNTER'")) {
                    assertTrue(rows.next());
                    assertEquals(1, rows.getInt(1));
                }
            }
        }
    }

    @Entity
    @Table(name = "UPGRADE_ITEM")
    @TableGenerator(name = "publicIds", schema = "PUBLIC", table = "\"LegacyCounter\"", pkColumnValue = "upgrade",
            pkColumnName = "SEQ_NAME", valueColumnName = "SEQ_COUNT", allocationSize = 1,
            indexes = @Index(name = "IDX_UPGRADE", columnList = "SEQ_COUNT"))
    public static class PublicUpgradeItem {
        @Id
        @GeneratedValue(strategy = GenerationType.TABLE, generator = "publicIds")
        public long id;
    }

    @Test
    public void explicitPublicSchemaReopensLegacyCounter() throws SQLException {
        String url = "jdbc:h2:mem:" + UUID.randomUUID();
        try (var connection = DriverManager.getConnection(url); var sql = connection.createStatement()) {
            sql.execute("CREATE TABLE PUBLIC.LegacyCounter (SEQ_NAME VARCHAR(50) PRIMARY KEY, SEQ_COUNT BIGINT)");
            sql.execute("INSERT INTO PUBLIC.LegacyCounter VALUES ('upgrade', 42)");
            sql.execute("CREATE TABLE UPGRADE_ITEM (ID BIGINT PRIMARY KEY)");

            long expected = 43;
            for (var action : new SchemaManagementAction[]{SchemaManagementAction.CREATE, SchemaManagementAction.NONE}) {
                try (var emf = configuration(url, PublicUpgradeItem.class, null)
                        .schemaManagementDatabaseAction(action).createEntityManagerFactory()) {
                    var item = new PublicUpgradeItem();
                    emf.runInTransaction(em -> em.persist(item));
                    assertEquals(action.name(), expected, item.id);
                }
                try (var rows = sql.executeQuery("SELECT SEQ_COUNT FROM PUBLIC.LegacyCounter WHERE SEQ_NAME = 'upgrade'")) {
                    assertTrue(rows.next());
                    assertEquals(expected, rows.getLong(1));
                }
                expected++;
            }
            try (var rows = sql.executeQuery("SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES "
                    + "WHERE TABLE_SCHEMA = 'PUBLIC' AND UPPER(TABLE_NAME) = 'LEGACYCOUNTER'")) {
                assertTrue(rows.next());
                assertEquals(1, rows.getInt(1));
            }
        }
    }

    @Entity
    @Table(schema = "Mixed", name = "Item")
    @org.eclipse.persistence.annotations.Index(name = "IDX_TARGET", table = "\"Mixed\".\"Item\"", columnNames = "ID")
    public static class ExplicitTargetItem {
        @Id
        public int id;
    }

    @Test
    public void explicitQuotedIndexTargetKeepsItsTable() throws SQLException {
        String url = "jdbc:h2:mem:" + UUID.randomUUID();
        try (var connection = DriverManager.getConnection(url); var sql = connection.createStatement()) {
            createSchemas(sql);
            sql.execute("CREATE TABLE \"Mixed\".\"Item\" (ID INT)");
            try (var emf = configuration(url, ExplicitTargetItem.class, null).createEntityManagerFactory()) {
                emf.getSchemaManager().create(false);
                assertEquals("Item", indexedTable(sql, "IDX_TARGET", "Mixed"));
                assertNull(indexedTable(sql, "IDX_TARGET", "MIXED"));
                emf.getSchemaManager().drop(false);
                assertNull(indexedTable(sql, "IDX_TARGET", "Mixed"));
            }
        }
    }

    @Test
    public void mappedTableIndexes() throws SQLException {
        assertMappedTableIndexes(null);
    }

    @Test
    public void mappedTableIndexesWithDefaultSchema() throws SQLException {
        assertMappedTableIndexes("META-INF/index-default-mixed.xml");
    }

    private static void assertMappedTableIndexes(String defaults) throws SQLException {
        String url = "jdbc:h2:mem:" + UUID.randomUUID();
        try (var connection = DriverManager.getConnection(url); var sql = connection.createStatement()) {
            createSchemas(sql);
            sql.execute("CREATE TABLE Mixed.Item (ID INT, VAL INT)");
            sql.execute("CREATE TABLE Mixed.Detail (ID INT, EXTRA INT)");
            try (var emf = configuration(url, IndexedItem.class, defaults)
                    .mappingFile("META-INF/delimited-indexes.xml").createEntityManagerFactory()) {
                emf.getSchemaManager().create(false);
                checkIndex(sql, "IDX_TABLE", "Item", "ID");
                checkIndex(sql, "IDX_ANNOTATION", "Item", "VAL");
                checkIndex(sql, "IDX_XML", "Detail", "EXTRA");
                emf.getSchemaManager().drop(false);
                assertDropped(sql, "IDX_TABLE");
                assertDropped(sql, "IDX_ANNOTATION");
                assertDropped(sql, "IDX_XML");
            }
        }
    }

    @Test
    public void generatorTableIndex() throws SQLException {
        assertGeneratorTableIndex(null);
    }

    @Test
    public void generatorTableIndexWithDefaultSchema() throws SQLException {
        assertGeneratorTableIndex("META-INF/index-default-public.xml");
    }

    private static void assertGeneratorTableIndex(String defaults) throws SQLException {
        String url = "jdbc:h2:mem:" + UUID.randomUUID();
        try (var connection = DriverManager.getConnection(url); var sql = connection.createStatement()) {
            createSchemas(sql);
            sql.execute("CREATE TABLE Mixed.IdTable (SEQ_NAME VARCHAR(50), SEQ_COUNT BIGINT)");
            try (var emf = configuration(url, GeneratedItem.class, defaults).createEntityManagerFactory()) {
                emf.getSchemaManager().create(false);
                checkIndex(sql, "IDX_GENERATOR", "IdTable", "SEQ_COUNT");
                emf.runInTransaction(em -> em.persist(new GeneratedItem()));
                emf.getSchemaManager().drop(false);
                assertDropped(sql, "IDX_GENERATOR");
            }
        }
    }

    private static PersistenceConfiguration configuration(String url, Class<?> entity, String defaults) {
        var configuration = new PersistenceConfiguration(url).managedClass(entity)
                .property("jakarta.persistence.jdbc.url", url)
                .property("jakarta.persistence.jdbc.driver", "org.h2.Driver")
                // Match the empty login used by DriverManager.getConnection(url) for this H2 database.
                .property(PersistenceUnitProperties.JDBC_USER, "")
                .property(PersistenceUnitProperties.JDBC_PASSWORD, "")
                .property("eclipselink.weaving", "false");
        if (defaults != null) {
            configuration.mappingFile(defaults);
        }
        return configuration;
    }

    private static void createSchemas(Statement sql) throws SQLException {
        sql.execute("CREATE SCHEMA Mixed");
        sql.execute("CREATE SCHEMA \"Mixed\"");
    }

    private static void checkIndex(Statement sql, String index, String table, String column) throws SQLException {
        assertEquals(index + " placement", table, indexedTable(sql, index, "Mixed"));
        assertNull(index + " in folded schema", indexedTable(sql, index, "MIXED"));
        // A same-named index in the folded schema must survive the generated DROP.
        sql.execute("CREATE INDEX Mixed." + index + " ON Mixed." + table + " (" + column + ")");
    }

    private static void assertDropped(Statement sql, String index) throws SQLException {
        assertNull(index + " survived DROP", indexedTable(sql, index, "Mixed"));
        assertNotNull(index + " dropped from folded schema", indexedTable(sql, index, "MIXED"));
    }

    private static String indexedTable(Statement sql, String index, String schema) throws SQLException {
        try (var rows = sql.executeQuery("SELECT TABLE_NAME FROM INFORMATION_SCHEMA.INDEXES WHERE INDEX_NAME = '"
                + index + "' AND TABLE_SCHEMA = '" + schema + "'")) {
            return rows.next() ? rows.getString(1) : null;
        }
    }
}
