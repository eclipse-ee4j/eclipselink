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
//     11/29/2026-5.0 Doug Clarke
//       - #3052: lock contention checks for locking sub-selects and paginated locking queries,
//         developed with assistance from Claude Code (Anthropic), per the Eclipse Foundation generative AI policy.
//     11/30/2026-5.0 Doug Clarke
//       - #3052: count only identified lock timeouts as a held lock, propagate any other failure of the
//         competing update, developed with assistance from Claude Code (Anthropic).
//     12/24/2026-5.0 Doug Clarke
//       - #3255: paging shapes (max results only, first result only), rows outside the page stay free,
//         NOWAIT on a paginated query, developed with assistance from Claude Code (Anthropic),
//         per the Eclipse Foundation generative AI policy.
//     12/26/2026-5.0 Doug Clarke
//       - #3255: the row before the page is only checked on H2, PostgreSQL locks the rows OFFSET skips,
//         developed with assistance from Claude Code (Anthropic), per the Eclipse Foundation generative AI policy.
package org.eclipse.persistence.jpa.test.locking;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.LockModeType;
import jakarta.persistence.LockTimeoutException;
import jakarta.persistence.PessimisticLockException;
import jakarta.persistence.TypedQuery;

import org.eclipse.persistence.exceptions.EclipseLinkException;
import org.eclipse.persistence.expressions.ExpressionBuilder;
import org.eclipse.persistence.internal.databaseaccess.Platform;
import org.eclipse.persistence.jpa.JpaEntityManager;
import org.eclipse.persistence.jpa.JpaEntityManagerFactory;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.jpa.test.framework.Property;
import org.eclipse.persistence.jpa.test.locking.model.LockingDog;
import org.eclipse.persistence.queries.ReadAllQuery;
import org.eclipse.persistence.queries.ReportQuery;
import org.eclipse.persistence.sessions.UnitOfWork;
import org.junit.AfterClass;
import org.junit.Assert;
import org.junit.Assume;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;
import org.junit.runner.RunWith;

/**
 * Checks that a pessimistic lock really holds the row, by trying to update the row from a second
 * connection while the locking transaction is still open. Checking the result or the generated SQL
 * alone does not show a lost lock: the query returns the same rows with or without the locking clause.
 * <p>
 * Each locking case has an unlocked control that must let the competing update through, so the test
 * cannot pass merely because the competing update is slow or blocked for another reason.
 */
@RunWith(EmfRunner.class)
public class TestPessimisticLockContention {
    @Emf(createTables = DDLGen.DROP_CREATE, classes = { LockingDog.class, }, properties = {
            @Property(name = "eclipselink.cache.shared.default", value = "false") })
    private EntityManagerFactory emf;

    /** How long the competing update may wait before the row counts as locked. */
    private static final long BLOCK_WAIT_MS = 3000;
    /** How long an update of an unlocked row may take. */
    private static final long FREE_WAIT_MS = 30000;

    private static ExecutorService executor;

    private int targetId;
    /** The ids of the five rows, in ascending order; the target is the third. */
    private List<Integer> ids;

    @BeforeClass
    public static void beforeClass() {
        executor = Executors.newCachedThreadPool();
    }

    @AfterClass
    public static void afterClass() {
        executor.shutdownNow();
    }

    @Before
    public void before() {
        EntityManager em = emf.createEntityManager();
        try {
            em.getTransaction().begin();
            em.createQuery("DELETE FROM LockingDog").executeUpdate();
            List<LockingDog> dogs = new ArrayList<>();
            for (int i = 0; i < 5; i++) {
                LockingDog dog = new LockingDog();
                em.persist(dog);
                dogs.add(dog);
            }
            em.getTransaction().commit();
            ids = new ArrayList<>();
            for (LockingDog dog : dogs) {
                ids.add(dog.getId());
            }
            ids.sort(null);
            targetId = ids.get(2);
        } finally {
            if (em.getTransaction().isActive()) {
                em.getTransaction().rollback();
            }
            em.close();
        }
    }

