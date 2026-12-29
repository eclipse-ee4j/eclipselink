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

// Contributors:
//     12/29/2026: Renat Safiullin
//       - 2759: truncate() must use the connection context the statements
//         run on, the physical current schema, and the exact sequence
//         table; adapted from the reproducer attached to the review.
package org.eclipse.persistence.testing.tests.jpa.persistence32;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.UUID;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.PersistenceConfiguration;
import jakarta.persistence.PersistenceException;
import jakarta.persistence.Table;
import org.eclipse.persistence.internal.databaseaccess.DatabaseAccessor;
import org.eclipse.persistence.sequencing.TableSequence;
import org.eclipse.persistence.sessions.Session;
import org.eclipse.persistence.sessions.SessionCustomizer;
import org.eclipse.persistence.sessions.SessionEvent;
import org.eclipse.persistence.sessions.SessionEventAdapter;
import org.eclipse.persistence.sessions.server.ServerSession;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assume.assumeTrue;

/**
 * Which tables {@code truncate()} operates on: the metadata lookup must see
 * the schema a session listener selects on checkout, a quoted current
 * schema reported by JDBC must not be folded again, and an ordinary table
 * sharing the sequence table's name in another schema must be emptied while
 * the sequence table keeps its row. Runs against its own in-memory H2
 * database.
 */
public class SchemaManagerTruncateOwnershipTest {

    @Entity
    @Table(name = "P")
    public static class Parent {
        @Id
        public Integer id;
    }

    @Entity
    @Table(name = "CHILD")
    public static class Child {
        @Id
        public Integer id;
    }

    @Entity
    @Table(name = "IDS")
    public static class Ordinary {
        @Id
        public Integer id;
    }

    @Entity
    @Table(name = "SEQOBJ")
    public static class Generated {
        @Id
        @GeneratedValue
        public Long id;
    }

    public static class Sequences implements SessionCustomizer {
        @Override
        public void customize(Session session) {
            session.getLogin().setDefaultSequence(new TableSequence("seqgen", 1, "SEQ_OWNER.IDS"));
        }
    }

    private Connection db;
    private String url;

    @Before
    public void start() throws SQLException {
        assumeTrue("H2 driver is required", isH2Available());
        url = "jdbc:h2:mem:" + UUID.randomUUID().toString().replace("-", "");
        db = DriverManager.getConnection(url, "sa", "");
    }

    @After
    public void stop() throws SQLException {
        if (db != null) {
            db.close();
        }
    }

    private static boolean isH2Available() {
        try {
            Class.forName("org.h2.Driver");
            return true;
        } catch (ClassNotFoundException ex) {
            return false;
        }
    }

    private void execute(String... statements) throws SQLException {
        try (var statement = db.createStatement()) {
            for (String sql : statements) {
                statement.executeUpdate(sql);
            }
        }
    }

    private long count(String table) throws SQLException {
        try (var statement = db.createStatement();
             var result = statement.executeQuery("SELECT COUNT(*) FROM " + table)) {
            result.next();
            return result.getLong(1);
        }
    }

    private jakarta.persistence.EntityManagerFactory factory(String jdbcUrl, Class<?>... types) {
        var config = new PersistenceConfiguration("ownership" + UUID.randomUUID())
                .property("jakarta.persistence.jdbc.url", jdbcUrl)
                .property("jakarta.persistence.jdbc.driver", "org.h2.Driver")
                .property("jakarta.persistence.jdbc.user", "sa")
                .property("jakarta.persistence.jdbc.password", "")
                .property("eclipselink.weaving", "false")
                .property("eclipselink.logging.level", "OFF");
        for (Class<?> type : types) {
            config.managedClass(type);
        }
        var emf = config.createEntityManagerFactory();
        emf.createEntityManager().close();
        return emf;
    }

    private static String truncate(jakarta.persistence.EntityManagerFactory emf) {
        try {
            emf.getSchemaManager().truncate();
            return "returned";
        } catch (PersistenceException ex) {
            return "rejected";
        }
    }

