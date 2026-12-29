/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation.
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
//     12/29/2026-6.0 Doug Clarke
//       - #3454: one history time per transaction, missing versions, JOINED subclass tables
// Generated with the assistance of Claude Code (Anthropic)
package org.eclipse.persistence.jpa.test.history;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.DiscriminatorColumn;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Id;
import jakarta.persistence.Inheritance;
import jakarta.persistence.InheritanceType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.SecondaryTable;
import jakarta.persistence.Table;

import org.eclipse.persistence.config.QueryHints;
import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.history.HistoryPolicy;
import org.eclipse.persistence.internal.databaseaccess.DatabasePlatform;
import org.eclipse.persistence.internal.jpa.EntityManagerFactoryImpl;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.sessions.DatabaseRecord;
import org.eclipse.persistence.queries.DatabaseQuery;
import org.eclipse.persistence.queries.DeleteAllQuery;
import org.eclipse.persistence.queries.UpdateAllQuery;
import org.eclipse.persistence.sessions.server.ServerSession;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.jpa.test.framework.Property;
import org.eclipse.persistence.logging.SessionLog;
import org.eclipse.persistence.logging.SessionLogEntry;
import org.eclipse.persistence.mappings.DirectCollectionMapping;
import org.eclipse.persistence.mappings.ManyToManyMapping;
import org.eclipse.persistence.sessions.Session;
import org.eclipse.persistence.sessions.SessionCustomizer;
import org.junit.After;
import org.junit.Assume;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

/**
 * History rows written by {@link HistoryPolicy}:
 * <ul>
 * <li>a transaction writes all its history rows with one time, read at its first history write,
 * whatever the number of flushes and tables, with local and database time and with batch writing;
 * <li>a later flush of a row updates the version the transaction started, and a row inserted and
 * deleted in one transaction leaves no version;
 * <li>a row with no open version, for example one that existed before history was turned on, gets
 * the version it is missing, with its previous values, when it is updated or deleted;
 * <li>the table of a JOINED subclass gets history only if the inherited policy names a history table for it.
 * </ul>
 */
@RunWith(EmfRunner.class)
public class TestHistoryTransactionTime {

    @Emf(name = "historyLocalTime", createTables = DDLGen.NONE,
            classes = {HEmployee.class, HDepartment.class, HProject.class, HPerson.class, HManager.class, HClerk.class},
            properties = {
                    @Property(name = "eclipselink.session.customizer", value = "org.eclipse.persistence.jpa.test.history.TestHistoryTransactionTime$LocalTime"),
                    @Property(name = "eclipselink.cache.shared.default", value = "false")})
    private EntityManagerFactory localEmf;

    @Emf(name = "historyDatabaseTime", createTables = DDLGen.NONE,
            classes = {HEmployee.class, HDepartment.class, HProject.class, HPerson.class, HManager.class, HClerk.class},
            properties = {
                    @Property(name = "eclipselink.session.customizer", value = "org.eclipse.persistence.jpa.test.history.TestHistoryTransactionTime$DatabaseTime"),
                    @Property(name = "eclipselink.cache.shared.default", value = "false")})
    private EntityManagerFactory databaseEmf;

    @Emf(name = "historyBatchWriting", createTables = DDLGen.NONE,
            classes = {HEmployee.class, HDepartment.class, HProject.class, HPerson.class, HManager.class, HClerk.class},
            properties = {
                    @Property(name = "eclipselink.session.customizer", value = "org.eclipse.persistence.jpa.test.history.TestHistoryTransactionTime$LocalTime"),
                    @Property(name = "eclipselink.jdbc.batch-writing", value = "JDBC"),
                    @Property(name = "eclipselink.cache.shared.default", value = "false")})
    private EntityManagerFactory batchEmf;

    @Emf(name = "historyUnbound", createTables = DDLGen.NONE,
            classes = {HEmployee.class, HDepartment.class, HProject.class, HPerson.class, HManager.class, HClerk.class},
            properties = {
                    @Property(name = "eclipselink.session.customizer", value = "org.eclipse.persistence.jpa.test.history.TestHistoryTransactionTime$DatabaseTime"),
                    @Property(name = "eclipselink.jdbc.bind-parameters", value = "false"),
                    @Property(name = "eclipselink.cache.shared.default", value = "false")})
    private EntityManagerFactory unboundEmf;

    @Emf(name = "historyMixedClocks", createTables = DDLGen.NONE,
            classes = {HEmployee.class, HDepartment.class, HProject.class, HPerson.class, HManager.class, HClerk.class},
            properties = {
                    @Property(name = "eclipselink.session.customizer", value = "org.eclipse.persistence.jpa.test.history.TestHistoryTransactionTime$MixedClocks"),
                    @Property(name = "eclipselink.cache.shared.default", value = "false")})
    private EntityManagerFactory mixedEmf;

    @Emf(name = "historyQualifiedFields", createTables = DDLGen.NONE,
            classes = {HEmployee.class, HDepartment.class, HProject.class, HPerson.class, HManager.class, HClerk.class},
            properties = {
                    @Property(name = "eclipselink.session.customizer", value = "org.eclipse.persistence.jpa.test.history.TestHistoryTransactionTime$QualifiedFields"),
                    @Property(name = "eclipselink.cache.shared.default", value = "false")})
    private EntityManagerFactory qualifiedEmf;

    private static final String[] TABLES = {"HT_EMP_NICK_HIST", "HT_EMP_NICK", "HT_EMP_PROJ_HIST", "HT_EMP_PROJ",
            "HT_EMP_X_HIST", "HT_EMP_X", "HT_EMP_HIST", "HT_EMP", "HT_PROJ", "HT_DEPT_HIST", "HT_DEPT",
            "HT_MANAGER_HIST", "HT_MANAGER", "HT_CLERK", "HT_PERSON_HIST", "HT_PERSON"};

    @Before
    public void createTables() {
        createTables(timestampType());
    }

    private void createTables(String ts) {
        dropTables();
        String period = ", ROW_START " + ts + " NOT NULL, ROW_END " + ts;
        execute("CREATE TABLE HT_DEPT (ID BIGINT NOT NULL, NAME VARCHAR(40), PRIMARY KEY (ID))");
        execute("CREATE TABLE HT_DEPT_HIST (ID BIGINT NOT NULL, NAME VARCHAR(40)" + period + ", PRIMARY KEY (ID, ROW_START))");
        execute("CREATE TABLE HT_PROJ (ID BIGINT NOT NULL, NAME VARCHAR(40), PRIMARY KEY (ID))");
        execute("CREATE TABLE HT_EMP (ID BIGINT NOT NULL, NAME VARCHAR(40), SALARY INTEGER, CITY VARCHAR(40), STREET VARCHAR(40), DEPT_ID BIGINT, PRIMARY KEY (ID))");
        execute("CREATE TABLE HT_EMP_HIST (ID BIGINT NOT NULL, NAME VARCHAR(40), SALARY INTEGER, CITY VARCHAR(40), STREET VARCHAR(40), DEPT_ID BIGINT"
                + period + ", PRIMARY KEY (ID, ROW_START))");
        execute("CREATE TABLE HT_EMP_X (ID BIGINT NOT NULL, NOTE VARCHAR(40), PRIMARY KEY (ID))");
        execute("CREATE TABLE HT_EMP_X_HIST (ID BIGINT NOT NULL, NOTE VARCHAR(40)" + period + ", PRIMARY KEY (ID, ROW_START))");
        execute("CREATE TABLE HT_EMP_PROJ (EMP_ID BIGINT NOT NULL, PROJ_ID BIGINT NOT NULL, PRIMARY KEY (EMP_ID, PROJ_ID))");
        execute("CREATE TABLE HT_EMP_PROJ_HIST (EMP_ID BIGINT NOT NULL, PROJ_ID BIGINT NOT NULL" + period + ", PRIMARY KEY (EMP_ID, PROJ_ID, ROW_START))");
        execute("CREATE TABLE HT_EMP_NICK (EMP_ID BIGINT NOT NULL, NICK VARCHAR(40) NOT NULL)");
        execute("CREATE TABLE HT_EMP_NICK_HIST (EMP_ID BIGINT NOT NULL, NICK VARCHAR(40) NOT NULL" + period + ", PRIMARY KEY (EMP_ID, NICK, ROW_START))");
        execute("CREATE TABLE HT_PERSON (ID BIGINT NOT NULL, DTYPE VARCHAR(31), NAME VARCHAR(40), PRIMARY KEY (ID))");
        execute("CREATE TABLE HT_PERSON_HIST (ID BIGINT NOT NULL, DTYPE VARCHAR(31), NAME VARCHAR(40)" + period + ", PRIMARY KEY (ID, ROW_START))");
        execute("CREATE TABLE HT_MANAGER (ID BIGINT NOT NULL, GRADE INTEGER, PRIMARY KEY (ID))");
        execute("CREATE TABLE HT_MANAGER_HIST (ID BIGINT NOT NULL, GRADE INTEGER" + period + ", PRIMARY KEY (ID, ROW_START))");
        execute("CREATE TABLE HT_CLERK (ID BIGINT NOT NULL, DESK VARCHAR(40), PRIMARY KEY (ID))");
    }

