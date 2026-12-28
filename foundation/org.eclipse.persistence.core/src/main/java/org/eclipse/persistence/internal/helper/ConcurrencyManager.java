/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation.
 * Copyright (c) 1998, 2025 Oracle and/or its affiliates. All rights reserved.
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

import java.io.Serializable;
import java.io.StringWriter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.Vector;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;

import org.eclipse.persistence.config.SystemProperties;
import org.eclipse.persistence.exceptions.ConcurrencyException;
import org.eclipse.persistence.internal.identitymaps.CacheKey;
import org.eclipse.persistence.internal.identitymaps.IdentityMap;
import org.eclipse.persistence.internal.localization.ToStringLocalization;
import org.eclipse.persistence.internal.localization.TraceLocalization;
import org.eclipse.persistence.internal.security.PrivilegedAccessHelper;
import org.eclipse.persistence.logging.AbstractSessionLog;
import org.eclipse.persistence.logging.SessionLog;

/**
 * INTERNAL:
 * <p>
 * <b>Purpose</b>: To maintain concurrency for a particular task.
 * It is a wrappers of a semaphore that allows recursive waits by a single thread.
 * <p>
 * <b>Responsibilities</b>:
 * <ul>
 * <li> Keep track of the active thread.
 * <li> Wait all other threads until the first thread is done.
 * <li> Maintain the depth of the active thread.
 * </ul>
 */
public class ConcurrencyManager implements Serializable {

    public static final Map<Thread, DeferredLockManager> DEFERRED_LOCK_MANAGERS = initializeDeferredLockManagers();
    // Used for logging in case of dead-lock detection. Unique instance id.
    private static final AtomicLong CONCURRENCY_MANAGER_ID = new AtomicLong(0);

    protected static boolean shouldTrackStack = PrivilegedAccessHelper.getSystemProperty(SystemProperties.RECORD_STACK_ON_LOCK) != null;

    protected AtomicInteger numberOfReaders;
    protected AtomicInteger depth;
    // Transient: a deserialized manager must not retire a live depth with a stale id.
    // Index 0 is the newest. Each entry names one acquire and the thread that pushed it.
    private transient ArrayList<OpenAcquisition> openAcquisitionIds;
    private transient int nextAcquisitionId;
    protected AtomicInteger numberOfWritersWaiting;
    protected volatile transient Thread activeThread;

    protected boolean lockedByMergeManager;

    /**
     * Write lock already dropped, but a nested build has not finished.
     * Readers wait until that deferred lock manager is thread-complete.
     */
    private volatile DeferredLockManager readGate;
    /** Gate to publish if the decrement running under {@code instanceLock} clears the depth. */
    private transient DeferredLockManager readGateIfThisDecrementEmpties;
    /**
     * This thread acquired a key whose failed build still had a read gate.
     * Cleared when that writer's depth returns to zero, together with the gate.
     */
    private transient boolean clearFailedReadGateOnRelease;
    protected Exception stack;

    // Extended logging info fields
    // Unique ID assigned each time when a new instance of a concurrency manager is created
    private final long concurrencyManagerId = CONCURRENCY_MANAGER_ID.incrementAndGet();
    // Creation date
    private final Date concurrencyManagerCreationDate = new Date();
    // In case if two threads are working on the exact same entity that leads to both threads wanting to release the same cache key
    // there is tracking each increment of number of readers and their release.
    private final AtomicLong totalNumberOfKeysAcquiredForReading = new AtomicLong(0);
    // Same as totalNumberOfKeysAcquiredForReading but incremented each time the cache key is suffering to release cache key.
    private final AtomicLong totalNumberOfKeysReleasedForReading = new AtomicLong(0);
     // Total number of times the cache key caused a blow up because it suffered a release of cache key when the counter
     // was set to 0. It should happen if an entity being shared by two threads.
    private final AtomicLong totalNumberOfKeysReleasedForReadingBlewUpExceptionDueToCacheKeyHavingReachedCounterZero = new AtomicLong(0);

    private final Lock instanceLock  = new ReentrantLock();
    private final Condition instanceLockCondition = instanceLock.newCondition();

    private static final Map<Thread, ConcurrencyManager> THREADS_TO_WAIT_ON_ACQUIRE_READ_LOCK = new ConcurrentHashMap<>();
    private static final Map<Thread, String> THREADS_TO_WAIT_ON_ACQUIRE_READ_LOCK_NAME_OF_METHOD_CREATING_TRACE = new ConcurrentHashMap<>();
    private static final Map<Thread, ConcurrencyManager> THREADS_TO_WAIT_ON_ACQUIRE = new ConcurrentHashMap<>();
    private static final Map<Thread, String> THREADS_TO_WAIT_ON_ACQUIRE_NAME_OF_METHOD_CREATING_TRACE = new ConcurrentHashMap<>();

    // Holds as a keys threads that needed to acquire one or more read locks on different cache keys.
    private static final Map<Thread, ReadLockManager> READ_LOCK_MANAGERS = new ConcurrentHashMap<>();
    private static final Set<Thread> THREADS_WAITING_TO_RELEASE_DEFERRED_LOCKS = ConcurrentHashMap.newKeySet();
    /**
     * Stack of {@link #release()} calls that must retire a named id. A callback can arm another key
     * before the outer release runs. The outer id has to still be there when that release continues.
     */
    private static final ThreadLocal<ArrayDeque<ArmedRelease>> ARMED_RELEASE = new ThreadLocal<ArrayDeque<ArmedRelease>>();
    private static final Map<Thread, String> THREADS_WAITING_TO_RELEASE_DEFERRED_LOCKS_BUILD_OBJECT_COMPLETE_GOES_NOWHERE = new ConcurrentHashMap<>();

    private static final String ACQUIRE_METHOD_NAME = ConcurrencyManager.class.getName() + ".acquire(...)";
    private static final String ACQUIRE_READ_LOCK_METHOD_NAME = ConcurrencyManager.class.getName() + ".acquireReadLock(...)";
    private static final String ACQUIRE_WITH_WAIT_METHOD_NAME = ConcurrencyManager.class.getName() + ".acquireWithWait(...)";
    private static final String ACQUIRE_DEFERRED_LOCK_METHOD_NAME = ConcurrencyManager.class.getName() + ".acquireDeferredLock(...)";

    /**
     * Initialize the newly allocated instance of this class.
     * Set the depth to zero.
     */
    public ConcurrencyManager() {
        this.depth  = new AtomicInteger(0);
        this.numberOfReaders = new AtomicInteger(0);
        this.numberOfWritersWaiting = new AtomicInteger(0);
    }

    /**
     * Wait for all threads except the active thread.
     * If the active thread just increment the depth.
     * This should be called before entering a critical section.
     */
    public void acquire() throws ConcurrencyException {
        this.acquire(false);
    }

    /**
     * Wait for all threads except the active thread.
     * If the active thread just increment the depth.
     * This should be called before entering a critical section.
     * called with true from the merge process, if true then the refresh will not refresh the object
     */
    public void acquire(boolean forMerge) throws ConcurrencyException {
        instanceLock.lock();
        try {
            //Flag the time when we start the while loop
            final long whileStartTimeMillis = System.currentTimeMillis();
            Thread currentThread = Thread.currentThread();
            DeferredLockManager lockManager = getDeferredLockManager(currentThread);
            ReadLockManager readLockManager = getReadLockManager(currentThread);

            // Waiting to acquire cache key will now start on the while loop
            // NOTE: this step bares no influence in acquiring or not acquiring locks
            // is just storing debug metadata that we can use when we detect the system is frozen in a dead lock
            final boolean currentThreadWillEnterTheWhileWait = this.activeThread != currentThread
                    && (writeBlockedByReadGate(currentThread) || this.activeThread != null || this.numberOfReaders.get() > 0);
            if (currentThreadWillEnterTheWhileWait) {
                putThreadAsWaitingToAcquireLockForWriting(currentThread, ACQUIRE_METHOD_NAME);
            }
            // A free key can still be hidden until the outer build is visible to readers.
            // The building thread is not blocked by its own gate. A failed build may let a later writer through.
            while (this.activeThread != Thread.currentThread()
                    && (writeBlockedByReadGate(Thread.currentThread()) || this.activeThread != null || this.numberOfReaders.get() > 0)) {
                // This must be in a while as multiple threads may be released, or another thread may rush the acquire after one is released.
                try {
                    this.numberOfWritersWaiting.incrementAndGet();
                    instanceLockCondition.await(ConcurrencyUtil.SINGLETON.getAcquireWaitTime(), TimeUnit.MILLISECONDS);
                    // A key hidden only by an incomplete gate is not a deadlock.
                    // Recheck after the wait so a gate that just opened is not reported stuck.
                    boolean othersHold = (this.activeThread != null && this.activeThread != Thread.currentThread())
                            || this.numberOfReaders.get() > 0;
                    if (othersHold) {
                        ConcurrencyUtil.SINGLETON.determineIfReleaseDeferredLockAppearsToBeDeadLocked(this, whileStartTimeMillis, lockManager, readLockManager, ConcurrencyUtil.SINGLETON.isAllowInterruptedExceptionFired());
                    }
                } catch (InterruptedException exception) {
                    // If the thread is interrupted we want to make sure we release all of the locks the thread was owning
                    releaseAllLocksAcquiredByThread(lockManager);
                    // Improve concurrency manager metadata
                    // Waiting to acquire cache key is is over
                    if (currentThreadWillEnterTheWhileWait) {
                        removeThreadNoLongerWaitingToAcquireLockForWriting(currentThread);
                    }
                    throw ConcurrencyException.waitWasInterrupted(exception.getMessage());
                } finally {
                    // Since above we increments the number of writers
                    // whether or not the thread is exploded by an interrupt
                    // we need to make sure we decrement the number of writer to not allow the code to be corrupted
                    this.numberOfWritersWaiting.decrementAndGet();
                }
            } // end of while loop
            // Waiting to acquire cahe key is is over
            if (currentThreadWillEnterTheWhileWait) {
                removeThreadNoLongerWaitingToAcquireLockForWriting(currentThread);
            }
            if (this.activeThread == null) {
                this.activeThread = Thread.currentThread();
                if (shouldTrackStack) {
                    this.stack = new Exception();
                }
            }
            this.lockedByMergeManager = forMerge;
            this.depth.incrementAndGet();
            insertNewestIdHoldingLock();
            rememberFailedReadGatePass(currentThread);
        } finally {
            instanceLock.unlock();
        }
    }

    /**
     * A later writer passed a failed build's gate. Readers stay out until this depth returns to zero.
     * The build's own manager is not that later writer.
     */
    private void rememberFailedReadGatePass(Thread caller) {
        DeferredLockManager gate = this.readGate;
        if (gate != null && gate.writerMayPassFailedBuild() && getDeferredLockManager(caller) != gate) {
            this.clearFailedReadGateOnRelease = true;
        }
    }

    /**
     * If the lock is not acquired already acquire it and return true.
     * If it has been acquired already return false
     * Added for CR 2317
     */
    public boolean acquireNoWait() throws ConcurrencyException {
        return acquireNoWait(false);
    }

    /**
     * If the lock is not acquired already acquire it and return true.
     * If it has been acquired already return false
     * Added for CR 2317
     * called with true from the merge process, if true then the refresh will not refresh the object
     */
    public boolean acquireNoWait(boolean forMerge) throws ConcurrencyException {
        instanceLock.lock();
        try {
            if (this.activeThread != Thread.currentThread() && writeBlockedByReadGate(Thread.currentThread())) {
                return false;
            }
            if ((this.activeThread == null && this.numberOfReaders.get() == 0) || (this.activeThread == Thread.currentThread())) {
                //if I own the lock increment depth
                acquire(forMerge);
                return true;
            } else {
                return false;
            }
        } finally {
            instanceLock.unlock();
        }
    }

