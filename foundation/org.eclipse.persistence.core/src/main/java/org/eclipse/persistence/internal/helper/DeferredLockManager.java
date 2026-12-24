/*
 * Copyright (c) 1998, 2024 Oracle and/or its affiliates. All rights reserved.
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
//     Oracle - initial API and implementation from Oracle TopLink
//     12/12/2026-6.0 Doug Clarke
//       - Record the thread on which a consumed interrupt was restored (follow-up to issue 2861), developed with
//         assistance from Claude Code (Anthropic), per the Eclipse Foundation generative AI policy.
//     12/20/2026-6.0 Doug Clarke
//       - Record that a thread waits for the builds of other threads, developed with assistance from
//         Claude Code (Anthropic), per the Eclipse Foundation generative AI policy.
//     12/23/2026-6.0 Doug Clarke
//       - Tell in constant time whether a lock is one of the active locks (issue 3166), developed with
//         assistance from Claude Code (Anthropic), per the Eclipse Foundation generative AI policy.
package org.eclipse.persistence.internal.helper;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.Set;
import java.util.Vector;
import java.util.function.BooleanSupplier;

/**
 * INTERNAL:
 * <p>
 * <b>Purpose</b>: Be used for deadlock avoidance through allowing detection and resolution.
 *
 * <p>
 * <b>Responsibilities</b>:
 * <ul>
 * <li> Keep track of all deferred locks of each thread.
 * <li> Keep track of all active locks of each thread..
 * <li> Maintain the depth of the each thread.
 * </ul>
 */
public class DeferredLockManager {
    protected Vector<ConcurrencyManager> deferredLocks;
    protected Vector<ConcurrencyManager> activeLocks;
    protected int threadDepth;
    protected boolean isThreadComplete;
    /** Whether the thread has finished its builds and waits for those of other threads. Guarded by this manager. */
    private boolean waitingForBuilds;
    /** The thread that restored an interrupt consumed by a cache-key wait in this scope, or null. */
    private Thread interruptRestoredOn;
    /** The active locks by identity, built on demand by {@link #isActiveLock(ConcurrencyManager)}. */
    private Set<ConcurrencyManager> activeLockIndex;
    /** The list that {@link #activeLockIndex} indexes, and how many of its locks it holds. */
    private Vector<ConcurrencyManager> indexedActiveLocks;
    private int indexedActiveLockCount;

    public static boolean SHOULD_USE_DEFERRED_LOCKS = true;

    /**
     * DeferredLockManager constructor comment.
     */
    public DeferredLockManager() {
        super();
        this.deferredLocks = new Vector<>(1);
        this.activeLocks = new Vector<>(1);
        this.threadDepth = 0;
        this.isThreadComplete = false;
    }

    /**
     * add a concurrency manager as active locks to the DLM
     */
    public void addActiveLock(Object manager) {
        getActiveLocks().add((ConcurrencyManager) manager);
    }

    /**
     * Whether the lock is one of the active locks, by identity: {@link org.eclipse.persistence.internal.identitymaps.CacheKey#equals(Object)} compares the
     * ids. Only the thread of this manager may call this. The index follows locks added since the last call.
     * {@code unwindAppended} may drop a tail and clears the index when that tail was already indexed.
     * A large build that asks for each lock it adds costs time in proportion to its locks, not to their square (issue 3166).
     */
    public boolean isActiveLock(ConcurrencyManager lock) {
        Vector<ConcurrencyManager> locks = getActiveLocks();
        int count = locks.size();
        if (this.activeLockIndex == null || this.indexedActiveLocks != locks || count < this.indexedActiveLockCount) {
            this.activeLockIndex = Collections.newSetFromMap(new IdentityHashMap<>());
            this.indexedActiveLocks = locks;
            this.indexedActiveLockCount = 0;
        }
        for (int index = this.indexedActiveLockCount; index < count; index++) {
            this.activeLockIndex.add(locks.get(index));
        }
        this.indexedActiveLockCount = count;
        return this.activeLockIndex.contains(lock);
    }