    @After
    public void dropTables() {
        for (String table : TABLES) {
            try {
                execute("DROP TABLE " + table);
            } catch (RuntimeException notThere) {
                // nothing to drop
            }
        }
    }

    /** All history rows of a transaction, in several tables and flushes, have one start. */
    @Test
    public void testOneTimeForAllFlushesAndTables() {
        for (EntityManagerFactory factory : factories()) {
            createTables();
            inTransaction(factory, em -> {
                HDepartment dept = new HDepartment(1, "Sales");
                em.persist(dept);
                em.flush();
                pause();
                HEmployee emp = new HEmployee(10, "Ann", 100);
                emp.setDept(dept);
                emp.setNote("first");
                emp.getNicknames().add("A");
                em.persist(emp);
                em.flush();
                pause();
                emp.setSalary(200);
                emp.setNote("second");
                dept.setName("Sales and Marketing");
                em.flush();
                pause();
                emp.setName("Anne");
            });
            List<Object[]> emp = rows("SELECT NAME, SALARY, ROW_START, ROW_END FROM HT_EMP_HIST WHERE ID = 10");
            assertEquals(factory + ": one version however many flushes", 1, emp.size());
            assertEquals("Anne", emp.get(0)[0]);
            assertEquals(200, ((Number) emp.get(0)[1]).intValue());
            assertNull(emp.get(0)[3]);
            Object start = emp.get(0)[2];
            assertNotNull(start);
            assertOnly(start, "SELECT ROW_START FROM HT_EMP_X_HIST WHERE ID = 10");
            assertOnly(start, "SELECT ROW_START FROM HT_DEPT_HIST WHERE ID = 1");
            assertOnly(start, "SELECT ROW_START FROM HT_EMP_NICK_HIST WHERE EMP_ID = 10");
            assertEquals("second", single("SELECT NOTE FROM HT_EMP_X_HIST WHERE ID = 10"));
            assertEquals("Sales and Marketing", single("SELECT NAME FROM HT_DEPT_HIST WHERE ID = 1"));
        }
    }

    /** Each transaction reads its own time; the next version starts when the previous one ends. */
    @Test
    public void testTransactionsGetTheirOwnTime() {
        for (EntityManagerFactory factory : factories()) {
            createTables();
            inTransaction(factory, em -> em.persist(new HEmployee(10, "Ann", 100)));
            pause();
            inTransaction(factory, em -> em.find(HEmployee.class, 10L).setSalary(200));
            pause();
            inTransaction(factory, em -> em.find(HEmployee.class, 10L).setSalary(300));
            pause();
            inTransaction(factory, em -> em.remove(em.find(HEmployee.class, 10L)));
            List<Object[]> versions = rows("SELECT SALARY, ROW_START, ROW_END FROM HT_EMP_HIST WHERE ID = 10 ORDER BY ROW_START");
            assertEquals(factory.toString(), 3, versions.size());
            for (int i = 0; i < 3; i++) {
                assertEquals(100 * (i + 1), ((Number) versions.get(i)[0]).intValue());
                assertNotNull("closed", versions.get(i)[2]);
                assertTrue("ends after it starts", after(versions.get(i)[2], versions.get(i)[1]));
                if (i > 0) {
                    assertEquals("starts when the previous ends", versions.get(i - 1)[2], versions.get(i)[1]);
                }
            }
            assertOnly(versions.get(2)[2], "SELECT ROW_END FROM HT_EMP_X_HIST WHERE ID = 10");
        }
    }

    /** A row inserted and deleted in one transaction leaves no version, nor do its join and collection table rows. */
    @Test
    public void testInsertAndDeleteInOneTransaction() {
        for (EntityManagerFactory factory : factories()) {
            createTables();
            inTransaction(factory, em -> em.persist(new HProject(5, "P")));
            inTransaction(factory, em -> {
                HEmployee emp = new HEmployee(10, "Ann", 100);
                emp.getProjects().add(em.find(HProject.class, 5L));
                emp.getNicknames().add("A");
                em.persist(emp);
                em.flush();
                emp.setSalary(150);
                em.flush();
                em.remove(emp);
            });
            assertEquals(factory.toString(), 0, count("HT_EMP_HIST"));
            assertEquals(0, count("HT_EMP_X_HIST"));
            assertEquals(0, count("HT_EMP_PROJ_HIST"));
            assertEquals(0, count("HT_EMP_NICK_HIST"));
            assertEquals(0, count("HT_EMP"));
        }
    }

    /** A join table row added and removed in one transaction leaves no version; one added earlier is closed. */
    @Test
    public void testJoinTableRowsInOneTransaction() {
        for (EntityManagerFactory factory : factories()) {
            createTables();
            inTransaction(factory, em -> {
                em.persist(new HProject(5, "P5"));
                em.persist(new HProject(6, "P6"));
                HEmployee emp = new HEmployee(10, "Ann", 100);
                emp.getProjects().add(em.find(HProject.class, 5L));
                em.persist(emp);
            });
            pause();
            inTransaction(factory, em -> {
                HEmployee emp = em.find(HEmployee.class, 10L);
                emp.getProjects().add(em.find(HProject.class, 6L));
                emp.getNicknames().add("Annie");
                em.flush();
                emp.getProjects().clear();
                emp.getNicknames().clear();
            });
            List<Object[]> rows = rows("SELECT PROJ_ID, ROW_START, ROW_END FROM HT_EMP_PROJ_HIST ORDER BY PROJ_ID");
            assertEquals(factory.toString(), 1, rows.size());
            assertEquals(5L, ((Number) rows.get(0)[0]).longValue());
            assertNotNull(rows.get(0)[2]);
            assertEquals(0, count("HT_EMP_NICK_HIST"));
        }
    }

    /**
     * Join and collection table rows removed from the collection of an object that is deleted in the same
     * transaction are closed once: the delete of all the object's rows and the delete of each row both close
     * them, and the second must not take the row for one that has no version. Rows added in the same
     * transaction leave no version.
     */
    @Test
    public void testClearCollectionsAndDelete() {
        for (EntityManagerFactory factory : factories()) {
            createTables();
            inTransaction(factory, em -> {
                em.persist(new HProject(5, "P5"));
                em.persist(new HProject(6, "P6"));
                HEmployee emp = new HEmployee(10, "Ann", 100);
                emp.getProjects().add(em.find(HProject.class, 5L));
                emp.getProjects().add(em.find(HProject.class, 6L));
                emp.getNicknames().add("A");
                em.persist(emp);
            });
            pause();
            inTransaction(factory, em -> {
                em.persist(new HProject(7, "P7"));
            });
            pause();
            inTransaction(factory, em -> {
                HEmployee emp = em.find(HEmployee.class, 10L);
                // rows added in this transaction, before they are removed with the others
                emp.getProjects().add(em.find(HProject.class, 7L));
                emp.getNicknames().add("B");
                em.flush();
                emp.getProjects().clear();
                emp.getNicknames().clear();
                em.remove(emp);
            });
            List<Object[]> projects = rows("SELECT PROJ_ID, ROW_START, ROW_END FROM HT_EMP_PROJ_HIST ORDER BY PROJ_ID");
            assertEquals(factory.toString(), 2, projects.size());
            List<Object[]> nicks = rows("SELECT NICK, ROW_START, ROW_END FROM HT_EMP_NICK_HIST");
            assertEquals(1, nicks.size());
            Object end = single("SELECT ROW_END FROM HT_EMP_HIST WHERE ID = 10");
            for (Object[] row : projects) {
                assertTrue("not the unknown start", after(row[1], unknownStart()));
                assertEquals(toTimestamp(end), toTimestamp(row[2]));
            }
            assertEquals(toTimestamp(end), toTimestamp(nicks.get(0)[2]));
        }
    }

