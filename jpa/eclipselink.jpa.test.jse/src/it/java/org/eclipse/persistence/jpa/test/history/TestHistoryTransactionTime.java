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
//     12/30/2026-6.0 Doug Clarke
//       - bulk queries write history (#3596)
// Generated with the assistance of Claude Code (Anthropic)
package org.eclipse.persistence.jpa.test.history;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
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
import jakarta.persistence.OptimisticLockException;
import jakarta.persistence.RollbackException;
import jakarta.persistence.SecondaryTable;
import jakarta.persistence.Table;

import org.eclipse.persistence.config.QueryHints;
import org.eclipse.persistence.expressions.ExpressionBuilder;
import org.eclipse.persistence.history.AsOfClause;
import org.eclipse.persistence.jpa.JpaHelper;
import org.eclipse.persistence.sessions.server.ClientSession;
import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.history.HistoryPolicy;
import org.eclipse.persistence.internal.databaseaccess.DatabasePlatform;
import org.eclipse.persistence.internal.jpa.EntityManagerFactoryImpl;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.queries.DatabaseQuery;
import org.eclipse.persistence.queries.DeleteAllQuery;
import org.eclipse.persistence.queries.ReadAllQuery;
import org.eclipse.persistence.queries.UpdateAllQuery;
import org.eclipse.persistence.sessions.DatabaseRecord;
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
 * <li>the table of a JOINED subclass gets history only if the inherited policy names a history table for it;
 * <li>a historical session at a fixed time reads the whole object graph, and runs queries, as of that time:
 * all of a transaction or none of it.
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

    private static final String[] TABLES = {"HT_REF", "HT_EMP_NICK_HIST", "HT_EMP_NICK", "HT_EMP_PROJ_HIST", "HT_EMP_PROJ",
            "HT_EMP_X_HIST", "HT_EMP_X", "HT_EMP_HIST", "HT_EMP", "HT_PROJ", "HT_DEPT_HIST", "HT_DEPT",
            "HT_MANAGER_HIST", "HT_MANAGER", "HT_CLERK", "HT_PERSON_HIST", "HT_PERSON"};

    @Before
    public void createTables() {
        createTables(timestampType());
    }

    private void createTables(String ts) {
        dropTables();
        // objects that an earlier test left in the shared caches are not in the new tables
        for (EntityManagerFactory factory : factories()) {
            factory.getCache().evictAll();
        }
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
            // At the time of every transaction, a historical session sees each employee with both changes of one
            // transaction (two flushes), never one of them.
            for (Object[] start : rows("SELECT DISTINCT ROW_START FROM HT_EMP_HIST")) {
                ClientSession client = JpaHelper.getServerSession(factory).acquireClientSession();
                try {
                    Session past = client.acquireHistoricalSession(new AsOfClause(toTimestamp(start[0])));
                    List<?> employees = past.readAllObjects(HEmployee.class);
                    assertEquals(factory + " as of " + start[0], threads, employees.size());
                    for (Object each : employees) {
                        HEmployee employee = (HEmployee) each;
                        String expected = employee.getSalary() == 0 ? "E" + (employee.getId() - 100)
                                : "E" + employee.getId() + "." + employee.getSalary();
                        assertEquals(factory + " as of " + start[0], expected, employee.getName());
                    }
                } finally {
                    client.release();
                }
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

    /**
     * A transaction writes its history with the time of its first history write. If another transaction
     * started a version of a row after that time, this transaction can't end that version without giving
     * a version that ends before it starts, so its commit fails with an OptimisticLockException and leaves
     * the live and history tables as they were; the transaction succeeds when it is retried. Reported in the
     * review of #3548.
     */
    @Test
    public void testOverlappingTransactionsAreRefused() {
        for (EntityManagerFactory factory : factories()) {
            createTables();
            inTransaction(factory, em -> {
                em.persist(new HDepartment(1, "A"));
                em.persist(new HDepartment(2, "B"));
            });
            pause();
            RuntimeException refused = commitAfterOtherTransaction(factory,
                    first -> first.find(HDepartment.class, 1L).setName("A1"),
                    second -> second.find(HDepartment.class, 2L).setName("B1"),
                    first -> first.find(HDepartment.class, 2L).setName("B2"));
            assertRefused(factory, refused);
            assertEquals("A", single("SELECT NAME FROM HT_DEPT WHERE ID = 1"));
            assertEquals("B1", single("SELECT NAME FROM HT_DEPT WHERE ID = 2"));
            assertEquals(1, count("HT_DEPT_HIST WHERE ID = 1"));
            assertEquals(2, count("HT_DEPT_HIST WHERE ID = 2"));
            assertEquals(0, count("HT_DEPT_HIST WHERE ROW_END < ROW_START"));

            // retried, it gets a new time
            pause();
            inTransaction(factory, em -> {
                em.find(HDepartment.class, 1L).setName("A1");
                em.flush();
                em.find(HDepartment.class, 2L).setName("B2");
            });
            List<Object[]> history = rows("SELECT NAME, ROW_START, ROW_END FROM HT_DEPT_HIST WHERE ID = 2 ORDER BY ROW_START");
            assertEquals(factory + " " + describe(history), 3, history.size());
            assertEquals(0, count("HT_DEPT_HIST WHERE ROW_END < ROW_START"));
            assertEquals("versions meet", toTimestamp(history.get(1)[2]), toTimestamp(history.get(2)[1]));

            // a delete is refused in the same way
            pause();
            refused = commitAfterOtherTransaction(factory,
                    first -> first.find(HDepartment.class, 1L).setName("A2"),
                    second -> second.find(HDepartment.class, 2L).setName("B3"),
                    first -> first.remove(first.find(HDepartment.class, 2L)));
            assertRefused(factory, refused);
            assertEquals(1, count("HT_DEPT WHERE ID = 2"));
            assertEquals(0, count("HT_DEPT_HIST WHERE ROW_END < ROW_START"));
            assertNull(single("SELECT ROW_END FROM HT_DEPT_HIST WHERE ID = 2 AND NAME = 'B3'"));
        }
    }

    /**
     * Join and collection table rows: a row another transaction inserted after this transaction's time can't
     * be removed by it, on its own or with all the rows of its source object.
     */
    @Test
    public void testOverlappingTransactionsJoinRowsAreRefused() {
        for (EntityManagerFactory factory : factories()) {
            createTables();
            inTransaction(factory, em -> {
                em.persist(new HProject(5, "P5"));
                em.persist(new HEmployee(10, "Ann", 100));
                em.persist(new HEmployee(11, "Bob", 100));
            });
            pause();
            Consumer<EntityManager> addProject = second -> {
                HEmployee bob = second.find(HEmployee.class, 11L);
                bob.getProjects().add(second.find(HProject.class, 5L));
                bob.getNicknames().add("B");
            };
            RuntimeException refused = commitAfterOtherTransaction(factory,
                    first -> first.find(HEmployee.class, 10L).setSalary(200), addProject,
                    first -> first.find(HEmployee.class, 11L).getProjects().clear());
            DatabasePlatform platform = session(localEmf).getPlatform();
            if ((refused != null) || !(platform.isMySQL() || platform.isMariaDB())) {
                // MySQL and MariaDB read the collection as of the transaction's first read, before the
                // other transaction, so there is nothing to remove
                assertRefused(factory, refused);
                assertEquals(1, count("HT_EMP_PROJ"));
                assertNull(single("SELECT ROW_END FROM HT_EMP_PROJ_HIST"));
            }
            assertEquals(0, count("HT_EMP_PROJ_HIST WHERE ROW_END < ROW_START"));

            pause();
            refused = commitAfterOtherTransaction(factory,
                    first -> first.find(HEmployee.class, 10L).setSalary(300),
                    second -> second.find(HEmployee.class, 11L).getNicknames().add("C"),
                    first -> first.remove(first.find(HEmployee.class, 11L)));
            assertRefused(factory, refused);
            assertEquals(1, count("HT_EMP WHERE ID = 11"));
            assertEquals(2, count("HT_EMP_NICK_HIST WHERE ROW_END IS NULL"));
            assertEquals(0, count("HT_EMP_NICK_HIST WHERE ROW_END < ROW_START"));
            assertEquals(0, count("HT_EMP_PROJ_HIST WHERE ROW_END < ROW_START"));
        }
    }

    /** Runs first, then second in its own transaction, then the rest of first, and returns how first's commit failed. */
    private static RuntimeException commitAfterOtherTransaction(EntityManagerFactory factory, Consumer<EntityManager> first,
            Consumer<EntityManager> second, Consumer<EntityManager> rest) {
        try {
            inTransaction(factory, em -> {
                first.accept(em);
                em.flush();
                pause();
                inTransaction(factory, second);
                pause();
                rest.accept(em);
            });
        } catch (RuntimeException refused) {
            return refused;
        }
        return null;
    }

    /** Whether MariaDB's snapshot isolation (on by default since 11.6) refused a locking read or a change. */
    private boolean isSnapshotIsolationRefusal(Throwable exception) {
        if (!session(localEmf).getPlatform().isMariaDB()) {
            return false;
        }
        for (Throwable cause = exception; cause != null; cause = (cause.getCause() == cause) ? null : cause.getCause()) {
            if ((cause instanceof org.eclipse.persistence.exceptions.DatabaseException database) && (database.getDatabaseErrorCode() == 1020)) {
                return true;
            }
        }
        return false;
    }

    private void assertRefused(EntityManagerFactory factory, RuntimeException refused) {
        assertNotNull(factory + ": the transaction must be refused", refused);
        if (session(localEmf).getPlatform().isMariaDB() && (refused.getCause() instanceof org.eclipse.persistence.exceptions.DatabaseException database)
                && (database.getDatabaseErrorCode() == 1020)) {
            // MariaDB's snapshot isolation refuses the update itself ("Record has changed since last read")
            return;
        }
        Throwable cause = refused;
        while ((cause != null) && !(cause instanceof OptimisticLockException)) {
            cause = cause.getCause();
        }
        assertNotNull(factory + ": " + refused, cause);
        assertTrue(refused instanceof RollbackException || refused instanceof OptimisticLockException);
        Throwable root = cause;
        while ((root.getCause() != null) && (root.getCause() != root)) {
            root = root.getCause();
        }
        assertTrue(String.valueOf(root), (root instanceof org.eclipse.persistence.exceptions.OptimisticLockException eclipselink)
                && (eclipselink.getErrorCode() == org.eclipse.persistence.exceptions.OptimisticLockException.HISTORY_VERSION_CHANGED_LATER));
    }

    /** A row removed after a change that was never flushed gets a missing version with its stored values. */
    @Test
    public void testRemoveBeforeFlushArchivesOnlyPersistentState() {
        existingEmployee();
        inTransaction(localEmf, em -> {
            HEmployee employee = em.find(HEmployee.class, 10L);
            employee.setSalary(999);
            em.remove(employee);
        });
        assertEquals(100, ((Number) single("SELECT SALARY FROM HT_EMP_HIST WHERE ID = 10")).intValue());
    }

    /** A missing version keeps the values of an embeddable that the change set to null. Reported in the review of #3548. */
    @Test
    public void testClearedAddressHasItsPreviousValues() {
        for (EntityManagerFactory factory : factories()) {
            createTables();
            existingEmployee();
            inTransaction(factory, em -> em.find(HEmployee.class, 10L).setAddress(null));
            assertNull(single("SELECT CITY FROM HT_EMP WHERE ID = 10"));
            assertEquals(factory.toString(), "Toronto", single("SELECT CITY FROM HT_EMP_HIST WHERE ID = 10 AND ROW_END IS NOT NULL"));
            assertEquals("Main", single("SELECT STREET FROM HT_EMP_HIST WHERE ID = 10 AND ROW_END IS NOT NULL"));
            assertNull(single("SELECT CITY FROM HT_EMP_HIST WHERE ID = 10 AND ROW_END IS NULL"));
        }
    }

    /**
     * Native SQL and bulk queries write no history, as before: a custom SQL delete leaves the history of
     * the rows it does not delete alone, and a delete that a foreign key refuses outside a transaction
     * changes no history. Reported in the review of #3548.
     */
    @Test
    public void testNativeDeletesWriteNoHistory() {
        inTransaction(localEmf, em -> {
            em.persist(new HDepartment(10, "A"));
            em.persist(new HDepartment(11, "B"));
        });
        pause();
        AbstractSession client = (AbstractSession) ((ServerSession) session(localEmf)).acquireClientSession();
        try {
            DeleteAllQuery delete = new DeleteAllQuery(HDepartment.class);
            delete.setSQLString("DELETE FROM HT_DEPT WHERE ID = 10");
            client.beginTransaction();
            client.executeQuery(delete);
            client.commitTransaction();
        } finally {
            client.release();
        }
        assertEquals(0, count("HT_DEPT WHERE ID = 10"));
        assertNull(single("SELECT ROW_END FROM HT_DEPT_HIST WHERE ID = 11"));

        execute("CREATE TABLE HT_REF (DEPT_ID BIGINT, FOREIGN KEY (DEPT_ID) REFERENCES HT_DEPT(ID))");
        try {
            execute("INSERT INTO HT_REF (DEPT_ID) VALUES (11)");
            client = (AbstractSession) ((ServerSession) session(localEmf)).acquireClientSession();
            try {
                client.executeQuery(new DeleteAllQuery(HDepartment.class));
                org.junit.Assert.fail("the foreign key refuses the delete");
            } catch (org.eclipse.persistence.exceptions.DatabaseException expected) {
                assertEquals(1, count("HT_DEPT WHERE ID = 11"));
            } finally {
                client.release();
            }
            assertNull(single("SELECT ROW_END FROM HT_DEPT_HIST WHERE ID = 11"));
        } finally {
            execute("DROP TABLE HT_REF");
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
     * A row that a bulk delete removed and that the same transaction adds again: the old version ends and the new one
     * starts at the transaction's time, with no refusal, for the row and for its collection rows.
     */
    @Test
    public void testBulkDeleteThenAddAgainInOneTransaction() {
        for (EntityManagerFactory factory : factories()) {
            createTables();
            inTransaction(factory, em -> {
                HEmployee ann = new HEmployee(10, "Ann", 100);
                ann.getNicknames().add("A");
                em.persist(ann);
            });
            pause();
            inTransaction(factory, em -> {
                assertEquals(1, em.createQuery("DELETE FROM HEmployee e WHERE e.id = 10").executeUpdate());
                HEmployee again = new HEmployee(10, "Ann", 300);
                again.getNicknames().add("A");
                em.persist(again);
            });
            List<Object[]> versions = rows("SELECT SALARY, ROW_START, ROW_END FROM HT_EMP_HIST WHERE ID = 10 ORDER BY ROW_START");
            assertEquals(factory.toString(), 2, versions.size());
            assertEquals(100, ((Number) versions.get(0)[0]).intValue());
            assertEquals(toTimestamp(versions.get(0)[2]), toTimestamp(versions.get(1)[1]));
            assertEquals(300, ((Number) versions.get(1)[0]).intValue());
            assertNull(versions.get(1)[2]);
            assertEquals(factory.toString(), 2, count("HT_EMP_NICK_HIST WHERE EMP_ID = 10"));
            assertEquals(factory.toString(), 1, count("HT_EMP_NICK_HIST WHERE EMP_ID = 10 AND ROW_END IS NULL"));
            assertEquals(0, count("HT_EMP_HIST WHERE ROW_END < ROW_START"));
        }
    }

    /**
     * Historical sessions read each version after bulk queries and object changes of the same rows: running a bulk
     * query leaves the class's own queries, which historical sessions use, as they were.
     */
    @Test
    public void testHistoricalSessionAfterBulkQueries() {
        for (EntityManagerFactory factory : factories()) {
            createTables();
            inTransaction(factory, em -> em.persist(new HEmployee(10, "Ann", 100)));
            pause();
            inTransaction(factory, em -> em.createQuery("UPDATE HEmployee e SET e.salary = 200 WHERE e.id = :id").setParameter("id", 10L).executeUpdate());
            pause();
            inTransaction(factory, em -> em.find(HEmployee.class, 10L).setSalary(300));
            List<Object[]> versions = rows("SELECT SALARY, ROW_START FROM HT_EMP_HIST WHERE ID = 10 ORDER BY ROW_START");
            assertEquals(factory.toString(), 3, versions.size());
            for (int round = 0; round < 2; round++) {
                for (int i = 0; i < versions.size(); i++) {
                    // between two starts, not at one: SQL Server reads a literal with milliseconds as DATETIME
                    Timestamp start = toTimestamp(versions.get(i)[1]);
                    Timestamp time = (i + 1 < versions.size()) ? between(start, toTimestamp(versions.get(i + 1)[1])) : secondLater(start);
                    String past = pastState(factory, time, 10L);
                    assertTrue(factory + ": " + past, past.startsWith("Ann, salary " + ((Number) versions.get(i)[0]).intValue() + ","));
                }
            }
            assertNull(factory.toString(), pastState(factory, secondEarlier(toTimestamp(versions.get(0)[1])), 10L));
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
            assertEquals(Integer.valueOf(100), salaryAsOf(factory, between(inserted, updated)));
            assertEquals(Integer.valueOf(200), salaryAsOf(factory, updated));
            assertNull("deleted", salaryAsOf(factory, deleted));
            assertNull("not yet inserted", salaryAsOf(factory, secondEarlier(inserted)));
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
     * A bulk update and a change of a managed object in one transaction: the open version holds the row as it
     * is in the table, not the object's stale values. With the object changed before or after the bulk update,
     * and with a version this transaction started.
     */
    @Test
    public void testBulkAndManagedChangesRecordCommittedState() {
        for (EntityManagerFactory factory : factories()) {
            createTables();
            inTransaction(factory, em -> em.persist(new HEmployee(10, "Ann", 100)));
            pause();
            // the object is changed after the bulk update, which it does not see
            inTransaction(factory, em -> {
                HEmployee employee = em.find(HEmployee.class, 10L);
                assertEquals(1, em.createQuery("UPDATE HEmployee e SET e.salary = 200 WHERE e.id = 10").executeUpdate());
                employee.setName("Anne");
            });
            assertOpenVersionIsRow(factory, 10, "Anne", 200);
            pause();
            // the object is changed and flushed, then a bulk update changes another column
            inTransaction(factory, em -> {
                em.find(HEmployee.class, 10L).setName("Annie");
                em.flush();
                assertEquals(1, em.createQuery("UPDATE HEmployee e SET e.salary = 300").executeUpdate());
            });
            assertOpenVersionIsRow(factory, 10, "Annie", 300);
            pause();
            // a new object, a bulk update, then a change of the object: the version it started is updated in place
            inTransaction(factory, em -> {
                HEmployee employee = new HEmployee(11, "Bob", 100);
                em.persist(employee);
                em.flush();
                assertEquals(1, em.createQuery("UPDATE HEmployee e SET e.salary = 400 WHERE e.id = 11").executeUpdate());
                employee.setName("Robert");
            });
            assertEquals(factory.toString(), 1, count("HT_EMP_HIST WHERE ID = 11"));
            assertOpenVersionIsRow(factory, 11, "Robert", 400);
            assertEquals(0, count("HT_EMP_HIST WHERE ROW_END < ROW_START"));
        }
    }

    private void assertOpenVersionIsRow(EntityManagerFactory factory, long id, String name, int salary) {
        assertEquals(factory.toString(), name, single("SELECT NAME FROM HT_EMP WHERE ID = " + id));
        assertEquals(factory.toString(), salary, ((Number) single("SELECT SALARY FROM HT_EMP WHERE ID = " + id)).intValue());
        List<Object[]> open = rows("SELECT NAME, SALARY FROM HT_EMP_HIST WHERE ID = " + id + " AND ROW_END IS NULL");
        assertEquals(factory + " " + describe(open), 1, open.size());
        assertEquals(factory.toString(), name, open.get(0)[0]);
        assertEquals(factory.toString(), salary, ((Number) open.get(0)[1]).intValue());
    }

    /**
     * Bulk queries with custom SQL change rows that are not known, so they write no history, and a warning
     * is logged: the versions of the rows they do not change stay open.
     */
    @Test
    public void testCustomSqlBulkQueriesWriteNoHistory() {
        inTransaction(localEmf, em -> {
            em.persist(new HDepartment(10, "A"));
            em.persist(new HDepartment(11, "B"));
        });
        pause();
        AbstractSession client = (AbstractSession) ((ServerSession) session(localEmf)).acquireClientSession();
        try {
            UpdateAllQuery update = new UpdateAllQuery(HDepartment.class);
            update.setSQLString("UPDATE HT_DEPT SET NAME = 'C' WHERE ID = 10");
            runNative(client, update, true);
            DeleteAllQuery delete = new DeleteAllQuery(HDepartment.class);
            delete.setSQLString("DELETE FROM HT_DEPT WHERE ID = 10");
            runNative(client, delete, false);
        } finally {
            client.release();
        }
        assertEquals(0, count("HT_DEPT WHERE ID = 10"));
        assertEquals(1, count("HT_DEPT WHERE ID = 11"));
        assertEquals(2, count("HT_DEPT_HIST"));
        assertEquals(2, count("HT_DEPT_HIST WHERE ROW_END IS NULL"));
        assertTrue(HISTORY_LOG.toString(), HISTORY_LOG.stream().anyMatch(m -> m.contains("HDepartment") && m.contains("custom SQL")));
    }

    /**
     * A bulk delete that the database refuses writes no history: the statements and the history run in one
     * transaction, which is rolled back. With JPQL in a transaction, and with the native API with and without a
     * transaction. The rows before the refused one are deleted first, and are restored by the rollback.
     */
    @Test
    public void testRefusedBulkDeleteWritesNoHistory() {
        for (EntityManagerFactory factory : factories()) {
            createTables();
            inTransaction(factory, em -> {
                em.persist(new HDepartment(10, "A"));
                em.persist(new HDepartment(11, "A"));
                em.persist(new HDepartment(12, "A"));
            });
            execute("CREATE TABLE HT_REF (DEPT_ID BIGINT, FOREIGN KEY (DEPT_ID) REFERENCES HT_DEPT(ID))");
            execute("INSERT INTO HT_REF (DEPT_ID) VALUES (12)");
            pause();
            try {
                inTransaction(factory, em -> em.createQuery("DELETE FROM HDepartment d WHERE d.name = 'A'").executeUpdate());
                fail(factory + ": the foreign key refuses the delete");
            } catch (RuntimeException expected) {
                assertUnchangedDepartments(factory);
            }
            for (boolean transaction : new boolean[] {false, true}) {
                AbstractSession client = (AbstractSession) ((ServerSession) session(factory)).acquireClientSession();
                try {
                    DeleteAllQuery delete = new DeleteAllQuery(HDepartment.class);
                    delete.setSelectionCriteria(delete.getExpressionBuilder().get("name").equal("A"));
                    runNative(client, delete, transaction);
                    fail(factory + ": the foreign key refuses the delete");
                } catch (org.eclipse.persistence.exceptions.DatabaseException expected) {
                    assertUnchangedDepartments(factory);
                } finally {
                    client.release();
                }
            }
            execute("DROP TABLE HT_REF");
        }
    }

    private void assertUnchangedDepartments(EntityManagerFactory factory) {
        assertEquals(factory.toString(), 3, count("HT_DEPT"));
        assertEquals(factory.toString(), 3, count("HT_DEPT_HIST"));
        assertEquals(factory.toString(), 3, count("HT_DEPT_HIST WHERE ROW_END IS NULL"));
    }

    /**
     * A DeleteAllQuery's criteria select the rows it deletes, whatever objects it is given: with no objects,
     * and with objects that are not the rows it deletes.
     */
    @Test
    public void testDeleteAllQueryObjectsDoNotSelectTheRows() {
        inTransaction(localEmf, em -> {
            em.persist(new HDepartment(10, "A"));
            em.persist(new HDepartment(11, "B"));
            em.persist(new HDepartment(12, "C"));
        });
        pause();
        AbstractSession client = (AbstractSession) ((ServerSession) session(localEmf)).acquireClientSession();
        try {
            DeleteAllQuery delete = new DeleteAllQuery(HDepartment.class);
            delete.setSelectionCriteria(delete.getExpressionBuilder().get("id").equal(10L));
            delete.setObjects(new java.util.Vector<>());
            assertEquals(1, ((Number) client.executeQuery(delete)).intValue());
            DeleteAllQuery other = new DeleteAllQuery(HDepartment.class);
            other.setSelectionCriteria(other.getExpressionBuilder().get("id").equal(11L));
            other.setObjects(new java.util.Vector<>(List.of(client.readObject(HDepartment.class,
                    other.getExpressionBuilder().get("id").equal(12L)))));
            other.dontMaintainCache();
            assertEquals(1, ((Number) client.executeQuery(other)).intValue());
        } finally {
            client.release();
        }
        assertEquals(1, count("HT_DEPT"));
        assertNotNull(single("SELECT ROW_END FROM HT_DEPT_HIST WHERE ID = 10"));
        assertNotNull(single("SELECT ROW_END FROM HT_DEPT_HIST WHERE ID = 11"));
        assertNull(single("SELECT ROW_END FROM HT_DEPT_HIST WHERE ID = 12"));
    }

    /**
     * Another transaction commits between the read of the rows a bulk query selects and its statements: a row it
     * inserts that the query would select is not changed, and a row it changes so that the query no longer
     * selects it is left as that transaction wrote it. The history matches the rows.
     */
    @Test
    public void testBulkQueriesWithConcurrentChanges() {
        for (boolean isDelete : new boolean[] {false, true}) {
            createTables();
            inTransaction(localEmf, em -> {
                em.persist(new HDepartment(10, "A"));
                em.persist(new HDepartment(11, "A"));
            });
            pause();
            java.util.concurrent.atomic.AtomicBoolean changed = new java.util.concurrent.atomic.AtomicBoolean();
            org.eclipse.persistence.sessions.SessionEventManager events = session(localEmf).getEventManager();
            org.eclipse.persistence.sessions.SessionEventAdapter listener = new org.eclipse.persistence.sessions.SessionEventAdapter() {
                @Override
                public void postExecuteQuery(org.eclipse.persistence.sessions.SessionEvent event) {
                    if ((event.getQuery() instanceof org.eclipse.persistence.queries.ReportQuery query)
                            && (query.getReferenceClass() == HDepartment.class) && changed.compareAndSet(false, true)) {
                        // after the keys are read: insert a row the query selects, and change one so it doesn't
                        inTransaction(localEmf, other -> {
                            other.persist(new HDepartment(12, "A"));
                            other.find(HDepartment.class, 11L).setName("Z");
                        });
                        pause();
                    }
                }
            };
            events.addListener(listener);
            int changedRows;
            String where = isDelete ? "delete" : "update";
            try {
                String jpql = isDelete ? "DELETE FROM HDepartment d WHERE d.name = 'A'" : "UPDATE HDepartment d SET d.name = 'B' WHERE d.name = 'A'";
                int[] result = new int[1];
                inTransaction(localEmf, em -> result[0] = em.createQuery(jpql).executeUpdate());
                changedRows = result[0];
            } catch (jakarta.persistence.PersistenceException exception) {
                if (!isSnapshotIsolationRefusal(exception)) {
                    throw exception;
                }
                // MariaDB's snapshot isolation refuses to lock the row the other transaction changed ("Record has
                // changed since last read"): the transaction rolls back, leaving the rows and history as they were
                assertTrue(where, changed.get());
                assertEquals(where, "A", single("SELECT NAME FROM HT_DEPT WHERE ID = 10"));
                assertEquals(where, "Z", single("SELECT NAME FROM HT_DEPT WHERE ID = 11"));
                assertEquals(where, "A", single("SELECT NAME FROM HT_DEPT WHERE ID = 12"));
                for (long id : new long[] {10, 11, 12}) {
                    assertEquals(where + " " + id, single("SELECT NAME FROM HT_DEPT WHERE ID = " + id),
                            single("SELECT NAME FROM HT_DEPT_HIST WHERE ID = " + id + " AND ROW_END IS NULL"));
                }
                continue;
            } finally {
                events.removeListener(listener);
            }
            assertTrue(where, changed.get());
            assertEquals(where, 1, changedRows);
            assertEquals(where, isDelete ? 0 : 1, count("HT_DEPT WHERE ID = 10"));
            assertEquals(where, "A", single("SELECT NAME FROM HT_DEPT WHERE ID = 12"));
            assertEquals(where, "Z", single("SELECT NAME FROM HT_DEPT WHERE ID = 11"));
            // every row has one open version, with its values
            for (long id : new long[] {11, 12}) {
                assertEquals(where + " " + id, single("SELECT NAME FROM HT_DEPT WHERE ID = " + id),
                        single("SELECT NAME FROM HT_DEPT_HIST WHERE ID = " + id + " AND ROW_END IS NULL"));
            }
            assertEquals(where, isDelete ? 0 : 1, count("HT_DEPT_HIST WHERE ID = 10 AND ROW_END IS NULL"));
            assertEquals(where, count("HT_DEPT"), count("HT_DEPT_HIST WHERE ROW_END IS NULL"));
            assertEquals(where, 0, count("HT_DEPT_HIST WHERE ROW_END < ROW_START"));
        }
    }

    /**
     * A bulk query that ends a version another transaction started after this transaction's time is refused,
     * as for a change of an object: for an update, a delete, and the join and collection rows a delete removes.
     */
    @Test
    public void testBulkQueriesOverlappingTransactionsAreRefused() {
        for (EntityManagerFactory factory : factories()) {
            createTables();
            inTransaction(factory, em -> {
                em.persist(new HDepartment(1, "A"));
                em.persist(new HDepartment(2, "B"));
                em.persist(new HProject(5, "P5"));
                em.persist(new HEmployee(10, "Ann", 100));
                em.persist(new HEmployee(11, "Bob", 100));
            });
            pause();
            RuntimeException refused = commitAfterOtherTransaction(factory,
                    first -> first.find(HDepartment.class, 1L).setName("A1"),
                    second -> second.find(HDepartment.class, 2L).setName("B1"),
                    first -> first.createQuery("UPDATE HDepartment d SET d.name = 'X' WHERE d.id = 2").executeUpdate());
            assertRefused(factory, refused);
            assertEquals("B1", single("SELECT NAME FROM HT_DEPT WHERE ID = 2"));
            pause();
            refused = commitAfterOtherTransaction(factory,
                    first -> first.find(HDepartment.class, 1L).setName("A2"),
                    second -> second.find(HDepartment.class, 2L).setName("B2"),
                    first -> first.createQuery("DELETE FROM HDepartment d WHERE d.id = 2").executeUpdate());
            assertRefused(factory, refused);
            assertEquals(1, count("HT_DEPT WHERE ID = 2"));
            assertNull(single("SELECT ROW_END FROM HT_DEPT_HIST WHERE ID = 2 AND NAME = 'B2'"));
            assertEquals(0, count("HT_DEPT_HIST WHERE ROW_END < ROW_START"));
            pause();
            refused = commitAfterOtherTransaction(factory,
                    first -> first.find(HDepartment.class, 1L).setName("A3"),
                    second -> {
                        HEmployee bob = second.find(HEmployee.class, 11L);
                        bob.getProjects().add(second.find(HProject.class, 5L));
                        bob.getNicknames().add("B");
                    },
                    first -> first.createQuery("DELETE FROM HEmployee e WHERE e.id = 11").executeUpdate());
            assertRefused(factory, refused);
            assertEquals(1, count("HT_EMP WHERE ID = 11"));
            assertNull(single("SELECT ROW_END FROM HT_EMP_PROJ_HIST WHERE EMP_ID = 11"));
            assertNull(single("SELECT ROW_END FROM HT_EMP_NICK_HIST WHERE EMP_ID = 11"));
            assertEquals(0, count("HT_EMP_PROJ_HIST WHERE ROW_END < ROW_START"));
            assertEquals(0, count("HT_EMP_NICK_HIST WHERE ROW_END < ROW_START"));
        }
    }

    /**
     * Bulk updates and deletes in one transaction: a second update of a row updates the version the first started,
     * and a delete after an update removes it, so the row's last version ends at the transaction's time.
     * Updates that select no rows, or that set the values the rows have, write no history; NULL is written and
     * selected like any value.
     */
    @Test
    public void testBulkQueriesInOneTransaction() {
        for (EntityManagerFactory factory : factories()) {
            createTables();
            inTransaction(factory, em -> {
                em.persist(new HEmployee(10, "Ann", 100));
                HEmployee bob = new HEmployee(11, "Bob", 100);
                bob.setNote("note");
                em.persist(bob);
            });
            pause();
            inTransaction(factory, em -> {
                assertEquals(0, em.createQuery("UPDATE HEmployee e SET e.salary = 1 WHERE e.id = -1").executeUpdate());
                assertEquals(0, em.createQuery("DELETE FROM HEmployee e WHERE e.id = -1").executeUpdate());
                assertEquals(2, em.createQuery("UPDATE HEmployee e SET e.salary = 100").executeUpdate());
            });
            assertEquals(factory.toString(), 2, count("HT_EMP_HIST"));
            pause();
            inTransaction(factory, em -> {
                assertEquals(2, em.createQuery("UPDATE HEmployee e SET e.salary = 200, e.note = NULL").executeUpdate());
                assertEquals(2, em.createQuery("UPDATE HEmployee e SET e.salary = 300 WHERE e.note IS NULL").executeUpdate());
                assertEquals(1, em.createQuery("UPDATE HEmployee e SET e.salary = :salary WHERE e.id = :id")
                        .setParameter("salary", null).setParameter("id", 11L).executeUpdate());
            });
            List<Object[]> notes = rows("SELECT ID, NOTE, ROW_END FROM HT_EMP_X_HIST ORDER BY ID, ROW_START");
            assertEquals(factory + " " + describe(notes), 3, notes.size());
            assertNull("unchanged", notes.get(0)[2]);
            assertEquals("note", notes.get(1)[1]);
            assertNotNull(notes.get(1)[2]);
            assertNull("NULL is written", notes.get(2)[1]);
            assertNull(notes.get(2)[2]);
            assertNull(single("SELECT SALARY FROM HT_EMP_HIST WHERE ID = 11 AND ROW_END IS NULL"));
            pause();
            inTransaction(factory, em -> {
                assertEquals(1, em.createQuery("UPDATE HEmployee e SET e.salary = 400 WHERE e.id = 10").executeUpdate());
                assertEquals(1, em.createQuery("UPDATE HEmployee e SET e.salary = 500 WHERE e.id = 10").executeUpdate());
                assertEquals(1, em.createQuery("DELETE FROM HEmployee e WHERE e.salary IS NULL").executeUpdate());
                assertEquals(1, em.createQuery("DELETE FROM HEmployee e WHERE e.salary = 500").executeUpdate());
            });
            assertEquals(0, count("HT_EMP"));
            assertEquals(0, count("HT_EMP_HIST WHERE ROW_END IS NULL"));
            assertEquals(0, count("HT_EMP_X_HIST WHERE ROW_END IS NULL"));
            List<Object[]> ann = rows("SELECT SALARY, ROW_START, ROW_END FROM HT_EMP_HIST WHERE ID = 10 ORDER BY ROW_START");
            assertEquals(factory + " " + describe(ann), 2, ann.size());
            assertEquals("updated in place, then removed: the last version ends at the delete", 300, ((Number) ann.get(1)[0]).intValue());
            List<Object[]> bob = rows("SELECT SALARY, ROW_START, ROW_END FROM HT_EMP_HIST WHERE ID = 11 ORDER BY ROW_START");
            assertEquals(factory + " " + describe(bob), 2, bob.size());
            assertEquals(toTimestamp(ann.get(1)[2]), toTimestamp(bob.get(1)[2]));
            assertEquals(0, count("HT_EMP_HIST WHERE ROW_END < ROW_START"));
        }
    }

    /**
     * Transactions that run bulk updates of the same rows at the same time: each row's versions follow each
     * other, without gaps or overlaps, and the last one holds the row's values. A transaction refused because
     * another committed a version after its time is retried, as is one the database chose as a deadlock victim.
     */
    @Test
    public void testConcurrentBulkUpdates() throws Exception {
        for (EntityManagerFactory factory : factories()) {
            createTables();
            inTransaction(factory, em -> {
                for (long id = 1; id <= 3; id++) {
                    em.persist(new HEmployee(id, "E" + id, 0));
                }
            });
            int threads = 3;
            int rounds = 4;
            java.util.concurrent.ExecutorService executor = java.util.concurrent.Executors.newFixedThreadPool(threads);
            try {
                List<java.util.concurrent.Future<Integer>> results = new ArrayList<>();
                for (int t = 0; t < threads; t++) {
                    results.add(executor.submit(() -> {
                        int retries = 0;
                        for (int round = 0; round < rounds; round++) {
                            while (true) {
                                try {
                                    inTransaction(factory, em -> em.createQuery("UPDATE HEmployee e SET e.salary = e.salary + 1").executeUpdate());
                                    break;
                                } catch (RuntimeException retry) {
                                    if (++retries > 50) {
                                        throw retry;
                                    }
                                    pause();
                                }
                            }
                        }
                        return retries;
                    }));
                }
                for (java.util.concurrent.Future<Integer> result : results) {
                    result.get(5, java.util.concurrent.TimeUnit.MINUTES);
                }
            } finally {
                executor.shutdownNow();
            }
            for (long id = 1; id <= 3; id++) {
                List<Object[]> versions = rows("SELECT SALARY, ROW_START, ROW_END FROM HT_EMP_HIST WHERE ID = " + id + " ORDER BY ROW_START");
                assertEquals(factory + " " + id + " " + describe(versions), threads * rounds, ((Number) single("SELECT SALARY FROM HT_EMP WHERE ID = " + id)).intValue());
                assertEquals(factory + " " + describe(versions), threads * rounds + 1, versions.size());
                for (int i = 0; i < versions.size(); i++) {
                    assertEquals(describe(versions), i, ((Number) versions.get(i)[0]).intValue());
                    if (i + 1 < versions.size()) {
                        assertEquals(describe(versions), toTimestamp(versions.get(i)[2]), toTimestamp(versions.get(i + 1)[1]));
                    } else {
                        assertNull(versions.get(i)[2]);
                    }
                }
            }
        }
    }

    @Emf(name = "historyBulkModels", createTables = DDLGen.NONE,
            classes = {HAsset.class, HCar.class, HPart.class},
            properties = {
                    @Property(name = "eclipselink.session.customizer", value = "org.eclipse.persistence.jpa.test.history.TestHistoryTransactionTime$BulkModels"),
                    @Property(name = "eclipselink.cache.shared.default", value = "false")})
    private EntityManagerFactory bulkModelsEmf;

    /** History policies for single table inheritance and a composite primary key. */
    public static class BulkModels implements SessionCustomizer {
        @Override
        public void customize(Session session) {
            LocalTime local = new LocalTime();
            local.customize(session.getDescriptor(HAsset.class), "HT_ASSET", "HT_ASSET_HIST");
            local.customize(session.getDescriptor(HPart.class), "HT_PART", "HT_PART_HIST");
        }
    }

    @Entity(name = "HAsset")
    @Table(name = "HT_ASSET")
    @Inheritance(strategy = InheritanceType.SINGLE_TABLE)
    @DiscriminatorColumn(name = "DTYPE")
    public static class HAsset {
        @Id
        Long id;
        String name;

        public HAsset() {
        }

        HAsset(long id, String name) {
            this.id = id;
            this.name = name;
        }
    }

    @Entity(name = "HCar")
    public static class HCar extends HAsset {
        Integer seats;

        public HCar() {
        }

        HCar(long id, String name, int seats) {
            super(id, name);
            this.seats = seats;
        }
    }

    public static class HPartId implements java.io.Serializable {
        public String maker;
        public Long partNo;

        @Override
        public boolean equals(Object other) {
            return (other instanceof HPartId id) && java.util.Objects.equals(maker, id.maker) && java.util.Objects.equals(partNo, id.partNo);
        }

        @Override
        public int hashCode() {
            return java.util.Objects.hash(maker, partNo);
        }
    }

    @Entity(name = "HPart")
    @Table(name = "HT_PART")
    @jakarta.persistence.IdClass(HPartId.class)
    public static class HPart {
        @Id
        String maker;
        @Id
        Long partNo;
        Integer price;

        public HPart() {
        }

        HPart(String maker, long partNo, int price) {
            this.maker = maker;
            this.partNo = partNo;
            this.price = price;
        }
    }

    private void createBulkModelTables() {
        dropBulkModelTables();
        String ts = timestampType();
        String period = ", ROW_START " + ts + " NOT NULL, ROW_END " + ts;
        String asset = "ID BIGINT NOT NULL, DTYPE VARCHAR(31), NAME VARCHAR(40), SEATS INTEGER";
        execute("CREATE TABLE HT_ASSET (" + asset + ", PRIMARY KEY (ID))");
        execute("CREATE TABLE HT_ASSET_HIST (" + asset + period + ", PRIMARY KEY (ID, ROW_START))");
        String part = "MAKER VARCHAR(20) NOT NULL, PARTNO BIGINT NOT NULL, PRICE INTEGER";
        execute("CREATE TABLE HT_PART (" + part + ", PRIMARY KEY (MAKER, PARTNO))");
        execute("CREATE TABLE HT_PART_HIST (" + part + period + ", PRIMARY KEY (MAKER, PARTNO, ROW_START))");
    }

    private void dropBulkModelTables() {
        for (String table : new String[] {"HT_ASSET_HIST", "HT_ASSET", "HT_PART_HIST", "HT_PART"}) {
            try {
                execute("DROP TABLE " + table);
            } catch (RuntimeException notThere) {
                // nothing to drop
            }
        }
    }

    /**
     * Single table inheritance: a bulk update or delete of the root class writes the columns its subclasses map,
     * in new versions and in the versions rows are missing; a bulk update of a subclass changes only its rows.
     */
    @Test
    public void testBulkQueriesSingleTableInheritance() {
        createBulkModelTables();
        try {
            inTransaction(bulkModelsEmf, em -> {
                em.persist(new HCar(1, "A", 4));
                em.persist(new HAsset(2, "A"));
            });
            assertEquals(1, count("HT_ASSET_HIST WHERE SEATS = 4 AND ROW_END IS NULL"));
            execute("INSERT INTO HT_ASSET (ID, DTYPE, NAME, SEATS) VALUES (3, 'HCar', 'A', 2)");
            pause();
            inTransaction(bulkModelsEmf, em -> assertEquals(3, em.createQuery("UPDATE HAsset a SET a.name = 'B'").executeUpdate()));
            assertEquals(1, count("HT_ASSET_HIST WHERE ID = 1 AND NAME = 'B' AND SEATS = 4 AND ROW_END IS NULL"));
            assertEquals(1, count("HT_ASSET_HIST WHERE ID = 2 AND NAME = 'B' AND SEATS IS NULL AND ROW_END IS NULL"));
            assertEquals("missing version", 1, count("HT_ASSET_HIST WHERE ID = 3 AND NAME = 'A' AND SEATS = 2 AND ROW_END IS NOT NULL"));
            assertEquals(1, count("HT_ASSET_HIST WHERE ID = 3 AND NAME = 'B' AND SEATS = 2 AND ROW_END IS NULL"));
            pause();
            inTransaction(bulkModelsEmf, em -> assertEquals(2, em.createQuery("UPDATE HCar c SET c.seats = 5").executeUpdate()));
            assertEquals("not a car", 2, count("HT_ASSET_HIST WHERE ID = 2"));
            assertEquals(2, count("HT_ASSET_HIST WHERE SEATS = 5 AND NAME = 'B' AND ROW_END IS NULL"));
            execute("INSERT INTO HT_ASSET (ID, DTYPE, NAME, SEATS) VALUES (4, 'HCar', 'C', 7)");
            pause();
            inTransaction(bulkModelsEmf, em -> assertEquals(4, em.createQuery("DELETE FROM HAsset a").executeUpdate()));
            assertEquals(0, count("HT_ASSET"));
            assertEquals(0, count("HT_ASSET_HIST WHERE ROW_END IS NULL"));
            assertEquals("missing version", 1, count("HT_ASSET_HIST WHERE ID = 4 AND NAME = 'C' AND SEATS = 7"));
        } finally {
            dropBulkModelTables();
        }
    }

    /** A composite primary key: bulk queries change, and write the history of, only the rows they select. */
    @Test
    public void testBulkQueriesCompositeKey() {
        createBulkModelTables();
        try {
            inTransaction(bulkModelsEmf, em -> {
                em.persist(new HPart("ACME", 1, 10));
                em.persist(new HPart("ACME", 2, 20));
                em.persist(new HPart("BOLT", 1, 30));
            });
            pause();
            inTransaction(bulkModelsEmf, em -> assertEquals(2, em.createQuery("UPDATE HPart p SET p.price = p.price + 1 WHERE p.partNo = 1").executeUpdate()));
            assertEquals(1, count("HT_PART_HIST WHERE MAKER = 'ACME' AND PARTNO = 2"));
            assertEquals(1, count("HT_PART_HIST WHERE MAKER = 'ACME' AND PARTNO = 1 AND PRICE = 11 AND ROW_END IS NULL"));
            assertEquals(1, count("HT_PART_HIST WHERE MAKER = 'BOLT' AND PARTNO = 1 AND PRICE = 31 AND ROW_END IS NULL"));
            pause();
            inTransaction(bulkModelsEmf, em -> assertEquals(1, em.createQuery("DELETE FROM HPart p WHERE p.maker = :maker AND p.partNo = 1")
                    .setParameter("maker", "ACME").executeUpdate()));
            assertEquals(2, count("HT_PART"));
            assertEquals(0, count("HT_PART_HIST WHERE MAKER = 'ACME' AND PARTNO = 1 AND ROW_END IS NULL"));
            assertEquals(2, count("HT_PART_HIST WHERE ROW_END IS NULL"));
        } finally {
            dropBulkModelTables();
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

    /**
     * Writing history leaves the descriptor's primary key expression, which all threads share, as it was: adding
     * the start or end field to its builder while another thread prints it threw ConcurrentModificationException.
     */
    @Test
    public void testSharedKeyExpressionIsNotChanged() {
        for (EntityManagerFactory factory : factories()) {
            createTables();
            inTransaction(factory, em -> em.persist(new HEmployee(10, "Ann", 100)));
            pause();
            inTransaction(factory, em -> em.find(HEmployee.class, 10L).setSalary(110));
            pause();
            inTransaction(factory, em -> {
                HEmployee ann = em.find(HEmployee.class, 10L);
                ann.setSalary(120);
                em.flush();
                ann.setName("Annie");
            });
            pause();
            inTransaction(factory, em -> em.remove(em.find(HEmployee.class, 10L)));
            ClassDescriptor descriptor = session(factory).getDescriptor(HEmployee.class);
            HistoryPolicy policy = descriptor.getHistoryPolicy();
            org.eclipse.persistence.internal.expressions.DataExpression builder =
                    (org.eclipse.persistence.internal.expressions.DataExpression) descriptor.getObjectBuilder().getPrimaryKeyExpression().getBuilder();
            assertNull(factory + ": end field added to the shared key expression", builder.existingDerivedField(policy.getEndFields().get(0)));
            assertNull(factory + ": start field added to the shared key expression", builder.existingDerivedField(policy.getStartFields().get(0)));
        }
    }

    /** The history tables that a transaction can write. */
    private static final String[] HISTORY_TABLES = {"HT_EMP_HIST", "HT_EMP_X_HIST", "HT_EMP_PROJ_HIST", "HT_EMP_NICK_HIST",
            "HT_DEPT_HIST", "HT_PERSON_HIST", "HT_MANAGER_HIST"};

    /**
     * A historical session at a fixed time reads the whole object graph as it was after the last transaction
     * that committed before that time: every table, secondary table, join table and collection table, and
     * every relationship navigated, all of one transaction or none of it. Checked at, between and before the
     * time of each transaction, including one with two flushes, one that inserts and deletes an employee, and
     * the delete of the employee.
     */
    @Test
    public void testHistoricalSessionReadsOneTransactionAtATime() {
        for (EntityManagerFactory factory : factories()) {
            createTables();
            Map<Timestamp, String> states = new TreeMap<>();
            inTransaction(factory, em -> {
                HDepartment sales = new HDepartment(1, "Sales");
                em.persist(sales);
                em.persist(new HDepartment(2, "Support"));
                HProject p1 = new HProject(1, "P1");
                em.persist(p1);
                em.persist(new HProject(2, "P2"));
                em.persist(new HProject(3, "P3"));
                HEmployee ann = new HEmployee(10, "Ann", 100);
                ann.getAddress().setCity("Toronto");
                ann.getAddress().setStreet("Main");
                ann.setNote("n1");
                ann.setDept(sales);
                ann.getProjects().add(p1);
                ann.getNicknames().add("Annie");
                em.persist(ann);
            });
            states.put(lastHistoryTime(), current(factory, 10L));
            pause();
            inTransaction(factory, em -> {
                HEmployee ann = em.find(HEmployee.class, 10L);
                ann.setSalary(110);
                em.flush();
                pause();
                ann.getProjects().add(em.find(HProject.class, 2L));
                ann.getNicknames().add("A");
                ann.setSalary(115);
            });
            states.put(lastHistoryTime(), current(factory, 10L));
            pause();
            inTransaction(factory, em -> {
                HEmployee ann = em.find(HEmployee.class, 10L);
                ann.getDept().setName("Sales East");
                ann.getAddress().setCity("Ottawa");
                ann.getProjects().remove(0);
                ann.setNote("n2");
            });
            states.put(lastHistoryTime(), current(factory, 10L));
            pause();
            inTransaction(factory, em -> {
                HEmployee ann = em.find(HEmployee.class, 10L);
                ann.setDept(em.find(HDepartment.class, 2L));
                ann.getNicknames().clear();
                ann.setAddress(null);
                ann.getProjects().add(em.find(HProject.class, 3L));
            });
            states.put(lastHistoryTime(), current(factory, 10L));
            pause();
            inTransaction(factory, em -> {
                HEmployee bob = new HEmployee(11, "Bob", 50);
                bob.getNicknames().add("B");
                em.persist(bob);
                em.flush();
                em.remove(bob);
                em.find(HEmployee.class, 10L).setSalary(120);
            });
            states.put(lastHistoryTime(), current(factory, 10L));
            pause();
            inTransaction(factory, em -> em.remove(em.find(HEmployee.class, 10L)));
            states.put(lastHistoryTime(), null);

            List<Timestamp> times = new ArrayList<>(states.keySet());
            assertEquals(factory + ": one time per transaction " + times, 6, times.size());
            assertEquals("before the first transaction", null, pastState(factory, earlier(times.get(0)), 10L));
            for (int i = 0; i < times.size(); i++) {
                Timestamp time = times.get(i);
                String expected = states.get(time);
                assertEquals(factory + ": as of transaction " + (i + 1), expected, pastState(factory, time, 10L));
                if (i + 1 < times.size()) {
                    assertEquals(factory + ": between transactions " + (i + 1) + " and " + (i + 2), expected,
                            pastState(factory, between(time, times.get(i + 1)), 10L));
                    assertEquals(factory + ": just before transaction " + (i + 2), expected,
                            pastState(factory, earlier(times.get(i + 1)), 10L));
                }
                assertEquals("an employee inserted and deleted in one transaction is never seen", null,
                        pastState(factory, time, 11L));
                assertEquals(factory + ": employees as of transaction " + (i + 1), expected == null ? 0 : 1,
                        pastEmployees(factory, time, null).size());
                assertEquals(factory + ": employees in Ottawa as of transaction " + (i + 1),
                        expected != null && expected.contains("address Ottawa/") ? 1 : 0, pastInCity(factory, time, "Ottawa"));
            }
        }
    }

    /**
     * A query that a historical session runs selects by the past values, and the objects it returns are those of
     * that time; an object read twice is the same instance; and the session refuses to write.
     */
    @Test
    public void testHistoricalSessionQueriesAndIdentity() {
        for (EntityManagerFactory factory : factories()) {
            createTables();
            inTransaction(factory, em -> {
                HDepartment sales = new HDepartment(1, "Sales");
                em.persist(sales);
                for (int id = 1; id <= 3; id++) {
                    HEmployee employee = new HEmployee(id, "E" + id, 100 * id);
                    employee.setDept(sales);
                    em.persist(employee);
                }
            });
            Timestamp first = lastHistoryTime();
            pause();
            inTransaction(factory, em -> {
                em.find(HEmployee.class, 1L).setSalary(500);
                em.find(HEmployee.class, 3L).setSalary(50);
                em.find(HDepartment.class, 1L).setName("Sales East");
            });
            Timestamp second = lastHistoryTime();

            assertEquals(factory.toString(), List.of(2L, 3L), pastEmployees(factory, first, 150));
            assertEquals(factory.toString(), List.of(1L, 2L), pastEmployees(factory, second, 150));

            ClientSession client = JpaHelper.getServerSession(factory).acquireClientSession();
            try {
                Session past = client.acquireHistoricalSession(new AsOfClause(first));
                HEmployee one = (HEmployee) past.readObject(HEmployee.class, new ExpressionBuilder().get("id").equal(1L));
                HEmployee again = (HEmployee) past.readObject(HEmployee.class, new ExpressionBuilder().get("id").equal(1L));
                assertTrue("one instance per object in a historical session", one == again);
                assertEquals(Integer.valueOf(100), one.getSalary());
                HEmployee two = (HEmployee) past.readObject(HEmployee.class, new ExpressionBuilder().get("id").equal(2L));
                assertTrue("employees share their past department", one.getDept() == two.getDept());
                assertEquals("Sales", one.getDept().getName());
                try {
                    past.acquireUnitOfWork();
                    org.junit.Assert.fail("a historical session must not write");
                } catch (RuntimeException expected) {
                    // refused
                }
            } finally {
                client.release();
            }
            try (EntityManager em = factory.createEntityManager()) {
                assertEquals("the current state is not replaced", Integer.valueOf(500), em.find(HEmployee.class, 1L).getSalary());
                assertEquals("Sales East", em.find(HEmployee.class, 1L).getDept().getName());
            }
        }
    }

    /**
     * Rows that existed before history, copied into the history tables once as the guide says: a historical session
     * reads the whole previous graph before the first change and the whole new one after it, and nothing before
     * the copy.
     */
    @Test
    public void testHistoricalSessionReadsCopiedExistingRows() {
        for (EntityManagerFactory factory : factories()) {
            createTables();
            existingEmployee();
            // a whole second: SQL Server reads a literal with milliseconds as DATETIME, in steps of 1/300 s
            Timestamp copied = new Timestamp((System.currentTimeMillis() - 3_600_000) / 1000 * 1000);
            copyIntoHistory(copied);
            String before = current(factory, 10L);
            pause();
            changeExistingEmployee(factory);
            Timestamp time = lastHistoryTime();
            String after = current(factory, 10L);
            assertEquals(factory + ": the copied state", before, pastState(factory, earlier(time), 10L));
            assertEquals(factory + ": just after the copy", before, pastState(factory, secondLater(copied), 10L));
            assertEquals(factory.toString(), after, pastState(factory, time, 10L));
            assertEquals(factory + ": before the copy", null, pastState(factory, secondEarlier(copied), 10L));
            for (String table : HISTORY_TABLES) {
                for (Object[] row : rows("SELECT ROW_START FROM " + table)) {
                    assertTrue("no missing version is needed in " + table, !unknownStart().equals(toTimestamp(row[0])));
                }
            }
        }
    }

    /**
     * Rows that existed before history and were not copied: a historical session sees only the rows that a
     * transaction changed (with their missing versions), not the rows no transaction has changed yet.
     */
    @Test
    public void testHistoricalSessionWithoutCopiedRows() {
        for (EntityManagerFactory factory : factories()) {
            createTables();
            existingEmployee();
            pause();
            changeExistingEmployee(factory);
            Timestamp time = lastHistoryTime();
            String past = pastState(factory, earlier(time), 10L);
            assertTrue(factory + ": " + past, past.startsWith("Ann, salary 100, address Toronto/Main, note old, dept null, projects ["));
            assertTrue("only the removed project and nickname have a version: " + past,
                    past.matches(".*projects \\[[56]\\], nicknames \\[A\\]"));
            String now = pastState(factory, time, 10L);
            assertEquals(factory.toString(), "Ann, salary 200, address Ottawa/Main, note new, dept null, projects [], nicknames []", now);
            assertEquals(factory + ": before the unknown start", null, pastState(factory, secondEarlier(unknownStart()), 10L));
        }
    }

    private static void changeExistingEmployee(EntityManagerFactory factory) {
        inTransaction(factory, em -> {
            HEmployee ann = em.find(HEmployee.class, 10L);
            ann.setSalary(200);
            ann.getAddress().setCity("Ottawa");
            ann.setNote("new");
            ann.setDept(em.find(HDepartment.class, 2L));
            ann.getProjects().remove(0);
            ann.getNicknames().remove("A");
        });
    }

    /** Copies the current rows into the history tables as open versions, as the guide describes. */
    private void copyIntoHistory(Timestamp start) {
        String ts = "CAST(? AS " + timestampType() + ")";
        String[][] tables = {{"HT_DEPT", "ID, NAME"}, {"HT_EMP", "ID, NAME, SALARY, CITY, STREET, DEPT_ID"}, {"HT_EMP_X", "ID, NOTE"},
                {"HT_EMP_PROJ", "EMP_ID, PROJ_ID"}, {"HT_EMP_NICK", "EMP_ID, NICK"}};
        for (String[] table : tables) {
            inTransaction(localEmf, em -> em.createNativeQuery("INSERT INTO " + table[0] + "_HIST (" + table[1] + ", ROW_START) SELECT "
                    + table[1] + ", " + ts + " FROM " + table[0]).setParameter(1, start).executeUpdate());
        }
    }

    /** A historical session reads a JOINED subclass from the history tables of both of its tables, as of one time. */
    @Test
    public void testHistoricalSessionReadsJoinedSubclass() {
        for (EntityManagerFactory factory : factories()) {
            createTables();
            inTransaction(factory, em -> em.persist(new HManager(20, "Bob", 1)));
            Timestamp first = lastHistoryTime();
            pause();
            inTransaction(factory, em -> {
                HManager bob = em.find(HManager.class, 20L);
                bob.setName("Robert");
                bob.setGrade(2);
            });
            Timestamp second = lastHistoryTime();
            pause();
            inTransaction(factory, em -> em.find(HManager.class, 20L).setGrade(3));
            Timestamp third = lastHistoryTime();
            assertEquals(factory.toString(), "HManager Bob 1", pastPerson(factory, first, 20L));
            assertEquals(factory.toString(), "HManager Robert 2", pastPerson(factory, second, 20L));
            assertEquals(factory.toString(), "HManager Robert 2", pastPerson(factory, earlier(third), 20L));
            assertEquals(factory.toString(), "HManager Robert 3", pastPerson(factory, third, 20L));
            assertEquals(factory.toString(), null, pastPerson(factory, earlier(first), 20L));
        }
    }

    /** The latest time that any transaction wrote to a history table. */
    private Timestamp lastHistoryTime() {
        Timestamp last = null;
        for (String table : HISTORY_TABLES) {
            for (Object[] row : rows("SELECT MAX(ROW_START), MAX(ROW_END) FROM " + table)) {
                for (Object value : row) {
                    if (value != null && (last == null || after(value, last))) {
                        last = toTimestamp(value);
                    }
                }
            }
        }
        return last;
    }

    private static Timestamp earlier(Timestamp time) {
        // 5 ms earlier: SQL Server reads a literal with milliseconds (bind parameters off) as DATETIME, in steps of
        // 1/300 s, so a millisecond earlier can round to the time itself. Transactions are 20 ms apart.
        return new Timestamp(time.getTime() - 5);
    }

    /**
     * A second earlier, for a time in whole seconds: SQL Server reads a literal with milliseconds (bind parameters
     * off) as DATETIME, which can round it up to the time itself.
     */
    private static Timestamp secondEarlier(Timestamp time) {
        return new Timestamp(time.getTime() - 1000);
    }

    private static Timestamp secondLater(Timestamp time) {
        return new Timestamp(time.getTime() + 1000);
    }

    private static Timestamp between(Timestamp from, Timestamp to) {
        return new Timestamp((from.getTime() + to.getTime()) / 2);
    }

    /** The current state of an employee and of what it refers to. */
    private static String current(EntityManagerFactory factory, long id) {
        try (EntityManager em = factory.createEntityManager()) {
            return describe(em.find(HEmployee.class, id));
        }
    }

    /** The state of an employee and of what it refers to, read with a historical session. */
    private static String pastState(EntityManagerFactory factory, Timestamp time, long id) {
        ClientSession client = JpaHelper.getServerSession(factory).acquireClientSession();
        try {
            Session past = client.acquireHistoricalSession(new AsOfClause(time));
            return describe((HEmployee) past.readObject(HEmployee.class, new ExpressionBuilder().get("id").equal(id)));
        } finally {
            client.release();
        }
    }

    /** The ids of the employees, with a salary above a minimum if one is given, read with a historical session. */
    private static List<Long> pastEmployees(EntityManagerFactory factory, Timestamp time, Integer minimum) {
        ClientSession client = JpaHelper.getServerSession(factory).acquireClientSession();
        try {
            Session past = client.acquireHistoricalSession(new AsOfClause(time));
            ExpressionBuilder builder = new ExpressionBuilder();
            List<?> employees = minimum == null ? past.readAllObjects(HEmployee.class)
                    : past.readAllObjects(HEmployee.class, builder.get("salary").greaterThan(minimum));
            return employees.stream().map(e -> ((HEmployee) e).getId()).sorted().toList();
        } finally {
            client.release();
        }
    }

    /** The number of employees in a city, with a ReadAllQuery run in a historical session. */
    private static int pastInCity(EntityManagerFactory factory, Timestamp time, String city) {
        ClientSession client = JpaHelper.getServerSession(factory).acquireClientSession();
        try {
            Session past = client.acquireHistoricalSession(new AsOfClause(time));
            ReadAllQuery query = new ReadAllQuery(HEmployee.class);
            query.setSelectionCriteria(query.getExpressionBuilder().get("address").get("city").equal(city));
            return ((List<?>) past.executeQuery(query)).size();
        } finally {
            client.release();
        }
    }

    private static String pastPerson(EntityManagerFactory factory, Timestamp time, long id) {
        ClientSession client = JpaHelper.getServerSession(factory).acquireClientSession();
        try {
            Session past = client.acquireHistoricalSession(new AsOfClause(time));
            HPerson person = (HPerson) past.readObject(HPerson.class, new ExpressionBuilder().get("id").equal(id));
            if (person == null) {
                return null;
            }
            return person.getClass().getSimpleName() + " " + person.getName()
                    + (person instanceof HManager manager ? " " + manager.getGrade() : "");
        } finally {
            client.release();
        }
    }

    private static String describe(HEmployee employee) {
        if (employee == null) {
            return null;
        }
        HAddress address = employee.getAddress();
        List<Long> projects = employee.getProjects().stream().map(HProject::getId).sorted().toList();
        List<String> nicknames = employee.getNicknames().stream().sorted().toList();
        return employee.getName() + ", salary " + employee.getSalary()
                + ", address " + (address == null ? null : address.getCity() + "/" + address.getStreet())
                + ", note " + employee.getNote()
                + ", dept " + (employee.getDept() == null ? null : employee.getDept().getName())
                + ", projects " + projects + ", nicknames " + nicknames;
    }

    private List<EntityManagerFactory> factories() {
        return List.of(localEmf, databaseEmf, batchEmf, unboundEmf);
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

        String getName() {
            return name;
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

        void setStreet(String street) {
            this.street = street;
        }

        String getCity() {
            return city;
        }

        String getStreet() {
            return street;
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

        void setAddress(HAddress address) {
            this.address = address;
        }

        HAddress getAddress() {
            return address;
        }

        Long getId() {
            return id;
        }

        String getName() {
            return name;
        }

        Integer getSalary() {
            return salary;
        }

        String getNote() {
            return note;
        }

        HDepartment getDept() {
            return dept;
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

        String getName() {
            return name;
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