    private Platform getPlatform() {
        return emf.unwrap(JpaEntityManagerFactory.class).getDatabaseSession().getPlatform();
    }

    /**
     * {@code SELECT d FROM LockingDog d WHERE d.id IN (SELECT s.id FROM LockingDog s WHERE s.id = :id [FOR UPDATE])}
     * built with the native API, so only the sub-select carries the lock.
     */
    private List<?> runSubSelect(EntityManager em, boolean lockSubSelect) {
        ExpressionBuilder sub = new ExpressionBuilder(LockingDog.class);
        ReportQuery subQuery = new ReportQuery(LockingDog.class, sub);
        subQuery.addAttribute("id");
        subQuery.setSelectionCriteria(sub.get("id").equal(targetId));
        if (lockSubSelect) {
            subQuery.acquireLocks();
        }
        ExpressionBuilder outer = new ExpressionBuilder(LockingDog.class);
        ReadAllQuery query = new ReadAllQuery(LockingDog.class, outer);
        query.setSelectionCriteria(outer.get("id").in(subQuery));
        return em.unwrap(JpaEntityManager.class).createQuery(query).getResultList();
    }

    /** A paginated top-level query for the target row, locked or not. */
    private List<LockingDog> runPaginated(EntityManager em, boolean lock) {
        return runPage(em, targetId, 0, 1, lock ? LockModeType.PESSIMISTIC_WRITE : null, null);
    }

    /**
     * {@code SELECT d FROM LockingDog d WHERE d.id >= :fromId ORDER BY d.id} with the given first result
     * and max results (a negative value leaves the setting out), lock mode and lock timeout hint (null
     * leaves them out).
     */
    private List<LockingDog> runPage(EntityManager em, int fromId, int firstResult, int maxResults,
                                     LockModeType lockMode, Integer lockTimeout) {
        TypedQuery<LockingDog> query = em.createQuery(
                "SELECT d FROM LockingDog d WHERE d.id >= :id ORDER BY d.id", LockingDog.class)
                .setParameter("id", fromId);
        if (firstResult >= 0) {
            query.setFirstResult(firstResult);
        }
        if (maxResults >= 0) {
            query.setMaxResults(maxResults);
        }
        if (lockMode != null) {
            query.setLockMode(lockMode);
        }
        if (lockTimeout != null) {
            query.setHint("jakarta.persistence.lock.timeout", lockTimeout);
        }
        return query.getResultList();
    }

    private interface Reader {
        List<?> read(EntityManager em);
    }

    /**
     * Runs {@code reader} in an open transaction, then tries to update the target row from a second
     * connection. Returns true when that update is held back: still waiting after BLOCK_WAIT_MS, or
     * rejected by the database's own lock timeout (see {@link #isLockTimeout(Throwable)}). Any other
     * failure of the competing update fails the test, so a connection, SQL or commit error cannot pass
     * for a lock. Once the first transaction has ended, the competing update must either have updated
     * exactly one row or have ended with a lock timeout.
     */
    private boolean isTargetRowLockedBy(Reader reader) throws Exception {
        return isRowLockedBy(targetId, reader, List.of(targetId));
    }

