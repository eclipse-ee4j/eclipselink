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

package org.eclipse.persistence.testing.tests.junit.identitymaps;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.Writer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Vector;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.eclipse.persistence.annotations.CacheIsolationType;
import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.exceptions.ConcurrencyException;
import org.eclipse.persistence.internal.descriptors.ObjectBuilder;
import org.eclipse.persistence.internal.helper.DatabaseField;
import org.eclipse.persistence.internal.helper.ConcurrencyManager;
import org.eclipse.persistence.internal.helper.DeferredBuildRetry;
import org.eclipse.persistence.internal.helper.DeferredLockManager;
import org.eclipse.persistence.internal.identitymaps.CacheKey;
import org.eclipse.persistence.internal.sessions.AbstractRecord;
import org.eclipse.persistence.logging.AbstractSessionLog;
import org.eclipse.persistence.logging.DefaultSessionLog;
import org.eclipse.persistence.logging.SessionLog;
import org.eclipse.persistence.queries.ObjectBuildingQuery;
import org.eclipse.persistence.queries.ReadObjectQuery;
import org.eclipse.persistence.sessions.DatabaseLogin;
import org.eclipse.persistence.sessions.DatabaseRecord;
import org.eclipse.persistence.sessions.server.ConnectionPolicy;
import org.eclipse.persistence.sessions.server.ServerSession;
import org.eclipse.persistence.internal.sessions.DatabaseSessionImpl;
import org.eclipse.persistence.internal.sessions.IsolatedClientSession;
import org.eclipse.persistence.internal.sessions.UnitOfWorkImpl;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/**
 * Give-up from the deferred object-build retry must throw error 2009 and put the
 * calling thread's deferred-lock manager back to the snapshot from before the retry.
 */
@Timeout(value = 120, unit = TimeUnit.SECONDS)
public class DeferredLockMaxTriesTest {
    private static final Integer HELD_ID = 1;
    private static final Integer OUTER_ID = 2;

    @AfterEach
    public void releaseLeftoverManager() {
        releaseOwnedActiveLocksAndRemoveManager();
    }

    @Test
    public void giveUpRestoresThreadDepthAndStillThrows() throws Exception {
        CacheKey held = new CacheKey("held");
        try (ForeignOwner owner = new ForeignOwner(held)) {
            ConcurrencyException failure = assertThrows(ConcurrencyException.class,
                    () -> held.acquireLock(deferredQuery()));
            assertGiveUp(owner, held, failure);
        }
    }

    @Test
    public void retrieveCacheKeyGiveUpRestoresThreadDepth() throws Exception {
        ClassDescriptor descriptor = newDescriptor();
        ServerSession session = new ServerSession(new DatabaseLogin());
        session.addDescriptor(descriptor);
        session.initializeDescriptors(Collections.singletonList(descriptor), false);
        CountDownLatch acquired = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicReference<CacheKey> heldRef = new AtomicReference<>();
        Thread owner = new Thread(() -> {
            try {
                CacheKey heldKey = session.getIdentityMapAccessorInstance()
                        .acquireLock(HELD_ID, HeldEntity.class, descriptor, false);
                heldRef.set(heldKey);
                acquired.countDown();
                release.await();
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            } finally {
                releaseIfOwned(heldRef.get());
            }
        }, "deferred-lock-retrieve-owner");
        owner.setDaemon(true);
        owner.start();
        try {
            assertTrue(acquired.await(10, TimeUnit.SECONDS), "owner did not acquire");
            CacheKey held = heldRef.get();
            assertNotNull(held);
            assertSame(owner, held.getActiveThread());
            assertEquals(1, held.getDepth());
            assertNull(held.getObject());
            CacheKey outer = session.getIdentityMapAccessorInstance()
                    .acquireDeferredLock(OUTER_ID, HeldEntity.class, descriptor, false);
            DeferredLockManager manager = currentManager();
            int depthBefore = manager.getThreadDepth();
            ConcurrencyException failure = assertThrows(ConcurrencyException.class,
                    () -> session.retrieveCacheKey(HELD_ID, descriptor, null, deferredQuery()));
            assertEquals(ConcurrencyException.MAX_TRIES_EXCEDED_FOR_LOCK_ON_BUILD_OBJECT, failure.getErrorCode());
            assertEquals(depthBefore, currentManager().getThreadDepth());
            assertAbsent(held);
            assertSame(Thread.currentThread(), outer.getActiveThread());
            assertTrue(containsIdentity(currentManager().getActiveLocks(), outer));
            assertSame(owner, held.getActiveThread());
            assertEquals(1, held.getDepth());
        } finally {
            try {
                release.countDown();
                join(owner);
                if (heldRef.get() != null) {
                    assertNull(heldRef.get().getActiveThread());
                }
            } finally {
                releaseOwnedActiveLocksAndRemoveManager();
            }
            assertNull(ConcurrencyManager.getDeferredLockManager(Thread.currentThread()));
        }
    }