    /**
     * If the lock is not acquired already acquire it and return true.
     * If it has been acquired already return false
     * Added for CR 2317
     * called with true from the merge process, if true then the refresh will not refresh the object
     */
    public boolean acquireWithWait(boolean forMerge, int wait) throws ConcurrencyException {
        instanceLock.lock();
        try {
            final Thread currentThread = Thread.currentThread();
            if (!writeBlockedByReadGate(currentThread)
                    && ((this.activeThread == null && this.numberOfReaders.get() == 0) || (this.activeThread == currentThread))) {
                // if I own the lock increment depth
                acquire(forMerge);
                return true;
            } else {
                try {
                    putThreadAsWaitingToAcquireLockForWriting(currentThread, ACQUIRE_WITH_WAIT_METHOD_NAME);
                    instanceLockCondition.await(wait, TimeUnit.MILLISECONDS);
                } catch (InterruptedException e) {
                    return false;
                } finally {
                    removeThreadNoLongerWaitingToAcquireLockForWriting(currentThread);
                }
                if (!writeBlockedByReadGate(currentThread)
                        && ((this.activeThread == null && this.numberOfReaders.get() == 0)
                        || (this.activeThread == currentThread))) {
                    acquire(forMerge);
                    return true;
                }
                return false;
            }
        } finally {
            instanceLock.unlock();
        }
    }

    /**
     * If the activeThread is not set, acquire it and return true.
     * If the activeThread is set, it has been acquired already, return false.
     * Added for Bug 5840635
     * Call with true from the merge process, if true then the refresh will not refresh the object.
     */
    public boolean acquireIfUnownedNoWait(boolean forMerge) throws ConcurrencyException {
        instanceLock.lock();
        try {
            // Only acquire lock if active thread is null. Do not check current thread.
            // A gated key is not free. A no-wait miss must not take the write lock.
            // A failed build that left the object in place still blocks readers and may let a writer through.
            if (writeBlockedByReadGate(Thread.currentThread())) {
                return false;
            }
            if (this.activeThread == null && this.numberOfReaders.get() == 0) {
                // if lock is unowned increment depth
                acquire(forMerge);
                return true;
            } else {
                return false;
            }
        } finally {
            instanceLock.unlock();
        }
    }

    /**
     * Add deferred lock into a hashtable to avoid deadlock
     */
    public void acquireDeferredLock() throws ConcurrencyException {
        Thread currentThread = Thread.currentThread();
        DeferredLockManager lockManager = getDeferredLockManager(currentThread);
        ReadLockManager readLockManager = getReadLockManager(currentThread);
        if (lockManager == null) {
            lockManager = new DeferredLockManager();
            putDeferredLock(currentThread, lockManager);
        }
        lockManager.incrementDepth();
        instanceLock.lock();
        try {
            final long whileStartTimeMillis = System.currentTimeMillis();
            final boolean currentThreadWillEnterTheWhileWait = this.numberOfReaders.get() != 0;
            if(currentThreadWillEnterTheWhileWait) {
                putThreadAsWaitingToAcquireLockForWriting(currentThread, ACQUIRE_DEFERRED_LOCK_METHOD_NAME); 
            }
            while (this.numberOfReaders.get() != 0) {
                // There are readers of this object, wait until they are done before determining if
                //there are any other writers.  If not we will wait on the readers for acquire.  If another
                //thread is also waiting on the acquire then a deadlock could occur.  See bug 3049635
                //We could release all active locks before releasing deferred but the object may not be finished building
                //we could make the readers get a hard lock, but then we would just build a deferred lock even though
                //the object is not being built.
                try {
                    this.numberOfWritersWaiting.incrementAndGet();
                    instanceLockCondition.await(ConcurrencyUtil.SINGLETON.getAcquireWaitTime(), TimeUnit.MILLISECONDS);
                    ConcurrencyUtil.SINGLETON.determineIfReleaseDeferredLockAppearsToBeDeadLocked(this, whileStartTimeMillis, lockManager, readLockManager, ConcurrencyUtil.SINGLETON.isAllowInterruptedExceptionFired());
                } catch (InterruptedException exception) {
                    // If the thread is interrupted we want to make sure we release all of the locks the thread was owning
                    releaseAllLocksAcquiredByThread(lockManager);
                    if (currentThreadWillEnterTheWhileWait) {
                        removeThreadNoLongerWaitingToAcquireLockForWriting(currentThread);
                    }
                    throw ConcurrencyException.waitWasInterrupted(exception.getMessage());
                } finally {
                    this.numberOfWritersWaiting.decrementAndGet();
                }
            }
            if (currentThreadWillEnterTheWhileWait) {
                removeThreadNoLongerWaitingToAcquireLockForWriting(currentThread);
            }
            boolean alreadyOwned = this.isAcquired() && (this.activeThread == currentThread);
            if (alreadyOwned || (!isAcquired())) {
                lockManager.addActiveLock(this);
                acquire();
                // This id belongs to the pair, not to a later getAcquiredLocks().add.
                // Only an id stacked on a key this thread already owned is popped by the nested release.
                int acquiredId = takeJustAcquiredId(this);
                lockManager.tagNewestUntagged(this, acquiredId);
                lockManager.pushPairedAcquire(this, acquiredId, alreadyOwned, null);
            } else {
                Object deferredEntry = lockManager.addDeferredLock(this);
                lockManager.pushPairedAcquire(this, 0, false, deferredEntry);
                if (AbstractSessionLog.getLog().shouldLog(SessionLog.FINER) && this instanceof CacheKey) {
                    AbstractSessionLog.getLog().log(SessionLog.FINER, SessionLog.CACHE, "acquiring_deferred_lock", ((CacheKey)this).getObject(), currentThread.getName());
                }
            }
        } finally {
            instanceLock.unlock();
        }
    }

    /**
     * Check the lock state. A read gate uses the reader rule until the build is visible
     * or the cache object is gone. That wait must not call {@link #acquire()}, which
     * would take the writer pass and hand the hidden object back. A writer with no
     * read gate still uses the deferred acquire and release.
     */
    public void checkDeferredLock() throws ConcurrencyException {
        boolean nested = Boolean.TRUE.equals(CHECK_DEFERRED_LOCK.get());
        CHECK_DEFERRED_LOCK.set(Boolean.TRUE);
        try {
            while (true) {
                instanceLock.lock();
                boolean readGateBlocks;
                boolean writerHolds;
                try {
                    Thread caller = Thread.currentThread();
                    readGateBlocks = readBlocked(caller);
                    writerHolds = this.activeThread != null && this.activeThread != caller;
                } finally {
                    instanceLock.unlock();
                }
                if (readGateBlocks) {
                    // An abandoned gate still hides the object until a later writer releases it.
                    // acquireReadLock refuses that wait. A cache lookup returns before calling this.
                    awaitReadGateClear(false);
                    continue;
                }
                if (!writerHolds) {
                    return;
                }
                acquireDeferredLock();
                releaseDeferredLock();
                // One acquire and release. Loop only when that wait stored a read gate.
                // A writer that still holds the key must not be acquired again here.
                if (!readGateHidesObject()) {
                    return;
                }
            }
        } finally {
            if (!nested) {
                CHECK_DEFERRED_LOCK.remove();
            }
        }
    }

    /**
     * True when a reader must not see the cache object yet. A null gate does not take {@code instanceLock}.
     */
    protected boolean readGateHidesObject() {
        if (this.readGate == null) {
            return false;
        }
        instanceLock.lock();
        try {
            return readBlocked(Thread.currentThread());
        } finally {
            instanceLock.unlock();
        }
    }

    /**
     * Wait until {@link #readBlocked(Thread)} is false. Does not take the write lock.
     * Caller does not hold {@code instanceLock}. A gate with no other writer is not a deadlock.
     */
    protected void awaitReadGateClear() throws ConcurrencyException {
        awaitReadGateClear(true);
    }

    /**
     * {@code refuseAbandoned} is false for {@link #checkDeferredLock()}, which must keep waiting
     * while the cached object is still hidden. Blocking acquire and checkReadLock refuse the wait.
     */
    protected void awaitReadGateClear(boolean refuseAbandoned) throws ConcurrencyException {
        instanceLock.lock();
        try {
            final Thread currentThread = Thread.currentThread();
            final long whileStartTimeMillis = System.currentTimeMillis();
            DeferredLockManager lockManager = getDeferredLockManager(currentThread);
            ReadLockManager readLockManager = getReadLockManager(currentThread);
            if (refuseAbandoned) {
                refuseAbandonedRead();
            }
            boolean waiting = readBlocked(currentThread);
            if (waiting) {
                putThreadAsWaitingToAcquireLockForReading(currentThread, ACQUIRE_READ_LOCK_METHOD_NAME);
            }
            try {
                while (readBlocked(Thread.currentThread())) {
                    if (refuseAbandoned) {
                        refuseAbandonedRead();
                    }
                    try {
                        instanceLockCondition.await(ConcurrencyUtil.SINGLETON.getAcquireWaitTime(), TimeUnit.MILLISECONDS);
                        if (this.activeThread != null && this.activeThread != Thread.currentThread()) {
                            ConcurrencyUtil.SINGLETON.determineIfReleaseDeferredLockAppearsToBeDeadLocked(this, whileStartTimeMillis, lockManager, readLockManager, ConcurrencyUtil.SINGLETON.isAllowInterruptedExceptionFired());
                        }
                    } catch (InterruptedException exception) {
                        releaseAllLocksAcquiredByThread(lockManager);
                        throw ConcurrencyException.waitWasInterrupted(exception.getMessage());
                    }
                }
            } finally {
                if (waiting) {
                    removeThreadNoLongerWaitingToAcquireLockForReading(currentThread);
                }
            }
        } finally {
            instanceLock.unlock();
        }
    }

    /**
     * Check the lock state, if locked, acquire and release a read lock.
     * This optimizes out the normal read-lock check if not locked.
     */
    public void checkReadLock() throws ConcurrencyException {
        // The thread that holds the write lock is repairing the value. It must not wait for its own release.
        // That return is only legal once the read gate no longer hides the object.
        Thread caller = Thread.currentThread();
        if (this.activeThread == caller && !readBlocked(caller)) {
            return;
        }
        // A removed manager must not return while the object is still hidden, and must not park.
        refuseAbandonedRead();
        instanceLock.lock();
        boolean blocked;
        try {
            blocked = readBlocked(Thread.currentThread())
                    || ((this.activeThread != null) && (this.activeThread != Thread.currentThread()));
        } finally {
            instanceLock.unlock();
        }
        if (!blocked) {
            return;
        }
        acquireReadLock();
        releaseReadLock();
    }

