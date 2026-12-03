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

// Contributors:
//     12/01/2026-6.0 Robert Patrick
//       - NestedOriginInterruptProbe, the review reproducer for issue 2861 in pull request 3072.
//     12/01/2026-6.0 Doug Clarke
//       - The probe adapted as a JUnit test, developed with assistance from Claude Code (Anthropic),
//         per the Eclipse Foundation generative AI policy.
package org.eclipse.persistence.testing.tests.junit.identitymaps;

import java.util.Collections;
import java.util.Objects;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;

import org.eclipse.persistence.config.MergeManagerOperationMode;
import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.internal.helper.ConcurrencyManager;
import org.eclipse.persistence.internal.helper.ConcurrencyUtil;
import org.eclipse.persistence.internal.helper.DeferredLockManager;
import org.eclipse.persistence.internal.helper.WriteLockManager;
import org.eclipse.persistence.internal.identitymaps.CacheKey;
import org.eclipse.persistence.internal.identitymaps.FullIdentityMap;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.internal.sessions.MergeManager;
import org.eclipse.persistence.sessions.DatabaseLogin;
import org.eclipse.persistence.sessions.server.ServerSession;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import static org.eclipse.persistence.testing.tests.junit.identitymaps.CacheKeyConcurrencyTest.HANG_GUARD_SECONDS;
import static org.junit.jupiter.api.Assertions.*;

/**
 * An interrupt consumed by the ORIGIN merge wait, nested inside the merge manager's deferred-lock
 * scope, must not break the enclosing deferred-lock cleanup.
 * <p>
 * Adapted from Robert Patrick's NestedOriginInterruptProbe, the reproducer he attached to his review of
 * pull request 3072. The producer holds a reference cache key. A reader opens an enclosing deferred-lock
 * scope, enters an ORIGIN lookup and is interrupted while waiting for the producer. Its local deferred
 * release only lowers the depth to one; the enclosing {@code WriteLockManager.releaseAllAcquiredLocks()}
 * must then keep waiting for the producer instead of failing with {@code ConcurrencyException} 2001,
 * even though the reader's interrupt has already been restored, complete normally once the producer
 * releases its key, and leave the interrupt visible to the caller.
 * No database is used.
 */
@Timeout(value = 120, unit = TimeUnit.SECONDS)
public class NestedOriginInterruptTest {

    private static final int MERGE_KEY_ID = 1;

    /** Records the reader's state when the enclosing cleanup releases the merge key. */
    static final class Observations {
        final CountDownLatch outerEntered = new CountDownLatch(1);
        volatile boolean interruptAtOuter;
        volatile int depthAtOuter;
    }

    public static class Entity {
        public int id;

        public Entity() {
        }

        Entity(int id) {
            this.id = id;
        }
    }

    /** Identity map whose keys report when the enclosing cleanup releases the merge key. */
    public static class ProbeMap extends FullIdentityMap {
        static volatile Observations observations;

        public ProbeMap(int size, ClassDescriptor descriptor, AbstractSession session, boolean isolated) {
            super(size, descriptor, session, isolated);
        }

        @Override
        public CacheKey createCacheKey(Object key, Object object, Object version, long readTime) {
            return new ProbeKey(key, object, version, readTime, isIsolated);
        }
    }

    static class ProbeKey extends CacheKey {
        ProbeKey(Object key, Object object, Object version, long readTime, boolean isolated) {
            super(key, object, version, readTime, isolated);
        }

        @Override
        public void releaseDeferredLock() {
            Observations observations = ProbeMap.observations;
            if (observations != null && Objects.equals(getKey(), MERGE_KEY_ID)) {
                observations.interruptAtOuter = Thread.currentThread().isInterrupted();
                DeferredLockManager manager = ConcurrencyManager.getDeferredLockManager(Thread.currentThread());
                observations.depthAtOuter = manager == null ? -1 : manager.getThreadDepth();
                observations.outerEntered.countDown();
            }
            super.releaseDeferredLock();
        }
    }

