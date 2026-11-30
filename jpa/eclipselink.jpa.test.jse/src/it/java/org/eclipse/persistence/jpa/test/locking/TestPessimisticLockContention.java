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
//     11/29/2026-6.0 Doug Clarke
//       - #3052: lock contention checks for locking sub-selects and paginated locking queries,
//         developed with assistance from Claude Code (Anthropic), per the Eclipse Foundation generative AI policy.
package org.eclipse.persistence.jpa.test.locking;

import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.LockModeType;
import jakarta.persistence.TypedQuery;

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
            LockingDog target = null;
            for (int i = 0; i < 5; i++) {
                LockingDog dog = new LockingDog();
                em.persist(dog);
                if (i == 2) {
                    target = dog;
                }
            }
            em.getTransaction().commit();
            targetId = target.getId();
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
        TypedQuery<LockingDog> query = em.createQuery(
                "SELECT d FROM LockingDog d WHERE d.id >= :id ORDER BY d.id", LockingDog.class)
                .setParameter("id", targetId).setFirstResult(0).setMaxResults(1);
        if (lock) {
            query.setLockMode(LockModeType.PESSIMISTIC_WRITE);
        }
        return query.getResultList();
    }

    private interface Reader {
        List<?> read(EntityManager em);
    }

    /**
     * Runs {@code reader} in an open transaction, then tries to update the target row from a second
     * connection. Returns true when that update is held back: still waiting after BLOCK_WAIT_MS, or
     * rejected by the database's own lock timeout.
     */
    private boolean isTargetRowLockedBy(Reader reader) throws Exception {
        EntityManager em = emf.createEntityManager();
        Future<Integer> competingUpdate = null;
        try {
            em.getTransaction().begin();
            // Hold one database transaction for the read. EclipseLink only does this by itself when the
            // top-level query locks; a lock taken by a sub-select would otherwise be released at once by
            // the auto-commit read connection, whatever SQL was printed.
            em.unwrap(UnitOfWork.class).beginEarlyTransaction();
            List<?> result = reader.read(em);
            Assert.assertEquals("query result", 1, result.size());
            Assert.assertEquals("query result", targetId, ((LockingDog) result.get(0)).getId());

            competingUpdate = executor.submit(() -> {
                EntityManager em2 = emf.createEntityManager();
                try {
                    em2.getTransaction().begin();
                    int count = em2.createQuery("UPDATE LockingDog d SET d.name = 'changed' WHERE d.id = :id")
                            .setParameter("id", targetId).executeUpdate();
                    em2.getTransaction().commit();
                    return count;
                } finally {
                    if (em2.getTransaction().isActive()) {
                        em2.getTransaction().rollback();
                    }
                    em2.close();
                }
            });
            try {
                Assert.assertEquals("competing update count", Integer.valueOf(1),
                        competingUpdate.get(BLOCK_WAIT_MS, TimeUnit.MILLISECONDS));
                return false;
            } catch (TimeoutException stillWaiting) {
                return true;
            } catch (ExecutionException lockTimeout) {
                // For example H2 error 50200 "Timeout trying to lock table".
                return true;
            }
        } finally {
            if (em.getTransaction().isActive()) {
                em.getTransaction().rollback();
            }
            em.close();
            if (competingUpdate != null) {
                // Once the first transaction is gone the competing update must finish one way or the other.
                try {
                    competingUpdate.get(FREE_WAIT_MS, TimeUnit.MILLISECONDS);
                } catch (ExecutionException ignored) {
                    // a lock timeout already reported above
                }
            }
        }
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
                platform.isMySQL() || platform.isDB2() || platform.isDerby());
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
}