    /**
     * Wait on any writer.
     * Allow concurrent reads.
     */
    public void acquireReadLock() throws ConcurrencyException {
        instanceLock.lock();
        try {
            final Thread currentThread = Thread.currentThread();
            final long whileStartTimeMillis = System.currentTimeMillis();
            DeferredLockManager lockManager = getDeferredLockManager(currentThread);
            ReadLockManager readLockManager = getReadLockManager(currentThread);
            final boolean currentThreadWillEnterTheWhileWait = readBlocked(currentThread)
                    || ((this.activeThread != null) && (this.activeThread != currentThread));
            if (currentThreadWillEnterTheWhileWait) {
                putThreadAsWaitingToAcquireLockForReading(currentThread, ACQUIRE_READ_LOCK_METHOD_NAME);
            }
            // Cannot check for starving writers as will lead to deadlocks.
            // readBlocked is false for the deferred manager that owns the gate, so the building thread is not stuck.
            try {
            while (readBlocked(Thread.currentThread())
                    || ((this.activeThread != null) && (this.activeThread != Thread.currentThread()))) {
                // A removed manager signals this wait without clearing the gate. Refuse it
                // on every pass, including the one after a wake, so the reader does not park.
                refuseAbandonedRead();
                try {
                    instanceLockCondition.await(ConcurrencyUtil.SINGLETON.getAcquireWaitTime(), TimeUnit.MILLISECONDS);
                    // A reader blocked only by the gate waits for the build, not for a writer.
                    // Recheck before the deadlock timer. A gate that is still incomplete, or that
                    // just opened, must not throw.
                    if (this.activeThread != null && this.activeThread != Thread.currentThread()) {
                        ConcurrencyUtil.SINGLETON.determineIfReleaseDeferredLockAppearsToBeDeadLocked(this, whileStartTimeMillis, lockManager, readLockManager, ConcurrencyUtil.SINGLETON.isAllowInterruptedExceptionFired());
                    }
                } catch (InterruptedException exception) {
                    releaseAllLocksAcquiredByThread(lockManager);
                    throw ConcurrencyException.waitWasInterrupted(exception.getMessage());
                }
            }
            } finally {
                if (currentThreadWillEnterTheWhileWait) {
                    removeThreadNoLongerWaitingToAcquireLockForReading(currentThread);
                }
            }
            try {
                addReadLockToReadLockManager();
            } finally {
                this.numberOfReaders.incrementAndGet();
                this.totalNumberOfKeysAcquiredForReading.incrementAndGet();
            }
        } finally {
            instanceLock.unlock();
        }
    }

    /**
     * If this is acquired return false otherwise acquire readlock and return true
     */
    public boolean acquireReadLockNoWait() {
        instanceLock.lock();
        try {
            if (readBlocked(Thread.currentThread())) {
                return false;
            }
            if ((this.activeThread == null) || (this.activeThread == Thread.currentThread())) {
                acquireReadLock();
                return true;
            } else {
                return false;
            }
        } finally {
            instanceLock.unlock();
        }
    }

    /**
     * Return the active thread.
     */
    public Thread getActiveThread() {
        return activeThread;
    }

    /**
     * Return the deferred lock manager from the thread
     */
    public static DeferredLockManager getDeferredLockManager(Thread thread) {
        if (thread == null) {
            return null;
        }
        return getDeferredLockManagers().get(thread);
    }

    /**
     * Return the deferred lock manager hashtable (thread - DeferredLockManager).
     */
    protected static Map<Thread, DeferredLockManager> getDeferredLockManagers() {
        return DEFERRED_LOCK_MANAGERS;
    }

    /**
     * Return snapshot of the deferred lock manager hashtable (thread - DeferredLockManager).
     */
    protected static Map<Thread, DeferredLockManager> getDeferredLockManagersSnapshot() {
        return Map.copyOf(DEFERRED_LOCK_MANAGERS);
    }

    /**
     * Init the deferred lock managers (thread - DeferredLockManager).
     */
    protected static Map<Thread, DeferredLockManager> initializeDeferredLockManagers() {
        return new ConcurrentHashMap<>();
    }

    /**
     * Return the current depth of the active thread.
     */
    public int getDepth() {
        return depth.get();
    }

    /**
     * Number of writer that want the lock.
     * This is used to ensure that a writer is not starved.
     */
    public int getNumberOfReaders() {
        return numberOfReaders.get();
    }

    /**
     * Number of writers that want the lock.
     * This is used to ensure that a writer is not starved.
     */
    public int getNumberOfWritersWaiting() {
        return numberOfWritersWaiting.get();
    }

    /**
     * Return if a thread has acquire this manager.
     */
    public boolean isAcquired() {
        return depth.get() > 0;
    }

    /**
     * INTERNAL:
     * Used byt the refresh process to determine if this concurrency manager is locked by
     * the merge process.  If it is then the refresh should not refresh the object
     */
    public boolean isLockedByMergeManager() {
        return this.lockedByMergeManager;
    }

    /**
     * The write lock is gone, but {@code manager} has not finished the outer build.
     * A reader on another thread does not see the object yet.
     */
    public void gateReadsUntilComplete(DeferredLockManager manager) {
        if (manager != null && !manager.isBuildVisibleToReaders()) {
            this.readGate = manager;
            manager.watchGatedKey(this);
        }
    }

    /**
     * A concurrency manager that is not a cache key has no cache object to hide.
     */
    protected boolean holdsCacheObject() {
        return false;
    }

    /**
     * This thread pushed a write id that is still open. Isolated acquires do not set {@link #activeThread}.
     */
    protected boolean currentThreadOwnsOpenAcquisition() {
        if (this.activeThread == Thread.currentThread()) {
            return true;
        }
        instanceLock.lock();
        try {
            if (this.openAcquisitionIds == null) {
                return false;
            }
            Thread current = Thread.currentThread();
            for (int i = 0; i < this.openAcquisitionIds.size(); i++) {
                if (this.openAcquisitionIds.get(i).owner == current) {
                    return true;
                }
            }
            return false;
        } finally {
            instanceLock.unlock();
        }
    }

    /**
     * The read gate belongs to a failed build whose manager is no longer on any thread.
     * A blocking read must not wait for a writer that will not arrive. No-wait still sees the gate.
     */
    public boolean abandonedFailedReadGate() {
        DeferredLockManager gate = this.readGate;
        if (gate == null || gate.isBuildVisibleToReaders() || !gate.writerMayPassFailedBuild()
                || !gate.wasRemovedFromThread() || !holdsCacheObject()) {
            return false;
        }
        return true;
    }

    /**
     * The failed build's manager is gone, so nobody will open this gate.
     * Throw instead of returning the cached object or waiting for a writer.
     */
    protected void refuseAbandonedRead() {
        if (readBlocked(Thread.currentThread()) && abandonedFailedReadGate()) {
            throw new AbandonedReadGateException();
        }
    }

    /**
     * A blocking lookup hit a failed build whose manager is no longer on a thread.
     * Callers that already read {@link CacheKey#getObject()} must drop that reference.
     */
    public static final class AbandonedReadGateException extends RuntimeException {
        private static final long serialVersionUID = 1L;

        AbandonedReadGateException() {
        }
    }

    /**
     * Wake a reader parked in {@link #awaitReadGateClear()} without clearing the gate.
     */
    void wakeReadGate() {
        instanceLock.lock();
        try {
            instanceLockCondition.signalAll();
        } finally {
            instanceLock.unlock();
        }
    }

    private boolean readBlocked(Thread caller) {
        DeferredLockManager gate = this.readGate;
        if (gate == null) {
            return false;
        }
        // The deferred-lock walk flag is not enough. Readers pass when the build is finished,
        // or when this key no longer has the object that build was hiding.
        if (gate.isBuildVisibleToReaders() || !holdsCacheObject()) {
            this.readGate = null;
            return false;
        }
        return getDeferredLockManager(caller) != gate;
    }

    /**
     * Readers stay out while a failed build's object is still cached. A later writer may take the key.
     * {@link #checkDeferredLock()} stays on the reader rule and does not use that writer pass.
     */
    private boolean writeBlockedByReadGate(Thread caller) {
        if (!readBlocked(caller)) {
            return false;
        }
        if (Boolean.TRUE.equals(CHECK_DEFERRED_LOCK.get())) {
            return true;
        }
        DeferredLockManager gate = this.readGate;
        return gate == null || !gate.writerMayPassFailedBuild();
    }

    /**
     * Check if the deferred locks of a thread are all released.
     * Should write dead lock diagnostic information into the {@link #THREADS_WAITING_TO_RELEASE_DEFERRED_LOCKS_BUILD_OBJECT_COMPLETE_GOES_NOWHERE}.
     * <br>
     * @param thread
     *            the current thread to be explored. It starts by being the thread that it is stuck but then it evolves
     *            to be other that have acquired locks our main thread was needing but whcich themslves are stuck...
     *            threads in the deffered lock chain that are going nowhere themselves.
     * @param recursiveSet
     *            this prevents the algorithm going into an infinite loop of expanding the same thread more than once.
     * @param parentChainOfThreads
     *            this starts by being a basket containing the current thread, but each time we go deeper it evolves to
     *            contain the thread we will explore next.
     * @return true if object is complete
     */
    public static boolean isBuildObjectOnThreadComplete(Thread thread, Map<Thread, Thread> recursiveSet, List<Thread> parentChainOfThreads, boolean deadLockDiagnostic) {
        return isBuildObjectOnThreadComplete(thread, thread, recursiveSet, parentChainOfThreads, deadLockDiagnostic);
    }

    /**
     * {@code root} is the waiter that started this check. A nested wait releases only the keys it
     * acquired, so an outer hold stays a blocker for every other builder.
     */
    private static boolean isBuildObjectOnThreadComplete(Thread thread, Thread root, Map<Thread, Thread> recursiveSet,
            List<Thread> parentChainOfThreads, boolean deadLockDiagnostic) {
        if (thread == null) {
            return true;
        }
        if (recursiveSet.containsKey(thread)) {
            return true;
        }
        recursiveSet.put(thread, thread);

        DeferredLockManager lockManager = getDeferredLockManager(thread);
        if (lockManager == null) {
            return true;
        }

        Vector<ConcurrencyManager> deferredLocks = lockManager.getDeferredLocks();
        // Copy first. removeCompletedDeferredLocksAfter can mutate the vector while another
        // builder is in this walk, and the walk must not hold the vector monitor across a wait.
        ConcurrencyManager[] snapshot = deferredLocks.toArray(new ConcurrencyManager[0]);
        for (int i = 0; i < snapshot.length; i++) {
            ConcurrencyManager deferedLock = snapshot[i];
            if (deferedLock == null) {
                continue;
            }
            if (lockManager.defersOnlyNestedDependencies() && !lockManager.isNestedDependency(deferedLock)
                    && (!deferedLock.isAcquired() || lockManager.willReleaseNestedWaitKey(deferedLock))) {
                continue;
            }
            if (!deferredKeySatisfied(deferedLock, root, thread, recursiveSet, parentChainOfThreads, deadLockDiagnostic)) {
                return false;
            }
        }
        if (parentChainOfThreads != null && parentChainOfThreads.size() == 1) {
            clearJustificationWhyMethodIsBuildingObjectCompleteReturnsFalse();
        }
        return true;
    }