    /** A row with no version in the history table gets the version it is missing when it is updated. */
    @Test
    public void testMissingVersionOnUpdate() {
        for (EntityManagerFactory factory : factories()) {
            createTables();
            existingEmployee();
            inTransaction(factory, em -> {
                HEmployee emp = em.find(HEmployee.class, 10L);
                emp.setSalary(200);
                emp.getAddress().setCity("Ottawa");
                emp.setDept(em.find(HDepartment.class, 2L));
            });
            List<Object[]> versions = rows("SELECT SALARY, CITY, STREET, DEPT_ID, NAME, ROW_START, ROW_END FROM HT_EMP_HIST WHERE ID = 10 ORDER BY ROW_START");
            assertEquals(factory.toString(), 2, versions.size());
            Object[] missing = versions.get(0);
            assertEquals("old salary", 100, ((Number) missing[0]).intValue());
            assertEquals("old embedded value", "Toronto", missing[1]);
            assertEquals("Main", missing[2]);
            assertEquals("old foreign key", 1L, ((Number) missing[3]).longValue());
            assertEquals("Ann", missing[4]);
            assertEquals(unknownStart(), toTimestamp(missing[5]));
            Object[] current = versions.get(1);
            assertEquals(200, ((Number) current[0]).intValue());
            assertEquals("Ottawa", current[1]);
            assertEquals(2L, ((Number) current[3]).longValue());
            assertEquals("ends when the new version starts", missing[6], current[5]);
            assertNull(current[6]);
            // only the changed table gets versions
            assertEquals(0, count("HT_EMP_X_HIST"));
            assertTrue("logged", HISTORY_LOG.stream().anyMatch(m -> m.contains("HT_EMP_HIST")));
        }
    }

    /** A second update in the same transaction updates the version the first one started. */
    @Test
    public void testMissingVersionThenSecondFlush() {
        for (EntityManagerFactory factory : factories()) {
            createTables();
            existingEmployee();
            inTransaction(factory, em -> {
                HEmployee emp = em.find(HEmployee.class, 10L);
                emp.setSalary(200);
                em.flush();
                emp.setSalary(300);
                emp.setNote("changed");
            });
            List<Object[]> versions = rows("SELECT SALARY, ROW_START, ROW_END FROM HT_EMP_HIST WHERE ID = 10 ORDER BY ROW_START");
            assertEquals(factory.toString(), 2, versions.size());
            assertEquals(100, ((Number) versions.get(0)[0]).intValue());
            assertEquals(300, ((Number) versions.get(1)[0]).intValue());
            List<Object[]> notes = rows("SELECT NOTE, ROW_START, ROW_END FROM HT_EMP_X_HIST WHERE ID = 10 ORDER BY ROW_START");
            assertEquals(2, notes.size());
            assertEquals("old", notes.get(0)[0]);
            assertEquals(unknownStart(), toTimestamp(notes.get(0)[1]));
            assertEquals("changed", notes.get(1)[0]);
            assertEquals(versions.get(1)[1], notes.get(1)[1]);
        }
    }

    /** A row with no version in the history table gets the version it is missing when it is deleted. */
    @Test
    public void testMissingVersionOnDelete() {
        for (EntityManagerFactory factory : factories()) {
            createTables();
            existingEmployee();
            inTransaction(factory, em -> {
                HEmployee emp = em.find(HEmployee.class, 10L);
                emp.setSalary(999); // changed and then deleted: the version has the values before the transaction
                em.flush();
                em.remove(emp);
            });
            List<Object[]> versions = rows("SELECT SALARY, CITY, DEPT_ID, ROW_START, ROW_END FROM HT_EMP_HIST WHERE ID = 10");
            assertEquals(factory.toString(), 1, versions.size());
            assertEquals(100, ((Number) versions.get(0)[0]).intValue());
            assertEquals("Toronto", versions.get(0)[1]);
            assertEquals(1L, ((Number) versions.get(0)[2]).longValue());
            assertEquals(unknownStart(), toTimestamp(versions.get(0)[3]));
            assertNotNull(versions.get(0)[4]);
            List<Object[]> notes = rows("SELECT NOTE, ROW_START, ROW_END FROM HT_EMP_X_HIST WHERE ID = 10");
            assertEquals(1, notes.size());
            assertEquals("old", notes.get(0)[0]);
            assertEquals(versions.get(0)[4], notes.get(0)[2]);
            // the join and collection table rows removed with it
            List<Object[]> projects = rows("SELECT PROJ_ID, ROW_START, ROW_END FROM HT_EMP_PROJ_HIST");
            List<Object[]> nicks = rows("SELECT NICK, ROW_START, ROW_END FROM HT_EMP_NICK_HIST");
            assertEquals("a delete of all rows of an object does not know their values", 0, projects.size());
            assertEquals(0, nicks.size());
        }
    }

    /** Join and collection table rows with no version get the version they are missing when one is removed. */
    @Test
    public void testMissingVersionOfJoinAndCollectionRows() {
        for (EntityManagerFactory factory : factories()) {
            createTables();
            existingEmployee();
            inTransaction(factory, em -> {
                HEmployee emp = em.find(HEmployee.class, 10L);
                emp.getProjects().removeIf(p -> p.getId() == 5L);
                emp.getNicknames().remove("Annie");
            });
            List<Object[]> projects = rows("SELECT PROJ_ID, ROW_START, ROW_END FROM HT_EMP_PROJ_HIST");
            assertEquals(factory.toString(), 1, projects.size());
            assertEquals(5L, ((Number) projects.get(0)[0]).longValue());
            assertEquals(unknownStart(), toTimestamp(projects.get(0)[1]));
            assertNotNull(projects.get(0)[2]);
            List<Object[]> nicks = rows("SELECT NICK, ROW_START, ROW_END FROM HT_EMP_NICK_HIST");
            assertEquals(1, nicks.size());
            assertEquals("Annie", nicks.get(0)[0]);
            assertEquals(unknownStart(), toTimestamp(nicks.get(0)[1]));
            assertEquals(projects.get(0)[2], nicks.get(0)[2]);
        }
    }

    /** The table of a JOINED subclass has history when the inherited policy names a history table for it. */
    @Test
    public void testJoinedSubclassWithHistoryTable() {
        for (EntityManagerFactory factory : factories()) {
            createTables();
            inTransaction(factory, em -> em.persist(new HManager(20, "Bob", 1)));
            pause();
            Timestamp between = new Timestamp(System.currentTimeMillis());
            pause();
            inTransaction(factory, em -> em.find(HManager.class, 20L).setGrade(2));
            List<Object[]> versions = rows("SELECT GRADE, ROW_START, ROW_END FROM HT_MANAGER_HIST WHERE ID = 20 ORDER BY ROW_START");
            assertEquals(factory.toString(), 2, versions.size());
            assertEquals(1, ((Number) versions.get(0)[0]).intValue());
            assertEquals(2, ((Number) versions.get(1)[0]).intValue());
            assertOnly(versions.get(0)[1], "SELECT ROW_START FROM HT_PERSON_HIST WHERE ID = 20");
            if (factory != databaseEmf && factory != unboundEmf) {
                // the local clock is the one the test reads
                try (EntityManager em = factory.createEntityManager()) {
                    HManager past = em.createQuery("SELECT m FROM HManager m WHERE m.id = 20", HManager.class)
                            .setHint(QueryHints.AS_OF, between.toString())
                            .setHint(QueryHints.MAINTAIN_CACHE, "false")
                            .getSingleResult();
                    assertEquals("as of reads the subclass history table", Integer.valueOf(1), past.getGrade());
                }
            }
        }
    }

    /** The table of a JOINED subclass with no history table named for it keeps the old behaviour, with a warning. */
    @Test
    public void testJoinedSubclassWithoutHistoryTable() {
        assertTrue("deploy warning", HISTORY_LOG.stream().anyMatch(m -> m.contains("HClerk") && m.contains("HT_CLERK")));
        for (EntityManagerFactory factory : factories()) {
            createTables();
            inTransaction(factory, em -> em.persist(new HClerk(30, "Cy", "D1")));
            pause();
            inTransaction(factory, em -> {
                HClerk clerk = em.find(HClerk.class, 30L);
                clerk.setDesk("D2");
                clerk.setName("Cyd");
            });
            List<Object[]> versions = rows("SELECT NAME, ROW_START, ROW_END FROM HT_PERSON_HIST WHERE ID = 30 ORDER BY ROW_START");
            assertEquals(factory.toString(), 2, versions.size());
            assertEquals("Cy", versions.get(0)[0]);
            assertEquals("Cyd", versions.get(1)[0]);
        }
    }

