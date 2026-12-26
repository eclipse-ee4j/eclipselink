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

import java.lang.reflect.Method;
import java.util.concurrent.*;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.internal.helper.ConcurrencyManager;
import org.junit.Test;
import static org.junit.Assert.*;

public class ThreadTransferTest {
    // Only the physical DB calls are stubbed. AbstractSession manages the transaction mutex.
    private static final class Session extends AbstractSession {
        @Override protected void basicBeginTransaction() { }
        @Override protected void basicCommitTransaction() { }
    }

    @Test public void completingOnAnotherThreadMustNotRetainReleasedTransactionMutexes() throws Exception {
        int count = 64;
        Session[] sessions = new Session[count];
        for (int i = 0; i < count; i++) {
            sessions[i] = new Session();
            sessions[i].beginTransaction();
        }
        ExecutorService worker = Executors.newSingleThreadExecutor();
        try {
            worker.submit(() -> {
                for (Session s : sessions) {
                    // The ownership transfer performed by AbstractSynchronizationListener.
                    s.getTransactionMutex().setActiveThread(Thread.currentThread());
                    s.commitTransaction();
                }
            }).get(10, TimeUnit.SECONDS);
        } finally {
            worker.shutdownNow();
        }
        for (Session s : sessions) assertEquals(0, s.getTransactionMutex().getDepth());
        Method take;
        try {
            take = ConcurrencyManager.class.getMethod("takeJustAcquiredId", ConcurrencyManager.class);
        } catch (NoSuchMethodException notTracked) {
            fail("takeJustAcquiredId must exist so a released mutex cannot stay registered");
            return;
        }
        int stale = 0;
        for (Session s : sessions) {
            if ((Integer) take.invoke(null, s.getTransactionMutex()) != 0) stale++;
        }
        assertEquals("Released transaction mutexes still registered on the initiating thread", 0, stale);
    }
}