    /**
     * True when {@code key} no longer blocks {@code root}. The owner captured when a nested wait
     * started is the dependency. A later acquirer of that key is not.
     */
    private static boolean deferredKeySatisfied(ConcurrencyManager key, Thread root, Thread scanning,
            Map<Thread, Thread> recursiveSet, List<Thread> parentChain, boolean diagnostic) {
        if (key == null || !key.isAcquired()) {
            return true;
        }
        Thread owner = key.getActiveThread();
        if (owner == null) {
            return true;
        }
        if (waitRecordedReplacement(root, key) || waitRecordedReplacement(scanning, key)
                || waitRecordedReplacement(Thread.currentThread(), key)) {
            return true;
        }
        DeferredLockManager ownerManager = getDeferredLockManager(owner);
        // One publish for the release decision and the partner walk. A later publish must not mix in.
        DeferredLockManager.NestedWaitScope scope = ownerManager == null ? null : ownerManager.publishedNestedWait();
        boolean willRelease = ownerManager != null && ownerManager.willReleaseNestedWaitKey(scope, key);
        if (owner == root || owner == scanning) {
            // A hold this wait will drop is not a self-wait. An outer hold stays a blocker for every other builder.
            if (willRelease) {
                return true;
            }
            if (owner == Thread.currentThread()) {
                DeferredLockManager mine = getDeferredLockManager(owner);
                // Owning the key is not itself a cycle. A nested release records one only
                // when another deferred-release wait, possibly through a chain of builders,
                // is blocked on a key this thread owns. An outermost release is already
                // thread-complete and still has to return so the two builders can finish.
                if (scanning != owner && mine != null && !mine.isThreadComplete()) {
                    if (mine.hasMutualNestedWait(owner)) {
                        noteReleaseWaitCycle();
                        return true;
                    }
                    return false;
                }
                return true;
            }
            explainBuildStuck(diagnostic, parentChain, key, owner, ownerManager != null);
            return false;
        }
        if (recursiveSet.containsKey(owner)) {
            if (ownerManager != null && (ownerManager.isThreadComplete() || willRelease)) {
                return true;
            }
            explainBuildStuck(diagnostic, parentChain, key, owner, ownerManager != null);
            return false;
        }
        if (ownerManager == null) {
            explainBuildStuck(diagnostic, parentChain, key, owner, false);
            return false;
        }
        if (ownerManager.isThreadComplete()) {
            return isBuildObjectOnThreadComplete(owner, root, recursiveSet, extendDiagnosticChain(diagnostic, parentChain, owner), diagnostic);
        }
        if (willRelease) {
            recursiveSet.put(owner, owner);
            boolean satisfied = nestedWaitSatisfied(ownerManager, scope, root, owner, key, recursiveSet,
                    extendDiagnosticChain(diagnostic, parentChain, owner), diagnostic);
            if (!satisfied) {
                recursiveSet.remove(owner);
            }
            return satisfied;
        }
        // Two nested releases can each hold the key the other is waiting on.
        // Each has to return so its enclosing scope can finish. Membership in the
        // global waiting set is not enough: an unrelated nested wait must not
        // complete this one. An outermost release has already marked itself complete
        // and must keep waiting.
        DeferredLockManager rootManager = getDeferredLockManager(root);
        if (rootManager != null && !rootManager.isThreadComplete() && waitsNameEachOthersKeys(root, owner)) {
            noteReleaseWaitCycle();
            return true;
        }
        explainBuildStuck(diagnostic, parentChain, key, owner, true);
        return false;
    }

    /**
     * True when each nested wait is blocked on a key the other thread owns.
     * The other wait may sit behind a chain of builders. An outermost manager is
     * already thread-complete and does not count. Co-membership in the waiting set is not enough.
     */
    private static boolean waitsNameEachOthersKeys(Thread left, Thread right) {
        if (left == null || right == null || left == right) {
            return false;
        }
        DeferredLockManager leftManager = getDeferredLockManager(left);
        DeferredLockManager rightManager = getDeferredLockManager(right);
        if (leftManager == null || rightManager == null) {
            return false;
        }
        if (leftManager.isThreadComplete() || rightManager.isThreadComplete()) {
            return false;
        }
        if (!isWaitingToReleaseDeferred(left) || !isWaitingToReleaseDeferred(right)) {
            return false;
        }
        return leftManager.mutualWaitWith(left, right);
    }

    static boolean isWaitingToReleaseDeferred(Thread thread) {
        return thread != null && THREADS_WAITING_TO_RELEASE_DEFERRED_LOCKS.contains(thread);
    }

    private static boolean waitRecordedReplacement(Thread waiter, ConcurrencyManager key) {
        if (waiter == null) {
            return false;
        }
        DeferredLockManager manager = getDeferredLockManager(waiter);
        return manager != null && manager.nestedWaitOwnerWasReplaced(key);
    }

    private static boolean nestedWaitSatisfied(DeferredLockManager ownerManager, DeferredLockManager.NestedWaitScope scope,
            Thread root, Thread owner, ConcurrencyManager heldKey, Map<Thread, Thread> recursiveSet, List<Thread> parentChain,
            boolean diagnostic) {
        ConcurrencyManager[] dependencies = ownerManager.nestedDependencySnapshot(scope);
        if (dependencies.length == 0) {
            // The partner list was cleared while this thread still holds the key that wait published.
            if (heldKey != null && heldKey.isAcquired() && heldKey.getActiveThread() == owner) {
                return false;
            }
            return true;
        }
        for (int i = 0; i < dependencies.length; i++) {
            if (!deferredKeySatisfied(dependencies[i], root, owner, recursiveSet, parentChain, diagnostic)) {
                return false;
            }
        }
        return true;
    }

    private static List<Thread> extendDiagnosticChain(boolean diagnostic, List<Thread> parentChain, Thread owner) {
        if (!diagnostic) {
            return null;
        }
        List<Thread> nextChain = (parentChain == null) ? new ArrayList<Thread>() : new ArrayList<Thread>(parentChain);
        nextChain.add(owner);
        return nextChain;
    }

    private static void explainBuildStuck(boolean diagnostic, List<Thread> parentChain, ConcurrencyManager key,
            Thread owner, boolean hasLockManager) {
        if (diagnostic && parentChain != null) {
            StringBuilder justification = new StringBuilder();
            enrichStringBuildingExplainWhyThreadIsStuckInIsBuildObjectOnThreadComplete(parentChain, key, owner, hasLockManager, justification);
            setJustificationWhyMethodIsBuildingObjectCompleteReturnsFalse(justification.toString());
        }
    }

    /**
     * When the recursive algorithm decides to return false it is because it is confronted with a cache key that had to
     * be deferred. And the cache key is either being owned by a thread that did not flage itsef as being finished and
     * waiting in the wait for deferred locks. Or the thread that ows the cache key is not playing nice - and not using
     * deferred locks - so it has acquire the cache key, it is going about its business (e.g. committing a transaction
     * or perhaps doing object building. Normally, but not always, in object building threads do have a lock manager,
     * but sometimes not when they agressive acquire lock policy. )
     *
     * @param chainOfThreadsExpandedInRecursion
     *            This the chaing threads that were expanded as we went down with the recursion
     * @param finalDeferredLockCausingTrouble
     *            this is a lock that was deferred either by current thread or by a thread that is also itself waiting
     *            around . This lock is what is causing us ultimately to return FALSE, because the lock is still ACUIRED
     *            so not yet free. And the thread that owns it is also still not finished yet.
     *
     * @param activeThreadOnDeferredLock
     *            this is the thread that was spotted as owning/being actively owning the the deferred lock. So we can
     *            consider this thread as being the ultimate cause of why the current thread and perhaps a hole chaing
     *            of related threads are not evolving. But certainly the current thread.
     * @param hasDeferredLockManager
     *            Some threads have deferred lock managers some not. Not clear when they do. But threads doing object
     *            building typically end up creating a deferred lock manager when they find themselves unable to acquire
     *            an object and need to defer on the cache key.
     * @param justification
     *            this is what we want to populate it will allow us to build a trace to explain why the thread on the
     *            wait for deferred lock is going nowhere. This trace will be quite important to help us interpret the
     *            massive dumps since it is quite typical to find threads in this state.
     *
     */
    public static void enrichStringBuildingExplainWhyThreadIsStuckInIsBuildObjectOnThreadComplete(
            List<Thread> chainOfThreadsExpandedInRecursion,
            ConcurrencyManager finalDeferredLockCausingTrouble,
            Thread activeThreadOnDeferredLock,
            boolean hasDeferredLockManager,
            StringBuilder justification) {
        // (a) summarize the threads navigated via deferred locks
        int currentThreadNumber = 0;
        for (Thread currentExpandedThread : chainOfThreadsExpandedInRecursion) {
            currentThreadNumber++;
            justification.append(TraceLocalization.buildMessage("concurrency_manager_build_object_thread_complete_1", new Object[] {currentThreadNumber, currentExpandedThread.getName()}));
        }
        justification.append(TraceLocalization.buildMessage("concurrency_manager_build_object_thread_complete_2"));
        // (b) Described the cache key blocking us from finishing the oject building
        String cacheKeyStr = ConcurrencyUtil.SINGLETON.createToStringExplainingOwnedCacheKey(finalDeferredLockCausingTrouble);
        justification.append(TraceLocalization.buildMessage("concurrency_manager_build_object_thread_complete_3", new Object[] {cacheKeyStr}));
        // (c) Describe the thread that has acquired the cache key and is not done yet
        justification.append(TraceLocalization.buildMessage("concurrency_manager_build_object_thread_complete_4", new Object[] {activeThreadOnDeferredLock, hasDeferredLockManager}));
    }

    /**
     * Return if this manager is within a nested acquire.
     */
    public boolean isNested() {
        return depth.get() > 1;
    }

    public void putDeferredLock(Thread thread, DeferredLockManager lockManager) {
        getDeferredLockManagers().put(thread, lockManager);
    }

    /**
     * Decrement the depth for the active thread.
     * Assume the current thread is the active one.
     * Raise an error if the depth become &lt; 0.
     * The notify will release the first thread waiting on the object,
     * if no threads are waiting it will do nothing.
     */
    public void release() throws ConcurrencyException {
        release((DeferredLockManager) null);
    }

    /**
     * Decrement one write hold. When this decrement clears the depth, {@code gateIfEmptied}
     * is stored before waiters are signaled. A null gate is the plain release.
     */
    public void release(DeferredLockManager gateIfEmptied) throws ConcurrencyException {
        if (releaseArmedAcquisition(gateIfEmptied)) {
            return;
        }
        try {
            instanceLock.lock();
            try {
                if (this.depth.get() == 0) {
                    throw ConcurrencyException.signalAttemptedBeforeWait();
                }
                if (this.openAcquisitionIds == null || this.openAcquisitionIds.isEmpty()) {
                    onWriteLockDecrement(gateIfEmptied);
                    return;
                }
                OpenAcquisition removed = this.openAcquisitionIds.remove(0);
                try {
                    onWriteLockDecrement(gateIfEmptied);
                } catch (RuntimeException | Error failure) {
                    restoreOpenId(removed, 0);
                    throw failure;
                }
            } finally {
                instanceLock.unlock();
            }
        } finally {
            runAfterWriteRelease();
        }
    }

    /**
     * The next {@link #release()} on {@code key} retires {@code acquisitionId} instead of the newest id.
     * A nested arm is pushed above this one and popped before this release runs.
     */
    public static void armReleaseAcquisition(ConcurrencyManager key, int acquisitionId) {
        armReleaseAcquisition(key, acquisitionId, null);
    }

    /**
     * Same as {@link #armReleaseAcquisition(ConcurrencyManager, int)}. When the armed release
     * clears the write depth, {@code gateIfEmptied} is stored before waiters are signaled.
     */
    public static void armReleaseAcquisition(ConcurrencyManager key, int acquisitionId, DeferredLockManager gateIfEmptied) {
        ArrayDeque<ArmedRelease> stack = ARMED_RELEASE.get();
        if (stack == null) {
            stack = new ArrayDeque<ArmedRelease>();
            ARMED_RELEASE.set(stack);
        }
        stack.addFirst(new ArmedRelease(key, acquisitionId, gateIfEmptied));
    }

