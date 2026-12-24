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
import java.sql.DatabaseMetaData;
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
 * One persistence unit maps an entity to a delimited, mixed-case schema and another entity to the same name
 * undelimited. Where unquoted identifiers are folded these are two different schemas, and
 * {@link jakarta.persistence.SchemaManager#create(boolean) create(true)} and {@code drop(true)} must create and
 * drop both, with both tables. (eclipse-ee4j/eclipselink#3076)
 * <p>
 * Runs where unquoted identifiers are folded (H2, PostgreSQL, Derby, Db2). Both schema names are unique to the
 * run, the test fails fast if either already exists, and only what the test created is removed.
 */
@RunWith(EmfRunner.class)
public class TestSchemaManagerQuotedAndPlainSchema implements PUPropertiesProvider {
    private static final String SUFFIX = UUID.randomUUID().toString().replace("-", "").substring(0, 6).toLowerCase(Locale.ROOT);
    // Mixed case: the delimited name differs from both upper and lower case folding.
    private static final String SCHEMA = "Mq3076_" + SUFFIX;
    private static final String QUOTED_TABLE = "SM_MARK";
    private static final String PLAIN_TABLE = "SM_PLAIN";

    @Emf(name = "QuotedAndPlainSchema", classes = {DelimitedSchemaRecord.class, PlainSchemaRecord.class},
            createTables = DDLGen.NONE)
    private EntityManagerFactory emf;

    private boolean ownsSchemas;

    @Override
    public Map<String, Object> getAdditionalPersistenceProperties(String puName) {
        SessionCustomizer qualify = session -> {
            for (DatabaseTable table : session.getDescriptor(DelimitedSchemaRecord.class).getTables()) {
                table.setTableQualifier(SCHEMA);
                table.setUseDelimiters(true);
            }
            session.getDescriptor(PlainSchemaRecord.class).setTableQualifier(SCHEMA);
        };
        return Map.<String, Object>of(PersistenceUnitProperties.SESSION_CUSTOMIZER, qualify);
    }

    @Before
    public void checkSchemas() {
        Assert.assertNotNull("The factory must be injected", emf);
        Assume.assumeFalse("Oracle schemas are users and are not created by CREATE SCHEMA", platform().isOracle());
        Assume.assumeTrue("Unquoted identifiers must be folded so the two spellings name different schemas",
                metadata(md -> md.storesUpperCaseIdentifiers() || md.storesLowerCaseIdentifiers()));
        Assert.assertFalse("Schema " + SCHEMA + " (folded) already exists; refusing to touch it", schemaExists(false));
        Assert.assertFalse("Schema \"" + SCHEMA + "\" already exists; refusing to touch it", schemaExists(true));
    }

    @After
    public void cleanUp() {
        if (!ownsSchemas) {
            return;
        }
        if (tableExists(true, QUOTED_TABLE)) {
            execute("DROP TABLE " + quote(SCHEMA) + "." + quote(QUOTED_TABLE));
        }
        if (tableExists(false, PLAIN_TABLE)) {
            execute("DROP TABLE " + SCHEMA + "." + PLAIN_TABLE);
        }
        if (schemaExists(true)) {
            execute(platform().getDropDatabaseSchemaString(quote(SCHEMA)));
        }
        if (schemaExists(false)) {
            execute(platform().getDropDatabaseSchemaString(SCHEMA));
        }
    }

    @Test
    public void createTrueAndDropTrueHandleBothSchemas() {
        ownsSchemas = true;
        emf.getSchemaManager().create(true);
        Assert.assertTrue("create(true) must create the delimited schema", schemaExists(true));
        Assert.assertTrue("create(true) must create the undelimited schema", schemaExists(false));
        Assert.assertTrue("create(true) must create the table in the delimited schema", tableExists(true, QUOTED_TABLE));
        Assert.assertTrue("create(true) must create the table in the undelimited schema", tableExists(false, PLAIN_TABLE));
        persist(new DelimitedSchemaRecord(1L, "quoted"));
        persist(new PlainSchemaRecord(2L, "plain"));

        emf.getSchemaManager().drop(true);
        Assert.assertFalse("drop(true) must drop the table in the delimited schema", tableExists(true, QUOTED_TABLE));
        Assert.assertFalse("drop(true) must drop the table in the undelimited schema", tableExists(false, PLAIN_TABLE));
        Assert.assertFalse("drop(true) must drop the delimited schema", schemaExists(true));
        Assert.assertFalse("drop(true) must drop the undelimited schema", schemaExists(false));
    }

    private DatabasePlatform platform() {
        return ((JpaEntityManagerFactory) emf).getDatabaseSession().getPlatform();
    }

    private String quote(String name) {
        return platform().getStartDelimiter() + name + platform().getEndDelimiter();
    }

    // The schema name as the database stores it: exactly as written when delimited, else folded.
    private static String stored(DatabaseMetaData md, String name, boolean delimited) throws SQLException {
        if (delimited) {
            return name;
        }
        return md.storesLowerCaseIdentifiers() ? name.toLowerCase(Locale.ROOT) : name.toUpperCase(Locale.ROOT);
    }

    private boolean schemaExists(boolean delimited) {
        return metadata(md -> {
            try (ResultSet schemas = md.getSchemas(null, stored(md, SCHEMA, delimited))) {
                return schemas.next();
            }
        });
    }

    private boolean tableExists(boolean delimited, String table) {
        return metadata(md -> {
            try (ResultSet tables = md.getTables(null, stored(md, SCHEMA, delimited), stored(md, table, delimited), null)) {
                return tables.next();
            }
        });
    }

    private void persist(Object entity) {
        try (EntityManager em = emf.createEntityManager()) {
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

    private void execute(String... statements) {
        try (EntityManager em = emf.createEntityManager()) {
            em.getTransaction().begin();
            try (Statement statement = em.unwrap(Connection.class).createStatement()) {
                for (String sql : statements) {
                    statement.execute(sql);
                }
                em.getTransaction().commit();
            } catch (SQLException failure) {
                throw new IllegalStateException("Cannot run test DDL", failure);
            } finally {
                if (em.getTransaction().isActive()) {
                    em.getTransaction().rollback();
                }
            }
        }
    }

    private interface MetadataQuery<T> {
        T query(DatabaseMetaData md) throws SQLException;
    }

    private <T> T metadata(MetadataQuery<T> query) {
        try (EntityManager em = emf.createEntityManager()) {
            em.getTransaction().begin();
            try {
                return query.query(em.unwrap(Connection.class).getMetaData());
            } catch (SQLException failure) {
                throw new IllegalStateException("Cannot read database metadata", failure);
            } finally {
                em.getTransaction().rollback();
            }
        }
    }
}
