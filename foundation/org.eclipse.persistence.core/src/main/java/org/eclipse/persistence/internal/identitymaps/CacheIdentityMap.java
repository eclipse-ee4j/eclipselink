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
//     12/22/2026-6.0 Doug Clarke
//       - Never wait for an entry's lock while holding the monitor of the list (issue 3166), developed with
//         assistance from Claude Code (Anthropic), per the Eclipse Foundation generative AI policy.
package org.eclipse.persistence.internal.identitymaps;

import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.internal.helper.ConcurrencyManager;
import org.eclipse.persistence.internal.helper.DeferredLockManager;
import org.eclipse.persistence.internal.sessions.AbstractSession;

/**
 * <p><b>Purpose</b>: A fixed size LRU cache<p>
 * Using a linked list as well as the map from the superclass a LRU cache is maintained.
 * When a get is executed the LRU list is updated and when a new object is inserted the object
 * at the start of the list is deleted (provided the maxSize has been reached).
 * <p><b>Responsibilities</b>:<ul>
 *    <li> Guarantees identity through primary key values
 *    <li> Keeps the LRU linked list updated.
 * </ul>
 * @since TOPLink/Java 1.0
 */
public class CacheIdentityMap extends FullIdentityMap {

    /** The value computed for this class before issue 3166, kept so the serialized form does not change. */
    private static final long serialVersionUID = -5078765305349064537L;

    /** Provide handles on the linked list */
    protected LinkedCacheKey first;

    /** Provide handles on the linked list */
    protected LinkedCacheKey last;

    public CacheIdentityMap(int size, ClassDescriptor descriptor, AbstractSession session, boolean isolated) {
        super(size, descriptor, session, isolated);
        this.first = new LinkedCacheKey(CacheId.EMPTY, null, null, 0, isIsolated);
        this.last = new LinkedCacheKey(CacheId.EMPTY, null, null, 0, isIsolated);
        this.first.setNext(this.last);
        this.last.setPrevious(this.first);
    }

    @Override
    public CacheKey createCacheKey(Object primaryKey, Object object, Object writeLockValue, long readTime) {
        return new LinkedCacheKey(primaryKey, object, writeLockValue, readTime, isIsolated);
    }

    /**
     * Reduces the size of the receiver down to the maxSize removing objects from the
     * start of the linked list.
     * @see #ensureFixedSize(CacheKey)
     */
    protected void ensureFixedSize() {
        ensureFixedSize(null);
    }

    /**
     * Reduces the size of the receiver down to the maxSize, evicting the least recently used
     * entries first.
     * <p>
     * Every lookup in this map needs the monitor of the list, so eviction never waits for an
     * entry's lock while it holds that monitor (issue 3166): an entry that another thread has
     * locked or is reading is in use and is skipped, and the next older entry is evicted instead.
     * If every entry is in use the map stays larger than maxSize until a later insert finds
     * entries to evict. An entry that the current thread is still building is skipped too: the
     * build registered it so that references back to it resolve to the same object, and evicting
     * it would read and build it again (issue 3250). Any other entry locked by the current thread,
     * for example by a commit that merges many objects, is evicted as before, because that never
     * waits and the map must still shrink.
     * @param newKey the entry just inserted, which is never evicted; may be null
     */
    protected void ensureFixedSize(CacheKey newKey) {
        // protect the case where someone attempts to break the cache by
        // setting max size to 0.
        synchronized (this.first) {
            LinkedCacheKey candidate = this.last.getPrevious();
            while (getMaxSize() > 0 && getSize() > getMaxSize() && candidate != this.first) {
                // Read the next candidate first, eviction unlinks this one.
                LinkedCacheKey previous = candidate.getPrevious();
                if (candidate != newKey) {
                    evict(candidate);
                }
                candidate = previous;
            }
        }
    }

    /**
     * Removes the entry from the map and the list if its lock can be acquired without waiting.
     * Callers of this method must synchronize on the start of the list (this.first).
     * @return true if the entry was evicted, false if it is in use by another thread
     */
    protected boolean evict(LinkedCacheKey key) {
        if (isBeingBuiltByCurrentThread(key) || !key.acquireNoWait()) {
            return false;
        }
        try {
            // Only this entry: another one may have replaced it for the same id. CacheKey.equals compares
            // the ids, so compare the instances here. Only a removal can change the entry between the two
            // calls, because putting an entry needs the monitor this thread holds.
            if (this.cacheKeys.get(key.getKey()) == key) {
                this.cacheKeys.remove(key.getKey(), key);
            }
            key.setOwningMap(null);
            key.setInvalidationState(CacheKey.CACHE_KEY_INVALID);
        } finally {
            key.release();
        }
        removeLink(key);
        return true;
    }