    /** A transaction that rolls back leaves nothing, and the next one reads a new time. */
    @Test
    public void testRollback() {
        for (EntityManagerFactory factory : factories()) {
            createTables();
            try (EntityManager em = factory.createEntityManager()) {
                em.getTransaction().begin();
                try {
                    em.persist(new HEmployee(10, "Ann", 100));
                    em.flush();
                } finally {
                    // closing the entity manager leaves an active transaction open
                    em.getTransaction().rollback();
                }
            }
            pause();
            inTransaction(factory, em -> em.persist(new HEmployee(10, "Ann", 100)));
            pause();
            inTransaction(factory, em -> em.find(HEmployee.class, 10L).setSalary(200));
            assertEquals(factory.toString(), 2, count("HT_EMP_HIST"));
        }
    }

    /**
     * History columns that hold the time with less precision than the clock gives, such as whole seconds:
     * a second flush, an insert and delete in one transaction, join rows closed twice and a missing version
     * still work, as the started version is found as the open one and the times are not compared.
     */
    @Test
    public void testCoarseHistoryColumns() {
        String coarse = coarseTimestampType();
        Assume.assumeNotNull(coarse);
        for (EntityManagerFactory factory : factories()) {
            createTables(coarse);
            inTransaction(factory, em -> {
                em.persist(new HProject(5, "P5"));
                em.persist(new HProject(6, "P6"));
            });
            inTransaction(factory, em -> {
                HEmployee emp = new HEmployee(10, "Ann", 100);
                emp.getProjects().add(em.find(HProject.class, 5L));
                emp.getNicknames().add("A");
                em.persist(emp);
                em.flush();
                emp.setSalary(150);
                em.flush();
                HEmployee other = new HEmployee(11, "Bob", 100);
                em.persist(other);
                em.flush();
                em.remove(other);
            });
            List<Object[]> versions = rows("SELECT SALARY, ROW_END FROM HT_EMP_HIST WHERE ID = 10");
            assertEquals(factory.toString(), 1, versions.size());
            assertEquals("second flush updates the version", 150, ((Number) versions.get(0)[0]).intValue());
            assertNull(versions.get(0)[1]);
            assertEquals("inserted and deleted", 0, count("HT_EMP_HIST WHERE ID = 11"));
            // the next transaction must start in a later second, or its versions would have the same key
            secondPause();
            inTransaction(factory, em -> {
                HEmployee emp = em.find(HEmployee.class, 10L);
                emp.getProjects().add(em.find(HProject.class, 6L));
                em.flush();
                emp.getProjects().clear();
                emp.getNicknames().clear();
                em.remove(emp);
            });
            assertEquals(factory.toString(), 1, count("HT_EMP_HIST"));
            assertNotNull(single("SELECT ROW_END FROM HT_EMP_HIST WHERE ID = 10"));
            List<Object[]> projectVersions = rows("SELECT PROJ_ID, ROW_START, ROW_END FROM HT_EMP_PROJ_HIST ORDER BY PROJ_ID, ROW_START");
            assertEquals("closed once, added and removed leaves none: " + describe(projectVersions), 1, projectVersions.size());
            assertNotNull(single("SELECT ROW_END FROM HT_EMP_PROJ_HIST WHERE PROJ_ID = 5"));
            assertEquals(1, count("HT_EMP_NICK_HIST"));

            createTables(coarse);
            existingEmployee();
            inTransaction(factory, em -> em.find(HEmployee.class, 10L).setSalary(200));
            List<Object[]> filled = rows("SELECT SALARY, ROW_START FROM HT_EMP_HIST WHERE ID = 10 ORDER BY ROW_START");
            assertEquals(factory.toString(), 2, filled.size());
            assertEquals("missing version", 100, ((Number) filled.get(0)[0]).intValue());
            assertEquals(unknownStart(), toTimestamp(filled.get(0)[1]));
            assertEquals(200, ((Number) filled.get(1)[0]).intValue());
        }
    }

    /**
     * A bulk update closes the open version of each row it changes and starts one with the new values,
     * with a bound parameter and a literal, and leaves the rows it does not select or change alone.
     */
    @Test
    public void testBulkUpdate() {
        for (EntityManagerFactory factory : factories()) {
            createTables();
            inTransaction(factory, em -> {
                em.persist(new HEmployee(10, "Ann", 100));
                em.persist(new HEmployee(11, "Bob", 200));
                em.persist(new HEmployee(12, "Cy", 300));
            });
            pause();
            inTransaction(factory, em -> {
                int updated = em.createQuery("UPDATE HEmployee e SET e.salary = e.salary + 50 WHERE e.salary < :max")
                        .setParameter("max", 250).executeUpdate();
                assertEquals(2, updated);
                // selects a row but changes nothing
                em.createQuery("UPDATE HEmployee e SET e.name = 'Cy' WHERE e.id = 12").executeUpdate();
            });
            for (long id : new long[] {10, 11}) {
                List<Object[]> versions = rows("SELECT SALARY, ROW_START, ROW_END FROM HT_EMP_HIST WHERE ID = " + id + " ORDER BY ROW_START");
                assertEquals(factory + " " + id, 2, versions.size());
                assertEquals("ends when the new version starts", toTimestamp(versions.get(0)[2]), toTimestamp(versions.get(1)[1]));
                assertEquals(((Number) versions.get(0)[0]).intValue() + 50, ((Number) versions.get(1)[0]).intValue());
                assertNull(versions.get(1)[2]);
            }
            assertEquals("not selected", 1, count("HT_EMP_HIST WHERE ID = 12"));
            assertEquals("secondary table unchanged", 3, count("HT_EMP_X_HIST"));
            assertNull(single("SELECT ROW_END FROM HT_EMP_HIST WHERE ID = 12"));
        }
    }

    /** A bulk update of rows this transaction inserted updates their versions in place. */
    @Test
    public void testBulkUpdateInTransactionOfInsert() {
        for (EntityManagerFactory factory : factories()) {
            createTables();
            inTransaction(factory, em -> {
                em.persist(new HEmployee(10, "Ann", 100));
                em.flush();
                em.createQuery("UPDATE HEmployee e SET e.salary = 400").executeUpdate();
                em.createQuery("UPDATE HEmployee e SET e.salary = 500 WHERE e.id = 10").executeUpdate();
            });
            List<Object[]> versions = rows("SELECT SALARY, ROW_END FROM HT_EMP_HIST WHERE ID = 10");
            assertEquals(factory.toString(), 1, versions.size());
            assertEquals(500, ((Number) versions.get(0)[0]).intValue());
            assertNull(versions.get(0)[1]);
        }
    }

    /** A bulk update of a row with no version writes the version it is missing first. */
    @Test
    public void testBulkUpdateMissingVersion() {
        for (EntityManagerFactory factory : factories()) {
            createTables();
            existingEmployee();
            inTransaction(factory, em -> em.createQuery("UPDATE HEmployee e SET e.salary = 200, e.note = 'new'").executeUpdate());
            List<Object[]> versions = rows("SELECT SALARY, CITY, ROW_START, ROW_END FROM HT_EMP_HIST WHERE ID = 10 ORDER BY ROW_START");
            assertEquals(factory.toString(), 2, versions.size());
            assertEquals(100, ((Number) versions.get(0)[0]).intValue());
            assertEquals("Toronto", versions.get(0)[1]);
            assertEquals(unknownStart(), toTimestamp(versions.get(0)[2]));
            assertEquals(toTimestamp(versions.get(0)[3]), toTimestamp(versions.get(1)[2]));
            assertEquals(200, ((Number) versions.get(1)[0]).intValue());
            List<Object[]> notes = rows("SELECT NOTE, ROW_START FROM HT_EMP_X_HIST WHERE ID = 10 ORDER BY ROW_START");
            assertEquals("secondary table", 2, notes.size());
            assertEquals("old", notes.get(0)[0]);
            assertEquals("new", notes.get(1)[0]);
        }
    }

