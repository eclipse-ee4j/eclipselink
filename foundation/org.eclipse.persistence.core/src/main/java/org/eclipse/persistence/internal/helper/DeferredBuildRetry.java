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

package org.eclipse.persistence.internal.helper;

import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Vector;

/**
 * INTERNAL:
 * Bookkeeping for one object-build deferred retry.
 * Captured before the retry's first acquireDeferredLock.
 * Restored only when that retry gives up.
 * Not used on the success path, and not used for an isolated key.
 */
public final class DeferredBuildRetry {
    private DeferredBuildRetry() {
    }

    /**
     * INTERNAL:
     * Record identity counts before the retry's first {@code acquireDeferredLock}.
     */
    public static Snapshot capture() {
        DeferredLockManager manager = ConcurrencyManager.getDeferredLockManager(Thread.currentThread());
        if (manager == null) {
            return Snapshot.EMPTY;
        }
        return new Snapshot(counts(manager.getDeferredLocks()), counts(manager.getActiveLocks()));
    }

    /**
     * Identity counts. {@link org.eclipse.persistence.internal.identitymaps.CacheKey#equals(Object)}
     * compares primary keys, so a {@code HashMap} would merge two instances of one key.
     */
    private static Map<ConcurrencyManager, Integer> counts(Vector<ConcurrencyManager> locks) {
        IdentityHashMap<ConcurrencyManager, Integer> counts = new IdentityHashMap<>();
        for (int index = 0; index < locks.size(); index++) {
            counts.merge(locks.get(index), 1, Integer::sum);
        }
        return counts;
    }

    /**
     * Remove occurrences above the captured identity count, from the tail, by {@code ==}.
     * {@code Vector.remove(Object)} would drop a different key with the same primary key.
     */
    private static IdentityHashMap<ConcurrencyManager, Integer> trimToBaseline(Vector<ConcurrencyManager> locks,
            Map<ConcurrencyManager, Integer> before) {
        IdentityHashMap<ConcurrencyManager, Integer> removed = new IdentityHashMap<>();
        IdentityHashMap<ConcurrencyManager, Integer> live = new IdentityHashMap<>();
        for (int index = 0; index < locks.size(); index++) {
            live.merge(locks.get(index), 1, Integer::sum);
        }
        IdentityHashMap<ConcurrencyManager, Integer> extrasLeft = new IdentityHashMap<>();
        for (Map.Entry<ConcurrencyManager, Integer> entry : live.entrySet()) {
            int baseline = before.getOrDefault(entry.getKey(), 0);
            int extra = entry.getValue() - baseline;
            if (extra > 0) {
                extrasLeft.put(entry.getKey(), extra);
            }
        }
        for (int index = locks.size() - 1; index >= 0; index--) {
            ConcurrencyManager lock = locks.get(index);
            Integer left = extrasLeft.get(lock);
            if (left != null && left > 0) {
                locks.remove(index);
                extrasLeft.put(lock, left - 1);
                removed.merge(lock, 1, Integer::sum);
            }
        }
        return removed;
    }

    /**
     * INTERNAL:
     * The calling thread's deferred and active lock counts from before one retry.
     */
    public static final class Snapshot {
        static final Snapshot EMPTY = new Snapshot(Map.of(), Map.of());
        private final Map<ConcurrencyManager, Integer> deferredBefore;
        private final Map<ConcurrencyManager, Integer> activeBefore;

        private Snapshot(Map<ConcurrencyManager, Integer> deferredBefore,
                Map<ConcurrencyManager, Integer> activeBefore) {
            this.deferredBefore = deferredBefore;
            this.activeBefore = activeBefore;
        }

        /**
         * INTERNAL:
         * Drop locks this retry appended, release a write lock only for active entries it added,
         * and decrement {@code threadDepth} once. Does not call {@code releaseDeferredLock}.
         */
        public void restore() {
            DeferredLockManager manager = ConcurrencyManager.getDeferredLockManager(Thread.currentThread());
            if (manager == null) {
                return;
            }
            trimToBaseline(manager.getDeferredLocks(), this.deferredBefore);
            IdentityHashMap<ConcurrencyManager, Integer> removedActive =
                    trimToBaseline(manager.getActiveLocks(), this.activeBefore);
            for (Map.Entry<ConcurrencyManager, Integer> entry : removedActive.entrySet()) {
                ConcurrencyManager key = entry.getKey();
                int removed = entry.getValue();
                for (int i = 0; i < removed; i++) {
                    // release() at depth 0 throws error 2004 and would hide error 2009.
                    if (key.getActiveThread() == Thread.currentThread() && key.getDepth() > 0) {
                        key.release();
                    }
                }
            }
            if (manager.getThreadDepth() > 0) {
                manager.decrementDepth();
            }
            if (manager.getThreadDepth() == 0 && manager.getDeferredLocks().isEmpty()
                    && manager.getActiveLocks().isEmpty()) {
                ConcurrencyManager.removeDeferredLockManager(Thread.currentThread());
            }
        }
    }
}
