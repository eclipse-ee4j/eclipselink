/*
 * Copyright (c) 2024, 2026 Oracle and/or its affiliates. All rights reserved.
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
package org.eclipse.persistence.testing.tests.jpa.deadlock.diagnostic;

import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Persistence;

import junit.framework.Test;
import junit.framework.TestSuite;
import org.junit.Assert;

import org.eclipse.persistence.config.MergeManagerOperationMode;
import org.eclipse.persistence.exceptions.ConcurrencyException;
import org.eclipse.persistence.internal.helper.ConcurrencyManager;
import org.eclipse.persistence.internal.helper.ConcurrencyUtil;
import org.eclipse.persistence.internal.identitymaps.CacheKey;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.internal.sessions.IdentityMapAccessor;
import org.eclipse.persistence.jpa.JpaEntityManager;
import org.eclipse.persistence.logging.AbstractSessionLog;
import org.eclipse.persistence.logging.SessionLog;
import org.eclipse.persistence.testing.framework.jpa.junit.JUnitTestCase;
import org.eclipse.persistence.testing.framework.junit.JUnitTestCaseHelper;
import org.eclipse.persistence.testing.models.jpa.deadlock.diagnostic.CacheDeadLockDetectionDetail;
import org.eclipse.persistence.testing.models.jpa.deadlock.diagnostic.CacheDeadLockDetectionMaster;
import org.eclipse.persistence.testing.models.jpa.deadlock.diagnostic.DeadLockDiagnosticTableCreator;

public class CacheDeadLockDetectionTest extends JUnitTestCase {

    public static final int RECORDS_NO = 10;
    private static final long TIMEOUT_SECONDS = 10;
    private static final String PERSISTENCE_UNIT = "cachedeadlockdetection-pu";

    public CacheDeadLockDetectionTest() {
    }

    public CacheDeadLockDetectionTest(String name) {
        super(name);
        setPuName(getPersistenceUnitName());
    }

    public static Test suite() {
        TestSuite suite = new TestSuite();
        suite.setName("CacheDeadLockDetectionTest");
        suite.addTest(new CacheDeadLockDetectionTest("testSetup"));
        suite.addTest(new CacheDeadLockDetectionTest("testVerifyPersistenceAndBasicLogOutput"));
        suite.addTest(new CacheDeadLockDetectionTest("testVerifySemaphorePersistenceProperties"));
        suite.addTest(new CacheDeadLockDetectionTest("testUncontendedReadLock"));
        suite.addTest(new CacheDeadLockDetectionTest("testReadLockAfterOwnerRelease"));
        suite.addTest(new CacheDeadLockDetectionTest("testWorkerFailureIsPropagated"));
        suite.addTest(new CacheDeadLockDetectionTest("testInterruptedOrchestrationReleasesLocks"));
        suite.addTest(new CacheDeadLockDetectionTest("testFailedOrchestrationRestoresState"));
        suite.addTest(new CacheDeadLockDetectionTest("testRepeatedDiagnosticsRestoreState"));
        return suite;
    }

    public void testSetup() {
        try (DiagnosticState state = new DiagnosticState();
                EntityManagerFactory emf = createFactory(PERSISTENCE_UNIT);
                EntityManager em = emf.createEntityManager()) {
            new DeadLockDiagnosticTableCreator().replaceTables(((JpaEntityManager) em).getServerSession());
            try {
                em.getTransaction().begin();
                initData(em);
                em.getTransaction().commit();
            } finally {
                if (em.getTransaction().isActive()) {
                    em.getTransaction().rollback();
                }
            }
        }
    }

    public void testVerifyPersistenceAndBasicLogOutput() throws Exception {
        try (DiagnosticState state = new DiagnosticState();
                EntityManagerFactory emf = createFactory(PERSISTENCE_UNIT);
                EntityManager em = emf.createEntityManager()) {
            CacheKey cacheKey = findCacheKey(em);
            verifyPersistenceProperties();
            LogWrapper log = state.captureLog(((JpaEntityManager) em).getServerSession());
            // A positive frequency shorter than the contention threshold also permits an
            // immediate repeat after another test's massive dump. Zero disables dumping.
            ConcurrencyUtil.SINGLETON.setMaxAllowedFrequencyToProduceMassiveDumpLogMessage(1L);
            try (ReadLockTask reader = new ReadLockTask(cacheKey, true, () -> { })) {
                try {
                    reader.awaitResult();
                    fail("The held cache key must cause a concurrency exception");
                } catch (ConcurrencyException expected) {
                    assertEquals(ConcurrencyException.WAIT_WAS_INTERRUPTED, expected.getErrorCode());
                }
                assertTrue("The reader must produce the tiny diagnostic",
                        log.getMessageCount("Stuck thread problem: unique tiny message number") > 0);
                assertTrue("The reader must produce the massive diagnostic",
                        log.getMessageCount("Start full concurrency manager state (massive) dump No") > 0);
            }
            assertFreshReaderSucceeds(cacheKey);
        }
    }

    public void testVerifySemaphorePersistenceProperties() {
        try (DiagnosticState state = new DiagnosticState();
                EntityManagerFactory emf = createFactory("cachedeadlocksemaphore-pu");
                EntityManager em = emf.createEntityManager()) {
            verifySemaphoreProperties();
        }
    }

    public void testUncontendedReadLock() throws Exception {
        try (DiagnosticState state = new DiagnosticState();
                EntityManagerFactory emf = createFactory(PERSISTENCE_UNIT);
                EntityManager em = emf.createEntityManager()) {
            assertFreshReaderSucceeds(findCacheKey(em));
        }
    }

    public void testReadLockAfterOwnerRelease() throws Exception {
        try (DiagnosticState state = new DiagnosticState();
                EntityManagerFactory emf = createFactory(PERSISTENCE_UNIT);
                EntityManager em = emf.createEntityManager()) {
            CacheKey cacheKey = findCacheKey(em);
            ConcurrencyUtil.SINGLETON.setAllowInterruptedExceptionFired(false);
            try (ReadLockTask reader = new ReadLockTask(cacheKey, true, () -> { })) {
                reader.awaitWaiting();
                reader.releaseOwner();
                reader.awaitResult();
            }
            assertFreshReaderSucceeds(cacheKey);
        }
    }

    public void testWorkerFailureIsPropagated() throws Exception {
        try (DiagnosticState state = new DiagnosticState();
                EntityManagerFactory emf = createFactory(PERSISTENCE_UNIT);
                EntityManager em = emf.createEntityManager()) {
            CacheKey cacheKey = findCacheKey(em);
            AssertionError failure = new AssertionError("Failure while holding a read lock");
            try (ReadLockTask reader = new ReadLockTask(cacheKey, false, () -> { throw failure; })) {
                try {
                    reader.awaitResult();
                    fail("The worker failure must reach the test thread");
                } catch (AssertionError expected) {
                    assertSame(failure, expected);
                }
            }
            assertFreshReaderSucceeds(cacheKey);
        }
    }

    public void testInterruptedOrchestrationReleasesLocks() throws Exception {
        try (DiagnosticState state = new DiagnosticState();
                EntityManagerFactory emf = createFactory(PERSISTENCE_UNIT);
                EntityManager em = emf.createEntityManager()) {
            CacheKey cacheKey = findCacheKey(em);
            ConcurrencyUtil.SINGLETON.setAllowInterruptedExceptionFired(false);
            try {
                try (ReadLockTask reader = new ReadLockTask(cacheKey, true, () -> { })) {
                    reader.awaitWaiting();
                    Thread.currentThread().interrupt();
                    reader.awaitResult();
                    fail("The interrupted wait must fail");
                }
            } catch (InterruptedException expected) {
                assertTrue("Cleanup must preserve the interruption", Thread.currentThread().isInterrupted());
                assertEquals("Cleanup must not hide a worker failure", 0, expected.getSuppressed().length);
            } finally {
                Thread.interrupted();
            }
            assertFreshReaderSucceeds(cacheKey);
        }
    }

    public void testFailedOrchestrationRestoresState() throws Exception {
        SessionLog originalLog = AbstractSessionLog.getLog();
        long originalFrequency = ConcurrencyUtil.SINGLETON.getMaxAllowedFrequencyToProduceMassiveDumpLogMessage();
        AssertionError failure = new AssertionError("Failure after starting the reader");
        try (DiagnosticState state = new DiagnosticState();
                EntityManagerFactory emf = createFactory(PERSISTENCE_UNIT);
                EntityManager em = emf.createEntityManager()) {
            CacheKey cacheKey = findCacheKey(em);
            AbstractSession session = ((JpaEntityManager) em).getServerSession();
            SessionLog sessionLog = session.getSessionLog();
            try (DiagnosticState nestedState = new DiagnosticState()) {
                nestedState.captureLog(session);
                ConcurrencyUtil.SINGLETON.setAllowInterruptedExceptionFired(false);
                ConcurrencyUtil.SINGLETON.setMaxAllowedFrequencyToProduceMassiveDumpLogMessage(1L);
                try (ReadLockTask reader = new ReadLockTask(cacheKey, true, () -> { })) {
                    reader.awaitWaiting();
                    throw failure;
                }
            } catch (AssertionError expected) {
                assertSame(failure, expected);
                assertEquals("Cleanup must not hide a worker failure", 0, expected.getSuppressed().length);
            }
            assertSame(sessionLog, session.getSessionLog());
            verifyPersistenceProperties();
            assertFreshReaderSucceeds(cacheKey);
        }
        assertSame(originalLog, AbstractSessionLog.getLog());
        assertEquals(originalFrequency, ConcurrencyUtil.SINGLETON.getMaxAllowedFrequencyToProduceMassiveDumpLogMessage());
    }

    public void testRepeatedDiagnosticsRestoreState() throws Exception {
        try (DiagnosticState state = new DiagnosticState()) {
            SessionLog originalLog = AbstractSessionLog.getLog();
            ConcurrencyUtil.SINGLETON.setMaxAllowedFrequencyToProduceMassiveDumpLogMessage(37L);
            testVerifySemaphorePersistenceProperties();
            testVerifyPersistenceAndBasicLogOutput();
            testVerifySemaphorePersistenceProperties();
            testVerifyPersistenceAndBasicLogOutput();
            assertSame(originalLog, AbstractSessionLog.getLog());
            assertEquals(37L, ConcurrencyUtil.SINGLETON.getMaxAllowedFrequencyToProduceMassiveDumpLogMessage());
        }
    }

    private static EntityManagerFactory createFactory(String persistenceUnit) {
        return Persistence.createEntityManagerFactory(persistenceUnit, JUnitTestCaseHelper.getDatabaseProperties());
    }

    private static CacheKey findCacheKey(EntityManager em) {
        CacheDeadLockDetectionMaster master = em.find(CacheDeadLockDetectionMaster.class, 1L);
        assertNotNull("The persisted master must exist", master);
        assertEquals("M1", master.getName());
        IdentityMapAccessor accessor = (IdentityMapAccessor) ((JpaEntityManager) em).getServerSession().getIdentityMapAccessor();
        CacheKey cacheKey = accessor.getCacheKeyForObject(master);
        assertNotNull(cacheKey);
        assertNotNull("Keep the shared cache key populated", cacheKey.getObject());
        return cacheKey;
    }

    private static void assertFreshReaderSucceeds(CacheKey cacheKey) throws Exception {
        assertNull(cacheKey.getActiveThread());
        assertEquals(0, cacheKey.getDepth());
        assertEquals(0, cacheKey.getNumberOfReaders());
        try (ReadLockTask reader = new ReadLockTask(cacheKey, false, () -> { })) {
            reader.awaitResult();
        }
        assertEquals(0, cacheKey.getNumberOfReaders());
    }

    private static void assertThreadClean(Thread thread) {
        assertNull(ConcurrencyManager.getReadLockManager(thread));
        assertNull(ConcurrencyManager.getDeferredLockManager(thread));
        assertFalse(ConcurrencyManager.getThreadsToWaitOnAcquireReadLockSnapshot().containsKey(thread));
        assertFalse(ConcurrencyManager.getThreadsToWaitOnAcquireReadLockMethodNameSnapshot().containsKey(thread));
        assertFalse(ConcurrencyManager.getThreadsToWaitOnAcquireSnapshot().containsKey(thread));
        assertFalse(ConcurrencyManager.getThreadsToWaitOnAcquireMethodNameSnapshot().containsKey(thread));
    }

    /** Owns exactly one competing reader and, optionally, the test thread's write lock. */
    private static final class ReadLockTask implements AutoCloseable {
        private final CacheKey cacheKey;
        private final FutureTask<Void> result;
        private final Thread thread;
        private boolean ownerAcquired;
        private boolean resultObserved;

        private ReadLockTask(CacheKey cacheKey, boolean holdWriteLock, Runnable whileReading) {
            this.cacheKey = cacheKey;
            result = new FutureTask<>(() -> {
                cacheKey.acquireReadLock();
                try {
                    assertNotNull(cacheKey.getObject());
                    whileReading.run();
                } finally {
                    cacheKey.releaseReadLock();
                }
                return null;
            });
            thread = new Thread(result, "cache-deadlock-diagnostic-reader");
            if (holdWriteLock) {
                assertTrue("The fixture must initially own the cache key", cacheKey.acquireNoWait());
                ownerAcquired = true;
            }
            try {
                thread.start();
            } catch (RuntimeException | Error failure) {
                releaseOwner();
                throw failure;
            }
        }

        private void awaitWaiting() throws Exception {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(TIMEOUT_SECONDS);
            while (!ConcurrencyManager.getThreadsToWaitOnAcquireReadLockSnapshot().containsKey(thread)) {
                if (result.isDone()) {
                    awaitResult();
                    fail("The reader finished before contending for the held key");
                }
                assertTrue("The reader did not enter the cache-key wait", System.nanoTime() < deadline);
                TimeUnit.MILLISECONDS.sleep(1L);
            }
        }

        private void awaitResult() throws Exception {
            try {
                result.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
                resultObserved = true;
            } catch (ExecutionException failure) {
                resultObserved = true;
                if (failure.getCause() instanceof Error error) {
                    throw error;
                }
                throw (Exception) failure.getCause();
            } catch (InterruptedException failure) {
                Thread.currentThread().interrupt();
                throw failure;
            }
        }

        private void releaseOwner() {
            if (ownerAcquired) {
                cacheKey.release();
                ownerAcquired = false;
            }
        }

        @Override
        public void close() throws Exception {
            releaseOwner();
            boolean interrupted = Thread.interrupted();
            boolean cancelled = thread.isAlive();
            try {
                if (cancelled) {
                    thread.interrupt();
                }
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(TIMEOUT_SECONDS);
                while (thread.isAlive() && System.nanoTime() < deadline) {
                    try {
                        thread.join(Math.max(1L, TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime())));
                    } catch (InterruptedException failure) {
                        interrupted = true;
                    }
                }
                assertFalse("The cache-key reader did not terminate", thread.isAlive());
                assertThreadClean(thread);
                assertThreadClean(Thread.currentThread());
                if (!resultObserved) {
                    try {
                        awaitResult();
                    } catch (ConcurrencyException failure) {
                        if (!cancelled || failure.getErrorCode() != ConcurrencyException.WAIT_WAS_INTERRUPTED) {
                            throw failure;
                        }
                    }
                }
            } finally {
                if (interrupted) {
                    Thread.currentThread().interrupt();
                }
            }
        }
    }

    /** Snapshot before PU bootstrap, which also modifies the process-wide settings. */
    private static final class DiagnosticState implements AutoCloseable {
        private final ConcurrencyUtil util = ConcurrencyUtil.SINGLETON;
        private final long acquireWaitTime = util.getAcquireWaitTime();
        private final long buildObjectWaitTime = util.getBuildObjectCompleteWaitTime();
        private final long maxSleepTime = util.getMaxAllowedSleepTime();
        private final long tinyFrequency = util.getMaxAllowedFrequencyToProduceTinyDumpLogMessage();
        private final long massiveFrequency = util.getMaxAllowedFrequencyToProduceMassiveDumpLogMessage();
        private final boolean interruptedException = util.isAllowInterruptedExceptionFired();
        private final boolean concurrencyException = util.isAllowConcurrencyExceptionToBeFiredUp();
        private final boolean readLockStackTrace = util.isAllowTakingStackTraceDuringReadLockAcquisition();
        private final boolean objectSemaphore = util.isUseSemaphoreInObjectBuilder();
        private final boolean writeSemaphore = util.isUseSemaphoreToLimitConcurrencyOnWriteLockManagerAcquireRequiredLocks();
        private final int objectThreads = util.getNoOfThreadsAllowedToObjectBuildInParallel();
        private final int writeThreads = util.getNoOfThreadsAllowedToDoWriteLockManagerAcquireRequiredLocksInParallel();
        private final String mergeMode = util.getConcurrencyManagerAllowGetCacheKeyForMergeMode();
        private final long semaphorePermit = util.getConcurrencySemaphoreMaxTimePermit();
        private final long semaphoreTimeout = util.getConcurrencySemaphoreLogTimeout();
        private final SessionLog globalLog = AbstractSessionLog.getLog();
        private AbstractSession session;
        private SessionLog sessionLog;

        private LogWrapper captureLog(AbstractSession session) {
            this.session = session;
            sessionLog = session.getSessionLog();
            LogWrapper log = new LogWrapper();
            session.setSessionLog(log);
            AbstractSessionLog.setLog(log);
            return log;
        }

        @Override
        public void close() {
            if (session != null) {
                session.setSessionLog(sessionLog);
            }
            AbstractSessionLog.setLog(globalLog);
            util.setAcquireWaitTime(acquireWaitTime);
            util.setBuildObjectCompleteWaitTime(buildObjectWaitTime);
            util.setMaxAllowedSleepTime(maxSleepTime);
            util.setMaxAllowedFrequencyToProduceTinyDumpLogMessage(tinyFrequency);
            util.setMaxAllowedFrequencyToProduceMassiveDumpLogMessage(massiveFrequency);
            util.setAllowInterruptedExceptionFired(interruptedException);
            util.setAllowConcurrencyExceptionToBeFiredUp(concurrencyException);
            util.setAllowTakingStackTraceDuringReadLockAcquisition(readLockStackTrace);
            util.setUseSemaphoreInObjectBuilder(objectSemaphore);
            util.setUseSemaphoreToLimitConcurrencyOnWriteLockManagerAcquireRequiredLocks(writeSemaphore);
            util.setNoOfThreadsAllowedToObjectBuildInParallel(objectThreads);
            util.setNoOfThreadsAllowedToDoWriteLockManagerAcquireRequiredLocksInParallel(writeThreads);
            util.setConcurrencyManagerAllowGetCacheKeyForMergeMode(mergeMode);
            util.setConcurrencySemaphoreMaxTimePermit(semaphorePermit);
            util.setConcurrencySemaphoreLogTimeout(semaphoreTimeout);
        }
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

    private void verifyPersistenceProperties() {
        Assert.assertEquals(1L, ConcurrencyUtil.SINGLETON.getAcquireWaitTime());
        Assert.assertEquals(2L, ConcurrencyUtil.SINGLETON.getMaxAllowedSleepTime());
        Assert.assertEquals(800L, ConcurrencyUtil.SINGLETON.getMaxAllowedFrequencyToProduceTinyDumpLogMessage());
        Assert.assertEquals(1000L, ConcurrencyUtil.SINGLETON.getMaxAllowedFrequencyToProduceMassiveDumpLogMessage());
        Assert.assertEquals(5L, ConcurrencyUtil.SINGLETON.getBuildObjectCompleteWaitTime());
        //MergeManagerOperationMode.ORIGIN is default value not explicitly specified in persistence.xml
        Assert.assertEquals(MergeManagerOperationMode.ORIGIN, ConcurrencyUtil.SINGLETON.getConcurrencyManagerAllowGetCacheKeyForMergeMode());
        Assert.assertTrue(ConcurrencyUtil.SINGLETON.isAllowTakingStackTraceDuringReadLockAcquisition());
        Assert.assertTrue(ConcurrencyUtil.SINGLETON.isAllowConcurrencyExceptionToBeFiredUp());
        Assert.assertTrue(ConcurrencyUtil.SINGLETON.isAllowInterruptedExceptionFired());
    }

    private void verifySemaphoreProperties() {
        Assert.assertEquals(1L, ConcurrencyUtil.SINGLETON.getAcquireWaitTime());
        Assert.assertEquals(2L, ConcurrencyUtil.SINGLETON.getMaxAllowedSleepTime());
        Assert.assertEquals(1000L, ConcurrencyUtil.SINGLETON.getMaxAllowedFrequencyToProduceTinyDumpLogMessage());
        Assert.assertEquals(2000L, ConcurrencyUtil.SINGLETON.getMaxAllowedFrequencyToProduceMassiveDumpLogMessage());
        Assert.assertTrue(ConcurrencyUtil.SINGLETON.isAllowTakingStackTraceDuringReadLockAcquisition());
        Assert.assertTrue(ConcurrencyUtil.SINGLETON.isAllowConcurrencyExceptionToBeFiredUp());
        Assert.assertTrue(ConcurrencyUtil.SINGLETON.isAllowInterruptedExceptionFired());
        Assert.assertTrue(ConcurrencyUtil.SINGLETON.isUseSemaphoreInObjectBuilder());
        Assert.assertEquals(5L, ConcurrencyUtil.SINGLETON.getNoOfThreadsAllowedToObjectBuildInParallel());
        Assert.assertTrue(ConcurrencyUtil.SINGLETON.isUseSemaphoreToLimitConcurrencyOnWriteLockManagerAcquireRequiredLocks());
        Assert.assertEquals(6L, ConcurrencyUtil.SINGLETON.getNoOfThreadsAllowedToDoWriteLockManagerAcquireRequiredLocksInParallel());
        Assert.assertEquals(7L, ConcurrencyUtil.SINGLETON.getConcurrencySemaphoreMaxTimePermit());
        Assert.assertEquals(8L, ConcurrencyUtil.SINGLETON.getConcurrencySemaphoreLogTimeout());
    }
}
