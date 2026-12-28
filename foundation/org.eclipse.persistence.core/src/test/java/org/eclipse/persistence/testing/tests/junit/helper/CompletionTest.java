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

import java.lang.reflect.Field;
import java.util.*;
import java.util.concurrent.*;
import org.eclipse.persistence.config.CacheIsolationType;
import org.eclipse.persistence.descriptors.CachePolicy;
import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.internal.helper.ConcurrencyManager;
import org.eclipse.persistence.internal.helper.WriteLockManager;
import org.eclipse.persistence.internal.identitymaps.CacheKey;
import org.eclipse.persistence.internal.identitymaps.FullIdentityMap;
import org.eclipse.persistence.internal.sessions.*;
import org.eclipse.persistence.sessions.DatabaseLogin;
import org.eclipse.persistence.sessions.Project;
import org.eclipse.persistence.sessions.server.*;
import org.junit.*;
import static org.junit.Assert.*;

public class CompletionTest {
    public static final class Value { public long id; public String name; }
    private final ExecutorService worker = Executors.newSingleThreadExecutor(task -> {
        Thread t = new Thread(task, "cache-worker");
        t.setDaemon(true);
        return t;
    });
    @After public void cleanup() {
        worker.shutdownNow();
        ConcurrencyManager.removeDeferredLockManager(Thread.currentThread());
    }
    private static ClassDescriptor descriptor(boolean isolated) {
        ClassDescriptor d = new ClassDescriptor();
        d.setJavaClass(Value.class);
        d.setTableName("ITEMS");
        d.addDirectMapping("id","ID");
        d.addPrimaryKeyFieldName("ID");
        d.setIdentityMapClass(FullIdentityMap.class);
        d.setIdentityMapSize(32);
        if (isolated) {
            d.setCacheIsolation(CacheIsolationType.ISOLATED);
            d.setUnitOfWorkCacheIsolationLevel(CachePolicy.ISOLATE_NEW_DATA_AFTER_TRANSACTION);
        }
        return d;
    }
    @Test public void isolatedKeysReleased() throws Exception { registry(true); }
    @Test public void sharedKeysReleased() throws Exception { registry(false); }
    private static void registry(boolean isolated) throws Exception {
        Project project = new Project(new DatabaseLogin());
        ClassDescriptor d = descriptor(isolated);
        project.addDescriptor(d);
        ServerSession server = new ServerSession(project);
        server.initializeDescriptors();
        AbstractSession session = isolated ? new IsolatedClientSession(server, new ConnectionPolicy(new DatabaseLogin())) : server;
        WriteLockManager locks = session.getIdentityMapAccessorInstance().getWriteLockManager();
        Set<CacheKey> keys = Collections.newSetFromMap(new IdentityHashMap<>());
        for (long id=1; id<=64; id++) {
            UnitOfWorkImpl uow = new UnitOfWorkImpl();
            uow.setParent(session);
            MergeManager merge = new MergeManager(uow);
            merge.setLockThread(Thread.currentThread());
            uow.setMergeManager(merge);
            Value value = new Value();
            value.id = id;
            CacheKey key = locks.appendLock(id, value, d, merge, session);
            assertEquals(isolated, key.isIsolated());
            keys.add(key);
            uow.releaseWriteLocks();
            assertEquals(0, key.getDepth());
        }
        assertEquals(64, keys.size());
        session.getIdentityMapAccessor().initializeAllIdentityMaps();
        Field field;
        try {
            field = ConcurrencyManager.class.getDeclaredField("WRITE_HELD_BY_THREAD");
        } catch (NoSuchFieldException noRegistryOnBase) {
            return;
        }
        field.setAccessible(true);
        Map<?,?> registry = (Map<?,?>)field.get(null);
        synchronized (registry) {
            List<?> held = (List<?>)registry.get(Thread.currentThread());
            long retained = held == null ? 0 : held.stream().filter(keys::contains).count();
            assertEquals("Depth-zero keys still held by static registry", 0, retained);
        }
    }
    @Test public void finishedNestedReadMustLeaveNoManager() throws Exception { nestedRead(false); }
    @Test public void finishedNestedReadMustNotExposeNextWrite() throws Exception { nestedRead(true); }
    private void nestedRead(boolean checkNext) throws Exception {
        DatabaseSessionImpl session = new DatabaseSessionImpl(new Project(new DatabaseLogin()));
        WriteLockManager locks = session.getIdentityMapAccessorInstance().getWriteLockManager();
        ClassDescriptor d = descriptor(false);
        UnitOfWorkImpl uow = new UnitOfWorkImpl();
        uow.setParent(session);
        MergeManager merge = new MergeManager(uow);
        merge.setLockThread(Thread.currentThread());
        uow.setMergeManager(merge);
        CacheKey a = locks.appendLock(1L, new Value(), d, merge, session);
        locks.transitionToDeferredLocks(merge);
        CacheKey b = worker.submit(() -> session.getIdentityMapAccessorInstance().acquireLockNoWait(2L, Value.class, false, d)).get(5, TimeUnit.SECONDS);
        b.setObject(new Value());
        assertSame(b.getObject(), session.getIdentityMapAccessorInstance().getFromIdentityMapWithDeferredLock(2L, Value.class, d));
        worker.submit(() -> b.release()).get(5, TimeUnit.SECONDS);
        uow.releaseWriteLocks();
        assertFalse(a.isAcquired());
        assertFalse(b.isAcquired());
        if (checkNext) {
            CacheKey c = session.getIdentityMapAccessorInstance().acquireLockNoWait(3L, Value.class, false, d);
            Value value = new Value();
            c.setObject(value);
            CompletableFuture<Thread> reader = new CompletableFuture<>();
            Future<String> seen = worker.submit(() -> {
                reader.complete(Thread.currentThread());
                return ((Value)session.getIdentityMapAccessorInstance().getFromIdentityMapWithDeferredLock(3L, Value.class, d)).name;
            });
            try {
                Thread t = reader.get(5,TimeUnit.SECONDS);
                long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
                while (!seen.isDone() && !ConcurrencyManager.getThreadsWaitingToReleaseDeferredLocksSnapshot().contains(t)) {
                    assertTrue(System.nanoTime() < until);
                    Thread.sleep(1);
                }
                try { seen.get(300, TimeUnit.MILLISECONDS); } catch (TimeoutException expected) { }
            } finally {
                value.name = "complete";
                c.release();
            }
            assertEquals("Reader saw the next object before release", "complete", seen.get(5,TimeUnit.SECONDS));
        }
        assertNull("Top-level merge must retire its deferred manager", ConcurrencyManager.getDeferredLockManager(Thread.currentThread()));
    }
}
