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

import java.util.LinkedHashMap;
import java.util.Map;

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
import org.eclipse.persistence.sessions.Session;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * {@link AbstractSession#createProtectedInstanceFromCachedData} releases the read locks it took for the clone in a
 * {@code finally}. When one of those releases fails, the queued descriptor events must not run: a failing listener
 * would replace both the exception the clone is propagating and the release failure.
 *
 * @see <a href="https://github.com/eclipse-ee4j/eclipselink/issues/2609">issue 2609</a>
 */
public class CreateProtectedInstanceReadLockReleaseTest {

    private final ReadLockTestFixture fixture = new ReadLockTestFixture();

    private final RuntimeException cloneFailure = new RuntimeException("clone failed");
    private final RuntimeException listenerFailure = new RuntimeException("listener failed");
    private int listenerCalls;

    @AfterEach
    public void cleanUp() {
        fixture.cleanUp();
    }

    @Test
    public void releaseFailureSkipsTheDeferredEventsAndKeepsTheCloneFailure() {
        CacheKey first = fixture.locked(1);
        CacheKey drained = fixture.drained(2);
        CacheKey last = fixture.locked(3);
        Item cached = new Item();
        ClassDescriptor descriptor = descriptor(true);
        AbstractSession session = cloningSession(new CacheKey(0, cached, null), lockedForClone(first, drained, last));
        session.deferEvent(event(cached, descriptor));

        RuntimeException failure = assertThrows(RuntimeException.class,
                () -> session.createProtectedInstanceFromCachedData(cached, null, descriptor));

        assertSame(cloneFailure, failure, "the clone failure reaches the caller");
        assertEquals(1, failure.getSuppressed().length);
        ConcurrencyException releaseFailure = assertInstanceOf(ConcurrencyException.class, failure.getSuppressed()[0]);
        assertEquals(ConcurrencyException.SIGNAL_ATTEMPTED_BEFORE_WAIT, releaseFailure.getErrorCode());
        assertArrayEquals(new int[] {0, 0, 0}, readers(first, drained, last), "the key behind the drained one is free");
        assertEquals(0, listenerCalls, "the deferred event is not executed");
        assertNull(session.objectsLockedForClone);
    }

    /** The same for a descriptor without cascaded locks, which takes a single read lock on the shared cache key. */
    @Test
    public void failedSingleReleaseSkipsTheDeferredEventsAndKeepsTheCloneFailure() {
        Item cached = new Item();
        CacheKey sharedCacheKey = fixture.unreleasable(0);
        sharedCacheKey.setObject(cached);
        ClassDescriptor descriptor = descriptor(true);
        descriptor.setShouldAcquireCascadedLocks(false);
        AbstractSession session = cloningSession(sharedCacheKey, Map.of());
        session.deferEvent(event(cached, descriptor));

        RuntimeException failure = assertThrows(RuntimeException.class,
                () -> session.createProtectedInstanceFromCachedData(cached, null, descriptor));

        assertSame(cloneFailure, failure, "the clone failure reaches the caller");
        assertEquals(1, failure.getSuppressed().length);
        assertEquals(ReadLockTestFixture.UnreleasableCacheKey.MESSAGE, failure.getSuppressed()[0].getMessage());
        assertEquals(0, listenerCalls, "the deferred event is not executed");
    }

    /** Unchanged behaviour: once every lock is released, the deferred events run before the clone failure propagates. */
    @Test
    public void deferredEventsStillRunWhenEveryLockIsReleased() {
        CacheKey first = fixture.locked(1);
        CacheKey last = fixture.locked(2);
        Item cached = new Item();
        ClassDescriptor descriptor = descriptor(false);
        AbstractSession session = cloningSession(new CacheKey(0, cached, null), lockedForClone(first, last));
        session.deferEvent(event(cached, descriptor));

        RuntimeException failure = assertThrows(RuntimeException.class,
                () -> session.createProtectedInstanceFromCachedData(cached, null, descriptor));

        assertSame(cloneFailure, failure);
        assertEquals(0, failure.getSuppressed().length);
        assertArrayEquals(new int[] {0, 0}, readers(first, last));
        assertEquals(1, listenerCalls);
        assertNull(session.objectsLockedForClone);
    }

    /**
     * A descriptor that acquires cascaded locks, whose clone always fails, and whose event manager counts the
     * events it executes - and throws on them if {@code listenerThrows}.
     */
    private ClassDescriptor descriptor(boolean listenerThrows) {
        RelationalDescriptor descriptor = new RelationalDescriptor();
        descriptor.setJavaClass(Item.class);
        descriptor.setShouldAcquireCascadedLocks(true);
        descriptor.setCopyPolicy(new InstantiationCopyPolicy() {
            @Override
            public Object buildWorkingCopyClone(Object domainObject, Session session) {
                throw cloneFailure;
            }
        });
        descriptor.setEventManager(new DescriptorEventManager() {
            @Override
            public void executeEvent(DescriptorEvent event) {
                listenerCalls++;
                if (listenerThrows) {
                    throw listenerFailure;
                }
            }
        });
        return descriptor;
    }

    private static DescriptorEvent event(Object source, ClassDescriptor descriptor) {
        DescriptorEvent event = new DescriptorEvent(source);
        event.setDescriptor(descriptor);
        event.setEventCode(DescriptorEventManager.PostCloneEvent);
        return event;
    }

    /**
     * A session whose parent holds {@code sharedCacheKey} in its shared cache and whose write lock manager hands out
     * {@code lockedForClone} as the read locks of the clone; the session's own cache is empty.
     */
    private static AbstractSession cloningSession(CacheKey sharedCacheKey, Map<Object, CacheKey> lockedForClone) {
        DatabaseSessionImpl parent = new DatabaseSessionImpl(new DatabaseLogin());
        WriteLockManager writeLockManager = new WriteLockManager() {
            @Override
            @SuppressWarnings("rawtypes")
            public Map acquireLocksForClone(Object objectForClone, ClassDescriptor descriptor, CacheKey cacheKey,
                    AbstractSession cloningSession) {
                return lockedForClone;
            }
        };
        parent.identityMapAccessor = new IdentityMapAccessor(parent) {
            @Override
            public CacheKey getCacheKeyForObject(Object object) {
                return sharedCacheKey;
            }

            @Override
            public WriteLockManager getWriteLockManager() {
                return writeLockManager;
            }
        };

        DatabaseSessionImpl session = new DatabaseSessionImpl(new DatabaseLogin()) {
            @Override
            public AbstractSession getParent() {
                return parent;
            }
        };
        session.identityMapAccessor = new IdentityMapAccessor(session) {
            @Override
            public CacheKey getCacheKeyForObject(Object object) {
                return null;
            }
        };
        return session;
    }

    /** The keys in the given release order. */
    private static Map<Object, CacheKey> lockedForClone(CacheKey... keys) {
        Map<Object, CacheKey> lockedObjects = new LinkedHashMap<>();
        for (CacheKey key : keys) {
            lockedObjects.put(key.getKey(), key);
        }
        return lockedObjects;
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