    @Test
    public void giveUpReleasesTheWriteLockTakenByTheLastAcquire() throws Exception {
        CountDownLatch releaseOwner = new CountDownLatch(1);
        CountDownLatch ownerReleased = new CountDownLatch(1);
        LastAcquireCacheKey held = new LastAcquireCacheKey(releaseOwner, ownerReleased);
        CountDownLatch acquired = new CountDownLatch(1);
        Thread owner = new Thread(() -> {
            try {
                held.acquire();
                acquired.countDown();
                releaseOwner.await();
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            } finally {
                releaseIfOwned(held);
                ownerReleased.countDown();
            }
        }, "deferred-lock-last-owner");
        owner.setDaemon(true);
        owner.start();
        CacheKey outer = new CacheKey("outer");
        try {
            assertTrue(acquired.await(10, TimeUnit.SECONDS), "owner did not acquire");
            outer.acquireDeferredLock();
            int depthBefore = currentManager().getThreadDepth();
            ConcurrencyException failure = assertThrows(ConcurrencyException.class,
                    () -> held.acquireLock(deferredQuery()));
            assertEquals(ConcurrencyException.MAX_TRIES_EXCEDED_FOR_LOCK_ON_BUILD_OBJECT, failure.getErrorCode());
            String message = failure.getMessage();
            String self = Thread.currentThread().toString();
            assertTrue(message.contains("Thread: " + self + " has a lock"), message);
            assertFalse(message.contains("Thread: null has a lock"), message);
            assertEquals(depthBefore, currentManager().getThreadDepth());
            assertNull(held.getActiveThread());
            assertEquals(0, held.getDepth());
            assertSame(Thread.currentThread(), outer.getActiveThread());
            assertAbsent(held);
            assertEquals(1001, held.acquires());
        } finally {
            releaseOwner.countDown();
            join(owner);
            releaseOwnedActiveLocksAndRemoveManager();
            assertNull(ConcurrencyManager.getDeferredLockManager(Thread.currentThread()));
            assertNull(held.getActiveThread());
        }
    }

    @Test
    public void buildObjectPrefetchGiveUpDoesNotReleaseTheOuterKey() throws Exception {
        CacheKey held = new CacheKey("held");
        try (ForeignOwner owner = new ForeignOwner(held)) {
            ClassDescriptor descriptor = new ClassDescriptor();
            CallingBuilder builder = new CallingBuilder(descriptor);
            ConcurrencyException failure = assertThrows(ConcurrencyException.class,
                    () -> builder.buildPrefetched(deferredQuery(), new DatabaseRecord(), "pk", held));
            assertGiveUp(owner, held, failure);
            assertEquals(1, owner.outer.getDepth());
        }
    }

