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
//     12/24/2026-5.0 Doug Clarke
//       - #3255: where H2Platform prints the locking clause of a paginated query, in both H2 modes, and that a
//         subclass that turns the locking clause off gets none, developed with assistance from Claude Code
//         (Anthropic), per the Eclipse Foundation generative AI policy.
package org.eclipse.persistence.jpa.test.locking;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import jakarta.persistence.Entity;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Id;
import jakarta.persistence.LockModeType;
import jakarta.persistence.PersistenceConfiguration;
import jakarta.persistence.PersistenceUnitTransactionType;
import jakarta.persistence.Table;
import jakarta.persistence.TypedQuery;

import org.eclipse.persistence.jpa.JpaEntityManagerFactory;
import org.eclipse.persistence.jpa.JpaQuery;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.jpa.test.locking.model.LockingDog;
import org.eclipse.persistence.platform.database.H2Platform;
import org.junit.Assert;
import org.junit.Assume;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

/**
 * The SQL that H2Platform prints for a paginated locking query (#3052): H2 only accepts the locking clause
 * after {@code LIMIT ? OFFSET ?}. Each test uses its own in-memory H2 database, in the default mode and in
 * {@code MODE=LEGACY}, and runs the query, so a clause in the wrong place fails with a syntax error.
 */
@RunWith(EmfRunner.class)
public class TestH2PaginatedLockingClause {

    private static final String LEGACY = ";MODE=LEGACY";
    private static final String REGULAR = "";

    // Only to find out which database the run is for.
    @Emf(name = "H2PaginatedLockingPlatform", classes = { LockingDog.class }, createTables = DDLGen.NONE)
    private EntityManagerFactory emf;

    @Entity(name = "PagedRow")
    @Table(name = "PAGED_ROWS")
    public static class PagedRow {
        @Id
        public int id;
        public String name;
    }

    /** An H2Platform that prints no locking clause, as a platform for a database without row locks would. */
    public static class NoLockingClauseH2Platform extends H2Platform {
        private static final long serialVersionUID = 1L;

        @Override
        public boolean shouldPrintForUpdateClause() {
            return false;
        }
    }

    @Before
    public void onlyOnH2() {
        Assume.assumeTrue("Each test uses an in-memory H2 database",
                ((JpaEntityManagerFactory) emf).getDatabaseSession().getPlatform().isH2());
    }

    @Test
    public void lockingClauseFollowsPagination() {
        for (String mode : new String[] { REGULAR, LEGACY }) {
            String sql = runPage(mode, H2Platform.class, 1, 2, LockModeType.PESSIMISTIC_WRITE, null, List.of(2, 3));
            Assert.assertTrue(mode + ": " + sql, sql.endsWith(" LIMIT ? OFFSET ? FOR UPDATE"));
            Assert.assertEquals(mode + ": one locking clause in " + sql, 1, count(sql, "FOR UPDATE"));
        }
    }

    @Test
    public void lockingClauseFollowsPaginationWithMaxResultsOnly() {
        for (String mode : new String[] { REGULAR, LEGACY }) {
            String sql = runPage(mode, H2Platform.class, -1, 2, LockModeType.PESSIMISTIC_WRITE, null, List.of(1, 2));
            Assert.assertTrue(mode + ": " + sql, sql.endsWith(" LIMIT ? OFFSET ? FOR UPDATE"));
        }
    }

    @Test
    public void noWaitClauseFollowsPagination() {
        for (String mode : new String[] { REGULAR, LEGACY }) {
            String sql = runPage(mode, H2Platform.class, 1, 2, LockModeType.PESSIMISTIC_WRITE, 0, List.of(2, 3));
            Assert.assertTrue(mode + ": " + sql, sql.endsWith(" LIMIT ? OFFSET ? FOR UPDATE NOWAIT"));
        }
    }

    @Test
    public void readLockClauseFollowsPagination() {
        for (String mode : new String[] { REGULAR, LEGACY }) {
            String sql = runPage(mode, H2Platform.class, 1, 2, LockModeType.PESSIMISTIC_READ, null, List.of(2, 3));
            Assert.assertTrue(mode + ": " + sql, sql.endsWith(" LIMIT ? OFFSET ? FOR UPDATE"));
        }
    }

    @Test
    public void unlockedPageHasNoLockingClause() {
        for (String mode : new String[] { REGULAR, LEGACY }) {
            String sql = runPage(mode, H2Platform.class, 1, 2, null, null, List.of(2, 3));
            Assert.assertTrue(mode + ": " + sql, sql.endsWith(" LIMIT ? OFFSET ?"));
            Assert.assertEquals(mode + ": no locking clause in " + sql, 0, count(sql, "FOR UPDATE"));
        }
    }