    /**
     * A bulk delete closes the open versions of its rows, in every table, and of their join and collection
     * table rows; a row with no version gets the version it is missing.
     */
    @Test
    public void testBulkDelete() {
        for (EntityManagerFactory factory : factories()) {
            createTables();
            inTransaction(factory, em -> {
                em.persist(new HProject(5, "P5"));
                HEmployee emp = new HEmployee(10, "Ann", 100);
                emp.setNote("first");
                emp.getProjects().add(em.find(HProject.class, 5L));
                emp.getNicknames().add("A");
                em.persist(emp);
                em.persist(new HEmployee(11, "Bob", 200));
            });
            execute("INSERT INTO HT_EMP (ID, NAME, SALARY) VALUES (12, 'Cy', 300)");
            execute("INSERT INTO HT_EMP_X (ID, NOTE) VALUES (12, 'old')");
            pause();
            inTransaction(factory, em -> {
                int deleted = em.createQuery("DELETE FROM HEmployee e WHERE e.salary <> :salary")
                        .setParameter("salary", 200).executeUpdate();
                assertEquals(2, deleted);
            });
            assertEquals(factory.toString(), 0, count("HT_EMP WHERE ID <> 11"));
            Object end = single("SELECT ROW_END FROM HT_EMP_HIST WHERE ID = 10");
            assertNotNull(end);
            assertOnly(end, "SELECT ROW_END FROM HT_EMP_X_HIST WHERE ID = 10");
            assertOnly(end, "SELECT ROW_END FROM HT_EMP_PROJ_HIST");
            assertOnly(end, "SELECT ROW_END FROM HT_EMP_NICK_HIST");
            assertNull("not selected", single("SELECT ROW_END FROM HT_EMP_HIST WHERE ID = 11"));
            List<Object[]> missing = rows("SELECT SALARY, ROW_START, ROW_END FROM HT_EMP_HIST WHERE ID = 12");
            assertEquals("missing version", 1, missing.size());
            assertEquals(300, ((Number) missing.get(0)[0]).intValue());
            assertEquals(unknownStart(), toTimestamp(missing.get(0)[1]));
            assertEquals(toTimestamp(end), toTimestamp(missing.get(0)[2]));
            assertEquals("old", single("SELECT NOTE FROM HT_EMP_X_HIST WHERE ID = 12"));
        }
    }

    /** A bulk delete of rows this transaction inserted leaves no versions. */
    @Test
    public void testBulkDeleteInTransactionOfInsert() {
        for (EntityManagerFactory factory : factories()) {
            createTables();
            inTransaction(factory, em -> em.persist(new HProject(5, "P5")));
            inTransaction(factory, em -> {
                HEmployee emp = new HEmployee(10, "Ann", 100);
                emp.getProjects().add(em.find(HProject.class, 5L));
                emp.getNicknames().add("A");
                em.persist(emp);
                em.flush();
                em.createQuery("DELETE FROM HEmployee e").executeUpdate();
            });
            assertEquals(factory.toString(), 0, count("HT_EMP_HIST"));
            assertEquals(0, count("HT_EMP_X_HIST"));
            assertEquals(0, count("HT_EMP_PROJ_HIST"));
            assertEquals(0, count("HT_EMP_NICK_HIST"));
        }
    }

    /** Bulk queries of a JOINED hierarchy write the history of the tables they change, subclass tables too. */
    @Test
    public void testBulkJoinedSubclass() {
        for (EntityManagerFactory factory : factories()) {
            createTables();
            inTransaction(factory, em -> {
                em.persist(new HManager(20, "Bob", 1));
                em.persist(new HClerk(30, "Cy", "D1"));
            });
            pause();
            inTransaction(factory, em -> em.createQuery("UPDATE HManager m SET m.grade = 2").executeUpdate());
            assertEquals(factory.toString(), 2, count("HT_MANAGER_HIST"));
            assertEquals("root table unchanged", 2, count("HT_PERSON_HIST"));
            pause();
            inTransaction(factory, em -> em.createQuery("UPDATE HPerson p SET p.name = 'X'").executeUpdate());
            assertEquals(4, count("HT_PERSON_HIST"));
            assertEquals("subclass table unchanged", 2, count("HT_MANAGER_HIST"));
            pause();
            inTransaction(factory, em -> em.createQuery("DELETE FROM HPerson p").executeUpdate());
            assertEquals(0, count("HT_PERSON"));
            assertEquals(0, count("HT_PERSON_HIST WHERE ROW_END IS NULL"));
            assertEquals(0, count("HT_MANAGER_HIST WHERE ROW_END IS NULL"));
            assertEquals(4, count("HT_PERSON_HIST"));
        }
    }

    /**
     * Reads AS OF a time see the versions that bulk queries wrote: the inserted values, the bulk update,
     * then nothing once the bulk delete has run. Join and collection rows are read as of the same times.
     */
    @Test
    public void testAsOfReadsAfterBulk() {
        for (EntityManagerFactory factory : factories()) {
            createTables();
            inTransaction(factory, em -> {
                em.persist(new HProject(5, "P5"));
                HEmployee emp = new HEmployee(10, "Ann", 100);
                emp.getProjects().add(em.find(HProject.class, 5L));
                emp.getNicknames().add("A");
                em.persist(emp);
            });
            pause();
            inTransaction(factory, em -> em.createQuery("UPDATE HEmployee e SET e.salary = 200").executeUpdate());
            pause();
            inTransaction(factory, em -> em.createQuery("DELETE FROM HEmployee e").executeUpdate());
            List<Object[]> versions = rows("SELECT ROW_START, ROW_END FROM HT_EMP_HIST WHERE ID = 10 ORDER BY ROW_START");
            assertEquals(factory.toString(), 2, versions.size());
            Timestamp inserted = toTimestamp(versions.get(0)[0]);
            Timestamp updated = toTimestamp(versions.get(1)[0]);
            Timestamp deleted = toTimestamp(versions.get(1)[1]);
            assertEquals(Integer.valueOf(100), salaryAsOf(factory, inserted));
            assertEquals(Integer.valueOf(100), salaryAsOf(factory, new Timestamp(updated.getTime() - 1)));
            assertEquals(Integer.valueOf(200), salaryAsOf(factory, updated));
            assertNull("deleted", salaryAsOf(factory, deleted));
            assertNull("not yet inserted", salaryAsOf(factory, new Timestamp(inserted.getTime() - 1)));
            assertEquals(1L, countAsOf(factory, "SELECT COUNT(p) FROM HEmployee e JOIN e.projects p", updated));
            assertEquals(1L, countAsOf(factory, "SELECT COUNT(n) FROM HEmployee e JOIN e.nicknames n", updated));
            assertEquals(0L, countAsOf(factory, "SELECT COUNT(p) FROM HEmployee e JOIN e.projects p", deleted));
            assertEquals(0L, countAsOf(factory, "SELECT COUNT(n) FROM HEmployee e JOIN e.nicknames n", deleted));
        }
    }

    /**
     * The native API: an UpdateAllQuery and a DeleteAllQuery run on a client session, with and without
     * a transaction of their own, write the same history as JPQL bulk queries in a unit of work.
     */
    @Test
    public void testNativeBulkQueries() {
        for (EntityManagerFactory factory : factories()) {
            for (boolean transaction : new boolean[] {true, false}) {
                createTables();
                inTransaction(factory, em -> {
                    em.persist(new HEmployee(10, "Ann", 100));
                    em.persist(new HEmployee(11, "Bob", 100));
                });
                execute("INSERT INTO HT_EMP (ID, NAME, SALARY) VALUES (12, 'Cy', 300)");
                execute("INSERT INTO HT_EMP_X (ID, NOTE) VALUES (12, 'old')");
                pause();
                String where = factory + (transaction ? " in a transaction" : " without a transaction");
                AbstractSession client = (AbstractSession) ((ServerSession) session(factory)).acquireClientSession();
                try {
                    UpdateAllQuery update = new UpdateAllQuery(HEmployee.class);
                    update.addUpdate("salary", 500);
                    update.setSelectionCriteria(update.getExpressionBuilder().get("id").notEqual(11L));
                    runNative(client, update, transaction);
                    assertEquals(where + describe(rows("SELECT ID, SALARY, ROW_START, ROW_END FROM HT_EMP_HIST ORDER BY ID, ROW_START")), 4, count("HT_EMP_HIST WHERE ID <> 11"));
                    assertEquals(where, 500, ((Number) single("SELECT SALARY FROM HT_EMP_HIST WHERE ID = 10 AND ROW_END IS NULL")).intValue());
                    assertEquals(where, unknownStart(), toTimestamp(single("SELECT ROW_START FROM HT_EMP_HIST WHERE ID = 12 AND SALARY = 300")));
                    assertNull(where, single("SELECT ROW_END FROM HT_EMP_HIST WHERE ID = 11"));
                    pause();
                    DeleteAllQuery delete = new DeleteAllQuery(HEmployee.class);
                    delete.setSelectionCriteria(delete.getExpressionBuilder().get("salary").equal(500));
                    runNative(client, delete, transaction);
                    assertEquals(where, 0, count("HT_EMP_HIST WHERE ID <> 11 AND ROW_END IS NULL"));
                    assertEquals(where, 1, count("HT_EMP_HIST WHERE ID = 11 AND ROW_END IS NULL"));
                } finally {
                    client.release();
                }
            }
        }
    }

