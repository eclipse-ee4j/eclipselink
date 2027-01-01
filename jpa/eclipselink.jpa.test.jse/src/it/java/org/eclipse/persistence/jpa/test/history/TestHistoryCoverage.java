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
//       - #3454: history for map collections, composite and delimited keys, schema-qualified tables,
//         writes outside a unit of work, subclasses of HistoryPolicy, and other shapes
// Generated with the assistance of Claude Code (Anthropic)
package org.eclipse.persistence.jpa.test.history;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.Serializable;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.DiscriminatorColumn;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Inheritance;
import jakarta.persistence.InheritanceType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.MapKeyColumn;
import jakarta.persistence.OptimisticLockException;
import jakarta.persistence.RollbackException;
import jakarta.persistence.SecondaryTable;
import jakarta.persistence.Table;

import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.descriptors.RelationalDescriptor;
import org.eclipse.persistence.expressions.ExpressionBuilder;
import org.eclipse.persistence.history.HistoryPolicy;
import org.eclipse.persistence.internal.databaseaccess.DatabasePlatform;
import org.eclipse.persistence.internal.jpa.EntityManagerFactoryImpl;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.jpa.test.framework.Property;
import org.eclipse.persistence.mappings.DirectCollectionMapping;
import org.eclipse.persistence.mappings.ManyToManyMapping;
import org.eclipse.persistence.queries.ObjectLevelModifyQuery;
import org.eclipse.persistence.queries.ValueReadQuery;
import org.eclipse.persistence.sessions.DatabaseLogin;
import org.eclipse.persistence.sessions.DatabaseSession;
import org.eclipse.persistence.sessions.Project;
import org.eclipse.persistence.sessions.Session;
import org.eclipse.persistence.sessions.SessionCustomizer;
import org.eclipse.persistence.sessions.UnitOfWork;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

/**
 * History for shapes and settings that {@link TestHistoryTransactionTime} and {@link TestHistoryIntervals}
 * do not use: basic maps, composite keys, delimited and schema-qualified names, a secondary table without
 * history, JOINED subclass tables with their own period columns, writes outside a unit of work, a database
 * time query of the user's, and subclasses of {@link HistoryPolicy} written for earlier releases.
 * <p>
 * Each test checks that no two versions of a row overlap, and that rows of other keys stay as they were.
 */
@RunWith(EmfRunner.class)
public class TestHistoryCoverage {

    @Emf(name = "historyCoverage", createTables = DDLGen.NONE,
            classes = {CovEmployee.class, CovDepartment.class, CovProject.class, CovPart.class, CovPerson.class,
                    CovClerk.class, CovLegacy.class},
            properties = {
                    @Property(name = "eclipselink.session.customizer", value = "org.eclipse.persistence.jpa.test.history.TestHistoryCoverage$LocalTime"),
                    @Property(name = "eclipselink.cache.shared.default", value = "false")})
    private EntityManagerFactory localEmf;

    @Emf(name = "historyCoverageBatchUnbound", createTables = DDLGen.NONE,
            classes = {CovEmployee.class, CovDepartment.class, CovProject.class, CovPart.class, CovPerson.class,
                    CovClerk.class, CovLegacy.class},
            properties = {
                    @Property(name = "eclipselink.session.customizer", value = "org.eclipse.persistence.jpa.test.history.TestHistoryCoverage$LocalTime"),
                    @Property(name = "eclipselink.jdbc.batch-writing", value = "JDBC"),
                    @Property(name = "eclipselink.jdbc.bind-parameters", value = "false"),
                    @Property(name = "eclipselink.cache.shared.default", value = "false")})
    private EntityManagerFactory batchUnboundEmf;

    private static final String[] TABLES = {"HC48_EMP_ATTR_HIST", "HC48_EMP_ATTR", "HC48_EMP_X", "HC48_EMP_HIST", "HC48_EMP",
            "HC48_DEPT_HIST", "HC48_DEPT", "HC48_PART_PROJ_HIST", "HC48_PART_PROJ", "HC48_PART_HIST", "HC48_PART", "HC48_PROJ",
            "HC48_CLERK_HIST", "HC48_CLERK", "HC48_PERSON_HIST", "HC48_PERSON", "HC48_LEGACY_HIST", "HC48_LEGACY",
            "HC48_ITEM_HIST", "HC48_ITEM", "HC48_CLOCK"};