    /**
     * Drop an arm that {@link #release()} did not consume. Does not pop a different key's arm.
     */
    public static void disarmReleaseAcquisition(ConcurrencyManager key) {
        ArrayDeque<ArmedRelease> stack = ARMED_RELEASE.get();
        if (stack == null || stack.isEmpty()) {
            return;
        }
        ArmedRelease armed = stack.peekFirst();
        if (armed != null && armed.key == key) {
            stack.removeFirst();
        }
        if (stack.isEmpty()) {
            ARMED_RELEASE.remove();
        }
    }

    /**
     * True when this manager still has {@code acquisitionId} open.
     */
    public boolean holdsOpenAcquisition(int acquisitionId) {
        instanceLock.lock();
        try {
            return indexOfOpenId(acquisitionId) >= 0;
        } finally {
            instanceLock.unlock();
        }
    }

    /**
     * Retire the armed id, if this release was aimed at this manager. Does not pop a different id.
     */
    protected final boolean releaseArmedAcquisition() {
        return releaseArmedAcquisition(null);
    }

    /**
     * Same as {@link #releaseArmedAcquisition()}. {@code gateIfRelease} is stored when this
     * decrement clears the depth and the arm did not already name a gate. The caller's gate
     * wins when both are set, so a failed wait is not dropped on the floor.
     */
    protected final boolean releaseArmedAcquisition(DeferredLockManager gateIfRelease) {
        ArrayDeque<ArmedRelease> stack = ARMED_RELEASE.get();
        if (stack == null || stack.isEmpty()) {
            return false;
        }
        ArmedRelease armed = stack.peekFirst();
        if (armed == null || armed.key != this) {
            return false;
        }
        stack.removeFirst();
        if (stack.isEmpty()) {
            ARMED_RELEASE.remove();
        }
        DeferredLockManager gate = gateIfRelease != null ? gateIfRelease : armed.gateIfEmptied;
        releaseAcquisition(armed.id, gate);
        return true;
    }

    /**
     * Newest write acquire that is still open, or 0 when none is.
     */
    public int newestOpenAcquisitionId() {
        instanceLock.lock();
        try {
            if (this.openAcquisitionIds == null || this.openAcquisitionIds.isEmpty()) {
                return 0;
            }
            return this.openAcquisitionIds.get(0).id;
        } finally {
            instanceLock.unlock();
        }
    }

    /**
     * Release one named write acquire. Returns false when that id is already gone,
     * without changing the depth. Caller does not hold {@code instanceLock}.
     */
    public boolean releaseAcquisition(int acquisitionId) {
        return releaseAcquisition(acquisitionId, null);
    }

    /**
     * Release one named write acquire. When this decrement clears the depth, {@code gateIfEmptied}
     * is stored under {@code instanceLock} before waiters are signaled. A missing id does not
     * change the depth and does not store the gate.
     */
    public boolean releaseAcquisition(int acquisitionId, DeferredLockManager gateIfEmptied) {
        try {
            instanceLock.lock();
            try {
                int removedAt = indexOfOpenId(acquisitionId);
                if (removedAt < 0) {
                    return false;
                }
                OpenAcquisition removed = this.openAcquisitionIds.remove(removedAt);
                try {
                    onWriteLockDecrement(gateIfEmptied);
                } catch (RuntimeException | Error failure) {
                    restoreOpenId(removed, removedAt);
                    throw failure;
                }
                // Isolated acquires never set activeThread, so the decrement above
                // cannot find the registry entry. The id's owner still can.
                if (this.depth.get() == 0) {
                    noteWriteFullyReleased(this);
                }
                return true;
            } finally {
                instanceLock.unlock();
            }
        } finally {
            runAfterWriteRelease();
        }
    }

    /**
     * Drop one write-lock depth. Caller holds {@code instanceLock}, because {@code signalAll} requires it.
     * Subclasses override this method. {@link #onWriteLockDecrement(DeferredLockManager)} calls it.
     */
    protected void onWriteLockDecrement() {
        if (this.depth.get() == 0) {
            throw ConcurrencyException.signalAttemptedBeforeWait();
        }
        DeferredLockManager gateIfEmptied = this.readGateIfThisDecrementEmpties;
        boolean lastHold = this.depth.get() == 1;
        if (lastHold && gateIfEmptied != null && !gateIfEmptied.isBuildVisibleToReaders()) {
            this.readGate = gateIfEmptied;
            gateIfEmptied.watchGatedKey(this);
        }
        // The writer that passed a failed gate publishes on its own last release.
        // A release that is itself storing a gate keeps that gate.
        boolean clearFailedGate = lastHold && this.clearFailedReadGateOnRelease && gateIfEmptied == null;
        this.depth.decrementAndGet();
        if (this.depth.get() != 0) {
            return;
        }
        if (clearFailedGate) {
            this.readGate = null;
        } else if (gateIfEmptied != null && !gateIfEmptied.isBuildVisibleToReaders()
                && holdsCacheObject() && this.readGate == null) {
            this.readGate = gateIfEmptied;
            gateIfEmptied.watchGatedKey(this);
        }
        this.clearFailedReadGateOnRelease = false;
        this.activeThread = null;
        noteWriteFullyReleased(this);
        if (shouldTrackStack) {
            this.stack = null;
        }
        this.lockedByMergeManager = false;
        // Readers stay out while the object is present and the gate was not stored.
        boolean gateMissing = gateIfEmptied != null && !gateIfEmptied.isBuildVisibleToReaders()
                && holdsCacheObject() && this.readGate == null && !clearFailedGate;
        if (!gateMissing) {
            instanceLockCondition.signalAll();
        }
    }

    /**
     * {@code gateIfEmptied} is published before the depth reaches 0, and before {@code signalAll}.
     * A decrement that leaves depth above 0 does not store it.
     */
    protected final void onWriteLockDecrement(DeferredLockManager gateIfEmptied) {
        DeferredLockManager previous = this.readGateIfThisDecrementEmpties;
        this.readGateIfThisDecrementEmpties = gateIfEmptied;
        try {
            onWriteLockDecrement();
        } finally {
            this.readGateIfThisDecrementEmpties = previous;
        }
    }

    /**
     * Isolated acquire does not take the write semaphore. The depth and the id still move together,
     * because another thread can release this key without waiting for depth to hit 0.
     */
    protected final void acquireIsolatedWriteDepth() {
        instanceLock.lock();
        try {
            this.depth.incrementAndGet();
            insertNewestIdHoldingLock();
            rememberFailedReadGatePass(Thread.currentThread());
        } finally {
            instanceLock.unlock();
        }
    }

    /**
     * Isolated form of {@link #acquireIfUnownedNoWait(boolean)}. Does not wait for depth to hit 0.
     */
    protected final boolean acquireIsolatedWriteDepthIfUnowned() {
        instanceLock.lock();
        try {
            if (this.depth.get() > 0) {
                return false;
            }
            this.depth.incrementAndGet();
            insertNewestIdHoldingLock();
            rememberFailedReadGatePass(Thread.currentThread());
            return true;
        } finally {
            instanceLock.unlock();
        }
    }

    /**
     * Pops this thread's newest id, then decrements depth once.
     * A thread that owns no id leaves depth and every other id unchanged.
     */
    protected final void releaseIsolatedWriteDepth() {
        releaseIsolatedWriteDepth(null);
    }

    /**
     * Isolated release does not take the write semaphore. When the last depth drops and the
     * cache object is still present, {@code gateIfEmptied} is stored before any signal.
     * A hidden object is not signaled until that gate is stored.
     */
    protected final void releaseIsolatedWriteDepth(DeferredLockManager gateIfEmptied) {
        try {
            instanceLock.lock();
            try {
                if (popNewestIdOwnedBy(Thread.currentThread()) == 0) {
                    return;
                }
                boolean lastHold = this.depth.get() == 1;
                // A later writer that passed a failed gate publishes only on its last depth.
                boolean clearFailedGate = lastHold && this.clearFailedReadGateOnRelease && gateIfEmptied == null;
                if (this.depth.decrementAndGet() != 0) {
                    return;
                }
                boolean objectRemains = holdsCacheObject();
                boolean hide = gateIfEmptied != null && !gateIfEmptied.isBuildVisibleToReaders() && objectRemains;
                if (clearFailedGate) {
                    this.readGate = null;
                } else if (hide) {
                    this.readGate = gateIfEmptied;
                    gateIfEmptied.watchGatedKey(this);
                }
                this.clearFailedReadGateOnRelease = false;
                noteWriteFullyReleased(this);
                boolean stored = gateIfEmptied != null && this.readGate == gateIfEmptied;
                boolean gateMissing = hide && !stored && !clearFailedGate;
                if (clearFailedGate || (gateIfEmptied != null && !gateMissing)) {
                    instanceLockCondition.signalAll();
                }
            } finally {
                instanceLock.unlock();
            }
        } finally {
            runAfterWriteRelease();
        }
    }

    /**
     * Runs after a write depth drops and {@code instanceLock} is released.
     * A merge uses this to unlink an empty cache node once the contending key is gone.
     */
    private static volatile Runnable afterWriteRelease;

    /** Write locks this thread still owns, including an acquire that is not part of the current merge. */
    private static final ConcurrentHashMap<Thread, ArrayList<ConcurrencyManager>> WRITE_HELD_BY_THREAD =
            new ConcurrentHashMap<Thread, ArrayList<ConcurrencyManager>>();

    /** Set when a deferred-release wait treated another waiter as finished so both can return. */
    private static final ThreadLocal<Boolean> RELEASE_WAIT_CYCLE = new ThreadLocal<Boolean>();
    /** {@link #checkDeferredLock()} is on this thread and must not take the writer pass. */
    private static final ThreadLocal<Boolean> CHECK_DEFERRED_LOCK = new ThreadLocal<Boolean>();

    static void noteReleaseWaitCycle() {
        RELEASE_WAIT_CYCLE.set(Boolean.TRUE);
    }

    /**
     * True once per call when {@link #noteReleaseWaitCycle()} ran during the wait that just finished.
     */
    public static boolean takeReleaseWaitCycle() {
        boolean cycle = Boolean.TRUE.equals(RELEASE_WAIT_CYCLE.get());
        RELEASE_WAIT_CYCLE.remove();
        return cycle;
    }

    /**
     * True when {@code thread} still owns a write lock on {@code map} other than {@code except}.
     * Placeholder unlink takes the cache list monitor, and eviction waits on that other key.
     */
    public static boolean threadOwnsAnotherKeyOn(Thread thread, IdentityMap map, ConcurrencyManager except) {
        if (thread == null || map == null) {
            return false;
        }
        ArrayList<ConcurrencyManager> snapshot;
        synchronized (WRITE_HELD_BY_THREAD) {
            ArrayList<ConcurrencyManager> held = WRITE_HELD_BY_THREAD.get(thread);
            if (held == null) {
                return false;
            }
            snapshot = new ArrayList<ConcurrencyManager>(held);
        }
        for (int i = 0; i < snapshot.size(); i++) {
            ConcurrencyManager entry = snapshot.get(i);
            if (entry == except || !(entry instanceof CacheKey)) {
                continue;
            }
            CacheKey locked = ((CacheKey) entry).getWrappedCacheKey();
            if (locked == except) {
                continue;
            }
            if (locked.getOwningMap() == map && locked.isAcquired() && locked.getActiveThread() == thread) {
                return true;
            }
        }
        return false;
    }

