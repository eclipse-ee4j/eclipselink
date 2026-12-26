/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation. All rights reserved.
 * Copyright (c) 2020, 2026 Oracle and/or its affiliates. All rights reserved.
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

import org.eclipse.persistence.internal.helper.type.ReadLockAcquisitionMetadata;
import org.eclipse.persistence.internal.identitymaps.CacheKey;
import org.eclipse.persistence.logging.AbstractSessionLog;
import org.eclipse.persistence.logging.SessionLog;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Read locks one thread has acquired on cache keys, for stuck-thread dumps.
 * <p>
 * Held locks are a newest-to-oldest chain indexed by cache-key instance. Release unlinks that instance in constant
 * time. It does not use {@link CacheKey#equals}, which compares primary keys and would drop a different instance.
 */
public class ReadLockManager {

    /** One acquisition. {@code newer} is toward the head of the chain. */
    private static final class HeldReadLock {
        private final long threadId;
        private final ConcurrencyManager manager;
        private final ReadLockAcquisitionMetadata metadata;
        private HeldReadLock newer;
        private HeldReadLock older;

        private HeldReadLock(long threadId, ConcurrencyManager manager, ReadLockAcquisitionMetadata metadata) {
            this.threadId = threadId;
            this.manager = manager;
            this.metadata = metadata;
        }
    }

    /** Newest acquisition. Earlier acquisitions are linked toward the tail. */
    private HeldReadLock newest;

    /**
     * Acquisitions of one cache-key instance, oldest at the front and newest at the back.
     * Identity, not primary-key equality, so two keys with the same id stay distinct. Touched only while
     * {@link #instanceLock} is held.
     */
    private final IdentityHashMap<ConcurrencyManager, ArrayDeque<HeldReadLock>> locksByInstance = new IdentityHashMap<>(2);

    /**
     * How many read locks each thread id still holds. No entry means problem 02, without walking the chain.
     * A zero count drops the entry.
     */
    private final Map<Long, Integer> acquisitionsByThreadId = new HashMap<>(2);

    /**
     * This is a field that will never be cleared. It will be getting ADDs if any problem is detected when we try remove
     * a read lock from our tracing.
     */
    private final List<String> removeReadLockProblemsDetected = new ArrayList<>();

    private final Lock instanceLock = new ReentrantLock();

    /**
     * add a concurrency manager as deferred locks to the DLM
     */
    public void addReadLock(ConcurrencyManager concurrencyManager) {
        instanceLock.lock();
        try {
            final long currentThreadId = Thread.currentThread().getId();
            ReadLockAcquisitionMetadata readLockAcquisitionMetadata = ConcurrencyUtil.SINGLETON.createReadLockAcquisitionMetadata(concurrencyManager);
            if (concurrencyManager.isCacheKey()) {
                Object primaryKey = ((CacheKey)concurrencyManager).getKey();
                if (primaryKey == null) {
                    AbstractSessionLog.getLog().log(SessionLog.WARNING, SessionLog.CACHE, "cache_key_null_read_lock_manager", new Object[] {concurrencyManager.toString()}, true);
                }
            }
            HeldReadLock node = new HeldReadLock(currentThreadId, concurrencyManager, readLockAcquisitionMetadata);
            linkAsNewest(node);
            acquisitionsOf(concurrencyManager).addLast(node);
            acquisitionsByThreadId.merge(currentThreadId, 1, Integer::sum);
        } finally {
            instanceLock.unlock();
        }
    }

    /**
     * During normal operation of the concurrency manager, each time a cache key is decrement in the number of readers,
     * so must the corresponding read lock manager of the thread be told let go of the cache key object acquired for
     * reading.
     *
     * @param concurrencyManager
     *            the concurrency cache key that is about to be decrement in number of readers.
     */
    public void removeReadLock(ConcurrencyManager concurrencyManager) {
        instanceLock.lock();
        try {
            final long currentThreadId = Thread.currentThread().getId();
            Integer heldCount = acquisitionsByThreadId.get(currentThreadId);
            if (heldCount == null) {
                String errorMessage = ConcurrencyUtil.SINGLETON.readLockManagerProblem02ReadLockManageHasNoEntriesForThread(concurrencyManager, currentThreadId);
                removeReadLockProblemsDetected.add(errorMessage);
                return;
            }

            ArrayDeque<HeldReadLock> held = locksByInstance.get(concurrencyManager);
            HeldReadLock node = removeNewestForThread(held, currentThreadId);
            if (node == null) {
                String errorMessage = ConcurrencyUtil.SINGLETON.readLockManagerProblem03ReadLockManageHasNoEntriesForThread(concurrencyManager, currentThreadId);
                removeReadLockProblemsDetected.add(errorMessage);
                return;
            }
            unlink(node);
            if (held.isEmpty()) {
                locksByInstance.remove(concurrencyManager);
            }
            int remaining = heldCount - 1;
            if (remaining == 0) {
                acquisitionsByThreadId.remove(currentThreadId);
            } else {
                acquisitionsByThreadId.put(currentThreadId, remaining);
            }
        } finally {
            instanceLock.unlock();
        }
    }

    /**
     * Cache keys this thread holds for reading, newest first. The list is a snapshot taken under the lock.
     */
    public List<ConcurrencyManager> getReadLocks() {
        instanceLock.lock();
        try {
            List<ConcurrencyManager> snapshot = new ArrayList<>();
            for (HeldReadLock node = newest; node != null; node = node.older) {
                snapshot.add(node.manager);
            }
            return Collections.unmodifiableList(snapshot);
        } finally {
            instanceLock.unlock();
        }
    }

    /**
     * Allow the concurrency manager to directly pump a message stating that there was a problem while decrementing the
     * number of readers.
     *
     * @param problemDetected
     *            the detected problem
     */
    public void addRemoveReadLockProblemsDetected(String problemDetected) {
        instanceLock.lock();
        try {
            removeReadLockProblemsDetected.add(problemDetected);
        } finally {
            instanceLock.unlock();
        }
    }

    /**
     * Newest-first snapshot of acquisition metadata, grouped by thread id. Index 0 for a thread is its latest
     * acquisition. Not a live view of the chain.
     */
    public Map<Long, List<ReadLockAcquisitionMetadata>> getMapThreadToReadLockAcquisitionMetadata() {
        instanceLock.lock();
        try {
            Map<Long, List<ReadLockAcquisitionMetadata>> snapshot = new LinkedHashMap<>();
            for (HeldReadLock node = newest; node != null; node = node.older) {
                snapshot.computeIfAbsent(node.threadId, id -> new ArrayList<>()).add(node.metadata);
            }
            return snapshot;
        } finally {
            instanceLock.unlock();
        }
    }

    /** Getter for {@link #removeReadLockProblemsDetected} */
    public List<String> getRemoveReadLockProblemsDetected() {
        return removeReadLockProblemsDetected;
    }

    /**
     * True if the tracing the data on the object has been completely removed. If this is the case it is perfectly fine
     * to remove the read lock manager from from the hash map of Thread To tis ReadLockManager Tracing.
     *
     * @return true if the current read lock manger contains no information about acquired locks that were never
     *         released or any errors detected while attempting to remove a cache key. If there is any error detected or
     *         any read lock acquired in the tracing we definitely do not want this object instance to be thrown out
     *         from our main tracing. It is probably revealing problems in read lock acquisition and released.
     */
    public boolean isEmpty() {
        instanceLock.lock();
        try {
            return newest == null && removeReadLockProblemsDetected.isEmpty();
        } finally {
            instanceLock.unlock();
        }
    }

    /**
     * Create a new instance {@link ReadLockManager} that is in all regards
     * equal to the current instance.
     *
     * <P> USE CASE: <br>
     * This method is meant to be used by algorithms
     * that want to dump a snapshot of the current state of the system
     * or to go about doing
     */
    @Override
    public ReadLockManager clone() {
        instanceLock.lock();
        try {
            ReadLockManager clone = new ReadLockManager();
            // Newest to oldest. addFirst puts the newest acquisition of an instance at the back of its deque.
            HeldReadLock previousCopy = null;
            for (HeldReadLock node = newest; node != null; node = node.older) {
                HeldReadLock copy = new HeldReadLock(node.threadId, node.manager, node.metadata);
                if (previousCopy == null) {
                    clone.newest = copy;
                } else {
                    previousCopy.older = copy;
                    copy.newer = previousCopy;
                }
                previousCopy = copy;
                clone.acquisitionsOf(copy.manager).addFirst(copy);
                clone.acquisitionsByThreadId.merge(copy.threadId, 1, Integer::sum);
            }
            clone.removeReadLockProblemsDetected.addAll(this.removeReadLockProblemsDetected);
            return clone;
        } finally {
            instanceLock.unlock();
        }
    }

    private ArrayDeque<HeldReadLock> acquisitionsOf(ConcurrencyManager manager) {
        ArrayDeque<HeldReadLock> held = locksByInstance.get(manager);
        if (held == null) {
            held = new ArrayDeque<>(1);
            locksByInstance.put(manager, held);
        }
        return held;
    }

    /**
     * The last deque entry is the newest acquisition of this instance. This manager belongs to one thread, so that
     * entry is the one to drop. A different thread id, if one was recorded, is taken from the same end.
     */
    private static HeldReadLock removeNewestForThread(ArrayDeque<HeldReadLock> held, long threadId) {
        if (held == null || held.isEmpty()) {
            return null;
        }
        if (held.peekLast().threadId == threadId) {
            return held.removeLast();
        }
        Iterator<HeldReadLock> newestFirst = held.descendingIterator();
        while (newestFirst.hasNext()) {
            HeldReadLock node = newestFirst.next();
            if (node.threadId == threadId) {
                newestFirst.remove();
                return node;
            }
        }
        return null;
    }

    private void linkAsNewest(HeldReadLock node) {
        node.newer = null;
        node.older = newest;
        if (newest != null) {
            newest.newer = node;
        }
        newest = node;
    }

    private void unlink(HeldReadLock node) {
        if (node.newer != null) {
            node.newer.older = node.older;
        } else {
            newest = node.older;
        }
        if (node.older != null) {
            node.older.newer = node.newer;
        }
        node.newer = null;
        node.older = null;
    }
}
