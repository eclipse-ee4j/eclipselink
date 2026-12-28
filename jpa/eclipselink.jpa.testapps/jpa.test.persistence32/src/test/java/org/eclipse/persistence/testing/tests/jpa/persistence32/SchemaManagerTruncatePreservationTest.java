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
//     12/25/2026: Renat Safiullin
//       - 2759: Preservation regressions reported in review of #2760
//         (case-only namesakes, independently delimited names, qualified
//         default sequence table), adapted from the reproducer attached
//         to the review.
package org.eclipse.persistence.testing.tests.jpa.persistence32;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.PersistenceConfiguration;
import jakarta.persistence.PersistenceException;
import jakarta.persistence.Table;
import org.eclipse.persistence.sequencing.TableSequence;
import org.eclipse.persistence.sessions.Session;
import org.eclipse.persistence.sessions.SessionCustomizer;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assume.assumeTrue;

/**
 * Row preservation of {@code SchemaManager.truncate()}: a table that the
 * persistence unit does not map must keep its rows even when its physical
 * name or schema differs from a mapped one only in case, when only one part
 * of a qualified name is delimited, or when the mapped table is the default
 * sequence table. Runs against its own in-memory H2 database.
 */
public class SchemaManagerTruncatePreservationTest {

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
    @Table(name = "\"Item\"", schema = "store")
    public static class QuotedTable {
        @Id
        public Integer id;
    }

    @Entity
    @Table(name = "orders", schema = "\"Mixed\"")
    public static class QuotedSchema {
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

    @Entity
    @Table(name = "IDS", schema = "SEQ_OWNER")
    public static class Counter {
        @Id
        @Column(name = "SEQ_NAME")
        public String name;
        @Column(name = "SEQ_COUNT")
        public Long value;
    }

    public static class Sequences implements SessionCustomizer {
        @Override
        public void customize(Session session) {
            session.getLogin().setDefaultSequence(new TableSequence("seqgen", 1, "SEQ_OWNER.IDS"));
        }
    }

    private Connection db;
    private PersistenceConfiguration config;

    @Before
    public void start() throws SQLException {
        assumeTrue("H2 driver is required", isH2Available());
        String name = "review" + UUID.randomUUID().toString().replace("-", "");
        String url = "jdbc:h2:mem:" + name;
        db = DriverManager.getConnection(url, "sa", "");
        config = new PersistenceConfiguration(name)
                .property("jakarta.persistence.jdbc.url", url)
                .property("jakarta.persistence.jdbc.driver", "org.h2.Driver")
                .property("jakarta.persistence.jdbc.user", "sa")
                .property("jakarta.persistence.jdbc.password", "")
                .property("eclipselink.weaving", "false");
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
        try (var st = db.createStatement()) {
            for (String sql : statements) {
                st.executeUpdate(sql);
            }
        }
    }

    private long count(String table) throws SQLException {
        try (var st = db.createStatement(); var result = st.executeQuery("SELECT COUNT(*) FROM " + table)) {
            result.next();
            return result.getLong(1);
        }
    }

    private void truncate(Class<?>... types) {
        for (Class<?> type : types) {
            config.managedClass(type);
        }
        try (var emf = config.createEntityManagerFactory()) {
            emf.createEntityManager().close();
            emf.getSchemaManager().truncate();
        }
    }

    private void checkForeignKey(String outside) throws SQLException {
        execute("CREATE TABLE P (ID INT PRIMARY KEY)",
                "CREATE TABLE CHILD (ID INT PRIMARY KEY, PID INT REFERENCES P(ID))",
                "CREATE TABLE " + outside + " (ID INT PRIMARY KEY, PID INT REFERENCES PUBLIC.P(ID) ON DELETE CASCADE)",
                "INSERT INTO P VALUES (1)",
                "INSERT INTO CHILD VALUES (2, 1)",
                "INSERT INTO " + outside + " VALUES (3, 1)");
        assertEquals(1, count(outside));
        try {
            truncate(Parent.class, Child.class);
        } catch (PersistenceException allowed) {
            // A rejection is acceptable. Check preservation even if truncate() threw.
            System.out.println("Rejected request for " + outside + ": " + allowed);
        }
        assertEquals("Unmapped row lost from " + outside, 1, count(outside));
    }

    @Test
    public void outsideChildDiffersInCase() throws SQLException {
        checkForeignKey("\"child\"");
    }

    @Test
    public void outsideSchemaDiffersInCase() throws SQLException {
        execute("CREATE SCHEMA \"public\"");
        checkForeignKey("\"public\".CHILD");
    }

    private void checkMixedQuoting(String mapped, String unrelated, Class<?> entity) throws SQLException {
        for (String name : new String[] { mapped, unrelated }) {
            execute("CREATE TABLE " + name + " (ID INT PRIMARY KEY)", "INSERT INTO " + name + " VALUES (1)");
            assertEquals(1, count(name));
        }
        truncate(entity);
        System.out.println("Rows left in " + mapped + " = " + count(mapped) + ", " + unrelated + " = " + count(unrelated));
        assertEquals("Unrelated table was emptied", 1, count(unrelated));
    }

    @Test
    public void onlyTableNameIsQuoted() throws SQLException {
        execute("CREATE SCHEMA STORE", "CREATE SCHEMA \"store\"");
        checkMixedQuoting("store.\"Item\"", "\"store\".\"Item\"", QuotedTable.class);
    }

    @Test
    public void onlySchemaNameIsQuoted() throws SQLException {
        execute("CREATE SCHEMA \"Mixed\"");
        checkMixedQuoting("\"Mixed\".orders", "\"Mixed\".\"orders\"", QuotedSchema.class);
    }