    /**
     * As {@link #isTargetRowLockedBy(Reader)}, for the row {@code rowId}, with {@code reader} expected to
     * return the rows {@code expectedIds} in that order.
     */
    private boolean isRowLockedBy(int rowId, Reader reader, List<Integer> expectedIds) throws Exception {
        EntityManager em = emf.createEntityManager();
        Future<Integer> competingUpdate = null;
        boolean locked;
        boolean checked = false;
        try {
            em.getTransaction().begin();
            // Hold one database transaction for the read. EclipseLink only does this by itself when the
            // top-level query locks; a lock taken by a sub-select would otherwise be released at once by
            // the auto-commit read connection, whatever SQL was printed.
            em.unwrap(UnitOfWork.class).beginEarlyTransaction();
            List<?> result = reader.read(em);
            List<Integer> resultIds = new ArrayList<>();
            for (Object dog : result) {
                resultIds.add(((LockingDog) dog).getId());
            }
            Assert.assertEquals("query result", expectedIds, resultIds);

            competingUpdate = executor.submit(() -> updateRow(rowId));
            try {
                Assert.assertEquals("competing update count", 1,
                        competingUpdate.get(BLOCK_WAIT_MS, TimeUnit.MILLISECONDS).intValue());
                locked = false;
            } catch (TimeoutException stillWaiting) {
                locked = true;
            } catch (ExecutionException failure) {
                requireLockTimeout(failure);
                locked = true;
            }
            checked = true;
        } finally {
            if (em.getTransaction().isActive()) {
                em.getTransaction().rollback();
            }
            em.close();
            if (competingUpdate != null && !checked) {
                // The test has already failed; do not let the competing update outlive it.
                competingUpdate.cancel(true);
            }
        }

        // The first transaction is gone, so the competing update must finish now, one way or the other.
        try {
            Assert.assertEquals("competing update count after the lock was released", 1,
                    competingUpdate.get(FREE_WAIT_MS, TimeUnit.MILLISECONDS).intValue());
        } catch (ExecutionException failure) {
            requireLockTimeout(failure);
            Assert.assertTrue("the competing update failed although the row was not locked", locked);
        }
        return locked;
    }

    /** Updates the row {@code rowId} in its own transaction and returns the update count. */
    private int updateRow(int rowId) {
        EntityManager em2 = emf.createEntityManager();
        try {
            em2.getTransaction().begin();
            int count = em2.createQuery("UPDATE LockingDog d SET d.name = 'changed' WHERE d.id = :id")
                    .setParameter("id", rowId).executeUpdate();
            em2.getTransaction().commit();
            return count;
        } finally {
            if (em2.getTransaction().isActive()) {
                em2.getTransaction().rollback();
            }
            em2.close();
        }
    }

    /** Rethrows the competing update's failure unless it is an identified lock timeout. */
    private static void requireLockTimeout(ExecutionException failure) {
        if (!isLockTimeout(failure.getCause())) {
            throw new AssertionError("the competing update failed for a reason other than a lock timeout",
                    failure.getCause());
        }
    }

    /**
     * True when {@code failure}, or one of its causes, is a lock timeout: a JPA LockTimeoutException or
     * PessimisticLockException, or an SQLException with the lock-timeout code of a database the tests
     * run on.
     */
    private static boolean isLockTimeout(Throwable failure) {
        Map<Throwable, Boolean> seen = new IdentityHashMap<>();
        Throwable t = failure;
        while (t != null && seen.put(t, Boolean.TRUE) == null) {
            if (t instanceof LockTimeoutException || t instanceof PessimisticLockException) {
                return true;
            }
            if (t instanceof SQLException sql && isLockTimeoutCode(sql)) {
                return true;
            }
            Throwable cause = t.getCause();
            if (cause == null && t instanceof EclipseLinkException ele) {
                cause = ele.getInternalException();
            }
            t = cause;
        }
        return false;
    }

    private static boolean isLockTimeoutCode(SQLException e) {
        int code = e.getErrorCode();
        String state = e.getSQLState();
        return code == 50200                // H2: Timeout trying to lock table
                || code == 1205             // MySQL, MariaDB: Lock wait timeout exceeded
                || code == 1222             // SQL Server: Lock request time out period exceeded
                || code == -911             // Db2: deadlock or timeout, rolled back (SQLSTATE 40001)
                || code == -913             // Db2: deadlock or timeout (SQLSTATE 57033)
                || code == 54               // Oracle: ORA-00054 resource busy
                || code == 30006            // Oracle: ORA-30006 resource busy, WAIT timeout expired
                || "40XL1".equals(state)    // Derby: lock could not be obtained within the time requested
                || "55P03".equals(state);   // PostgreSQL: lock_not_available
    }