    private static void noteWriteHeld(Thread thread, ConcurrencyManager key) {
        if (thread == null || key == null) {
            return;
        }
        synchronized (WRITE_HELD_BY_THREAD) {
            ArrayList<ConcurrencyManager> held = WRITE_HELD_BY_THREAD.get(thread);
            if (held == null) {
                held = new ArrayList<ConcurrencyManager>(2);
                WRITE_HELD_BY_THREAD.put(thread, held);
            }
            for (int i = 0; i < held.size(); i++) {
                if (held.get(i) == key) {
                    return;
                }
            }
            held.add(key);
        }
    }

    /**
     * Depth is zero, so no thread still owns this key. A partial release only removes the
     * thread that dropped that depth, and the first owner would keep a finished isolated key.
     */
    private static void noteWriteFullyReleased(ConcurrencyManager key) {
        if (key == null) {
            return;
        }
        synchronized (WRITE_HELD_BY_THREAD) {
            ArrayList<Thread> threads = new ArrayList<Thread>(WRITE_HELD_BY_THREAD.keySet());
            for (int t = 0; t < threads.size(); t++) {
                Thread thread = threads.get(t);
                ArrayList<ConcurrencyManager> held = WRITE_HELD_BY_THREAD.get(thread);
                if (held == null) {
                    continue;
                }
                for (int i = 0; i < held.size(); i++) {
                    if (held.get(i) == key) {
                        held.remove(i);
                        break;
                    }
                }
                if (held.isEmpty()) {
                    WRITE_HELD_BY_THREAD.remove(thread, held);
                }
            }
        }
    }

    private static void noteWriteReleased(Thread thread, ConcurrencyManager key) {
        if (thread == null || key == null) {
            return;
        }
        synchronized (WRITE_HELD_BY_THREAD) {
            ArrayList<ConcurrencyManager> held = WRITE_HELD_BY_THREAD.get(thread);
            if (held == null) {
                return;
            }
            for (int i = 0; i < held.size(); i++) {
                if (held.get(i) == key) {
                    held.remove(i);
                    break;
                }
            }
            if (held.isEmpty()) {
                WRITE_HELD_BY_THREAD.remove(thread, held);
            }
        }
    }

    public static void setAfterWriteRelease(Runnable callback) {
        afterWriteRelease = callback;
    }

    private static void runAfterWriteRelease() {
        Runnable callback = afterWriteRelease;
        if (callback != null) {
            callback.run();
        }
    }

    private int insertNewestIdHoldingLock() {
        if (this.openAcquisitionIds == null) {
            this.openAcquisitionIds = new ArrayList<OpenAcquisition>(2);
        }
        boolean firstHold = this.openAcquisitionIds.isEmpty();
        int id = ++this.nextAcquisitionId;
        // 0 means "no id" to every caller. Skip it, and skip an id that is still open,
        // so a wrapped counter cannot alias a live hold. A normal non-zero id is unchanged.
        while (id == 0 || indexOfOpenId(id) >= 0) {
            id = ++this.nextAcquisitionId;
        }
        this.openAcquisitionIds.add(0, new OpenAcquisition(id, Thread.currentThread()));
        if (firstHold) {
            noteWriteHeld(Thread.currentThread(), this);
        }
        return id;
    }

    /**
     * Id pushed by the latest not-yet-taken acquire on this thread for {@code key}, or 0.
     * Taking it once stops a repeated add from registering the same acquire again.
     * There is no thread-local registry: a release on another thread drops the id with the depth.
     */
    public static int takeJustAcquiredId(ConcurrencyManager key) {
        if (key == null) {
            return 0;
        }
        return key.takeNewestUntakenId();
    }

    private int takeNewestUntakenId() {
        instanceLock.lock();
        try {
            if (this.openAcquisitionIds == null) {
                return 0;
            }
            Thread current = Thread.currentThread();
            for (int i = 0; i < this.openAcquisitionIds.size(); i++) {
                OpenAcquisition open = this.openAcquisitionIds.get(i);
                if (!open.taken && open.owner == current) {
                    open.taken = true;
                    return open.id;
                }
            }
            return 0;
        } finally {
            instanceLock.unlock();
        }
    }

    private void popNewestHoldingLock() {
        if (this.openAcquisitionIds != null && !this.openAcquisitionIds.isEmpty()) {
            this.openAcquisitionIds.remove(0);
        }
    }

    /**
     * Remove the newest id this thread pushed. Other threads' ids stay. Returns the id, or 0.
     */
    private int popNewestIdOwnedBy(Thread owner) {
        if (this.openAcquisitionIds == null) {
            return 0;
        }
        for (int i = 0; i < this.openAcquisitionIds.size(); i++) {
            OpenAcquisition open = this.openAcquisitionIds.get(i);
            if (open.owner == owner) {
                this.openAcquisitionIds.remove(i);
                return open.id;
            }
        }
        return 0;
    }

    private int indexOfOpenId(int acquisitionId) {
        if (this.openAcquisitionIds == null) {
            return -1;
        }
        for (int i = 0; i < this.openAcquisitionIds.size(); i++) {
            if (this.openAcquisitionIds.get(i).id == acquisitionId) {
                return i;
            }
        }
        return -1;
    }

    private void restoreOpenId(OpenAcquisition removed, int index) {
        if (this.openAcquisitionIds == null) {
            this.openAcquisitionIds = new ArrayList<OpenAcquisition>(2);
        }
        this.openAcquisitionIds.add(index, removed);
    }

    private static void balanceNestedDeferredAcquire(DeferredLockManager lockManager) {
        DeferredLockManager.PairedDeferredAcquire paired = lockManager.pollPairedAcquire();
        if (paired == null) {
            return;
        }
        if (paired.stackedOnExistingOwner && paired.ownerAcquisitionId != 0) {
            try {
                paired.key.releaseAcquisition(paired.ownerAcquisitionId);
                lockManager.removeActiveLockById(paired.key, paired.ownerAcquisitionId);
            } catch (RuntimeException | Error failure) {
                if (!paired.key.holdsOpenAcquisition(paired.ownerAcquisitionId)) {
                    lockManager.removeActiveLockById(paired.key, paired.ownerAcquisitionId);
                }
                throw failure;
            }
        } else if (paired.ownerAcquisitionId == 0) {
            Object completedNote = lockManager.noteCompletedDeferredLock(paired.key, paired.deferredEntry);
            lockManager.rememberFinishedPair(paired.key, paired.deferredEntry, completedNote);
        }
    }

    /**
     * Wait until the deferred locks on this thread have finished building.
     * Does not release write locks and does not remove the manager.
     */
    public static void waitUntilDeferredBuildComplete(DeferredLockManager lockManager) {
        if (lockManager == null || !lockManager.hasDeferredLock()) {
            return;
        }
        Thread currentThread = Thread.currentThread();
        waitUntilDeferredBuildComplete(lockManager, getReadLockManager(currentThread), lockManager.getDeferredLocks().get(0), null, null, true);
    }

    /**
     * Wait until {@code dependencies} have finished building.
     * Does not release write locks and does not remove the manager.
     * {@code markThreadComplete} is false when an outer scope still owns {@code lockManager}.
     */
    public static void waitUntilDeferredDependenciesComplete(DeferredLockManager lockManager, List<ConcurrencyManager> dependencies,
            boolean markThreadComplete) {
        waitUntilDeferredDependenciesComplete(lockManager, dependencies, null, markThreadComplete);
    }

    /**
     * {@code releasing} is the keys this nested wait will release. Null when the wait marks the thread complete.
     */
    public static void waitUntilDeferredDependenciesComplete(DeferredLockManager lockManager, List<ConcurrencyManager> dependencies,
            List<ConcurrencyManager> releasing, boolean markThreadComplete) {
        if (lockManager == null || dependencies == null || dependencies.isEmpty()) {
            return;
        }
        Thread currentThread = Thread.currentThread();
        waitUntilDeferredBuildComplete(lockManager, getReadLockManager(currentThread), dependencies.get(0), dependencies, releasing, markThreadComplete);
    }

    /**
     * {@code diag} is only the cache key named in a stuck-thread log.
     * {@code dependencies} null checks every deferred lock on {@code lockManager}.
     */
    private static void waitUntilDeferredBuildComplete(DeferredLockManager lockManager, ReadLockManager readLockManager,
            ConcurrencyManager diag, List<ConcurrencyManager> dependencies, List<ConcurrencyManager> releasing, boolean markThreadComplete) {
        Thread currentThread = Thread.currentThread();
        // Other builders treat this thread as inside the deferred-lock walk.
        // Leaving the flag clear would keep both sides from ever observing completion.
        // This flag does not mean the cache object is finished, so it does not signal gated readers.
        if (markThreadComplete) {
            lockManager.allowDeferredLockWalk();
        } else if (dependencies != null) {
            // Do not set isThreadComplete. That would let a waiter on an outer active lock finish.
            lockManager.publishNestedWait(dependencies, releasing);
        }
        final long whileStartTimeMillis = System.currentTimeMillis();
        boolean registered = false;
        clearJustificationWhyMethodIsBuildingObjectCompleteReturnsFalse();
        try {
            while (true) {
                boolean isBuildObjectCompleteSlow = ConcurrencyUtil.SINGLETON.tooMuchTimeHasElapsed(whileStartTimeMillis, ConcurrencyUtil.SINGLETON.getBuildObjectCompleteWaitTime());
                if (dependenciesComplete(currentThread, dependencies, isBuildObjectCompleteSlow)
                        && lockManager.nestedWaitPartnersObserved()) {
                    // The dependency wait returned. Readers may see the object. The earlier walk flag did not.
                    if (markThreadComplete) {
                        lockManager.setIsThreadComplete(true);
                    }
                    return;
                }
                if (!registered) {
                    registered = true;
                    THREADS_WAITING_TO_RELEASE_DEFERRED_LOCKS.add(currentThread);
                }
                try {
                    Thread.sleep(20);
                    ConcurrencyUtil.SINGLETON.determineIfReleaseDeferredLockAppearsToBeDeadLocked(diag, whileStartTimeMillis, lockManager, readLockManager, ConcurrencyUtil.SINGLETON.isAllowInterruptedExceptionFired());
                } catch (InterruptedException interrupted) {
                    AbstractSessionLog.getLog().logThrowable(SessionLog.SEVERE, SessionLog.CACHE, interrupted);
                    throw ConcurrencyException.waitWasInterrupted(interrupted.getMessage());
                }
            }
        } catch (RuntimeException | Error failure) {
            // The interrupt path already logged the InterruptedException before wrapping it.
            if (!(failure instanceof ConcurrencyException)) {
                AbstractSessionLog.getLog().logThrowable(SessionLog.SEVERE, SessionLog.CACHE, failure);
            }
            throw failure;
        } finally {
            if (!markThreadComplete) {
                lockManager.clearNestedWaitDependencies();
            }
            if (registered) {
                THREADS_WAITING_TO_RELEASE_DEFERRED_LOCKS.remove(currentThread);
            }
            clearJustificationWhyMethodIsBuildingObjectCompleteReturnsFalse();
        }
    }

    private static boolean dependenciesComplete(Thread currentThread, List<ConcurrencyManager> dependencies, boolean diagnostic) {
        if (dependencies == null) {
            // 2612538 - the default size of Map (32) is appropriate
            Map<Thread, Thread> recursiveSet = new IdentityHashMap<>();
            return isBuildObjectOnThreadComplete(currentThread, recursiveSet, Arrays.asList(currentThread), diagnostic);
        }
        Map<Thread, Thread> recursiveSet = new IdentityHashMap<>();
        List<Thread> chain = new ArrayList<>();
        chain.add(currentThread);
        DeferredLockManager mine = getDeferredLockManager(currentThread);
        for (int i = 0; i < dependencies.size(); i++) {
            if (!oneDependencyComplete(dependencies.get(i), recursiveSet, chain, diagnostic)) {
                return false;
            }
            if (mine != null) {
                mine.markNestedWaitSatisfied(dependencies.get(i));
            }
        }
        return true;
    }

