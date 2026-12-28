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

import java.io.ObjectStreamClass;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.eclipse.persistence.exceptions.ConcurrencyException;
import org.eclipse.persistence.exceptions.DatabaseException;
import org.eclipse.persistence.sessions.DatabaseLogin;
import org.eclipse.persistence.sessions.DefaultConnector;
import org.eclipse.persistence.sessions.Project;
import org.eclipse.persistence.sessions.server.ClientSession;
import org.eclipse.persistence.sessions.server.ConnectionPool;
import org.eclipse.persistence.sessions.server.ServerSession;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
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
            ClientSession used = acquire(session);
            Request waiting = new Request(session);
            session.setMaxNumberOfNonPooledConnections(maximum);
            waiting.result.get(5, TimeUnit.SECONDS).release();
            assertEquals(1, session.getNumberOfNonPooledConnectionsUsed());

            // Nothing is lost if the maximum is restored.
            session.setMaxNumberOfNonPooledConnections(1);
            used.release();
            assertAllAvailable(session);
        }
    }

    /** One change may be enough for several threads. */
    @Test(timeout = 20000)
    public void changedMaximumWakesAllThreads() throws Exception {
        for (int maximum : new int[] {3, ServerSession.NO_MAX}) {
            ServerSession session = session(0);
            session.setMaxNumberOfNonPooledConnections(1);
            ClientSession used = acquire(session);
            Request first = new Request(session);
            Request second = new Request(session);
            session.setMaxNumberOfNonPooledConnections(maximum);
            // Release them only after both threads have one, a release wakes the next thread.
            ClientSession one = first.result.get(5, TimeUnit.SECONDS);
            ClientSession other = second.result.get(5, TimeUnit.SECONDS);
            one.release();
            other.release();
            used.release();
            assertEquals(0, session.getNumberOfNonPooledConnectionsUsed());
        }
    }

    /** Connections count without a maximum, too. A new maximum below their number applies until enough are released. */
    @Test(timeout = 20000)
    public void maximumBelowConnectionsInUse() {
        ServerSession session = session(WAIT);
        session.setMaxNumberOfNonPooledConnections(ServerSession.NO_MAX);
        ClientSession first = acquire(session);
        ClientSession second = acquire(session);
        session.setMaxNumberOfNonPooledConnections(1);
        assertThrows(ConcurrencyException.class, () -> acquire(session));
        first.release();
        assertThrows(ConcurrencyException.class, () -> acquire(session));
        second.release();
        assertAllAvailable(session);
    }

    @Test(timeout = 20000)
    public void releaseWithoutMaximum() {
        ServerSession session = session(WAIT);
        ClientSession used = acquire(session);
        session.setMaxNumberOfNonPooledConnections(ServerSession.NO_MAX);
        used.release();
        session.setMaxNumberOfNonPooledConnections(1);
        assertAllAvailable(session);
    }

    @Test(timeout = 20000)
    public void failedLoginWithoutMaximum() {
        ServerSession session = session(WAIT);
        session.setMaxNumberOfNonPooledConnections(ServerSession.NO_MAX);
        DatabaseLogin login = (DatabaseLogin) session.getDatasourceLogin().clone();
        login.setConnector(new DefaultConnector("no.such.Driver", "jdbc:none:", ""));
        assertThrows(DatabaseException.class, () -> session.acquireClientSession(login));
        session.setMaxNumberOfNonPooledConnections(1);
        assertAllAvailable(session);
    }

    @Test(timeout = 20000)
    public void interruptedWait() {
        ServerSession session = session(15000);
        ClientSession used = acquire(session);
        Request waiting = new Request(session);
        waiting.thread.interrupt();
        assertEquals(ConcurrencyException.WAIT_FAILURE_SERVER, waiting.failure().getErrorCode());
        assertEquals(1, session.getNumberOfNonPooledConnectionsUsed());
        used.release();
        assertAllAvailable(session);
    }

    /** A new timeout is for later requests only. */
    @Test(timeout = 20000)
    public void changedTimeoutDoesNotChangeWait() {
        for (int changed : new int[] {0, 15000}) {
            ServerSession session = session(WAIT);
            ClientSession used = acquire(session);
            Request waiting = new Request(session);
            session.setNonPooledConnectionWaitTimeout(changed);
            ConcurrencyException timeout = waiting.failure();
            assertEquals(ConcurrencyException.WAIT_TIMEOUT_NON_POOLED_CONNECTION, timeout.getErrorCode());
            assertTrue(timeout.getMessage(), timeout.getMessage().contains(WAIT + " ms"));
            used.release();
            assertAllAvailable(session);
        }
    }

    /** Only later requests use the new timeout, also if a lower maximum wakes the waiting thread. */
    @Test(timeout = 20000)
    public void changedTimeoutDoesNotEndWaitForever() throws Exception {
        ServerSession session = session(0);
        session.setMaxNumberOfNonPooledConnections(2);
        ClientSession first = acquire(session);
        ClientSession second = acquire(session);
        Request waiting = new Request(session);
        session.setNonPooledConnectionWaitTimeout(WAIT);
        session.setMaxNumberOfNonPooledConnections(1);
        assertThrows(ConcurrencyException.class, () -> acquire(session));
        assertThrows(TimeoutException.class, () -> waiting.result.get(1, TimeUnit.SECONDS));

        // One connection is still in use.
        first.release();
        assertThrows(TimeoutException.class, () -> waiting.result.get(WAIT, TimeUnit.MILLISECONDS));
        second.release();
        waiting.result.get(5, TimeUnit.SECONDS).release();
        assertAllAvailable(session);
    }

    @Test
    public void defaultAndNegativeWaitTimeout() {
        ServerSession session = getEmulatedSession();
        assertEquals(ConnectionPool.WAIT_TIMEOUT, session.getNonPooledConnectionWaitTimeout());
        assertEquals(ConnectionPool.WAIT_TIMEOUT, new ServerSession().getNonPooledConnectionWaitTimeout());
        assertThrows(IllegalArgumentException.class, () -> session.setNonPooledConnectionWaitTimeout(-1));
        assertEquals(ConnectionPool.WAIT_TIMEOUT, session.getNonPooledConnectionWaitTimeout());
    }

    @Test
    public void exceptionsOfEarlierVersionsCanBeRead() {
        // A client may use another version than the server.
        assertEquals(-1670745508506774296L, ObjectStreamClass.lookup(ConcurrencyException.class).getSerialVersionUID());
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

    private static void assertAllAvailable(ServerSession session) {
        assertEquals(0, session.getNumberOfNonPooledConnectionsUsed());
        session.setNonPooledConnectionWaitTimeout(WAIT);
        acquire(session).release();
        assertEquals(0, session.getNumberOfNonPooledConnectionsUsed());
    }

    /** A request in an own thread, which already waits when the constructor returns. */
    private static class Request {
        final CompletableFuture<ClientSession> result = new CompletableFuture<>();
        final Thread thread;

        Request(ServerSession session) {
            thread = new Thread(() -> {
                try {
                    result.complete(acquire(session));
                } catch (Throwable failure) {
                    result.completeExceptionally(failure);
                }
            });
            thread.setDaemon(true);
            thread.start();
            while (thread.getState() != Thread.State.WAITING && thread.getState() != Thread.State.TIMED_WAITING) {
                assertFalse("did not wait", result.isDone());
                Thread.onSpinWait();
            }
        }

        ConcurrencyException failure() {
            ExecutionException failure = assertThrows(ExecutionException.class, () -> result.get(5, TimeUnit.SECONDS));
            return (ConcurrencyException) failure.getCause();
        }
    }
}
