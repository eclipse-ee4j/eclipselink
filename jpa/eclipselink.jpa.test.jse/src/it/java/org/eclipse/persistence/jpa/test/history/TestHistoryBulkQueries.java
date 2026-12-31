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
//     12/31/2026-6.0 Doug Clarke
//       - #3596: bulk UPDATE and DELETE queries write history, query shapes
// Generated with the assistance of Claude Code (Anthropic)
package org.eclipse.persistence.jpa.test.history;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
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
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaDelete;
import jakarta.persistence.criteria.CriteriaUpdate;
import jakarta.persistence.criteria.Root;

import org.eclipse.persistence.annotations.Multitenant;
import org.eclipse.persistence.annotations.TenantDiscriminatorColumn;
import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.history.AsOfClause;
import org.eclipse.persistence.history.HistoryPolicy;
import org.eclipse.persistence.internal.databaseaccess.DatabasePlatform;
import org.eclipse.persistence.internal.jpa.EntityManagerFactoryImpl;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.jpa.JpaHelper;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.jpa.test.framework.Property;
import org.eclipse.persistence.mappings.DirectCollectionMapping;
import org.eclipse.persistence.mappings.ManyToManyMapping;
import org.eclipse.persistence.sessions.Session;
import org.eclipse.persistence.sessions.SessionCustomizer;
import org.eclipse.persistence.sessions.server.ClientSession;
import org.eclipse.persistence.sessions.server.Server;
import org.junit.After;
import org.junit.Assume;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

/**
 * Bulk JPQL and Criteria UPDATE and DELETE queries of classes with a history policy: query shapes. Each test
 * checks the rows a bulk query changes against what the same statement does without history, and the versions
 * it writes.
 */
@RunWith(EmfRunner.class)
public class TestHistoryBulkQueries {

    @Emf(name = "historyBulkQueries", createTables = DDLGen.NONE,
            classes = {BQEmployee.class, BQDepartment.class, BQProject.class, BQItem.class, BQShape.class, BQCircle.class, BQSquare.class, BQDocument.class},
            properties = {
                    @Property(name = "eclipselink.session.customizer", value = "org.eclipse.persistence.jpa.test.history.TestHistoryBulkQueries$Histories"),
                    @Property(name = "eclipselink.cache.shared.default", value = "false")})
    private EntityManagerFactory emf;

    @Emf(name = "historyBulkQueriesCached", createTables = DDLGen.NONE,
            classes = {BQEmployee.class, BQDepartment.class, BQProject.class, BQItem.class, BQShape.class, BQCircle.class, BQSquare.class, BQDocument.class},
            properties = {
                    @Property(name = "eclipselink.session.customizer", value = "org.eclipse.persistence.jpa.test.history.TestHistoryBulkQueries$Histories"),
                    @Property(name = "eclipselink.cache.shared.default", value = "true")})
    private EntityManagerFactory cachedEmf;

    @Emf(name = "historyBulkQueriesTenant", createTables = DDLGen.NONE,
            classes = {BQAccount.class},
            properties = {
                    @Property(name = "eclipselink.session.customizer", value = "org.eclipse.persistence.jpa.test.history.TestHistoryBulkQueries$Histories"),
                    @Property(name = "eclipselink.cache.shared.default", value = "false")})
    private EntityManagerFactory tenantEmf;

    private static final String[] TABLES = {"BQ_DEPT_PHONE_HIST", "BQ_DEPT_PHONE", "BQ_DEPT_PROJ_HIST", "BQ_DEPT_PROJ", "BQ_EMP_NICK_HIST", "BQ_EMP_NICK", "BQ_EMP_PROJ_HIST", "BQ_EMP_PROJ", "BQ_EMP_HIST", "BQ_EMP",
            "BQ_PROJ", "BQ_DEPT_HIST", "BQ_DEPT", "BQ_ITEM_HIST", "BQ_ITEM", "BQ_CIRCLE_HIST", "BQ_CIRCLE", "BQ_SQUARE_HIST", "BQ_SQUARE",
            "BQ_ACCOUNT_HIST", "BQ_ACCOUNT", "BQ_DOC_HIST", "BQ_DOC"};

