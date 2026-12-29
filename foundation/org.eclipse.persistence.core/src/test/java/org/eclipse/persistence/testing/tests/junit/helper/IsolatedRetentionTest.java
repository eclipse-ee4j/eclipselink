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
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.eclipse.persistence.internal.helper.ConcurrencyManager;
import org.eclipse.persistence.internal.identitymaps.CacheKey;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.internal.sessions.MergeManager;
import org.eclipse.persistence.internal.sessions.UnitOfWorkImpl;
import org.junit.Test;
import static org.junit.Assert.*;

public class IsolatedRetentionTest {
    private static final class Parent extends AbstractSession {}

    // Same owner sequence as isolatedNormalReleaseCannotConsumeAnotherThreadsMergeId.
    @Test
    public void finalReleaseMustUnregisterTheOriginalOwner() throws Exception {
        CacheKey isolated = new CacheKey(1L, new Object(), null, 0L, true);
        UnitOfWorkImpl uow = new UnitOfWorkImpl();
        uow.setParent(new Parent());
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            isolated.acquire();
            executor.submit(() -> {
                MergeManager merge = new MergeManager(uow);
                merge.setLockThread(Thread.currentThread());
                uow.setMergeManager(merge);
                isolated.acquire(true);
                merge.getAcquiredLocks().add(isolated);
            }).get(5, TimeUnit.SECONDS);
            assertEquals(2, isolated.getDepth());
            isolated.release();
            assertEquals(1, isolated.getDepth());
            executor.submit(() -> uow.releaseWriteLocks()).get(5, TimeUnit.SECONDS);
            assertEquals(0, isolated.getDepth());
            Field field;
            try {
                field = ConcurrencyManager.class.getDeclaredField("WRITE_HELD_BY_THREAD");
            } catch (NoSuchFieldException absent) {
                return; // The original 4.0 implementation has no such registry.
            }
            field.setAccessible(true);
            Map<?, ?> registry = (Map<?, ?>) field.get(null);
            synchronized (registry) {
                Object held = registry.get(Thread.currentThread());
                if (held instanceof Iterable<?>) {
                    for (Object item : (Iterable<?>) held) {
                        assertNotSame("Released isolated key retained under original owner", isolated, item);
                    }
                }
            }
        } finally {
            executor.shutdownNow();
        }
    }
}
