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

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.eclipse.persistence.config.PersistenceUnitProperties;
import org.eclipse.persistence.internal.databaseaccess.DatabasePlatform;
import org.eclipse.persistence.internal.helper.DatabaseTable;
import org.eclipse.persistence.jpa.JpaEntityManagerFactory;
import org.eclipse.persistence.jpa.test.ddl.model.DelimitedSchemaRecord;
import org.eclipse.persistence.jpa.test.ddl.model.PlainSchemaRecord;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.jpa.test.framework.PUPropertiesProvider;
import org.eclipse.persistence.sessions.SessionCustomizer;
import org.junit.After;
import org.junit.Assert;
import org.junit.Assume;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

/**
 * {@link jakarta.persistence.SchemaManager#truncate()} must empty the mapped tables by their schema-qualified,
 * and where mapped so, delimited names. It must neither fail nor empty a table of the same name in the
 * connection's default schema. (eclipse-ee4j/eclipselink#3103)
 * <p>
 * One persistence unit maps a table to an undelimited schema, the other maps a delimited table to a delimited,
 * mixed-case schema. Both schemas are unique to the run. A "decoy" table with the same unqualified name is
 * created in the default schema where a test needs it; the test refuses to run if one already exists, and
 * removes only what it created. Oracle is skipped because its schemas are users and are not created by
 * CREATE SCHEMA. MySQL and MariaDB are skipped until their table existence check honours the schema
 * (eclipse-ee4j/eclipselink#3104).
 */
@RunWith(EmfRunner.class)
public class TestSchemaManagerTruncateSchema implements PUPropertiesProvider {
    private static final String SUFFIX = UUID.randomUUID().toString().replace("-", "").substring(0, 6).toLowerCase(Locale.ROOT);
    private static final String PLAIN_SCHEMA = "TS3103P_" + SUFFIX;
    // Mixed case: the delimited name differs from both upper and lower case folding.
    private static final String DELIMITED_SCHEMA = "Ts3103d_" + SUFFIX;
    private static final String PLAIN_TABLE = "SM_PLAIN";
    private static final String DELIMITED_TABLE = "SM_MARK";
    private static final long MAPPED_ID = 3103L;
    private static final long DECOY_ID = 3104L;

    @Emf(name = "TruncatePlainSchema", classes = {PlainSchemaRecord.class}, createTables = DDLGen.NONE)
    private EntityManagerFactory plain;

    @Emf(name = "TruncateDelimitedSchema", classes = {DelimitedSchemaRecord.class}, createTables = DDLGen.NONE)
    private EntityManagerFactory delimited;

    private boolean createdPlain;
    private boolean createdDelimited;
    private String decoyTable;

    @Override
    public Map<String, Object> getAdditionalPersistenceProperties(String puName) {
        SessionCustomizer qualify = switch (puName) {
            case "TruncatePlainSchema" -> session -> session.getDescriptor(PlainSchemaRecord.class).setTableQualifier(PLAIN_SCHEMA);
            case "TruncateDelimitedSchema" -> session -> {
                for (DatabaseTable table : session.getDescriptor(DelimitedSchemaRecord.class).getTables()) {
                    table.setTableQualifier(DELIMITED_SCHEMA);
                    table.setUseDelimiters(true);
                }
            };
            default -> session -> { };
        };
        return Map.<String, Object>of(PersistenceUnitProperties.SESSION_CUSTOMIZER, qualify,
                "eclipselink.cache.shared.default", "false");
    }

    @Before
    public void checkPlatform() {
        Assert.assertNotNull("The factory must be injected", plain);
        Assert.assertNotNull("The factory must be injected", delimited);
        Assume.assumeFalse("Oracle schemas are users and are not created by CREATE SCHEMA", platform(plain).isOracle());
        // SHOW TABLES LIKE 'schema.table' never matches, so truncate() takes a schema-qualified table for
        // missing and skips it (eclipse-ee4j/eclipselink#3104).
        Assume.assumeFalse("MySQL/MariaDB table existence check ignores the schema (#3104)",
                platform(plain).isMySQL() || platform(plain).isMariaDB());
    }

    @After
    public void cleanUp() {
        if (decoyTable != null) {
            executeQuietly(plain, "DROP TABLE " + decoyTable);
        }
        if (createdPlain) {
            plain.getSchemaManager().drop(true);
        }
        if (createdDelimited) {
            delimited.getSchemaManager().drop(true);
        }
    }

    @Test
    public void truncateEmptiesQualifiedTableAndSparesDefaultSchemaTable() {
        createDecoy(plain, PLAIN_TABLE);
        createPlain();

        plain.getSchemaManager().truncate();

        Assert.assertEquals("truncate() must not touch " + PLAIN_TABLE + " in the default schema",
                1, count(plain, PLAIN_TABLE));
        Assert.assertEquals("truncate() must empty " + PLAIN_SCHEMA + "." + PLAIN_TABLE,
                0, count(plain, PLAIN_SCHEMA + "." + PLAIN_TABLE));
    }

    @Test
    public void truncateEmptiesQualifiedTableWithoutDefaultSchemaTable() {
        Assert.assertFalse("A table " + PLAIN_TABLE + " exists in the default schema; refusing to run",
                exists(plain, PLAIN_TABLE));
        createPlain();

        plain.getSchemaManager().truncate();

        Assert.assertEquals("truncate() must empty " + PLAIN_SCHEMA + "." + PLAIN_TABLE,
                0, count(plain, PLAIN_SCHEMA + "." + PLAIN_TABLE));
    }

