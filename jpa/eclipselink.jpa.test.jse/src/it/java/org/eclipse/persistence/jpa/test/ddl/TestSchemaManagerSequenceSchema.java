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
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.eclipse.persistence.config.PersistenceUnitProperties;
import org.eclipse.persistence.internal.databaseaccess.DatabasePlatform;
import org.eclipse.persistence.jpa.JpaEntityManagerFactory;
import org.eclipse.persistence.jpa.test.ddl.model.SequenceSchemaRecord;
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
 * A database schema used only by a sequence object is created by
 * {@link jakarta.persistence.SchemaManager#create(boolean) create(true)} and dropped by
 * {@link jakarta.persistence.SchemaManager#drop(boolean) drop(true)}, like a table's schema; with
 * {@code false} it is left alone. (eclipse-ee4j/eclipselink#3076)
 * <p>
 * The schema is unique to the run; each test fails fast if it already exists and removes only what it created.
 */
@RunWith(EmfRunner.class)
public class TestSchemaManagerSequenceSchema implements PUPropertiesProvider {
    private static final String SCHEMA = "SM3076S_"
            + UUID.randomUUID().toString().replace("-", "").substring(0, 8).toUpperCase(Locale.ROOT);

    @Emf(name = "SequenceSchema", classes = {SequenceSchemaRecord.class}, createTables = DDLGen.NONE)
    private EntityManagerFactory emf;

    private boolean ownsSchema;

    @Override
    public Map<String, Object> getAdditionalPersistenceProperties(String puName) {
        SessionCustomizer qualify = session -> {
            String sequence = session.getDescriptor(SequenceSchemaRecord.class).getSequenceNumberName();
            session.getLogin().getSequence(sequence).setQualifier(SCHEMA);
        };
        return Map.<String, Object>of(PersistenceUnitProperties.SESSION_CUSTOMIZER, qualify);
    }

    @Before
    public void checkSchema() {
        Assert.assertNotNull("The factory must be injected", emf);
        Assume.assumeFalse("Oracle schemas are users and are not created by CREATE SCHEMA", platform().isOracle());
        Assume.assumeTrue("The platform must support sequence objects", platform().supportsSequenceObjects());
        Assert.assertFalse("Schema " + SCHEMA + " already exists; refusing to touch it", schemaExists());
        ownsSchema = true;
    }

    @After
    public void cleanUp() {
        if (ownsSchema) {
            emf.getSchemaManager().drop(true);
            if (platform().isMariaDB() && schemaExists()) {
                // drop(true) never drops a MariaDB database.
                execute("DROP DATABASE " + SCHEMA);
            }
        }
    }

    @Test
    public void createTrueCreatesTheSequenceSchemaAndDropTrueDropsIt() {
        emf.getSchemaManager().create(true);
        Assert.assertTrue("create(true) must create the sequence's schema", schemaExists());
        persist(new SequenceSchemaRecord("generated"));

        emf.getSchemaManager().drop(true);
        if (platform().isMariaDB()) {
            // On MariaDB a schema is a database, which drop(true) never drops.
            Assert.assertTrue("drop(true) must keep a MariaDB database", schemaExists());
        } else {
            Assert.assertFalse("drop(true) must drop the sequence and its schema", schemaExists());
        }
    }

    @Test
    public void createFalseAndDropFalseLeaveTheSequenceSchema() {
        emf.getSchemaManager().create(false);
        // Derby and Db2 create a missing schema implicitly when an object is created in it.
        if (!platform().isDerby() && !platform().isDB2()) {
            Assert.assertFalse("create(false) must not create the sequence's schema", schemaExists());
        }

        emf.getSchemaManager().create(true);
        Assert.assertTrue(schemaExists());
        emf.getSchemaManager().drop(false);
        Assert.assertTrue("drop(false) must leave the sequence's schema", schemaExists());
    }

    private DatabasePlatform platform() {
        return ((JpaEntityManagerFactory) emf).getDatabaseSession().getPlatform();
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

    private void execute(String sql) {
        try (EntityManager em = emf.createEntityManager()) {
            em.getTransaction().begin();
            try (java.sql.Statement statement = em.unwrap(Connection.class).createStatement()) {
                statement.execute(sql);
                em.getTransaction().commit();
            } catch (SQLException failure) {
                throw new IllegalStateException(failure.getMessage(), failure);
            } finally {
                if (em.getTransaction().isActive()) {
                    em.getTransaction().rollback();
                }
            }
        }
    }

    private boolean schemaExists() {
        try (EntityManager em = emf.createEntityManager()) {
            em.getTransaction().begin();
            try {
                DatabaseMetaData md = em.unwrap(Connection.class).getMetaData();
                String name = md.storesLowerCaseIdentifiers() ? SCHEMA.toLowerCase(Locale.ROOT) : SCHEMA;
                if (platform().isMariaDB()) {
                    // On MariaDB a schema is a database, which JDBC reports as a catalog.
                    try (ResultSet catalogs = md.getCatalogs()) {
                        while (catalogs.next()) {
                            if (catalogs.getString(1).equalsIgnoreCase(name)) {
                                return true;
                            }
                        }
                        return false;
                    }
                }
                try (ResultSet schemas = md.getSchemas(null, name)) {
                    return schemas.next();
                }
            } catch (SQLException failure) {
                throw new IllegalStateException("Cannot read database metadata", failure);
            } finally {
                em.getTransaction().rollback();
            }
        }
    }
}