    private static void runNative(AbstractSession client, DatabaseQuery query, boolean transaction) {
        if (!transaction) {
            client.executeQuery(query);
            return;
        }
        client.beginTransaction();
        try {
            client.executeQuery(query);
            client.commitTransaction();
        } catch (RuntimeException e) {
            client.rollbackTransaction();
            throw e;
        }
    }

    /**
     * A bulk query that a remote client prepared reaches the server with no descriptor, since the
     * descriptor of a query is transient. Serialize a prepared query, as a remote client would send it,
     * and run the copy on the server: it still writes history.
     */
    @Test
    public void testSerializedBulkQueries() throws Exception {
        for (EntityManagerFactory factory : factories()) {
            createTables();
            inTransaction(factory, em -> em.persist(new HEmployee(10, "Ann", 100)));
            pause();
            AbstractSession client = (AbstractSession) ((ServerSession) session(factory)).acquireClientSession();
            try {
                UpdateAllQuery update = new UpdateAllQuery(HEmployee.class);
                update.addUpdate("salary", 200);
                update.checkPrepare(client, new DatabaseRecord());
                UpdateAllQuery sentUpdate = sent(update);
                assertNull("the descriptor is not sent", sentUpdate.getDescriptor());
                runNative(client, sentUpdate, true);
                assertEquals(factory.toString(), 2, count("HT_EMP_HIST"));
                assertEquals(200, ((Number) single("SELECT SALARY FROM HT_EMP_HIST WHERE ROW_END IS NULL")).intValue());
                pause();
                DeleteAllQuery delete = new DeleteAllQuery(HEmployee.class);
                delete.checkPrepare(client, new DatabaseRecord());
                DeleteAllQuery sentDelete = sent(delete);
                assertNull("the descriptor is not sent", sentDelete.getDescriptor());
                runNative(client, sentDelete, true);
                assertEquals(0, count("HT_EMP"));
                assertEquals(0, count("HT_EMP_HIST WHERE ROW_END IS NULL"));
            } finally {
                client.release();
            }
        }
    }

    @SuppressWarnings("unchecked")
    private static <T> T sent(T query) throws Exception {
        java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
        try (java.io.ObjectOutputStream out = new java.io.ObjectOutputStream(bytes)) {
            out.writeObject(query);
        }
        try (java.io.ObjectInputStream in = new java.io.ObjectInputStream(new java.io.ByteArrayInputStream(bytes.toByteArray()))) {
            return (T) in.readObject();
        }
    }

    /**
     * Transactions that run at the same time, in different threads and on different rows, each write
     * their rows with their own time and do not get in each other's way. A transaction is stamped with the
     * time of its first history write, not of its commit, so one that started first can commit last.
     */
    @Test
    public void testConcurrentTransactions() throws Exception {
        for (EntityManagerFactory factory : factories()) {
            createTables();
            int threads = 4;
            int rounds = 5;
            inTransaction(factory, em -> {
                for (int i = 0; i < threads; i++) {
                    em.persist(new HEmployee(100 + i, "E" + i, 0));
                }
            });
            pause();
            java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(threads);
            try {
                java.util.concurrent.CyclicBarrier start = new java.util.concurrent.CyclicBarrier(threads);
                List<java.util.concurrent.Future<?>> results = new ArrayList<>();
                for (int i = 0; i < threads; i++) {
                    long id = 100 + i;
                    results.add(pool.submit(() -> {
                        start.await();
                        for (int round = 1; round <= rounds; round++) {
                            int salary = round;
                            inTransaction(factory, em -> {
                                HEmployee emp = em.find(HEmployee.class, id);
                                emp.setSalary(salary);
                                em.flush();
                                emp.setName("E" + id + "." + salary);
                            });
                            pause();
                        }
                        return null;
                    }));
                }
                for (java.util.concurrent.Future<?> result : results) {
                    result.get(2, java.util.concurrent.TimeUnit.MINUTES);
                }
            } finally {
                pool.shutdownNow();
            }
            for (int i = 0; i < threads; i++) {
                List<Object[]> versions = rows("SELECT SALARY, NAME, ROW_START, ROW_END FROM HT_EMP_HIST WHERE ID = " + (100 + i) + " ORDER BY ROW_START");
                assertEquals(factory + " " + describe(versions), rounds + 1, versions.size());
                for (int v = 1; v < versions.size(); v++) {
                    assertEquals(v, ((Number) versions.get(v)[0]).intValue());
                    assertEquals("one version per transaction", "E" + (100 + i) + "." + v, versions.get(v)[1]);
                    assertEquals("versions meet", toTimestamp(versions.get(v - 1)[3]), toTimestamp(versions.get(v)[2]));
                }
                assertNull(versions.get(rounds)[3]);
            }

            // The first transaction to write is stamped first, though it commits last.
            createTables();
            inTransaction(factory, em -> {
                em.persist(new HEmployee(10, "Ann", 100));
                em.persist(new HEmployee(11, "Bob", 100));
            });
            pause();
            try (EntityManager first = factory.createEntityManager(); EntityManager second = factory.createEntityManager()) {
                first.getTransaction().begin();
                second.getTransaction().begin();
                try {
                    first.find(HEmployee.class, 10L).setSalary(200);
                    first.flush();
                    pause();
                    second.find(HEmployee.class, 11L).setSalary(200);
                    second.flush();
                    second.getTransaction().commit();
                    first.getTransaction().commit();
                } finally {
                    if (first.getTransaction().isActive()) {
                        first.getTransaction().rollback();
                    }
                    if (second.getTransaction().isActive()) {
                        second.getTransaction().rollback();
                    }
                }
            }
            assertTrue(factory.toString(), after(single("SELECT ROW_START FROM HT_EMP_HIST WHERE ID = 11 AND ROW_END IS NULL"),
                    single("SELECT ROW_START FROM HT_EMP_HIST WHERE ID = 10 AND ROW_END IS NULL")));
        }
    }

    private static Integer salaryAsOf(EntityManagerFactory factory, Timestamp time) {
        try (EntityManager em = factory.createEntityManager()) {
            List<?> result = em.createQuery("SELECT e.salary FROM HEmployee e AS OF TIMESTAMP :time WHERE e.id = 10")
                    .setParameter("time", time).getResultList();
            assertTrue(result.size() <= 1);
            return result.isEmpty() ? null : ((Number) result.get(0)).intValue();
        }
    }

    private static long countAsOf(EntityManagerFactory factory, String jpql, Timestamp time) {
        try (EntityManager em = factory.createEntityManager()) {
            return ((Number) em.createQuery(jpql + " AS OF TIMESTAMP :time WHERE e.id = 10")
                    .setParameter("time", time).getSingleResult()).longValue();
        }
    }

    /**
     * SchemaManager.truncate() empties the history tables too, of entity, secondary, subclass, join and
     * collection tables, since their versions describe rows that are gone. A history table that does not
     * exist is skipped. A row inserted again after the truncate starts a new history.
     */
    @Test
    public void testTruncate() {
        createTables();
        inTransaction(localEmf, em -> {
            HDepartment dept = new HDepartment(1, "Sales");
            em.persist(dept);
            em.persist(new HProject(5, "P5"));
            HEmployee emp = new HEmployee(10, "Ann", 100);
            emp.setNote("note");
            emp.setDept(dept);
            emp.getProjects().add(em.find(HProject.class, 5L));
            emp.getNicknames().add("A");
            em.persist(emp);
            em.persist(new HManager(20, "Bob", 1));
        });
        pause();
        inTransaction(localEmf, em -> em.find(HEmployee.class, 10L).setSalary(200));
        Timestamp before = toTimestamp(single("SELECT ROW_START FROM HT_EMP_HIST WHERE ROW_END IS NULL"));
        execute("DROP TABLE HT_DEPT_HIST");
        localEmf.getSchemaManager().truncate();
        for (String table : TABLES) {
            if (!table.equals("HT_DEPT_HIST")) {
                assertEquals(table, 0, count(table));
            }
        }
        assertNull("no version as of before the truncate", salaryAsOf(localEmf, before));
        pause();
        inTransaction(localEmf, em -> em.persist(new HEmployee(10, "Ann", 300)));
        List<Object[]> versions = rows("SELECT SALARY, ROW_END FROM HT_EMP_HIST");
        assertEquals(describe(versions), 1, versions.size());
        assertEquals(300, ((Number) versions.get(0)[0]).intValue());
        assertNull(versions.get(0)[1]);
    }

