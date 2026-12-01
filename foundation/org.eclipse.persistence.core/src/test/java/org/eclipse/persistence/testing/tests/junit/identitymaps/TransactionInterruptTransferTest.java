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
//     12/01/2026-6.0 Robert Patrick
//       - TransactionInterruptTransferProbe, the review reproducer for interrupt ownership across a
//         transaction-thread transfer (issue 2861, pull request 3072).
//     12/01/2026-6.0 Doug Clarke
//       - The probe adapted as a JUnit test with same-thread and different-thread completion,
//         developed with assistance from Claude Code (Anthropic), per the Eclipse Foundation generative AI policy.
package org.eclipse.persistence.testing.tests.junit.identitymaps;

import java.lang.reflect.Proxy;
import java.util.Collections;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;

import jakarta.transaction.Status;
import jakarta.transaction.Synchronization;
import jakarta.transaction.Transaction;
import jakarta.transaction.TransactionManager;
import org.eclipse.persistence.config.MergeManagerOperationMode;
import org.eclipse.persistence.config.ReferenceMode;
import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.internal.databaseaccess.DatabaseAccessor;
import org.eclipse.persistence.internal.helper.ConcurrencyManager;
import org.eclipse.persistence.internal.helper.ConcurrencyUtil;
import org.eclipse.persistence.internal.helper.DeferredLockManager;
import org.eclipse.persistence.internal.identitymaps.CacheKey;
import org.eclipse.persistence.internal.sessions.DatabaseSessionImpl;
import org.eclipse.persistence.internal.sessions.ObjectChangeSet;
import org.eclipse.persistence.internal.sessions.UnitOfWorkChangeSet;
import org.eclipse.persistence.internal.sessions.UnitOfWorkImpl;
import org.eclipse.persistence.sessions.DatabaseLogin;
import org.eclipse.persistence.sessions.SessionEvent;
import org.eclipse.persistence.sessions.SessionEventAdapter;
import org.eclipse.persistence.transaction.JTATransactionController;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.eclipse.persistence.testing.tests.junit.identitymaps.CacheKeyConcurrencyTest.HANG_GUARD_SECONDS;
import static org.junit.jupiter.api.Assertions.*;

/**
 * An interrupt consumed by a cache-key wait belongs to the thread it was consumed on, also when an
 * external transaction completes on another thread.
 * <p>
 * Adapted from Robert Patrick's TransactionInterruptTransferProbe, the reproducer he attached to his
 * review of pull request 3072. It drives the native {@code JTASynchronizationListener} lifecycle of a
 * {@code UnitOfWorkImpl}; the transaction manager is a proxy and JDBC is skipped, so no database is used.
 * During {@code beforeCompletion()} a {@code postCommitTransaction} listener calls
 * {@code getOriginalVersionOfObject()} while a producer holds an empty key, and the worker waits in the
 * ORIGIN merge wait. The test interrupts that worker (or not, as a control). {@code beforeCompletion()}
 * returns with the merge manager's deferred lock manager still at depth one, and
 * {@code afterCompletion(STATUS_ROLLEDBACK)} then runs on another thread, which moves that manager to
 * itself ({@code UnitOfWorkImpl.verifyMutexThreadIntegrityBeforeRelease()}), or on the same thread.
 * The interrupt must stay on the interrupted worker and never move to the completion thread.
 */
@Timeout(value = 120, unit = TimeUnit.SECONDS)
public class TransactionInterruptTransferTest {

    public static class Entity {
        public int id;

        public Entity() {
        }

        Entity(int id) {
            this.id = id;
        }
    }

    static class NoConnectionAccessor extends DatabaseAccessor {
        NoConnectionAccessor(DatabaseLogin login) {
            setLogin(login);
        }
    }

    private final AtomicReference<Synchronization> synchronization = new AtomicReference<>();
    private final AtomicReference<Throwable> failure = new AtomicReference<>();
    private final Transaction transaction = proxy(Transaction.class);
    private volatile boolean callbackEntered;
    private volatile boolean callbackReturned;
    private volatile boolean beforeReturned;
    private volatile boolean workerInterruptedAfterBefore;
    private volatile boolean workerInterruptedAtEnd;
    private volatile boolean completionInterruptedAtEnd;
    private volatile int deferredDepth;
    private volatile boolean completeOnWorker;
    private volatile CacheKey mergeKey;

