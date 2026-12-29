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

import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.internal.helper.ConcurrencyManager;
import org.eclipse.persistence.internal.helper.WriteLockManager;
import org.eclipse.persistence.internal.identitymaps.CacheKey;
import org.eclipse.persistence.internal.identitymaps.FullIdentityMap;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.internal.sessions.MergeManager;
import org.eclipse.persistence.internal.sessions.UnitOfWorkImpl;
import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class OuterDepthTest {
    private static final class Parent extends AbstractSession {}
    public static final class Value {}

    private static boolean canRead(CacheKey key) throws Exception {
        FutureTask<Boolean> reader = new FutureTask<>(() -> {
            if (!key.acquireReadLockNoWait()) {
                return false;
            }
            key.releaseReadLock();
            return true;
        });
        new Thread(reader, "competing-reader").start();
        return reader.get(5, TimeUnit.SECONDS);
    }

    @Test
    public void postTransitionAppendMustNotReleaseAnEnclosingBuild() throws Exception {
        Parent parent = new Parent();
        WriteLockManager locks = parent.getIdentityMapAccessorInstance().getWriteLockManager();
        UnitOfWorkImpl uow = new UnitOfWorkImpl();
        uow.setParent(parent);
        ClassDescriptor descriptor = new ClassDescriptor();
        descriptor.setJavaClass(Value.class);
        descriptor.setIdentityMapClass(FullIdentityMap.class);
        descriptor.setIdentityMapSize(32);

        CacheKey root = new CacheKey(1L);
        CacheKey child = new CacheKey(2L);
        root.acquireDeferredLock();
        try {
            root.setObject(new Value());
            child.acquireDeferredLock();
            try {
                MergeManager merge = new MergeManager(uow);
                merge.setLockThread(Thread.currentThread());
                uow.setMergeManager(merge);
                locks.appendLock(3L, new Value(), descriptor, merge, parent);
                locks.transitionToDeferredLocks(merge);
                locks.appendLock(4L, new Value(), descriptor, merge, parent);
                uow.releaseWriteLocks();
            } finally {
                child.releaseDeferredLock();
            }
            assertFalse("A reader acquired the root while its build was still open", canRead(root));
        } finally {
            if (ConcurrencyManager.getDeferredLockManager(Thread.currentThread()) != null) {
                root.releaseDeferredLock();
            }
        }
        assertTrue("The completed root should be readable", canRead(root));
    }
}