    /**
     * The AS OF hint takes a String or a date and time object; null or an empty String sets no AS OF;
     * a blank or badly formed String, or another type, is refused. The SCN hint takes a number larger
     * than an int, and null or an empty String sets no AS OF.
     */
    @Test
    public void testAsOfHintValues() {
        createTables();
        inTransaction(localEmf, em -> em.persist(new HEmployee(10, "Ann", 100)));
        pause();
        inTransaction(localEmf, em -> em.find(HEmployee.class, 10L).setSalary(200));
        Timestamp first = toTimestamp(single("SELECT ROW_START FROM HT_EMP_HIST WHERE SALARY = 100"));
        java.time.LocalDateTime local = first.toLocalDateTime();
        java.util.Calendar calendar = java.util.Calendar.getInstance();
        // a Date and a Calendar hold milliseconds, so move past a start with microseconds
        calendar.setTimeInMillis(first.getTime() + 1);
        for (Object value : new Object[] {first, new java.util.Date(first.getTime() + 1),
                local, first.toInstant(), local.atZone(java.time.ZoneId.systemDefault()), local.atZone(java.time.ZoneId.systemDefault()).toOffsetDateTime(),
                calendar, first.toString(), " " + first + " "}) {
            assertEquals(String.valueOf(value), Integer.valueOf(100), salaryWithHint(QueryHints.AS_OF, value));
        }
        assertNull("a date is its midnight, before the insert", salaryWithHint(QueryHints.AS_OF, local.toLocalDate()));
        assertEquals("null sets no AS OF", Integer.valueOf(200), salaryWithHint(QueryHints.AS_OF, null));
        assertEquals("empty sets no AS OF", Integer.valueOf(200), salaryWithHint(QueryHints.AS_OF, ""));
        for (Object bad : new Object[] {" ", "garbage", 42}) {
            try {
                salaryWithHint(QueryHints.AS_OF, bad);
                org.junit.Assert.fail("[" + bad + "]");
            } catch (RuntimeException expected) {
                assertTrue(expected.getClass().getName(), expected instanceof IllegalArgumentException
                        || expected instanceof org.eclipse.persistence.exceptions.ConversionException);
            }
        }
        if (!session(localEmf).getPlatform().isOracle()) {
            // no flashback: only the hint's parsing is checked
            assertEquals("null sets no AS OF", Integer.valueOf(200), salaryWithHint(QueryHints.AS_OF_SCN, null));
            assertEquals("empty sets no AS OF", Integer.valueOf(200), salaryWithHint(QueryHints.AS_OF_SCN, ""));
        }
        for (Object bad : new Object[] {" ", "garbage", "1.5"}) {
            try {
                salaryWithHint(QueryHints.AS_OF_SCN, bad);
                org.junit.Assert.fail("[" + bad + "]");
            } catch (org.eclipse.persistence.exceptions.QueryException expected) {
                assertEquals(org.eclipse.persistence.exceptions.QueryException.QUERY_HINT_CONTAINED_INVALID_INTEGER_VALUE, expected.getErrorCode());
            }
        }
    }

    private Integer salaryWithHint(String hint, Object value) {
        try (EntityManager em = localEmf.createEntityManager()) {
            List<?> result = em.createQuery("SELECT e FROM HEmployee e WHERE e.id = 10").setHint(hint, value)
                    .setHint(QueryHints.MAINTAIN_CACHE, "false").getResultList();
            return result.isEmpty() ? null : ((HEmployee) result.get(0)).salary;
        }
    }

    /** Policies with different clocks get a warning when the persistence unit is deployed. */
    @Test
    public void testMixedClocksWarning() {
        assertTrue("no warning with one clock", HISTORY_LOG.stream().noneMatch(m -> m.contains("local time and others database time")));
        session(mixedEmf);
        assertTrue("warning", HISTORY_LOG.stream().anyMatch(m -> m.contains("local time and others database time")));
    }

    /** The custom unknown start is used. */
    @Test
    public void testCustomUnknownStart() {
        Timestamp custom = Timestamp.valueOf("2000-01-01 00:00:00");
        HistoryPolicy policy = session(localEmf).getDescriptor(HEmployee.class).getHistoryPolicy();
        policy.setUnknownStart(custom);
        try {
            existingEmployee();
            inTransaction(localEmf, em -> em.find(HEmployee.class, 10L).setSalary(200));
            assertEquals(custom, toTimestamp(single("SELECT ROW_START FROM HT_EMP_HIST WHERE ID = 10 AND SALARY = 100")));
        } finally {
            policy.setUnknownStart(null);
        }
    }

    private List<EntityManagerFactory> factories() {
        return List.of(localEmf, databaseEmf, batchEmf, unboundEmf, qualifiedEmf);
    }

    /** Rows that existed before history was turned on. */
    private void existingEmployee() {
        execute("INSERT INTO HT_DEPT (ID, NAME) VALUES (1, 'Sales')");
        execute("INSERT INTO HT_DEPT (ID, NAME) VALUES (2, 'Support')");
        execute("INSERT INTO HT_PROJ (ID, NAME) VALUES (5, 'P5')");
        execute("INSERT INTO HT_PROJ (ID, NAME) VALUES (6, 'P6')");
        execute("INSERT INTO HT_EMP (ID, NAME, SALARY, CITY, STREET, DEPT_ID) VALUES (10, 'Ann', 100, 'Toronto', 'Main', 1)");
        execute("INSERT INTO HT_EMP_X (ID, NOTE) VALUES (10, 'old')");
        execute("INSERT INTO HT_EMP_PROJ (EMP_ID, PROJ_ID) VALUES (10, 5)");
        execute("INSERT INTO HT_EMP_PROJ (EMP_ID, PROJ_ID) VALUES (10, 6)");
        execute("INSERT INTO HT_EMP_NICK (EMP_ID, NICK) VALUES (10, 'Annie')");
        execute("INSERT INTO HT_EMP_NICK (EMP_ID, NICK) VALUES (10, 'A')");
    }

    private static Timestamp unknownStart() {
        return new HistoryPolicy().getUnknownStart();
    }

    private void assertOnly(Object expected, String sql) {
        List<Object[]> rows = rows(sql);
        assertTrue(sql, !rows.isEmpty());
        for (Object[] row : rows) {
            assertEquals(sql, toTimestamp(expected), toTimestamp(row[0]));
        }
    }

    private static boolean after(Object later, Object earlier) {
        return toTimestamp(later).after(toTimestamp(earlier));
    }

    private static Timestamp toTimestamp(Object value) {
        if (value instanceof Timestamp timestamp) {
            return timestamp;
        }
        if (value instanceof java.time.LocalDateTime dateTime) {
            return Timestamp.valueOf(dateTime);
        }
        return (Timestamp) value;
    }

    private Object single(String sql) {
        List<Object[]> rows = rows(sql);
        assertEquals(sql, 1, rows.size());
        return rows.get(0)[0];
    }

    private int count(String table) {
        return ((Number) single("SELECT COUNT(*) FROM " + table)).intValue();
    }

    @SuppressWarnings("unchecked")
    private List<Object[]> rows(String sql) {
        try (EntityManager em = localEmf.createEntityManager()) {
            List<Object[]> result = new ArrayList<>();
            for (Object row : em.createNativeQuery(sql).getResultList()) {
                result.add(row instanceof Object[] array ? array : new Object[] {row});
            }
            return result;
        }
    }

    private void execute(String sql) {
        // Oracle has no BIGINT
        String ddl = session(localEmf).getPlatform().isOracle() ? sql.replace(" BIGINT", " NUMBER(19)") : sql;
        inTransaction(localEmf, em -> em.createNativeQuery(ddl).executeUpdate());
    }

