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

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.internal.helper.ConcurrencyManager;
import org.eclipse.persistence.internal.helper.WriteLockManager;
import org.eclipse.persistence.internal.identitymaps.CacheIdentityMap;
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
import org.junit.Test;

/**
 * Two keys held before contention on a third forces deferred locking.
 * Both release hooks run, an empty map entry is removed, and the finished merge is cleared.
 */
public class CacheCleanupMultiKeyTest {
    public static class Item {
        public long id;

        public Item() {
        }

        Item(long id) {
            this.id = id;
        }
    }

    /**
     * A descriptor-configured interceptor, as used by the XML advanced test's CacheAuditor.
     */
    public static class Audit extends CacheInterceptor {
        final Map<Object, Integer> releases = new HashMap<>();
        boolean throwOnSecond;

        public Audit(IdentityMap delegate, AbstractSession session) {
            super(delegate, session);
        }

        @Override
        public Object clone() {
            return new Audit(targetIdentityMap, interceptedSession);
        }

        @Override
        public void release() {
            targetIdentityMap.release();
        }

        @Override
        public Map<Object, Object> getAllFromIdentityMapWithEntityPK(Object[] ids, ClassDescriptor descriptor, AbstractSession session) {
            return targetIdentityMap.getAllFromIdentityMapWithEntityPK(ids, descriptor, session);
        }

        @Override
        public Map<Object, CacheKey> getAllCacheKeysFromIdentityMapWithEntityPK(Object[] ids, ClassDescriptor descriptor, AbstractSession session) {
            return targetIdentityMap.getAllCacheKeysFromIdentityMapWithEntityPK(ids, descriptor, session);
        }

        @Override
        protected CacheKeyInterceptor createCacheKeyInterceptor(CacheKey key) {
            return new CacheKeyInterceptor(key) {
                @Override
                public void release() {
                    Object id = wrappedKey.getKey();
                    super.release();
                    releases.merge(id, 1, Integer::sum);
                    if (throwOnSecond && Long.valueOf(2L).equals(id)) {
                        throw new IllegalStateException("second key released");
                    }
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
        if (audit) {
            descriptor.setCacheInterceptorClass(Audit.class);
        }
        project.addDescriptor(descriptor);
        parent = new DatabaseSessionImpl(project);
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

    private Audit auditor() {
        return (Audit) parent.getIdentityMapAccessorInstance().getIdentityMapManager().getIdentityMap(descriptor);
    }

    /** A third key held by a competing writer forces appendLock down the real transition path. */
    private void contendOnThirdKey() throws Exception {
        CountDownLatch held = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(1);
        FutureTask<Void> holder = new FutureTask<>(() -> {
            CacheKey third = parent.getIdentityMapAccessorInstance().acquireLockNoWait(3L, Item.class, true, descriptor);
            try {
                third.setObject(new Item(3L));
                held.countDown();
                done.await();
            } finally {
                third.release();
            }
            return null;
        });
        Thread owner = new Thread(holder, "third-key-owner");
        owner.setDaemon(true);
        owner.start();
        try {
            assertTrue("Missing competing writer", held.await(5, TimeUnit.SECONDS));
            append(3L);
            assertTrue(merge.isTransitionedToDeferredLocks());
        } finally {
            done.countDown();
            holder.get(5, TimeUnit.SECONDS);
        }
        // Count only callbacks from completion of the merge.
        auditor().releases.clear();
    }

    @Test
    public void successfulTransitionClearsMergeReference() {
        begin(FullIdentityMap.class, false);
        CacheKey first = append(1L);
        CacheKey second = append(2L);
        locks.transitionToDeferredLocks(merge);
        uow.releaseWriteLocks();
        assertEquals(0, first.getWrappedCacheKey().getDepth());
        assertEquals(0, second.getWrappedCacheKey().getDepth());
        assertNull(ConcurrencyManager.getDeferredLockManager(Thread.currentThread()));
        assertNull("Completed merge retained", uow.getMergeManager());
    }

    @Test
    public void releaseHookForBothKeys() throws Exception {
        begin(FullIdentityMap.class, true);
        CacheKey first = append(1L);
        CacheKey second = append(2L);
        Audit audit = auditor();
        contendOnThirdKey();
        uow.releaseWriteLocks();
        assertEquals(0, first.getWrappedCacheKey().getDepth());
        assertEquals(0, second.getWrappedCacheKey().getDepth());
        assertEquals("Callbacks by key", Map.of(1L, 1, 2L, 1), audit.releases);
    }

    @Test
    public void emptyFirstKeyIsUnlinked() {
        begin(CacheIdentityMap.class, false);
        CacheKey empty = parent.getIdentityMapAccessorInstance().acquireLockNoWait(1L, Item.class, true, descriptor);
        assertNull(empty.getObject());
        merge.getAcquiredLocks().add(empty);
        append(2L);
        locks.transitionToDeferredLocks(merge);
        uow.releaseWriteLocks();
        assertEquals(0, empty.getDepth());
        assertNull("Empty cache entry", parent.getIdentityMapAccessorInstance()
                .getCacheKeyForObject(1L, Item.class, descriptor, false));
    }

    @Test
    public void finalInterceptorThrowsAfterRelease() throws Exception {
        begin(FullIdentityMap.class, true);
        CacheKey first = append(1L);
        CacheKey second = append(2L);
        Audit audit = auditor();
        audit.throwOnSecond = true;
        contendOnThirdKey();
        try {
            IllegalStateException ex = assertThrows(IllegalStateException.class, uow::releaseWriteLocks);
            assertEquals("second key released", ex.getMessage());
            audit.throwOnSecond = false;
            assertEquals(0, second.getWrappedCacheKey().getDepth());
            FutureTask<Boolean> writer = new FutureTask<>(() -> {
                CacheKey next = parent.getIdentityMapAccessorInstance().acquireLockNoWait(1L, Item.class, true, descriptor);
                if (next == null) {
                    return false;
                }
                next.release();
                return true;
            });
            Thread competitor = new Thread(writer, "second-writer");
            competitor.setDaemon(true);
            competitor.start();
            assertTrue("Second writer refused, first key depth " + first.getWrappedCacheKey().getDepth(),
                    writer.get(5, TimeUnit.SECONDS));
        } finally {
            audit.throwOnSecond = false;
            if (first.getWrappedCacheKey().getDepth() > 0) {
                first.release();
            }
            // A throwing interceptor may leave the thread's manager behind even on 4.0.
            ConcurrencyManager.removeDeferredLockManager(Thread.currentThread());
        }
    }

    @Test
    public void controlWithoutTransition() {
        begin(FullIdentityMap.class, true);
        append(1L);
        append(2L);
        Audit audit = auditor();
        uow.releaseWriteLocks();
        assertEquals(Map.of(1L, 1, 2L, 1), audit.releases);
        assertNull(uow.getMergeManager());
    }

    @Test
    public void mergeDuringOuterReadWithoutTransition() {
        CacheKey outer = new CacheKey(5L);
        outer.acquireDeferredLock();
        try {
            begin(FullIdentityMap.class, false);
            CacheKey first = append(1L);
            uow.releaseWriteLocks();
            assertEquals(0, first.getDepth());
            assertTrue(outer.isAcquired());
            assertNull("Finished merge inside enclosing read", uow.getMergeManager());
        } finally {
            outer.releaseDeferredLock();
        }
    }
}