    /**
     * Drop locks appended after the recorded sizes. Identity, not {@code equals}:
     * two keys with one primary key stay distinct. Active suffix entries this thread
     * owns release their write lock. Deferred suffix entries do not.
     */
    void unwindAppended(int deferredKeep, int activeKeep) {
        Vector<ConcurrencyManager> deferred = getDeferredLocks();
        if (deferred.size() > deferredKeep) {
            deferred.setSize(deferredKeep);
        }
        Vector<ConcurrencyManager> active = getActiveLocks();
        for (int index = active.size() - 1; index >= activeKeep; index--) {
            ConcurrencyManager lock = active.remove(index);
            if (lock.getActiveThread() == Thread.currentThread() && lock.getDepth() > 0) {
                lock.release();
            }
        }
        if (this.activeLockIndex != null
                && (this.indexedActiveLocks != active || this.indexedActiveLockCount > active.size())) {
            this.activeLockIndex = null;
            this.indexedActiveLocks = null;
            this.indexedActiveLockCount = 0;
        }
    }

    /**
     * add a concurrency manager as deferred locks to the DLM
     */
    public void addDeferredLock(Object manager) {
        getDeferredLocks().add((ConcurrencyManager) manager);
    }

    /**
     * decrement the depth of the thread
     */
    public void decrementDepth() {
        threadDepth--;
    }

    /**
     * Return a set of the active locks from the DLM
     */
    public Vector<ConcurrencyManager> getActiveLocks() {
        return activeLocks;
    }

    /**
     * Return a set of the deferred locks
     */
    public Vector<ConcurrencyManager> getDeferredLocks() {
        return deferredLocks;
    }

    /**
     * Return the thread that restored an interrupt consumed by a cache-key wait in this scope, or null
     */
    Thread getInterruptRestoredOn() {
        return interruptRestoredOn;
    }

    /**
     * Return the depth of the thread associated with the DLM, being used to release the lock
     */
    public int getThreadDepth() {
        return threadDepth;
    }

    /**
     * Return if there are any deferred locks.
     */
    public boolean hasDeferredLock() {
        return !getDeferredLocks().isEmpty();
    }

    /**
     * increment the depth of the thread
     */
    public void incrementDepth() {
        threadDepth++;
    }

    /**
     * Return if the thread is complete
     */
    public boolean isThreadComplete() {
        return isThreadComplete;
    }

    /**
     * Return if the thread has finished its builds and waits for those of the threads it deferred on
     */
    synchronized boolean isWaitingForBuilds() {
        return waitingForBuilds;
    }

    /**
     * Check if the thread must still wait for the builds of other threads, and record the result. Both are one step
     * for {@link #isWaitingForBuilds()}, so that no other thread sees a wait that has just been found to be over.
     */
    synchronized boolean updateWaitingForBuilds(BooleanSupplier mustWait) {
        waitingForBuilds = mustWait.getAsBoolean();
        return waitingForBuilds;
    }

    /**
     * Release the active lock on the DLM
     */
    public void releaseActiveLocksOnThread() {
        Vector<ConcurrencyManager> activeLocks = getActiveLocks();
        if (!activeLocks.isEmpty()) {
            for (Iterator<ConcurrencyManager> iterator = activeLocks.iterator();
                 iterator.hasNext();) {
                ConcurrencyManager manager = iterator.next();
                manager.release();
            }
        }
        setIsThreadComplete(true);
    }

    /**
     * set a set of the active locks to the DLM
     */
    public void setActiveLocks(Vector<ConcurrencyManager> activeLocks) {
        this.activeLocks = activeLocks;
    }

    /**
     * set a set of the deferred locks to the DLM
     */
    public void setDeferredLocks(Vector<ConcurrencyManager> deferredLocks) {
        this.deferredLocks = deferredLocks;
    }

    /**
     * set the thread that restored an interrupt consumed by a cache-key wait in this scope
     */
    void setInterruptRestoredOn(Thread interruptRestoredOn) {
        this.interruptRestoredOn = interruptRestoredOn;
    }

    /**
     * set if the thread is complete in the given DLM
     */
    public void setIsThreadComplete(boolean isThreadComplete) {
        this.isThreadComplete = isThreadComplete;
    }
}