    @Test
    public void returnsWhileHoldingOneAcquireWhenTheObjectIsAlreadyPresent() {
        CacheKey outer = new CacheKey("outer");
        CacheKey key = new CacheKey("present");
        try {
            outer.acquireDeferredLock();
            int before = currentManager().getThreadDepth();
            key.setObject(new Object());
            key.acquireLock(deferredQuery());
            assertEquals(before + 1, currentManager().getThreadDepth());
            assertSame(Thread.currentThread(), key.getActiveThread());
            assertEquals(1, key.getDepth());
            key.releaseDeferredLock();
            outer.releaseDeferredLock();
            assertNull(ConcurrencyManager.getDeferredLockManager(Thread.currentThread()));
            assertNull(key.getActiveThread());
            assertNull(outer.getActiveThread());
        } finally {
            releaseIfOwned(key);
            releaseIfOwned(outer);
            releaseOwnedActiveLocksAndRemoveManager();
        }
    }

    @Test
    public void breakWhenAlreadyOwnerDoesNotRelease() {
        CacheKey outer = new CacheKey("outer");
        CacheKey key = new CacheKey("owned");
        try {
            key.acquire();
            outer.acquireDeferredLock();
            int before = currentManager().getThreadDepth();
            key.acquireLock(deferredQuery());
            assertEquals(before + 1, currentManager().getThreadDepth());
            assertEquals(2, key.getDepth());
            key.releaseDeferredLock();
            outer.releaseDeferredLock();
            key.release();
            assertNull(ConcurrencyManager.getDeferredLockManager(Thread.currentThread()));
            assertNull(key.getActiveThread());
            assertNull(outer.getActiveThread());
        } finally {
            releaseIfOwned(key);
            releaseIfOwned(outer);
            releaseOwnedActiveLocksAndRemoveManager();
        }
    }

    @Test
    public void isolatedAcquireReturnsWithoutTouchingThreadDepth() {
        CacheKey outer = new CacheKey("outer");
        CacheKey held = new CacheKey("held");
        try {
            outer.acquireDeferredLock();
            held.setIsolated(true);
            int before = currentManager().getThreadDepth();
            held.acquireLock(deferredQuery());
            assertEquals(1, held.getDepth());
            assertSame(Thread.currentThread(), held.getActiveThread());
            assertEquals(before, currentManager().getThreadDepth());
            assertSame(Thread.currentThread(), outer.getActiveThread());
        } finally {
            releaseIfOwned(held);
            releaseIfOwned(outer);
            releaseOwnedActiveLocksAndRemoveManager();
        }
    }

    @Test
    public void restoreRemovesOnlyExtraIdentities() {
        CacheKey outer = new CacheKey("outer");
        try {
            outer.acquireDeferredLock();
            CacheKey baseline = new CacheKey("same");
            CacheKey victim = new CacheKey("same");
            assertEquals(baseline, victim);
            assertNotSame(baseline, victim);
            DeferredLockManager manager = currentManager();
            manager.getDeferredLocks().add(baseline);
            manager.getActiveLocks().add(baseline);
            DeferredBuildRetry.Snapshot snapshot = DeferredBuildRetry.capture();
            int depthAtCapture = manager.getThreadDepth();
            // Captured baseline count is 1. Trimming that instance to zero would drop it.
            manager.getDeferredLocks().add(baseline);
            manager.getDeferredLocks().add(baseline);
            manager.getDeferredLocks().add(victim);
            manager.getDeferredLocks().add(victim);
            manager.getActiveLocks().add(victim);
            assertTrue(manager.isActiveLock(victim));
            manager.incrementDepth();
            snapshot.restore();
            manager = currentManager();
            assertEquals(0, identityCount(manager.getDeferredLocks(), victim));
            assertEquals(1, identityCount(manager.getDeferredLocks(), baseline));
            assertFalse(manager.isActiveLock(victim));
            assertTrue(manager.isActiveLock(baseline));
            assertEquals(depthAtCapture, manager.getThreadDepth());
            assertSame(Thread.currentThread(), outer.getActiveThread());
        } finally {
            releaseIfOwned(outer);
            releaseOwnedActiveLocksAndRemoveManager();
        }
    }

