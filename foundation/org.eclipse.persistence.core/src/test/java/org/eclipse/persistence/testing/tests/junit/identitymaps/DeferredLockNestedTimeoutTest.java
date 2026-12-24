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

package org.eclipse.persistence.testing.tests.junit.identitymaps;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.StringWriter;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import org.eclipse.persistence.config.ReferenceMode;
import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.exceptions.ConcurrencyException;
import org.eclipse.persistence.internal.helper.ConcurrencyManager;
import org.eclipse.persistence.internal.helper.DatabaseField;
import org.eclipse.persistence.internal.identitymaps.CacheKey;
import org.eclipse.persistence.internal.identitymaps.FullIdentityMap;
import org.eclipse.persistence.internal.sessions.UnitOfWorkImpl;
import org.eclipse.persistence.logging.AbstractSessionLog;
import org.eclipse.persistence.logging.DefaultSessionLog;
import org.eclipse.persistence.logging.SessionLog;
import org.eclipse.persistence.queries.ReadObjectQuery;
import org.eclipse.persistence.sessions.DatabaseLogin;
import org.eclipse.persistence.sessions.DatabaseRecord;
import org.eclipse.persistence.sessions.server.ServerSession;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/**
 * A nested cache timeout during FINER logging uses the same error code as a
 * prefetch that already unwound itself. The prefetch lock must still be released.
 * The wait is the product cap, about one minute.
 */
@Timeout(value = 3, unit = TimeUnit.MINUTES)
public class DeferredLockNestedTimeoutTest {
    public static class Item {
        public int id;
        Supplier<Object> related;

        @Override
        public String toString() {
            return related == null ? "Item" : "Related " + related.get();
        }
    }

    @Test
    public void nestedReadTimeoutReleasesThePrefetchAcquire() throws Exception {
        ServerSession session = new ServerSession(new DatabaseLogin());
        session.dontLogMessages();
        ClassDescriptor descriptor = new ClassDescriptor();
        descriptor.setJavaClass(Item.class);
        descriptor.setTableName("ITEM");
        descriptor.addPrimaryKeyFieldName("ITEM.ID");
        descriptor.addDirectMapping("id", "ID");
        descriptor.setIdentityMapClass(FullIdentityMap.class);
        session.addDescriptor(descriptor);
        session.initializeDescriptors();

        DatabaseRecord row = new DatabaseRecord();
        row.put(new DatabaseField("ITEM.ID"), 1);
        ReadObjectQuery query = new ReadObjectQuery(Item.class);
        query.setSession(session);
        query.setDescriptor(descriptor);
        query.setRequiresDeferredLocks(true);

        Item item = new Item();
        item.id = 1;
        session.getIdentityMapAccessor().putInIdentityMap(item);
        var maps = session.getIdentityMapAccessorInstance();
        CacheKey key = maps.getCacheKeyForObject(1, Item.class, descriptor, false);
        query.setPrefetchedCacheKeys(Map.of(1, key));
        UnitOfWorkImpl uow = new UnitOfWorkImpl(session, ReferenceMode.HARD);
        item.related = () -> uow.getIdentityMapAccessor().getFromIdentityMap(2, Item.class);

        CountDownLatch acquired = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Thread owner = new Thread(() -> {
            CacheKey second = maps.acquireLock(2, Item.class, descriptor, false);
            key.acquire();
            try {
                acquired.countDown();
                release.await(150, TimeUnit.SECONDS);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            } finally {
                key.release();
                second.release();
            }
        }, "other-writer");
        owner.setDaemon(true);
        owner.start();
        assertTrue(acquired.await(10, TimeUnit.SECONDS));

        CacheKey outer = new CacheKey("outer");
        outer.acquireDeferredLock();
        SessionLog previous = AbstractSessionLog.getLog();
        DefaultSessionLog log = new DefaultSessionLog(new StringWriter());
        log.setLevel(SessionLog.FINER);
        try {
            AbstractSessionLog.setLog(log);
            ConcurrencyException failure = assertThrows(ConcurrencyException.class,
                    () -> descriptor.getObjectBuilder().buildObject(query, row));
            assertEquals(2009, failure.getErrorCode());
            assertTrue(java.util.Arrays.stream(failure.getStackTrace())
                    .anyMatch(frame -> frame.getMethodName().equals("waitWhileAcquiredByAnotherWriter")));
        } finally {
            AbstractSessionLog.setLog(previous);
            release.countDown();
            owner.join(5000);
        }
        assertFalse(owner.isAlive());
        Thread thread = Thread.currentThread();
        var manager = ConcurrencyManager.getDeferredLockManager(thread);
        assertNotNull(manager);
        int depth = manager.getThreadDepth();
        assertSame(thread, outer.getActiveThread());
        outer.releaseDeferredLock();
        assertEquals(1, depth, "depth before outer release");
        assertNull(outer.getActiveThread(), "outer lock still owned");
        assertNull(ConcurrencyManager.getDeferredLockManager(thread), "manager still registered");
    }
}
