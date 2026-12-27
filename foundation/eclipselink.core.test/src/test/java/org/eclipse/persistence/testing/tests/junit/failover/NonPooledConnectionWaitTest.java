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
package org.eclipse.persistence.testing.tests.junit.failover;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.eclipse.persistence.exceptions.ConcurrencyException;
import org.eclipse.persistence.sessions.Project;
import org.eclipse.persistence.sessions.server.ClientSession;
import org.eclipse.persistence.sessions.server.ConnectionPool;
import org.eclipse.persistence.sessions.server.ServerSession;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/** The time that a client session with its own login waits if the maximum number of non-pooled connections is in use. */
public class NonPooledConnectionWaitTest extends FailoverBase<ServerSession> {

    private static final int WAIT = 300;

    @Override
    protected ServerSession createSession(Project p) {
        ServerSession session = (ServerSession) p.createServerSession(1, 1);
        session.setMaxNumberOfNonPooledConnections(1);
        return session;
    }

    @Test(timeout = 20000)
    public void exceptionAfterTimeout() {
        ServerSession session = session(WAIT);
        ClientSession used = acquire(session);
        long start = System.nanoTime();
        ConcurrencyException timeout = assertThrows(ConcurrencyException.class, () -> acquire(session));
        long waited = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
        assertEquals(ConcurrencyException.WAIT_TIMEOUT_NON_POOLED_CONNECTION, timeout.getErrorCode());
        assertTrue(timeout.getMessage(), timeout.getMessage().contains("300 ms") && timeout.getMessage().contains("at most 1 "));
        assertTrue("waited only " + waited + " ms", waited >= WAIT);
        assertEquals(1, session.getNumberOfNonPooledConnectionsUsed());

        // The released connection can be replaced.
        used.release();
        acquire(session).release();
        assertEquals(0, session.getNumberOfNonPooledConnectionsUsed());
    }

    @Test(timeout = 20000)
    public void releasedConnectionEndsWait() throws Exception {
        assertWaitsUntilRelease(15000);
    }

    @Test(timeout = 20000)
    public void zeroWaitsUntilConnectionIsReleased() throws Exception {
        assertWaitsUntilRelease(0);
    }

    /** A thread that is woken up, but finds the connection taken by another one, must not start to wait from the beginning. */
    @Test(timeout = 20000)
    public void wakeUpDoesNotRestartTimeout() {
        ServerSession session = session(WAIT);
        ClientSession used = acquire(session);
        CompletableFuture<ClientSession> waiting = CompletableFuture.supplyAsync(() -> acquire(session));
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (!waiting.isDone() && System.nanoTime() < end) {
            synchronized (session) {
                session.notifyAll();
            }
            Thread.yield();
        }
        assertTrue("still waiting", waiting.isCompletedExceptionally());
        used.release();
    }

    @Test(timeout = 20000)
    public void noMaximumDoesNotWait() {
        ServerSession session = session(WAIT);
        session.setMaxNumberOfNonPooledConnections(ServerSession.NO_MAX);
        ClientSession first = acquire(session);
        acquire(session).release();
        first.release();
    }

    /** Threads that already wait get a connection if the maximum is increased or removed. */
    @Test(timeout = 20000)
    public void changedMaximumEndsWait() throws Exception {
        for (int maximum : new int[] {2, ServerSession.NO_MAX}) {
            ServerSession session = session(15000);
            session.setMaxNumberOfNonPooledConnections(1);
            session.setNumberOfNonPooledConnectionsUsed(0);
            ClientSession used = acquire(session);
            CompletableFuture<ClientSession> waiting = CompletableFuture.supplyAsync(() -> acquire(session));
            assertThrows(TimeoutException.class, () -> waiting.get(WAIT, TimeUnit.MILLISECONDS));
            session.setMaxNumberOfNonPooledConnections(maximum);
            waiting.get(5, TimeUnit.SECONDS).release();
            used.release();
        }
    }

    @Test
    public void defaultAndNegativeWaitTimeout() {
        ServerSession session = getEmulatedSession();
        assertEquals(ConnectionPool.WAIT_TIMEOUT, session.getNonPooledConnectionWaitTimeout());
        assertEquals(ConnectionPool.WAIT_TIMEOUT, new ServerSession().getNonPooledConnectionWaitTimeout());
        assertThrows(IllegalArgumentException.class, () -> session.setNonPooledConnectionWaitTimeout(-1));
        assertEquals(ConnectionPool.WAIT_TIMEOUT, session.getNonPooledConnectionWaitTimeout());
    }

    private void assertWaitsUntilRelease(int waitTimeout) throws Exception {
        ServerSession session = session(waitTimeout);
        ClientSession used = acquire(session);
        CompletableFuture<ClientSession> waiting = CompletableFuture.supplyAsync(() -> acquire(session));
        assertThrows(TimeoutException.class, () -> waiting.get(1, TimeUnit.SECONDS));
        used.release();
        waiting.get(5, TimeUnit.SECONDS).release();
        assertEquals(0, session.getNumberOfNonPooledConnectionsUsed());
    }

    private ServerSession session(int waitTimeout) {
        ServerSession session = getEmulatedSession();
        session.setNonPooledConnectionWaitTimeout(waitTimeout);
        return session;
    }

    /** A session with its own login gets its connection at once. */
    private static ClientSession acquire(ServerSession session) {
        return session.acquireClientSession(session.getDatasourceLogin());
    }
}
