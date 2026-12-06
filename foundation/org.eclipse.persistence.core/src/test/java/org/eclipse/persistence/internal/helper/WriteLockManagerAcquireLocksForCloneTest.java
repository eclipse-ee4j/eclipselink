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

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.exceptions.ConcurrencyException;
import org.eclipse.persistence.internal.identitymaps.CacheKey;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * Releasing the read locks in {@link WriteLockManager#acquireLocksForClone} - before every retry and when it gives
 * up - must attempt every release, and a failed release must reach the caller.
 *
 * @see <a href="https://github.com/eclipse-ee4j/eclipselink/issues/2609">issue 2609</a>
 */
public class WriteLockManagerAcquireLocksForCloneTest {

    private final ReadLockTestFixture fixture = new ReadLockTestFixture();

    @AfterEach
    public void cleanUp() {
        fixture.cleanUp();
    }

    private static int[] readers(CacheKey... keys) {
        int[] readers = new int[keys.length];
        for (int i = 0; i < keys.length; i++) {
            readers[i] = keys[i].getNumberOfReaders();
        }
        return readers;
    }

    private static void assertThreadNoLongerWaiting() {
        assertFalse(ConcurrencyManager.getThreadsToWaitOnAcquireReadLockSnapshot().containsKey(Thread.currentThread()),
                "the thread is no longer registered as waiting for a read lock");
    }

    @Test
    public void retryReleasesEveryLockAndPropagatesTheFailure() {
        CacheKey first = fixture.locked(1);
        CacheKey unreleasable = fixture.unreleasable(2);
        CacheKey drained = fixture.drained(3);
        CacheKey last = fixture.locked(4);
        ScriptedWriteLockManager manager = new ScriptedWriteLockManager()
                .round(lockedObjects -> lock(lockedObjects, fixture.free("busy"), first, unreleasable, drained, last))
                .round(lockedObjects -> null);

        RuntimeException failure = assertThrows(RuntimeException.class, manager::acquire);

        // The locks are kept in an IdentityHashMap, so either failure may come first.
        assertEquals(1, failure.getSuppressed().length);
        assertEquals(Set.of(IllegalStateException.class, ConcurrencyException.class),
                Set.of(failure.getClass(), failure.getSuppressed()[0].getClass()));
        assertArrayEquals(new int[] {0, 1, 0, 0}, readers(first, unreleasable, drained, last),
                "every key except the one whose release failed is free");
        assertEquals(1, manager.remainingRounds(), "no retry with a lock that could not be released");
        assertThreadNoLongerWaiting();
    }

    @Test
    public void failureKeepsTheCallersExceptionAndAttachesTheReleaseFailure() {
        CacheKey first = fixture.locked(1);
        CacheKey unreleasable = fixture.unreleasable(2);
        CacheKey last = fixture.locked(3);
        RuntimeException acquisitionFailure = new RuntimeException("acquisition failed");
        ScriptedWriteLockManager manager = new ScriptedWriteLockManager()
                .round(lockedObjects -> {
                    lock(lockedObjects, null, first, unreleasable, last);
                    throw acquisitionFailure;
                });

        RuntimeException failure = assertThrows(RuntimeException.class, manager::acquire);

        assertSame(acquisitionFailure, failure);
        assertEquals(1, failure.getSuppressed().length);
        assertInstanceOf(IllegalStateException.class, failure.getSuppressed()[0]);
        assertArrayEquals(new int[] {0, 1, 0}, readers(first, unreleasable, last));
    }

    @Test
    public void failureAfterARetryReleasesTheLocksOfTheLastRound() {
        CacheKey first = fixture.locked(1);
        CacheKey drained = fixture.locked(2);
        CacheKey last = fixture.locked(3);
        RuntimeException acquisitionFailure = new RuntimeException("acquisition failed");
        ScriptedWriteLockManager manager = new ScriptedWriteLockManager()
                .round(lockedObjects -> lock(lockedObjects, fixture.free("busy"), first))
                .round(lockedObjects -> {
                    lock(lockedObjects, null, drained, last);
                    drained.releaseReadLock();
                    throw acquisitionFailure;
                });

        RuntimeException failure = assertThrows(RuntimeException.class, manager::acquire);

        assertSame(acquisitionFailure, failure);
        assertEquals(1, failure.getSuppressed().length);
        assertInstanceOf(ConcurrencyException.class, failure.getSuppressed()[0]);
        assertArrayEquals(new int[] {0, 0, 0}, readers(first, drained, last));
        assertThreadNoLongerWaiting();
    }

    @Test
    public void retryReturnsTheLocksOfTheSuccessfulRound() {
        CacheKey first = fixture.free(1);
        CacheKey second = fixture.free(2);
        ScriptedWriteLockManager manager = new ScriptedWriteLockManager()
                .round(lockedObjects -> lock(lockedObjects, fixture.free("busy"), acquire(first), acquire(second)))
                .round(lockedObjects -> lock(lockedObjects, null, acquire(first), acquire(second)));

        Map<?, ?> lockedObjects = manager.acquire();

        assertEquals(2, lockedObjects.size());
        assertArrayEquals(new int[] {1, 1}, readers(first, second), "the first round's locks were released");
        assertThreadNoLongerWaiting();
    }

    private static CacheKey acquire(CacheKey key) {
        key.acquireReadLock();
        return key;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static CacheKey lock(Map lockedObjects, CacheKey toWaitOn, CacheKey... readLocked) {
        for (CacheKey key : readLocked) {
            lockedObjects.put(key.getKey(), key);
        }
        return toWaitOn;
    }

    /**
     * Replays one scripted round of {@link #acquireLockAndRelatedLocks} per attempt: each round puts its read-locked
     * keys into the map and returns the key to wait on, or {@code null} once every lock is held.
     */
    private static final class ScriptedWriteLockManager extends WriteLockManager {

        @SuppressWarnings("rawtypes")
        private final Deque<Function<Map, CacheKey>> rounds = new ArrayDeque<>();

        @SuppressWarnings("rawtypes")
        ScriptedWriteLockManager round(Function<Map, CacheKey> round) {
            rounds.add(round);
            return this;
        }

        int remainingRounds() {
            return rounds.size();
        }

        Map<?, ?> acquire() {
            return acquireLocksForClone(new Object(), null, null, null);
        }

        @Override
        @SuppressWarnings("rawtypes")
        public CacheKey acquireLockAndRelatedLocks(Object objectForClone, Map lockedObjects, Map refreshedObjects,
                CacheKey cacheKey, ClassDescriptor descriptor, AbstractSession cloningSession) {
            return rounds.removeFirst().apply(lockedObjects);
        }
    }
}