    @Before
    public void createTables() {
        dropTables();
        String ts = timestampType();
        String period = ", ROW_START " + ts + " NOT NULL, ROW_END " + ts;
        execute("CREATE TABLE BQ_DEPT (ID BIGINT NOT NULL, NAME VARCHAR(40), PRIMARY KEY (ID))");
        execute("CREATE TABLE BQ_DEPT_HIST (ID BIGINT NOT NULL, NAME VARCHAR(40)" + period + ", PRIMARY KEY (ID, ROW_START))");
        execute("CREATE TABLE BQ_PROJ (ID BIGINT NOT NULL, NAME VARCHAR(40), PRIMARY KEY (ID))");
        execute("CREATE TABLE BQ_EMP (ID BIGINT NOT NULL, NAME VARCHAR(40), SALARY INTEGER, CITY VARCHAR(40), STREET VARCHAR(40), DEPT_ID BIGINT, PRIMARY KEY (ID))");
        execute("CREATE TABLE BQ_EMP_HIST (ID BIGINT NOT NULL, NAME VARCHAR(40), SALARY INTEGER, CITY VARCHAR(40), STREET VARCHAR(40), DEPT_ID BIGINT"
                + period + ", PRIMARY KEY (ID, ROW_START))");
        execute("CREATE TABLE BQ_EMP_PROJ (EMP_ID BIGINT NOT NULL, PROJ_ID BIGINT NOT NULL, PRIMARY KEY (EMP_ID, PROJ_ID))");
        execute("CREATE TABLE BQ_EMP_PROJ_HIST (EMP_ID BIGINT NOT NULL, PROJ_ID BIGINT NOT NULL" + period + ", PRIMARY KEY (EMP_ID, PROJ_ID, ROW_START))");
        execute("CREATE TABLE BQ_DEPT_PROJ (DEPT_ID BIGINT NOT NULL, PROJ_ID BIGINT NOT NULL, PRIMARY KEY (DEPT_ID, PROJ_ID))");
        execute("CREATE TABLE BQ_DEPT_PROJ_HIST (DEPT_ID BIGINT NOT NULL, PROJ_ID BIGINT NOT NULL" + period
                + ", PRIMARY KEY (DEPT_ID, PROJ_ID, ROW_START))");
        execute("CREATE TABLE BQ_DEPT_PHONE (DEPT_ID BIGINT NOT NULL, KIND VARCHAR(20) NOT NULL, PHONE VARCHAR(20), PRIMARY KEY (DEPT_ID, KIND))");
        execute("CREATE TABLE BQ_DEPT_PHONE_HIST (DEPT_ID BIGINT NOT NULL, KIND VARCHAR(20) NOT NULL, PHONE VARCHAR(20)" + period
                + ", PRIMARY KEY (DEPT_ID, KIND, ROW_START))");
        execute("CREATE TABLE BQ_EMP_NICK (EMP_ID BIGINT NOT NULL, NICK VARCHAR(40) NOT NULL)");
        execute("CREATE TABLE BQ_EMP_NICK_HIST (EMP_ID BIGINT NOT NULL, NICK VARCHAR(40) NOT NULL" + period + ", PRIMARY KEY (EMP_ID, NICK, ROW_START))");
        execute("CREATE TABLE BQ_ITEM (ID BIGINT NOT NULL, NAME VARCHAR(40), REV INTEGER NOT NULL, PRIMARY KEY (ID))");
        execute("CREATE TABLE BQ_ITEM_HIST (ID BIGINT NOT NULL, NAME VARCHAR(40), REV INTEGER" + period + ", PRIMARY KEY (ID, ROW_START))");
        execute("CREATE TABLE BQ_CIRCLE (ID BIGINT NOT NULL, COLOR VARCHAR(40), RADIUS INTEGER, PRIMARY KEY (ID))");
        execute("CREATE TABLE BQ_CIRCLE_HIST (ID BIGINT NOT NULL, COLOR VARCHAR(40), RADIUS INTEGER" + period + ", PRIMARY KEY (ID, ROW_START))");
        execute("CREATE TABLE BQ_SQUARE (ID BIGINT NOT NULL, COLOR VARCHAR(40), SIDE INTEGER, PRIMARY KEY (ID))");
        execute("CREATE TABLE BQ_SQUARE_HIST (ID BIGINT NOT NULL, COLOR VARCHAR(40), SIDE INTEGER" + period + ", PRIMARY KEY (ID, ROW_START))");
        execute("CREATE TABLE BQ_ACCOUNT (ID BIGINT NOT NULL, TENANT VARCHAR(20) NOT NULL, BALANCE INTEGER, PRIMARY KEY (ID))");
        execute("CREATE TABLE BQ_ACCOUNT_HIST (ID BIGINT NOT NULL, TENANT VARCHAR(20) NOT NULL, BALANCE INTEGER" + period + ", PRIMARY KEY (ID, ROW_START))");
        String clob = platform().isMySQL() || platform().isMariaDB() ? "LONGTEXT" : platform().isSQLServer() ? "VARCHAR(MAX)"
                : platform().isPostgreSQL() ? "TEXT" : "CLOB";
        String blob = platform().isMySQL() || platform().isMariaDB() ? "LONGBLOB" : platform().isSQLServer() ? "VARBINARY(MAX)"
                : platform().isPostgreSQL() ? "BYTEA" : "BLOB";
        execute("CREATE TABLE BQ_DOC (ID BIGINT NOT NULL, TITLE VARCHAR(40), BODY " + clob + ", DATA " + blob + ", PRIMARY KEY (ID))");
        execute("CREATE TABLE BQ_DOC_HIST (ID BIGINT NOT NULL, TITLE VARCHAR(40), BODY " + clob + ", DATA " + blob + period
                + ", PRIMARY KEY (ID, ROW_START))");
        evict(emf);
        evict(cachedEmf);
        evict(tenantEmf);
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

    /** Departments 1 Sales, 2 Support; employees 10 to 14 with salaries, cities, departments, projects and nicknames. */
    private void employees() {
        inTransaction(emf, em -> {
            BQDepartment sales = new BQDepartment(1, "Sales");
            BQDepartment support = new BQDepartment(2, "Support");
            em.persist(sales);
            em.persist(support);
            BQProject apollo = new BQProject(5, "Apollo");
            BQProject gemini = new BQProject(6, "Gemini");
            em.persist(apollo);
            em.persist(gemini);
            Object[][] data = {{10L, "Ann", 100, "Toronto", sales}, {11L, "Bob", 150, "Ottawa", sales},
                    {12L, "Cy", 500, "Toronto", support}, {13L, "Di", null, null, support}, {14L, "Ed", 300, "Ottawa", null}};
            for (Object[] row : data) {
                BQEmployee e = new BQEmployee((Long) row[0], (String) row[1], (Integer) row[2]);
                e.getAddress().setCity((String) row[3]);
                e.setDepartment((BQDepartment) row[4]);
                em.persist(e);
            }
            em.find(BQEmployee.class, 10L).getProjects().add(apollo);
            em.find(BQEmployee.class, 11L).getProjects().add(gemini);
            em.find(BQEmployee.class, 12L).getProjects().add(apollo);
            em.find(BQEmployee.class, 12L).getProjects().add(gemini);
            em.find(BQEmployee.class, 10L).getNicknames().add("Annie");
            em.find(BQEmployee.class, 13L).getNicknames().add("D");
        });
        pause();
    }

    // ---- WHERE shapes ----

    @Test
    public void testCriteriaUpdateAndDelete() {
        employees();
        inTransaction(emf, em -> {
            CriteriaBuilder cb = em.getCriteriaBuilder();
            CriteriaUpdate<BQEmployee> update = cb.createCriteriaUpdate(BQEmployee.class);
            Root<BQEmployee> e = update.from(BQEmployee.class);
            update.set(e.<Integer>get("salary"), cb.sum(e.<Integer>get("salary"), 7));
            update.where(cb.equal(e.get("address").get("city"), cb.parameter(String.class, "city")));
            assertEquals(2, em.createQuery(update).setParameter("city", "Toronto").executeUpdate());
        });
        assertSalaries(Map.of(10L, 107, 11L, 150, 12L, 507, 14L, 300));
        assertVersions(10L, 2);
        assertVersions(12L, 2);
        assertVersions(11L, 1);
        pause();
        inTransaction(emf, em -> {
            CriteriaBuilder cb = em.getCriteriaBuilder();
            CriteriaDelete<BQEmployee> delete = cb.createCriteriaDelete(BQEmployee.class);
            Root<BQEmployee> e = delete.from(BQEmployee.class);
            delete.where(cb.or(cb.isNull(e.get("salary")), cb.lt(e.<Integer>get("salary"), 110)));
            assertEquals(2, em.createQuery(delete).executeUpdate());
        });
        assertEquals(0, count("BQ_EMP WHERE ID IN (10, 13)"));
        assertDeleted(10L);
        assertDeleted(13L);
        assertEquals(0, count("BQ_EMP_PROJ_HIST WHERE EMP_ID = 10 AND ROW_END IS NULL"));
        assertEquals(0, count("BQ_EMP_NICK_HIST WHERE EMP_ID IN (10, 13) AND ROW_END IS NULL"));
        assertEquals(1, count("BQ_EMP_PROJ_HIST WHERE EMP_ID = 11 AND ROW_END IS NULL"));
        assertNoOverlaps();
    }

    @Test
    public void testWhereThroughRelationship() {
        employees();
        inTransaction(emf, em -> assertEquals(2, em.createQuery(
                "UPDATE BQEmployee e SET e.salary = 1 WHERE e.department.name = :name").setParameter("name", "Sales").executeUpdate()));
        assertSalaries(Map.of(10L, 1, 11L, 1, 12L, 500, 14L, 300));
        assertEquals(1, ((Number) single("SELECT SALARY FROM BQ_EMP_HIST WHERE ID = 11 AND ROW_END IS NULL")).intValue());
        assertVersions(12L, 1);
        pause();
        inTransaction(emf, em -> assertEquals(1, em.createQuery(
                "DELETE FROM BQEmployee e WHERE e.department.name = 'Support' AND e.salary IS NOT NULL").executeUpdate()));
        assertDeleted(12L);
        assertEquals("both of its links ended", 2, count("BQ_EMP_PROJ_HIST WHERE EMP_ID = 12 AND ROW_END IS NOT NULL"));
        assertVersions(13L, 1);
        assertNoOverlaps();
    }

    @Test
    public void testWhereInListMemberOfAndExists() {
        employees();
        inTransaction(emf, em -> {
            assertEquals(3, em.createQuery("UPDATE BQEmployee e SET e.name = 'in' WHERE e.id IN (10, 12, 14)").executeUpdate());
            assertEquals(1, em.createQuery("UPDATE BQEmployee e SET e.name = 'member' WHERE :nick MEMBER OF e.nicknames")
                    .setParameter("nick", "D").executeUpdate());
            assertEquals(2, em.createQuery("UPDATE BQEmployee e SET e.address.street = 'Apollo St' WHERE EXISTS "
                    + "(SELECT p FROM BQEmployee o JOIN o.projects p WHERE o = e AND p.name = 'Apollo')").executeUpdate());
        });
        assertEquals(3, count("BQ_EMP WHERE NAME = 'in'"));
        assertEquals("member", single("SELECT NAME FROM BQ_EMP WHERE ID = 13"));
        assertEquals(2, count("BQ_EMP WHERE STREET = 'Apollo St'"));
        // one transaction: one new version per changed row
        assertVersions(10L, 2);
        assertVersions(12L, 2);
        assertVersions(13L, 2);
        assertVersions(14L, 2);
        assertVersions(11L, 1);
        assertEquals(1, count("BQ_EMP_HIST WHERE ID = 10 AND NAME = 'in' AND STREET = 'Apollo St' AND ROW_END IS NULL"));
        assertNoOverlaps();
    }

    /**
     * A subquery of the class's own table sees the rows as they were before the statement, as for one statement
     * without history: changing a row must not change which later rows match.
     */
    @Test
    public void testWhereWithSubqueryOfTheSameTable() {
        Assume.assumeFalse("MySQL and MariaDB refuse a subquery of the updated table (error 1093)", isMySQLOrMariaDB());
        employees();
        // average of 100, 150, 500, 300 is 262.5: 10 and 11 match; each step lowers the average
        inTransaction(emf, em -> assertEquals(2, em.createQuery("UPDATE BQEmployee e SET e.salary = e.salary - 1000 "
                + "WHERE e.salary < (SELECT AVG(o.salary) FROM BQEmployee o)").executeUpdate()));
        assertSalaries(Map.of(10L, -900, 11L, -850, 12L, 500, 14L, 300));
        assertVersions(10L, 2);
        assertVersions(11L, 2);
        pause();
        inTransaction(emf, em -> assertEquals(2, em.createQuery(
                "DELETE FROM BQEmployee e WHERE e.salary < (SELECT AVG(o.salary) FROM BQEmployee o WHERE o.salary IS NOT NULL)").executeUpdate()));
        assertDeleted(10L);
        assertDeleted(11L);
        assertNoOverlaps();
    }

    /**
     * A subquery of the class's own table over more rows than one statement names by key: the statement still
     * runs once, so that every row is compared with the average before the query.
     */
    @Test
    public void testSubqueryOfTheSameTableOverManyRows() {
        Assume.assumeFalse("MySQL and MariaDB refuse a subquery of the updated table (error 1093)", isMySQLOrMariaDB());
        int rows = 2201;
        int low = 1100;
        inTransaction(emf, em -> {
            for (int i = 0; i < rows; i++) {
                // salaries fall as keys rise
                em.persist(new BQEmployee(1000 + i, "e" + i, rows - i));
            }
        });
        pause();
        // the average is 1101, a whole number, as Derby averages integers as integers: 1,100 rows match, 100 of
        // them past the first 1,000 keys that match; lowering the first ones in a statement of their own would
        // lower the average so that the others no longer match
        inTransaction(emf, em -> assertEquals(low, em.createQuery("UPDATE BQEmployee e SET e.salary = e.salary - 100000 "
                + "WHERE e.salary < (SELECT AVG(o.salary) FROM BQEmployee o)").executeUpdate()));
        assertEquals(low, count("BQ_EMP WHERE SALARY < 0"));
        assertEquals(low, count("BQ_EMP_HIST WHERE SALARY < 0 AND ROW_END IS NULL"));
        assertEquals(low, count("BQ_EMP_HIST WHERE ROW_END IS NOT NULL"));
        assertEquals(rows, count("BQ_EMP_HIST WHERE ROW_END IS NULL"));
        pause();
        // every row not lowered is above the new average
        inTransaction(emf, em -> assertEquals(rows - low, em.createQuery(
                "DELETE FROM BQEmployee e WHERE e.salary > (SELECT AVG(o.salary) FROM BQEmployee o)").executeUpdate()));
        assertEquals(low, count("BQ_EMP"));
        assertEquals(low, count("BQ_EMP_HIST WHERE ROW_END IS NULL"));
        assertNoOverlaps();
    }

    // ---- SET shapes ----

    @Test
    public void testSetRelationshipEmbeddedAndNull() {
        employees();
        inTransaction(emf, em -> {
            BQDepartment support = em.find(BQDepartment.class, 2L);
            assertEquals(2, em.createQuery("UPDATE BQEmployee e SET e.department = :dept WHERE e.department.id = 1")
                    .setParameter("dept", support).executeUpdate());
            assertEquals(1, em.createQuery("UPDATE BQEmployee e SET e.department = NULL, e.address.city = NULL WHERE e.id = 12").executeUpdate());
            assertEquals(1, em.createQuery("UPDATE BQEmployee e SET e.address.city = 'Kingston', e.address.street = 'King' "
                    + "WHERE e.address.city IS NULL AND e.salary IS NULL").executeUpdate());
            assertEquals(2, em.createQuery("UPDATE BQEmployee e SET e.salary = CASE WHEN e.salary > 200 THEN e.salary / 2 ELSE e.salary END "
                    + "WHERE e.salary > 200").executeUpdate());
        });
        assertEquals(2, count("BQ_EMP_HIST WHERE DEPT_ID = 2 AND ID IN (10, 11) AND ROW_END IS NULL"));
        assertEquals(1, count("BQ_EMP_HIST WHERE DEPT_ID = 1 AND ID = 10 AND ROW_END IS NOT NULL"));
        assertEquals(1, count("BQ_EMP_HIST WHERE ID = 12 AND DEPT_ID IS NULL AND CITY IS NULL AND SALARY = 250 AND ROW_END IS NULL"));
        assertEquals(1, count("BQ_EMP_HIST WHERE ID = 13 AND CITY = 'Kingston' AND STREET = 'King' AND ROW_END IS NULL"));
        assertEquals(1, count("BQ_EMP_HIST WHERE ID = 14 AND SALARY = 150 AND ROW_END IS NULL"));
        // the department's own history is not touched
        assertEquals(2, count("BQ_DEPT_HIST"));
        assertNoOverlaps();
    }

    /** A bulk update of the primary key ends the old key's versions and starts the new key's. */
    @Test
    public void testSetPrimaryKey() {
        inTransaction(emf, em -> em.persist(new BQDepartment(2, "Support")));
        pause();
        inTransaction(emf, em -> assertEquals(1, em.createQuery("UPDATE BQDepartment d SET d.id = 20 WHERE d.id = 2").executeUpdate()));
        assertEquals(1, count("BQ_DEPT WHERE ID = 20"));
        assertEquals("the old key's version ended", 0, count("BQ_DEPT_HIST WHERE ID = 2 AND ROW_END IS NULL"));
        assertEquals("the new key has a version", 1, count("BQ_DEPT_HIST WHERE ID = 20 AND NAME = 'Support' AND ROW_END IS NULL"));
    }

    /** A versioned class: the history holds the version value of each version. */
    @Test
    public void testVersionedClass() {
        inTransaction(emf, em -> em.persist(new BQItem(1, "a")));
        pause();
        inTransaction(emf, em -> assertEquals(1, em.createQuery("UPDATE BQItem i SET i.name = 'b' WHERE i.id = 1").executeUpdate()));
        Object revision = single("SELECT REV FROM BQ_ITEM WHERE ID = 1");
        assertEquals(revision, single("SELECT REV FROM BQ_ITEM_HIST WHERE ID = 1 AND ROW_END IS NULL"));
        assertEquals(1, count("BQ_ITEM_HIST WHERE ID = 1 AND NAME = 'a' AND ROW_END IS NOT NULL"));
        pause();
        inTransaction(emf, em -> {
            BQItem item = em.find(BQItem.class, 1L);
            item.setName("c");
        });
        assertEquals(3, count("BQ_ITEM_HIST WHERE ID = 1"));
        assertEquals("c", single("SELECT NAME FROM BQ_ITEM_HIST WHERE ID = 1 AND ROW_END IS NULL"));
        assertNoOverlaps("BQ_ITEM_HIST", "a.ID = b.ID");
    }

    // ---- other mappings ----

    @Test
    public void testTablePerClassInheritance() {
        inTransaction(emf, em -> {
            em.persist(new BQCircle(1, "red", 3));
            em.persist(new BQSquare(2, "red", 4));
            em.persist(new BQSquare(3, "blue", 5));
        });
        pause();
        // a bulk query of the abstract root has no table to run on, as without history: one per class
        inTransaction(emf, em -> {
            assertEquals(1, em.createQuery("UPDATE BQCircle s SET s.color = 'green' WHERE s.color = 'red'").executeUpdate());
            assertEquals(1, em.createQuery("UPDATE BQSquare s SET s.color = 'green' WHERE s.color = 'red'").executeUpdate());
        });
        assertEquals(1, count("BQ_CIRCLE_HIST WHERE ID = 1 AND COLOR = 'green' AND RADIUS = 3 AND ROW_END IS NULL"));
        assertEquals(1, count("BQ_SQUARE_HIST WHERE ID = 2 AND COLOR = 'green' AND SIDE = 4 AND ROW_END IS NULL"));
        assertEquals(1, count("BQ_SQUARE_HIST WHERE ID = 3"));
        pause();
        inTransaction(emf, em -> assertEquals(2, em.createQuery("DELETE FROM BQSquare s").executeUpdate()));
        assertEquals(0, count("BQ_SQUARE_HIST WHERE ROW_END IS NULL"));
        assertEquals(1, count("BQ_CIRCLE_HIST WHERE ROW_END IS NULL"));
        assertNoOverlaps("BQ_SQUARE_HIST", "a.ID = b.ID");
        assertNoOverlaps("BQ_CIRCLE_HIST", "a.ID = b.ID");
    }

    /** Bulk queries of a multitenant class change, and write the history of, the tenant's rows only. */
    @Test
    public void testMultitenantClass() {
        execute("INSERT INTO BQ_ACCOUNT (ID, TENANT, BALANCE) VALUES (1, 'a', 10)");
        execute("INSERT INTO BQ_ACCOUNT (ID, TENANT, BALANCE) VALUES (2, 'b', 20)");
        pause();
        try (EntityManager em = tenantEmf.createEntityManager(Map.of("tenant.id", "a"))) {
            em.getTransaction().begin();
            assertEquals(1, em.createQuery("UPDATE BQAccount a SET a.balance = a.balance + 1").executeUpdate());
            em.getTransaction().commit();
            pause();
            em.getTransaction().begin();
            assertEquals(1, em.createQuery("DELETE FROM BQAccount a WHERE a.balance > 0").executeUpdate());
            em.getTransaction().commit();
        }
        assertEquals(1, count("BQ_ACCOUNT"));
        assertEquals(20, ((Number) single("SELECT BALANCE FROM BQ_ACCOUNT WHERE ID = 2")).intValue());
        assertEquals("tenant b untouched", 0, count("BQ_ACCOUNT_HIST WHERE ID = 2"));
        assertEquals(2, count("BQ_ACCOUNT_HIST WHERE ID = 1 AND TENANT = 'a'"));
        assertEquals(0, count("BQ_ACCOUNT_HIST WHERE ROW_END IS NULL"));
    }

    // ---- transactions, caches, volume ----

    /** Rolling back undoes the rows and their history together. */
    @Test
    public void testRollbackUndoesHistory() {
        employees();
        int before = count("BQ_EMP_HIST") + count("BQ_EMP_PROJ_HIST") + count("BQ_EMP_NICK_HIST");
        try (EntityManager em = emf.createEntityManager()) {
            em.getTransaction().begin();
            em.find(BQEmployee.class, 14L).setName("changed");
            em.flush();
            assertEquals(4, em.createQuery("UPDATE BQEmployee e SET e.salary = 0 WHERE e.salary IS NOT NULL").executeUpdate());
            assertEquals(2, em.createQuery("DELETE FROM BQEmployee e WHERE e.department.id = 1").executeUpdate());
            em.getTransaction().rollback();
        }
        assertEquals(before, count("BQ_EMP_HIST") + count("BQ_EMP_PROJ_HIST") + count("BQ_EMP_NICK_HIST"));
        assertEquals(5, count("BQ_EMP_HIST WHERE ROW_END IS NULL"));
        assertSalaries(Map.of(10L, 100, 11L, 150, 12L, 500, 14L, 300));
        // after the rollback the transaction's time is not reused
        inTransaction(emf, em -> em.createQuery("UPDATE BQEmployee e SET e.salary = 1 WHERE e.id = 10").executeUpdate());
        assertVersions(10L, 2);
        assertNoOverlaps();
    }

    /** With the shared cache on, objects read after a bulk query have its values, and the history is the same. */
    @Test
    public void testSharedCache() {
        inTransaction(cachedEmf, em -> em.persist(new BQDepartment(1, "Sales")));
        try (EntityManager em = cachedEmf.createEntityManager()) {
            assertEquals("Sales", em.find(BQDepartment.class, 1L).getName());
        }
        pause();
        inTransaction(cachedEmf, em -> assertEquals(1, em.createQuery("UPDATE BQDepartment d SET d.name = 'Sales East'").executeUpdate()));
        try (EntityManager em = cachedEmf.createEntityManager()) {
            assertEquals("Sales East", em.find(BQDepartment.class, 1L).getName());
        }
        pause();
        inTransaction(cachedEmf, em -> em.find(BQDepartment.class, 1L).setName("Sales West"));
        assertEquals(3, count("BQ_DEPT_HIST WHERE ID = 1"));
        assertEquals("Sales West", single("SELECT NAME FROM BQ_DEPT_HIST WHERE ID = 1 AND ROW_END IS NULL"));
        assertNoOverlaps("BQ_DEPT_HIST", "a.ID = b.ID");
        // a historical session reads each version
        List<Object[]> versions = rows("SELECT NAME, ROW_START FROM BQ_DEPT_HIST WHERE ID = 1 ORDER BY ROW_START");
        Server server = JpaHelper.getServerSession(cachedEmf);
        for (Object[] version : versions) {
            ClientSession client = server.acquireClientSession();
            try {
                Session past = client.acquireHistoricalSession(new AsOfClause(toTimestamp(version[1])));
                BQDepartment dept = (BQDepartment) past.readObject(BQDepartment.class,
                        new org.eclipse.persistence.expressions.ExpressionBuilder().get("id").equal(1L));
                assertNotNull(dept);
                assertEquals(version[0], dept.getName());
            } finally {
                client.release();
            }
        }
    }

    /** Many rows: every row gets exactly one new version, and a delete ends all of them. */
    @Test
    public void testManyRows() {
        // more than one statement's worth of keys, see HistoryPolicy.KEY_VALUES_PER_STATEMENT
        int rows = 1100;
        inTransaction(emf, em -> {
            for (int i = 0; i < rows; i++) {
                em.persist(new BQDepartment(1000 + i, "d" + i));
            }
        });
        pause();
        long start = System.nanoTime();
        inTransaction(emf, em -> assertEquals(rows, em.createQuery("UPDATE BQDepartment d SET d.name = CONCAT(d.name, '+')").executeUpdate()));
        long updated = System.nanoTime();
        assertEquals(rows, count("BQ_DEPT_HIST WHERE ROW_END IS NULL"));
        assertEquals(rows, count("BQ_DEPT_HIST WHERE ROW_END IS NOT NULL"));
        assertEquals(1, count("BQ_DEPT_HIST WHERE ID = 2099 AND NAME = 'd1099+' AND ROW_END IS NULL"));
        pause();
        inTransaction(emf, em -> assertEquals(rows, em.createQuery("DELETE FROM BQDepartment d").executeUpdate()));
        long deleted = System.nanoTime();
        assertEquals(0, count("BQ_DEPT"));
        assertEquals(0, count("BQ_DEPT_HIST WHERE ROW_END IS NULL"));
        assertEquals(2 * rows, count("BQ_DEPT_HIST"));
        assertNoOverlaps("BQ_DEPT_HIST", "a.ID = b.ID");
        System.out.println("TestHistoryBulkQueries.testManyRows " + platform().getClass().getSimpleName() + ": update of " + rows
                + " rows " + (updated - start) / 1_000_000 + " ms, delete " + (deleted - updated) / 1_000_000 + " ms");
    }

    /**
     * A delete ends the versions of the rows of a one-to-many join table and of a map of basic values, of the
     * deleted objects only; an update of the owner leaves them as they are.
     */
    @Test
    public void testOneToManyJoinTableAndMap() {
        inTransaction(emf, em -> {
            BQProject a = new BQProject(101, "A");
            BQProject b = new BQProject(102, "B");
            BQProject c = new BQProject(103, "C");
            em.persist(a);
            em.persist(b);
            em.persist(c);
            BQDepartment one = new BQDepartment(1, "One");
            one.projects.add(a);
            one.projects.add(b);
            one.phones.put("main", "555-0100");
            one.phones.put("fax", "555-0101");
            em.persist(one);
            BQDepartment two = new BQDepartment(2, "Two");
            two.projects.add(c);
            two.phones.put("main", "555-0200");
            em.persist(two);
        });
        pause();
        inTransaction(emf, em -> assertEquals(2, em.createQuery("UPDATE BQDepartment d SET d.name = CONCAT(d.name, '+')").executeUpdate()));
        assertEquals(3, count("BQ_DEPT_PROJ_HIST"));
        assertEquals(3, count("BQ_DEPT_PHONE_HIST"));
        pause();
        inTransaction(emf, em -> assertEquals(1, em.createQuery("DELETE FROM BQDepartment d WHERE d.id = 1").executeUpdate()));
        assertEquals(0, count("BQ_DEPT_PROJ WHERE DEPT_ID = 1"));
        assertEquals(0, count("BQ_DEPT_PHONE WHERE DEPT_ID = 1"));
        assertEquals(0, count("BQ_DEPT_PROJ_HIST WHERE DEPT_ID = 1 AND ROW_END IS NULL"));
        assertEquals(2, count("BQ_DEPT_PROJ_HIST WHERE DEPT_ID = 1 AND ROW_END IS NOT NULL"));
        assertEquals(0, count("BQ_DEPT_PHONE_HIST WHERE DEPT_ID = 1 AND ROW_END IS NULL"));
        assertEquals(2, count("BQ_DEPT_PHONE_HIST WHERE DEPT_ID = 1 AND ROW_END IS NOT NULL"));
        assertEquals(1, count("BQ_DEPT_PROJ_HIST WHERE DEPT_ID = 2 AND ROW_END IS NULL"));
        assertEquals(1, count("BQ_DEPT_PHONE_HIST WHERE DEPT_ID = 2 AND ROW_END IS NULL"));
        // the projects are not owned by the department
        assertEquals(3, count("BQ_PROJ"));
        assertNoOverlaps("BQ_DEPT_PROJ_HIST", "a.DEPT_ID = b.DEPT_ID AND a.PROJ_ID = b.PROJ_ID");
        assertNoOverlaps("BQ_DEPT_PHONE_HIST", "a.DEPT_ID = b.DEPT_ID AND a.KIND = b.KIND");
        // as of before the delete, the department still has its projects and phones
        try (EntityManager em = emf.createEntityManager()) {
            Object end = em.createNativeQuery("SELECT MAX(ROW_END) FROM BQ_DEPT_PROJ_HIST WHERE DEPT_ID = 1").getSingleResult();
            assertEquals(2, ((Number) em.createNativeQuery("SELECT COUNT(*) FROM BQ_DEPT_PHONE_HIST WHERE DEPT_ID = 1 AND ROW_END = ?")
                    .setParameter(1, end).getSingleResult()).intValue());
        }
    }

    /** A native bulk query run on the server session outside a transaction writes its history in a transaction of its own. */
    @Test
    public void testNativeQueriesOnServerSession() {
        inTransaction(emf, em -> {
            em.persist(new BQDepartment(1, "Sales"));
            em.persist(new BQDepartment(2, "Support"));
        });
        pause();
        Server server = JpaHelper.getServerSession(emf);
        org.eclipse.persistence.expressions.ExpressionBuilder builder = new org.eclipse.persistence.expressions.ExpressionBuilder();
        org.eclipse.persistence.queries.UpdateAllQuery update = new org.eclipse.persistence.queries.UpdateAllQuery(BQDepartment.class,
                builder.get("id").equal(1L));
        update.addUpdate("name", "Sales East");
        assertEquals(1, ((Number) server.executeQuery(update)).intValue());
        assertEquals("Sales East", single("SELECT NAME FROM BQ_DEPT_HIST WHERE ID = 1 AND ROW_END IS NULL"));
        assertEquals(2, count("BQ_DEPT_HIST WHERE ID = 1"));
        pause();
        org.eclipse.persistence.queries.DeleteAllQuery delete = new org.eclipse.persistence.queries.DeleteAllQuery(BQDepartment.class,
                new org.eclipse.persistence.expressions.ExpressionBuilder().get("id").equal(2L));
        assertEquals(1, ((Number) server.executeQuery(delete)).intValue());
        assertEquals(0, count("BQ_DEPT WHERE ID = 2"));
        assertEquals(0, count("BQ_DEPT_HIST WHERE ID = 2 AND ROW_END IS NULL"));
        assertFalse("no transaction left open", server.isInTransaction());
        assertNoOverlaps("BQ_DEPT_HIST", "a.ID = b.ID");
    }

    /** LOB columns: unchanged values give no new version, and the versions keep the values. */
    @Test
    public void testLobColumns() {
        String text = "x".repeat(5000);
        byte[] data = new byte[3000];
        for (int i = 0; i < data.length; i++) {
            data[i] = (byte) i;
        }
        inTransaction(emf, em -> em.persist(new BQDocument(1, "first", text, data)));
        pause();
        inTransaction(emf, em -> assertEquals(1, em.createQuery("UPDATE BQDocument d SET d.title = 'second'").executeUpdate()));
        pause();
        inTransaction(emf, em -> em.createQuery("UPDATE BQDocument d SET d.title = 'second'").executeUpdate());
        assertEquals("an update that changes nothing writes no version", 2, count("BQ_DOC_HIST WHERE ID = 1"));
        pause();
        inTransaction(emf, em -> assertEquals(1, em.createQuery("DELETE FROM BQDocument d").executeUpdate()));
        assertEquals(0, count("BQ_DOC_HIST WHERE ROW_END IS NULL"));
        try (EntityManager em = emf.createEntityManager()) {
            List<?> versions = em.createNativeQuery("SELECT BODY, DATA FROM BQ_DOC_HIST WHERE ID = 1 ORDER BY ROW_START").getResultList();
            assertEquals(2, versions.size());
            for (Object version : versions) {
                Object[] values = (Object[]) version;
                assertEquals(text, lobString(values[0]));
                assertTrue(java.util.Arrays.equals(data, lobBytes(values[1])));
            }
        }
        assertNoOverlaps("BQ_DOC_HIST", "a.ID = b.ID");
    }

    private static String lobString(Object value) {
        try {
            return (value instanceof java.sql.Clob clob) ? clob.getSubString(1, (int) clob.length())
                    : (value instanceof char[] chars) ? new String(chars) : String.valueOf(value);
        } catch (java.sql.SQLException e) {
            throw new RuntimeException(e);
        }
    }

    private static byte[] lobBytes(Object value) {
        try {
            return (value instanceof java.sql.Blob blob) ? blob.getBytes(1, (int) blob.length()) : (byte[]) value;
        } catch (java.sql.SQLException e) {
            throw new RuntimeException(e);
        }
    }

    /** A bulk query after a flush of an object of the same class in one transaction sees and keeps the flushed values. */
    @Test
    public void testBulkAfterFlushOfTheSameRow() {
        employees();
        inTransaction(emf, em -> {
            BQEmployee e = em.find(BQEmployee.class, 11L);
            e.setName("flushed");
            em.flush();
            assertEquals(1, em.createQuery("UPDATE BQEmployee e SET e.salary = 999 WHERE e.name = 'flushed'").executeUpdate());
            em.refresh(e);
            assertEquals(999, e.getSalary().intValue());
            e.setName("after");
        });
        assertVersions(11L, 2);
        assertEquals(1, count("BQ_EMP_HIST WHERE ID = 11 AND NAME = 'after' AND SALARY = 999 AND ROW_END IS NULL"));
        assertEquals(1, count("BQ_EMP_HIST WHERE ID = 11 AND NAME = 'Bob' AND SALARY = 150 AND ROW_END IS NOT NULL"));
        assertNoOverlaps();
    }

    // ---- helpers ----

    private void assertSalaries(Map<Long, Integer> expected) {
        for (Map.Entry<Long, Integer> entry : expected.entrySet()) {
            assertEquals("salary of " + entry.getKey(), entry.getValue().intValue(),
                    ((Number) single("SELECT SALARY FROM BQ_EMP WHERE ID = " + entry.getKey())).intValue());
            assertEquals("open version of " + entry.getKey(), entry.getValue().intValue(),
                    ((Number) single("SELECT SALARY FROM BQ_EMP_HIST WHERE ROW_END IS NULL AND ID = " + entry.getKey())).intValue());
        }
    }

    private void assertVersions(long id, int versions) {
        assertEquals("versions of " + id, versions, count("BQ_EMP_HIST WHERE ID = " + id));
        assertEquals("open versions of " + id, 1, count("BQ_EMP_HIST WHERE ROW_END IS NULL AND ID = " + id));
    }

    private void assertDeleted(long id) {
        assertEquals("no open version of deleted " + id, 0, count("BQ_EMP_HIST WHERE ROW_END IS NULL AND ID = " + id));
        assertTrue("versions of deleted " + id, count("BQ_EMP_HIST WHERE ID = " + id) > 0);
    }

    private void assertNoOverlaps() {
        assertNoOverlaps("BQ_EMP_HIST", "a.ID = b.ID");
        assertNoOverlaps("BQ_EMP_PROJ_HIST", "a.EMP_ID = b.EMP_ID AND a.PROJ_ID = b.PROJ_ID");
        assertNoOverlaps("BQ_EMP_NICK_HIST", "a.EMP_ID = b.EMP_ID AND a.NICK = b.NICK");
    }

    /** No two versions of one key overlap, and none ends before it starts. */
    private void assertNoOverlaps(String table, String sameKey) {
        assertEquals(table + " overlaps", 0, count(table + " a JOIN " + table + " b ON " + sameKey
                + " WHERE a.ROW_START < b.ROW_START AND (a.ROW_END IS NULL OR a.ROW_END > b.ROW_START)"));
        assertEquals(table + " inverted", 0, count(table + " WHERE ROW_END < ROW_START"));
    }

    private boolean isMySQLOrMariaDB() {
        return platform().isMySQL() || platform().isMariaDB();
    }

    private DatabasePlatform platform() {
        return session(emf).getPlatform();
    }

    private static Timestamp toTimestamp(Object value) {
        if (value instanceof java.time.LocalDateTime dateTime) {
            return Timestamp.valueOf(dateTime);
        }
        return (Timestamp) value;
    }

    private Object single(String sql) {
        List<Object[]> result = rows(sql);
        assertEquals(sql, 1, result.size());
        return result.get(0)[0];
    }

    private int count(String table) {
        return ((Number) single("SELECT COUNT(*) FROM " + table)).intValue();
    }

    @SuppressWarnings("unchecked")
    private List<Object[]> rows(String sql) {
        try (EntityManager em = emf.createEntityManager()) {
            List<Object[]> result = new ArrayList<>();
            for (Object row : em.createNativeQuery(sql).getResultList()) {
                result.add(row instanceof Object[] array ? array : new Object[] {row});
            }
            return result;
        }
    }

    private void execute(String sql) {
        // Oracle has no BIGINT
        String ddl = platform().isOracle() ? sql.replace(" BIGINT", " NUMBER(19)") : sql;
        inTransaction(emf, em -> em.createNativeQuery(ddl).executeUpdate());
    }

    private String timestampType() {
        DatabasePlatform platform = platform();
        return platform.isMySQL() || platform.isMariaDB() ? "DATETIME(6)" : platform.isSQLServer() ? "DATETIME2" : "TIMESTAMP";
    }

    private static AbstractSession session(EntityManagerFactory factory) {
        return factory.unwrap(EntityManagerFactoryImpl.class).getDatabaseSession();
    }

    private static void evict(EntityManagerFactory factory) {
        factory.getCache().evictAll();
    }

    /** Lets the clock move on, so the next transaction gets a later time. */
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

    public static class Histories implements SessionCustomizer {
        @Override
        public void customize(Session session) {
            String url = String.valueOf(((org.eclipse.persistence.sessions.DatabaseLogin) session.getLogin()).getConnectionString());
            if (url.startsWith("jdbc:mysql") || url.startsWith("jdbc:mariadb")) {
                // see the Solutions Guide: READ COMMITTED lets the history checks see other transactions' changes
                ((org.eclipse.persistence.sessions.DatabaseLogin) session.getLogin()).setTransactionIsolation(
                        org.eclipse.persistence.sessions.DatabaseLogin.TRANSACTION_READ_COMMITTED);
            }
            if (session.getDescriptor(BQAccount.class) != null) {
                customize(session.getDescriptor(BQAccount.class), "BQ_ACCOUNT", "BQ_ACCOUNT_HIST");
                return;
            }
            customize(session.getDescriptor(BQEmployee.class), "BQ_EMP", "BQ_EMP_HIST");
            customize(session.getDescriptor(BQDepartment.class), "BQ_DEPT", "BQ_DEPT_HIST");
            customize(session.getDescriptor(BQItem.class), "BQ_ITEM", "BQ_ITEM_HIST");
            customize(session.getDescriptor(BQCircle.class), "BQ_CIRCLE", "BQ_CIRCLE_HIST");
            customize(session.getDescriptor(BQSquare.class), "BQ_SQUARE", "BQ_SQUARE_HIST");
            customize(session.getDescriptor(BQDocument.class), "BQ_DOC", "BQ_DOC_HIST");
            ClassDescriptor employee = session.getDescriptor(BQEmployee.class);
            HistoryPolicy projects = policy();
            projects.addHistoryTableName("BQ_EMP_PROJ_HIST");
            ((ManyToManyMapping) employee.getMappingForAttributeName("projects")).setHistoryPolicy(projects);
            HistoryPolicy nicknames = policy();
            nicknames.addHistoryTableName("BQ_EMP_NICK_HIST");
            ((DirectCollectionMapping) employee.getMappingForAttributeName("nicknames")).setHistoryPolicy(nicknames);
            ClassDescriptor department = session.getDescriptor(BQDepartment.class);
            HistoryPolicy deptProjects = policy();
            deptProjects.addHistoryTableName("BQ_DEPT_PROJ_HIST");
            ((ManyToManyMapping) department.getMappingForAttributeName("projects")).setHistoryPolicy(deptProjects);
            HistoryPolicy phones = policy();
            phones.addHistoryTableName("BQ_DEPT_PHONE_HIST");
            ((DirectCollectionMapping) department.getMappingForAttributeName("phones")).setHistoryPolicy(phones);
        }

        void customize(ClassDescriptor descriptor, String table, String history) {
            HistoryPolicy policy = policy();
            policy.addHistoryTableName(table, history);
            descriptor.setHistoryPolicy(policy);
        }

        HistoryPolicy policy() {
            HistoryPolicy policy = new HistoryPolicy();
            policy.addStartFieldName("ROW_START");
            policy.addEndFieldName("ROW_END");
            return policy;
        }
    }

    @Entity(name = "BQDepartment")
    @Table(name = "BQ_DEPT")
    public static class BQDepartment {
        @Id
        Long id;
        String name;
        // a one-to-many join table, mapped as a many-to-many mapping
        @jakarta.persistence.OneToMany
        @JoinTable(name = "BQ_DEPT_PROJ", joinColumns = @JoinColumn(name = "DEPT_ID"), inverseJoinColumns = @JoinColumn(name = "PROJ_ID"))
        List<BQProject> projects = new ArrayList<>();
        // a map of basic values, mapped as a direct map mapping
        @ElementCollection
        @CollectionTable(name = "BQ_DEPT_PHONE", joinColumns = @JoinColumn(name = "DEPT_ID"))
        @jakarta.persistence.MapKeyColumn(name = "KIND")
        @Column(name = "PHONE")
        Map<String, String> phones = new java.util.HashMap<>();

        public BQDepartment() {
        }

        BQDepartment(long id, String name) {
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

    @Entity(name = "BQProject")
    @Table(name = "BQ_PROJ")
    public static class BQProject {
        @Id
        Long id;
        String name;

        public BQProject() {
        }

        BQProject(long id, String name) {
            this.id = id;
            this.name = name;
        }
    }

    @Embeddable
    public static class BQAddress {
        String city;
        String street;

        void setCity(String city) {
            this.city = city;
        }
    }

    @Entity(name = "BQEmployee")
    @Table(name = "BQ_EMP")
    public static class BQEmployee {
        @Id
        Long id;
        String name;
        Integer salary;
        @Embedded
        BQAddress address = new BQAddress();
        @ManyToOne
        @JoinColumn(name = "DEPT_ID")
        BQDepartment department;
        @ManyToMany
        @JoinTable(name = "BQ_EMP_PROJ", joinColumns = @JoinColumn(name = "EMP_ID"), inverseJoinColumns = @JoinColumn(name = "PROJ_ID"))
        List<BQProject> projects = new ArrayList<>();
        @ElementCollection
        @CollectionTable(name = "BQ_EMP_NICK", joinColumns = @JoinColumn(name = "EMP_ID"))
        @Column(name = "NICK")
        List<String> nicknames = new ArrayList<>();

        public BQEmployee() {
        }

        BQEmployee(long id, String name, Integer salary) {
            this.id = id;
            this.name = name;
            this.salary = salary;
        }

        BQAddress getAddress() {
            return address;
        }

        void setDepartment(BQDepartment department) {
            this.department = department;
        }

        List<BQProject> getProjects() {
            return projects;
        }

        List<String> getNicknames() {
            return nicknames;
        }

        Integer getSalary() {
            return salary;
        }

        void setName(String name) {
            this.name = name;
        }
    }

    @Entity(name = "BQItem")
    @Table(name = "BQ_ITEM")
    public static class BQItem {
        @Id
        Long id;
        String name;
        @Version
        @Column(name = "REV")
        Integer revision;

        public BQItem() {
        }

        BQItem(long id, String name) {
            this.id = id;
            this.name = name;
        }

        void setName(String name) {
            this.name = name;
        }
    }

    @Entity(name = "BQShape")
    @Inheritance(strategy = InheritanceType.TABLE_PER_CLASS)
    public abstract static class BQShape {
        @Id
        Long id;
        String color;

        public BQShape() {
        }

        BQShape(long id, String color) {
            this.id = id;
            this.color = color;
        }
    }

    @Entity(name = "BQCircle")
    @Table(name = "BQ_CIRCLE")
    public static class BQCircle extends BQShape {
        Integer radius;

        public BQCircle() {
        }

        BQCircle(long id, String color, int radius) {
            super(id, color);
            this.radius = radius;
        }
    }

    @Entity(name = "BQSquare")
    @Table(name = "BQ_SQUARE")
    public static class BQSquare extends BQShape {
        Integer side;

        public BQSquare() {
        }

        BQSquare(long id, String color, int side) {
            super(id, color);
            this.side = side;
        }
    }

    @Entity(name = "BQDocument")
    @Table(name = "BQ_DOC")
    public static class BQDocument {
        @Id
        Long id;
        String title;
        @jakarta.persistence.Lob
        @Column(name = "BODY")
        String body;
        @jakarta.persistence.Lob
        @Column(name = "DATA")
        byte[] data;

        public BQDocument() {
        }

        BQDocument(long id, String title, String body, byte[] data) {
            this.id = id;
            this.title = title;
            this.body = body;
            this.data = data;
        }
    }

    @Entity(name = "BQAccount")
    @Table(name = "BQ_ACCOUNT")
    @Multitenant
    @TenantDiscriminatorColumn(name = "TENANT", contextProperty = "tenant.id")
    public static class BQAccount {
        @Id
        Long id;
        Integer balance;
    }
}
