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
    /** Volatile so observing completion also observes the builder's earlier writes. */
    protected volatile boolean isThreadComplete;
    /** acquireDeferredLock calls waiting for the matching releaseDeferredLock. Index 0 is the newest. */
    private final ArrayDeque<PairedDeferredAcquire> pairedAcquires = new ArrayDeque<PairedDeferredAcquire>(2);
    /** Deferred-branch keys whose releaseDeferredLock saw thread depth above 1 and did not remove the entry. */
    private final ArrayList<ConcurrencyManager> completedDeferredLocks = new ArrayList<ConcurrencyManager>(2);
    /**
     * Dependencies of a nested merge wait. Not {@link #isThreadComplete}: that flag would let every
     * waiter treat outer active locks as finished. The owner is the thread that held the key when the
     * wait started. Published as one list so readers see a stable snapshot.
     */
    private volatile ArrayList<NestedWaitPartner> nestedWaitPartners;

    public static boolean SHOULD_USE_DEFERRED_LOCKS = true;

    /**
     * DeferredLockManager constructor comment.
     */
    public DeferredLockManager() {
        super();
        this.deferredLocks = new Vector<>(1);
        this.activeLocks = new ActiveLockVector();
        this.threadDepth = 0;
        this.isThreadComplete = false;
    }

    /**
     * add a concurrency manager as active locks to the DLM.
     * The acquisition id is 0 until {@link #tagNewestUntagged(ConcurrencyManager, int)} names the hold.
     */
    public void addActiveLock(Object manager) {
        getActiveLocks().addElement((ConcurrencyManager) manager);
    }

    /**
     * The active entry just added for {@code key} belongs to {@code acquisitionId}, not to every entry of that key.
     */
    public void tagNewestUntagged(ConcurrencyManager key, int acquisitionId) {
        if (key == null || acquisitionId == 0) {
            return;
        }
        activeVector().tagNewestUntagged(key, acquisitionId);
    }

    /**
     * Acquisition id stored for the active entry at {@code index}, or 0 when the entry was not tagged.
     */
    public int activeAcquisitionId(int index) {
        return activeVector().acquisitionIdAt(index);
    }

    /**
     * Remove one active entry for this key and acquisition id. Identity of the key is not enough:
     * the same key can be on the list twice for two holds.
     */
    public boolean removeActiveLockById(ConcurrencyManager key, int acquisitionId) {
        ActiveLockVector locks = activeVector();
        for (int i = 0; i < locks.size(); i++) {
            if (locks.get(i) == key && locks.acquisitionIdAt(i) == acquisitionId) {
                locks.removeElementAt(i);
                return true;
            }
        }
        return false;
    }

    private ActiveLockVector activeVector() {
        return (ActiveLockVector) this.activeLocks;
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
        ActiveLockVector locks = activeVector();
        // Release from the tail. remove(size - 1) does not shift the entries still waiting.
        // A throw leaves that element at the tail, which is the first one the next pass releases.
        while (!locks.isEmpty()) {
            int index = locks.size() - 1;
            ConcurrencyManager manager = locks.get(index);
            int acquisitionId = locks.acquisitionIdAt(index);
            if (!manager.isAcquired()) {
                locks.removeElementAt(index);
                continue;
            }
            try {
                if (acquisitionId != 0) {
                    manager.releaseAcquisition(acquisitionId);
                } else {
                    manager.release();
                }
            } catch (RuntimeException | Error failure) {
                // Depth already dropped and the id is gone. Drop the entry so a retry cannot release the next hold.
                if (acquisitionId != 0 && !manager.holdsOpenAcquisition(acquisitionId)) {
                    locks.removeElementAt(index);
                }
                throw failure;
            }
            locks.removeElementAt(index);
        }
        setIsThreadComplete(true);
    }

    /**
     * set a set of the active locks to the DLM
     */
    public void setActiveLocks(Vector<ConcurrencyManager> activeLocks) {
        ActiveLockVector vector = new ActiveLockVector();
        if (activeLocks != null) {
            vector.addAll(activeLocks);
        }
        this.activeLocks = vector;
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
     * {@code thread} held a nested-wait dependency when that wait started.
     * A later acquirer of the same key is not a partner.
     */
    public boolean isNestedWaitForThread(Thread thread) {
        ArrayList<NestedWaitPartner> waiting = this.nestedWaitPartners;
        if (waiting == null || thread == null) {
            return false;
        }
        for (int i = 0; i < waiting.size(); i++) {
            if (waiting.get(i).ownerAtStart == thread) {
                return true;
            }
        }
        return false;
    }

    /**
     * The partner thread finished the cycle walk that this list made possible.
     */
    public void markNestedWaitObserved(Thread thread) {
        ArrayList<NestedWaitPartner> waiting = this.nestedWaitPartners;
        if (waiting == null || thread == null) {
            return;
        }
        for (int i = 0; i < waiting.size(); i++) {
            NestedWaitPartner partner = waiting.get(i);
            if (partner.ownerAtStart == thread) {
                partner.observed = true;
            }
        }
    }

    /**
     * True when every original owner has observed the cycle, or no longer holds its key.
     */
    public boolean nestedWaitPartnersObserved() {
        ArrayList<NestedWaitPartner> waiting = this.nestedWaitPartners;
        if (waiting == null) {
            return true;
        }
        for (int i = 0; i < waiting.size(); i++) {
            NestedWaitPartner partner = waiting.get(i);
            if (partner.observed) {
                continue;
            }
            ConcurrencyManager key = partner.key;
            if (key == null || !key.isAcquired() || key.getActiveThread() != partner.ownerAtStart) {
                continue;
            }
            return false;
        }
        return true;
    }

    /**
     * While a nested wait list is installed, completion ignores other deferred keys on this manager.
     */
    public boolean defersOnlyNestedDependencies() {
        return this.nestedWaitPartners != null;
    }

    public boolean isNestedDependency(ConcurrencyManager key) {
        ArrayList<NestedWaitPartner> waiting = this.nestedWaitPartners;
        if (waiting == null || key == null) {
            return false;
        }
        for (int i = 0; i < waiting.size(); i++) {
            if (waiting.get(i).key == key) {
                return true;
            }
        }
        return false;
    }

    public void setNestedWaitDependencies(List<ConcurrencyManager> dependencies) {
        if (dependencies == null || dependencies.isEmpty()) {
            this.nestedWaitPartners = null;
            return;
        }
        ArrayList<NestedWaitPartner> copy = new ArrayList<NestedWaitPartner>(dependencies.size());
        for (int i = 0; i < dependencies.size(); i++) {
            ConcurrencyManager key = dependencies.get(i);
            if (key == null) {
                continue;
            }
            Thread owner = key.getActiveThread();
            if (owner != null) {
                copy.add(new NestedWaitPartner(key, owner));
            }
        }
        this.nestedWaitPartners = copy.isEmpty() ? null : copy;
    }

    public void clearNestedWaitDependencies() {
        this.nestedWaitPartners = null;
    }

    private static final class NestedWaitPartner {
        final ConcurrencyManager key;
        final Thread ownerAtStart;
        volatile boolean observed;

        NestedWaitPartner(ConcurrencyManager key, Thread ownerAtStart) {
            this.key = key;
            this.ownerAtStart = ownerAtStart;
        }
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

    /**
     * Completed deferred-branch keys noted after {@code alreadyNoted} that are still deferred.
     * Earlier notes belong to an outer scope and are not this merge's dependencies.
     */
    public void collectOutstandingCompletedDeferredLocks(int alreadyNoted, java.util.Collection<ConcurrencyManager> into) {
        int size = this.completedDeferredLocks.size();
        if (alreadyNoted < 0) {
            alreadyNoted = 0;
        }
        Vector<ConcurrencyManager> deferred = getDeferredLocks();
        for (int i = alreadyNoted; i < size; i++) {
            ConcurrencyManager key = this.completedDeferredLocks.get(i);
            if (key == null || containsIdentity(into, key)) {
                continue;
            }
            for (int d = 0; d < deferred.size(); d++) {
                if (deferred.get(d) == key) {
                    into.add(key);
                    break;
                }
            }
        }
    }

    private static boolean containsIdentity(java.util.Collection<ConcurrencyManager> keys, ConcurrencyManager key) {
        for (ConcurrencyManager existing : keys) {
            if (existing == key) {
                return true;
            }
        }
        return false;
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
        removeActiveLockById(key, 0);
    }

    static final class ActiveLockVector extends Vector<ConcurrencyManager> {
        private ArrayList<Integer> ids = new ArrayList<Integer>(2);

        @Override
        public synchronized boolean add(ConcurrencyManager manager) {
            // JDK 17 Vector.add does not call addElement, so the id would otherwise stay unrecorded.
            int idsBefore = this.ids.size();
            boolean added = super.add(manager);
            if (this.ids.size() == idsBefore) {
                this.ids.add(Integer.valueOf(0));
            }
            return added;
        }

        @Override
        public synchronized void add(int index, ConcurrencyManager manager) {
            int idsBefore = this.ids.size();
            super.add(index, manager);
            if (this.ids.size() == idsBefore) {
                this.ids.add(index, Integer.valueOf(0));
            }
        }

        @Override
        public synchronized void addElement(ConcurrencyManager manager) {
            super.addElement(manager);
            this.ids.add(Integer.valueOf(0));
        }

        @Override
        public synchronized boolean addAll(java.util.Collection<? extends ConcurrencyManager> collection) {
            boolean changed = super.addAll(collection);
            if (changed && collection != null) {
                for (int i = 0; i < collection.size(); i++) {
                    this.ids.add(Integer.valueOf(0));
                }
            }
            return changed;
        }

        @Override
        public synchronized void removeElementAt(int index) {
            super.removeElementAt(index);
            if (index >= 0 && index < this.ids.size()) {
                this.ids.remove(index);
            }
        }

        @Override
        public synchronized void removeAllElements() {
            super.removeAllElements();
            this.ids.clear();
        }

        @Override
        public synchronized ActiveLockVector clone() {
            ActiveLockVector copy = (ActiveLockVector) super.clone();
            copy.ids = new ArrayList<Integer>(this.ids);
            return copy;
        }

        synchronized void tagNewestUntagged(ConcurrencyManager key, int acquisitionId) {
            for (int i = size() - 1; i >= 0 && i < this.ids.size(); i--) {
                if (get(i) == key && this.ids.get(i).intValue() == 0) {
                    this.ids.set(i, Integer.valueOf(acquisitionId));
                    return;
                }
            }
        }

        synchronized int acquisitionIdAt(int index) {
            if (index < 0 || index >= this.ids.size()) {
                return 0;
            }
            return this.ids.get(index).intValue();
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