    @Test
    public void truncateEmptiesDelimitedTableAndSparesDefaultSchemaTable() {
        createDecoy(delimited, DELIMITED_TABLE);
        createDelimited();

        delimited.getSchemaManager().truncate();

        Assert.assertEquals("truncate() must not touch " + DELIMITED_TABLE + " in the default schema",
                1, count(delimited, DELIMITED_TABLE));
        Assert.assertEquals("truncate() must empty the delimited " + DELIMITED_SCHEMA + "." + DELIMITED_TABLE,
                0, count(delimited, delimitedName()));
    }

    @Test
    public void truncateEmptiesDelimitedTableWithoutDefaultSchemaTable() {
        Assert.assertFalse("A table " + DELIMITED_TABLE + " exists in the default schema; refusing to run",
                exists(delimited, DELIMITED_TABLE));
        createDelimited();

        delimited.getSchemaManager().truncate();

        Assert.assertEquals("truncate() must empty the delimited " + DELIMITED_SCHEMA + "." + DELIMITED_TABLE,
                0, count(delimited, delimitedName()));
    }

    private void createPlain() {
        Assert.assertFalse("Table " + PLAIN_SCHEMA + "." + PLAIN_TABLE + " already exists; refusing to touch it",
                exists(plain, PLAIN_SCHEMA + "." + PLAIN_TABLE));
        createdPlain = true;
        plain.getSchemaManager().create(true);
        persist(plain, new PlainSchemaRecord(MAPPED_ID, "mapped"));
        Assert.assertEquals(1, count(plain, PLAIN_SCHEMA + "." + PLAIN_TABLE));
    }

    private void createDelimited() {
        Assert.assertFalse("Table " + delimitedName() + " already exists; refusing to touch it",
                exists(delimited, delimitedName()));
        createdDelimited = true;
        delimited.getSchemaManager().create(true);
        persist(delimited, new DelimitedSchemaRecord(MAPPED_ID, "mapped"));
        Assert.assertEquals(1, count(delimited, delimitedName()));
    }

    // A table with the mapped table's unqualified name, in the connection's default schema.
    private void createDecoy(EntityManagerFactory factory, String table) {
        Assert.assertFalse("A table " + table + " exists in the default schema; refusing to touch it",
                exists(factory, table));
        DatabasePlatform platform = platform(factory);
        String id = platform.getDatabaseType(Long.class).name();
        String value = platform.getDatabaseType(String.class).name() + "(20)";
        decoyTable = table;
        execute(factory,
                "CREATE TABLE " + table + " (RECORD_ID " + id + " NOT NULL, RECORD_VALUE " + value + ", PRIMARY KEY (RECORD_ID))",
                "INSERT INTO " + table + " (RECORD_ID, RECORD_VALUE) VALUES (" + DECOY_ID + ", 'decoy')");
        Assert.assertEquals(1, count(factory, table));
    }

    private String delimitedName() {
        return quote(delimited, DELIMITED_SCHEMA) + "." + quote(delimited, DELIMITED_TABLE);
    }

    private static DatabasePlatform platform(EntityManagerFactory factory) {
        return ((JpaEntityManagerFactory) factory).getDatabaseSession().getPlatform();
    }

    private static String quote(EntityManagerFactory factory, String name) {
        return platform(factory).getStartDelimiter() + name + platform(factory).getEndDelimiter();
    }

    private static void persist(EntityManagerFactory factory, Object entity) {
        try (EntityManager em = factory.createEntityManager()) {
            try {
                em.getTransaction().begin();
                em.persist(entity);
                em.getTransaction().commit();
            } finally {
                if (em.getTransaction().isActive()) {
                    em.getTransaction().rollback();
                }
            }
        }
    }

    private static long count(EntityManagerFactory factory, String table) {
        return jdbc(factory, connection -> {
            try (Statement statement = connection.createStatement();
                 ResultSet rows = statement.executeQuery("SELECT COUNT(*) FROM " + table)) {
                Assert.assertTrue(rows.next());
                return rows.getLong(1);
            }
        });
    }

    private static boolean exists(EntityManagerFactory factory, String table) {
        return jdbc(factory, connection -> {
            // A failed probe can abort the transaction (PostgreSQL); jdbc() always rolls it back.
            try (Statement statement = connection.createStatement();
                 ResultSet ignored = statement.executeQuery("SELECT COUNT(*) FROM " + table)) {
                return true;
            } catch (SQLException missing) {
                return false;
            }
        });
    }

    private static void execute(EntityManagerFactory factory, String... statements) {
        try (EntityManager em = factory.createEntityManager()) {
            em.getTransaction().begin();
            try (Statement statement = em.unwrap(Connection.class).createStatement()) {
                for (String sql : statements) {
                    statement.execute(sql);
                }
                em.getTransaction().commit();
            } catch (SQLException failure) {
                throw new IllegalStateException("Cannot run test SQL", failure);
            } finally {
                if (em.getTransaction().isActive()) {
                    em.getTransaction().rollback();
                }
            }
        }
    }

    private static void executeQuietly(EntityManagerFactory factory, String sql) {
        try {
            execute(factory, sql);
        } catch (RuntimeException ignored) {
            // Best-effort cleanup: the table may not have been created.
        }
    }

    private interface JdbcWork<T> {
        T run(Connection connection) throws SQLException;
    }

    private static <T> T jdbc(EntityManagerFactory factory, JdbcWork<T> work) {
        try (EntityManager em = factory.createEntityManager()) {
            em.getTransaction().begin();
            try {
                return work.run(em.unwrap(Connection.class));
            } catch (SQLException failure) {
                throw new IllegalStateException("Cannot run test query", failure);
            } finally {
                em.getTransaction().rollback();
            }
        }
    }
}