    @Test
    public void releaseOuterLockAfterLogFailure() throws Exception {
        CacheKey held = new CacheKey(1);
        CountDownLatch release = new CountDownLatch(1);
        Thread owner = startOwner(held, release);
        CacheKey outer = new CacheKey("outer");
        SessionLog previous = AbstractSessionLog.getLog();
        try {
            outer.acquireDeferredLock();
            AbstractSessionLog.setLog(closedFinerLog());
            CallingBuilder builder = new CallingBuilder(newDescriptor());
            DatabaseRecord row = itemRow();
            RuntimeException failure = assertThrows(RuntimeException.class,
                    () -> builder.buildPrefetched(deferredQuery(), row, 1, held));
            assertTrue(failure.getCause() instanceof IOException, String.valueOf(failure));
            AbstractSessionLog.setLog(previous);
            previous = null;
            release.countDown();
            join(owner);
            DeferredLockManager manager = currentManager();
            assertEquals(1, manager.getThreadDepth());
            assertSame(Thread.currentThread(), outer.getActiveThread());
            assertEquals(1, outer.getDepth());
            outer.releaseDeferredLock();
            assertNull(ConcurrencyManager.getDeferredLockManager(Thread.currentThread()));
            assertNull(outer.getActiveThread());
            assertNull(held.getActiveThread());
        } finally {
            if (previous != null) {
                AbstractSessionLog.setLog(previous);
            }
            release.countDown();
            join(owner);
            releaseIfOwned(outer);
            releaseIfOwned(held);
            releaseOwnedActiveLocksAndRemoveManager();
        }
    }

    @Test
    public void protectedPrefetchLogFailureMatchesOuterRelease() throws Exception {
        SignalingKey held = new SignalingKey(1);
        Thread owner = new Thread(() -> {
            try {
                held.acquire();
                assertTrue(held.enteredDepthOne.await(30, TimeUnit.SECONDS), "protected release did not reach depth 1");
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            } finally {
                releaseIfOwned(held);
            }
        }, "deferred-lock-protected-log-owner");
        owner.setDaemon(true);
        owner.start();
        SessionLog previous = AbstractSessionLog.getLog();
        try {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (held.getActiveThread() != owner && System.nanoTime() < deadline) {
                Thread.onSpinWait();
            }
            assertSame(owner, held.getActiveThread());
            CacheKey outer = new CacheKey("outer");
            outer.acquireDeferredLock();
            ClassDescriptor descriptor = protectedDescriptor();
            ServerSession server = serverWith(descriptor);
            IsolatedClientSession client = new IsolatedClientSession(server, new ConnectionPolicy("default"));
            CallingBuilder builder = new CallingBuilder(descriptor);
            AbstractSessionLog.setLog(closedFinerLog());
            RuntimeException failure = assertThrows(RuntimeException.class,
                    () -> builder.buildProtected(client, deferredQuery(), itemRow(), 1, held, descriptor));
            assertTrue(failure.getCause() instanceof IOException, String.valueOf(failure));
            join(owner);
            assertNull(outer.getActiveThread());
            assertNull(ConcurrencyManager.getDeferredLockManager(Thread.currentThread()));
            assertNull(held.getActiveThread());
        } finally {
            AbstractSessionLog.setLog(previous);
            releaseIfOwned(held);
            join(owner);
            releaseOwnedActiveLocksAndRemoveManager();
        }
    }

