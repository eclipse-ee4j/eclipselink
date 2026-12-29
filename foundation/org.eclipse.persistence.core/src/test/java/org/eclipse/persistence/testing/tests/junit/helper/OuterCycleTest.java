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

import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.internal.helper.ConcurrencyManager;
import org.eclipse.persistence.internal.helper.WriteLockManager;
import org.eclipse.persistence.internal.identitymaps.CacheKey;
import org.eclipse.persistence.internal.identitymaps.FullIdentityMap;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.internal.sessions.MergeManager;
import org.eclipse.persistence.internal.sessions.UnitOfWorkImpl;
import org.junit.After;
import org.junit.Test;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.junit.Assert.*;

public class OuterCycleTest {
    private static final class Parent extends AbstractSession { }
    public static final class Item {
        Item related;
        String name;
    }
    private static final class Pending extends UnitOfWorkImpl {
        Pending(Parent parent) {
            setParent(parent);
            setLifecycle(MergePending);
        }
    }

    private final Parent parent = new Parent();
    private final ClassDescriptor descriptor = new ClassDescriptor();
    private final WriteLockManager locks = parent.getIdentityMapAccessorInstance().getWriteLockManager();
    private final ExecutorService workers = Executors.newCachedThreadPool(task -> {
        Thread thread = new Thread(task);
        thread.setDaemon(true);
        return thread;
    });

    public OuterCycleTest() {
        descriptor.setJavaClass(Item.class);
        descriptor.setIdentityMapClass(FullIdentityMap.class);
        descriptor.setIdentityMapSize(16);
    }

    @After public void stop() throws InterruptedException {
        workers.shutdownNow();
        workers.awaitTermination(3, SECONDS);
        ConcurrencyManager.removeDeferredLockManager(Thread.currentThread());
    }

    private class Merge {
        final Pending uow = new Pending(parent);
        final MergeManager manager = new MergeManager(uow);
        Merge() {
            manager.setLockThread(Thread.currentThread());
            uow.setMergeManager(manager);
        }
        CacheKey append(long id) {
            return locks.appendLock(id, new Item(), descriptor, manager, parent);
        }
    }
    private CacheKey outer(long id) {
        CacheKey key = parent.getIdentityMapAccessorInstance().acquireDeferredLock(id, Item.class, descriptor, true);
        key.setObject(new Item());
        return key;
    }

    private static void waitForRelease(Thread worker) {
        long deadline = System.nanoTime() + SECONDS.toNanos(5);
        while (!ConcurrencyManager.getThreadsWaitingToReleaseDeferredLocksSnapshot().contains(worker)) {
            if (System.nanoTime() > deadline) fail("Worker did not reach the deferred wait");
            Thread.yield();
        }
    }

    private Future<?> mergeSide(boolean nested, long own, long other, CyclicBarrier ready, AtomicReference<Thread> thread) {
        return workers.submit(() -> {
            CacheKey outer = nested ? outer(own + 10) : null;
            Merge m = new Merge();
            CacheKey a = m.append(own);
            thread.set(Thread.currentThread());
            ready.await(5, SECONDS);
            ((Item) a.getObject()).related = (Item) m.append(other + 10).getObject();
            ready.await(5, SECONDS);
            m.uow.releaseWriteLocks();
            if (outer != null) outer.releaseDeferredLock();
            return null;
        });
    }

    @Test public void nestedMergesCanReferenceEachOthersOuterKey() throws Exception {
        cycle(true, true);
    }

    private void cycle(boolean first, boolean second) throws Exception {
        CyclicBarrier ready = new CyclicBarrier(2);
        AtomicReference<Thread> a = new AtomicReference<>(), b = new AtomicReference<>();
        Future<?> left = mergeSide(first, 1, 2, ready, a);
        Future<?> right = mergeSide(second, 2, 1, ready, b);
        try {
            left.get(3, SECONDS);
            right.get(3, SECONDS);
        } catch (TimeoutException timeout) {
            waitForRelease(a.get());
            waitForRelease(b.get());
            fail("Both nested merges wait for outer keys whose owners cannot resume");
        }
    }

}
