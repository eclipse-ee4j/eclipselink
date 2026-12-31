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
//     11/27/2026-6.0 Doug Clarke
//       - Bounded cache-key waits and exception-safe lock release (follow-up to issue 2861),
//         developed with assistance from Claude Code (Anthropic), per the Eclipse Foundation generative AI policy.
//     12/01/2026-6.0 Doug Clarke
//       - Keep an interrupt consumed by a cache-key wait on its own thread and let that thread's final
//         deferred-lock release wait (follow-up to issue 2861), developed with assistance from Claude Code (Anthropic),
//         per the Eclipse Foundation generative AI policy.
//     12/12/2026-6.0 Doug Clarke
//       - Record a restored interrupt on the thread's deferred lock manager, so it ends with the deferred-lock
//         scope (follow-up to issue 2861), developed with assistance from Claude Code (Anthropic), per the
//         Eclipse Foundation generative AI policy.
//     12/13/2026-6.0 Doug Clarke
//       - Keep the serialized form of master (reported in review by Robert Patrick), developed with assistance from
//         Claude Code (Anthropic), per the Eclipse Foundation generative AI policy.
//     12/14/2026-6.0 Doug Clarke
//       - Detect a cycle of waiting readers, developed with assistance from Claude Code (Anthropic), per the
//         Eclipse Foundation generative AI policy.
//     12/20/2026-6.0 Doug Clarke
//       - Keep the locks of the enclosing build when a read fails, honor the configuration, never take a clone wait
//         for part of a cycle (reported by Robert Patrick), developed with assistance from
//         Claude Code (Anthropic), per the Eclipse Foundation generative AI policy.
package org.eclipse.persistence.internal.helper;

import org.eclipse.persistence.config.SystemProperties;
import org.eclipse.persistence.exceptions.ConcurrencyException;
import org.eclipse.persistence.internal.identitymaps.CacheKey;
import org.eclipse.persistence.internal.localization.ToStringLocalization;
import org.eclipse.persistence.internal.localization.TraceLocalization;
import org.eclipse.persistence.internal.security.PrivilegedAccessHelper;
import org.eclipse.persistence.logging.AbstractSessionLog;
import org.eclipse.persistence.logging.SessionLog;

