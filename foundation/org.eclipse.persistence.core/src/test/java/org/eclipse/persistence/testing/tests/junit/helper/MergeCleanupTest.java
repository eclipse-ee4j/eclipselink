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

package org.eclipse.persistence.testing.tests.junit.helper;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.atomic.AtomicReference;

import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.internal.helper.ConcurrencyManager;
import org.eclipse.persistence.internal.helper.WriteLockManager;
import org.eclipse.persistence.internal.identitymaps.CacheKey;
import org.eclipse.persistence.internal.identitymaps.FullIdentityMap;
import org.eclipse.persistence.internal.identitymaps.IdentityMap;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.internal.sessions.DatabaseSessionImpl;
import org.eclipse.persistence.internal.sessions.MergeManager;
import org.eclipse.persistence.internal.sessions.UnitOfWorkImpl;
import org.eclipse.persistence.sessions.DatabaseLogin;
import org.eclipse.persistence.sessions.Project;
import org.eclipse.persistence.sessions.interceptors.CacheInterceptor;
import org.eclipse.persistence.sessions.interceptors.CacheKeyInterceptor;

import org.eclipse.persistence.exceptions.ConcurrencyException;
import org.eclipse.persistence.internal.helper.ConcurrencyUtil;
import org.eclipse.persistence.config.MergeManagerOperationMode;
import org.junit.Test;
import static org.junit.Assert.*;

public class MergeCleanupTest {
    public static class Item {
        public long id;
        public Item() {}
        Item(long id) { this.id = id; }
    }

    // A descriptor-configured interceptor, as used by the XML advanced test's CacheAuditor.
    public static class Audit extends CacheInterceptor {
        final Map<Object, Integer> releases = new HashMap<>();

        public Audit(IdentityMap delegate, AbstractSession session) { super(delegate, session); }
        @Override public Object clone() { return new Audit(targetIdentityMap, interceptedSession); }
        @Override public void release() { targetIdentityMap.release(); }
        @Override public Map<Object, Object> getAllFromIdentityMapWithEntityPK(Object[] ids, ClassDescriptor d, AbstractSession s) {
            return targetIdentityMap.getAllFromIdentityMapWithEntityPK(ids, d, s);
        }
        @Override public Map<Object, CacheKey> getAllCacheKeysFromIdentityMapWithEntityPK(Object[] ids, ClassDescriptor d, AbstractSession s) {
            return targetIdentityMap.getAllCacheKeysFromIdentityMapWithEntityPK(ids, d, s);
        }
        @Override protected CacheKeyInterceptor createCacheKeyInterceptor(CacheKey key) {
            return new CacheKeyInterceptor(key) {
                @Override public void release() {
                    Object id = wrappedKey.getKey();
                    super.release();
                    releases.merge(id, 1, Integer::sum);
                }
            };
        }
    }

    private final UnitOfWorkImpl uow = new UnitOfWorkImpl();
    private final ClassDescriptor descriptor = new ClassDescriptor();
    private DatabaseSessionImpl parent;
    private MergeManager merge;
    private WriteLockManager locks;

    private void begin(Class<? extends IdentityMap> map, boolean audit) {
        Project project = new Project(new DatabaseLogin());
        descriptor.setJavaClass(Item.class);
        descriptor.setTableName("ITEMS");
        descriptor.addDirectMapping("id", "ID");
        descriptor.addPrimaryKeyFieldName("ID");
        descriptor.setIdentityMapClass(map);
        descriptor.setIdentityMapSize(32);
        if (audit) descriptor.setCacheInterceptorClass(Audit.class);
        project.addDescriptor(descriptor);
        parent = new Session(project);
        parent.initializeDescriptors();
        uow.setParent(parent);
        merge = new MergeManager(uow);
        merge.setLockThread(Thread.currentThread());
        uow.setMergeManager(merge);
        locks = parent.getIdentityMapAccessorInstance().getWriteLockManager();
    }

    private CacheKey append(long id) {
        return locks.appendLock(id, new Item(id), descriptor, merge, parent);
    }

    private static class Session extends DatabaseSessionImpl {
        Session(Project project) { super(project); }
        CacheKey lookup(ClassDescriptor d, MergeManager m, long id) {
            return getCacheKeyFromTargetSessionForMerge(new Item(id), d.getObjectBuilder(), d, m);
        }
    }

    private static Thread start(Runnable task) {
        Thread worker = new Thread(task, "merge-cleanup");
        worker.setDaemon(true);
        worker.start();
        return worker;
    }

    @Test public void plainRollbackOnDifferentThread() throws Exception { rollback(false); }
    @Test public void interceptedRollbackOnDifferentThread() throws Exception { rollback(true); }

    private void rollback(boolean intercept) throws Exception {
        begin(FullIdentityMap.class, intercept);
        CacheKey key = append(1);
        assertFalse(merge.isTransitionedToDeferredLocks());
        FutureTask<Boolean> task = new FutureTask<>(() -> {
            uow.afterExternalTransactionRollback();
            boolean acquired = key.getWrappedCacheKey().acquireNoWait();
            if (acquired) key.getWrappedCacheKey().release();
            return acquired;
        });
        start(task);
        boolean acquired = task.get(10, TimeUnit.SECONDS);
        assertNull(uow.getMergeManager());
        assertTrue("Rollback must allow a different writer to acquire the original key", acquired);
        if (intercept) {
            Audit audit = (Audit) parent.getIdentityMapAccessorInstance().getIdentityMapManager().getIdentityMap(descriptor);
            assertEquals(Integer.valueOf(1), audit.releases.get(1L));
        }
    }

