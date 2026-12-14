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
//     12/14/2026-6.0 Doug Clarke
//       - initial API and implementation, developed with assistance from Claude Code (Anthropic), per the Eclipse
//         Foundation generative AI policy.
package org.eclipse.persistence.testing.tests.junit.identitymaps;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.eclipse.persistence.exceptions.ConcurrencyException;
import org.eclipse.persistence.internal.identitymaps.CacheKey;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/** Threads that each build an object and wait to read the next thread's object must not wait for the 40 s limit. */
@Timeout(value = 120, unit = TimeUnit.SECONDS)
public class ReadWaitCycleTest {

    @ParameterizedTest
    @CsvSource({"2,false", "2,true", "3,false", "3,true"})
    void onlyOneThreadOfTheCycleFails(int threads, boolean firstWaitsForRelease) throws Exception {
        List<CacheKey> keys = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            keys.add(new CacheKey(i));
        }
        CyclicBarrier allOwnTheirKey = new CyclicBarrier(threads);
        ExecutorService pool = Executors.newFixedThreadPool(threads, task -> {
            Thread thread = new Thread(task, "read-wait-cycle");
            thread.setDaemon(true);
            return thread;
        });
        try {
            List<Future<Boolean>> results = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                int index = i;
                results.add(pool.submit(() -> {
                    CacheKey own = keys.get(index);
                    CacheKey next = keys.get((index + 1) % threads);
                    own.acquire();
                    try {
                        allOwnTheirKey.await(30, TimeUnit.SECONDS);
                        if (firstWaitsForRelease && index == 0) {
                            next.getInstanceLock().lock();
                            try {
                                next.waitWhileAcquiredByAnotherWriter();
                            } finally {
                                next.getInstanceLock().unlock();
                            }
                        } else {
                            next.acquireReadLock();
                            next.releaseReadLock();
                        }
                        return true;
                    } catch (ConcurrencyException deadlock) {
                        return false;
                    } finally {
                        own.release();
                    }
                }));
            }
            int failed = 0;
            for (Future<Boolean> result : results) {
                if (!result.get(20, TimeUnit.SECONDS)) {
                    failed++;
                }
            }
            assertEquals(1, failed, "Exactly one thread gives up");
            for (CacheKey key : keys) {
                assertFalse(key.isAcquired(), "No writer may be left");
                assertEquals(0, key.getNumberOfReaders(), "No reader may be left");
            }
        } finally {
            pool.shutdownNow();
        }
    }
}
