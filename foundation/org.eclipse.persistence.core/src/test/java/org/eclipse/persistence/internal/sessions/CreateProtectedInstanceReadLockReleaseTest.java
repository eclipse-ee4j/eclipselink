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
package org.eclipse.persistence.internal.sessions;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Function;

import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.descriptors.DescriptorEvent;
import org.eclipse.persistence.descriptors.DescriptorEventManager;
import org.eclipse.persistence.descriptors.RelationalDescriptor;
import org.eclipse.persistence.descriptors.copying.InstantiationCopyPolicy;
import org.eclipse.persistence.exceptions.ConcurrencyException;
import org.eclipse.persistence.internal.helper.ReadLockTestFixture;
import org.eclipse.persistence.internal.helper.WriteLockManager;
import org.eclipse.persistence.internal.identitymaps.CacheKey;
import org.eclipse.persistence.sessions.DatabaseLogin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * {@link AbstractSession#createProtectedInstanceFromCachedData} releases the read locks it took for the clone in a
 * {@code finally}. While the clone unwinds from a failed release - its own or a nested clone's - the queued
 * descriptor events must not run: a failing listener would replace the exception the caller must see. Otherwise the
 * events run as before, also after a clone that failed.
 *
 * @see <a href="https://github.com/eclipse-ee4j/eclipselink/issues/2609">issue 2609</a>
 */
public class CreateProtectedInstanceReadLockReleaseTest {

    private final ReadLockTestFixture fixture = new ReadLockTestFixture();

    private final RuntimeException cloneFailure = new RuntimeException("clone failed");
    private final RuntimeException listenerFailure = new RuntimeException("listener failed");
    private int listenerCalls;

    /** The shared cache of the parent session: object to cache key. */
    private final Map<Object, CacheKey> sharedCache = new IdentityHashMap<>();
    /** The read locks the parent's write lock manager hands out for a clone, per object. */
    private final Map<Object, Map<Object, CacheKey>> locksForClone = new IdentityHashMap<>();
    private final AbstractSession session = cloningSession();

    @AfterEach
    public void cleanUp() {
        fixture.cleanUp();
    }

    @Test
    public void releaseFailureSkipsTheDeferredEventsAndKeepsTheCloneFailure() {
        CacheKey first = fixture.locked(1);
        CacheKey drained = fixture.drained(2);
        CacheKey last = fixture.locked(3);
        Item cached = cachedWithLocks(first, drained, last);
        ClassDescriptor descriptor = descriptor(true, failingClone());
        session.deferEvent(event(cached, throwingListener()));

        RuntimeException failure = assertThrows(RuntimeException.class,
                () -> session.createProtectedInstanceFromCachedData(cached, null, descriptor));

        assertSame(cloneFailure, failure, "the clone failure reaches the caller");
        assertReleaseFailureSuppressed(failure);
        assertArrayEquals(new int[] {0, 0, 0}, readers(first, drained, last), "the key behind the drained one is free");
        assertEventStillQueued();
        assertNull(session.objectsLockedForClone);
    }

    /** The same for a descriptor without cascaded locks, which takes a single read lock on the shared cache key. */
    @Test
    public void failedSingleReleaseSkipsTheDeferredEventsAndKeepsTheCloneFailure() {
        Item cached = new Item();
        CacheKey sharedCacheKey = fixture.unreleasable(0);
        sharedCacheKey.setObject(cached);
        sharedCache.put(cached, sharedCacheKey);
        ClassDescriptor descriptor = descriptor(false, failingClone());
        session.deferEvent(event(cached, throwingListener()));

        RuntimeException failure = assertThrows(RuntimeException.class,
                () -> session.createProtectedInstanceFromCachedData(cached, null, descriptor));

        assertSame(cloneFailure, failure, "the clone failure reaches the caller");
        assertEquals(1, failure.getSuppressed().length);
        assertEquals(ReadLockTestFixture.UnreleasableCacheKey.MESSAGE, failure.getSuppressed()[0].getMessage());
        assertEventStillQueued();
    }

    /** Unchanged behaviour: a clone that fails, but releases every lock, still runs the deferred events. */
    @Test
    public void failedCloneWithoutReleaseFailureStillRunsTheDeferredEvents() {
        CacheKey first = fixture.locked(1);
        CacheKey last = fixture.locked(2);
        Item cached = cachedWithLocks(first, last);
        ClassDescriptor descriptor = descriptor(true, failingClone());
        session.deferEvent(event(cached, countingListener()));

        RuntimeException failure = assertThrows(RuntimeException.class,
                () -> session.createProtectedInstanceFromCachedData(cached, null, descriptor));

        assertSame(cloneFailure, failure);
        assertEquals(0, failure.getSuppressed().length);
        assertArrayEquals(new int[] {0, 0}, readers(first, last));
        assertEventExecuted();
        assertNull(session.objectsLockedForClone);
    }

    /**
     * The outer clone holds a single read lock; cloning it reaches a protected relationship, whose nested clone takes
     * a set of read locks, fails, and fails to release a drained key. The outer clone releases its own key
     * successfully while it unwinds, and must still not run the deferred events.
     */
    @Test
    public void nestedReleaseFailureKeepsTheDeferredEventsQueuedInTheOuterClone() {
        CacheKey first = fixture.locked(1);
        CacheKey drained = fixture.drained(2);
        CacheKey last = fixture.locked(3);
        Item inner = cachedWithLocks(first, drained, last);
        ClassDescriptor innerDescriptor = descriptor(true, failingClone());
        Item outer = new Item();
        CacheKey outerKey = sharedCacheKey(outer);
        ClassDescriptor outerDescriptor = descriptor(false, cloningSession -> {
            cloningSession.createProtectedInstanceFromCachedData(inner, null, innerDescriptor);
            return new Item();
        });
        session.deferEvent(event(outer, throwingListener()));

        RuntimeException failure = assertThrows(RuntimeException.class,
                () -> session.createProtectedInstanceFromCachedData(outer, null, outerDescriptor));

        assertSame(cloneFailure, failure, "the nested clone failure reaches the caller");
        assertReleaseFailureSuppressed(failure);
        assertEquals(0, outerKey.getNumberOfReaders(), "the outer key is free");
        assertArrayEquals(new int[] {0, 0, 0}, readers(first, drained, last), "the nested clone's keys are free");
        assertEventStillQueued();
        assertNull(session.objectsLockedForClone);
    }

    /** Unchanged behaviour: a nested clone that fails, but releases every lock, still runs the deferred events. */
    @Test
    public void nestedCloneFailureWithoutReleaseFailureStillRunsTheDeferredEvents() {
        CacheKey first = fixture.locked(1);
        CacheKey last = fixture.locked(2);
        Item inner = cachedWithLocks(first, last);
        ClassDescriptor innerDescriptor = descriptor(true, failingClone());
        Item outer = new Item();
        CacheKey outerKey = sharedCacheKey(outer);
        ClassDescriptor outerDescriptor = descriptor(false, cloningSession -> {
            cloningSession.createProtectedInstanceFromCachedData(inner, null, innerDescriptor);
            return new Item();
        });
        session.deferEvent(event(outer, countingListener()));

        RuntimeException failure = assertThrows(RuntimeException.class,
                () -> session.createProtectedInstanceFromCachedData(outer, null, outerDescriptor));

        assertSame(cloneFailure, failure);
        assertEquals(0, outerKey.getNumberOfReaders());
        assertArrayEquals(new int[] {0, 0}, readers(first, last));
        assertEventExecuted();
    }

    /** Once the clone that failed to release has unwound, a later clone that fails runs the deferred events again. */
    @Test
    public void releaseFailureDoesNotOutliveTheCloneThatUnwindsFromIt() {
        CacheKey drained = fixture.drained(1);
        Item failedRelease = cachedWithLocks(fixture.locked(2), drained);
        session.deferEvent(event(failedRelease, throwingListener()));
        assertThrows(RuntimeException.class, () -> session.createProtectedInstanceFromCachedData(
                failedRelease, null, descriptor(true, failingClone())));
        assertEventStillQueued();
        session.deferredEvents.clear();

        Item cached = cachedWithLocks(fixture.locked(3));
        session.deferEvent(event(cached, countingListener()));
        RuntimeException failure = assertThrows(RuntimeException.class,
                () -> session.createProtectedInstanceFromCachedData(cached, null, descriptor(true, failingClone())));

        assertSame(cloneFailure, failure);
        assertEventExecuted();
    }

    /** The nested clone may belong to another session on the same thread. */
    @Test
    public void nestedReleaseFailureInAnotherSessionKeepsTheDeferredEventsQueued() {
        CacheKey first = fixture.locked(1);
        CacheKey drained = fixture.drained(2);
        CacheKey last = fixture.locked(3);
        Item inner = cachedWithLocks(first, drained, last);
        ClassDescriptor innerDescriptor = descriptor(true, failingClone());
        AbstractSession otherSession = cloningSession();
        Item outer = new Item();
        CacheKey outerKey = sharedCacheKey(outer);
        ClassDescriptor outerDescriptor = descriptor(false, cloningSession -> {
            otherSession.createProtectedInstanceFromCachedData(inner, null, innerDescriptor);
            return new Item();
        });
        session.deferEvent(event(outer, throwingListener()));

        RuntimeException failure = assertThrows(RuntimeException.class,
                () -> session.createProtectedInstanceFromCachedData(outer, null, outerDescriptor));

        assertSame(cloneFailure, failure);
        assertReleaseFailureSuppressed(failure);
        assertEquals(0, outerKey.getNumberOfReaders());
        assertArrayEquals(new int[] {0, 0, 0}, readers(first, drained, last));
        assertEventStillQueued();
    }

    /** An outer clone that handles the nested failure and completes runs the deferred event exactly once. */
    @Test
    public void outerCloneThatHandlesANestedReleaseFailureRunsTheDeferredEventsOnce() {
        Item inner = cachedWithLocks(fixture.locked(1), fixture.drained(2));
        ClassDescriptor innerDescriptor = descriptor(true, failingClone());
        Item outer = new Item();
        sharedCacheKey(outer);
        ClassDescriptor outerDescriptor = descriptor(false, cloningSession -> {
            assertThrows(RuntimeException.class,
                    () -> cloningSession.createProtectedInstanceFromCachedData(inner, null, innerDescriptor));
            return new Item();
        });
        session.deferEvent(event(outer, countingListener()));

        session.createProtectedInstanceFromCachedData(outer, null, outerDescriptor);

        assertEventExecuted();
    }

    /** When both clones and every release succeed, the deferred event runs exactly once. */
    @Test
    public void nestedClonesThatSucceedRunTheDeferredEventsOnce() {
        CacheKey first = fixture.locked(1);
        CacheKey last = fixture.locked(2);
        Item inner = cachedWithLocks(first, last);
        ClassDescriptor innerDescriptor = descriptor(true, cloningSession -> new Item());
        Item outer = new Item();
        CacheKey outerKey = sharedCacheKey(outer);
        ClassDescriptor outerDescriptor = descriptor(false, cloningSession -> {
            cloningSession.createProtectedInstanceFromCachedData(inner, null, innerDescriptor);
            return new Item();
        });
        session.deferEvent(event(outer, countingListener()));

        Object clone = session.createProtectedInstanceFromCachedData(outer, null, outerDescriptor);

        assertInstanceOf(Item.class, clone);
        assertEquals(0, outerKey.getNumberOfReaders());
        assertArrayEquals(new int[] {0, 0}, readers(first, last));
        assertEventExecuted();
    }

    private void assertReleaseFailureSuppressed(RuntimeException failure) {
        assertEquals(1, failure.getSuppressed().length);
        ConcurrencyException releaseFailure = assertInstanceOf(ConcurrencyException.class, failure.getSuppressed()[0]);
        assertEquals(ConcurrencyException.SIGNAL_ATTEMPTED_BEFORE_WAIT, releaseFailure.getErrorCode());
    }

    private void assertEventExecuted() {
        assertEquals(1, listenerCalls, "the deferred event runs exactly once");
        assertEquals(0, session.deferredEvents.size());
    }

    private void assertEventStillQueued() {
        assertEquals(0, listenerCalls, "the deferred event is not executed");
        assertEquals(1, session.deferredEvents.size(), "the deferred event stays queued");
    }

    /** An object in the shared cache whose clone takes the given read locks, in the given release order. */
    private Item cachedWithLocks(CacheKey... keys) {
        Item cached = new Item();
        sharedCacheKey(cached);
        Map<Object, CacheKey> lockedObjects = new LinkedHashMap<>();
        for (CacheKey key : keys) {
            lockedObjects.put(key.getKey(), key);
        }
        locksForClone.put(cached, lockedObjects);
        return cached;
    }

    private CacheKey sharedCacheKey(Object cached) {
        CacheKey key = new CacheKey(sharedCache.size(), cached, null);
        sharedCache.put(cached, key);
        return key;
    }

    /** A descriptor whose working copy clone is built by {@code clone}. */
    private static ClassDescriptor descriptor(boolean cascadedLocks, Function<AbstractSession, Object> clone) {
        RelationalDescriptor descriptor = new RelationalDescriptor();
        descriptor.setJavaClass(Item.class);
        descriptor.setShouldAcquireCascadedLocks(cascadedLocks);
        descriptor.setCopyPolicy(new InstantiationCopyPolicy() {
            @Override
            public Object buildWorkingCopyClone(Object domainObject, org.eclipse.persistence.sessions.Session session) {
                return clone.apply((AbstractSession) session);
            }
        });
        return descriptor;
    }

    private Function<AbstractSession, Object> failingClone() {
        return cloningSession -> {
            throw cloneFailure;
        };
    }

    private DescriptorEventManager countingListener() {
        return listener(false);
    }

    private DescriptorEventManager throwingListener() {
        return listener(true);
    }

    private DescriptorEventManager listener(boolean throwing) {
        return new DescriptorEventManager() {
            @Override
            public void executeEvent(DescriptorEvent event) {
                listenerCalls++;
                if (throwing) {
                    throw listenerFailure;
                }
            }
        };
    }

    /** A post clone event for {@code source}, delivered to {@code listener}. */
    private static DescriptorEvent event(Object source, DescriptorEventManager listener) {
        RelationalDescriptor descriptor = new RelationalDescriptor();
        descriptor.setJavaClass(Item.class);
        descriptor.setEventManager(listener);
        DescriptorEvent event = new DescriptorEvent(source);
        event.setDescriptor(descriptor);
        event.setEventCode(DescriptorEventManager.PostCloneEvent);
        return event;
    }

    /**
     * A session whose parent holds {@link #sharedCache} and whose write lock manager hands out
     * {@link #locksForClone}; the session's own cache stays empty.
     */
    private AbstractSession cloningSession() {
        DatabaseSessionImpl parent = new DatabaseSessionImpl(new DatabaseLogin());
        WriteLockManager writeLockManager = new WriteLockManager() {
            @Override
            @SuppressWarnings("rawtypes")
            public Map acquireLocksForClone(Object objectForClone, ClassDescriptor descriptor, CacheKey cacheKey,
                    AbstractSession cloningSession) {
                return locksForClone.get(objectForClone);
            }
        };
        parent.identityMapAccessor = new IdentityMapAccessor(parent) {
            @Override
            public CacheKey getCacheKeyForObject(Object object) {
                return sharedCache.get(object);
            }

            @Override
            public WriteLockManager getWriteLockManager() {
                return writeLockManager;
            }
        };

        DatabaseSessionImpl cloning = new DatabaseSessionImpl(new DatabaseLogin()) {
            @Override
            public AbstractSession getParent() {
                return parent;
            }
        };
        cloning.identityMapAccessor = new IdentityMapAccessor(cloning) {
            @Override
            public CacheKey getCacheKeyForObject(Object object) {
                return null;
            }

            @Override
            public Object putInIdentityMap(Object object, Object key, Object writeLockValue, long readTime,
                    ClassDescriptor descriptor) {
                return object;
            }
        };
        return cloning;
    }

    private static int[] readers(CacheKey... keys) {
        int[] readers = new int[keys.length];
        for (int i = 0; i < keys.length; i++) {
            readers[i] = keys[i].getNumberOfReaders();
        }
        return readers;
    }

    public static class Item {
    }
}