import java.io.Serializable;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.Vector;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicIntegerFieldUpdater;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;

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

    // Not the value of 6.0.0-M1 and earlier releases (5280095389599310426L): the diagnostics have other fields since then,
    // so reading an instance across these builds has to fail instead of leaving fields empty.
    private static final long serialVersionUID = 1L;

    public static final Map<Thread, DeferredLockManager> DEFERRED_LOCK_MANAGERS = initializeDeferredLockManagers();
    // Used for logging in case of dead-lock detection. Unique instance id.
    private static final AtomicLong CONCURRENCY_MANAGER_ID = new AtomicLong(0);
    private static final AtomicIntegerFieldUpdater<ConcurrencyManager> DEPTH = AtomicIntegerFieldUpdater.newUpdater(ConcurrencyManager.class, "depth");

    protected static boolean shouldTrackStack = PrivilegedAccessHelper.getSystemProperty(SystemProperties.RECORD_STACK_ON_LOCK) != null;

    // PERF: every cache key is a ConcurrencyManager, so the counters are plain values, not objects of their own.
    // The numbers of readers and of waiting writers are only counted up and down while the instance lock is held.
    // Isolated cache keys count the depth without the lock, so it is counted atomically.
    protected volatile int numberOfReaders;
    protected volatile int depth;
    protected volatile int numberOfWritersWaiting;
    protected volatile transient Thread activeThread;

    protected boolean lockedByMergeManager;
    protected Exception stack;

    // Extended logging info fields
    // Unique ID assigned each time when a new instance of a concurrency manager is created
    private final long concurrencyManagerId = CONCURRENCY_MANAGER_ID.incrementAndGet();
    // Creation date
    // PERF: every cache key is a ConcurrencyManager, so its diagnostics are plain values, not objects of their own.
    private final long concurrencyManagerCreationTime = System.currentTimeMillis();
    // In case if two threads are working on the exact same entity that leads to both threads wanting to release the same cache key
    // there is tracking each increment of number of readers and their release.
    // The three counters are only changed while the instance lock is held. They are volatile for the diagnostics.
    private volatile long numberOfKeysAcquiredForReading;
    // Same as numberOfKeysAcquiredForReading but incremented each time the cache key is suffering to release cache key.
    private volatile long numberOfKeysReleasedForReading;
     // Total number of times the cache key caused a blow up because it suffered a release of cache key when the counter
     // was set to 0. It should happen if an entity being shared by two threads.
    private volatile long numberOfFailedReleasesForReading;

    private final Lock instanceLock  = new ReentrantLock();
    // PERF: created by the first thread that waits, as almost no cache key ever has one. Guarded by the instance lock.
    private transient Condition instanceLockCondition;

    private static final Map<Thread, ConcurrencyManager> THREADS_TO_WAIT_ON_ACQUIRE_READ_LOCK = new ConcurrentHashMap<>();
    private static final Map<Thread, String> THREADS_TO_WAIT_ON_ACQUIRE_READ_LOCK_NAME_OF_METHOD_CREATING_TRACE = new ConcurrentHashMap<>();
    /**
     * Threads of {@link #THREADS_TO_WAIT_ON_ACQUIRE_READ_LOCK} that look again at what they need once their wait ends,
     * such as a clone that locks an object graph. Such a wait never closes a cycle: when the thread wakes up it may no
     * longer need the lock, even if another thread has acquired it again in the meantime.
     */
    private static final Set<Thread> THREADS_TO_WAIT_ON_ACQUIRE_READ_LOCK_THAT_RETRY = ConcurrentHashMap.newKeySet();
    private static final Map<Thread, ConcurrencyManager> THREADS_TO_WAIT_ON_ACQUIRE = new ConcurrentHashMap<>();
    private static final Map<Thread, String> THREADS_TO_WAIT_ON_ACQUIRE_NAME_OF_METHOD_CREATING_TRACE = new ConcurrentHashMap<>();

    // Holds as a keys threads that needed to acquire one or more read locks on different cache keys.
    private static final Map<Thread, ReadLockManager> READ_LOCK_MANAGERS = new ConcurrentHashMap<>();
    private static final Set<Thread> THREADS_WAITING_TO_RELEASE_DEFERRED_LOCKS = ConcurrentHashMap.newKeySet();
    private static final Map<Thread, String> THREADS_WAITING_TO_RELEASE_DEFERRED_LOCKS_BUILD_OBJECT_COMPLETE_GOES_NOWHERE = new ConcurrentHashMap<>();

    private static final String ACQUIRE_METHOD_NAME = ConcurrencyManager.class.getName() + ".acquire(...)";
    private static final String ACQUIRE_READ_LOCK_METHOD_NAME = ConcurrencyManager.class.getName() + ".acquireReadLock(...)";
    private static final String ACQUIRE_WITH_WAIT_METHOD_NAME = ConcurrencyManager.class.getName() + ".acquireWithWait(...)";
    private static final String ACQUIRE_DEFERRED_LOCK_METHOD_NAME = ConcurrencyManager.class.getName() + ".acquireDeferredLock(...)";

    /**
     * Initialize the newly allocated instance of this class.
     */
    public ConcurrencyManager() {
    }

    /**
     * Wait until another thread signals a change of this lock, or until the time is over.
     * The caller must hold the instance lock.
     */
    private void awaitChange(long milliseconds) throws InterruptedException {
        getInstanceLockCondition().await(milliseconds, TimeUnit.MILLISECONDS);
    }

    /**
     * Wake up all threads that wait for a change of this lock. The caller must hold the instance lock.
     */
    private void signalChange() {
        // Without a condition no thread has ever waited.
        if (this.instanceLockCondition != null) {
            this.instanceLockCondition.signalAll();
        }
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
        boolean waiting = false;
        try {
            Thread currentThread = Thread.currentThread();

            // Waiting to acquire cache key will now start on the while loop
            // NOTE: this step bares no influence in acquiring or not acquiring locks
            // is just storing debug metadata that we can use when we detect the system is frozen in a dead lock
            final boolean currentThreadWillEnterTheWhileWait = ((this.activeThread != null) || (this.numberOfReaders > 0)) && (this.activeThread != currentThread);
            // PERF: only a thread that waits needs these, see the loop.
            long whileStartTimeMillis = 0L;
            DeferredLockManager lockManager = null;
            ReadLockManager readLockManager = null;
            if (currentThreadWillEnterTheWhileWait) {
                putThreadAsWaitingToAcquireLockForWriting(currentThread, ACQUIRE_METHOD_NAME);
            }
            while (((this.activeThread != null) || (this.numberOfReaders > 0)) && (this.activeThread != Thread.currentThread())) {
                // Not decided by the flag above: setActiveThread does not take the instance lock, so an owner can appear late.
                if (!waiting) {
                    // PERF: counted once, not for every try, as each write slows down the thread that owns the lock.
                    waiting = true;
                    this.numberOfWritersWaiting++;
                    //Flag the time when we start the while loop
                    whileStartTimeMillis = System.currentTimeMillis();
                    lockManager = getDeferredLockManager(currentThread);
                    readLockManager = getReadLockManager(currentThread);
                }
                // This must be in a while as multiple threads may be released, or another thread may rush the acquire after one is released.
                try {
                    awaitChange(ConcurrencyUtil.SINGLETON.getAcquireWaitTime());
                    // Run a method that will fire up an exception if we having been sleeping for too long
                    ConcurrencyUtil.SINGLETON.determineIfReleaseDeferredLockAppearsToBeDeadLocked(this, whileStartTimeMillis, lockManager, readLockManager, ConcurrencyUtil.SINGLETON.isAllowInterruptedExceptionFired());
                } catch (InterruptedException exception) {
                    // If the thread is interrupted we want to make sure we release all of the locks the thread was owning
                    releaseAllLocksAcquiredByThread(lockManager);
                    // Improve concurrency manager metadata
                    // Waiting to acquire cache key is is over
                    if (currentThreadWillEnterTheWhileWait) {
                        removeThreadNoLongerWaitingToAcquireLockForWriting(currentThread);
                    }
                    throw ConcurrencyException.waitWasInterrupted(exception.getMessage());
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
            incrementDepth();
        } finally {
            // Whether or not the thread is exploded by an interrupt.
            if (waiting) {
                this.numberOfWritersWaiting--;
            }
            instanceLock.unlock();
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
            if ((this.activeThread == null && this.numberOfReaders == 0) || (this.activeThread == Thread.currentThread())) {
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
            if ((this.activeThread == null && this.numberOfReaders == 0) || (this.activeThread == currentThread)) {
                // if I own the lock increment depth
                acquire(forMerge);
                return true;
            } else {
                try {
                    putThreadAsWaitingToAcquireLockForWriting(currentThread, ACQUIRE_WITH_WAIT_METHOD_NAME);
                    awaitChange(wait);
                } catch (InterruptedException e) {
                    return false;
                } finally {
                    removeThreadNoLongerWaitingToAcquireLockForWriting(currentThread);
                }
                if ((this.activeThread == null && this.numberOfReaders == 0)
                        || (this.activeThread == currentThread)) {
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
            if (this.activeThread == null && this.numberOfReaders == 0) {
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
        boolean waiting = false;
        try {
            final long whileStartTimeMillis = System.currentTimeMillis();
            final boolean currentThreadWillEnterTheWhileWait = this.numberOfReaders != 0;
            if(currentThreadWillEnterTheWhileWait) {
                waiting = true;
                this.numberOfWritersWaiting++;
                putThreadAsWaitingToAcquireLockForWriting(currentThread, ACQUIRE_DEFERRED_LOCK_METHOD_NAME); 
            }
            while (this.numberOfReaders != 0) {
                // There are readers of this object, wait until they are done before determining if
                //there are any other writers.  If not we will wait on the readers for acquire.  If another
                //thread is also waiting on the acquire then a deadlock could occur.  See bug 3049635
                //We could release all active locks before releasing deferred but the object may not be finished building
                //we could make the readers get a hard lock, but then we would just build a deferred lock even though
                //the object is not being built.
                try {
                    awaitChange(ConcurrencyUtil.SINGLETON.getAcquireWaitTime());
                    ConcurrencyUtil.SINGLETON.determineIfReleaseDeferredLockAppearsToBeDeadLocked(this, whileStartTimeMillis, lockManager, readLockManager, ConcurrencyUtil.SINGLETON.isAllowInterruptedExceptionFired());
                } catch (InterruptedException exception) {
                    // If the thread is interrupted we want to make sure we release all of the locks the thread was owning
                    releaseAllLocksAcquiredByThread(lockManager);
                    if (currentThreadWillEnterTheWhileWait) {
                        removeThreadNoLongerWaitingToAcquireLockForWriting(currentThread);
                    }
                    throw ConcurrencyException.waitWasInterrupted(exception.getMessage());
                }
            }
            if (waiting) {
                // A late owner may make acquire() wait again. Count this writer only once.
                this.numberOfWritersWaiting--;
                waiting = false;
                removeThreadNoLongerWaitingToAcquireLockForWriting(currentThread);
            }
            if ((this.activeThread == currentThread) || (!isAcquired())) {
                lockManager.addActiveLock(this);
                acquire();
            } else {
                lockManager.addDeferredLock(this);
                if (AbstractSessionLog.getLog().shouldLog(SessionLog.FINER) && this instanceof CacheKey) {
                    AbstractSessionLog.getLog().log(SessionLog.FINER, SessionLog.CACHE, "acquiring_deferred_lock", ((CacheKey)this).getObject(), currentThread.getName());
                }
            }
        } finally {
            if (waiting) {
                this.numberOfWritersWaiting--;
            }
            instanceLock.unlock();
        }
    }

    /**
     * Check the lock state, if locked, acquire and release a deferred lock.
     * This optimizes out the normal deferred-lock check if not locked.
     */
    public void checkDeferredLock() throws ConcurrencyException {
        // If it is not locked, then just return.
        if (this.activeThread == null) {
            return;
        }
        acquireDeferredLock();
        releaseDeferredLock();
    }

    /**
     * Check the lock state, if locked, acquire and release a read lock.
     * This optimizes out the normal read-lock check if not locked.
     */
    public void checkReadLock() throws ConcurrencyException {
        // If it is not locked, then just return.
        if (this.activeThread == null) {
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
            final boolean currentThreadWillEnterTheWhileWait = (this.activeThread != null) && (this.activeThread != currentThread);
            // PERF: only a thread that waits needs these, see the loop.
            long whileStartTimeMillis = 0L;
            DeferredLockManager lockManager = null;
            ReadLockManager readLockManager = null;
            if (currentThreadWillEnterTheWhileWait) {
                putThreadAsWaitingToAcquireLockForReading(currentThread, ACQUIRE_READ_LOCK_METHOD_NAME);
            }
            // Cannot check for starving writers as will lead to deadlocks.
            while ((this.activeThread != null) && (this.activeThread != Thread.currentThread())) {
                // Not decided by the flag above: setActiveThread does not take the instance lock, so an owner can appear late.
                if (whileStartTimeMillis == 0L) {
                    //Flag the time when we start the while loop
                    whileStartTimeMillis = System.currentTimeMillis();
                    lockManager = getDeferredLockManager(currentThread);
                    readLockManager = getReadLockManager(currentThread);
                }
                try {
                    failIfThisWaitClosesACycle(true);
                    awaitChange(ConcurrencyUtil.SINGLETON.getAcquireWaitTime());
                    ConcurrencyUtil.SINGLETON.determineIfReleaseDeferredLockAppearsToBeDeadLocked(this, whileStartTimeMillis, lockManager, readLockManager, ConcurrencyUtil.SINGLETON.isAllowInterruptedExceptionFired());
                } catch (ConcurrencyException exception) {
                    // Do not release the locks of the thread: they belong to the enclosing object builds, which release
                    // them when they end. Until then no other thread may see those objects. User code may also catch
                    // this exception and continue the build.
                    if (currentThreadWillEnterTheWhileWait) {
                        removeThreadNoLongerWaitingToAcquireLockForReading(currentThread);
                    }
                    throw exception;
                } catch (InterruptedException exception) {
                    releaseAllLocksAcquiredByThread(lockManager);
                    if (currentThreadWillEnterTheWhileWait) {
                        removeThreadNoLongerWaitingToAcquireLockForReading(currentThread);
                    }
                    throw ConcurrencyException.waitWasInterrupted(exception.getMessage());
                }
            }
            if (currentThreadWillEnterTheWhileWait) {
                removeThreadNoLongerWaitingToAcquireLockForReading(currentThread);
            }
            try {
                addReadLockToReadLockManager();
            } finally {
                this.numberOfReaders++;
                this.numberOfKeysAcquiredForReading++;
            }
        } finally {
            instanceLock.unlock();
        }
    }

    /**
     * INTERNAL:
     * Fail if the current thread waits for this lock and the owner of this lock waits, directly or through other
     * threads, for a lock the current thread owns. None of those threads can continue by itself. This happens if user
     * code that runs while an object is being built, such as a postBuild listener, reads an object that another thread
     * is building. Of several waiting readers in the cycle only one fails, and the others can continue once its builds
     * have ended. Nothing fails if the configuration does not allow deadlocks to be resolved with an exception.
     * The caller must hold the instance lock and must be registered as waiting to acquire this lock for reading.
     *
     * @param followDeferredLocks
     *            also follow threads that wait for the builds they deferred on. Not needed by a wait with a retry cap.
     */
    protected void failIfThisWaitClosesACycle(boolean followDeferredLocks) throws ConcurrencyException {
        if (!ConcurrencyUtil.SINGLETON.isAllowConcurrencyExceptionToBeFiredUp()
                || !ConcurrencyUtil.SINGLETON.isAllowInterruptedExceptionFired()) {
            return;
        }
        Thread currentThread = Thread.currentThread();
        Thread owner = this.activeThread;
        if ((owner != currentThread) && isBlockedBy(currentThread, followDeferredLocks, new HashSet<>())) {
            throw ConcurrencyException.waitWasInterrupted("Deadlock: " + currentThread.getName() + " waits to read an object that "
                    + owner + " is building, and that thread waits for an object that " + currentThread.getName() + " is building.");
        }
    }

    /**
     * Return if this lock is not released before the given waiting reader continues. The other threads keep running, so
     * each step is checked again after the steps behind it: if those are blocked by the reader, they cannot change
     * any more, and this step cannot either.
     */
    private boolean isBlockedBy(Thread reader, boolean followDeferredLocks, Set<Thread> visited) {
        Thread owner = this.activeThread;
        if (owner == reader) {
            return true;
        }
        if ((owner == null) || !visited.add(owner)) {
            return false;
        }
        ConcurrencyManager lockToRead = THREADS_TO_WAIT_ON_ACQUIRE_READ_LOCK.get(owner);
        if (lockToRead != null) {
            if (THREADS_TO_WAIT_ON_ACQUIRE_READ_LOCK_THAT_RETRY.contains(owner)) {
                return false;
            }
            // If this is a cycle, the waiting reader with the highest id fails.
            return (owner.getId() < reader.getId()) && lockToRead.isBlockedBy(reader, followDeferredLocks, visited)
                    && (THREADS_TO_WAIT_ON_ACQUIRE_READ_LOCK.get(owner) == lockToRead) && (this.activeThread == owner);
        }
        if (!followDeferredLocks) {
            return false;
        }
        // The owner may have finished its own builds and wait for those of the threads it deferred on.
        DeferredLockManager lockManager = getDeferredLockManager(owner);
        if ((lockManager == null) || !lockManager.isWaitingForBuilds()) {
            return false;
        }
        for (ConcurrencyManager deferredLock : lockManager.getDeferredLocks().toArray(new ConcurrencyManager[0])) {
            if (deferredLock.isBlockedBy(reader, followDeferredLocks, visited)) {
                return lockManager.isWaitingForBuilds() && (this.activeThread == owner);
            }
        }
        return false;
    }

    /**
     * If this is acquired return false otherwise acquire readlock and return true
     */
    public boolean acquireReadLockNoWait() {
        instanceLock.lock();
        try {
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
        return depth;
    }

    /**
     * Number of writer that want the lock.
     * This is used to ensure that a writer is not starved.
     */
    public int getNumberOfReaders() {
        return numberOfReaders;
    }

    /**
     * Number of writers that want the lock.
     * This is used to ensure that a writer is not starved.
     */
    public int getNumberOfWritersWaiting() {
        return numberOfWritersWaiting;
    }

    /**
     * Return if a thread has acquire this manager.
     */
    public boolean isAcquired() {
        return depth > 0;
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
        if (recursiveSet.containsKey(thread)) {
            return true;
        }
        recursiveSet.put(thread, thread);

        DeferredLockManager lockManager = getDeferredLockManager(thread);
        if (lockManager == null) {
            return true;
        }

        Vector<ConcurrencyManager> deferredLocks = lockManager.getDeferredLocks();
        for (Iterator<ConcurrencyManager> iterator = deferredLocks.iterator();
             iterator.hasNext();) {
            ConcurrencyManager deferedLock = iterator.next();
            Thread activeThread = null;
            if (deferedLock.isAcquired()) {
                activeThread = deferedLock.getActiveThread();

                // the active thread may be set to null at anypoint
                // if added for CR 2330
                if (activeThread != null) {
                    DeferredLockManager currentLockManager = getDeferredLockManager(activeThread);
                    if (currentLockManager == null) {
                    // deadlock diagnostic extension
                        if (deadLockDiagnostic && parentChainOfThreads != null) {
                            StringBuilder justificationForReturningFalse = new StringBuilder();
                            enrichStringBuildingExplainWhyThreadIsStuckInIsBuildObjectOnThreadComplete(parentChainOfThreads, deferedLock, activeThread, false, justificationForReturningFalse);
                            setJustificationWhyMethodIsBuildingObjectCompleteReturnsFalse(justificationForReturningFalse.toString());
                        }
                        return false;
                    } else if (currentLockManager.isThreadComplete()) {
                        activeThread = deferedLock.getActiveThread();
                        // The lock may suddenly finish and no longer have an active thread.
                        if (activeThread != null) {
                            // deadlock diagnostic extension
                            List<Thread> currentChainOfThreads = null;
                            if (deadLockDiagnostic) {
                                currentChainOfThreads = (parentChainOfThreads == null) ? new ArrayList<>() : new ArrayList<>(parentChainOfThreads);
                                currentChainOfThreads.add(activeThread);
                            }
                            if (!isBuildObjectOnThreadComplete(activeThread, recursiveSet, currentChainOfThreads, deadLockDiagnostic)) {
                                return false;
                            }
                        }
                    } else {
                        if (deadLockDiagnostic && parentChainOfThreads != null) {
                            StringBuilder justificationForReturningFalse = new StringBuilder();
                            enrichStringBuildingExplainWhyThreadIsStuckInIsBuildObjectOnThreadComplete(parentChainOfThreads, deferedLock, activeThread, true, justificationForReturningFalse);
                            setJustificationWhyMethodIsBuildingObjectCompleteReturnsFalse(justificationForReturningFalse.toString());
                        }
                        return false;
                    }
                }
            }
        }
        if (parentChainOfThreads != null && parentChainOfThreads.size() == 1) {
            clearJustificationWhyMethodIsBuildingObjectCompleteReturnsFalse();
        }
        return true;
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
        return depth > 1;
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
        instanceLock.lock();
        try {
            if (this.depth == 0) {
                throw ConcurrencyException.signalAttemptedBeforeWait();
            } else {
                decrementDepth();
            }
            if (this.depth == 0) {
                this.activeThread = null;
                if (shouldTrackStack) {
                    this.stack = null;
                }
                this.lockedByMergeManager = false;
                signalChange();
            }
        } finally {
            instanceLock.unlock();
        }
    }

    /**
     * INTERNAL:
     * Release the deferred lock at the end of a block. If the block failed with
     * {@code blockFailure}, a failure from the release is added to it as suppressed,
     * so the block's failure stays the one reported. With no block failure this is
     * the same as {@link #releaseDeferredLock()}.
     */
    public void releaseDeferredLockAfter(Throwable blockFailure) throws ConcurrencyException {
        if (blockFailure == null) {
            releaseDeferredLock();
            return;
        }
        try {
            releaseDeferredLock();
        } catch (RuntimeException | Error releaseFailure) {
            blockFailure.addSuppressed(releaseFailure);
        }
    }

    /**
     * INTERNAL:
     * Release the read lock at the end of a block, keeping the block's failure as the
     * one reported. See {@link #releaseDeferredLockAfter(Throwable)}.
     */
    public void releaseReadLockAfter(Throwable blockFailure) throws ConcurrencyException {
        if (blockFailure == null) {
            releaseReadLock();
            return;
        }
        try {
            releaseReadLock();
        } catch (RuntimeException | Error releaseFailure) {
            blockFailure.addSuppressed(releaseFailure);
        }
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
            lockManager.decrementDepth();
            return;
        }

        // If the set is null or empty, means there is no deferred lock for this thread, return.
        if (!lockManager.hasDeferredLock()) {
            lockManager.releaseActiveLocksOnThread();
            removeDeferredLockManager(currentThread);
            return;
        }

        // A cache-key wait on this thread may have consumed and restored an interrupt. Set it aside
        // while waiting for other threads to finish building, so the release completes instead of
        // failing at once, and give it back afterwards. An interrupt that arrives during the wait
        // still ends it with ConcurrencyException.waitWasInterrupted.
        final boolean restoredInterruptSetAside = setAsideRestoredInterrupt(lockManager);
        try {
            releaseDeferredLocksWhenBuildsComplete(currentThread, lockManager, readLockManager);
        } finally {
            if (restoredInterruptSetAside) {
                currentThread.interrupt();
            }
        }
    }

    /**
     * Wait until the threads this thread deferred on have finished building, then release this
     * thread's active locks and remove its deferred lock manager.
     */
    private void releaseDeferredLocksWhenBuildsComplete(Thread currentThread, DeferredLockManager lockManager,
                                                        ReadLockManager readLockManager) throws ConcurrencyException {
        lockManager.setIsThreadComplete(true);

        final long whileStartTimeMillis = System.currentTimeMillis();
        boolean releaseAllLocksAquiredByThreadAlreadyPerformed = false;
        boolean currentThreadRegisteredAsWaitingForisBuildObjectOnThreadComplete = false;

        clearJustificationWhyMethodIsBuildingObjectCompleteReturnsFalse();
        // Thread have three stages, one where they are doing work (i.e. building objects)
        // two where they are done their own work but may be waiting on other threads to finish their work,
        // and a third when they and all the threads they are waiting on are done.
        // This is essentially a busy wait to determine if all the other threads are done.
        while (true) {
            boolean isBuildObjectCompleteSlow = ConcurrencyUtil.SINGLETON.tooMuchTimeHasElapsed(whileStartTimeMillis, ConcurrencyUtil.SINGLETON.getBuildObjectCompleteWaitTime());
            try{
                // 2612538 - the default size of Map (32) is appropriate
                Map<Thread, Thread> recursiveSet = new IdentityHashMap<>();
                if (!lockManager.updateWaitingForBuilds(() -> !isBuildObjectOnThreadComplete(currentThread, recursiveSet, Arrays.asList(currentThread), isBuildObjectCompleteSlow))) {// Thread job done.
                    // Remove from debug metadata the fact that the current thread needed to wait
                    // for one or more build objects to be completed by other threads.
                    if(currentThreadRegisteredAsWaitingForisBuildObjectOnThreadComplete) {
                        THREADS_WAITING_TO_RELEASE_DEFERRED_LOCKS.remove(currentThread);
                    }
                    clearJustificationWhyMethodIsBuildingObjectCompleteReturnsFalse();
                    lockManager.releaseActiveLocksOnThread();
                    removeDeferredLockManager(currentThread);
                    AbstractSessionLog.getLog().log(SessionLog.FINER, SessionLog.CACHE, "deferred_locks_released", currentThread.getName());
                    return;
                } else {// Not done yet, wait and check again.
                    try {
                        // Add debug metadata to concurrency manager state
                        // The current thread will now be waiting for other threads to build the object(s) it could not acquire
                        if(!currentThreadRegisteredAsWaitingForisBuildObjectOnThreadComplete) {
                            currentThreadRegisteredAsWaitingForisBuildObjectOnThreadComplete = true;
                            THREADS_WAITING_TO_RELEASE_DEFERRED_LOCKS.add(currentThread);
                        }
                        Thread.sleep(20);
                        ConcurrencyUtil.SINGLETON.determineIfReleaseDeferredLockAppearsToBeDeadLocked(this, whileStartTimeMillis, lockManager, readLockManager, ConcurrencyUtil.SINGLETON.isAllowInterruptedExceptionFired());
                    } catch (InterruptedException interrupted) {
                        THREADS_WAITING_TO_RELEASE_DEFERRED_LOCKS.remove(currentThread);
                        AbstractSessionLog.getLog().logThrowable(SessionLog.SEVERE, SessionLog.CACHE, interrupted);
                        releaseAllLocksAcquiredByThread(lockManager);
                        releaseAllLocksAquiredByThreadAlreadyPerformed = true;
                        clearJustificationWhyMethodIsBuildingObjectCompleteReturnsFalse();
                        throw ConcurrencyException.waitWasInterrupted(interrupted.getMessage());
                    }
                }
            } catch (Error error) {
                if (!releaseAllLocksAquiredByThreadAlreadyPerformed) {
                    THREADS_WAITING_TO_RELEASE_DEFERRED_LOCKS.remove(currentThread);
                    AbstractSessionLog.getLog().logThrowable(SessionLog.SEVERE, SessionLog.CACHE, error);
                    releaseAllLocksAcquiredByThread(lockManager);
                    clearJustificationWhyMethodIsBuildingObjectCompleteReturnsFalse();
                }
                throw error;
            }
        }
    }

    /**
     * Decrement the number of readers. Used to allow concurrent reads.
     */
    public void releaseReadLock() throws ConcurrencyException {
        instanceLock.lock();
        try {
            if (this.numberOfReaders == 0) {
                this.numberOfFailedReleasesForReading++;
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
                    this.numberOfReaders--;
                    this.numberOfKeysReleasedForReading++;
                }
            }
            if (this.numberOfReaders == 0) {
                signalChange();
            }
        } finally {
            instanceLock.unlock();
        }
    }

    /**
     * Remove the deferred lock manager for the thread
     */
    public static DeferredLockManager removeDeferredLockManager(Thread thread) {
        return getDeferredLockManagers().remove(thread);
    }

    /**
     * INTERNAL:
     * Restore, on the current thread, an interrupt that a cache-key wait consumed, so the caller
     * still sees it. The interrupt belongs to this thread even if its deferred lock manager is later
     * moved to another thread to complete the transaction.
     * <p>
     * If the thread is inside a deferred-lock scope, its deferred lock manager records this, so that
     * the thread's own final {@link #releaseDeferredLock()} can wait for other threads to finish
     * building objects instead of failing at once because of an interrupt the thread already handled.
     * The record ends with that scope; outside one, nothing is recorded.
     */
    public static void restoreConsumedInterrupt() {
        Thread currentThread = Thread.currentThread();
        currentThread.interrupt();
        DeferredLockManager lockManager = getDeferredLockManager(currentThread);
        if (lockManager != null) {
            lockManager.setInterruptRestoredOn(currentThread);
        }
    }

    /**
     * If the current thread is still interrupted by an interrupt that {@link #restoreConsumedInterrupt()}
     * restored in this deferred-lock scope, clear it so a release can wait normally, and return
     * {@code true}; the caller must interrupt the thread again when the release ends. A manager that was
     * moved here from another thread does not count: its interrupt belongs to that thread.
     */
    private static boolean setAsideRestoredInterrupt(DeferredLockManager lockManager) {
        if (lockManager.getInterruptRestoredOn() != Thread.currentThread()) {
            return false;
        }
        lockManager.setInterruptRestoredOn(null);
        return Thread.interrupted();
    }

    /**
     * Set the active thread.
     */
    public void setActiveThread(Thread activeThread) {
        this.activeThread = activeThread;
    }

    /**
     * Set the current depth of the active thread.
     */
    protected void setDepth(int depth) {
        this.depth = depth;
    }

    /**
     * Count one more acquire of the active thread.
     */
    protected final void incrementDepth() {
        DEPTH.incrementAndGet(this);
    }

    /**
     * Count one release of the active thread.
     */
    protected final void decrementDepth() {
        DEPTH.decrementAndGet(this);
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
        this.numberOfReaders = numberOfReaders;
    }

    /**
     * Number of writers that want the lock.
     * This is used to ensure that a writer is not starved.
     */
    protected void setNumberOfWritersWaiting(int numberOfWritersWaiting) {
        this.numberOfWritersWaiting = numberOfWritersWaiting;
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

    /**
     * Same as {@link #putThreadAsWaitingToAcquireLockForReading(Thread, String)} for a thread that looks again at what
     * it needs once the wait ends. The wait is reported in the diagnostics, but is never taken for part of a cycle.
     * End it with {@link #removeThreadNoLongerWaitingToRetryToAcquireLockForReading(Thread)}.
     */
    public void putThreadAsWaitingToRetryToAcquireLockForReading(Thread currentThread, String methodName) {
        // Marked before it is registered and unmarked after, so the detector never sees it unmarked.
        THREADS_TO_WAIT_ON_ACQUIRE_READ_LOCK_THAT_RETRY.add(currentThread);
        putThreadAsWaitingToAcquireLockForReading(currentThread, methodName);
    }

    public void removeThreadNoLongerWaitingToRetryToAcquireLockForReading(Thread thread) {
        removeThreadNoLongerWaitingToAcquireLockForReading(thread);
        THREADS_TO_WAIT_ON_ACQUIRE_READ_LOCK_THAT_RETRY.remove(thread);
    }

    /** Getter for {@link #concurrencyManagerId} */
    public long getConcurrencyManagerId() {
        return concurrencyManagerId;
    }

    /** Getter for {@link #concurrencyManagerCreationTime} */
    public Date getConcurrencyManagerCreationDate() {
        return new Date(concurrencyManagerCreationTime);
    }

    /** Getter for {@link #numberOfKeysAcquiredForReading} */
    public long getTotalNumberOfKeysAcquiredForReading() {
        return numberOfKeysAcquiredForReading;
    }

    /** Getter for {@link #numberOfKeysReleasedForReading} */
    public long getTotalNumberOfKeysReleasedForReading() {
        return numberOfKeysReleasedForReading;
    }

    /** Getter for {@link #numberOfFailedReleasesForReading} */
    public long getTotalNumberOfKeysReleasedForReadingBlewUpExceptionDueToCacheKeyHavingReachedCounterZero() {
        return numberOfFailedReleasesForReading;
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
            // Like the static map of deferred locks, the map of read locks only keeps threads which hold one.
            if (readLockManager.isEmpty()) {
                getReadLockManagers().remove(currentThread);
            }
        } else {
            // We have a problem we do not want ever see a decrement on the number of readers if we
            // are not tracing one or more predecessor add read lock keys.
            // so we will put the error message into a fresh new read lock manager
            final int currentNumberOfReaders = this.numberOfReaders;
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
        ReadLockManager readLockManager = readLockManagers.get(thread);
        if (readLockManager == null) {
            readLockManager = new ReadLockManager();
            readLockManagers.put(thread, readLockManager);
        }
        return readLockManager;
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

    /**
     * Return the condition of the instance lock. The caller must hold the instance lock.
     */
    public Condition getInstanceLockCondition() {
        if (this.instanceLockCondition == null) {
            this.instanceLockCondition = this.instanceLock.newCondition();
        }
        return this.instanceLockCondition;
    }

    public boolean isCacheKey() {
        return false;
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
}
