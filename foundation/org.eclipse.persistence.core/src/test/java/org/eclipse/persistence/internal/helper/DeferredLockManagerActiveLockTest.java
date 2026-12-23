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

// Contributors:
//     12/23/2026-6.0 Doug Clarke
//       - initial API and implementation (issue 3166), developed with assistance from Claude Code (Anthropic), per
//         the Eclipse Foundation generative AI policy.
package org.eclipse.persistence.internal.helper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Vector;

import org.eclipse.persistence.internal.identitymaps.CacheId;
import org.eclipse.persistence.internal.identitymaps.CacheKey;
import org.junit.jupiter.api.Test;

/**
 * {@link DeferredLockManager#isActiveLock(ConcurrencyManager)} keeps an index of the active locks, which eviction
 * from a size-limited cache asks about for each entry it walks (issue 3166).
 */
public class DeferredLockManagerActiveLockTest {

    private static CacheKey key(int id) {
        return new CacheKey(new CacheId(new Object[] { id }));
    }

    /** Cache keys of the same id are equal, but only the instance that was locked is an active lock. */
    @Test
    public void comparesInstancesNotIds() {
        DeferredLockManager manager = new DeferredLockManager();
        CacheKey locked = key(1);
        CacheKey sameId = key(1);
        assertEquals(locked, sameId);
        manager.addActiveLock(locked);
        assertTrue(manager.isActiveLock(locked));
        assertFalse(manager.isActiveLock(sameId));
    }

    /** Locks added after a call are found by the next one, also when added through the list. */
    @Test
    public void findsLocksAddedSinceTheLastCall() {
        DeferredLockManager manager = new DeferredLockManager();
        CacheKey first = key(1);
        CacheKey second = key(2);
        CacheKey third = key(3);
        assertFalse(manager.isActiveLock(first));
        manager.addActiveLock(first);
        assertTrue(manager.isActiveLock(first));
        assertFalse(manager.isActiveLock(second));
        manager.addActiveLock(second);
        manager.getActiveLocks().add(third);
        assertTrue(manager.isActiveLock(second));
        assertTrue(manager.isActiveLock(third));
        assertTrue(manager.isActiveLock(first));
    }

    /** A list that is replaced or emptied is indexed again. */
    @Test
    public void followsAReplacedOrShorterList() {
        DeferredLockManager manager = new DeferredLockManager();
        CacheKey first = key(1);
        CacheKey second = key(2);
        manager.addActiveLock(first);
        assertTrue(manager.isActiveLock(first));

        Vector<ConcurrencyManager> replacement = new Vector<>();
        replacement.add(second);
        manager.setActiveLocks(replacement);
        assertFalse(manager.isActiveLock(first));
        assertTrue(manager.isActiveLock(second));

        replacement.clear();
        assertFalse(manager.isActiveLock(second));
        replacement.add(first);
        assertTrue(manager.isActiveLock(first));
    }
}
