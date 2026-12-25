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

import java.util.Vector;

import org.eclipse.persistence.exceptions.ConcurrencyException;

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
     * Restore when a snapshot was taken, then return error 2009.
     * A restore failure is suppressed so the caller still sees the give-up.
     */
    public static ConcurrencyException restoredGiveUp(Snapshot before, Thread owner) {
        ConcurrencyException giveUp = ConcurrencyException.maxTriesLockOnBuildObjectExceded(
                owner, Thread.currentThread());
        if (before != null) {
            try {
                before.restore();
            } catch (RuntimeException | Error restoreFailure) {
                giveUp.addSuppressed(restoreFailure);
            }
        }
        return giveUp;
    }

    /**
     * INTERNAL:
     * Record list sizes before the retry's first {@code acquireDeferredLock}.
     * {@code Vector.size()} does not walk the lists.
     */
    public static Snapshot capture() {
        DeferredLockManager manager = ConcurrencyManager.getDeferredLockManager(Thread.currentThread());
        if (manager == null) {
            return Snapshot.EMPTY;
        }
        Vector<ConcurrencyManager> deferred = manager.getDeferredLocks();
        Vector<ConcurrencyManager> active = manager.getActiveLocks();
        return new Snapshot(manager, deferred, active, deferred.size(), active.size());
    }

    /**
     * INTERNAL:
     * The calling thread's deferred and active lock list sizes from before one retry.
     */
    public static final class Snapshot {
        static final Snapshot EMPTY = new Snapshot(null, null, null, 0, 0);
        private final DeferredLockManager manager;
        private final Vector<ConcurrencyManager> deferredLocks;
        private final Vector<ConcurrencyManager> activeLocks;
        private final int deferredSize;
        private final int activeSize;

        private Snapshot(DeferredLockManager manager, Vector<ConcurrencyManager> deferredLocks,
                Vector<ConcurrencyManager> activeLocks, int deferredSize, int activeSize) {
            this.manager = manager;
            this.deferredLocks = deferredLocks;
            this.activeLocks = activeLocks;
            this.deferredSize = deferredSize;
            this.activeSize = activeSize;
        }

        /**
         * INTERNAL:
         * Drop locks this retry appended, release a write lock only for active entries it added,
         * and decrement {@code threadDepth} once. Does not call {@code releaseDeferredLock}.
         */
        public void restore() {
            DeferredLockManager current = ConcurrencyManager.getDeferredLockManager(Thread.currentThread());
            if (current == null) {
                return;
            }
            boolean unwound;
            if (this.manager == null || current != this.manager) {
                current.unwindAppended(0, 0);
                unwound = true;
            } else if (current.getDeferredLocks() == this.deferredLocks
                    && current.getActiveLocks() == this.activeLocks
                    && current.getDeferredLocks().size() >= this.deferredSize
                    && current.getActiveLocks().size() >= this.activeSize) {
                current.unwindAppended(this.deferredSize, this.activeSize);
                unwound = true;
            } else {
                unwound = false;
            }
            if (unwound && current.getThreadDepth() > 0) {
                current.decrementDepth();
            }
            if (current.getThreadDepth() == 0 && current.getDeferredLocks().isEmpty()
                    && current.getActiveLocks().isEmpty()) {
                ConcurrencyManager.removeDeferredLockManager(Thread.currentThread());
            }
        }
    }
}
