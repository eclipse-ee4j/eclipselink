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


import java.util.concurrent.*;
import org.eclipse.persistence.exceptions.ConcurrencyException;
import org.eclipse.persistence.internal.helper.ConcurrencyManager;
import org.eclipse.persistence.internal.identitymaps.CacheKey;
import org.eclipse.persistence.internal.identitymaps.FullIdentityMap;
import org.junit.Test;
import static org.junit.Assert.*;

public class DeferredLookupTest {
    public static final class Item { public long id = 1L; public String name; }
    private static void awaitDeferredWait(Thread worker) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!ConcurrencyManager.getThreadsWaitingToReleaseDeferredLocksSnapshot().contains(worker)) {
            assertTrue("No deferred wait", System.nanoTime() < deadline);
            Thread.sleep(1);
        }
    }
    private static void failRead(CacheKey a, CacheKey other) throws Exception {
        CacheKey b = new CacheKey(99L, new Item(), null, 0L, false);
        b.acquire();
        CompletableFuture<Void> result = new CompletableFuture<>();
        Thread worker = new Thread(() -> {
            try {
                a.acquireDeferredLock();
                if (other != null) {
                    other.acquireDeferredLock();
                    other.releaseDeferredLock();
                }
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
        final org.eclipse.persistence.descriptors.ClassDescriptor descriptor = new org.eclipse.persistence.descriptors.ClassDescriptor();
        final org.eclipse.persistence.internal.sessions.DatabaseSessionImpl session;
        final CacheKey key;
        Fixture() throws Exception {
            org.eclipse.persistence.sessions.Project project = new org.eclipse.persistence.sessions.Project(new org.eclipse.persistence.sessions.DatabaseLogin());
            descriptor.setJavaClass(Item.class);
            descriptor.setTableName("ITEMS");
            descriptor.addDirectMapping("id", "ID");
            descriptor.addPrimaryKeyFieldName("ID");
            descriptor.setIdentityMapClass(org.eclipse.persistence.internal.identitymaps.FullIdentityMap.class);
            descriptor.setIdentityMapSize(32);
            project.addDescriptor(descriptor);
            session = new org.eclipse.persistence.internal.sessions.DatabaseSessionImpl(project);
            session.initializeDescriptors();
            key = session.getIdentityMapAccessorInstance().acquireLockNoWait(1L, Item.class, false, descriptor);
            key.setObject(new Item());
            key.release();
            failRead(key, null);
        }
        Object read() {
            return session.getIdentityMapAccessorInstance().getFromIdentityMap(1L, Item.class, descriptor);
        }
    }
    @Test public void deferredLookupTerminatesWhenBothBuildersAreGone() throws Exception {
        Fixture f = new Fixture();
        FutureTask<Object> read = new FutureTask<>(() ->
            f.session.getIdentityMapAccessorInstance().getFromIdentityMapWithDeferredLock(1L, Item.class, f.descriptor));
        Thread reader = new Thread(read, "deferred-lookup");
        reader.setDaemon(true);
        reader.start();
        try {
            // A cache miss is fine. There is no further writer to release a wait.
            read.get(3, TimeUnit.SECONDS);
        } catch (TimeoutException e) {
            for (StackTraceElement frame : reader.getStackTrace()) System.out.println(frame);
            fail("Deferred reader still parked after both builders finished");
        } finally {
            reader.interrupt();
            reader.join(5000);
        }
    }
}
