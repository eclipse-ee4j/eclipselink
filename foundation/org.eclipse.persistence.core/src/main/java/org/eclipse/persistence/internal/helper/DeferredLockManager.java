/*
 * Copyright (c) 1998, 2026 Oracle and/or its affiliates. All rights reserved.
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
package org.eclipse.persistence.internal.helper;

import java.util.*;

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
    /** acquireDeferredLock calls waiting for the matching releaseDeferredLock. Index 0 is the newest. */
    private final ArrayDeque<PairedDeferredAcquire> pairedAcquires = new ArrayDeque<PairedDeferredAcquire>(2);
    /** Deferred-branch keys whose releaseDeferredLock saw thread depth above 1 and did not remove the entry. */
    private final ArrayList<ConcurrencyManager> completedDeferredLocks = new ArrayList<ConcurrencyManager>(2);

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
        getActiveLocks().addElement((ConcurrencyManager) manager);
    }

    /**
     * add a concurrency manager as deferred locks to the DLM
     */
    public void addDeferredLock(Object manager) {
        getDeferredLocks().addElement((ConcurrencyManager) manager);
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
     * Release the active lock on the DLM
     */
    public void releaseActiveLocksOnThread() {
        Vector<ConcurrencyManager> activeLocks = getActiveLocks();
        // Remove each entry only after its release returns, so a later pass cannot release it again.
        // An entry whose release throws stays, and is the one a retry will see first.
        while (!activeLocks.isEmpty()) {
            ConcurrencyManager manager = activeLocks.get(0);
            manager.release();
            activeLocks.remove(0);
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
     * set if the thread is complete in the given DLM
     */
    public void setIsThreadComplete(boolean isThreadComplete) {
        this.isThreadComplete = isThreadComplete;
    }

    /**
     * Remember one acquireDeferredLock so the matching releaseDeferredLock can undo that call only.
     * {@code ownerAcquisitionId} is 0 on the deferred branch.
     * {@code stackedOnExistingOwner} is true only when this thread already held the write lock.
     */
    public void pushPairedAcquire(ConcurrencyManager key, int ownerAcquisitionId, boolean stackedOnExistingOwner) {
        this.pairedAcquires.addFirst(new PairedDeferredAcquire(key, ownerAcquisitionId, stackedOnExistingOwner));
    }

    /**
     * The matching releaseDeferredLock. Null when this release is not one of those pairs.
     */
    public PairedDeferredAcquire pollPairedAcquire() {
        if (this.pairedAcquires.isEmpty()) {
            return null;
        }
        return this.pairedAcquires.removeFirst();
    }

    /**
     * The deferred branch left this key in {@link #deferredLocks} because thread depth was above 1.
     */
    public void noteCompletedDeferredLock(ConcurrencyManager key) {
        if (key != null) {
            this.completedDeferredLocks.add(key);
        }
    }

    /**
     * Drop deferred entries whose pair already finished. One identity match per completed call.
     */
    public int completedDeferredLockCount() {
        return this.completedDeferredLocks.size();
    }

    public void removeCompletedDeferredLocks() {
        removeCompletedDeferredLocksAfter(0);
    }

    /**
     * Drop deferred entries noted after {@code alreadyNoted}. Earlier notes belong to an outer scope.
     */
    public void removeCompletedDeferredLocksAfter(int alreadyNoted) {
        int size = this.completedDeferredLocks.size();
        if (alreadyNoted < 0) {
            alreadyNoted = 0;
        }
        if (alreadyNoted > size) {
            return;
        }
        for (int i = alreadyNoted; i < size; i++) {
            ConcurrencyManager key = this.completedDeferredLocks.get(i);
            Iterator<ConcurrencyManager> iterator = getDeferredLocks().iterator();
            while (iterator.hasNext()) {
                if (iterator.next() == key) {
                    iterator.remove();
                    break;
                }
            }
        }
        if (alreadyNoted == 0) {
            this.completedDeferredLocks.clear();
        } else {
            this.completedDeferredLocks.subList(alreadyNoted, size).clear();
        }
    }

    /**
     * Remove one active-lock entry for {@code key}. Identity, not {@code CacheKey.equals}.
     */
    public void removeOneActiveLock(ConcurrencyManager key) {
        Iterator<ConcurrencyManager> iterator = getActiveLocks().iterator();
        while (iterator.hasNext()) {
            if (iterator.next() == key) {
                iterator.remove();
                return;
            }
        }
    }

    static final class PairedDeferredAcquire {
        final ConcurrencyManager key;
        final int ownerAcquisitionId;
        final boolean stackedOnExistingOwner;

        PairedDeferredAcquire(ConcurrencyManager key, int ownerAcquisitionId, boolean stackedOnExistingOwner) {
            this.key = key;
            this.ownerAcquisitionId = ownerAcquisitionId;
            this.stackedOnExistingOwner = stackedOnExistingOwner;
        }
    }
}
