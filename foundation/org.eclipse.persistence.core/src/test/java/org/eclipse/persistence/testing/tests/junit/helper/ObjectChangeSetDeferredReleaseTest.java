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
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.fail;

import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.descriptors.RelationalDescriptor;
import org.eclipse.persistence.internal.helper.ConcurrencyManager;
import org.eclipse.persistence.internal.helper.DeferredLockManager;
import org.eclipse.persistence.internal.identitymaps.CacheKey;
import org.eclipse.persistence.internal.identitymaps.IdentityMapManager;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.internal.sessions.DatabaseSessionImpl;
import org.eclipse.persistence.internal.sessions.IdentityMapAccessor;
import org.eclipse.persistence.internal.sessions.MergeManager;
import org.eclipse.persistence.internal.sessions.ObjectChangeSet;
import org.eclipse.persistence.sessions.DatabaseLogin;
import org.junit.After;
import org.junit.Test;

/**
 * A throwing merge lookup must still {@code releaseDeferredLock}.
 */
public class ObjectChangeSetDeferredReleaseTest {

    @After
    public void cleanUp() {
        ConcurrencyManager.removeDeferredLockManager(Thread.currentThread());
    }

    @Test
    public void lookupThrowReleasesTheDeferredLock() {
        ThrowingKey key = new ThrowingKey(1L);
        ProbeSession session = new ProbeSession(key);
        RelationalDescriptor descriptor = new RelationalDescriptor();
        descriptor.setJavaClass(Owner.class);
        ObjectChangeSet changeSet = new ObjectChangeSet(1L, descriptor, new Owner(), null, false);
        MergeManager mergeManager = new MergeManager(session);

        try {
            changeSet.getTargetVersionOfSourceObject(mergeManager, session);
            fail("Expected the lookup failure");
        } catch (IllegalStateException expected) {
            assertEquals("lookup", expected.getMessage());
        }

        assertEquals(0, key.getDepth());
        assertFalse(key.isAcquired());
        DeferredLockManager manager = ConcurrencyManager.getDeferredLockManager(Thread.currentThread());
        if (manager != null) {
            assertFalse(manager.getActiveLocks().contains(key));
            assertFalse(manager.getDeferredLocks().contains(key));
        }
        assertNull(key.getActiveThread());
        assertSame(session, mergeManager.getSession());
    }

    private static final class ProbeSession extends DatabaseSessionImpl {
        private ProbeSession(CacheKey key) {
            super(new DatabaseLogin());
            this.identityMapAccessor = new ProbeAccessor(this, key);
        }
    }

    private static final class ProbeAccessor extends IdentityMapAccessor {
        private final CacheKey key;

        private ProbeAccessor(AbstractSession session, CacheKey key) {
            super(session, new IdentityMapManager(session));
            this.key = key;
        }

        @Override
        public CacheKey getCacheKeyForObject(Object primaryKey, Class<?> type, ClassDescriptor descriptor,
                boolean forMerge) {
            return key;
        }
    }

    private static final class ThrowingKey extends CacheKey {
        private ThrowingKey(Object primaryKey) {
            super(primaryKey);
        }

        @Override
        public boolean acquireReadLockNoWait() {
            return false;
        }

        @Override
        public Object getObject() {
            throw new IllegalStateException("lookup");
        }
    }

    public static class Owner {
    }
}