    @Test
    public void protectedPrefetchGiveUpDoesNotReleaseTheOuterKey() throws Exception {
        CacheKey held = new CacheKey(1);
        CountDownLatch release = new CountDownLatch(1);
        Thread owner = startOwner(held, release);
        try {
            CacheKey outer = new CacheKey("outer");
            outer.acquireDeferredLock();
            int depthBefore = currentManager().getThreadDepth();
            ClassDescriptor descriptor = protectedDescriptor();
            ServerSession server = serverWith(descriptor);
            IsolatedClientSession client = new IsolatedClientSession(server, new ConnectionPolicy("default"));
            CallingBuilder builder = new CallingBuilder(descriptor);
            ConcurrencyException failure = assertThrows(ConcurrencyException.class,
                    () -> builder.buildProtected(client, deferredQuery(), itemRow(), 1, held, descriptor));
            assertEquals(ConcurrencyException.MAX_TRIES_EXCEDED_FOR_LOCK_ON_BUILD_OBJECT, failure.getErrorCode());
            assertEquals(depthBefore, currentManager().getThreadDepth());
            assertSame(Thread.currentThread(), outer.getActiveThread());
            assertEquals(1, outer.getDepth());
            assertSame(owner, held.getActiveThread());
            assertEquals(1, held.getDepth());
        } finally {
            release.countDown();
            join(owner);
            releaseOwnedActiveLocksAndRemoveManager();
        }
    }

    @Test
    public void unitOfWorkIsolatedGiveUpDoesNotRestoreTheManager() throws Exception {
        ClassDescriptor descriptor = newDescriptor();
        DatabaseSessionImpl session = new DatabaseSessionImpl(new DatabaseLogin());
        session.addDescriptor(descriptor);
        session.initializeDescriptors(Collections.singletonList(descriptor), false);
        UnitOfWorkImpl unit = session.acquireUnitOfWork();
        CacheKey outer = new CacheKey("outer");
        try {
            outer.acquireDeferredLock();
            int depthBefore = currentManager().getThreadDepth();
            ConcurrencyException failure = assertThrows(ConcurrencyException.class,
                    () -> unit.retrieveCacheKey(HELD_ID, descriptor, null, deferredQuery()));
            assertEquals(ConcurrencyException.MAX_TRIES_EXCEDED_FOR_LOCK_ON_BUILD_OBJECT, failure.getErrorCode());
            assertEquals(depthBefore, currentManager().getThreadDepth());
            assertSame(Thread.currentThread(), outer.getActiveThread());
        } finally {
            releaseIfOwned(outer);
            releaseOwnedActiveLocksAndRemoveManager();
        }
    }

    private static void assertGiveUp(ForeignOwner owner, CacheKey held, ConcurrencyException failure) {
        assertEquals(ConcurrencyException.MAX_TRIES_EXCEDED_FOR_LOCK_ON_BUILD_OBJECT, failure.getErrorCode());
        DeferredLockManager manager = currentManager();
        assertEquals(owner.depthBefore, manager.getThreadDepth());
        assertAbsent(held);
        assertSame(Thread.currentThread(), owner.outer.getActiveThread());
        assertTrue(containsIdentity(manager.getActiveLocks(), owner.outer));
        assertSame(owner.owner, held.getActiveThread());
        assertEquals(1, held.getDepth());
    }

    private static void assertAbsent(CacheKey held) {
        DeferredLockManager manager = currentManager();
        assertFalse(containsIdentity(manager.getDeferredLocks(), held));
        assertFalse(containsIdentity(manager.getActiveLocks(), held));
    }

    private static boolean containsIdentity(Vector<ConcurrencyManager> locks, CacheKey key) {
        return identityCount(locks, key) > 0;
    }

    private static int identityCount(Vector<ConcurrencyManager> locks, CacheKey key) {
        int count = 0;
        for (int index = 0; index < locks.size(); index++) {
            if (locks.get(index) == key) {
                count++;
            }
        }
        return count;
    }

    private static DeferredLockManager currentManager() {
        DeferredLockManager manager = ConcurrencyManager.getDeferredLockManager(Thread.currentThread());
        assertNotNull(manager);
        return manager;
    }

