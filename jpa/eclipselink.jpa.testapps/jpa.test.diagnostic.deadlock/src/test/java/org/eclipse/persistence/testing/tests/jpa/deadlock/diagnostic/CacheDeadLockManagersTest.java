/*
 * Copyright (c) 2024, 2025 Oracle and/or its affiliates. All rights reserved.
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
//     Oracle - initial API and implementation
//     11/27/2026-6.0 Doug Clarke
//       - Bounded cache-key waits and exception-safe lock release (follow-up to issue 2861),
//         developed with assistance from Claude Code (Anthropic), per the Eclipse Foundation generative AI policy.
//     12/07/2026-6.0 Doug Clarke
//       - A shared-cache merge failure after the database commit no longer fails the commit; the test checks the
//         row with an independent JDBC read (suggested in review by Robert Patrick), developed with assistance from
//         Claude Code (Anthropic), per the Eclipse Foundation generative AI policy.
//     12/13/2026-6.0 Doug Clarke
//       - The recovery also covers protected objects in the server cache, pending bulk updates and objects the merge
//         was still adding to the cache (reported in review by Robert Patrick), developed with assistance from
//         Claude Code (Anthropic), per the Eclipse Foundation generative AI policy.
package org.eclipse.persistence.testing.tests.jpa.deadlock.diagnostic;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Persistence;
import jakarta.persistence.Query;
import junit.framework.Test;
import junit.framework.TestSuite;
import org.eclipse.persistence.config.MergeManagerOperationMode;
import org.eclipse.persistence.config.PersistenceUnitProperties;
import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.descriptors.DescriptorEvent;
import org.eclipse.persistence.descriptors.DescriptorEventAdapter;
import org.eclipse.persistence.exceptions.ConcurrencyException;
import org.eclipse.persistence.internal.helper.ConcurrencyManager;
import org.eclipse.persistence.internal.helper.ConcurrencyUtil;
import org.eclipse.persistence.internal.helper.WriteLockManager;
import org.eclipse.persistence.internal.identitymaps.CacheKey;
import org.eclipse.persistence.internal.jpa.EJBQueryImpl;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.internal.sessions.IdentityMapAccessor;
import org.eclipse.persistence.jpa.JpaEntityManager;
import org.eclipse.persistence.jpa.JpaEntityManagerFactory;
import org.eclipse.persistence.logging.AbstractSessionLog;
import org.eclipse.persistence.queries.ObjectBuildingQuery;
import org.eclipse.persistence.testing.framework.jpa.junit.JUnitTestCase;
import org.eclipse.persistence.testing.framework.junit.JUnitTestCaseHelper;
import org.eclipse.persistence.testing.models.jpa.deadlock.diagnostic.CacheDeadLockDetectionDetail;
import org.eclipse.persistence.testing.models.jpa.deadlock.diagnostic.CacheDeadLockDetectionMaster;
import org.eclipse.persistence.testing.models.jpa.deadlock.diagnostic.CacheDeadLockDetectionProtected;
import org.eclipse.persistence.testing.models.jpa.deadlock.diagnostic.DeadLockDiagnosticTableCreator;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

public class CacheDeadLockManagersTest extends JUnitTestCase {

    public static final int RECORDS_NO = 10;

    public CacheDeadLockManagersTest() {
    }

    public CacheDeadLockManagersTest(String name) {
        super(name);
        setPuName(getPersistenceUnitName());
    }

    public static Test suite() {
        TestSuite suite = new TestSuite();
        suite.setName("CacheDeadLockDetectionTest");
        suite.addTest(new CacheDeadLockManagersTest("testSetup"));
        suite.addTest(new CacheDeadLockManagersTest("testWriteLockManagerAcquireLocksForClone"));
        suite.addTest(new CacheDeadLockManagersTest("testAbstractSessionCacheKeyFromTargetSessionForMerge"));
        suite.addTest(new CacheDeadLockManagersTest("testAbstractSessionCacheKeyFromTargetSessionForMergeWithLockedCacheKey"));
        suite.addTest(new CacheDeadLockManagersTest("testRecoveryInvalidatesProtectedObjectInServerCache"));
        suite.addTest(new CacheDeadLockManagersTest("testRecoveryInvalidatesObjectsChangedByBulkUpdate"));
        suite.addTest(new CacheDeadLockManagersTest("testRecoveryInvalidatesProtectedObjectsChangedByBulkUpdate"));
        suite.addTest(new CacheDeadLockManagersTest("testRecoveryInvalidatesReferencedObjectAddedByMerge"));
        suite.addTest(new CacheDeadLockManagersTest("testFailedRecoveryIsSevere"));
        return suite;
    }

    /**
     * The setup is done as a test, both to record its failure, and to allow
     * execution in the server.
     */
    public void testSetup() {
        final String PU_NAME = "cachedeadlockdetection-pu";

        EntityManagerFactory emf = Persistence.createEntityManagerFactory(PU_NAME, JUnitTestCaseHelper.getDatabaseProperties());
        EntityManager em = emf.createEntityManager();
        new DeadLockDiagnosticTableCreator().replaceTables(((JpaEntityManager)em).getServerSession());
        clearCache(PU_NAME);
        try {
            em.getTransaction().begin();
            initData(em);
            em.getTransaction().commit();
        } catch (Exception e) {
            e.printStackTrace();
            throw new RuntimeException();
        } finally {
            if (em.getTransaction().isActive()) {
                em.getTransaction().rollback();
            }
            if (em.isOpen()) {
                em.close();
            }
            if (emf.isOpen()) {
                emf.close();
            }
        }
    }

    public void testWriteLockManagerAcquireLocksForClone() {
        final String PU_NAME = "cachedeadlockdetection-pu";

        EntityManagerFactory emf = Persistence.createEntityManagerFactory(PU_NAME, JUnitTestCaseHelper.getDatabaseProperties());
        EntityManager em = emf.createEntityManager();
        AbstractSession serverSession = ((JpaEntityManager)em).getServerSession();
        LogWrapper logWrapper = new LogWrapper();
        serverSession.setSessionLog(logWrapper);
        AbstractSessionLog.setLog(logWrapper);
        try {
            Long primaryKey = Long.valueOf(1L);
            Query query = em.createQuery("SELECT c FROM CacheDeadLockDetectionMaster c WHERE c.id = :id");
            query.setParameter("id", primaryKey);
            CacheDeadLockDetectionMaster result = (CacheDeadLockDetectionMaster) query.getSingleResult();
            ClassDescriptor descriptor = serverSession.getDescriptor(CacheDeadLockDetectionMaster.class);
            CacheKey cacheKey = serverSession.retrieveCacheKey(primaryKey, descriptor, null, (ObjectBuildingQuery) ((EJBQueryImpl)query).getDatabaseQuery());
            cacheKey.setInvalidationState(CacheKey.CACHE_KEY_INVALID);
            //Tricky part with some negative value to simulate deadlock detection.
            ConcurrencyUtil.SINGLETON.setMaxAllowedSleepTime(-1000000);
            ConcurrencyUtil.SINGLETON.setAllowConcurrencyExceptionToBeFiredUp(true);
            WriteLockManager writeLockManager = new WriteLockManager();
            Map map = writeLockManager.acquireLocksForClone(result, descriptor, cacheKey, serverSession);
        } catch (Exception e) {
            assertEquals(2, logWrapper.getMessageCount(WriteLockManager.class.getName() + ".acquireLocksForClone"));
            //WriteLockManager.acquireLocksForClone acquire read lock, not write lock -> not any "...acquire writing.." message
            assertEquals(0, logWrapper.getMessageCount("waitingOnAcquireWritingCacheKey: true  waiting to acquire writing: --- CacheKey  (org.eclipse.persistence.testing.models.jpa.deadlock.diagnostic.CacheDeadLockDetectionMaster):  (primaryKey: 1)"));
            assertEquals(1, logWrapper.getMessageCount("Waiting to acquire (read lock): --- CacheKey  (org.eclipse.persistence.testing.models.jpa.deadlock.diagnostic.CacheDeadLockDetectionMaster):  (primaryKey: 1)"));
        } finally {
            if (em != null) {
                if (em.isOpen()) {
                    em.close();
                }
            }
        }
    }

    public void testAbstractSessionCacheKeyFromTargetSessionForMerge() {
        final String PU_NAME = "cachedeadlockdetection-loopwait-pu";
        final long MASTER_ID = 1000L;
        final long DETAIL_ID_1 = 1111L;
        final long DETAIL_ID_2 = 1112L;

        EntityManagerFactory emf = Persistence.createEntityManagerFactory(PU_NAME, JUnitTestCaseHelper.getDatabaseProperties());
        EntityManager em = emf.createEntityManager();
        assertEquals(MergeManagerOperationMode.WAITLOOP, ConcurrencyUtil.SINGLETON.getConcurrencyManagerAllowGetCacheKeyForMergeMode());
        clearCache(PU_NAME);
        try {
            em.getTransaction().begin();
            CacheDeadLockDetectionMaster cacheDeadLockDetectionMaster = new CacheDeadLockDetectionMaster(MASTER_ID, "M1000");
            CacheDeadLockDetectionDetail cacheDeadLockDetectionDetail1 = new CacheDeadLockDetectionDetail(DETAIL_ID_1, "D1111");
            cacheDeadLockDetectionDetail1.setMaster(cacheDeadLockDetectionMaster);
            em.persist(cacheDeadLockDetectionMaster);
            em.persist(cacheDeadLockDetectionDetail1);
            em.getTransaction().commit();

            IdentityMapAccessor identityMapAccessor = (IdentityMapAccessor) ((JpaEntityManager)em).getServerSession().getIdentityMapAccessor();
            CacheKey cacheKey = identityMapAccessor.getCacheKeyForObject(cacheDeadLockDetectionMaster);
            Semaphore semaphore = new Semaphore(1);
            semaphore.acquire();
            Object backupObject = cacheKey.getObject();
            //Lock existing cache key by another thread
            Thread thread = new Thread(new Runnable() {
                @Override
                public void run() {
                    try {
                        cacheKey.acquire(true);
                        cacheKey.setObject(null);
                        semaphore.acquire();
                        cacheKey.setObject(backupObject);
                        cacheKey.release();
                    } catch (InterruptedException e) {
                        throw new RuntimeException(e);
                    }
                }
            });
            thread.start();

            em.getTransaction().begin();
            CacheDeadLockDetectionDetail cacheDeadLockDetectionDetail2 = new CacheDeadLockDetectionDetail(DETAIL_ID_2, "D1112");
            cacheDeadLockDetectionDetail2.setMaster(cacheDeadLockDetectionMaster);
            em.persist(cacheDeadLockDetectionDetail2);
            //Release semaphore which block second thread and unlock cacheKey to allow process next piece of code without any issue.
            semaphore.release();
            em.getTransaction().commit();
            CacheDeadLockDetectionDetail findResult = em.find(CacheDeadLockDetectionDetail.class, DETAIL_ID_2);
            assertEquals(DETAIL_ID_2, findResult.getId());
            assertEquals("D1112", findResult.getName());
        } catch (Exception e) {
            e.printStackTrace();
            throw new RuntimeException();
        } finally {
            if (em.getTransaction().isActive()) {
                em.getTransaction().rollback();
            }
            if (em.isOpen()) {
                em.close();
            }
            if (emf.isOpen()) {
                emf.close();
            }
        }
    }

    public void testAbstractSessionCacheKeyFromTargetSessionForMergeWithLockedCacheKey() throws Exception {
        final String PU_NAME = "cachedeadlockdetection-loopwait-pu";
        final long MASTER_ID = 2000L;
        final long DETAIL_ID_1 = 2111L;
        final long DETAIL_ID_2 = 2222L;

        EntityManagerFactory emf = Persistence.createEntityManagerFactory(PU_NAME, JUnitTestCaseHelper.getDatabaseProperties());
        EntityManager em = emf.createEntityManager();
        AbstractSession serverSession = ((JpaEntityManager)em).getServerSession();
        LogWrapper logWrapper = new LogWrapper();
        serverSession.setSessionLog(logWrapper);
        AbstractSessionLog.setLog(logWrapper);
        assertEquals(MergeManagerOperationMode.WAITLOOP, ConcurrencyUtil.SINGLETON.getConcurrencyManagerAllowGetCacheKeyForMergeMode());
        clearCache(PU_NAME);
        try {
            em.getTransaction().begin();
            CacheDeadLockDetectionMaster cacheDeadLockDetectionMaster = new CacheDeadLockDetectionMaster(MASTER_ID, "M2000");
            CacheDeadLockDetectionDetail cacheDeadLockDetectionDetail1 = new CacheDeadLockDetectionDetail(DETAIL_ID_1, "D2111");
            cacheDeadLockDetectionDetail1.setMaster(cacheDeadLockDetectionMaster);
            em.persist(cacheDeadLockDetectionMaster);
            em.persist(cacheDeadLockDetectionDetail1);
            em.getTransaction().commit();

            IdentityMapAccessor identityMapAccessor = (IdentityMapAccessor) ((JpaEntityManager)em).getServerSession().getIdentityMapAccessor();
            CacheKey cacheKey = identityMapAccessor.getCacheKeyForObject(cacheDeadLockDetectionMaster);
            Semaphore semaphore = new Semaphore(0);
            CountDownLatch cacheKeyLocked = new CountDownLatch(1);
            Object backupObject = cacheKey.getObject();
            FutureTask<Void> lockOwner = new FutureTask<>(() -> {
                cacheKey.acquire(true);
                try {
                    cacheKey.setObject(null);
                    cacheKeyLocked.countDown();
                    semaphore.acquire();
                } finally {
                    cacheKey.setObject(backupObject);
                    cacheKey.release();
                }
                return null;
            });
            Thread thread = new Thread(lockOwner);
            thread.setDaemon(true);
            thread.start();
            try {
                assertTrue("The other thread did not acquire the cache key", cacheKeyLocked.await(30, TimeUnit.SECONDS));
                em.getTransaction().begin();
                CacheDeadLockDetectionDetail cacheDeadLockDetectionDetail2 = new CacheDeadLockDetectionDetail(DETAIL_ID_2, "D2222");
                cacheDeadLockDetectionDetail2.setMaster(cacheDeadLockDetectionMaster);
                em.persist(cacheDeadLockDetectionDetail2);
                // Allow diagnostic logging again after the preceding test's deadlock report.
                Thread.sleep(1000);
                // The insert is committed before the shared-cache merge runs. A concurrency failure in that
                // merge must not be reported as a rollback: the caller could retry work that is already in the database.
                em.getTransaction().commit();
                assertEquals("The committed row must be in the database", "D2222", readDetailNameDirectly(DETAIL_ID_2));
                assertTrue("The merge failure must be logged",
                        logWrapper.getMessageCount("merging its changes into the shared cache failed") >= 1);
                CacheKey detailCacheKey = identityMapAccessor.getCacheKeyForObject(cacheDeadLockDetectionDetail2);
                assertTrue("The partially merged object must be invalidated",
                        detailCacheKey == null || detailCacheKey.getInvalidationState() == CacheKey.CACHE_KEY_INVALID);
                assertNull(ConcurrencyManager.getDeferredLockManager(Thread.currentThread()));
                assertFalse(AbstractSession.getThreadsToWaitMergeManagerWaitingDeferredCacheKeysSnapshot().containsKey(Thread.currentThread()));
                assertTrue(logWrapper.getMessageCount("Page 08 start") >= 1);
                assertTrue(logWrapper.getMessageCount("competing thread: " + thread) >= 1);
            } finally {
                semaphore.release();
                thread.join(TimeUnit.SECONDS.toMillis(30));
                assertFalse("The cache key owner did not finish", thread.isAlive());
                lockOwner.get();
            }
        } finally {
            if (em.getTransaction().isActive()) {
                em.getTransaction().rollback();
            }
            if (em.isOpen()) {
                em.close();
            }
            if (emf.isOpen()) {
                emf.close();
            }
        }
    }

    /**
     * A protected object is cached in the client session and in the server session. When the merge into the shared
     * cache fails after the commit, both entries must be invalidated, or a new EntityManager reads the old value.
     */
    public void testRecoveryInvalidatesProtectedObjectInServerCache() {
        final long id = 3001L;
        LogWrapper log = commitWithFailedMerge(CacheDeadLockDetectionProtected.class, null,
                setup -> setup.persist(new CacheDeadLockDetectionProtected(id, "before")),
                em -> em.find(CacheDeadLockDetectionProtected.class, id).setName("after"),
                reader -> assertEquals("A new EntityManager must read the committed value", "after",
                        reader.find(CacheDeadLockDetectionProtected.class, id).getName()));
        assertRecovered(log);
    }

    /**
     * A bulk update invalidates the objects it changed at the end of the merge into the shared cache. When the merge
     * fails before that, the recovery must still invalidate them.
     */
    public void testRecoveryInvalidatesObjectsChangedByBulkUpdate() {
        final long id = 4001L;
        LogWrapper log = commitWithFailedMerge(CacheDeadLockDetectionDetail.class, null,
                setup -> setup.persist(new CacheDeadLockDetectionMaster(id, "before")),
                em -> {
                    assertEquals(1, em.createQuery("UPDATE CacheDeadLockDetectionMaster m SET m.name = 'after' WHERE m.id = :id")
                            .setParameter("id", id).executeUpdate());
                    em.persist(new CacheDeadLockDetectionDetail(4002L, "new"));
                },
                reader -> assertEquals("A new EntityManager must read the value the bulk update committed", "after",
                        reader.find(CacheDeadLockDetectionMaster.class, id).getName()));
        assertRecovered(log);
    }

    /**
     * The bulk update of a protected entity must be invalidated in the server session as well.
     */
    public void testRecoveryInvalidatesProtectedObjectsChangedByBulkUpdate() {
        final long id = 5001L;
        LogWrapper log = commitWithFailedMerge(CacheDeadLockDetectionDetail.class, null,
                setup -> setup.persist(new CacheDeadLockDetectionProtected(id, "before")),
                em -> {
                    assertEquals(1, em.createQuery("UPDATE CacheDeadLockDetectionProtected p SET p.name = 'after' WHERE p.id = :id")
                            .setParameter("id", id).executeUpdate());
                    em.persist(new CacheDeadLockDetectionDetail(5002L, "new"));
                },
                reader -> assertEquals("A new EntityManager must read the value the bulk update committed", "after",
                        reader.find(CacheDeadLockDetectionProtected.class, id).getName()));
        assertRecovered(log);
    }

    /**
     * Merging a new object also adds an unchanged object it refers to, if that object is not cached. That object has no
     * change set. When the merge fails while adding it, the recovery must not leave it in the cache as valid.
     */
    public void testRecoveryInvalidatesReferencedObjectAddedByMerge() {
        final long id = 6001L;
        LogWrapper log = commitWithFailedMerge(CacheDeadLockDetectionMaster.class, null,
                setup -> setup.persist(new CacheDeadLockDetectionMaster(id, "master")),
                em -> {
                    CacheDeadLockDetectionDetail detail = new CacheDeadLockDetectionDetail(6002L, "new");
                    em.persist(detail);
                    em.flush();
                    em.unwrap(JpaEntityManager.class).getServerSession().getIdentityMapAccessor()
                            .removeFromIdentityMap(id, CacheDeadLockDetectionMaster.class);
                    // Read after the flush, so the object is built in the unit of work only and the merge must add it.
                    detail.setMaster(em.find(CacheDeadLockDetectionMaster.class, id));
                },
                reader -> {
                    AbstractSession session = reader.unwrap(JpaEntityManager.class).getServerSession();
                    CacheKey key = session.getIdentityMapAccessorInstance().getCacheKeyForObjectForLock(id,
                            CacheDeadLockDetectionMaster.class, session.getDescriptor(CacheDeadLockDetectionMaster.class));
                    assertTrue("An object the failed merge added must not stay valid in the cache",
                            key == null || key.getObject() == null || key.getInvalidationState() == CacheKey.CACHE_KEY_INVALID);
                });
        assertRecovered(log);
    }

    /**
     * When the recovery itself fails, the cache may still be wrong, so this is logged as SEVERE. The commit still
     * returns normally, because the transaction is in the database, and the changed objects are still invalidated.
     */
    public void testFailedRecoveryIsSevere() {
        final long id = 7001L;
        LogWrapper log = commitWithFailedMerge(CacheDeadLockDetectionMaster.class,
                // The merge holds this key; releasing it here makes the recovery fail when it releases the key again.
                session -> session.getIdentityMapAccessorInstance().getCacheKeyForObjectForLock(id,
                        CacheDeadLockDetectionMaster.class, session.getDescriptor(CacheDeadLockDetectionMaster.class)).release(),
                setup -> setup.persist(new CacheDeadLockDetectionMaster(id, "before")),
                em -> em.find(CacheDeadLockDetectionMaster.class, id).setName("after"),
                reader -> assertEquals("after", reader.find(CacheDeadLockDetectionMaster.class, id).getName()));
        assertEquals(0, log.getMessageCount("[EL Warning]"));
        assertTrue("A failed recovery must be logged as SEVERE", log.getMessageCount("[EL Severe]") >= 1);
        assertEquals(1, log.getMessageCount("the shared cache could not be fully repaired"));
    }

    private static void assertRecovered(LogWrapper log) {
        assertEquals(1, log.getMessageCount("merging its changes into the shared cache failed"));
        assertTrue("A recovered merge failure must be logged as WARNING", log.getMessageCount("[EL Warning]") >= 1);
        assertEquals("A recovered merge failure must not be logged as SEVERE", 0, log.getMessageCount("[EL Severe]"));
    }

    /**
     * Commit {@code work} and make the merge into the shared cache fail with a ConcurrencyException at the first
     * merged object of type {@code failOn}, after calling {@code beforeFailure} (if not null) with the server session.
     * Then run {@code check} in a new EntityManager.
     *
     * @return the log of the server session
     */
    private static LogWrapper commitWithFailedMerge(Class<?> failOn, Consumer<AbstractSession> beforeFailure,
                                                    Consumer<EntityManager> setup, Consumer<EntityManager> work,
                                                    Consumer<EntityManager> check) {
        LogWrapper log = new LogWrapper();
        try (EntityManagerFactory emf = Persistence.createEntityManagerFactory("cachedeadlockdetection-recovery-pu", JUnitTestCaseHelper.getDatabaseProperties())) {
            AbstractSession serverSession = emf.unwrap(JpaEntityManagerFactory.class).getServerSession();
            emf.runInTransaction(setup);
            serverSession.setSessionLog(log);
            AtomicInteger failures = new AtomicInteger();
            try (EntityManager em = emf.createEntityManager()) {
                em.getTransaction().begin();
                try {
                    work.accept(em);
                    em.flush();
                    serverSession.getDescriptor(failOn).getEventManager().addListener(new DescriptorEventAdapter() {
                        @Override
                        public void postMerge(DescriptorEvent event) {
                            if (failures.getAndIncrement() == 0) {
                                if (beforeFailure != null) {
                                    beforeFailure.accept(serverSession);
                                }
                                throw ConcurrencyException.waitWasInterrupted("forced by the test");
                            }
                        }
                    });
                    em.getTransaction().commit();
                } finally {
                    if (em.getTransaction().isActive()) {
                        em.getTransaction().rollback();
                    }
                }
            }
            assertTrue("The merge into the shared cache did not fail", failures.get() >= 1);
            try (EntityManager reader = emf.createEntityManager()) {
                check.accept(reader);
            }
        }
        return log;
    }

    private static void initData(EntityManager em) {
        for (int i = 1, j = 1; i <= RECORDS_NO; i++, j = j + 2) {
            CacheDeadLockDetectionMaster cacheDeadLockDetectionMaster = new CacheDeadLockDetectionMaster(i, "M" + i);
            CacheDeadLockDetectionDetail cacheDeadLockDetectionDetail1 = new CacheDeadLockDetectionDetail(j, "D" + j);
            CacheDeadLockDetectionDetail cacheDeadLockDetectionDetail2 = new CacheDeadLockDetectionDetail(j + 1, "D" + (j + 1));
            cacheDeadLockDetectionDetail1.setMaster(cacheDeadLockDetectionMaster);
            cacheDeadLockDetectionDetail2.setMaster(cacheDeadLockDetectionMaster);
            em.persist(cacheDeadLockDetectionMaster);
            em.persist(cacheDeadLockDetectionDetail1);
            em.persist(cacheDeadLockDetectionDetail2);
        }
    }

    /**
     * Read a detail row through a separate JDBC connection, outside EclipseLink and its cache,
     * so the test sees what is actually committed in the database.
     */
    private static String readDetailNameDirectly(long id) throws Exception {
        Map<String, String> properties = JUnitTestCaseHelper.getDatabaseProperties();
        try (Connection connection = DriverManager.getConnection(properties.get(PersistenceUnitProperties.JDBC_URL),
                properties.get(PersistenceUnitProperties.JDBC_USER), properties.get(PersistenceUnitProperties.JDBC_PASSWORD));
             PreparedStatement statement = connection.prepareStatement("SELECT NAME FROM CACHEDEADLOCK_DETAIL WHERE ID = ?")) {
            statement.setLong(1, id);
            try (ResultSet result = statement.executeQuery()) {
                return result.next() ? result.getString(1) : null;
            }
        }
    }
}