    /** First result only: no LIMIT/OFFSET is printed, so the locking clause stays at the end as before. */
    @Test
    public void firstResultOnlyKeepsLockingClauseAtTheEnd() {
        for (String mode : new String[] { REGULAR, LEGACY }) {
            String sql = runPage(mode, H2Platform.class, 1, -1, LockModeType.PESSIMISTIC_WRITE, null, List.of(2, 3, 4));
            Assert.assertTrue(mode + ": " + sql, sql.endsWith(" FOR UPDATE"));
            Assert.assertFalse(mode + ": " + sql, sql.contains("LIMIT"));
        }
    }

    /**
     * A subclass that turns the locking clause off must get none on a paginated query either, as without
     * pagination. Printing the clause after LIMIT/OFFSET must not bypass shouldPrintForUpdateClause().
     */
    @Test
    public void subclassWithoutLockingClauseGetsNoneOnAPaginatedQuery() {
        for (String mode : new String[] { REGULAR, LEGACY }) {
            String paged = runPage(mode, NoLockingClauseH2Platform.class, 1, 2, LockModeType.PESSIMISTIC_WRITE, null,
                    List.of(2, 3));
            Assert.assertEquals(mode + ": no locking clause in " + paged, 0, count(paged, "FOR UPDATE"));
            Assert.assertTrue(mode + ": " + paged, paged.endsWith(" LIMIT ? OFFSET ?"));
            String unpaged = runPage(mode, NoLockingClauseH2Platform.class, -1, -1, LockModeType.PESSIMISTIC_WRITE, null,
                    List.of(1, 2, 3, 4));
            Assert.assertEquals(mode + ": no locking clause in " + unpaged, 0, count(unpaged, "FOR UPDATE"));
        }
    }

    /**
     * Creates a private database with four rows (ids 1 to 4), runs
     * {@code SELECT r FROM PagedRow r ORDER BY r.id} with the given paging (negative leaves it out), lock mode
     * and lock timeout hint (null leaves them out) in a transaction, checks the ids it returns and returns the
     * SQL it ran, in upper case.
     */
    private static String runPage(String mode, Class<? extends H2Platform> platform, int firstResult, int maxResults,
                                  LockModeType lockMode, Integer lockTimeout, List<Integer> expectedIds) {
        String url = "jdbc:h2:mem:paged" + System.nanoTime() + mode;
        try (EntityManagerFactory factory = new PersistenceConfiguration("paged" + System.nanoTime())
                .provider("org.eclipse.persistence.jpa.PersistenceProvider")
                .managedClass(PagedRow.class)
                .transactionType(PersistenceUnitTransactionType.RESOURCE_LOCAL)
                .property(PersistenceConfiguration.JDBC_URL, url)
                .property(PersistenceConfiguration.JDBC_USER, "sa")
                .property(PersistenceConfiguration.JDBC_PASSWORD, "")
                .property(PersistenceConfiguration.JDBC_DRIVER, "org.h2.Driver")
                .property("eclipselink.target-database", platform.getName())
                .property("eclipselink.ddl-generation", "drop-and-create-tables")
                .property("eclipselink.ddl-generation.output-mode", "database")
                .property("eclipselink.weaving", "false")
                .property("eclipselink.logging.level", "OFF")
                .createEntityManagerFactory()) {
            EntityManager em = factory.createEntityManager();
            try {
                em.getTransaction().begin();
                for (int id = 1; id <= 4; id++) {
                    PagedRow row = new PagedRow();
                    row.id = id;
                    row.name = "row" + id;
                    em.persist(row);
                }
                em.getTransaction().commit();
                em.clear();

                em.getTransaction().begin();
                TypedQuery<PagedRow> query = em.createQuery("SELECT r FROM PagedRow r ORDER BY r.id", PagedRow.class);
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
                List<Integer> ids = new ArrayList<>();
                for (PagedRow row : query.getResultList()) {
                    ids.add(row.id);
                }
                String sql = query.unwrap(JpaQuery.class).getDatabaseQuery().getSQLString();
                em.getTransaction().rollback();
                Assert.assertEquals("rows returned by " + sql, expectedIds, ids);
                return sql.trim().toUpperCase(Locale.ROOT);
            } finally {
                if (em.getTransaction().isActive()) {
                    em.getTransaction().rollback();
                }
                em.close();
            }
        }
    }

    private static int count(String text, String part) {
        int count = 0;
        for (int i = text.indexOf(part); i >= 0; i = text.indexOf(part, i + 1)) {
            count++;
        }
        return count;
    }
}