    private <T> T proxy(Class<T> type) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, (proxy, method, args) ->
            switch (method.getName()) {
                case "getStatus" -> Status.STATUS_ACTIVE;
                case "getTransaction" -> transaction;
                case "registerSynchronization" -> {
                    synchronization.set((Synchronization) args[0]);
                    yield null;
                }
                case "toString" -> "TestTransactionBoundary";
                case "hashCode" -> System.identityHashCode(proxy);
                case "equals" -> proxy == args[0];
                default -> throw new AssertionError("Unexpected stub call: " + method.getName());
            }));
    }

    private static boolean hasFrame(Thread thread, String method) {
        for (StackTraceElement frame : thread.getStackTrace()) {
            if (frame.getMethodName().equals(method)) {
                return true;
            }
        }
        return false;
    }

    @ParameterizedTest(name = "interrupt={0}, completion on another thread={1}")
    @CsvSource({"true, true", "false, true", "true, false", "false, false"})
    public void interruptStaysWithTheConsumingThread(boolean interrupt, boolean completionOnAnotherThread) throws Exception {
        String previousMode = ConcurrencyUtil.SINGLETON.getConcurrencyManagerAllowGetCacheKeyForMergeMode();
        ConcurrencyUtil.SINGLETON.setConcurrencyManagerAllowGetCacheKeyForMergeMode(MergeManagerOperationMode.ORIGIN);
        DatabaseLogin login = new DatabaseLogin();
        login.useExternalTransactionController();
        login.dontUseExternalConnectionPooling();
        DatabaseSessionImpl session = new DatabaseSessionImpl(login);
        session.setAccessor(new NoConnectionAccessor(login));
        ClassDescriptor descriptor = new ClassDescriptor();
        descriptor.setJavaClass(Entity.class);
        descriptor.setTableName("TRANSACTION_INTERRUPT_TRANSFER");
        descriptor.addPrimaryKeyFieldName("ID");
        descriptor.addDirectMapping("id", "ID");
        session.addDescriptor(descriptor);
        session.initializeDescriptors(Collections.singletonList(descriptor), false);
        JTATransactionController controller = new JTATransactionController(proxy(TransactionManager.class));
        session.setExternalTransactionController(controller);
        controller.setSession(session);
        UnitOfWorkImpl uow = new UnitOfWorkImpl(session, ReferenceMode.HARD);
        controller.bindToCurrentTransaction(uow, session);
        assertNotNull(synchronization.get(), "Native synchronization registered");
        CacheKey producer = session.getIdentityMapAccessorInstance().acquireLockNoWait(2, Entity.class, false, descriptor);
        assertNotNull(producer, "Producer holds the empty key");
        session.getEventManager().addListener(new SessionEventAdapter() {
            @Override
            public void postCommitTransaction(SessionEvent event) {
                callbackEntered = true;
                mergeKey = uow.getMergeManager().getAcquiredLocks().get(0);
                assertSame(Thread.currentThread(), mergeKey.getActiveThread(), "Native acquireWriteLocks owns the merge key");
                uow.getOriginalVersionOfObject(new Entity(2));
                callbackReturned = true;
            }
        });

        Thread worker = new Thread(() -> {
            try {
                uow.beginEarlyTransaction();
                uow.writeChanges();
                UnitOfWorkChangeSet changes = new UnitOfWorkChangeSet();
                ObjectChangeSet change = new ObjectChangeSet(1, descriptor, new Entity(1), changes, false);
                changes.getAllChangeSets().put(change, change);
                changes.setHasChanges(true);
                uow.setUnitOfWorkChangeSet(changes);
                synchronization.get().beforeCompletion();
                beforeReturned = true;
                workerInterruptedAfterBefore = Thread.currentThread().isInterrupted();
                DeferredLockManager manager = ConcurrencyManager.getDeferredLockManager(Thread.currentThread());
                assertNotNull(manager, "beforeCompletion keeps the outer deferred lock manager");
                deferredDepth = manager.getThreadDepth();
                if (!completionOnAnotherThread) {
                    // The worker may be interrupted by design, so wait without an interruptible call.
                    long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(HANG_GUARD_SECONDS);
                    while (!completeOnWorker && System.nanoTime() < until) {
                        Thread.onSpinWait();
                    }
                    assertTrue(completeOnWorker, "Same-thread completion released");
                    synchronization.get().afterCompletion(Status.STATUS_ROLLEDBACK);
                }
            } catch (Throwable t) {
                failure.compareAndSet(null, t);
            } finally {
                workerInterruptedAtEnd = Thread.currentThread().isInterrupted();
            }
        }, "transfer-test-worker");
        Thread completion = new Thread(() -> {
            try {
                synchronization.get().afterCompletion(Status.STATUS_ROLLEDBACK);
            } catch (Throwable t) {
                failure.compareAndSet(null, t);
            } finally {
                completionInterruptedAtEnd = Thread.currentThread().isInterrupted();
            }
        }, "transfer-test-completion");
        worker.setDaemon(true);
        completion.setDaemon(true);
        try {
            worker.start();
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(HANG_GUARD_SECONDS);
            while (worker.isAlive() && System.nanoTime() < deadline) {
                Thread.State state = worker.getState();
                if (callbackEntered && hasFrame(worker, "getCacheKeyFromTargetSessionForMerge")
                        && (state == Thread.State.WAITING || state == Thread.State.TIMED_WAITING)) {
                    break;
                }
                LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(1));
            }
            assertNull(failure.get(), "Setup");
            assertTrue(callbackEntered && hasFrame(worker, "getCacheKeyFromTargetSessionForMerge"), "Worker reached the ORIGIN wait");
            assertSame(Thread.currentThread(), producer.getActiveThread(), "Producer still holds its key");
            if (interrupt) {
                worker.interrupt();
            } else {
                producer.release();
            }
            deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(HANG_GUARD_SECONDS);
            while (!beforeReturned && worker.isAlive() && System.nanoTime() < deadline) {
                LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(1));
            }
            assertNull(failure.get(), "beforeCompletion");
            assertTrue(beforeReturned && callbackReturned, "Native beforeCompletion returned");
            assertEquals(1, deferredDepth, "The outer deferred lock manager is kept at depth one");
            assertEquals(interrupt, workerInterruptedAfterBefore,
                    "The worker's own interrupt is visible when beforeCompletion returns");
            if (producer.getActiveThread() == Thread.currentThread()) {
                producer.release();
            }

            if (completionOnAnotherThread) {
                worker.join(TimeUnit.SECONDS.toMillis(HANG_GUARD_SECONDS));
                completion.start();
                completion.join(TimeUnit.SECONDS.toMillis(HANG_GUARD_SECONDS));
                assertFalse(completion.isAlive(), "afterCompletion returned");
                assertFalse(completionInterruptedAtEnd, "The interrupt must not move to the completion thread");
            } else {
                completeOnWorker = true;
                worker.join(TimeUnit.SECONDS.toMillis(HANG_GUARD_SECONDS));
            }
            assertFalse(worker.isAlive(), "Worker finished");
            assertNull(failure.get(), "Transaction completion");
            assertEquals(interrupt, workerInterruptedAtEnd, "The interrupted worker keeps its interrupt");

            assertNull(ConcurrencyManager.getDeferredLockManager(worker), "Worker deferred lock manager removed");
            assertNull(ConcurrencyManager.getDeferredLockManager(completion), "Completion deferred lock manager removed");
            assertNull(ConcurrencyManager.getReadLockManager(worker), "Worker read lock manager absent");
            assertNull(ConcurrencyManager.getReadLockManager(completion), "Completion read lock manager absent");
            AtomicReference<Throwable> freshFailure = new AtomicReference<>();
            Thread fresh = new Thread(() -> {
                try {
                    for (CacheKey key : new CacheKey[] {producer, mergeKey}) {
                        assertNull(key.getActiveThread(), "Ownership cleared");
                        assertEquals(0, key.getDepth(), "Depth cleared");
                        assertEquals(0, key.getNumberOfReaders(), "Readers cleared");
                        assertTrue(key.getInstanceLock().tryLock(5, TimeUnit.SECONDS), "State lock free");
                        key.getInstanceLock().unlock();
                        assertTrue(key.acquireNoWait(), "A fresh thread reacquires the key");
                        key.release();
                    }
                } catch (Throwable t) {
                    freshFailure.set(t);
                }
            }, "transfer-test-reacquirer");
            fresh.start();
            fresh.join(TimeUnit.SECONDS.toMillis(HANG_GUARD_SECONDS));
            assertFalse(fresh.isAlive(), "Fresh thread finished");
            assertNull(freshFailure.get(), "Fresh-thread reacquisition");
        } finally {
            if (producer.getActiveThread() == Thread.currentThread()) {
                producer.release();
            }
            completeOnWorker = true;
            if (worker.isAlive()) {
                worker.interrupt();
                worker.join(TimeUnit.SECONDS.toMillis(HANG_GUARD_SECONDS));
            }
            if (completion.isAlive()) {
                completion.interrupt();
                completion.join(TimeUnit.SECONDS.toMillis(HANG_GUARD_SECONDS));
            }
            ConcurrencyUtil.SINGLETON.setConcurrencyManagerAllowGetCacheKeyForMergeMode(previousMode);
        }
    }
}
