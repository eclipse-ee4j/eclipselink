/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License v. 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0,
 * or the Eclipse Distribution License v. 1.0 which is available at
 * http://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: EPL-2.0 OR BSD-3-Clause
 */

package org.eclipse.persistence.testing.tests.junit.helper;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.exceptions.ConcurrencyException;
import org.eclipse.persistence.internal.helper.ConcurrencyManager;
import org.eclipse.persistence.internal.identitymaps.CacheKey;
import org.eclipse.persistence.internal.identitymaps.FullIdentityMap;
import org.eclipse.persistence.internal.sessions.DatabaseSessionImpl;
import org.eclipse.persistence.sessions.DatabaseLogin;
import org.eclipse.persistence.sessions.Project;
import org.eclipse.persistence.sessions.UnitOfWork;
import org.junit.Test;

/**
 * A reader already inside the deferred wait must finish after both builders are gone.
 * A cache miss is accepted. The public cache and unit-of-work calls must not throw.
 */
public class InterruptedLookupTest {
    public static final class Item {
        public long id = 1L;
        public String name;
    }

    private static void awaitDeferredWait(Thread worker) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!ConcurrencyManager.getThreadsWaitingToReleaseDeferredLocksSnapshot().contains(worker)) {
            assertTrue("No deferred wait", System.nanoTime() < deadline);
            Thread.sleep(1);
        }
    }

    private static void failRead(CacheKey a, Thread reader) throws Exception {
        CacheKey b = new CacheKey(99L, new Item(), null, 0L, false);
        b.acquire();
        CompletableFuture<Void> result = new CompletableFuture<>();
        Thread worker = new Thread(() -> {
            try {
                a.acquireDeferredLock();
                b.acquireDeferredLock();
                b.releaseDeferredLock();
                a.releaseDeferredLock();
                result.completeExceptionally(new AssertionError("Expected interruption"));
            } catch (ConcurrencyException expected) {
                result.complete(null);
            } catch (Throwable e) {
                result.completeExceptionally(e);
            }
        });
        worker.setDaemon(true);
        worker.start();
        try {
            awaitDeferredWait(worker);
            if (reader != null) {
                reader.start();
                awaitDeferredWait(reader);
            }
            worker.interrupt();
            result.get(5, TimeUnit.SECONDS);
            worker.join(5000);
            assertFalse(worker.isAlive());
            assertNull(ConcurrencyManager.getDeferredLockManager(worker));
            assertEquals(0, a.getDepth());
        } finally {
            b.release();
        }
    }

    private static final class Fixture {
        final ClassDescriptor descriptor = new ClassDescriptor();
        final DatabaseSessionImpl session;
        final CacheKey key;

        Fixture() {
            Project project = new Project(new DatabaseLogin());
            descriptor.setJavaClass(Item.class);
            descriptor.setTableName("ITEMS");
            descriptor.addDirectMapping("id", "ID");
            descriptor.addPrimaryKeyFieldName("ID");
            descriptor.setIdentityMapClass(FullIdentityMap.class);
            descriptor.setIdentityMapSize(32);
            project.addDescriptor(descriptor);
            session = new DatabaseSessionImpl(project);
            session.initializeDescriptors();
            key = session.getIdentityMapAccessorInstance().acquireLockNoWait(1L, Item.class, false, descriptor);
            key.setObject(new Item());
            key.release();
        }
    }

    @Test
    public void pendingDeferredLookupFinishesWhenBothBuildersAreGone() throws Exception {
        Fixture fixture = new Fixture();
        FutureTask<Object> read = new FutureTask<>(() ->
            fixture.session.getIdentityMapAccessorInstance().getFromIdentityMapWithDeferredLock(
                    1L, Item.class, fixture.descriptor));
        Thread reader = new Thread(read, "deferred-lookup");
        reader.setDaemon(true);
        try {
            failRead(fixture.key, reader);
            // A cache miss is fine. There is no further writer to release a wait.
            read.get(3, TimeUnit.SECONDS);
        } catch (TimeoutException e) {
            for (StackTraceElement frame : reader.getStackTrace()) {
                System.out.println(frame);
            }
            fail("Deferred reader still parked after both builders finished");
        } finally {
            reader.interrupt();
            reader.join(5000);
        }
    }

    @Test
    public void containsAfterInterruptedBuild() throws Exception {
        Fixture fixture = new Fixture();
        failRead(fixture.key, null);
        fixture.session.getIdentityMapAccessor().containsObjectInIdentityMap(1L, Item.class);
    }

    @Test
    public void versionAfterInterruptedBuild() throws Exception {
        Fixture fixture = new Fixture();
        failRead(fixture.key, null);
        fixture.session.getIdentityMapAccessor().getWriteLockValue(1L, Item.class);
    }

    @Test
    public void originalVersionAfterInterruptedBuild() throws Exception {
        Fixture fixture = new Fixture();
        UnitOfWork uow = fixture.session.acquireUnitOfWork();
        try {
            Object clone = uow.registerObject(fixture.key.getObject());
            assertTrue(uow.isObjectRegistered(clone));
            failRead(fixture.key, null);
            uow.getOriginalVersionOfObject(clone);
        } finally {
            uow.release();
        }
    }
}
