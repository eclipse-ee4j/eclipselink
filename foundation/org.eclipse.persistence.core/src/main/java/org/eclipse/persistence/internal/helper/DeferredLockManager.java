/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation.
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

import org.eclipse.persistence.internal.identitymaps.CacheKey;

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
     * Interceptors delegate release to their wrapped key, but inherit a separate depth.
     */
    private static ConcurrencyManager lockFor(ConcurrencyManager manager) {
        while (manager instanceof CacheKey) {
            CacheKey wrapped = ((CacheKey) manager).getWrappedCacheKey();
            if (wrapped == manager) {
                break;
            }
            manager = wrapped;
        }
        return manager;
    }

    /**
     * Release each recorded hold once, even when error recovery resumes cleanup.
     */
    public void releaseActiveLocksOnThread() {
        Vector<ConcurrencyManager> activeLocks = getActiveLocks();
        if (activeLocks.size() > 1) {
            // Limit duplicate listings before releasing anything. A later writer can
            // acquire a key as soon as its last hold is released.
            Map<ConcurrencyManager, Integer> listed = new IdentityHashMap<>();
            activeLocks.removeIf(manager -> {
                ConcurrencyManager key = lockFor(manager);
                return listed.merge(key, 1, Integer::sum) > key.getDepth();
            });
        }

        int completed = 0;
        try {
            for (Enumeration<ConcurrencyManager> locks = activeLocks.elements(); locks.hasMoreElements();) {
                ConcurrencyManager manager = locks.nextElement();
                ConcurrencyManager key = lockFor(manager);
                int depth = key.getDepth();
                if (depth > 0) {
                    Thread owner = key.getActiveThread();
                    try {
                        manager.release();
                    } catch (RuntimeException | Error failure) {
                        // Another writer can acquire the key at the same depth before an interceptor fails.
                        if (key.getDepth() < depth || key.getActiveThread() != owner) {
                            completed++;
                        }
                        throw failure;
                    }
                }
                completed++;
            }
        } finally {
            // A retry must see only the unfinished entries.
            if (completed == activeLocks.size()) {
                activeLocks.clear();
            } else if (completed > 0) {
                activeLocks.subList(0, completed).clear();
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
     * set if the thread is complete in the given DLM
     */
    public void setIsThreadComplete(boolean isThreadComplete) {
        this.isThreadComplete = isThreadComplete;
    }
}
