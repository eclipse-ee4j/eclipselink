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
//     12/30/2026-6.0 Doug Clarke
//       - #3600: history start and end fields named with their history table, JOINED subclass tables
// Generated with the assistance of Claude Code (Anthropic)
package org.eclipse.persistence.jpa.test.history;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Consumer;

import jakarta.persistence.DiscriminatorColumn;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Id;
import jakarta.persistence.Inheritance;
import jakarta.persistence.SecondaryTable;
import jakarta.persistence.InheritanceType;
import jakarta.persistence.Table;

import org.eclipse.persistence.config.QueryHints;
import org.eclipse.persistence.expressions.ExpressionBuilder;
import org.eclipse.persistence.history.AsOfClause;
import org.eclipse.persistence.history.HistoryPolicy;
import org.eclipse.persistence.internal.databaseaccess.DatabasePlatform;
import org.eclipse.persistence.internal.jpa.EntityManagerFactoryImpl;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.jpa.test.framework.Property;
import org.eclipse.persistence.queries.ReadAllQuery;
import org.eclipse.persistence.sessions.Session;
import org.eclipse.persistence.sessions.SessionCustomizer;
import org.eclipse.persistence.sessions.server.ClientSession;
import org.eclipse.persistence.sessions.server.Server;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

/**
 * A {@link HistoryPolicy} whose start and end fields are named with their history table, each history
 * table with its own column names, on a JOINED hierarchy of three levels where only the root has a policy.
 * Before, fields named with a history table were dropped, and the subclass tables used the root's first
 * fields, so their history SQL named columns that do not exist. An entity with a secondary table has
 * the same kind of policy, and historical sessions read every table of both with its own columns.
 */
@RunWith(EmfRunner.class)
public class TestHistoryQualifiedFields {

    @Emf(name = "historyQualifiedLocal", createTables = DDLGen.NONE,
            classes = {QPerson.class, QManager.class, QDirector.class, QAccount.class},
            properties = {
                    @Property(name = "eclipselink.session.customizer", value = "org.eclipse.persistence.jpa.test.history.TestHistoryQualifiedFields$NamedWithHistoryTables"),
                    @Property(name = "eclipselink.cache.shared.default", value = "false")})
    private EntityManagerFactory localEmf;

    @Emf(name = "historyQualifiedDatabase", createTables = DDLGen.NONE,
            classes = {QPerson.class, QManager.class, QDirector.class, QAccount.class},
            properties = {
                    @Property(name = "eclipselink.session.customizer", value = "org.eclipse.persistence.jpa.test.history.TestHistoryQualifiedFields$NamedWithSourceTables"),
                    @Property(name = "eclipselink.jdbc.bind-parameters", value = "false"),
                    @Property(name = "eclipselink.cache.shared.default", value = "false")})
    private EntityManagerFactory databaseEmf;

    @Emf(name = "historyQualifiedBatch", createTables = DDLGen.NONE,
            classes = {QPerson.class, QManager.class, QDirector.class, QAccount.class},
            properties = {
                    @Property(name = "eclipselink.session.customizer", value = "org.eclipse.persistence.jpa.test.history.TestHistoryQualifiedFields$NamedWithHistoryTables"),
                    @Property(name = "eclipselink.jdbc.batch-writing", value = "JDBC"),
                    @Property(name = "eclipselink.cache.shared.default", value = "false")})
    private EntityManagerFactory batchEmf;

    private static final String[] TABLES = {"HQ_DIRECTOR_HIST", "HQ_DIRECTOR", "HQ_MANAGER_HIST", "HQ_MANAGER",
            "HQ_PERSON_HIST", "HQ_PERSON", "HQ_ACCOUNT_X_HIST", "HQ_ACCOUNT_X", "HQ_ACCOUNT_HIST", "HQ_ACCOUNT"};

    /** Each history table, with the start and end columns it has. */
    private static final String[][] HISTORY = {
            {"HQ_PERSON_HIST", "ROW_START", "ROW_END"},
            {"HQ_MANAGER_HIST", "VALID_FROM", "VALID_TO"},
            {"HQ_DIRECTOR_HIST", "D_FROM", "D_TO"}};

    /** The history tables of the entity with a secondary table. */
    private static final String[][] ACCOUNT_HISTORY = {
            {"HQ_ACCOUNT_HIST", "A_FROM", "A_TO"},
            {"HQ_ACCOUNT_X_HIST", "X_FROM", "X_TO"}};