    @Entity
    @Table(name = "CHILD", schema = "Z_A")
    public static class ChildInSchema {
        @Id
        public Integer id;
    }

    @Entity
    @Table(name = "\"IDS\"", schema = "SEQ_OWNER")
    public static class DelimitedCounter {
        @Id
        @Column(name = "SEQ_NAME")
        public String name;
        @Column(name = "SEQ_COUNT")
        public Long counter;
    }

    public static class LowerCaseSequence implements SessionCustomizer {
        @Override
        public void customize(Session session) {
            session.getLogin().setDefaultSequence(new TableSequence("seqgen", 1, "seq_owner.ids"));
        }
    }

    private void assertOutsideChildSurvives(Class<?> mappedType, String mappedTable,
                                            String outsideTable) throws SQLException {
        assertOutsideChildSurvives(mappedType, mappedTable, outsideTable, false);
    }

    private void assertOutsideChildSurvives(Class<?> mappedType, String mappedTable,
                                            String outsideTable, boolean nullableReference) throws SQLException {
        execute("CREATE TABLE P (ID INT PRIMARY KEY)", "INSERT INTO P VALUES (1)");
        if (nullableReference) {
            execute("CREATE TABLE OTHER_REF (PID INT REFERENCES P(ID))", "INSERT INTO OTHER_REF VALUES (NULL)");
        }
        if (mappedTable != null) {
            execute("CREATE TABLE " + mappedTable + " (ID INT PRIMARY KEY)",
                    "INSERT INTO " + mappedTable + " VALUES (2)");
        }
        execute("CREATE TABLE " + outsideTable
                        + " (ID INT PRIMARY KEY, PID INT REFERENCES PUBLIC.P(ID) ON DELETE CASCADE)",
                "INSERT INTO " + outsideTable + " VALUES (3, 1)");
        assertEquals(1, count(outsideTable));
        config.managedClass(Parent.class).managedClass(mappedType);
        try (var emf = config.createEntityManagerFactory()) {
            emf.createEntityManager().close();
            try {
                emf.getSchemaManager().truncate();
            } catch (PersistenceException rejected) {
                // Always verify the database after a rejection. A partial truncate may have cascaded.
                System.out.println("Rejected request for " + outsideTable + ": " + rejected);
            }
        }
        assertEquals("Unmapped row lost from " + outsideTable, 1, count(outsideTable));
        assertEquals("Outside row lost its parent", 1, count(outsideTable + " C JOIN P ON C.PID = P.ID"));
    }

    @Test
    public void missingMappedChildDoesNotOwnQuotedNamesake() throws SQLException {
        assertOutsideChildSurvives(Child.class, null, "\"child\"");
    }

    @Test
    public void nullableReferenceDoesNotMakeQuotedNamesakeSafeToDelete() throws SQLException {
        assertOutsideChildSurvives(Child.class, null, "\"child\"", true);
    }

    @Test
    public void unquotedSchemaMustResolveToTheSameTableAsTheSql() throws SQLException {
        execute("CREATE SCHEMA STORE", "CREATE SCHEMA \"store\"");
        assertOutsideChildSurvives(QuotedTable.class, "store.\"Item\"", "\"store\".\"Item\"");
    }

    @Test
    public void underscoreInSchemaIsLiteral() throws SQLException {
        execute("CREATE SCHEMA Z_A", "CREATE SCHEMA Z0A");
        assertOutsideChildSurvives(ChildInSchema.class, "Z_A.CHILD", "Z0A.CHILD");
    }

    @Test
    public void missingMappedTableMustNotMatchAnOutsideTable() throws SQLException {
        execute("CREATE SCHEMA OTHER");
        assertOutsideChildSurvives(Child.class, null, "OTHER.CHILD");
    }

    @Test
    public void unquotedSequenceNameAndQuotedMappingReferToSameCounter() throws SQLException {
        execute("CREATE SCHEMA SEQ_OWNER",
                "CREATE TABLE SEQ_OWNER.IDS (SEQ_NAME VARCHAR(50) PRIMARY KEY, SEQ_COUNT BIGINT)",
                "INSERT INTO SEQ_OWNER.IDS VALUES ('seqgen', 100)",
                "CREATE TABLE SEQOBJ (ID BIGINT PRIMARY KEY)",
                "INSERT INTO SEQOBJ VALUES (1)");
        config.property("eclipselink.session.customizer", LowerCaseSequence.class.getName());
        truncate(Generated.class, DelimitedCounter.class);
        assertEquals("Ordinary entity table should be empty", 0, count("SEQOBJ"));
        assertEquals("Counter row lost", 1, count("SEQ_OWNER.IDS"));
    }

    @Test
    public void preserveQualifiedDefaultSequenceCounter() throws SQLException {
        execute("CREATE SCHEMA SEQ_OWNER",
                "CREATE TABLE SEQ_OWNER.IDS (SEQ_NAME VARCHAR(50) PRIMARY KEY, SEQ_COUNT BIGINT)",
                "INSERT INTO SEQ_OWNER.IDS VALUES ('seqgen', 100)",
                "CREATE TABLE SEQOBJ (ID BIGINT PRIMARY KEY)",
                "INSERT INTO SEQOBJ VALUES (1)");
        config.property("eclipselink.session.customizer", Sequences.class.getName());
        truncate(Generated.class, Counter.class);
        assertEquals("Ordinary mapped rows should be removed", 0, count("SEQOBJ"));
        assertEquals("Default sequence counter was cleared", 1, count("SEQ_OWNER.IDS"));
    }
}