    static class ProbeSession extends ServerSession {
        ProbeSession() {
            super(new DatabaseLogin());
        }

        CacheKey resolve(Entity entity, ClassDescriptor descriptor, MergeManager merge) {
            return getCacheKeyFromTargetSessionForMerge(entity, descriptor.getObjectBuilder(), descriptor, merge);
        }
    }

    private static boolean hasFrame(Thread thread, String method) {
        for (StackTraceElement frame : thread.getStackTrace()) {
            if (frame.getMethodName().equals(method)) {
                return true;
            }
        }
        return false;
    }

    @Test
    public void enclosingCleanupWaitsForTheProducerAndKeepsTheInterrupt() throws Exception {
        String previousMode = ConcurrencyUtil.SINGLETON.getConcurrencyManagerAllowGetCacheKeyForMergeMode();
        ConcurrencyUtil.SINGLETON.setConcurrencyManagerAllowGetCacheKeyForMergeMode(MergeManagerOperationMode.ORIGIN);
        Observations observations = new Observations();
        ProbeMap.observations = observations;
        ProbeSession session = new ProbeSession();
        ClassDescriptor descriptor = new ClassDescriptor();
        descriptor.setJavaClass(Entity.class);
        descriptor.setTableName("NESTED_ORIGIN_INTERRUPT");
        descriptor.addPrimaryKeyFieldName("ID");
        descriptor.addDirectMapping("id", "ID");
        descriptor.setIdentityMapClass(ProbeMap.class);
        session.addDescriptor(descriptor);
        session.initializeDescriptors(Collections.singletonList(descriptor), false);
        Entity reference = new Entity(2);
        CacheKey producerKey = session.getIdentityMapAccessorInstance().acquireLockNoWait(2, Entity.class, false, descriptor);
        assertNotNull(producerKey, "Producer must acquire the reference key");

        AtomicReference<CacheKey> mergeKey = new AtomicReference<>();
        AtomicReference<Throwable> failure = new AtomicReference<>();
        boolean[] localReturned = new boolean[1];
        boolean[] interruptAtExit = new boolean[1];
        boolean[] managersAbsentAtExit = new boolean[1];
        Thread reader = new Thread(() -> {
            try {
                assertNull(ConcurrencyManager.getDeferredLockManager(Thread.currentThread()), "Clean starting thread");
                WriteLockManager locks = session.getIdentityMapAccessorInstance().getWriteLockManager();
                MergeManager merge = new MergeManager(session);
                merge.mergeIntoDistributedCache();
                mergeKey.set(locks.appendLock(MERGE_KEY_ID, new Entity(MERGE_KEY_ID), descriptor, merge, session));
                try {
                    CacheKey result = session.resolve(reference, descriptor, merge);
                    assertTrue(result == null || result.getObject() == null, "Interrupted local lookup must not invent an object");
                    localReturned[0] = true;
                } finally {
                    locks.releaseAllAcquiredLocks(merge);
                }
            } catch (Throwable t) {
                failure.set(t);
            } finally {
                interruptAtExit[0] = Thread.currentThread().isInterrupted();
                managersAbsentAtExit[0] = ConcurrencyManager.getDeferredLockManager(Thread.currentThread()) == null
                        && ConcurrencyManager.getReadLockManager(Thread.currentThread()) == null;
            }
        }, "nested-origin-reader");
        reader.setDaemon(true);
        try {
            reader.start();
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(HANG_GUARD_SECONDS);
            while (reader.isAlive() && System.nanoTime() < deadline) {
                Thread.State state = reader.getState();
                if ((state == Thread.State.WAITING || state == Thread.State.TIMED_WAITING)
                        && hasFrame(reader, "getCacheKeyFromTargetSessionForMerge")) {
                    break;
                }
                LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(1));
            }
            assertTrue(reader.isAlive() && hasFrame(reader, "getCacheKeyFromTargetSessionForMerge"), "Reader reached the ORIGIN wait");
            assertSame(Thread.currentThread(), producerKey.getActiveThread(), "Producer still holds its key before the interrupt");
            reader.interrupt();
            assertTrue(observations.outerEntered.await(HANG_GUARD_SECONDS, TimeUnit.SECONDS), "Enclosing release was reached");
            assertTrue(localReturned[0], "The interrupted local lookup returned to its caller");
            assertEquals(1, observations.depthAtOuter, "The local release must leave the enclosing depth at one");
            // The interrupt is restored on the reader as soon as the ORIGIN wait gives up; the enclosing
            // release must set it aside while it waits instead of failing because of it.
            assertTrue(observations.interruptAtOuter, "The interrupt is restored on the consuming thread straight away");

            // Keep the producer holding its key until the enclosing cleanup is seen waiting for it.
            boolean blockedAtOuter = false;
            deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(HANG_GUARD_SECONDS);
            while (reader.isAlive() && System.nanoTime() < deadline) {
                if (reader.getState() == Thread.State.TIMED_WAITING && hasFrame(reader, "releaseDeferredLock")
                        && (hasFrame(reader, "sleep") || hasFrame(reader, "sleepNanos"))) {
                    blockedAtOuter = true;
                    break;
                }
                LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(1));
            }
            assertTrue(blockedAtOuter, "Enclosing cleanup must wait for the producer, not fail: " + failure.get());
            assertSame(Thread.currentThread(), producerKey.getActiveThread(), "Producer held through the enclosing cleanup");
            producerKey.release();
            reader.join(TimeUnit.SECONDS.toMillis(HANG_GUARD_SECONDS));
            assertFalse(reader.isAlive(), "Reader terminated");

