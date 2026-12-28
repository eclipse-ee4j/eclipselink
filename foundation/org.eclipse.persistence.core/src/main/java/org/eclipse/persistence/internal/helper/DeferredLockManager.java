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
    /** One token per {@link #deferredLocks} entry, same index. Identity of the slot that call appended. */
    private final ArrayList<Object> deferredSlots = new ArrayList<Object>(1);
    protected Vector<ConcurrencyManager> activeLocks;
    protected int threadDepth;
    /** Volatile so observing completion also observes the builder's earlier writes. */
    protected volatile boolean isThreadComplete;
    /**
     * Set when the cache object is finished. The walk flag above can be set earlier so other
     * builders will traverse this thread, and that earlier flag does not open the read gate.
     */
    private volatile boolean buildVisibleToReaders;
    /**
     * A failed build left a gated object in the cache. A later writer may take the key.
     * Readers stay out until the build is finished or the object is gone.
     */
    private volatile boolean writerMayPassFailedBuild;
    /** Set when {@link ConcurrencyManager#removeDeferredLockManager} drops this manager. */
    private volatile boolean removedFromThread;
    /** acquireDeferredLock calls waiting for the matching releaseDeferredLock. Index 0 is the newest. */
    private final ArrayDeque<PairedDeferredAcquire> pairedAcquires = new ArrayDeque<PairedDeferredAcquire>(2);
    /** Deferred-branch keys whose releaseDeferredLock saw thread depth above 1 and did not remove the entry. */
    private final ArrayList<ConcurrencyManager> completedDeferredLocks = new ArrayList<ConcurrencyManager>(2);
    /** One token per {@link #completedDeferredLocks} entry, same index. */
    private final ArrayList<Object> completedSlots = new ArrayList<Object>(2);
    /** Deferred-list slot completed by the note at the same index, or null when the note has none. */
    private final ArrayList<Object> completedDeferredSlots = new ArrayList<Object>(2);
    /** Pair the latest nested release added. Cleared when the merge records it or discards it. */
    private DeferredPairSlot pendingFinishedPair;
    /**
     * Dependencies of a nested merge wait, published with the keys that wait will release.
     * One assignment so a reader cannot see one list from this wait and the other from the next.
     */
    private volatile NestedWaitScope nestedWaitScope;
    /** Keys whose readers wait until this build is thread-complete. */
    private final ArrayList<ConcurrencyManager> gatedKeys = new ArrayList<ConcurrencyManager>(1);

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

    /**
     * Drop the newest active entry for this key when it was not tagged with the acquisition id.
     * An outer release would otherwise call {@code release()} on it a second time.
     */
    public boolean removeNewestActiveLock(ConcurrencyManager key) {
        if (key == null) {
            return false;
        }
        ActiveLockVector locks = activeVector();
        for (int i = locks.size() - 1; i >= 0; i--) {
            if (locks.get(i) == key) {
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
    public Object addDeferredLock(Object manager) {
        getDeferredLocks().addElement((ConcurrencyManager) manager);
        Object slot = new Object();
        this.deferredSlots.add(slot);
        return slot;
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
     * Release the active lock on the DLM and mark the build finished.
     */
    public void releaseActiveLocksOnThread() {
        releaseActiveLocksOnThread(true);
    }

    /**
     * Release the active locks. {@code finishBuild} is false when a deferred wait failed:
     * the read gate stays up while a cache object is still present.
     */
    void releaseActiveLocksOnThread(boolean finishBuild) {
        ActiveLockVector locks = activeVector();
        DeferredLockManager gate = (!finishBuild && !isBuildVisibleToReaders()) ? this : null;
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
                    manager.releaseAcquisition(acquisitionId, gate);
                } else {
                    manager.release(gate);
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
        if (finishBuild) {
            setIsThreadComplete(true);
        }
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
        this.deferredSlots.clear();
        if (deferredLocks != null) {
            for (int i = 0; i < deferredLocks.size(); i++) {
                this.deferredSlots.add(new Object());
            }
        }
    }

    /**
     * The cache object is finished, or this manager is being closed because nothing remains to hide.
     * Readers parked on a gated key are signaled. The deferred-lock walk uses {@link #allowDeferredLockWalk()}
     * and does not call this method.
     */
    public void setIsThreadComplete(boolean isThreadComplete) {
        this.isThreadComplete = isThreadComplete;
        if (isThreadComplete) {
            this.buildVisibleToReaders = true;
            this.writerMayPassFailedBuild = false;
            signalGatedKeys();
        } else {
            this.buildVisibleToReaders = false;
        }
    }

    /**
     * Other builders may walk this thread. The cache object is not finished, so gated readers stay parked.
     */
    void allowDeferredLockWalk() {
        this.isThreadComplete = true;
    }

    public boolean isBuildVisibleToReaders() {
        return this.buildVisibleToReaders;
    }

    boolean writerMayPassFailedBuild() {
        return this.writerMayPassFailedBuild;
    }

    void markRemovedFromThread() {
        this.removedFromThread = true;
    }

    boolean wasRemovedFromThread() {
        return this.removedFromThread;
    }

    /**
     * A non-unit-of-work wait failed and no baseline hold remains.
     * A gated key that still has its object stays hidden from readers. A later writer may take that key.
     * When every gated object is already gone, the build can close.
     */
    public void finishFailedBuild() {
        if (this.buildVisibleToReaders) {
            return;
        }
        if (gatedKeyHoldsCacheObject()) {
            this.writerMayPassFailedBuild = true;
            return;
        }
        setIsThreadComplete(true);
    }

    private boolean gatedKeyHoldsCacheObject() {
        ConcurrencyManager[] snapshot;
        synchronized (this.gatedKeys) {
            snapshot = this.gatedKeys.toArray(new ConcurrencyManager[this.gatedKeys.size()]);
        }
        for (int i = 0; i < snapshot.length; i++) {
            ConcurrencyManager key = snapshot[i];
            if (key != null && key.holdsCacheObject()) {
                return true;
            }
        }
        return false;
    }

    /**
     * {@code key} hid its readers behind this build. Completing the build signals that key.
     */
    void watchGatedKey(ConcurrencyManager key) {
        if (key == null) {
            return;
        }
        synchronized (this.gatedKeys) {
            // Identity, not CacheKey.equals. Two maps can share a primary key.
            for (int i = 0; i < this.gatedKeys.size(); i++) {
                if (this.gatedKeys.get(i) == key) {
                    return;
                }
            }
            this.gatedKeys.add(key);
        }
    }

    /**
     * Wake readers parked on a gated key. Does not mark the build visible and does not clear the gate.
     */
    void wakeGatedReaders() {
        ConcurrencyManager[] snapshot;
        synchronized (this.gatedKeys) {
            snapshot = this.gatedKeys.toArray(new ConcurrencyManager[this.gatedKeys.size()]);
        }
        for (int i = 0; i < snapshot.length; i++) {
            if (snapshot[i] != null) {
                snapshot[i].wakeReadGate();
            }
        }
    }

    private void signalGatedKeys() {
        ConcurrencyManager[] snapshot;
        synchronized (this.gatedKeys) {
            snapshot = this.gatedKeys.toArray(new ConcurrencyManager[this.gatedKeys.size()]);
            this.gatedKeys.clear();
        }
        for (int i = 0; i < snapshot.length; i++) {
            snapshot[i].signalReadGate();
        }
    }

    /**
     * {@code thread} held a nested-wait dependency when that wait started.
     * A later acquirer of the same key is not a partner.
     */
    public boolean isNestedWaitForThread(Thread thread) {
        ArrayList<NestedWaitPartner> waiting = partners();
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
        ArrayList<NestedWaitPartner> waiting = partners();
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
        ArrayList<NestedWaitPartner> waiting = partners();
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
     * While a nested wait list is installed, completion ignores other deferred keys on this manager
     * except an acquired key this wait will not release.
     */
    public boolean defersOnlyNestedDependencies() {
        return partners() != null;
    }

    public boolean isNestedDependency(ConcurrencyManager key) {
        ArrayList<NestedWaitPartner> waiting = partners();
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

    /**
     * Install the partner list and the release list together.
     */
    public void publishNestedWait(List<ConcurrencyManager> dependencies, List<ConcurrencyManager> releasing) {
        if (dependencies == null || dependencies.isEmpty()) {
            this.nestedWaitScope = null;
            return;
        }
        ArrayList<NestedWaitPartner> partners = new ArrayList<NestedWaitPartner>(dependencies.size());
        for (int i = 0; i < dependencies.size(); i++) {
            ConcurrencyManager key = dependencies.get(i);
            if (key == null) {
                continue;
            }
            Thread owner = key.getActiveThread();
            if (owner != null) {
                partners.add(new NestedWaitPartner(key, owner, key.newestOpenAcquisitionId()));
            }
        }
        if (partners.isEmpty()) {
            this.nestedWaitScope = null;
            return;
        }
        ArrayList<ConcurrencyManager> releases = null;
        if (releasing != null && !releasing.isEmpty()) {
            releases = new ArrayList<ConcurrencyManager>(releasing.size());
            for (int i = 0; i < releasing.size(); i++) {
                ConcurrencyManager key = releasing.get(i);
                if (key != null) {
                    releases.add(key);
                }
            }
            if (releases.isEmpty()) {
                releases = null;
            }
        }
        this.nestedWaitScope = new NestedWaitScope(partners, releases);
    }

    /**
     * True when this nested wait will drop {@code key}. An outer hold is not in the list.
     */
    public boolean willReleaseNestedWaitKey(ConcurrencyManager key) {
        return willReleaseNestedWaitKey(this.nestedWaitScope, key);
    }

    /**
     * The wait currently published. One read, so the release list and the partners cannot come from two publishes.
     */
    NestedWaitScope publishedNestedWait() {
        return this.nestedWaitScope;
    }

    boolean willReleaseNestedWaitKey(NestedWaitScope scope, ConcurrencyManager key) {
        if (scope == null || scope.releases == null || key == null) {
            return false;
        }
        for (int i = 0; i < scope.releases.size(); i++) {
            if (scope.releases.get(i) == key) {
                return true;
            }
        }
        return false;
    }

    /**
     * The published nested wait names {@code thread} only while that thread is the active
     * owner of an acquisition that is still open. Moving the same open id names the new
     * thread. After the id is gone, the original thread is not the owner.
     */
    boolean nestedWaitNamesKeyOwnedBy(Thread thread) {
        ArrayList<NestedWaitPartner> waiting = partners();
        if (waiting == null || thread == null) {
            return false;
        }
        for (int i = 0; i < waiting.size(); i++) {
            NestedWaitPartner partner = waiting.get(i);
            ConcurrencyManager named = partner.key;
            if (named == null) {
                continue;
            }
            if (partner.acquisitionId != 0) {
                if (named.holdsOpenAcquisition(partner.acquisitionId) && named.getActiveThread() == thread) {
                    return true;
                }
                continue;
            }
            if (named.isAcquired() && named.getActiveThread() == thread) {
                return true;
            }
        }
        return false;
    }

    /**
     * {@code other} is in this wait's chain, and the chain from {@code other} names a key {@code self} owns.
     */
    boolean mutualWaitWith(Thread self, Thread other) {
        if (self == null || other == null || self == other) {
            return false;
        }
        Map<Thread, Thread> seen = new IdentityHashMap<Thread, Thread>();
        seen.put(self, self);
        if (!waitChainNamesKeyOwnedBy(other, self, seen)) {
            return false;
        }
        Map<Thread, Thread> reached = new IdentityHashMap<Thread, Thread>();
        ArrayList<NestedWaitPartner> waiting = partners();
        if (waiting == null) {
            return false;
        }
        for (int i = 0; i < waiting.size(); i++) {
            if (reachesThread(ownerOf(waiting.get(i)), other, reached)) {
                return true;
            }
        }
        return false;
    }

    private boolean reachesThread(Thread from, Thread target, Map<Thread, Thread> seen) {
        if (from == null || seen.containsKey(from)) {
            return false;
        }
        if (from == target) {
            return true;
        }
        seen.put(from, target);
        DeferredLockManager manager = ConcurrencyManager.getDeferredLockManager(from);
        if (manager == null || !manager.isInsideDeferredRelease(from)) {
            return false;
        }
        Thread[] next = manager.threadsThisWaitIsBlockedOn();
        for (int i = 0; i < next.length; i++) {
            if (reachesThread(next[i], target, seen)) {
                return true;
            }
        }
        return false;
    }

    /**
     * True when a deferred-release wait reached from this nested wait is blocked on a key
     * {@code self} owns. The other wait may sit behind a chain of builders. Each hop has to be
     * inside its own deferred-release wait. An outermost release is already thread-complete.
     */
    boolean hasMutualNestedWait(Thread self) {
        ArrayList<NestedWaitPartner> waiting = partners();
        if (waiting == null || self == null) {
            return false;
        }
        Map<Thread, Thread> seen = new IdentityHashMap<Thread, Thread>();
        seen.put(self, self);
        for (int i = 0; i < waiting.size(); i++) {
            if (waitChainNamesKeyOwnedBy(ownerOf(waiting.get(i)), self, seen)) {
                return true;
            }
        }
        return false;
    }

    /**
     * {@code from} is inside a deferred-release wait that names {@code target}, or that wait is
     * blocked on another such wait that does.
     */
    private boolean waitChainNamesKeyOwnedBy(Thread from, Thread target, Map<Thread, Thread> seen) {
        if (from == null || target == null || from == target || seen.containsKey(from)) {
            return false;
        }
        seen.put(from, from);
        DeferredLockManager manager = ConcurrencyManager.getDeferredLockManager(from);
        if (manager == null || !manager.isInsideDeferredRelease(from)) {
            return false;
        }
        if (manager.namesKeyOwnedBy(target)) {
            return true;
        }
        Thread[] blockedOn = manager.threadsThisWaitIsBlockedOn();
        for (int i = 0; i < blockedOn.length; i++) {
            Thread step = blockedOn[i];
            if (step == target || waitChainNamesKeyOwnedBy(step, target, seen)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Outermost release marks the manager complete before it adds itself to the waiting set.
     * A nested release is not complete, so only the waiting set counts.
     */
    private boolean isInsideDeferredRelease(Thread thread) {
        return isThreadComplete || ConcurrencyManager.isWaitingToReleaseDeferred(thread);
    }

    /**
     * The thread that still owns this partner's open acquisition. A released id names nobody.
     * An open id names only {@code getActiveThread}, including after that hold moves.
     */
    private static Thread ownerOf(NestedWaitPartner partner) {
        if (partner == null) {
            return null;
        }
        ConcurrencyManager named = partner.key;
        if (named == null) {
            return null;
        }
        if (partner.acquisitionId != 0) {
            if (!named.holdsOpenAcquisition(partner.acquisitionId)) {
                return null;
            }
            return named.getActiveThread();
        }
        if (named.isAcquired()) {
            return named.getActiveThread();
        }
        return null;
    }

    /**
     * Threads that own a key this wait walks. The filter matches the deferred-lock walk:
     * a nested wait skips a key it will release, and still follows an acquired key it will not.
     */
    Thread[] threadsThisWaitIsBlockedOn() {
        ArrayList<Thread> found = new ArrayList<Thread>();
        ArrayList<NestedWaitPartner> waiting = partners();
        if (waiting != null) {
            for (int i = 0; i < waiting.size(); i++) {
                Thread owner = ownerOf(waiting.get(i));
                if (owner != null) {
                    found.add(owner);
                }
            }
        }
        Vector<ConcurrencyManager> deferred = getDeferredLocks();
        if (deferred != null) {
            ConcurrencyManager[] snapshot = deferred.toArray(new ConcurrencyManager[0]);
            for (int i = 0; i < snapshot.length; i++) {
                ConcurrencyManager key = snapshot[i];
                if (key == null) {
                    continue;
                }
                if (waiting != null && !isNestedDependency(key)
                        && (!key.isAcquired() || willReleaseNestedWaitKey(key))) {
                    continue;
                }
                if (key.isAcquired() && key.getActiveThread() != null) {
                    found.add(key.getActiveThread());
                }
            }
        }
        return found.toArray(new Thread[found.size()]);
    }

    /**
     * A published nested wait names {@code thread}, or this is an outermost release whose
     * deferred locks include a key {@code thread} still holds.
     */
    boolean namesKeyOwnedBy(Thread thread) {
        if (nestedWaitNamesKeyOwnedBy(thread)) {
            return true;
        }
        if (partners() != null || thread == null) {
            return false;
        }
        Vector<ConcurrencyManager> deferred = getDeferredLocks();
        if (deferred == null) {
            return false;
        }
        ConcurrencyManager[] snapshot = deferred.toArray(new ConcurrencyManager[0]);
        for (int i = 0; i < snapshot.length; i++) {
            ConcurrencyManager key = snapshot[i];
            if (key != null && key.isAcquired() && key.getActiveThread() == thread) {
                return true;
            }
        }
        return false;
    }

    /**
     * True when a partner was recorded for {@code key} and that hold is gone.
     * Moving the same acquisition to another thread is not a new acquire.
     */
    public boolean nestedWaitOwnerWasReplaced(ConcurrencyManager key) {
        ArrayList<NestedWaitPartner> waiting = partners();
        if (waiting == null || key == null) {
            return false;
        }
        Thread owner = key.isAcquired() ? key.getActiveThread() : null;
        for (int i = 0; i < waiting.size(); i++) {
            NestedWaitPartner partner = waiting.get(i);
            if (partner.key == key) {
                if (partner.acquisitionId != 0 && key.holdsOpenAcquisition(partner.acquisitionId)) {
                    return false;
                }
                return partner.ownerAtStart != owner;
            }
        }
        return false;
    }

    /**
     * Marks {@code key} so {@link #nestedWaitPartnersObserved()} can return.
     */
    public void markNestedWaitSatisfied(ConcurrencyManager key) {
        ArrayList<NestedWaitPartner> waiting = partners();
        if (waiting == null || key == null) {
            return;
        }
        for (int i = 0; i < waiting.size(); i++) {
            NestedWaitPartner partner = waiting.get(i);
            if (partner.key == key) {
                partner.observed = true;
            }
        }
    }

    /**
     * Keys this nested wait is blocked on. A snapshot, so the caller can walk without the list monitor.
     */
    public ConcurrencyManager[] nestedDependencySnapshot() {
        return nestedDependencySnapshot(this.nestedWaitScope);
    }

    ConcurrencyManager[] nestedDependencySnapshot(NestedWaitScope scope) {
        if (scope == null || scope.partners == null || scope.partners.isEmpty()) {
            return new ConcurrencyManager[0];
        }
        ConcurrencyManager[] snapshot = new ConcurrencyManager[scope.partners.size()];
        for (int i = 0; i < scope.partners.size(); i++) {
            snapshot[i] = scope.partners.get(i).key;
        }
        return snapshot;
    }

    /**
     * Drop the deferred entry and the completed note this merge added.
     * A later or earlier entry for the same key belongs to another scope.
     */
    public void removeRecordedPair(Object deferredEntry, Object completedNote) {
        removeSlot(getDeferredLocks(), this.deferredSlots, deferredEntry);
        removeSlot(this.completedDeferredLocks, this.completedSlots, completedNote);
    }

    public boolean holdsDeferredEntry(Object deferredEntry) {
        return indexOfIdentity(this.deferredSlots, deferredEntry) >= 0;
    }

    private static void removeSlot(List<ConcurrencyManager> keys, ArrayList<Object> slots, Object slot) {
        int index = indexOfIdentity(slots, slot);
        if (index < 0 || index >= keys.size()) {
            return;
        }
        keys.remove(index);
        slots.remove(index);
    }

    private static int indexOfIdentity(List<Object> slots, Object slot) {
        if (slot == null) {
            return -1;
        }
        for (int i = 0; i < slots.size(); i++) {
            if (slots.get(i) == slot) {
                return i;
            }
        }
        return -1;
    }

    public void clearNestedWaitDependencies() {
        this.nestedWaitScope = null;
    }

    private ArrayList<NestedWaitPartner> partners() {
        NestedWaitScope scope = this.nestedWaitScope;
        return scope == null ? null : scope.partners;
    }

    /**
     * Write acquire id on the newest pair for {@code key} that this thread did not stack on a hold it already had.
     * Zero when that pair is a deferred branch or will be popped by the matching release.
     */
    public int newestUnstackedWriteId(ConcurrencyManager key) {
        if (key == null || this.pairedAcquires.isEmpty()) {
            return 0;
        }
        PairedDeferredAcquire paired = this.pairedAcquires.peekFirst();
        if (paired.stackedOnExistingOwner || paired.ownerAcquisitionId == 0 || paired.key != key) {
            return 0;
        }
        return paired.ownerAcquisitionId;
    }

    static final class NestedWaitScope {
        final ArrayList<NestedWaitPartner> partners;
        final ArrayList<ConcurrencyManager> releases;

        NestedWaitScope(ArrayList<NestedWaitPartner> partners, ArrayList<ConcurrencyManager> releases) {
            this.partners = partners;
            this.releases = releases;
        }
    }

    private static final class NestedWaitPartner {
        final ConcurrencyManager key;
        final Thread ownerAtStart;
        final int acquisitionId;
        volatile boolean observed;

        NestedWaitPartner(ConcurrencyManager key, Thread ownerAtStart, int acquisitionId) {
            this.key = key;
            this.ownerAtStart = ownerAtStart;
            this.acquisitionId = acquisitionId;
        }
    }

    /**
     * Remember one acquireDeferredLock so the matching releaseDeferredLock can undo that call only.
     * {@code ownerAcquisitionId} is 0 on the deferred branch.
     * {@code stackedOnExistingOwner} is true only when this thread already held the write lock.
     */
    public void pushPairedAcquire(ConcurrencyManager key, int ownerAcquisitionId, boolean stackedOnExistingOwner, Object deferredEntry) {
        this.pairedAcquires.addFirst(new PairedDeferredAcquire(key, ownerAcquisitionId, stackedOnExistingOwner, deferredEntry));
    }

    /**
     * The nested release appended this deferred entry and this completed note.
     */
    public void rememberFinishedPair(ConcurrencyManager key, Object deferredEntry, Object completedNote) {
        this.pendingFinishedPair = new DeferredPairSlot(key, deferredEntry, completedNote);
    }

    /**
     * The pair {@link #rememberFinishedPair} stored, or null. Clears it either way.
     */
    public DeferredPairSlot takeFinishedPair() {
        DeferredPairSlot slot = this.pendingFinishedPair;
        this.pendingFinishedPair = null;
        return slot;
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
    public Object noteCompletedDeferredLock(ConcurrencyManager key) {
        return noteCompletedDeferredLock(key, null);
    }

    /**
     * {@code deferredSlot} is the token from {@link #addDeferredLock}. Removal uses that slot,
     * not the first deferred entry with the same key.
     */
    public Object noteCompletedDeferredLock(ConcurrencyManager key, Object deferredSlot) {
        if (key == null) {
            return null;
        }
        this.completedDeferredLocks.add(key);
        Object slot = new Object();
        this.completedSlots.add(slot);
        this.completedDeferredSlots.add(deferredSlot);
        return slot;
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
            Object deferredSlot = i < this.completedDeferredSlots.size() ? this.completedDeferredSlots.get(i) : null;
            if (deferredSlot != null) {
                removeSlot(getDeferredLocks(), this.deferredSlots, deferredSlot);
            }
        }
        if (alreadyNoted == 0) {
            this.completedDeferredLocks.clear();
            this.completedSlots.clear();
            this.completedDeferredSlots.clear();
        } else {
            this.completedDeferredLocks.subList(alreadyNoted, size).clear();
            if (alreadyNoted < this.completedSlots.size()) {
                int end = Math.min(size, this.completedSlots.size());
                this.completedSlots.subList(alreadyNoted, end).clear();
            }
            if (alreadyNoted < this.completedDeferredSlots.size()) {
                int end = Math.min(size, this.completedDeferredSlots.size());
                this.completedDeferredSlots.subList(alreadyNoted, end).clear();
            }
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
        /** Token from {@link #addDeferredLock}, or null when this pair took a write acquire. */
        final Object deferredEntry;

        PairedDeferredAcquire(ConcurrencyManager key, int ownerAcquisitionId, boolean stackedOnExistingOwner, Object deferredEntry) {
            this.key = key;
            this.ownerAcquisitionId = ownerAcquisitionId;
            this.stackedOnExistingOwner = stackedOnExistingOwner;
            this.deferredEntry = deferredEntry;
        }
    }

    /**
     * The deferred-vector slot and the completed note one nested release appended.
     */
    public static final class DeferredPairSlot {
        public final ConcurrencyManager key;
        public final Object deferredEntry;
        public final Object completedNote;

        DeferredPairSlot(ConcurrencyManager key, Object deferredEntry, Object completedNote) {
            this.key = key;
            this.deferredEntry = deferredEntry;
            this.completedNote = completedNote;
        }
    }
}