    /** Lost lock reported on #3054: H2 printed no FOR UPDATE for a locking sub-select. */
    @Test
    public void testLockingSubSelectHoldsLock() throws Exception {
        Platform platform = getPlatform();
        // Oracle does not allow FOR UPDATE in a sub-select.
        Assume.assumeFalse("FOR UPDATE in a sub-select is not supported on " + platform, platform.isOracle());
        // Known gaps, not covered by this test (#3060): MySQLPlatform and DB2Platform suppress FOR UPDATE for every
        // statement (shouldPrintForUpdateClause() returns false) and append it only to the top-level query,
        // the pattern H2Platform briefly had, so a locking sub-select loses its lock there. Derby prints the
        // clause but does not hold the row.
        Assume.assumeFalse("a locking sub-select does not lock on " + platform,
                platform.isMySQL() || platform.isMariaDB() || platform.isDB2() || platform.isDerby());
        Assert.assertTrue("a locking sub-select must lock the row it selects",
                isTargetRowLockedBy(em -> runSubSelect(em, true)));
    }

    @Test
    public void testUnlockedSubSelectDoesNotLock() throws Exception {
        Assert.assertFalse("an unlocked sub-select must not lock the row",
                isTargetRowLockedBy(em -> runSubSelect(em, false)));
    }

    @Test
    public void testPaginatedLockingQueryHoldsLock() throws Exception {
        Platform platform = getPlatform();
        // Pessimistic locking with query row limits is not supported on Oracle, see TestPessimisticLocking.
        // Known gap: on Derby a paginated FOR UPDATE WITH RS query does not hold the row.
        Assume.assumeFalse("Platform " + platform + " is not supported for this test",
                platform.isOracle() || platform.isDerby());
        Assert.assertTrue("a paginated PESSIMISTIC_WRITE query must lock the row it returns",
                isTargetRowLockedBy(em -> runPaginated(em, true)));
    }

    @Test
    public void testPaginatedUnlockedQueryDoesNotLock() throws Exception {
        Assert.assertFalse("a paginated query without a lock mode must not lock the row",
                isTargetRowLockedBy(em -> runPaginated(em, false)));
    }

    /** Oracle does not support pessimistic locking with row limits; Derby does not hold a paginated row. */
    private void assumePaginatedLockingHoldsRows() {
        Platform platform = getPlatform();
        Assume.assumeFalse("Platform " + platform + " is not supported for this test",
                platform.isOracle() || platform.isDerby());
    }

    /** Only setMaxResults: H2 prints {@code LIMIT ? OFFSET ?} too, and the lock must still follow it. */
    @Test
    public void testMaxResultsOnlyLockingQueryHoldsLock() throws Exception {
        assumePaginatedLockingHoldsRows();
        Assert.assertTrue("a PESSIMISTIC_WRITE query with max results must lock the row it returns",
                isRowLockedBy(targetId, em -> runPage(em, targetId, -1, 1, LockModeType.PESSIMISTIC_WRITE, null),
                        List.of(targetId)));
    }

    /**
     * Only setFirstResult: the page starts one row before the target and ends at the last row. H2Platform
     * prints LIMIT/OFFSET only when max results is set, so this is the shape that keeps the locking clause
     * in its usual place and skips the first rows in JDBC.
     */
    @Test
    public void testFirstResultOnlyLockingQueryHoldsLock() throws Exception {
        assumePaginatedLockingHoldsRows();
        Assert.assertTrue("a PESSIMISTIC_WRITE query with a first result must lock the rows it returns",
                isRowLockedBy(targetId, em -> runPage(em, ids.get(1), 1, -1, LockModeType.PESSIMISTIC_WRITE, null),
                        ids.subList(2, 5)));
    }

