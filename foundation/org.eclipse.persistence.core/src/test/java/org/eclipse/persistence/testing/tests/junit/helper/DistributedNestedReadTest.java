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
import java.util.concurrent.atomic.AtomicReference;

import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.exceptions.ConcurrencyException;
import org.eclipse.persistence.internal.helper.ConcurrencyManager;
import org.eclipse.persistence.internal.identitymaps.CacheKey;
import org.eclipse.persistence.internal.identitymaps.FullIdentityMap;
import org.eclipse.persistence.internal.sessions.DatabaseSessionImpl;
import org.eclipse.persistence.internal.sessions.DirectToFieldChangeRecord;
import org.eclipse.persistence.internal.sessions.ObjectChangeSet;
import org.eclipse.persistence.internal.sessions.UnitOfWorkChangeSet;
import org.eclipse.persistence.sessions.DatabaseLogin;
import org.eclipse.persistence.sessions.Project;
import org.eclipse.persistence.sessions.coordination.MergeChangeSetCommand;
import org.junit.Test;
import static org.junit.Assert.*;

public class DistributedNestedReadTest {
    public static class A { public long id = 1L; public String name; }
    public static class B { public long id = 2L; }

    private static ClassDescriptor descriptor(Class<?> type, int sync) {
        ClassDescriptor d = new ClassDescriptor();
        d.setJavaClass(type);
        d.setTableName(type.getSimpleName());
        d.addDirectMapping("id", "ID");
        d.addPrimaryKeyFieldName("ID");
        d.setIdentityMapClass(FullIdentityMap.class);
        d.setIdentityMapSize(32);
        d.setCacheSynchronizationType(sync);
        return d;
    }

    @Test public void commandRetiresWriteLockAfterInterruption() throws Exception {
        verifyCommand(true);
    }

    @Test public void commandRetiresWriteLockWithoutInterruption() throws Exception {
        verifyCommand(false);
    }

    private static void verifyCommand(boolean interrupt) throws Exception {
        Project project = new Project(new DatabaseLogin());
        ClassDescriptor da = descriptor(A.class, ClassDescriptor.SEND_OBJECT_CHANGES);
        ClassDescriptor db = descriptor(B.class, ClassDescriptor.INVALIDATE_CHANGED_OBJECTS);
        da.addDirectMapping("name", "NAME");
        project.addDescriptor(da);
        project.addDescriptor(db);
        DatabaseSessionImpl session = new DatabaseSessionImpl(project);
        AtomicReference<CacheKey> nested = new AtomicReference<>();
        da.getEventManager().addListener(new org.eclipse.persistence.descriptors.DescriptorEventAdapter() {
            @Override public void postMerge(org.eclipse.persistence.descriptors.DescriptorEvent event) {
                assertNotNull("Expected merge to have switched to deferred locks", ConcurrencyManager.getDeferredLockManager(Thread.currentThread()));
                CacheKey other = session.getIdentityMapAccessorInstance().acquireDeferredLock(3L, A.class, da, true);
                try {
                    A value = new A();
                    value.id = 3;
                    other.setObject(value);
                    nested.set(other);
                } finally {
                    other.releaseDeferredLock();
                }
            }
        });
        session.initializeDescriptors();
        UnitOfWorkChangeSet changes = new UnitOfWorkChangeSet(session);
        ObjectChangeSet ca = new ObjectChangeSet(1L, da, null, changes, false);
        ObjectChangeSet cb = new ObjectChangeSet(2L, db, null, changes, false);
        DirectToFieldChangeRecord name = new DirectToFieldChangeRecord(ca);
        name.setAttribute("name");
        name.setNewValue("updated");
        ca.addChange(name);
        changes.setAllChangeSets(new java.util.LinkedHashMap<>());
        changes.getAllChangeSets().put(cb,cb);
        changes.getAllChangeSets().put(ca,ca);
        MergeChangeSetCommand command = new MergeChangeSetCommand();
        command.setChangeSet(changes);
        CacheKey a = session.getIdentityMapAccessorInstance().acquireLockNoWait(1L, A.class, false, da);
        a.setObject(new A());
        a.release();
        CacheKey b = session.getIdentityMapAccessorInstance().acquireLockNoWait(2L, B.class, false, db);
        b.setObject(new B());
        AtomicReference<Thread> worker = new AtomicReference<>();
        ExecutorService pool = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "distributed-merge");
            worker.set(t);
            t.setDaemon(true);
            return t;
        });
        try {
            Future<?> merge = pool.submit(() -> command.executeWithSession(session));
            long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (!ConcurrencyManager.getThreadsWaitingToReleaseDeferredLocksSnapshot().contains(worker.get())) {
                if (merge.isDone()) {
                    merge.get();
                    fail("Command did not wait on B");
                }
                assertTrue("Expected merge to wait on B", System.nanoTime() < until);
                Thread.sleep(5);
            }
            assertSame(worker.get(), a.getActiveThread());
            assertSame(Thread.currentThread(), b.getActiveThread());
            if (interrupt) {
                worker.get().interrupt();
                // Also permit implementations that finish cleanup before reporting the interrupt.
                long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(300);
                while (!merge.isDone() && System.nanoTime() < deadline) Thread.sleep(5);
            }
            b.release();
            try {
                merge.get(5, TimeUnit.SECONDS);
                if (interrupt) fail("Interrupt not reported");
            } catch (ExecutionException e) {
                if (!interrupt || !(e.getCause() instanceof ConcurrencyException)) throw e;
            }
            assertSame(worker.get(), pool.submit(Thread::currentThread).get(5, TimeUnit.SECONDS));
            System.out.println("A depth = " + a.getDepth() + ", deferred manager = "
                    + (ConcurrencyManager.getDeferredLockManager(worker.get()) != null));
            CacheKey next = session.getIdentityMapAccessorInstance().acquireLockNoWait(1L, A.class, false, da);
            assertNotNull("Another writer must be able to acquire A once B is complete", next);
            assertSame(a, next);
            assertEquals("updated", ((A) a.getObject()).name);
            a.release();
            assertNotNull(nested.get());
            assertEquals("A postMerge read left a key locked after the command ended", 0, nested.get().getDepth());
            assertTrue(nested.get().acquireNoWait());
            nested.get().release();
            assertNull(ConcurrencyManager.getDeferredLockManager(worker.get()));
        } finally {
            if (b.isAcquired()) b.release();
            if (a.getActiveThread() == Thread.currentThread()) a.release();
            if (a.getActiveThread() == worker.get()) {
                pool.submit(() -> a.release()).get(5, TimeUnit.SECONDS);
            }
            ConcurrencyManager.removeDeferredLockManager(worker.get());
            pool.shutdownNow();
        }
    }
}