    /**
     * Same per-key decision as {@link #isBuildObjectOnThreadComplete}, for one deferred lock.
     */
    private static boolean oneDependencyComplete(ConcurrencyManager deferredLock, Map<Thread, Thread> recursiveSet,
            List<Thread> parentChain, boolean diagnostic) {
        return deferredKeySatisfied(deferredLock, Thread.currentThread(), Thread.currentThread(), recursiveSet, parentChain, diagnostic);
    }

    /**
     * Release the deferred lock.
     * This uses a deadlock detection and resolution algorithm to avoid cache deadlocks.
     * The deferred lock manager keeps track of the lock for a thread, so that other
     * thread know when a deadlock has occurred and can resolve it.
     */
    public void releaseDeferredLock() throws ConcurrencyException {
        Thread currentThread = Thread.currentThread();
        DeferredLockManager lockManager = getDeferredLockManager(currentThread);
        ReadLockManager readLockManager = getReadLockManager(currentThread);
        if (lockManager == null) {
            return;
        }
        int depth = lockManager.getThreadDepth();

        if (depth > 1) {
            // Pop only an id stacked on a key this thread already owned.
            // A first write lock stays in activeLocks for the outermost release.
            balanceNestedDeferredAcquire(lockManager);
            lockManager.decrementDepth();
            return;
        }
        // Outermost release still drops every active lock. Do not pop the paired id twice.
        // A nested merge left its cycle list in place so the other builder could finish. It must not
        // affect this release, which is the one that sets isThreadComplete.
        lockManager.clearNestedWaitDependencies();
        lockManager.pollPairedAcquire();

        // If the set is null or empty, means there is no deferred lock for this thread, return.
        if (!lockManager.hasDeferredLock()) {
            lockManager.releaseActiveLocksOnThread();
            removeDeferredLockManager(currentThread);
            return;
        }

        boolean released = false;
        boolean buildComplete = false;
        try {
            waitUntilDeferredBuildComplete(lockManager, readLockManager, this, null, null, true);
            buildComplete = true;
            lockManager.releaseActiveLocksOnThread();
            // The log below can throw. Do not release these locks again from the catch.
            released = true;
            removeDeferredLockManager(currentThread);
            AbstractSessionLog.getLog().log(SessionLog.FINER, SessionLog.CACHE, "deferred_locks_released", currentThread.getName());
        } catch (RuntimeException | Error failure) {
            if (!released) {
                // releaseActiveLocksOnThread failed after the wait. The old catch logged that before the fallback.
                if (buildComplete) {
                    AbstractSessionLog.getLog().logThrowable(SessionLog.SEVERE, SessionLog.CACHE, failure);
                    releaseAllLocksAcquiredByThread(lockManager);
                } else {
                    // The dependency wait did not finish. Do not mark the build visible while the object remains.
                    lockManager.releaseActiveLocksOnThread(false);
                    lockManager.finishFailedBuild();
                    removeDeferredLockManager(currentThread);
                }
            }
            throw failure;
        }
    }

    /**
     * Decrement the number of readers. Used to allow concurrent reads.
     */
    public void releaseReadLock() throws ConcurrencyException {
        instanceLock.lock();
        try {
            if (this.numberOfReaders.get() == 0) {
                this.totalNumberOfKeysReleasedForReadingBlewUpExceptionDueToCacheKeyHavingReachedCounterZero.incrementAndGet();
                try {
                    removeReadLockFromReadLockManager();
                } catch (Exception e) {
                    AbstractSessionLog.getLog().logThrowable(SessionLog.SEVERE, SessionLog.CACHE, e);
                }
                throw ConcurrencyException.signalAttemptedBeforeWait();
            } else {
                try {
                    removeReadLockFromReadLockManager();
                } finally {
                    this.numberOfReaders.decrementAndGet();
                    this.totalNumberOfKeysReleasedForReading.incrementAndGet();
                }
            }
            if (this.numberOfReaders.get() == 0) {
                instanceLockCondition.signalAll();
            }
        } finally {
            instanceLock.unlock();
        }
    }

    /**
     * Remove the deferred lock manager for the thread
     */
    public static DeferredLockManager removeDeferredLockManager(Thread thread) {
        // Do not mark the manager complete. A failed wait stores the read gate on this
        // object, and completing it here would publish the unfinished key. The build
        // sets the flag when it really finishes.
        DeferredLockManager removed = getDeferredLockManagers().remove(thread);
        if (removed != null) {
            removed.markRemovedFromThread();
            // Readers must leave the wait. Completing the build here would publish the object.
            if (!removed.isBuildVisibleToReaders()) {
                removed.wakeGatedReaders();
            }
        }
        return removed;
    }

    /**
     * Wake readers parked on this key. Called when the gate's build becomes thread-complete.
     */
    void signalReadGate() {
        instanceLock.lock();
        try {
            if (this.readGate != null && (this.readGate.isBuildVisibleToReaders() || !holdsCacheObject())) {
                this.readGate = null;
            }
            instanceLockCondition.signalAll();
        } finally {
            instanceLock.unlock();
        }
    }

    /**
     * Set the active thread.
     */
    public void setActiveThread(Thread activeThread) {
        Thread previous = this.activeThread;
        this.activeThread = activeThread;
        if (previous != activeThread && this.depth.get() > 0) {
            // The same hold changed threads. Eviction has to see the new owner.
            noteWriteReleased(previous, this);
            noteWriteHeld(activeThread, this);
        }
    }

    /**
     * Set the current depth of the active thread.
     */
    protected void setDepth(int depth) {
        this.depth.set(depth);
    }

    /**
     * INTERNAL:
     * Used by the mergemanager to let the read know not to refresh this object as it is being
     * loaded by the merge process.
     */
    public void setIsLockedByMergeManager(boolean state) {
        this.lockedByMergeManager = state;
    }

    /**
     * Track the number of readers.
     */
    protected void setNumberOfReaders(int numberOfReaders) {
        this.numberOfReaders.set(numberOfReaders);
    }

    /**
     * Number of writers that want the lock.
     * This is used to ensure that a writer is not starved.
     */
    protected void setNumberOfWritersWaiting(int numberOfWritersWaiting) {
        this.numberOfWritersWaiting.set(numberOfWritersWaiting);
    }

    public void transitionToDeferredLock() {
        instanceLock.lock();
        try {
            Thread currentThread = Thread.currentThread();
            DeferredLockManager lockManager = getDeferredLockManager(currentThread);
            if (lockManager == null) {
                lockManager = new DeferredLockManager();
                putDeferredLock(currentThread, lockManager);
            }
            lockManager.incrementDepth();
            lockManager.addActiveLock(this);
        } finally {
            instanceLock.unlock();
        }
    }

    /**
     * For the thread to release all of its locks.
     *
     * @param lockManager
     *            the deferred lock manager
     */
    public void releaseAllLocksAcquiredByThread(DeferredLockManager lockManager) {
        Thread currentThread = Thread.currentThread();

        //When this method is invoked during an acquire lock sometimes there is no lock manager
        if (lockManager == null) {
            String cacheKeyToString = ConcurrencyUtil.SINGLETON.createToStringExplainingOwnedCacheKey(this);
            StringWriter writer = new StringWriter();
            writer.write(TraceLocalization.buildMessage("concurrency_manager_release_locks_acquired_by_thread_1", new Object[] {currentThread.getName(), cacheKeyToString}));
            AbstractSessionLog.getLog().log(SessionLog.SEVERE, SessionLog.CACHE, writer.toString(), new Object[] {}, false);
            return;
        }
        StringWriter writer = new StringWriter();
        writer.write(TraceLocalization.buildMessage("concurrency_manager_release_locks_acquired_by_thread_2", new Object[] {currentThread.toString()}));
        AbstractSessionLog.getLog().log(SessionLog.SEVERE, SessionLog.CACHE, writer.toString(), new Object[] {}, false);
        lockManager.releaseActiveLocksOnThread();
        removeDeferredLockManager(currentThread);
    }

    /**
     * The method is not synchronized because for now we assume that each thread will ask for its own lock manager. If
     * we were writing a dead lock detection mechanism then a ThreadA could be trying understand the ReadLocks of a
     * ThreadB and this would no longer be true.
     *
     * @param thread
     *            The thread for which we want to have look at the acquired read locks.
     * @return Never null if the read lock manager does not yet exist for the current thread. otherwise its read log
     *         manager is returned.
     */
    public static ReadLockManager getReadLockManager(Thread thread) {
        Map<Thread, ReadLockManager> readLockManagers = getReadLockManagers();
        return readLockManagers.get(thread);
    }

    /**
     * Return the deferred lock manager hashtable (thread - DeferredLockManager).
     */
    protected static Map<Thread, ReadLockManager> getReadLockManagers() {
        return READ_LOCK_MANAGERS;
    }

    /**
     * Return snapshot of the deferred lock manager hashtable (thread - DeferredLockManager).
     */
    protected static Map<Thread, ReadLockManager> getReadLockManagersSnapshot() {
        return Map.copyOf(READ_LOCK_MANAGERS);
    }

    /**
     * Print the nested depth.
     */
    @Override
    public String toString() {
        Object[] args = {getDepth()};
        return getClass().getSimpleName() + ToStringLocalization.buildMessage("nest_level", args);
    }

    public Exception getStack() {
        return stack;
    }

    public void setStack(Exception stack) {
        this.stack = stack;
    }

    public static boolean shouldTrackStack() {
        return shouldTrackStack;
    }

    /**
     * INTERNAL:
     * This can be set during debugging to record the stacktrace when a lock is acquired.
     * Then once IdentityMapAccessor.printIdentityMapLocks() is called the stack call for each
     * lock will be printed as well.  Because locking issues are usually quite time sensitive setting
     * this flag may inadvertently remove the deadlock because of the change in timings.
     * <p>
     * There is also a system level property for this setting. "eclipselink.cache.record-stack-on-lock"
     */
    public static void setShouldTrackStack(boolean shouldTrackStack) {
        ConcurrencyManager.shouldTrackStack = shouldTrackStack;
    }

    private static String getPropertyRecordStackOnLock() {
        return PrivilegedAccessHelper.callDoPrivileged(() -> System.getProperty(SystemProperties.RECORD_STACK_ON_LOCK));
    }

    /**
     * Normally this mehtod should only be called from withing the concurrency manager.
     * However the write lock manager while it is building clones also does some while loop waiting
     * to try to acquire a cache key this acquiring logic is not being managed directly inside of the wait manager.
     *
     */
    public void putThreadAsWaitingToAcquireLockForWriting(Thread thread, String methodName){
        THREADS_TO_WAIT_ON_ACQUIRE.put(thread, this);
        THREADS_TO_WAIT_ON_ACQUIRE_NAME_OF_METHOD_CREATING_TRACE.put(thread, methodName);
    }

    /**
     * The thread has acquired the lock for writing or decided to defer acquiring the lock putting this lock into its
     * deferred lock list.
     */
    public void removeThreadNoLongerWaitingToAcquireLockForWriting(Thread thread) {
        THREADS_TO_WAIT_ON_ACQUIRE.remove(thread);
        THREADS_TO_WAIT_ON_ACQUIRE_NAME_OF_METHOD_CREATING_TRACE.remove(thread);
    }