    @Test
    public void schemaSelectedOnCheckout() throws SQLException {
        execute("CREATE TABLE P (ID INT PRIMARY KEY)",
                "CREATE TABLE CHILD (ID INT PRIMARY KEY, PID INT, FOREIGN KEY(PID) REFERENCES P(ID))",
                "INSERT INTO P VALUES (1)",
                "INSERT INTO CHILD VALUES (2, 1)",
                "CREATE SCHEMA TENANT");
        try (var statement = db.createStatement()) {
            db.setSchema("TENANT");
            statement.executeUpdate("CREATE TABLE P (ID INT PRIMARY KEY)");
            statement.executeUpdate("CREATE TABLE CHILD (ID INT PRIMARY KEY, PID INT,"
                    + " FOREIGN KEY(PID) REFERENCES P(ID))");
            statement.executeUpdate("CREATE TABLE SIDE (ID INT PRIMARY KEY, PID INT,"
                    + " FOREIGN KEY(PID) REFERENCES P(ID) ON DELETE CASCADE)");
            statement.executeUpdate("INSERT INTO P VALUES (1)");
            statement.executeUpdate("INSERT INTO CHILD VALUES (2, 1)");
            statement.executeUpdate("INSERT INTO SIDE VALUES (3, 1)");
            db.setSchema("PUBLIC");
        }
        try (var emf = factory(url, Parent.class, Child.class)) {
            emf.unwrap(ServerSession.class).getEventManager().addListener(new SessionEventAdapter() {
                @Override
                public void postAcquireConnection(SessionEvent event) {
                    use(event, "TENANT");
                }

                @Override
                public void preReleaseConnection(SessionEvent event) {
                    use(event, "PUBLIC");
                }

                private void use(SessionEvent event, String schema) {
                    try {
                        ((DatabaseAccessor) event.getResult()).getConnection().setSchema(schema);
                    } catch (SQLException ex) {
                        throw new IllegalStateException(ex);
                    }
                }
            });
            truncate(emf);
            assertEquals("Unmapped TENANT.SIDE must survive", 1L, count("TENANT.SIDE"));
        }
    }

    @Test
    public void quotedDefaultSchema() throws SQLException {
        execute("CREATE TABLE P (ID INT PRIMARY KEY)",
                "CREATE TABLE SIDE (ID INT PRIMARY KEY, PID INT,"
                        + " FOREIGN KEY(PID) REFERENCES P(ID) ON DELETE CASCADE)",
                "INSERT INTO P VALUES (1)",
                "INSERT INTO SIDE VALUES (2, 1)",
                "CREATE SCHEMA \"lower\"",
                "CREATE TABLE \"lower\".P (ID INT PRIMARY KEY)",
                "INSERT INTO \"lower\".P VALUES (1)");
        try (var emf = factory(url + ";INIT=SET SCHEMA \"lower\"", Parent.class)) {
            String result = truncate(emf);
            assertEquals("returned", result);
            assertEquals(1L, count("PUBLIC.SIDE"));
            assertEquals("Ordinary table in current schema", 0L, count("\"lower\".P"));
        }
    }

    @Test
    public void ordinaryTableWithSameNameAsCounter() throws SQLException {
        execute("CREATE SCHEMA SEQ_OWNER",
                "CREATE TABLE SEQ_OWNER.IDS (SEQ_NAME VARCHAR(50) PRIMARY KEY, SEQ_COUNT BIGINT)",
                "INSERT INTO SEQ_OWNER.IDS VALUES ('seqgen', 100)",
                "CREATE TABLE SEQOBJ (ID BIGINT PRIMARY KEY)",
                "INSERT INTO SEQOBJ VALUES (1)",
                "CREATE TABLE IDS (ID INT PRIMARY KEY)",
                "INSERT INTO IDS VALUES (1)");
        var config = new PersistenceConfiguration("counter" + UUID.randomUUID())
                .property("jakarta.persistence.jdbc.url", url)
                .property("jakarta.persistence.jdbc.driver", "org.h2.Driver")
                .property("jakarta.persistence.jdbc.user", "sa")
                .property("jakarta.persistence.jdbc.password", "")
                .property("eclipselink.session.customizer", Sequences.class.getName())
                .property("eclipselink.weaving", "false")
                .property("eclipselink.logging.level", "OFF")
                .managedClass(Generated.class)
                .managedClass(Ordinary.class);
        try (var emf = config.createEntityManagerFactory()) {
            emf.createEntityManager().close();
            truncate(emf);
            assertEquals(1L, count("SEQ_OWNER.IDS"));
            assertEquals(0L, count("SEQOBJ"));
            assertEquals("Ordinary PUBLIC.IDS", 0L, count("IDS"));
        }
    }
}