    @Test public void interruptionLeavesOuterHold() throws Exception { interrupt(true); }
    @Test public void interruptionWithoutOuterHold() throws Exception { interrupt(false); }

    private void interrupt(boolean outer) throws Exception {
        begin(FullIdentityMap.class, false);
        CacheKey b = parent.getIdentityMapAccessorInstance().acquireLockNoWait(2L, Item.class, false, descriptor);
        b.setObject(new Item(2));
        b.release();
        b.acquireReadLock();
        try {
            FutureTask<Void> task = new FutureTask<>(() -> {
                merge.setLockThread(Thread.currentThread());
                CacheKey a = parent.getIdentityMapAccessorInstance().acquireLockNoWait(1L, Item.class, false, descriptor);
                a.setObject(new Item(1));
                if (!outer) a.release();
                assertSame(a, append(1));
                assertEquals(outer ? 2 : 1, a.getDepth());
                try {
                    append(2);
                    fail("Expected interrupt while waiting for B");
                } catch (ConcurrencyException ex) {
                    assertEquals(ConcurrencyException.WAIT_WAS_INTERRUPTED, ex.getErrorCode());
                    assertTrue(merge.isTransitionedToDeferredLocks());
                    assertNull(ConcurrencyManager.getDeferredLockManager(Thread.currentThread()));
                    int before = a.getDepth();
                    assertEquals(outer ? 1 : 0, before);
                    uow.releaseWriteLocks();
                    assertEquals("Cleanup must preserve the caller's hold", before, a.getDepth());
                } finally {
                    if (a.getActiveThread() == Thread.currentThread()) a.release();
                }
                return null;
            });
            Thread worker = start(task);
            long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (b.getNumberOfWritersWaiting() == 0) {
                if (task.isDone()) task.get();
                assertTrue("Worker did not wait for the reader", System.nanoTime() < end);
                Thread.yield();
            }
            worker.interrupt();
            await(task);
        } finally {
            b.releaseReadLock();
        }
    }

    private static void await(FutureTask<Void> task) throws Exception {
        try {
            task.get(10, TimeUnit.SECONDS);
        } catch (ExecutionException e) {
            if (e.getCause() instanceof AssertionError) throw (AssertionError) e.getCause();
            if (e.getCause() instanceof Exception) throw (Exception) e.getCause();
            throw e;
        }
    }

    @Test public void appendFollowingContendedFirstKey() throws Exception { fallback(false); }
    @Test public void appendThenContendedWaitLoopLookup() throws Exception { fallback(true); }

    private void fallback(boolean lookup) throws Exception {
        begin(FullIdentityMap.class, false);
        String saved = ConcurrencyUtil.SINGLETON.getConcurrencyManagerAllowGetCacheKeyForMergeMode();
        ConcurrencyUtil.SINGLETON.setConcurrencyManagerAllowGetCacheKeyForMergeMode(MergeManagerOperationMode.WAITLOOP);
        CacheKey b = parent.getIdentityMapAccessorInstance().acquireLockNoWait(2L, Item.class, false, descriptor);
        b.setObject(new Item(2));
        CacheKey c = parent.getIdentityMapAccessorInstance().acquireLockNoWait(3L, Item.class, false, descriptor);
        c.setObject(new Item(3));
        CountDownLatch firstReleased = new CountDownLatch(1);
        CountDownLatch lookedUp = new CountDownLatch(1);
        AtomicReference<CacheKey> a = new AtomicReference<>();
        FutureTask<Void> task = new FutureTask<>(() -> {
            merge.setLockThread(Thread.currentThread());
            try {
                assertSame(b, append(2));
                firstReleased.countDown();
                assertTrue(merge.isTransitionedToDeferredLocks());
                assertNull(ConcurrencyManager.getDeferredLockManager(Thread.currentThread()));
                a.set(append(1));
                if (lookup) {
                    assertSame(c, ((Session) parent).lookup(descriptor, merge, 3));
                }
            } finally {
                lookedUp.countDown();
                uow.releaseWriteLocks();
            }
            return null;
        });
        Thread worker = start(task);
        try {
            long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (!ConcurrencyManager.getThreadsWaitingToReleaseDeferredLocksSnapshot().contains(worker)) {
                if (task.isDone()) await(task);
                assertTrue("Worker did not wait for B", System.nanoTime() < end);
                Thread.yield();
            }
            b.release();
            assertTrue("First contention did not finish", firstReleased.await(10, TimeUnit.SECONDS));
            // A balanced lookup may itself wait for the writer on C. Allow both orders.
            end = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (lookedUp.getCount() != 0 && !ConcurrencyManager.getThreadsWaitingToReleaseDeferredLocksSnapshot().contains(worker)) {
                if (task.isDone()) await(task);
                assertTrue("Lookup did not run", System.nanoTime() < end);
                Thread.yield();
            }
            c.release();
            await(task);
            assertTrue("Next writer cannot acquire A", a.get().acquireNoWait());
            a.get().release();
            assertNull("The worker started without an enclosing deferred scope", ConcurrencyManager.getDeferredLockManager(worker));
        } finally {
            if (b.getActiveThread() == Thread.currentThread()) b.release();
            if (c.getActiveThread() == Thread.currentThread()) c.release();
            ConcurrencyUtil.SINGLETON.setConcurrencyManagerAllowGetCacheKeyForMergeMode(saved);
            worker.interrupt();
        }
    }
}