    private String timestampType() {
        DatabasePlatform platform = session(localEmf).getPlatform();
        return platform.isMySQL() || platform.isMariaDB() ? "DATETIME(6)" : platform.isSQLServer() ? "DATETIME2" : "TIMESTAMP";
    }

    private static String describe(List<Object[]> rows) {
        return rows.stream().map(java.util.Arrays::toString).collect(java.util.stream.Collectors.joining(", "));
    }

    /** A type that holds whole seconds, or about that, or null if the database has none. */
    private String coarseTimestampType() {
        DatabasePlatform platform = session(localEmf).getPlatform();
        if (platform.isOracle()) {
            return "DATE";
        } else if (platform.isMySQL() || platform.isMariaDB()) {
            return "DATETIME";
        } else if (platform.isSQLServer()) {
            // 1/300 of a second
            return "DATETIME";
        } else if (platform.isPostgreSQL() || platform.isH2()) {
            return "TIMESTAMP(0)";
        }
        return null;
    }

    private static void secondPause() {
        try {
            Thread.sleep(1100);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static AbstractSession session(EntityManagerFactory factory) {
        return factory.unwrap(EntityManagerFactoryImpl.class).getDatabaseSession();
    }

    /** Lets the clock move on, so a time read again would differ. */
    private static void pause() {
        try {
            Thread.sleep(20);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void inTransaction(EntityManagerFactory factory, Consumer<EntityManager> work) {
        try (EntityManager em = factory.createEntityManager()) {
            em.getTransaction().begin();
            try {
                work.accept(em);
                em.getTransaction().commit();
            } finally {
                if (em.getTransaction().isActive()) {
                    em.getTransaction().rollback();
                }
            }
        }
    }

    /** The history messages, which are logged once. */
    static final List<String> HISTORY_LOG = new java.util.concurrent.CopyOnWriteArrayList<>();

    /** Configures the history policies, with the local clock, and records history messages. */
    public static class LocalTime implements SessionCustomizer {
        @Override
        public void customize(Session session) {
            SessionLog log = session.getSessionLog();
            session.setSessionLog(new org.eclipse.persistence.logging.DefaultSessionLog() {
                {
                    setLevel(SessionLog.FINEST);
                }

                @Override
                public void log(SessionLogEntry entry) {
                    String message = entry.getMessage();
                    if (message != null && message.startsWith("history_")) {
                        String text = formatMessage(entry);
                        HISTORY_LOG.add(text);
                    }
                    if (log.shouldLog(entry.getLevel(), entry.getNameSpace())) {
                        log.log(entry);
                    }
                }
            });
            customize(session.getDescriptor(HEmployee.class), "HT_EMP", "HT_EMP_HIST", "HT_EMP_X", "HT_EMP_X_HIST");
            customize(session.getDescriptor(HDepartment.class), "HT_DEPT", "HT_DEPT_HIST");
            customize(session.getDescriptor(HPerson.class), "HT_PERSON", "HT_PERSON_HIST", "HT_MANAGER", "HT_MANAGER_HIST");
            ClassDescriptor employee = session.getDescriptor(HEmployee.class);
            HistoryPolicy projects = policy();
            projects.addHistoryTableName("HT_EMP_PROJ_HIST");
            ((ManyToManyMapping) employee.getMappingForAttributeName("projects")).setHistoryPolicy(projects);
            HistoryPolicy nicknames = policy();
            nicknames.addHistoryTableName("HT_EMP_NICK_HIST");
            ((DirectCollectionMapping) employee.getMappingForAttributeName("nicknames")).setHistoryPolicy(nicknames);
        }

        void customize(ClassDescriptor descriptor, String... tables) {
            HistoryPolicy policy = policy();
            for (int i = 0; i < tables.length; i += 2) {
                policy.addHistoryTableName(tables[i], tables[i + 1]);
            }
            descriptor.setHistoryPolicy(policy);
        }

        HistoryPolicy policy() {
            HistoryPolicy policy = new HistoryPolicy();
            policy.addStartFieldName("ROW_START");
            policy.addEndFieldName("ROW_END");
            return policy;
        }
    }

    /** The same policies, with the start and end fields named for each history table, by its name. */
    public static class QualifiedFields extends LocalTime {
        @Override
        void customize(ClassDescriptor descriptor, String... tables) {
            HistoryPolicy policy = new HistoryPolicy();
            for (int i = 0; i < tables.length; i += 2) {
                policy.addHistoryTableName(tables[i], tables[i + 1]);
                policy.addStartFieldName(tables[i + 1] + ".ROW_START");
                policy.addEndFieldName(tables[i + 1] + ".ROW_END");
            }
            descriptor.setHistoryPolicy(policy);
        }
    }

    /** The same policies, with the database clock. */
    public static class DatabaseTime extends LocalTime {
        @Override
        HistoryPolicy policy() {
            HistoryPolicy policy = super.policy();
            policy.useDatabaseTime();
            return policy;
        }
    }

    /** The department uses database time, the others local time. */
    public static class MixedClocks extends LocalTime {
        @Override
        public void customize(Session session) {
            super.customize(session);
            session.getDescriptor(HDepartment.class).getHistoryPolicy().useDatabaseTime();
        }
    }

    @Entity(name = "HDepartment")
    @Table(name = "HT_DEPT")
    public static class HDepartment {
        @Id
        Long id;
        String name;

        public HDepartment() {
        }

        HDepartment(long id, String name) {
            this.id = id;
            this.name = name;
        }

        void setName(String name) {
            this.name = name;
        }
    }

    @Entity(name = "HProject")
    @Table(name = "HT_PROJ")
    public static class HProject {
        @Id
        Long id;
        String name;

        public HProject() {
        }

        HProject(long id, String name) {
            this.id = id;
            this.name = name;
        }

        Long getId() {
            return id;
        }
    }

    @Embeddable
    public static class HAddress {
        String city;
        String street;

        void setCity(String city) {
            this.city = city;
        }
    }

    @Entity(name = "HEmployee")
    @Table(name = "HT_EMP")
    @SecondaryTable(name = "HT_EMP_X")
    public static class HEmployee {
        @Id
        Long id;
        String name;
        Integer salary;
        @Embedded
        HAddress address = new HAddress();
        @Column(table = "HT_EMP_X")
        String note;
        @ManyToOne
        @JoinColumn(name = "DEPT_ID")
        HDepartment dept;
        @ManyToMany
        @JoinTable(name = "HT_EMP_PROJ", joinColumns = @JoinColumn(name = "EMP_ID"), inverseJoinColumns = @JoinColumn(name = "PROJ_ID"))
        List<HProject> projects = new ArrayList<>();
        @ElementCollection
        @CollectionTable(name = "HT_EMP_NICK", joinColumns = @JoinColumn(name = "EMP_ID"))
        @Column(name = "NICK")
        List<String> nicknames = new ArrayList<>();

        public HEmployee() {
        }

        HEmployee(long id, String name, int salary) {
            this.id = id;
            this.name = name;
            this.salary = salary;
        }

        void setName(String name) {
            this.name = name;
        }

        void setSalary(Integer salary) {
            this.salary = salary;
        }

        void setNote(String note) {
            this.note = note;
        }

        void setDept(HDepartment dept) {
            this.dept = dept;
        }

        HAddress getAddress() {
            return address;
        }

        List<HProject> getProjects() {
            return projects;
        }

        List<String> getNicknames() {
            return nicknames;
        }
    }

    @Entity(name = "HPerson")
    @Table(name = "HT_PERSON")
    @Inheritance(strategy = InheritanceType.JOINED)
    @DiscriminatorColumn(name = "DTYPE")
    public static class HPerson {
        @Id
        Long id;
        String name;

        public HPerson() {
        }

        HPerson(long id, String name) {
            this.id = id;
            this.name = name;
        }

        void setName(String name) {
            this.name = name;
        }
    }

    @Entity(name = "HManager")
    @Table(name = "HT_MANAGER")
    public static class HManager extends HPerson {
        Integer grade;

        public HManager() {
        }

        HManager(long id, String name, int grade) {
            super(id, name);
            this.grade = grade;
        }

        Integer getGrade() {
            return grade;
        }

        void setGrade(Integer grade) {
            this.grade = grade;
        }
    }

    @Entity(name = "HClerk")
    @Table(name = "HT_CLERK")
    public static class HClerk extends HPerson {
        String desk;

        public HClerk() {
        }

        HClerk(long id, String name, String desk) {
            super(id, name);
            this.desk = desk;
        }

        void setDesk(String desk) {
            this.desk = desk;
        }
    }
}