    @Before
    public void createTables() {
        dropTables();
        String ts = timestampType();
        execute("CREATE TABLE HQ_PERSON (ID BIGINT NOT NULL, DTYPE VARCHAR(31), NAME VARCHAR(40), PRIMARY KEY (ID))");
        execute("CREATE TABLE HQ_PERSON_HIST (ID BIGINT NOT NULL, DTYPE VARCHAR(31), NAME VARCHAR(40), ROW_START " + ts
                + " NOT NULL, ROW_END " + ts + ", PRIMARY KEY (ID, ROW_START))");
        execute("CREATE TABLE HQ_MANAGER (ID BIGINT NOT NULL, GRADE INTEGER, PRIMARY KEY (ID))");
        execute("CREATE TABLE HQ_MANAGER_HIST (ID BIGINT NOT NULL, GRADE INTEGER, VALID_FROM " + ts
                + " NOT NULL, VALID_TO " + ts + ", PRIMARY KEY (ID, VALID_FROM))");
        execute("CREATE TABLE HQ_DIRECTOR (ID BIGINT NOT NULL, BUDGET INTEGER, PRIMARY KEY (ID))");
        execute("CREATE TABLE HQ_DIRECTOR_HIST (ID BIGINT NOT NULL, BUDGET INTEGER, D_FROM " + ts
                + " NOT NULL, D_TO " + ts + ", PRIMARY KEY (ID, D_FROM))");
        execute("CREATE TABLE HQ_ACCOUNT (ID BIGINT NOT NULL, NAME VARCHAR(40), PRIMARY KEY (ID))");
        execute("CREATE TABLE HQ_ACCOUNT_HIST (ID BIGINT NOT NULL, NAME VARCHAR(40), A_FROM " + ts
                + " NOT NULL, A_TO " + ts + ", PRIMARY KEY (ID, A_FROM))");
        execute("CREATE TABLE HQ_ACCOUNT_X (ID BIGINT NOT NULL, NOTE VARCHAR(40), PRIMARY KEY (ID))");
        execute("CREATE TABLE HQ_ACCOUNT_X_HIST (ID BIGINT NOT NULL, NOTE VARCHAR(40), X_FROM " + ts
                + " NOT NULL, X_TO " + ts + ", PRIMARY KEY (ID, X_FROM))");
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

    /** Insert, update and delete write the versions of every level, each in its own columns, with one time. */
    @Test
    public void testVersionsOfEveryLevel() {
        for (EntityManagerFactory factory : List.of(localEmf, databaseEmf, batchEmf)) {
            createTables();
            inTransaction(factory, em -> em.persist(new QDirector(1, "Ann", 1, 10)));
            pause();
            Timestamp between = new Timestamp(System.currentTimeMillis());
            pause();
            inTransaction(factory, em -> {
                QDirector director = em.find(QDirector.class, 1L);
                director.setName("Anne");
                director.setGrade(2);
                director.setBudget(20);
            });
            for (String[] history : HISTORY) {
                List<Object[]> versions = rows("SELECT " + history[1] + ", " + history[2] + " FROM " + history[0]
                        + " WHERE ID = 1 ORDER BY " + history[1]);
                assertEquals(factory + " " + history[0], 2, versions.size());
                assertEquals(history[0], toTimestamp(versions.get(0)[1]), toTimestamp(versions.get(1)[0]));
                assertNull(history[0], versions.get(1)[1]);
                // every level has the same start and end as the root
                assertEquals(history[0], toTimestamp(single("SELECT MIN(ROW_START) FROM HQ_PERSON_HIST WHERE ID = 1")),
                        toTimestamp(versions.get(0)[0]));
            }
            assertEquals(1, ((Number) single("SELECT GRADE FROM HQ_MANAGER_HIST WHERE ID = 1 AND VALID_TO IS NOT NULL")).intValue());
            assertEquals(10, ((Number) single("SELECT BUDGET FROM HQ_DIRECTOR_HIST WHERE ID = 1 AND D_TO IS NOT NULL")).intValue());
            if (factory != databaseEmf) {
                // the local clock is the one the test reads
                try (EntityManager em = factory.createEntityManager()) {
                    QDirector past = em.createQuery("SELECT d FROM QDirector d WHERE d.id = 1", QDirector.class)
                            .setHint(QueryHints.AS_OF, between.toString())
                            .setHint(QueryHints.MAINTAIN_CACHE, "false")
                            .getSingleResult();
                    assertEquals("Ann", past.getName());
                    assertEquals(Integer.valueOf(1), past.getGrade());
                    assertEquals(Integer.valueOf(10), past.getBudget());
                }
            }
            pause();
            inTransaction(factory, em -> em.remove(em.find(QDirector.class, 1L)));
            for (String[] history : HISTORY) {
                assertEquals(factory + " " + history[0], 0,
                        count(history[0] + " WHERE ID = 1 AND " + history[2] + " IS NULL"));
                assertEquals(factory + " " + history[0], 2, count(history[0] + " WHERE ID = 1"));
            }
        }
    }

    /** A class in the middle of the hierarchy has the history tables of its own levels only. */
    @Test
    public void testMiddleLevel() {
        for (EntityManagerFactory factory : List.of(localEmf, databaseEmf, batchEmf)) {
            createTables();
            inTransaction(factory, em -> em.persist(new QManager(2, "Bob", 1)));
            pause();
            inTransaction(factory, em -> em.find(QManager.class, 2L).setGrade(3));
            // only the manager's table changed
            assertEquals(factory.toString(), 1, count("HQ_PERSON_HIST WHERE ID = 2 AND ROW_END IS NULL"));
            assertEquals(factory.toString(), 1, count("HQ_PERSON_HIST WHERE ID = 2"));
            assertEquals(factory.toString(), 2, count("HQ_MANAGER_HIST WHERE ID = 2"));
            assertEquals(factory.toString(), 0, count("HQ_DIRECTOR_HIST"));
            assertNotNull(single("SELECT VALID_TO FROM HQ_MANAGER_HIST WHERE ID = 2 AND GRADE = 1"));
            assertEquals(3, ((Number) single("SELECT GRADE FROM HQ_MANAGER_HIST WHERE ID = 2 AND VALID_TO IS NULL")).intValue());
        }
    }

    /**
     * Historical sessions read each level of the hierarchy as it was, with each history table's own columns,
     * in polymorphic reads, in reads of a subclass, and with selection criteria on a subclass column.
     */
    @Test
    public void testHistoricalSessionReadsEveryLevel() {
        // the database clock is not the one the test reads, so only the local clock factories
        for (EntityManagerFactory factory : List.of(localEmf, batchEmf)) {
            createTables();
            Timestamp beforeInsert = now();
            inTransaction(factory, em -> {
                em.persist(new QDirector(1, "Ann", 1, 10));
                em.persist(new QManager(2, "Bob", 1));
                em.persist(new QPerson(3, "Cy"));
            });
            Timestamp inserted = now();
            inTransaction(factory, em -> {
                QDirector director = em.find(QDirector.class, 1L);
                director.setName("Anne");
                director.setBudget(20);
                em.find(QManager.class, 2L).setGrade(3);
            });
            Timestamp updated = now();
            inTransaction(factory, em -> {
                // the middle level of the director only, and the root of the person only
                em.find(QDirector.class, 1L).setGrade(2);
                em.find(QPerson.class, 3L).setName("Cyd");
            });
            Timestamp updatedAgain = now();
            inTransaction(factory, em -> em.remove(em.find(QDirector.class, 1L)));

            assertEquals(factory.toString(), List.of(), describe(readAsOf(factory, QPerson.class, beforeInsert, null)));
            assertEquals(factory.toString(), List.of("1 QDirector Ann 1 10", "2 QManager Bob 1", "3 QPerson Cy"),
                    describe(readAsOf(factory, QPerson.class, inserted, null)));
            assertEquals(factory.toString(), List.of("1 QDirector Anne 1 20", "2 QManager Bob 3", "3 QPerson Cy"),
                    describe(readAsOf(factory, QPerson.class, updated, null)));
            assertEquals(factory.toString(), List.of("1 QDirector Anne 2 20", "2 QManager Bob 3", "3 QPerson Cyd"),
                    describe(readAsOf(factory, QPerson.class, updatedAgain, null)));
            assertEquals(factory.toString(), List.of("2 QManager Bob 3", "3 QPerson Cyd"),
                    describe(readAsOf(factory, QPerson.class, now(), null)));
            assertEquals(factory.toString(), List.of("1 QDirector Ann 1 10", "2 QManager Bob 1"),
                    describe(readAsOf(factory, QManager.class, inserted, null)));
            assertEquals(factory.toString(), List.of("1 QDirector Anne 1 20"),
                    describe(readAsOf(factory, QDirector.class, updated, null)));
            // criteria on the middle level, whose history table has its own columns
            assertEquals(factory.toString(), List.of("1 QDirector Anne 1 20"),
                    describe(readAsOf(factory, QManager.class, updated, 1)));
            assertEquals(factory.toString(), List.of("1 QDirector Anne 2 20", "2 QManager Bob 3"),
                    describe(readAsOf(factory, QManager.class, updatedAgain, null)));
            assertEquals(factory.toString(), List.of(), describe(readAsOf(factory, QManager.class, updatedAgain, 1)));
        }
    }

    /**
     * An entity with a secondary table, each history table with its own columns: a change to one table
     * writes a version of that table only, and historical sessions read both tables as they were.
     */
    @Test
    public void testSecondaryTable() {
        for (EntityManagerFactory factory : List.of(localEmf, databaseEmf, batchEmf)) {
            createTables();
            inTransaction(factory, em -> em.persist(new QAccount(1, "a", "n1")));
            Timestamp inserted = now();
            inTransaction(factory, em -> em.find(QAccount.class, 1L).setNote("n2"));
            Timestamp noteChanged = now();
            inTransaction(factory, em -> em.find(QAccount.class, 1L).setName("b"));
            Timestamp nameChanged = now();
            for (String[] history : ACCOUNT_HISTORY) {
                List<Object[]> versions = rows("SELECT " + history[1] + ", " + history[2] + " FROM " + history[0]
                        + " WHERE ID = 1 ORDER BY " + history[1]);
                assertEquals(factory + " " + history[0], 2, versions.size());
                assertEquals(history[0], toTimestamp(versions.get(0)[1]), toTimestamp(versions.get(1)[0]));
                assertNull(history[0], versions.get(1)[1]);
            }
            assertEquals("n1", single("SELECT NOTE FROM HQ_ACCOUNT_X_HIST WHERE ID = 1 AND X_TO IS NOT NULL"));
            assertEquals("a", single("SELECT NAME FROM HQ_ACCOUNT_HIST WHERE ID = 1 AND A_TO IS NOT NULL"));
            // both started at the insert; the note changed first, then the name, so each version ends at its own change
            assertEquals(toTimestamp(single("SELECT A_FROM FROM HQ_ACCOUNT_HIST WHERE ID = 1 AND A_TO IS NOT NULL")),
                    toTimestamp(single("SELECT X_FROM FROM HQ_ACCOUNT_X_HIST WHERE ID = 1 AND X_TO IS NOT NULL")));
            assertTrue(toTimestamp(single("SELECT X_TO FROM HQ_ACCOUNT_X_HIST WHERE ID = 1 AND X_TO IS NOT NULL"))
                    .before(toTimestamp(single("SELECT A_TO FROM HQ_ACCOUNT_HIST WHERE ID = 1 AND A_TO IS NOT NULL"))));
            if (factory != databaseEmf) {
                assertEquals(List.of("1 a n1"), accounts(readAsOf(factory, QAccount.class, inserted, null)));
                assertEquals(List.of("1 a n2"), accounts(readAsOf(factory, QAccount.class, noteChanged, null)));
                assertEquals(List.of("1 b n2"), accounts(readAsOf(factory, QAccount.class, nameChanged, null)));
            }
            inTransaction(factory, em -> em.remove(em.find(QAccount.class, 1L)));
            for (String[] history : ACCOUNT_HISTORY) {
                assertEquals(factory + " " + history[0], 0, count(history[0] + " WHERE " + history[2] + " IS NULL"));
                assertEquals(factory + " " + history[0], 2, count(history[0]));
            }
            if (factory != databaseEmf) {
                assertEquals(List.of(), accounts(readAsOf(factory, QAccount.class, now(), null)));
                assertEquals(List.of("1 b n2"), accounts(readAsOf(factory, QAccount.class, nameChanged, null)));
            }
        }
    }

    /** One policy on the root, its fields named with the history tables, local time. */
    public static class NamedWithHistoryTables implements SessionCustomizer {
        @Override
        public void customize(Session session) {
            session.getDescriptor(QPerson.class).setHistoryPolicy(policy(HISTORY));
            session.getDescriptor(QAccount.class).setHistoryPolicy(policy(ACCOUNT_HISTORY));
        }

        HistoryPolicy policy(String[][] histories) {
            HistoryPolicy policy = new HistoryPolicy();
            for (String[] history : histories) {
                policy.addHistoryTableName(history[0].replace("_HIST", ""), history[0]);
                policy.addStartFieldName(fieldTable(history[0]) + "." + history[1]);
                policy.addEndFieldName(fieldTable(history[0]) + "." + history[2]);
            }
            configure(policy);
            return policy;
        }

        String fieldTable(String historyTable) {
            return historyTable;
        }

        void configure(HistoryPolicy policy) {
        }
    }

    /** The same, with the fields named with the source tables, database time. */
    public static class NamedWithSourceTables extends NamedWithHistoryTables {
        @Override
        String fieldTable(String historyTable) {
            return historyTable.replace("_HIST", "");
        }

        @Override
        void configure(HistoryPolicy policy) {
            policy.useDatabaseTime();
        }
    }

    /** Read the objects of a class as they were at a time with a historical session, optionally of one grade. */
    @SuppressWarnings("unchecked")
    private static <T> List<T> readAsOf(EntityManagerFactory factory, Class<T> type, Timestamp time, Integer grade) {
        ClientSession client = ((Server) session(factory)).acquireClientSession();
        try {
            Session historical = client.acquireHistoricalSession(new AsOfClause(time));
            ReadAllQuery query = new ReadAllQuery(type);
            if (grade != null) {
                query.setSelectionCriteria(new ExpressionBuilder().get("grade").equal(grade));
            }
            List<T> result = new ArrayList<>((List<T>) historical.executeQuery(query));
            result.sort(Comparator.comparing(object -> object instanceof QPerson person ? person.id : ((QAccount) object).id));
            return result;
        } finally {
            client.release();
        }
    }

    private static List<String> describe(List<? extends QPerson> people) {
        List<String> result = new ArrayList<>();
        for (QPerson person : people) {
            String text = person.id + " " + person.getClass().getSimpleName() + " " + person.getName();
            if (person instanceof QManager manager) {
                text += " " + manager.getGrade();
            }
            if (person instanceof QDirector director) {
                text += " " + director.getBudget();
            }
            result.add(text);
        }
        return result;
    }

    private static List<String> accounts(List<QAccount> accounts) {
        List<String> result = new ArrayList<>();
        for (QAccount account : accounts) {
            result.add(account.id + " " + account.getName() + " " + account.getNote());
        }
        return result;
    }

    /** The time now, between two pauses, so it falls between the versions written before and after. */
    private static Timestamp now() {
        pause();
        Timestamp now = new Timestamp(System.currentTimeMillis());
        pause();
        return now;
    }

    private static Timestamp toTimestamp(Object value) {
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

    @Entity(name = "QPerson")
    @Table(name = "HQ_PERSON")
    @Inheritance(strategy = InheritanceType.JOINED)
    @DiscriminatorColumn(name = "DTYPE")
    public static class QPerson {
        @Id
        Long id;
        String name;

        public QPerson() {
        }

        QPerson(long id, String name) {
            this.id = id;
            this.name = name;
        }

        String getName() {
            return name;
        }

        void setName(String name) {
            this.name = name;
        }
    }

    @Entity(name = "QManager")
    @Table(name = "HQ_MANAGER")
    public static class QManager extends QPerson {
        Integer grade;

        public QManager() {
        }

        QManager(long id, String name, int grade) {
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

    @Entity(name = "QDirector")
    @Table(name = "HQ_DIRECTOR")
    public static class QDirector extends QManager {
        Integer budget;

        public QDirector() {
        }

        QDirector(long id, String name, int grade, int budget) {
            super(id, name, grade);
            this.budget = budget;
        }

        Integer getBudget() {
            return budget;
        }

        void setBudget(Integer budget) {
            this.budget = budget;
        }
    }

    @Entity(name = "QAccount")
    @Table(name = "HQ_ACCOUNT")
    @SecondaryTable(name = "HQ_ACCOUNT_X")
    public static class QAccount {
        @Id
        Long id;
        String name;
        @jakarta.persistence.Column(table = "HQ_ACCOUNT_X")
        String note;

        public QAccount() {
        }

        QAccount(long id, String name, String note) {
            this.id = id;
            this.name = name;
            this.note = note;
        }

        String getName() {
            return name;
        }

        void setName(String name) {
            this.name = name;
        }

        String getNote() {
            return note;
        }

        void setNote(String note) {
            this.note = note;
        }
    }
}
