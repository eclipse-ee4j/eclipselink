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

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.exceptions.ConcurrencyException;
import org.eclipse.persistence.internal.helper.WriteLockManager;
import org.eclipse.persistence.internal.identitymaps.CacheKey;
import org.eclipse.persistence.internal.identitymaps.FullIdentityMap;
import org.eclipse.persistence.internal.identitymaps.IdentityMap;
import org.eclipse.persistence.internal.identitymaps.SoftCacheWeakIdentityMap;
import org.eclipse.persistence.internal.identitymaps.WeakIdentityMap;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.internal.sessions.MergeManager;
import org.junit.Test;

import static org.junit.Assert.*;

public class WeakGateTest {
    private static final class Parent extends AbstractSession {}
    public static final class Value {
        Value related;
        String name;
    }

    @Test public void fullCacheControl() throws Exception {
        verify(FullIdentityMap.class);
    }

    @Test public void weakCacheProtectsUnfinishedGraph() throws Exception {
        verify(WeakIdentityMap.class);
    }

    @Test public void softCacheWeakProtectsUnfinishedGraph() throws Exception {
        verify(SoftCacheWeakIdentityMap.class);
    }

    private static void verify(Class<? extends IdentityMap> mapType) throws Exception {
        Parent session = new Parent();
        ClassDescriptor descriptor = new ClassDescriptor();
        descriptor.setJavaClass(Value.class);
        descriptor.setIdentityMapClass(mapType);
        descriptor.setIdentityMapSize(32);
        WriteLockManager locks = session.getIdentityMapAccessorInstance().getWriteLockManager();
        ExecutorService workers = Executors.newFixedThreadPool(2, task -> {
            Thread thread = new Thread(task);
            thread.setDaemon(true);
            return thread;
        });
        CountDownLatch building = new CountDownLatch(1);
        CountDownLatch finish = new CountDownLatch(1);
        Value dependent = new Value();
        Value merged = new Value();
        Value root = new Value();
        CacheKey outer = session.getIdentityMapAccessorInstance().acquireDeferredLock(1L, Value.class, descriptor, true);
        outer.setObject(root);
        Future<?> builder = workers.submit(() -> {
            CacheKey key = session.getIdentityMapAccessorInstance().acquireLockNoWait(3L, Value.class, false, descriptor);
            try {
                key.setObject(dependent);
                building.countDown();
                assertTrue(finish.await(10, TimeUnit.SECONDS));
                dependent.name = "finished";
            } finally {
                key.release();
            }
            return null;
        });
        try {
            try {
                assertTrue(building.await(5, TimeUnit.SECONDS));
                // A session merge runs inside an existing deferred build.
                MergeManager merge = new MergeManager(session);
                merge.setLockThread(Thread.currentThread());
                CacheKey nested = locks.appendLock(2L, merged, descriptor, merge, session);
                assertSame(mapType, nested.getOwningMap().getClass());
                CacheKey related = locks.appendLock(3L, new Value(), descriptor, merge, session);
                merged.related = (Value) related.getObject();
                assertSame(dependent, merged.related);
                assertTrue(merge.isTransitionedToDeferredLocks());
                root.related = merged;
                // The interruption is pending when cleanup first reaches a blocking wait.
                // On 4.0 nested cleanup simply defers the wait to the outer build.
                Thread.currentThread().interrupt();
                try {
                    locks.releaseAllAcquiredLocks(merge);
                } catch (ConcurrencyException interrupted) {
                    assertEquals(ConcurrencyException.WAIT_WAS_INTERRUPTED, interrupted.getErrorCode());
                } finally {
                    Thread.interrupted();
                }
                assertTrue(outer.isAcquired());
                assertSame(merged, nested.getObject());
                assertNull(dependent.name);
                Future<Value> reader = workers.submit(() -> {
                    CacheKey read = session.getIdentityMapAccessorInstance()
                            .acquireReadLockOnCacheKeyNoWait(2L, Value.class, descriptor);
                    if (read == null) return null;
                    try {
                        return (Value) read.getObject();
                    } finally {
                        read.releaseReadLock();
                    }
                });
                Value seen = reader.get(5, TimeUnit.SECONDS);
                if (seen != null) {
                    assertSame(merged, seen);
                    assertSame(dependent, seen.related);
                    assertEquals(mapType.getSimpleName() + " exposed an unfinished relationship",
                            "finished", seen.related.name);
                }
            } finally {
                finish.countDown();
                try {
                    builder.get(5, TimeUnit.SECONDS);
                } finally {
                    outer.releaseDeferredLock();
                }
            }
            CacheKey read = session.getIdentityMapAccessorInstance()
                    .acquireReadLockOnCacheKeyNoWait(2L, Value.class, descriptor);
            assertNotNull(read);
            try {
                assertSame(merged, read.getObject());
                assertEquals("finished", merged.related.name);
            } finally {
                read.releaseReadLock();
            }
        } finally {
            workers.shutdownNow();
            workers.awaitTermination(5, TimeUnit.SECONDS);
        }
    }
}
