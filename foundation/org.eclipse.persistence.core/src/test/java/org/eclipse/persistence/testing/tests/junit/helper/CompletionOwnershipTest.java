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

import java.util.concurrent.atomic.AtomicInteger;
import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.internal.helper.ConcurrencyManager;
import org.eclipse.persistence.internal.helper.WriteLockManager;
import org.eclipse.persistence.internal.identitymaps.CacheKey;
import org.eclipse.persistence.internal.identitymaps.FullIdentityMap;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.internal.sessions.MergeManager;
import org.eclipse.persistence.internal.sessions.UnitOfWorkImpl;
import org.eclipse.persistence.sessions.interceptors.CacheKeyInterceptor;
import org.junit.Test;
import static org.junit.Assert.*;

public class CompletionOwnershipTest {
    private static final class Parent extends AbstractSession {}
    public static final class Value {}
    private final Parent parent = new Parent();
    private final UnitOfWorkImpl uow = new UnitOfWorkImpl();
    private final WriteLockManager locks = parent.getIdentityMapAccessorInstance().getWriteLockManager();
    private final ClassDescriptor descriptor = new ClassDescriptor();

    private MergeManager begin() {
        uow.setParent(parent);
        descriptor.setJavaClass(Value.class);
        descriptor.setIdentityMapClass(FullIdentityMap.class);
        descriptor.setIdentityMapSize(32);
        MergeManager merge = new MergeManager(uow);
        merge.setLockThread(Thread.currentThread());
        uow.setMergeManager(merge);
        return merge;
    }

    @Test public void successfulTransitionClearsMergeReference() {
        MergeManager merge = begin();
        CacheKey key = locks.appendLock(1L, new Value(), descriptor, merge, parent);
        locks.transitionToDeferredLocks(merge);
        uow.releaseWriteLocks();
        assertEquals(0, key.getDepth());
        assertNull(ConcurrencyManager.getDeferredLockManager(Thread.currentThread()));
        assertNull("Completed merge retained", uow.getMergeManager());
    }

    @Test public void releaseHookAfterTransition() {
        MergeManager merge = begin();
        AtomicInteger releases = new AtomicInteger();
        CacheKey key = intercepted(merge, releases);
        locks.transitionToDeferredLocks(merge);
        uow.releaseWriteLocks();
        assertEquals(0, key.getDepth());
        assertEquals("Interceptor calls", 1, releases.get());
    }

    private CacheKey intercepted(MergeManager merge, AtomicInteger releases) {
        CacheKey real = new CacheKey(1L);
        real.setObject(new Value());
        CacheKeyInterceptor proxy = new CacheKeyInterceptor(real) {
            @Override public void release() {
                releases.incrementAndGet();
                super.release();
            }
        };
        proxy.acquire(true);
        merge.getAcquiredLocks().add(proxy);
        return real;
    }

    @Test public void cleanupAfterAnOuterReadDoesNotRepeatTheCallback() {
        CacheKey outer = new CacheKey(7L);
        outer.acquireDeferredLock();
        AtomicInteger releases = new AtomicInteger();
        try {
            CacheKey key = intercepted(begin(), releases);
            uow.releaseWriteLocks();
            assertEquals(0, key.getDepth());
            assertEquals(1, releases.get());
        } finally {
            outer.releaseDeferredLock();
        }
        uow.releaseWriteLocks();
        assertEquals("Interceptor calls", 1, releases.get());
    }

    @Test public void emptyFirstKeyIsUnlinked() {
        MergeManager merge = begin();
        CacheKey empty = parent.getIdentityMapAccessorInstance().acquireLockNoWait(1L, Value.class, true, descriptor);
        assertNull(empty.getObject());
        merge.getAcquiredLocks().add(empty);
        locks.appendLock(2L, new Value(), descriptor, merge, parent);
        locks.transitionToDeferredLocks(merge);
        uow.releaseWriteLocks();
        assertEquals(0, empty.getDepth());
        assertNull("Empty cache entry", parent.getIdentityMapAccessorInstance()
                .getCacheKeyForObject(1L, Value.class, descriptor, false));
    }
}