    @Before
    public void createTables() {
        dropTables();
        String ts = timestampType();
        String period = ", ROW_START " + ts + " NOT NULL, ROW_END " + ts;
        execute("CREATE TABLE HC48_EMP (ID BIGINT NOT NULL, NAME VARCHAR(40), PRIMARY KEY (ID))");
        execute("CREATE TABLE HC48_EMP_HIST (ID BIGINT NOT NULL, NAME VARCHAR(40)" + period + ", PRIMARY KEY (ID, ROW_START))");
        execute("CREATE TABLE HC48_EMP_X (ID BIGINT NOT NULL, NOTE VARCHAR(40), PRIMARY KEY (ID))");
        execute("CREATE TABLE HC48_EMP_ATTR (EMP_ID BIGINT NOT NULL, MKEY VARCHAR(20) NOT NULL, MVAL VARCHAR(40), PRIMARY KEY (EMP_ID, MKEY))");
        execute("CREATE TABLE HC48_EMP_ATTR_HIST (EMP_ID BIGINT NOT NULL, MKEY VARCHAR(20) NOT NULL, MVAL VARCHAR(40)"
                + period + ", PRIMARY KEY (EMP_ID, MKEY, ROW_START))");
        execute("CREATE TABLE HC48_DEPT (ID BIGINT NOT NULL, NAME VARCHAR(40), PRIMARY KEY (ID))");
        execute("CREATE TABLE HC48_DEPT_HIST (ID BIGINT NOT NULL, NAME VARCHAR(40)" + period + ", PRIMARY KEY (ID, ROW_START))");
        execute("CREATE TABLE HC48_PROJ (ID BIGINT NOT NULL, NAME VARCHAR(40), PRIMARY KEY (ID))");
        execute("CREATE TABLE HC48_PART (PLANT BIGINT NOT NULL, NUM BIGINT NOT NULL, NAME VARCHAR(40), PRIMARY KEY (PLANT, NUM))");
        execute("CREATE TABLE HC48_PART_HIST (PLANT BIGINT NOT NULL, NUM BIGINT NOT NULL, NAME VARCHAR(40)"
                + period + ", PRIMARY KEY (PLANT, NUM, ROW_START))");
        execute("CREATE TABLE HC48_PART_PROJ (PLANT BIGINT NOT NULL, NUM BIGINT NOT NULL, PROJ_ID BIGINT NOT NULL, PRIMARY KEY (PLANT, NUM, PROJ_ID))");
        execute("CREATE TABLE HC48_PART_PROJ_HIST (PLANT BIGINT NOT NULL, NUM BIGINT NOT NULL, PROJ_ID BIGINT NOT NULL"
                + period + ", PRIMARY KEY (PLANT, NUM, PROJ_ID, ROW_START))");
        execute("CREATE TABLE HC48_PERSON (ID BIGINT NOT NULL, DTYPE VARCHAR(31), NAME VARCHAR(40), PRIMARY KEY (ID))");
        execute("CREATE TABLE HC48_PERSON_HIST (ID BIGINT NOT NULL, DTYPE VARCHAR(31), NAME VARCHAR(40)" + period + ", PRIMARY KEY (ID, ROW_START))");
        execute("CREATE TABLE HC48_CLERK (ID BIGINT NOT NULL, DESK VARCHAR(40), PRIMARY KEY (ID))");
        execute("CREATE TABLE HC48_CLERK_HIST (ID BIGINT NOT NULL, DESK VARCHAR(40), C_START " + ts + " NOT NULL, C_END " + ts
                + ", PRIMARY KEY (ID, C_START))");
        execute("CREATE TABLE HC48_LEGACY (ID BIGINT NOT NULL, NAME VARCHAR(40), PRIMARY KEY (ID))");
        execute("CREATE TABLE HC48_LEGACY_HIST (ID BIGINT NOT NULL, NAME VARCHAR(40)" + period + ", PRIMARY KEY (ID, ROW_START))");
        execute("CREATE TABLE HC48_ITEM (ID BIGINT NOT NULL, NAME VARCHAR(40), PRIMARY KEY (ID))");
        execute("CREATE TABLE HC48_ITEM_HIST (ID BIGINT NOT NULL, NAME VARCHAR(40)" + period + ", PRIMARY KEY (ID, ROW_START))");
        execute("CREATE TABLE HC48_CLOCK (ID BIGINT NOT NULL, NOW_TS " + ts + ", PRIMARY KEY (ID))");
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

    // ---------------------------------------------------------------- basic maps

    /** A changed map value ends the entry's version and starts a new one at the same time. */
    @Test
    public void testMapValueChanged() {
        inTransaction(localEmf, em -> {
            CovEmployee e = new CovEmployee(10, "Alice");
            e.attributes.put("color", "red");
            e.attributes.put("size", "L");
            em.persist(e);
        });
        pause();
        inTransaction(localEmf, em -> em.find(CovEmployee.class, 10L).attributes.put("color", "blue"));
        assertEquals("blue", single("SELECT MVAL FROM HC48_EMP_ATTR WHERE EMP_ID=10 AND MKEY='color'"));
        assertEquals("blue", single("SELECT MVAL FROM HC48_EMP_ATTR_HIST WHERE MKEY='color' AND ROW_END IS NULL"));
        assertEquals("red", single("SELECT MVAL FROM HC48_EMP_ATTR_HIST WHERE MKEY='color' AND ROW_END IS NOT NULL"));
        assertMeets("HC48_EMP_ATTR_HIST", "EMP_ID=10 AND MKEY='color'");
        // the other entry is not touched
        assertEquals(1, count("HC48_EMP_ATTR_HIST WHERE MKEY='size'"));
        assertEquals(1, count("HC48_EMP_ATTR_HIST WHERE MKEY='size' AND ROW_END IS NULL"));
        assertNoOverlap("HC48_EMP_ATTR_HIST", "EMP_ID", "MKEY");
    }

    /** Removed and put again in later transactions: one closed version and one open version of the key. */
    @Test
    public void testMapKeyRemovedThenPutAgain() {
        inTransaction(localEmf, em -> {
            CovEmployee e = new CovEmployee(10, "Alice");
            e.attributes.put("color", "red");
            em.persist(e);
        });
        pause();
        inTransaction(localEmf, em -> em.find(CovEmployee.class, 10L).attributes.remove("color"));
        assertEquals(0, count("HC48_EMP_ATTR_HIST WHERE ROW_END IS NULL"));
        pause();
        inTransaction(localEmf, em -> em.find(CovEmployee.class, 10L).attributes.put("color", "red"));
        assertEquals(2, count("HC48_EMP_ATTR_HIST WHERE MKEY='color'"));
        assertEquals(1, count("HC48_EMP_ATTR_HIST WHERE MKEY='color' AND ROW_END IS NULL"));
        assertNoOverlap("HC48_EMP_ATTR_HIST", "EMP_ID", "MKEY");
    }

    /** Two keys with one value: changing one of them leaves the other's version open. */
    @Test
    public void testMapEntriesWithTheSameValue() {
        inTransaction(localEmf, em -> {
            CovEmployee e = new CovEmployee(10, "Alice");
            e.attributes.put("home", "Ottawa");
            e.attributes.put("work", "Ottawa");
            em.persist(e);
        });
        pause();
        inTransaction(localEmf, em -> {
            CovEmployee e = em.find(CovEmployee.class, 10L);
            e.attributes.remove("work");
            e.attributes.put("office", "Ottawa");
        });
        assertEquals(1, count("HC48_EMP_ATTR_HIST WHERE MKEY='home' AND ROW_END IS NULL"));
        assertEquals(1, count("HC48_EMP_ATTR_HIST WHERE MKEY='home'"));
        assertEquals(1, count("HC48_EMP_ATTR_HIST WHERE MKEY='work' AND ROW_END IS NOT NULL"));
        assertEquals(1, count("HC48_EMP_ATTR_HIST WHERE MKEY='office' AND ROW_END IS NULL"));
        assertNoOverlap("HC48_EMP_ATTR_HIST", "EMP_ID", "MKEY");
    }

    /**
     * Another transaction removes a key after this transaction's time and commits first; this transaction then
     * puts the key again. The key's versions must not overlap: the transaction is refused, or the versions meet.
     */
    @Test
    public void testMapKeyRemovedByOtherTransaction() {
        inTransaction(localEmf, em -> {
            CovEmployee e = new CovEmployee(10, "Alice");
            e.attributes.put("color", "red");
            em.persist(e);
        });
        pause();
        RuntimeException failure = commitAfterOtherTransaction(localEmf,
                a -> a.persist(new CovDepartment(99, "first write")),
                b -> b.find(CovEmployee.class, 10L).attributes.remove("color"),
                a -> {
                    CovEmployee e = a.find(CovEmployee.class, 10L);
                    assertTrue(e.attributes.isEmpty());
                    e.attributes.put("color", "green");
                });
        checkRefusedOrConsistent(failure, "HC48_EMP_ATTR_HIST", "EMP_ID", "MKEY");
    }

    /**
     * Another transaction removes an entry after this transaction's time; this transaction puts the same value
     * under another key. Nothing overlaps, so the transaction must not be refused.
     */
    @Test
    public void testMapSameValueOtherKeyAfterOtherTransaction() {
        inTransaction(localEmf, em -> {
            CovEmployee e = new CovEmployee(10, "Alice");
            e.attributes.put("color", "red");
            em.persist(e);
        });
        pause();
        RuntimeException failure = commitAfterOtherTransaction(localEmf,
                a -> a.persist(new CovDepartment(99, "first write")),
                b -> b.find(CovEmployee.class, 10L).attributes.remove("color"),
                a -> a.find(CovEmployee.class, 10L).attributes.put("shade", "red"));
        assertNull(String.valueOf(failure), failure);
        assertEquals(1, count("HC48_EMP_ATTR_HIST WHERE MKEY='shade' AND ROW_END IS NULL"));
        assertNoOverlap("HC48_EMP_ATTR_HIST", "EMP_ID", "MKEY");
    }

    /** A key removed and put again in one transaction, in two flushes: the key keeps one open version. */
    @Test
    public void testMapKeyRemovedAndPutInOneTransaction() {
        inTransaction(localEmf, em -> {
            CovEmployee e = new CovEmployee(10, "Alice");
            e.attributes.put("color", "red");
            em.persist(e);
        });
        pause();
        inTransaction(localEmf, em -> {
            CovEmployee e = em.find(CovEmployee.class, 10L);
            e.attributes.remove("color");
            em.flush();
            e.attributes.put("color", "blue");
        });
        assertEquals(1, count("HC48_EMP_ATTR_HIST WHERE MKEY='color' AND ROW_END IS NULL"));
        assertEquals("blue", single("SELECT MVAL FROM HC48_EMP_ATTR_HIST WHERE MKEY='color' AND ROW_END IS NULL"));
        assertNoOverlap("HC48_EMP_ATTR_HIST", "EMP_ID", "MKEY");
    }

    /** Removing the owner ends the versions of all its entries, and of no other owner's. */
    @Test
    public void testMapOwnerRemoved() {
        inTransaction(localEmf, em -> {
            CovEmployee e = new CovEmployee(10, "Alice");
            e.attributes.put("color", "red");
            e.attributes.put("size", "L");
            em.persist(e);
            CovEmployee other = new CovEmployee(11, "Bob");
            other.attributes.put("color", "red");
            em.persist(other);
        });
        pause();
        inTransaction(localEmf, em -> em.remove(em.find(CovEmployee.class, 10L)));
        assertEquals(0, count("HC48_EMP_ATTR_HIST WHERE EMP_ID=10 AND ROW_END IS NULL"));
        assertEquals(2, count("HC48_EMP_ATTR_HIST WHERE EMP_ID=10"));
        assertEquals(1, count("HC48_EMP_ATTR_HIST WHERE EMP_ID=11 AND ROW_END IS NULL"));
        assertEquals(0, count("HC48_EMP_HIST WHERE ID=10 AND ROW_END IS NULL"));
    }

    /** Entries that existed before history get the version they are missing, with their value, when removed. */
    @Test
    public void testMapMissingVersion() {
        execute("INSERT INTO HC48_EMP (ID, NAME) VALUES (10, 'Alice')");
        execute("INSERT INTO HC48_EMP_X (ID, NOTE) VALUES (10, 'n')");
        execute("INSERT INTO HC48_EMP_ATTR (EMP_ID, MKEY, MVAL) VALUES (10, 'color', 'red')");
        execute("INSERT INTO HC48_EMP_ATTR (EMP_ID, MKEY, MVAL) VALUES (10, 'size', 'L')");
        inTransaction(localEmf, em -> em.find(CovEmployee.class, 10L).attributes.remove("color"));
        assertEquals("red", single("SELECT MVAL FROM HC48_EMP_ATTR_HIST WHERE EMP_ID=10 AND MKEY='color' AND ROW_END IS NOT NULL"));
        assertEquals(0, count("HC48_EMP_ATTR_HIST WHERE MKEY='size'"));
        pause();
        inTransaction(localEmf, em -> em.find(CovEmployee.class, 10L).attributes.put("size", "XL"));
        assertEquals("L", single("SELECT MVAL FROM HC48_EMP_ATTR_HIST WHERE MKEY='size' AND ROW_END IS NOT NULL"));
        assertEquals("XL", single("SELECT MVAL FROM HC48_EMP_ATTR_HIST WHERE MKEY='size' AND ROW_END IS NULL"));
        assertNoOverlap("HC48_EMP_ATTR_HIST", "EMP_ID", "MKEY");
    }

    // ---------------------------------------------------------------- composite keys

    /** A composite key through insert, update, link, unlink, delete and reuse; other keys keep their rows. */
    @Test
    public void testCompositeKeyLifecycle() {
        inTransaction(localEmf, em -> {
            em.persist(new CovProject(5, "P"));
            // namesakes: the same numbers in the other order, and one key part shared
            em.persist(new CovPart(1, 2, "sentinel 1-2"));
            em.persist(new CovPart(2, 1, "sentinel 2-1"));
            CovPart part = new CovPart(1, 1, "v1");
            em.persist(part);
        });
        inTransaction(localEmf, em -> {
            CovPart sentinel = em.find(CovPart.class, new PartKey(1, 2));
            sentinel.projects.add(em.find(CovProject.class, 5L));
        });
        pause();
        inTransaction(localEmf, em -> {
            CovPart part = em.find(CovPart.class, new PartKey(1, 1));
            part.name = "v2";
            part.projects.add(em.find(CovProject.class, 5L));
        });
        pause();
        inTransaction(localEmf, em -> em.find(CovPart.class, new PartKey(1, 1)).projects.clear());
        pause();
        inTransaction(localEmf, em -> em.remove(em.find(CovPart.class, new PartKey(1, 1))));
        pause();
        inTransaction(localEmf, em -> em.persist(new CovPart(1, 1, "v3")));

        assertEquals(3, count("HC48_PART_HIST WHERE PLANT=1 AND NUM=1"));
        assertEquals("v3", single("SELECT NAME FROM HC48_PART_HIST WHERE PLANT=1 AND NUM=1 AND ROW_END IS NULL"));
        assertEquals(1, count("HC48_PART_PROJ_HIST WHERE PLANT=1 AND NUM=1"));
        assertEquals(0, count("HC48_PART_PROJ_HIST WHERE PLANT=1 AND NUM=1 AND ROW_END IS NULL"));
        assertNoOverlap("HC48_PART_HIST", "PLANT", "NUM");
        assertNoOverlap("HC48_PART_PROJ_HIST", "PLANT", "NUM", "PROJ_ID");
        // the namesakes are untouched
        assertEquals(1, count("HC48_PART_HIST WHERE PLANT=1 AND NUM=2 AND ROW_END IS NULL"));
        assertEquals(1, count("HC48_PART_HIST WHERE PLANT=1 AND NUM=2"));
        assertEquals(1, count("HC48_PART_HIST WHERE PLANT=2 AND NUM=1 AND ROW_END IS NULL"));
        assertEquals(1, count("HC48_PART_HIST WHERE PLANT=2 AND NUM=1"));
        assertEquals(1, count("HC48_PART_PROJ_HIST WHERE PLANT=1 AND NUM=2 AND ROW_END IS NULL"));
    }

    /** A composite key removed by another transaction after this transaction's time, then used again. */
    @Test
    public void testCompositeKeyReusedAfterOtherTransaction() {
        inTransaction(localEmf, em -> {
            em.persist(new CovPart(1, 1, "old"));
            em.persist(new CovPart(1, 2, "sentinel"));
        });
        pause();
        RuntimeException failure = commitAfterOtherTransaction(localEmf,
                a -> a.persist(new CovDepartment(99, "first write")),
                b -> b.remove(b.find(CovPart.class, new PartKey(1, 1))),
                a -> a.persist(new CovPart(1, 1, "new")));
        checkRefusedOrConsistent(failure, "HC48_PART_HIST", "PLANT", "NUM");
        assertEquals(1, count("HC48_PART_HIST WHERE PLANT=1 AND NUM=2 AND ROW_END IS NULL"));
    }

    /** A composite-key link removed by another transaction after this transaction's time, then added again. */
    @Test
    public void testCompositeKeyLinkReaddedAfterOtherTransaction() {
        inTransaction(localEmf, em -> {
            CovProject p = new CovProject(5, "P");
            em.persist(p);
            CovPart part = new CovPart(1, 1, "part");
            part.projects.add(p);
            em.persist(part);
            CovPart sentinel = new CovPart(1, 2, "sentinel");
            sentinel.projects.add(p);
            em.persist(sentinel);
        });
        pause();
        RuntimeException failure = commitAfterOtherTransaction(localEmf,
                a -> a.persist(new CovDepartment(99, "first write")),
                b -> b.find(CovPart.class, new PartKey(1, 1)).projects.clear(),
                a -> {
                    CovPart part = a.find(CovPart.class, new PartKey(1, 1));
                    assertTrue(part.projects.isEmpty());
                    part.projects.add(a.find(CovProject.class, 5L));
                });
        checkRefusedOrConsistent(failure, "HC48_PART_PROJ_HIST", "PLANT", "NUM", "PROJ_ID");
        assertEquals(1, count("HC48_PART_PROJ_HIST WHERE PLANT=1 AND NUM=2 AND ROW_END IS NULL"));
        assertEquals(1, count("HC48_PART_PROJ_HIST WHERE PLANT=1 AND NUM=2"));
    }

    // ---------------------------------------------------------------- refusal and retry

    /**
     * A refused transaction rolls back all of its writes, and the same work in a new transaction succeeds
     * with versions that meet.
     */
    @Test
    public void testRefusedTransactionCanBeRetried() {
        inTransaction(localEmf, em -> em.persist(new CovDepartment(2, "old")));
        pause();
        RuntimeException failure = commitAfterOtherTransaction(localEmf,
                a -> a.persist(new CovDepartment(99, "first write")),
                b -> b.remove(b.find(CovDepartment.class, 2L)),
                a -> a.persist(new CovDepartment(2, "new")));
        if (failure == null) {
            // the database let the transaction see the delete in time: nothing to retry
            assertNoOverlap("HC48_DEPT_HIST", "ID");
            return;
        }
        assertRefused(failure);
        org.eclipse.persistence.exceptions.OptimisticLockException eclipselink = eclipseLinkCause(failure);
        assertNotNull(eclipselink.getObject());
        assertEquals(CovDepartment.class, eclipselink.getObject().getClass());
        assertEquals(0, count("HC48_DEPT WHERE ID=99"));
        assertEquals(0, count("HC48_DEPT_HIST WHERE ID=99"));
        pause();
        inTransaction(localEmf, a -> {
            a.persist(new CovDepartment(99, "first write"));
            a.persist(new CovDepartment(2, "new"));
        });
        assertEquals(1, count("HC48_DEPT_HIST WHERE ID=99"));
        assertEquals("new", single("SELECT NAME FROM HC48_DEPT_HIST WHERE ID=2 AND ROW_END IS NULL"));
        assertEquals(2, count("HC48_DEPT_HIST WHERE ID=2"));
        assertNoOverlap("HC48_DEPT_HIST", "ID");
    }

    /** A refusal for a join table row has no object: the row's values are in the message. */
    @Test
    public void testRefusedLinkHasNoObject() {
        inTransaction(localEmf, em -> {
            CovProject p = new CovProject(5, "P");
            em.persist(p);
            CovPart part = new CovPart(1, 1, "part");
            part.projects.add(p);
            em.persist(part);
        });
        pause();
        RuntimeException failure = commitAfterOtherTransaction(localEmf,
                a -> a.persist(new CovDepartment(99, "first write")),
                b -> b.find(CovPart.class, new PartKey(1, 1)).projects.clear(),
                a -> {
                    CovPart part = a.find(CovPart.class, new PartKey(1, 1));
                    part.projects.add(a.find(CovProject.class, 5L));
                });
        if (failure == null) {
            assertNoOverlap("HC48_PART_PROJ_HIST", "PLANT", "NUM", "PROJ_ID");
            return;
        }
        assertRefused(failure);
        org.eclipse.persistence.exceptions.OptimisticLockException eclipselink = eclipseLinkCause(failure);
        if (eclipselink != null) {
            assertNull(eclipselink.getQuery());
            assertNull(eclipselink.getObject());
            assertTrue(eclipselink.getMessage(), eclipselink.getMessage().contains("HC48_PART_PROJ"));
        }
    }

    // ---------------------------------------------------------------- history changed outside EclipseLink

    /**
     * The open version was ended by someone else, before this transaction's time: the update starts a new
     * version and writes no version for the gap.
     */
    @Test
    public void testOpenVersionEndedEarlierElsewhere() {
        inTransaction(localEmf, em -> em.persist(new CovDepartment(2, "a")));
        inTransaction(localEmf, em -> em.persist(new CovDepartment(3, "sentinel")));
        pause();
        inTransaction(localEmf, em -> em.createNativeQuery("UPDATE HC48_DEPT_HIST SET ROW_END = ROW_START WHERE ID=2").executeUpdate());
        pause();
        inTransaction(localEmf, em -> em.find(CovDepartment.class, 2L).name = "b");
        assertEquals(2, count("HC48_DEPT_HIST WHERE ID=2"));
        assertEquals("b", single("SELECT NAME FROM HC48_DEPT_HIST WHERE ID=2 AND ROW_END IS NULL"));
        assertNoOverlap("HC48_DEPT_HIST", "ID");
        assertEquals(1, count("HC48_DEPT_HIST WHERE ID=3 AND ROW_END IS NULL"));
    }

    /**
     * The open version was ended by someone else at a time after this transaction's time: the version this
     * transaction would start would overlap it, so the update is refused, and rolled back.
     */
    @Test
    public void testOpenVersionEndedLaterElsewhere() {
        inTransaction(localEmf, em -> em.persist(new CovDepartment(2, "a")));
        pause();
        Timestamp future = Timestamp.valueOf("2999-01-01 00:00:00");
        inTransaction(localEmf, em -> em.createNativeQuery("UPDATE HC48_DEPT_HIST SET ROW_END = ? WHERE ID=2")
                .setParameter(1, future).executeUpdate());
        pause();
        RuntimeException failure = null;
        try {
            inTransaction(localEmf, em -> em.find(CovDepartment.class, 2L).name = "b");
        } catch (RuntimeException refused) {
            failure = refused;
        }
        assertRefused(failure);
        assertEquals("a", single("SELECT NAME FROM HC48_DEPT WHERE ID=2"));
        assertEquals(1, count("HC48_DEPT_HIST WHERE ID=2"));
    }

    // ---------------------------------------------------------------- tables

    /** A secondary table without a history table: changes to it alone write no history, others do. */
    @Test
    public void testSecondaryTableWithoutHistory() {
        inTransaction(localEmf, em -> {
            CovEmployee e = new CovEmployee(10, "Alice");
            e.note = "n1";
            em.persist(e);
        });
        pause();
        inTransaction(localEmf, em -> em.find(CovEmployee.class, 10L).note = "n2");
        assertEquals("n2", single("SELECT NOTE FROM HC48_EMP_X WHERE ID=10"));
        assertEquals(1, count("HC48_EMP_HIST WHERE ID=10"));
        assertEquals(1, count("HC48_EMP_HIST WHERE ID=10 AND ROW_END IS NULL"));
        pause();
        inTransaction(localEmf, em -> {
            CovEmployee e = em.find(CovEmployee.class, 10L);
            e.name = "Alicia";
            e.note = "n3";
        });
        assertEquals(2, count("HC48_EMP_HIST WHERE ID=10"));
        assertEquals("Alicia", single("SELECT NAME FROM HC48_EMP_HIST WHERE ID=10 AND ROW_END IS NULL"));
        assertMeets("HC48_EMP_HIST", "ID=10");
        pause();
        inTransaction(localEmf, em -> em.remove(em.find(CovEmployee.class, 10L)));
        assertEquals(0, count("HC48_EMP_HIST WHERE ROW_END IS NULL"));
        assertEquals(0, count("HC48_EMP_X"));
    }

    /** A JOINED subclass table whose history table has period columns of other names, set on the root's policy. */
    @Test
    public void testJoinedSubclassWithOwnPeriodColumns() {
        inTransaction(localEmf, em -> {
            em.persist(new CovClerk(7, "Carol", "D1"));
            em.persist(new CovPerson(8, "sentinel"));
        });
        pause();
        inTransaction(localEmf, em -> {
            CovClerk clerk = em.find(CovClerk.class, 7L);
            clerk.name = "Caroline";
            clerk.desk = "D2";
        });
        pause();
        inTransaction(localEmf, em -> em.find(CovClerk.class, 7L).desk = "D3");
        assertEquals(2, count("HC48_PERSON_HIST WHERE ID=7"));
        assertEquals(3, count("HC48_CLERK_HIST WHERE ID=7"));
        assertEquals("D3", single("SELECT DESK FROM HC48_CLERK_HIST WHERE ID=7 AND C_END IS NULL"));
        assertEquals(0, count("HC48_CLERK_HIST a JOIN HC48_CLERK_HIST b ON a.ID=b.ID"
                + " WHERE a.C_START < b.C_START AND (a.C_END IS NULL OR a.C_END > b.C_START)"));
        assertNoOverlap("HC48_PERSON_HIST", "ID");
        // the first change wrote both tables at one time
        assertEquals(1, count("HC48_PERSON_HIST p JOIN HC48_CLERK_HIST c ON p.ID=c.ID AND p.ROW_START=c.C_START"
                + " WHERE p.ID=7 AND p.ROW_END IS NULL"));
        pause();
        inTransaction(localEmf, em -> em.remove(em.find(CovClerk.class, 7L)));
        assertEquals(0, count("HC48_CLERK_HIST WHERE C_END IS NULL"));
        assertEquals(0, count("HC48_PERSON_HIST WHERE ID=7 AND ROW_END IS NULL"));
        assertEquals(1, count("HC48_PERSON_HIST WHERE ID=8 AND ROW_END IS NULL"));
    }

    // ---------------------------------------------------------------- settings in pairs

    /** Batch writing with parameters not bound: the same shapes keep one time and meet. */
    @Test
    public void testBatchWritingWithoutBinding() {
        inTransaction(batchUnboundEmf, em -> {
            CovEmployee e = new CovEmployee(10, "Alice");
            e.attributes.put("color", "red");
            e.note = "n";
            em.persist(e);
            em.persist(new CovPart(1, 1, "part"));
            em.persist(new CovClerk(7, "Carol", "D1"));
        });
        pause();
        inTransaction(batchUnboundEmf, em -> {
            CovEmployee e = em.find(CovEmployee.class, 10L);
            e.name = "Alicia";
            e.attributes.put("color", "blue");
            em.find(CovPart.class, new PartKey(1, 1)).name = "part 2";
            em.find(CovClerk.class, 7L).desk = "D2";
            em.flush();
            e.name = "Ali";
        });
        assertEquals("Ali", single("SELECT NAME FROM HC48_EMP_HIST WHERE ID=10 AND ROW_END IS NULL"));
        assertEquals(2, count("HC48_EMP_HIST WHERE ID=10"));
        assertNoOverlap("HC48_EMP_HIST", "ID");
        assertNoOverlap("HC48_EMP_ATTR_HIST", "EMP_ID", "MKEY");
        assertNoOverlap("HC48_PART_HIST", "PLANT", "NUM");
        // one time for all the tables of the transaction
        List<Object[]> starts = rows("SELECT e.ROW_START, a.ROW_START, p.ROW_START, c.C_START FROM HC48_EMP_HIST e, HC48_EMP_ATTR_HIST a,"
                + " HC48_PART_HIST p, HC48_CLERK_HIST c WHERE e.ROW_END IS NULL AND a.ROW_END IS NULL AND p.ROW_END IS NULL AND c.C_END IS NULL");
        assertEquals(1, starts.size());
        Object[] s = starts.get(0);
        assertEquals(toTimestamp(s[0]), toTimestamp(s[1]));
        assertEquals(toTimestamp(s[0]), toTimestamp(s[2]));
        assertEquals(toTimestamp(s[0]), toTimestamp(s[3]));
    }

    // ---------------------------------------------------------------- subclasses of HistoryPolicy

    /**
     * A subclass written for an earlier release overrides postUpdate with the body it had then, which calls
     * logicalDelete and logicalInsert with isUpdate true. An update must still write one closed and one open
     * version.
     */
    @Test
    public void testSubclassWithEarlierPostUpdate() {
        inTransaction(localEmf, em -> em.persist(new CovLegacy(1, "a")));
        pause();
        inTransaction(localEmf, em -> em.find(CovLegacy.class, 1L).name = "b");
        assertEquals(2, count("HC48_LEGACY_HIST WHERE ID=1"));
        assertEquals("b", single("SELECT NAME FROM HC48_LEGACY_HIST WHERE ID=1 AND ROW_END IS NULL"));
        assertMeets("HC48_LEGACY_HIST", "ID=1");
        pause();
        inTransaction(localEmf, em -> {
            CovLegacy legacy = em.find(CovLegacy.class, 1L);
            legacy.name = "c";
            em.flush();
            legacy.name = "d";
        });
        assertEquals(3, count("HC48_LEGACY_HIST WHERE ID=1"));
        assertEquals("d", single("SELECT NAME FROM HC48_LEGACY_HIST WHERE ID=1 AND ROW_END IS NULL"));
        assertNoOverlap("HC48_LEGACY_HIST", "ID");
    }

    // ---------------------------------------------------------------- native sessions

    /** Writes on a database session outside a unit of work, each its own transaction, and in one transaction. */
    @Test
    public void testWritesOutsideUnitOfWork() {
        DatabaseSession session = nativeSession(itemDescriptor("HC48_ITEM", "HC48_ITEM_HIST", "ID", "NAME"));
        try {
            Item item = new Item(1, "a");
            session.insertObject(item);
            assertEquals(1, count("HC48_ITEM_HIST WHERE ID=1 AND ROW_END IS NULL"));
            pause();
            item.name = "b";
            session.updateObject(item);
            assertEquals(2, count("HC48_ITEM_HIST WHERE ID=1"));
            assertEquals("b", single("SELECT NAME FROM HC48_ITEM_HIST WHERE ID=1 AND ROW_END IS NULL"));
            assertMeets("HC48_ITEM_HIST", "ID=1");
            pause();
            session.deleteObject(item);
            assertEquals(0, count("HC48_ITEM_HIST WHERE ROW_END IS NULL"));
            assertEquals(2, count("HC48_ITEM_HIST WHERE ID=1"));

            // in one transaction: one version, at one time
            session.beginTransaction();
            try {
                Item other = new Item(2, "x");
                session.insertObject(other);
                pause();
                other.name = "y";
                session.updateObject(other);
                session.insertObject(new Item(3, "z"));
                session.commitTransaction();
            } finally {
                if (session.isInTransaction()) {
                    session.rollbackTransaction();
                }
            }
            assertEquals(1, count("HC48_ITEM_HIST WHERE ID=2"));
            assertEquals("y", single("SELECT NAME FROM HC48_ITEM_HIST WHERE ID=2"));
            assertEquals(toTimestamp(single("SELECT ROW_START FROM HC48_ITEM_HIST WHERE ID=2")),
                    toTimestamp(single("SELECT ROW_START FROM HC48_ITEM_HIST WHERE ID=3")));
        } finally {
            session.logout();
        }
    }

    /**
     * Outside a unit of work the previous values of a row with no open version are not known: an update
     * starts a new version and writes no version for the earlier values.
     */
    @Test
    public void testMissingVersionOutsideUnitOfWork() {
        execute("INSERT INTO HC48_ITEM (ID, NAME) VALUES (1, 'before history')");
        DatabaseSession session = nativeSession(itemDescriptor("HC48_ITEM", "HC48_ITEM_HIST", "ID", "NAME"));
        try {
            Item item = (Item) session.readObject(Item.class);
            item.name = "after";
            session.updateObject(item);
            assertEquals(1, count("HC48_ITEM_HIST WHERE ID=1"));
            assertEquals("after", single("SELECT NAME FROM HC48_ITEM_HIST WHERE ID=1 AND ROW_END IS NULL"));
            // a unit of work knows the previous values: a delete writes the version it ends
            execute("INSERT INTO HC48_ITEM (ID, NAME) VALUES (2, 'before history')");
            UnitOfWork uow = session.acquireUnitOfWork();
            Item second = (Item) uow.readObject(Item.class, new ExpressionBuilder().get("id").equal(2L));
            uow.deleteObject(second);
            uow.commit();
            assertEquals("before history", single("SELECT NAME FROM HC48_ITEM_HIST WHERE ID=2"));
        } finally {
            session.logout();
        }
    }

    /** History tables qualified with the schema the connection uses. */
    @Test
    public void testSchemaQualifiedTables() {
        String schema = currentSchema();
        if (schema == null) {
            return;
        }
        DatabaseSession session = nativeSession(itemDescriptor(schema + ".HC48_ITEM", schema + ".HC48_ITEM_HIST", "ID", "NAME"));
        try {
            runItemLifecycle(session);
        } finally {
            session.logout();
        }
        assertEquals(3, count("HC48_ITEM_HIST WHERE ID=1"));
        assertNoOverlap("HC48_ITEM_HIST", "ID");
    }

    /** A delimited, mixed-case table and column, and a delimited history table, with the platform's delimiters. */
    @Test
    public void testDelimitedNames() {
        DatabasePlatform platform = session(localEmf).getPlatform();
        String table = platform.getStartDelimiter() + "Hc48Mixed" + platform.getEndDelimiter();
        String history = platform.getStartDelimiter() + "Hc48Mixed_HIST" + platform.getEndDelimiter();
        String column = platform.getStartDelimiter() + "Name" + platform.getEndDelimiter();
        String ts = timestampType();
        dropQuietly(history);
        dropQuietly(table);
        execute("CREATE TABLE " + table + " (ID BIGINT NOT NULL, " + column + " VARCHAR(40), PRIMARY KEY (ID))");
        execute("CREATE TABLE " + history + " (ID BIGINT NOT NULL, " + column + " VARCHAR(40), ROW_START " + ts
                + " NOT NULL, ROW_END " + ts + ", PRIMARY KEY (ID, ROW_START))");
        try {
            DatabaseSession session = nativeSession(itemDescriptor(table, history, "ID", column));
            try {
                runItemLifecycle(session);
            } finally {
                session.logout();
            }
            assertEquals(3, count(history + " WHERE ID=1"));
            assertEquals("v3", single("SELECT " + column + " FROM " + history + " WHERE ID=1 AND ROW_END IS NULL"));
            assertNoOverlap(history, "ID");
        } finally {
            dropQuietly(history);
            dropQuietly(table);
        }
    }

    /** The platform's history time query can be replaced; the transaction's rows use the time it reads. */
    @Test
    public void testOwnHistoryTimeQuery() {
        Timestamp clock = Timestamp.valueOf("2026-06-01 12:00:00.25");
        inTransaction(localEmf, em -> em.createNativeQuery("INSERT INTO HC48_CLOCK (ID, NOW_TS) VALUES (1, ?)")
                .setParameter(1, clock).executeUpdate());
        RelationalDescriptor descriptor = itemDescriptor("HC48_ITEM", "HC48_ITEM_HIST", "ID", "NAME");
        descriptor.getHistoryPolicy().useDatabaseTime();
        DatabaseSession session = nativeSession(descriptor);
        try {
            assertTrue(session.getPlatform() != session(localEmf).getPlatform());
            ValueReadQuery clockQuery = new ValueReadQuery("SELECT NOW_TS FROM HC48_CLOCK WHERE ID = 1");
            ((DatabasePlatform) session.getPlatform()).setHistoryTimeQuery(clockQuery);
            assertSame(clockQuery, ((DatabasePlatform) session.getPlatform()).getHistoryTimeQuery());
            UnitOfWork uow = session.acquireUnitOfWork();
            uow.registerNewObject(new Item(1, "a"));
            uow.registerNewObject(new Item(2, "b"));
            uow.commit();
        } finally {
            session.logout();
        }
        assertEquals(2, count("HC48_ITEM_HIST WHERE ROW_END IS NULL"));
        for (Object[] row : rows("SELECT ROW_START FROM HC48_ITEM_HIST")) {
            assertEquals(clock.getTime() / 1000, toTimestamp(row[0]).getTime() / 1000);
        }
        // the shared platform keeps its own query
        assertTrue(session(localEmf).getPlatform().getHistoryTimeQuery() != null);
    }

    /** The serialized forms of the changed classes keep the version they had before #3454. */
    @Test
    public void testSerialVersionUids() throws Exception {
        assertEquals(-7621381577313013479L, java.io.ObjectStreamClass.lookup(HistoryPolicy.class).getSerialVersionUID());
        assertEquals(5919101679028618156L, java.io.ObjectStreamClass.lookup(
                org.eclipse.persistence.exceptions.OptimisticLockException.class).getSerialVersionUID());
        HistoryPolicy policy = LocalTime.policy();
        policy.addHistoryTableName("HC48_ITEM", "HC48_ITEM_HIST");
        policy.setUnknownStart(Timestamp.valueOf("2000-01-01 00:00:00"));
        java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
        try (java.io.ObjectOutputStream out = new java.io.ObjectOutputStream(bytes)) {
            out.writeObject(policy);
        }
        try (java.io.ObjectInputStream in = new java.io.ObjectInputStream(new java.io.ByteArrayInputStream(bytes.toByteArray()))) {
            HistoryPolicy copy = (HistoryPolicy) in.readObject();
            assertEquals(Timestamp.valueOf("2000-01-01 00:00:00"), copy.getUnknownStart());
            assertEquals(List.of("HC48_ITEM_HIST"), copy.getHistoryTableNames());
            assertTrue(copy.shouldUseLocalTime());
        }
    }

    private void runItemLifecycle(DatabaseSession session) {
        UnitOfWork uow = session.acquireUnitOfWork();
        uow.registerNewObject(new Item(1, "v1"));
        uow.registerNewObject(new Item(2, "sentinel"));
        uow.commit();
        pause();
        uow = session.acquireUnitOfWork();
        Item item = (Item) uow.readObject(Item.class, new ExpressionBuilder().get("id").equal(1L));
        item.name = "v2";
        uow.commit();
        pause();
        uow = session.acquireUnitOfWork();
        uow.deleteObject(uow.readObject(Item.class, new ExpressionBuilder().get("id").equal(1L)));
        uow.commit();
        pause();
        uow = session.acquireUnitOfWork();
        uow.registerNewObject(new Item(1, "v3"));
        uow.commit();
    }

    private RelationalDescriptor itemDescriptor(String table, String historyTable, String id, String name) {
        RelationalDescriptor descriptor = new RelationalDescriptor();
        descriptor.setJavaClass(Item.class);
        descriptor.setTableName(table);
        descriptor.addPrimaryKeyFieldName(id);
        descriptor.addDirectMapping("id", id);
        descriptor.addDirectMapping("name", name);
        HistoryPolicy policy = LocalTime.policy();
        policy.addHistoryTableName(table, historyTable);
        descriptor.setHistoryPolicy(policy);
        return descriptor;
    }

    private DatabaseSession nativeSession(ClassDescriptor... descriptors) {
        Project project = new Project((DatabaseLogin) session(localEmf).getLogin().clone());
        for (ClassDescriptor descriptor : descriptors) {
            project.addDescriptor(descriptor);
        }
        DatabaseSession session = project.createDatabaseSession();
        session.setSessionLog(session(localEmf).getSessionLog());
        session.login();
        return session;
    }

    private String currentSchema() {
        DatabasePlatform platform = session(localEmf).getPlatform();
        String sql;
        if (platform.isH2() || platform.isHSQL()) {
            sql = "SELECT CURRENT_SCHEMA";
        } else if (platform.isPostgreSQL()) {
            sql = "SELECT current_schema()";
        } else if (platform.isMySQL() || platform.isMariaDB()) {
            sql = "SELECT DATABASE()";
        } else if (platform.isOracle()) {
            sql = "SELECT SYS_CONTEXT('USERENV','CURRENT_SCHEMA') FROM DUAL";
        } else if (platform.isSQLServer()) {
            sql = "SELECT SCHEMA_NAME()";
        } else if (platform.isDerby()) {
            sql = "VALUES CURRENT SCHEMA";
        } else if (platform.isDB2()) {
            sql = "SELECT CURRENT SCHEMA FROM SYSIBM.SYSDUMMY1";
        } else {
            return null;
        }
        return String.valueOf(single(sql)).trim();
    }

    // ---------------------------------------------------------------- checks

    /** No two versions of one key overlap: each version ends at or before the start of the next. */
    private void assertNoOverlap(String table, String... key) {
        StringBuilder same = new StringBuilder();
        for (String column : key) {
            same.append(same.length() == 0 ? "" : " AND ").append("a.").append(column).append("=b.").append(column);
        }
        List<Object[]> overlaps = rows("SELECT a.ROW_START, a.ROW_END, b.ROW_START FROM " + table + " a JOIN " + table + " b ON "
                + same + " WHERE a.ROW_START < b.ROW_START AND (a.ROW_END IS NULL OR a.ROW_END > b.ROW_START)");
        assertEquals(table + " has overlapping versions: " + describe(overlaps), 0, overlaps.size());
        assertEquals(table + " has versions that end before they start", 0, count(table + " WHERE ROW_END < ROW_START"));
        List<Object[]> open = rows("SELECT COUNT(*) FROM " + table + " WHERE ROW_END IS NULL GROUP BY " + String.join(", ", key)
                + " HAVING COUNT(*) > 1");
        assertEquals(table + " has keys with two open versions", 0, open.size());
    }

    /** The key has one closed version that ends where its open version starts. */
    private void assertMeets(String table, String where) {
        List<Object[]> versions = rows("SELECT a.ROW_END, b.ROW_START FROM " + table + " a, " + table + " b WHERE a.ROW_END IS NOT NULL"
                + " AND b.ROW_END IS NULL AND " + where.replaceAll("([A-Z_]+)=", "a.$1=") + " AND " + where.replaceAll("([A-Z_]+)=", "b.$1="));
        assertEquals(table + " " + where, 1, versions.size());
        assertEquals(toTimestamp(versions.get(0)[0]), toTimestamp(versions.get(0)[1]));
    }

    private void checkRefusedOrConsistent(RuntimeException failure, String table, String... key) {
        if (failure != null) {
            assertRefused(failure);
            assertEquals(0, count("HC48_DEPT WHERE ID = 99"));
            assertEquals(0, count("HC48_DEPT_HIST WHERE ID = 99"));
        } else {
            assertEquals(1, count("HC48_DEPT WHERE ID = 99"));
        }
        assertNoOverlap(table, key);
    }

    private void assertRefused(RuntimeException refused) {
        assertNotNull("the transaction must be refused", refused);
        if (session(localEmf).getPlatform().isMariaDB() && (refused.getCause() instanceof org.eclipse.persistence.exceptions.DatabaseException database)
                && (database.getDatabaseErrorCode() == 1020)) {
            // MariaDB's snapshot isolation refuses the update itself ("Record has changed since last read")
            return;
        }
        Throwable cause = refused;
        while ((cause != null) && !(cause instanceof OptimisticLockException)) {
            cause = cause.getCause();
        }
        assertNotNull(String.valueOf(refused), cause);
        assertTrue(refused instanceof RollbackException || refused instanceof OptimisticLockException);
        org.eclipse.persistence.exceptions.OptimisticLockException eclipselink = eclipseLinkCause(refused);
        assertNotNull(String.valueOf(refused), eclipselink);
        assertEquals(5013, eclipselink.getErrorCode());
    }

    private static org.eclipse.persistence.exceptions.OptimisticLockException eclipseLinkCause(Throwable failure) {
        Throwable cause = failure;
        while (cause != null) {
            if (cause instanceof org.eclipse.persistence.exceptions.OptimisticLockException eclipselink) {
                return eclipselink;
            }
            cause = (cause.getCause() == cause) ? null : cause.getCause();
        }
        return null;
    }

    private static String describe(List<Object[]> rows) {
        StringBuilder text = new StringBuilder();
        for (Object[] row : rows) {
            text.append(java.util.Arrays.toString(row));
        }
        return text.toString();
    }

    private static Timestamp toTimestamp(Object value) {
        if (value instanceof Timestamp timestamp) {
            return timestamp;
        }
        if (value instanceof java.time.LocalDateTime dateTime) {
            return Timestamp.valueOf(dateTime);
        }
        if (value instanceof java.time.OffsetDateTime dateTime) {
            return Timestamp.valueOf(dateTime.toLocalDateTime());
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

    private void dropQuietly(String table) {
        try {
            execute("DROP TABLE " + table);
        } catch (RuntimeException notThere) {
            // nothing to drop
        }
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

    // ---------------------------------------------------------------- configuration

    public static class LocalTime implements SessionCustomizer {
        @Override
        public void customize(Session session) {
            String url = String.valueOf(((DatabaseLogin) session.getLogin()).getConnectionString());
            if (url.startsWith("jdbc:mysql") || url.startsWith("jdbc:mariadb")) {
                // see TestHistoryIntervals: REPEATABLE READ hides rows another transaction removed
                ((DatabaseLogin) session.getLogin()).setTransactionIsolation(DatabaseLogin.TRANSACTION_READ_COMMITTED);
            }
            ClassDescriptor employee = session.getDescriptor(CovEmployee.class);
            // HC48_EMP_X has no history table
            HistoryPolicy employeePolicy = policy();
            employeePolicy.addHistoryTableName("HC48_EMP", "HC48_EMP_HIST");
            employee.setHistoryPolicy(employeePolicy);
            HistoryPolicy attributes = policy();
            attributes.addHistoryTableName("HC48_EMP_ATTR_HIST");
            ((DirectCollectionMapping) employee.getMappingForAttributeName("attributes")).setHistoryPolicy(attributes);

            HistoryPolicy department = policy();
            department.addHistoryTableName("HC48_DEPT", "HC48_DEPT_HIST");
            session.getDescriptor(CovDepartment.class).setHistoryPolicy(department);

            ClassDescriptor part = session.getDescriptor(CovPart.class);
            HistoryPolicy partPolicy = policy();
            partPolicy.addHistoryTableName("HC48_PART", "HC48_PART_HIST");
            part.setHistoryPolicy(partPolicy);
            HistoryPolicy links = policy();
            links.addHistoryTableName("HC48_PART_PROJ_HIST");
            ((ManyToManyMapping) part.getMappingForAttributeName("projects")).setHistoryPolicy(links);

            // the subclass table's history table has period columns of its own names
            HistoryPolicy person = new HistoryPolicy();
            person.addHistoryTableName("HC48_PERSON", "HC48_PERSON_HIST");
            person.addHistoryTableName("HC48_CLERK", "HC48_CLERK_HIST");
            person.addStartFieldName("HC48_PERSON.ROW_START");
            person.addEndFieldName("HC48_PERSON.ROW_END");
            person.addStartFieldName("HC48_CLERK.C_START");
            person.addEndFieldName("HC48_CLERK.C_END");
            person.useLocalTime();
            session.getDescriptor(CovPerson.class).setHistoryPolicy(person);

            HistoryPolicy legacy = new EarlierPostUpdatePolicy();
            legacy.addStartFieldName("ROW_START");
            legacy.addEndFieldName("ROW_END");
            legacy.useLocalTime();
            legacy.addHistoryTableName("HC48_LEGACY", "HC48_LEGACY_HIST");
            session.getDescriptor(CovLegacy.class).setHistoryPolicy(legacy);
        }

        static HistoryPolicy policy() {
            HistoryPolicy policy = new HistoryPolicy();
            policy.addStartFieldName("ROW_START");
            policy.addEndFieldName("ROW_END");
            policy.useLocalTime();
            return policy;
        }
    }

    /** A subclass with the postUpdate body that HistoryPolicy had before one time per transaction. */
    public static class EarlierPostUpdatePolicy extends HistoryPolicy {
        @Override
        public void postUpdate(ObjectLevelModifyQuery writeQuery, boolean isShallow) {
            logicalDelete(writeQuery, true, isShallow);
            logicalInsert(writeQuery, true);
        }
    }

    // ---------------------------------------------------------------- model

    public static class Item {
        public Long id;
        public String name;

        public Item() {
        }

        Item(long id, String name) {
            this.id = id;
            this.name = name;
        }
    }

    @Entity(name = "CovEmployee")
    @Table(name = "HC48_EMP")
    @SecondaryTable(name = "HC48_EMP_X")
    public static class CovEmployee {
        @Id
        Long id;
        String name;
        @Column(table = "HC48_EMP_X")
        String note;
        @ElementCollection
        @CollectionTable(name = "HC48_EMP_ATTR", joinColumns = @JoinColumn(name = "EMP_ID"))
        @MapKeyColumn(name = "MKEY")
        @Column(name = "MVAL")
        Map<String, String> attributes = new HashMap<>();

        public CovEmployee() {
        }

        CovEmployee(long id, String name) {
            this.id = id;
            this.name = name;
        }
    }

    @Entity(name = "CovDepartment")
    @Table(name = "HC48_DEPT")
    public static class CovDepartment {
        @Id
        Long id;
        String name;

        public CovDepartment() {
        }

        CovDepartment(long id, String name) {
            this.id = id;
            this.name = name;
        }
    }

    @Entity(name = "CovProject")
    @Table(name = "HC48_PROJ")
    public static class CovProject {
        @Id
        Long id;
        String name;

        public CovProject() {
        }

        CovProject(long id, String name) {
            this.id = id;
            this.name = name;
        }
    }

    public static class PartKey implements Serializable {
        private static final long serialVersionUID = 1L;
        Long plant;
        Long num;

        public PartKey() {
        }

        PartKey(long plant, long num) {
            this.plant = plant;
            this.num = num;
        }

        @Override
        public boolean equals(Object other) {
            return (other instanceof PartKey key) && Objects.equals(plant, key.plant) && Objects.equals(num, key.num);
        }

        @Override
        public int hashCode() {
            return Objects.hash(plant, num);
        }
    }

    @Entity(name = "CovPart")
    @Table(name = "HC48_PART")
    @IdClass(PartKey.class)
    public static class CovPart {
        @Id
        @Column(name = "PLANT")
        Long plant;
        @Id
        @Column(name = "NUM")
        Long num;
        String name;
        @ManyToMany
        @JoinTable(name = "HC48_PART_PROJ",
                joinColumns = {@JoinColumn(name = "PLANT", referencedColumnName = "PLANT"),
                        @JoinColumn(name = "NUM", referencedColumnName = "NUM")},
                inverseJoinColumns = @JoinColumn(name = "PROJ_ID"))
        List<CovProject> projects = new ArrayList<>();

        public CovPart() {
        }

        CovPart(long plant, long num, String name) {
            this.plant = plant;
            this.num = num;
            this.name = name;
        }
    }

    @Entity(name = "CovPerson")
    @Table(name = "HC48_PERSON")
    @Inheritance(strategy = InheritanceType.JOINED)
    @DiscriminatorColumn(name = "DTYPE")
    public static class CovPerson {
        @Id
        Long id;
        String name;

        public CovPerson() {
        }

        CovPerson(long id, String name) {
            this.id = id;
            this.name = name;
        }
    }

    @Entity(name = "CovClerk")
    @Table(name = "HC48_CLERK")
    public static class CovClerk extends CovPerson {
        String desk;

        public CovClerk() {
        }

        CovClerk(long id, String name, String desk) {
            super(id, name);
            this.desk = desk;
        }
    }

    @Entity(name = "CovLegacy")
    @Table(name = "HC48_LEGACY")
    public static class CovLegacy {
        @Id
        Long id;
        String name;

        public CovLegacy() {
        }

        CovLegacy(long id, String name) {
            this.id = id;
            this.name = name;
        }
    }
}