    /**
     * Whether the current thread holds the entry for an object build that is still in progress.
     * A build takes a deferred lock on each entry it registers (see
     * {@link ConcurrencyManager#acquireDeferredLock()}) and keeps it until the outermost build on
     * the thread is complete. A lock taken with {@link ConcurrencyManager#acquire()}, as a commit
     * does, is not a build lock.
     */
    private static boolean isBeingBuiltByCurrentThread(CacheKey key) {
        Thread currentThread = Thread.currentThread();
        if (key.getActiveThread() != currentThread) {
            return false;
        }
        DeferredLockManager lockManager = ConcurrencyManager.getDeferredLockManager(currentThread);
        if (lockManager == null) {
            return false;
        }
        // CacheKey.equals compares the ids, so look for this instance.
        for (ConcurrencyManager lock : lockManager.getActiveLocks()) {
            if (lock == key) {
                return true;
            }
        }
        return false;
    }

    /**
     * Access the object within the table for the given primaryKey.
     * Move the accessed key to the top of the order keys linked list to maintain LRU.
     * @param primaryKeys is the primary key for the object to search for.
     * @return the LinkedCacheKey or null if none found for primaryKey
     */
    @Override
    public CacheKey getCacheKey(Object primaryKeys, boolean forMerge) {
        LinkedCacheKey cacheKey = (LinkedCacheKey)super.getCacheKey(primaryKeys, forMerge);
        if (cacheKey != null) {
            synchronized (this.first) {
                // An entry that another thread removed after the lookup above is no longer in the list:
                // linking it again would leave it in the list without being in the map.
                if (cacheKey.getPrevious() != null) {
                    removeLink(cacheKey);
                    insertLink(cacheKey);
                }
            }
        }
        return cacheKey;
    }

    /**
     * Insert a new element into the linked list of LinkedCacheKeys.
     * New elements (Recently Used) are added at the end (last).
     * Callers of this method must synchronize on the start of the list (this.first).
     * @return the added LinkedCacheKey
     */
    protected LinkedCacheKey insertLink(LinkedCacheKey key) {
        if (key == null){
            return key;
        }
        this.first.getNext().setPrevious(key);
        key.setNext(this.first.getNext());
        key.setPrevious(this.first);
        this.first.setNext(key);
        return key;
    }

    /**
     * Also insert the link if the cacheKey is put.
     */
    @Override
    protected CacheKey putCacheKeyIfAbsent(CacheKey searchKey) {
        synchronized(this.first) {
            CacheKey cacheKey = super.putCacheKeyIfAbsent(searchKey);
            if (cacheKey == null) {
                insertLink((LinkedCacheKey)searchKey);
                ensureFixedSize(searchKey);
            }
            return cacheKey;
        }
    }

    /**
     * Remove the LinkedCacheKey from the cache as well as from the linked list.
     * The removal waits for the entry's lock, so it does so before taking the monitor of the list,
     * which every lookup in this map needs (issue 3166). Only this entry is removed from the map,
     * not another one cached for the same id after this one was evicted.
     * @return the object of the removed LinkedCacheKey.
     */
    @Override
    public Object remove(CacheKey key) {
        // The key may be null if was missing, just null should be returned in this case.
        if (key == null) {
            return null;
        }
        // Cache key needs to be locked when removing from the map.
        key.acquire();
        try {
            // Only this entry: if it was already evicted and another entry was cached for the same id,
            // that one stays. CacheKey.equals compares the ids, so compare the instances.
            this.cacheKeys.computeIfPresent(key.getKey(), (id, current) -> current == key ? null : current);
            key.setOwningMap(null);
            key.setInvalidationState(CacheKey.CACHE_KEY_INVALID);
        } finally {
            // Cache key needs to be released after removing from the map.
            key.release();
        }
        synchronized (this.first) {
            return removeLink((LinkedCacheKey)key).getObject();
        }
    }

    /**
     * Remove the LinkedCacheKey from the linked list.
     * Callers of this method must synchronize on the start of the list (this.first).
     * @return the removed LinkedCacheKey.
     */
    protected LinkedCacheKey removeLink(LinkedCacheKey key) {
        // callers of this method must be synchronized on this.first 
        if (key == null || key.getPrevious() == null || key.getNext() == null){
            //already removed by a competing thread, just return
            return key;
        }
        key.getPrevious().setNext(key.getNext());
        key.getNext().setPrevious(key.getPrevious());
        key.setNext(null);
        key.setPrevious(null);
        return key;
    }

    /**
     * INTERNAL:
     * This method will be used to update the max cache size, any objects exceeding the max cache size will
     * be remove from the cache. Please note that this does not remove the object from the identityMap, except in
     * the case of the CacheIdentityMap.
     */
    @Override
    public synchronized void updateMaxSize(int maxSize) {
        setMaxSize(maxSize);
        ensureFixedSize();
    }
}
