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
import static org.junit.Assert.*;

public class NestedReadTest {
    private static final class Parent extends AbstractSession { }
    public static final class Value { }
    private final Parent parent = new Parent();
    private final UnitOfWorkImpl uow = new UnitOfWorkImpl();
    private final WriteLockManager locks = parent.getIdentityMapAccessorInstance().getWriteLockManager();
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "competing-writer");
        t.setDaemon(true);
        return t;
    });

    private MergeManager begin() {
        uow.setParent(parent);
        MergeManager merge = new MergeManager(uow);
        merge.setLockThread(Thread.currentThread());
        uow.setMergeManager(merge);
        return merge;
    }

    private static ClassDescriptor descriptor() {
        ClassDescriptor d = new ClassDescriptor();
        d.setJavaClass(Value.class);
        d.setIdentityMapClass(FullIdentityMap.class);
        d.setIdentityMapSize(32);
        return d;
    }

    private <T> T onWorker(Callable<T> work) {
        try {
            return worker.submit(work).get(5, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    @After public void cleanup() {
        worker.shutdownNow();
        ConcurrencyManager.removeDeferredLockManager(Thread.currentThread());
    }

    @Test public void nestedReadIsReleasedAtEndOfTopLevelMerge() {
        MergeManager merge = begin();
        ClassDescriptor d = descriptor();
        locks.appendLock(1L, new Value(), d, merge, parent);
        locks.transitionToDeferredLocks(merge);
        CacheKey key = parent.getIdentityMapAccessorInstance().acquireDeferredLock(2L, Value.class, d, true);
        Value value = new Value();
        key.setObject(value);
        key.releaseDeferredLock();
        assertEquals(1, key.getDepth());
        // No second append. Only the nested read ever owned key 2.
        uow.releaseWriteLocks();
        assertTrue("After cleanup another writer must be able to acquire the key", onWorker(() -> {
            if (!key.acquireNoWait()) return false;
            key.release();
            return true;
        }));
        assertEquals(0, key.getDepth());
    }
}