    private static ReadObjectQuery deferredQuery() {
        ReadObjectQuery query = new ReadObjectQuery();
        query.setRequiresDeferredLocks(true);
        return query;
    }

    private static void releaseIfOwned(CacheKey key) {
        if (key == null) {
            return;
        }
        while (key.getActiveThread() == Thread.currentThread() && key.getDepth() > 0) {
            key.release();
        }
    }

    private static void releaseOwnedActiveLocksAndRemoveManager() {
        DeferredLockManager manager = ConcurrencyManager.getDeferredLockManager(Thread.currentThread());
        if (manager == null) {
            return;
        }
        for (ConcurrencyManager key : new ArrayList<>(manager.getActiveLocks())) {
            while (key.getActiveThread() == Thread.currentThread() && key.getDepth() > 0) {
                key.release();
            }
        }
        ConcurrencyManager.removeDeferredLockManager(Thread.currentThread());
    }

    private static void join(Thread thread) throws InterruptedException {
        thread.join(10_000);
        if (thread.isAlive()) {
            thread.interrupt();
            thread.join(5_000);
        }
        assertFalse(thread.isAlive(), thread.getName());
    }

    private static Thread startOwner(CacheKey held, CountDownLatch release) throws InterruptedException {
        CountDownLatch acquired = new CountDownLatch(1);
        Thread owner = new Thread(() -> {
            try {
                held.acquire();
                acquired.countDown();
                release.await();
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            } finally {
                releaseIfOwned(held);
            }
        }, "deferred-lock-held-owner");
        owner.setDaemon(true);
        owner.start();
        assertTrue(acquired.await(10, TimeUnit.SECONDS), "owner did not acquire");
        assertSame(owner, held.getActiveThread());
        return owner;
    }

    private static SessionLog closedFinerLog() {
        DefaultSessionLog log = new DefaultSessionLog();
        log.setLevel(SessionLog.FINER);
        log.setWriter(new Writer() {
            @Override
            public void write(char[] cbuf, int off, int len) throws IOException {
                throw new IOException("closed");
            }

            @Override
            public void flush() throws IOException {
                throw new IOException("closed");
            }

            @Override
            public void close() {
            }
        });
        return log;
    }

    private static DatabaseRecord itemRow() {
        DatabaseRecord row = new DatabaseRecord();
        row.put(new DatabaseField("ITEM.ID"), 1);
        return row;
    }

    private static ClassDescriptor protectedDescriptor() {
        ClassDescriptor descriptor = newDescriptor();
        descriptor.setTableName("ITEM");
        descriptor.getPrimaryKeyFields().clear();
        descriptor.addPrimaryKeyFieldName("ITEM.ID");
        descriptor.getMappings().clear();
        descriptor.addDirectMapping("id", "ITEM.ID");
        descriptor.setCacheIsolation(CacheIsolationType.PROTECTED);
        return descriptor;
    }

    private static ServerSession serverWith(ClassDescriptor descriptor) {
        ServerSession server = new ServerSession(new DatabaseLogin());
        server.addDescriptor(descriptor);
        server.initializeDescriptors(Collections.singletonList(descriptor), false);
        return server;
    }

    private static ClassDescriptor newDescriptor() {
        ClassDescriptor descriptor = new ClassDescriptor();
        descriptor.setJavaClass(HeldEntity.class);
        descriptor.setTableName("DEFERRED_LOCK_MAX_TRIES");
        descriptor.addPrimaryKeyFieldName("ID");
        descriptor.addDirectMapping("id", "ID");
        return descriptor;
    }

    /**
     * The acquire that sets the give-up counter to 1000 is call 1001.
     * The ownership check already ran, so that acquire can take the write lock and still throw.
     */
    static final class LastAcquireCacheKey extends CacheKey {
        private final AtomicInteger acquires = new AtomicInteger();
        private final CountDownLatch releaseOwner;
        private final CountDownLatch ownerReleased;