    /** A page in the middle of the rows: first result and max results both set, two rows returned. */
    @Test
    public void testMiddlePageLockingQueryHoldsEveryRowOfThePage() throws Exception {
        assumePaginatedLockingHoldsRows();
        Reader page = em -> runPage(em, ids.get(0), 2, 2, LockModeType.PESSIMISTIC_WRITE, null);
        List<Integer> pageIds = ids.subList(2, 4);
        Assert.assertTrue("the first row of the page must be locked", isRowLockedBy(ids.get(2), page, pageIds));
        Assert.assertTrue("the last row of the page must be locked", isRowLockedBy(ids.get(3), page, pageIds));
    }

    /**
     * The rows outside the page stay free. Checked on H2, the platform whose clause order #3052 changed,
     * for the rows before and after the page, and on PostgreSQL for the row after it: PostgreSQL also
     * locks the rows that OFFSET skips. Other databases may lock the rows a query scans (for example
     * InnoDB next-key locks), so the check does not apply there.
     */
    @Test
    public void testPaginatedLockingQueryLeavesRowsOutsideThePageFree() throws Exception {
        Platform platform = getPlatform();
        Assume.assumeTrue("rows outside the page are only checked on H2 and PostgreSQL, not on " + platform,
                platform.isH2() || platform.isPostgreSQL());
        Reader page = em -> runPage(em, ids.get(0), 2, 1, LockModeType.PESSIMISTIC_WRITE, null);
        List<Integer> pageIds = List.of(targetId);
        Assert.assertTrue("the row of the page must be locked", isRowLockedBy(targetId, page, pageIds));
        if (platform.isH2()) {
            // PostgreSQL also locks the rows that OFFSET skips (documented for SELECT ... FOR UPDATE), so this
            // is only checked on H2, which locks the returned rows only.
            Assert.assertFalse("the row before the page must stay free", isRowLockedBy(ids.get(1), page, pageIds));
        }
        Assert.assertFalse("the row after the page must stay free", isRowLockedBy(ids.get(3), page, pageIds));
    }

    /**
     * A paginated query with a lock timeout of 0 (FOR UPDATE NOWAIT where the platform supports it) must
     * lock its row, and a second NOWAIT query for that row must fail with a lock error instead of waiting.
     */
    @Test
    public void testPaginatedNoWaitLockingQueryHoldsLockAndFailsFast() throws Exception {
        assumePaginatedLockingHoldsRows();
        Reader noWaitPage = em -> runPage(em, targetId, 0, 1, LockModeType.PESSIMISTIC_WRITE, 0);
        Assert.assertTrue("a paginated NOWAIT query must lock the row it returns",
                isRowLockedBy(targetId, noWaitPage, List.of(targetId)));

        Platform platform = getPlatform();
        Assume.assumeTrue("the competing NOWAIT read is only checked on H2 and PostgreSQL, not on " + platform,
                platform.isH2() || platform.isPostgreSQL());
        EntityManager em = emf.createEntityManager();
        try {
            em.getTransaction().begin();
            Assert.assertEquals(List.of(targetId), toIds(runPage(em, targetId, 0, 1, LockModeType.PESSIMISTIC_WRITE, 0)));
            Future<List<LockingDog>> competingRead = executor.submit(() -> {
                EntityManager em2 = emf.createEntityManager();
                try {
                    em2.getTransaction().begin();
                    return runPage(em2, targetId, 0, 1, LockModeType.PESSIMISTIC_WRITE, 0);
                } finally {
                    if (em2.getTransaction().isActive()) {
                        em2.getTransaction().rollback();
                    }
                    em2.close();
                }
            });
            try {
                List<LockingDog> read = competingRead.get(FREE_WAIT_MS, TimeUnit.MILLISECONDS);
                Assert.fail("the competing NOWAIT read returned " + toIds(read) + " while the row was locked");
            } catch (ExecutionException failure) {
                requireLockTimeout(failure);
            }
        } finally {
            if (em.getTransaction().isActive()) {
                em.getTransaction().rollback();
            }
            em.close();
        }
    }

    private static List<Integer> toIds(List<LockingDog> dogs) {
        List<Integer> result = new ArrayList<>();
        for (LockingDog dog : dogs) {
            result.add(dog.getId());
        }
        return result;
    }
}
