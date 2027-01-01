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
package org.eclipse.persistence.internal.identitymaps;

import org.eclipse.persistence.internal.helper.ConcurrencyManager;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Cache type NONE must not throw on a lookup, and must not store the instance. */
@TestMethodOrder(MethodOrderer.MethodName.class)
public class NoIdentityMapAbsentKeyTest {

    @Test
    public void lookupAndPutReturnTheSameMissKeyAndStoreNothing() {
        NoIdentityMap map = new NoIdentityMap(10, null, null, false);

        CacheKey lookedUp = map.getCacheKey("id", false);
        CacheKey stored = map.put("id", "entity", "lock", 5L);

        assertTrue(lookedUp.isUncached());
        assertFalse(CacheKey.caches(lookedUp));
        assertSame(lookedUp, stored);
        assertSame(lookedUp, map.getCacheKey("other", true));
        assertNull(map.putCacheKeyIfAbsent(new CacheKey("id")));
        assertNull(map.get("id"));
        assertEquals(0, map.getSize());
        assertFalse(map.containsKey("id"));
    }

    @Test
    public void missKeyDoesNotRetainOrLock() {
        NoIdentityMap map = new NoIdentityMap(10, null, null, false);
        CacheKey miss = map.getCacheKey("id", false);

        miss.setObject("entity");
        miss.setReadTime(9L);
        miss.setTransactionId("tx");
        miss.setWriteLockValue("lock");
        miss.acquire();
        miss.release();
        miss.releaseReadLock();

        assertNull(miss.getObject());
        assertEquals(0L, miss.getReadTime());
        assertNull(miss.getTransactionId());
        assertNull(miss.getWriteLockValue());
        assertNull(miss.getProtectedForeignKeys());
        assertFalse(miss.hasProtectedForeignKeys());
        assertFalse(miss.isAcquired());
        assertNull(map.get("id"));
    }

    @Test
    public void missKeyHashDoesNotUseANullPrimaryKey() {
        NoIdentityMap map = new NoIdentityMap(10, null, null, false);
        CacheKey miss = map.getCacheKey(null, false);
        CacheKey normal = new CacheKey("id");

        assertEquals(System.identityHashCode(miss), miss.hashCode());
        assertNotEquals(miss, normal);
        assertNotEquals(normal, miss);
    }

    @Test
    public void acquireLockReturnsAPrivateKeyThatIsNotInserted() {
        NoIdentityMap map = new NoIdentityMap(10, null, null, false);
        CacheKey miss = map.getCacheKey("id", false);

        CacheKey first = map.acquireLock("id", false, true);
        CacheKey second = map.acquireDeferredLock("id", true);
        CacheKey read = map.acquireReadLockOnCacheKey("id");
        try {
            first.setObject("built");

            assertNotSame(miss, first);
            assertFalse(first.isUncached());
            assertTrue(CacheKey.caches(first));
            assertEquals("built", first.getObject());
            assertNotSame(first, second);
            assertSame(Thread.currentThread(), second.getActiveThread());
            assertNotSame(miss, read);
            assertNull(map.get("id"));
            assertEquals(0, map.getSize());
        } finally {
            read.releaseReadLock();
            second.releaseDeferredLock();
            first.release();
        }
    }

    @Test
    public void eachAcquireReturnsAPrivateKey() {
        NoIdentityMap map = new NoIdentityMap(10, null, null, false);
        CacheKey miss = map.getCacheKey("id", false);

        CacheKey locked = map.acquireLock("id", true, true);
        CacheKey noWait = map.acquireLockNoWait("id", false);
        CacheKey waited = map.acquireLockWithWait("id", false, 0);
        CacheKey deferred = map.acquireDeferredLock("id", true);
        CacheKey read = map.acquireReadLockOnCacheKey("id");
        CacheKey readNoWait = map.acquireReadLockOnCacheKeyNoWait("id");
        try {
            for (CacheKey temporary : new CacheKey[] {locked, noWait, waited, deferred, read, readNoWait}) {
                assertNotSame(miss, temporary);
                assertFalse(temporary.isUncached());
                assertTrue(CacheKey.caches(temporary));
            }
            assertSame(Thread.currentThread(), deferred.getActiveThread());
            assertNull(map.get("id"));
            assertEquals(0, map.getSize());
            assertFalse(map.containsKey("id"));
        } finally {
            readNoWait.releaseReadLock();
            read.releaseReadLock();
            deferred.releaseDeferredLock();
            waited.release();
            noWait.release();
            locked.release();
        }
    }

    @Test
    public void storingMapMissStaysNull() {
        FullIdentityMap map = new FullIdentityMap(10, null, null, false);

        assertNull(map.getCacheKey("missing", false));
        CacheKey stored = map.put("id", "entity", null, 1L);

        assertFalse(stored.isUncached());
        assertTrue(CacheKey.caches(stored));
        assertSame(stored, map.getCacheKey("id", false));
        assertEquals("entity", map.get("id"));
    }

    /** Later tests on this thread expect a fresh deferred-lock manager. */
    @Test
    public void zzzDeferredLockDepthIsReleased() {
        assertNull(ConcurrencyManager.getDeferredLockManager(Thread.currentThread()));
    }
}