    /**
     * The thread is trying to acquire a read lock but it is not being able to make process on getting the read lock.
     *
     * @param methodName
     *            metadata to help us debug trace leaking. If we start blowing up threads we do not want the traces
     *            created by the current thread to remain.
     */
    public void putThreadAsWaitingToAcquireLockForReading(Thread currentThread, String methodName) {
        THREADS_TO_WAIT_ON_ACQUIRE_READ_LOCK.put(currentThread, this);
        THREADS_TO_WAIT_ON_ACQUIRE_READ_LOCK_NAME_OF_METHOD_CREATING_TRACE.put(currentThread, methodName);
    }

    public void removeThreadNoLongerWaitingToAcquireLockForReading(Thread thread) {
        THREADS_TO_WAIT_ON_ACQUIRE_READ_LOCK.remove(thread);
        THREADS_TO_WAIT_ON_ACQUIRE_READ_LOCK_NAME_OF_METHOD_CREATING_TRACE.remove(thread);
    }

    /** Getter for {@link #concurrencyManagerId} */
    public long getConcurrencyManagerId() {
        return concurrencyManagerId;
    }

    /** Getter for {@link #concurrencyManagerCreationDate} */
    public Date getConcurrencyManagerCreationDate() {
        return concurrencyManagerCreationDate;
    }

    /** Getter for {@link #totalNumberOfKeysAcquiredForReading} */
    public long getTotalNumberOfKeysAcquiredForReading() {
        return totalNumberOfKeysAcquiredForReading.get();
    }

    /** Getter for {@link #totalNumberOfKeysReleasedForReading} */
    public long getTotalNumberOfKeysReleasedForReading() {
        return totalNumberOfKeysReleasedForReading.get();
    }

    /** Getter for {@link #totalNumberOfKeysReleasedForReadingBlewUpExceptionDueToCacheKeyHavingReachedCounterZero} */
    public long getTotalNumberOfKeysReleasedForReadingBlewUpExceptionDueToCacheKeyHavingReachedCounterZero() {
        return totalNumberOfKeysReleasedForReadingBlewUpExceptionDueToCacheKeyHavingReachedCounterZero.get();
    }

    /** Getter for {@link #THREADS_TO_WAIT_ON_ACQUIRE} */
    public static Map<Thread, ConcurrencyManager> getThreadsToWaitOnAcquireSnapshot() {
        return Map.copyOf(THREADS_TO_WAIT_ON_ACQUIRE);
    }

    /** Getter for {@link #THREADS_TO_WAIT_ON_ACQUIRE_NAME_OF_METHOD_CREATING_TRACE} */
    public static Map<Thread, String> getThreadsToWaitOnAcquireMethodNameSnapshot() {
        return Map.copyOf(THREADS_TO_WAIT_ON_ACQUIRE_NAME_OF_METHOD_CREATING_TRACE);
    }

    /** Getter for {@link #THREADS_TO_WAIT_ON_ACQUIRE_READ_LOCK} */
    public static Map<Thread, ConcurrencyManager> getThreadsToWaitOnAcquireReadLockSnapshot() {
        return Map.copyOf(THREADS_TO_WAIT_ON_ACQUIRE_READ_LOCK);
    }

    /** Getter for {@link #THREADS_TO_WAIT_ON_ACQUIRE_READ_LOCK_NAME_OF_METHOD_CREATING_TRACE} */
    public static Map<Thread, String> getThreadsToWaitOnAcquireReadLockMethodNameSnapshot() {
        return Map.copyOf(THREADS_TO_WAIT_ON_ACQUIRE_READ_LOCK_NAME_OF_METHOD_CREATING_TRACE);
    }

    /** Getter for {@link #THREADS_WAITING_TO_RELEASE_DEFERRED_LOCKS} */
    public static Set<Thread> getThreadsWaitingToReleaseDeferredLocksSnapshot() {
        return Set.copyOf(THREADS_WAITING_TO_RELEASE_DEFERRED_LOCKS);
    }

    /** Getter for {@link #THREADS_WAITING_TO_RELEASE_DEFERRED_LOCKS_BUILD_OBJECT_COMPLETE_GOES_NOWHERE} */
    public static Map<Thread, String> getThreadsWaitingToReleaseDeferredLocksJustificationSnapshot() {
        return Map.copyOf(THREADS_WAITING_TO_RELEASE_DEFERRED_LOCKS_BUILD_OBJECT_COMPLETE_GOES_NOWHERE);
    }

    /**
     * The current thread has incremented the number of readers on the current cache key. It also wants to record into
     * the read lock manager that this thread has acquired the cache key. This method should be user in all places where
     * the cache key nunber of readers is incremented.
     */
    protected void addReadLockToReadLockManager() {
        Thread currentThread = Thread.currentThread();
        ReadLockManager readLockManager = getReadLockManagerEnsureResultIsNotNull(currentThread);
        ConcurrencyManager concurrencyManagerCacheKey = this;
        readLockManager.addReadLock(concurrencyManagerCacheKey);
    }

    /**
     * The current thread is about to decrement the number of readers in cache key. The thread also wants to update the
     * read lock manager and remove the cache key that has previously been aquired from there.
     */
    protected void removeReadLockFromReadLockManager() {
        Thread currentThread = Thread.currentThread();
        ReadLockManager readLockManager = getReadLockManager(currentThread);
        if (readLockManager != null) {
            ConcurrencyManager concurrencyManagerCacheKey = this;
            readLockManager.removeReadLock(concurrencyManagerCacheKey);
            removeReadLockManagerIfEmpty(currentThread);
        } else {
            // We have a problem we do not want ever see a decrement on the number of readers if we
            // are not tracing one or more predecessor add read lock keys.
            // so we will put the error message into a fresh new read lock manager
            final int currentNumberOfReaders = this.numberOfReaders.get();
            final int decrementedNumberOfReaders = currentNumberOfReaders - 1;
            String errorMessage = ConcurrencyUtil.SINGLETON.readLockManagerProblem01CreateLogErrorMessageToIndicateThatCurrentThreadHasNullReadLockManagerWhileDecrementingNumberOfReaders(currentNumberOfReaders, decrementedNumberOfReaders, this);
            readLockManager = getReadLockManagerEnsureResultIsNotNull(currentThread);
            readLockManager.addRemoveReadLockProblemsDetected(errorMessage);
        }
    }

    /**
     * Same as {@link #getReadLockManager(Thread)} but in this case a not null result is ensured
     *
     * @param thread
     *            the thread wanting its read lock manager
     * @return the read lock manager for the current thread.
     */
    protected static ReadLockManager getReadLockManagerEnsureResultIsNotNull(Thread thread) {
        Map<Thread, ReadLockManager> readLockManagers = getReadLockManagers();
        if (!readLockManagers.containsKey(thread)) {
            ReadLockManager  readLockManager = new ReadLockManager();
            readLockManagers.putIfAbsent(thread, readLockManager);
            return readLockManager;
        }
        return readLockManagers.get(thread);
    }

    /**
     * Just like we see that the satic map of deffered locks is cleared of cache values for
     * the current thread we also want to try to keep the static map of acquired read locks by a thread light weight by
     * removing the association between the current thread and a read lock manager whenever the read lock manager
     * becomes empty.
     *
     * @param thread
     *            the thread that wants its read lock manager destroyed if it is empty.
     */
    protected static void removeReadLockManagerIfEmpty(Thread thread) {
        Map<Thread, ReadLockManager> readLockManagers = getReadLockManagers();
        if (readLockManagers.containsKey(thread)) {
            ReadLockManager readLockManager = readLockManagers.get(thread);
            if (readLockManager.isEmpty()) {
                readLockManagers.remove(thread);
            }
        }
    }

    /**
     * Clear the justification why the {@link #isBuildObjectOnThreadComplete(Thread, Map, List, boolean) } is
     * going nowhere.
     *
     * <P>
     * WHEN TO INVOKE: <br>
     * Should be invoked if we decide to blowup a thread with the explosive approach, for a thread in wait for release
     * deferred lock. We do not want to keep traces of threads that left eclipselink code. <br>
     *
     * Should be infokved when the algorithm returns TRUE - build object is complete. <br>
     * Should be invoked when we are not yet stuck for sufficient time and the release defferred logic algorithm is
     * using the {@link #isBuildObjectOnThreadComplete(Thread, Map, List, boolean)} instead of the more verbose and slower
     * {@link #isBuildObjectOnThreadComplete(Thread, Map, List, boolean)}.
     */
    public static void clearJustificationWhyMethodIsBuildingObjectCompleteReturnsFalse() {
        THREADS_WAITING_TO_RELEASE_DEFERRED_LOCKS_BUILD_OBJECT_COMPLETE_GOES_NOWHERE.remove(Thread.currentThread());
    }

    /**
     * See {@link #clearJustificationWhyMethodIsBuildingObjectCompleteReturnsFalse()} in this case we want to store the
     * justification computed by the
     * {@link #enrichStringBuildingExplainWhyThreadIsStuckInIsBuildObjectOnThreadComplete(List, ConcurrencyManager, Thread, boolean, StringBuilder)}
     *
     * @param justification
     *            a string that helps us understand why the recursive algorithm returned false, building object is not
     *            yet complete.
     */
    public static void setJustificationWhyMethodIsBuildingObjectCompleteReturnsFalse(String justification) {
        THREADS_WAITING_TO_RELEASE_DEFERRED_LOCKS_BUILD_OBJECT_COMPLETE_GOES_NOWHERE.put(Thread.currentThread(), justification);
    }

    public Lock getInstanceLock() {
        return this.instanceLock;
    }

    public Condition getInstanceLockCondition() {
        return this.instanceLockCondition;
    }

    /**
     * Check if {@code org.eclipse.persistence.internal.helper.ConcurrencyManager} or child like {@code org.eclipse.persistence.internal.identitymaps.CacheKey} is currently being owned for writing
     * and if that owning thread happens to be the current thread doing the check.
     *
     * @return {@code false} means either the thread is currently not owned by any other thread for writing purposes. Or otherwise if is owned by some thread
     * but the thread is not the current thread. {@code false} is returned if and only if instance is being owned by some thread
     * and that thread is not the current thread, it is some other competing thread.
     */
    public boolean isAcquiredForWritingAndOwnedByDifferentThread() {
        instanceLock.lock();
        try {
            if (!this.isAcquired()) {
                return false;
            }
            if (this.activeThread == null) {
                return false;
            }
            Thread currentThread = Thread.currentThread();
            return this.activeThread != currentThread;
        } finally {
            instanceLock.unlock();
        }
    }

    /**
     * One write acquire. {@code owner} is the thread that incremented depth.
     * Isolated releases pop that thread's id. A plain {@link #release()} still pops the newest id,
     * because the active thread can be transferred before release.
     */
    private static final class OpenAcquisition {
        final int id;
        final Thread owner;
        boolean taken;

        OpenAcquisition(int id, Thread owner) {
            this.id = id;
            this.owner = owner;
        }
    }

    private static final class ArmedRelease {
        final ConcurrencyManager key;
        final int id;
        final DeferredLockManager gateIfEmptied;

        ArmedRelease(ConcurrencyManager key, int id, DeferredLockManager gateIfEmptied) {
            this.key = key;
            this.id = id;
            this.gateIfEmptied = gateIfEmptied;
        }
    }
}
