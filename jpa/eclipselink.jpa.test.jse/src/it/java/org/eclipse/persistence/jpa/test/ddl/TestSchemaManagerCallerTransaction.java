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
import java.util.UUID;
import org.eclipse.persistence.descriptors.RelationalDescriptor;
import org.eclipse.persistence.internal.databaseaccess.DatabasePlatform;
import org.eclipse.persistence.jpa.JpaEntityManagerFactory;
import org.eclipse.persistence.jpa.test.ddl.model.CreateDropRecord;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.sessions.DatabaseLogin;
import org.eclipse.persistence.sessions.DatabaseSession;
import org.eclipse.persistence.sessions.Project;
import org.eclipse.persistence.sessions.server.ServerSession;
import org.eclipse.persistence.tools.schemaframework.SchemaManager;
import org.eclipse.persistence.tools.schemaframework.TableCreator;
import org.junit.After;
import org.junit.Assert;
import org.junit.Assume;
import org.junit.Test;
import org.junit.runner.RunWith;

/**
 * Creating database schemas inside a caller's open transaction must not lose the caller's earlier work when
 * the schema already exists. On PostgreSQL a failed CREATE SCHEMA aborts the whole transaction, so the platform
 * must not issue one that fails. (eclipse-ee4j/eclipselink#3076)
 * <p>
 * The schema is unique to the run; the test fails fast if it already exists and removes only what it created.
 */
@RunWith(EmfRunner.class)
public class TestSchemaManagerCallerTransaction {
    private static final String SCHEMA = "SM3076T_"
            + UUID.randomUUID().toString().replace("-", "").substring(0, 8).toUpperCase(Locale.ROOT);
    private static final String WORK_TABLE = "SM_CALLER_WORK";
    private static final String TABLE = "SM_CALLER_RECORD";

    // Supplies the connection settings; its own tables are never created.
    @Emf(name = "CallerTransaction", classes = {CreateDropRecord.class}, createTables = DDLGen.NONE)
    private EntityManagerFactory emf;

    private boolean ownsSchema;

    @After
    public void cleanUp() {
        if (!ownsSchema) {
            return;
        }
        for (String table : new String[] {TABLE, WORK_TABLE}) {
            if (tableExists(table)) {
                execute("DROP TABLE " + SCHEMA + "." + table);
            }
        }
        if (schemaExists()) {
            execute(platform().getDropDatabaseSchemaString(SCHEMA));
        }
    }

    @Test
    public void createTrueKeepsCallerWorkWhenSchemaExists() {
        Assume.assumeFalse("Oracle schemas are users and are not created by CREATE SCHEMA", platform().isOracle());
        Assert.assertFalse("Schema " + SCHEMA + " already exists; refusing to touch it", schemaExists());
        ownsSchema = true;
        execute("CREATE SCHEMA " + SCHEMA,
                "CREATE TABLE " + SCHEMA + "." + WORK_TABLE + " (ID INTEGER NOT NULL PRIMARY KEY)");

        DatabaseSession session = callerSession();
        boolean checkExistence = TableCreator.CHECK_EXISTENCE;
        try {
            // Skip the table-exists probe so the only DDL in the transaction is the schema manager's own.
            TableCreator.CHECK_EXISTENCE = false;
            session.beginTransaction();
            session.executeNonSelectingSQL("INSERT INTO " + SCHEMA + "." + WORK_TABLE + " (ID) VALUES (1)");

            SchemaManager manager = new SchemaManager(session);
            manager.setCreateDatabaseSchemas(true);
            manager.createDefaultTables(true);

            session.commitTransaction();
        } finally {
            TableCreator.CHECK_EXISTENCE = checkExistence;
            if (session.isInTransaction()) {
                session.rollbackTransaction();
            }
            session.logout();
        }

        Assert.assertTrue("The schema manager must create the table in the existing schema", tableExists(TABLE));
        Assert.assertEquals("The caller's earlier insert must survive", 1L, countRows(WORK_TABLE));
    }

    // A native session, mapping one table in the run-unique schema, whose transaction the test owns.
    private DatabaseSession callerSession() {
        ServerSession server = ((JpaEntityManagerFactory) emf).getServerSession();
        RelationalDescriptor descriptor = new RelationalDescriptor();
        descriptor.setJavaClass(CreateDropRecord.class);
        descriptor.setTableName(SCHEMA + "." + TABLE);
        descriptor.addPrimaryKeyFieldName("RECORD_ID");
        descriptor.addDirectMapping("id", "RECORD_ID");
        descriptor.addDirectMapping("value", "RECORD_VALUE");

        Project project = new Project((DatabaseLogin) server.getDatasourceLogin().clone());
        project.addDescriptor(descriptor);
        DatabaseSession session = project.createDatabaseSession();
        session.setSessionLog(server.getSessionLog());
        session.login();
        return session;
    }

    private DatabasePlatform platform() {
        return ((JpaEntityManagerFactory) emf).getDatabaseSession().getPlatform();
    }

    // MySQL and MariaDB treat a schema as a database, which JDBC reports as a catalog.
    private boolean schemasAreCatalogs() {
        return platform().isMySQL() || platform().isMariaDB();
    }

    private static String stored(DatabaseMetaData md, String name) throws SQLException {
        if (md.storesLowerCaseIdentifiers()) {
            return name.toLowerCase(Locale.ROOT);
        }
        return md.storesUpperCaseIdentifiers() ? name.toUpperCase(Locale.ROOT) : name;
    }

    private boolean schemaExists() {
        boolean catalogs = schemasAreCatalogs();
        return metadata(md -> {
            if (catalogs) {
                try (ResultSet names = md.getCatalogs()) {
                    while (names.next()) {
                        if (SCHEMA.equalsIgnoreCase(names.getString(1))) {
                            return true;
                        }
                    }
                    return false;
                }
            }
            try (ResultSet schemas = md.getSchemas(null, stored(md, SCHEMA))) {
                return schemas.next();
            }
        });
    }

    private boolean tableExists(String table) {
        boolean catalogs = schemasAreCatalogs();
        return metadata(md -> {
            String owner = stored(md, SCHEMA);
            try (ResultSet tables = catalogs
                    ? md.getTables(owner, null, stored(md, table), null)
                    : md.getTables(null, owner, stored(md, table), null)) {
                return tables.next();
            }
        });
    }

    private long countRows(String table) {
        return metadata(md -> {
            try (Statement statement = md.getConnection().createStatement();
                 ResultSet rows = statement.executeQuery("SELECT COUNT(*) FROM " + SCHEMA + "." + table)) {
                rows.next();
                return rows.getLong(1);
            }
        });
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