        LastAcquireCacheKey(CountDownLatch releaseOwner, CountDownLatch ownerReleased) {
            super("held");
            this.releaseOwner = releaseOwner;
            this.ownerReleased = ownerReleased;
        }

        int acquires() {
            return this.acquires.get();
        }

        @Override
        public void acquireDeferredLock() {
            if (this.acquires.incrementAndGet() == 1001) {
                this.releaseOwner.countDown();
                try {
                    assertTrue(this.ownerReleased.await(60, TimeUnit.SECONDS), "owner did not release");
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new AssertionError("interrupted while the owner released the write lock", interrupted);
                }
            }
            super.acquireDeferredLock();
        }
    }

    static final class CallingBuilder extends ObjectBuilder {
        CallingBuilder(ClassDescriptor descriptor) {
            super(descriptor);
        }

        void buildPrefetched(ObjectBuildingQuery query, AbstractRecord row, Object primaryKey, CacheKey preFetched) {
            // The session stays null. A deferred prefetch must not use it before acquireLock returns.
            buildObject(false, query, row, null, primaryKey, preFetched, getDescriptor(), null);
        }

        void buildProtected(org.eclipse.persistence.internal.sessions.AbstractSession session, ObjectBuildingQuery query,
                AbstractRecord row, Object primaryKey, CacheKey preFetched, ClassDescriptor descriptor) {
            buildObject(false, query, row, session, primaryKey, preFetched, descriptor, null);
        }
    }

    static final class SignalingKey extends CacheKey {
        final CountDownLatch enteredDepthOne = new CountDownLatch(1);

        SignalingKey(Object primaryKey) {
            super(primaryKey);
        }

        @Override
        public void releaseDeferredLock() {
            DeferredLockManager manager = ConcurrencyManager.getDeferredLockManager(Thread.currentThread());
            if (manager != null && manager.getThreadDepth() == 1) {
                this.enteredDepthOne.countDown();
            }
            super.releaseDeferredLock();
        }
    }

    /**
     * Plain write lock on the held key, plus one deferred lock on a different key.
     */
    static final class ForeignOwner implements AutoCloseable {
        final CacheKey held;
        final CacheKey outer = new CacheKey("outer");
        final Thread owner;
        final CountDownLatch release = new CountDownLatch(1);
        final int depthBefore;

        ForeignOwner(CacheKey held) throws InterruptedException {
            this.held = held;
            CountDownLatch acquired = new CountDownLatch(1);
            CountDownLatch releaseOwner = this.release;
            this.owner = new Thread(() -> {
                try {
                    held.acquire();
                    acquired.countDown();
                    releaseOwner.await();
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                } finally {
                    releaseIfOwned(held);
                }
            }, "deferred-lock-owner");
            this.owner.setDaemon(true);
            this.owner.start();
            boolean ready = false;
            int depth = 0;
            try {
                assertTrue(acquired.await(10, TimeUnit.SECONDS), "owner did not acquire");
                assertSame(this.owner, held.getActiveThread());
                assertEquals(1, held.getDepth());
                this.outer.acquireDeferredLock();
                depth = currentManager().getThreadDepth();
                assertEquals(1, depth);
                ready = true;
            } finally {
                if (!ready) {
                    this.release.countDown();
                    this.owner.interrupt();
                    this.owner.join(5_000);
                    releaseOwnedActiveLocksAndRemoveManager();
                }
            }
            this.depthBefore = depth;
        }

        @Override
        public void close() throws InterruptedException {
            this.release.countDown();
            join(this.owner);
            releaseOwnedActiveLocksAndRemoveManager();
            assertNull(ConcurrencyManager.getDeferredLockManager(Thread.currentThread()));
            assertNull(this.held.getActiveThread());
        }
    }

    public static class HeldEntity {
        public int id;

        public HeldEntity() {
        }
    }
}
