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

import java.util.ArrayList;
import java.util.List;

import org.eclipse.persistence.internal.identitymaps.CacheKey;

/**
 * Creates read-locked cache keys for one test and takes every one of them down again afterwards, together with
 * the per-thread tracking state their locks left behind, so that no test leaks a reader into the next one.
 * {@link #cleanUp()} fails if a root clone was left open on the thread.
 */
public final class ReadLockTestFixture {

    private final List<CacheKey> keys = new ArrayList<>();

    /** A cache key read-locked once by the current thread. */
    public CacheKey locked(Object primaryKey) {
        CacheKey key = track(new CacheKey(primaryKey));
        key.acquireReadLock();
        return key;
    }

    /**
     * A cache key that was read-locked for the clone, but has meanwhile been taken down to zero readers by
     * somebody else. Releasing it once more raises {@code ConcurrencyException.signalAttemptedBeforeWait()}.
     */
    public CacheKey drained(Object primaryKey) {
        CacheKey key = locked(primaryKey);
        key.releaseReadLock();
        return key;
    }

    /** A read-locked cache key whose release fails before it takes the reader away. */
    public UnreleasableCacheKey unreleasable(Object primaryKey) {
        UnreleasableCacheKey key = track(new UnreleasableCacheKey(primaryKey));
        key.acquireReadLock();
        return key;
    }

    /** A cache key nobody holds; waiting on it returns at once. */
    public CacheKey free(Object primaryKey) {
        return track(new CacheKey(primaryKey));
    }

    /** Release every reader the keys still have and drop the current thread's read lock tracking. */
    public void cleanUp() {
        for (CacheKey key : keys) {
            while (key.getNumberOfReaders() > 0) {
                if (key instanceof UnreleasableCacheKey unreleasable) {
                    unreleasable.reallyReleaseReadLock();
                } else {
                    key.releaseReadLock();
                }
            }
        }
        keys.clear();
        ConcurrencyManager.getReadLockManagers().remove(Thread.currentThread());
        boolean rootCloneLeftOpen = ReadLockReleaser.isInRootClone();
        ReadLockReleaser.clearRootClones();
        if (rootCloneLeftOpen) {
            throw new AssertionError("a root clone was left open on the thread");
        }
    }

    /** Whether a root clone is open on the current thread - for tests that clone on another thread. */
    public static boolean isRootCloneOpen() {
        return ReadLockReleaser.isInRootClone();
    }

    private <T extends CacheKey> T track(T key) {
        keys.add(key);
        return key;
    }

    public static final class UnreleasableCacheKey extends CacheKey {

        private static final long serialVersionUID = 1L;

        public static final String MESSAGE = "release failed before unlocking";

        UnreleasableCacheKey(Object primaryKey) {
            super(primaryKey);
        }

        @Override
        public void releaseReadLock() {
            throw new IllegalStateException(MESSAGE);
        }

        void reallyReleaseReadLock() {
            super.releaseReadLock();
        }
    }
}