            assertNull(failure.get(), "The merge must complete normally");
            assertTrue(interruptAtExit[0], "The interrupt must be visible to the caller after the cleanup");
            assertTrue(managersAbsentAtExit[0], "Lock managers removed");
            for (CacheKey key : new CacheKey[] {producerKey, mergeKey.get()}) {
                assertNull(key.getActiveThread(), "Ownership cleared");
                assertEquals(0, key.getDepth(), "Depth cleared");
                assertEquals(0, key.getNumberOfReaders(), "Readers cleared");
            }
            AtomicReference<Throwable> freshFailure = new AtomicReference<>();
            Thread fresh = new Thread(() -> {
                try {
                    for (CacheKey key : new CacheKey[] {producerKey, mergeKey.get()}) {
                        assertTrue(key.getInstanceLock().tryLock(5, TimeUnit.SECONDS), "State lock free");
                        key.getInstanceLock().unlock();
                        assertTrue(key.acquireNoWait(), "A fresh thread reacquires the key");
                        key.release();
                    }
                    assertNull(ConcurrencyManager.getDeferredLockManager(Thread.currentThread()), "Fresh thread clean");
                } catch (Throwable t) {
                    freshFailure.set(t);
                }
            }, "nested-origin-reacquirer");
            fresh.start();
            fresh.join(TimeUnit.SECONDS.toMillis(HANG_GUARD_SECONDS));
            assertFalse(fresh.isAlive(), "Fresh thread terminated");
            assertNull(freshFailure.get(), "Fresh-thread reacquisition succeeded");
        } finally {
            if (producerKey.getActiveThread() == Thread.currentThread()) {
                producerKey.release();
            }
            if (reader.isAlive()) {
                reader.interrupt();
                reader.join(TimeUnit.SECONDS.toMillis(HANG_GUARD_SECONDS));
            }
            ProbeMap.observations = null;
            ConcurrencyUtil.SINGLETON.setConcurrencyManagerAllowGetCacheKeyForMergeMode(previousMode);
        }
    }
}
