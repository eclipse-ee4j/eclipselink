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
package org.eclipse.persistence.internal.identitymaps;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicIntegerArray;

import org.eclipse.persistence.config.ReferenceMode;
import org.eclipse.persistence.internal.helper.ConcurrencyManager;
import org.eclipse.persistence.internal.sessions.UnitOfWorkImpl;
import org.eclipse.persistence.sessions.DatabaseLogin;
import org.eclipse.persistence.sessions.server.ServerSession;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

/** A unit of work hardly ever needs the mutex of its cache, so it is only created when it is asked for. */
public class IdentityMapManagerCacheMutexTest {

    private final ServerSession session = new ServerSession(new DatabaseLogin());

    @Test
    public void sessionHasItsMutexFromTheStart() {
        IdentityMapManager manager = new IdentityMapManager(session);

        assertNotNull(manager.cacheMutex);
        assertSame(manager.cacheMutex, manager.getCacheMutex());
    }

    @Test
    public void unitOfWorkCreatesItsMutexOnce() {
        IdentityMapManager manager = unitOfWorkManager();
        assertNull(manager.cacheMutex);

        ConcurrencyManager mutex = manager.getCacheMutex();

        assertNotNull(mutex);
        assertSame(mutex, manager.getCacheMutex());
    }

    /** The threads spin until all of them are there, a barrier lets them go too far apart to meet in getCacheMutex. */
    @Test
    public void threadsGetTheSameMutex() throws Exception {
        int threads = 4;
        int rounds = 5_000;
        ExecutorService executor = Executors.newFixedThreadPool(threads);
        try {
            IdentityMapManager[] managers = new IdentityMapManager[rounds];
            Arrays.setAll(managers, round -> unitOfWorkManager());
            AtomicIntegerArray arrived = new AtomicIntegerArray(rounds);
            List<Future<ConcurrencyManager[]>> results = new ArrayList<>();
            for (int thread = 0; thread < threads; thread++) {
                results.add(executor.submit(() -> {
                    ConcurrencyManager[] mutexes = new ConcurrencyManager[rounds];
                    for (int round = 0; round < rounds; round++) {
                        arrived.incrementAndGet(round);
                        while (arrived.get(round) < threads && !Thread.currentThread().isInterrupted()) {
                            Thread.onSpinWait();
                        }
                        mutexes[round] = managers[round].getCacheMutex();
                    }
                    return mutexes;
                }));
            }
            for (Future<ConcurrencyManager[]> result : results) {
                ConcurrencyManager[] mutexes = result.get(60, TimeUnit.SECONDS);
                for (int round = 0; round < rounds; round++) {
                    assertSame(managers[round].getCacheMutex(), mutexes[round]);
                }
            }
        } finally {
            executor.shutdownNow();
        }
    }

    private IdentityMapManager unitOfWorkManager() {
        return new IdentityMapManager(new UnitOfWorkImpl(session, ReferenceMode.HARD));
    }
}
