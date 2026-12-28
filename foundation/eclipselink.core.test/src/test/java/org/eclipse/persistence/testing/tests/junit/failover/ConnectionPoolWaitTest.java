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

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.eclipse.persistence.descriptors.partitioning.HashPartitioningPolicy;
import org.eclipse.persistence.descriptors.partitioning.PartitioningPolicy;
import org.eclipse.persistence.descriptors.partitioning.RangePartition;
import org.eclipse.persistence.descriptors.partitioning.RangePartitioningPolicy;
import org.eclipse.persistence.descriptors.partitioning.ReplicationPartitioningPolicy;
import org.eclipse.persistence.descriptors.partitioning.RoundRobinPartitioningPolicy;
import org.eclipse.persistence.descriptors.partitioning.UnionPartitioningPolicy;
import org.eclipse.persistence.descriptors.partitioning.ValuePartitioningPolicy;
import org.eclipse.persistence.exceptions.ConcurrencyException;
import org.eclipse.persistence.internal.databaseaccess.Accessor;
import org.eclipse.persistence.queries.DataModifyQuery;
import org.eclipse.persistence.queries.DatabaseQuery;
import org.eclipse.persistence.queries.ReadObjectQuery;
import org.eclipse.persistence.sessions.DatabaseRecord;
import org.eclipse.persistence.sessions.Project;
import org.eclipse.persistence.sessions.server.ClientSession;
import org.eclipse.persistence.sessions.server.ConnectionPool;
import org.eclipse.persistence.sessions.server.ReadConnectionPool;
import org.eclipse.persistence.sessions.server.ServerSession;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/** The time that a connection pool waits for a connection if all of them are in use. */
public class ConnectionPoolWaitTest extends FailoverBase<ServerSession> {

    private static final int WAIT = 300;

    @Override
    protected ServerSession createSession(Project p) {
        return (ServerSession) p.createServerSession(1, 1);
    }

    @Test(timeout = 20000)
    public void exceptionAfterTimeout() {
        ConnectionPool pool = defaultPool(WAIT);
        Accessor used = pool.acquireConnection();
        long start = System.nanoTime();
        ConcurrencyException timeout = assertThrows(ConcurrencyException.class, pool::acquireConnection);
        long waited = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
        assertEquals(ConcurrencyException.WAIT_TIMEOUT_CONNECTION_POOL, timeout.getErrorCode());
        assertTrue(timeout.getMessage(), timeout.getMessage().contains("300 ms") && timeout.getMessage().contains("\"default\""));
        assertTrue("waited only " + waited + " ms", waited >= WAIT);

        // The pool still works.
        pool.releaseConnection(used);
        assertSame(used, pool.acquireConnection());
        pool.releaseConnection(used);
    }

    @Test(timeout = 20000)
    public void releasedConnectionEndsWait() throws Exception {
        ConnectionPool pool = defaultPool(15000);
        Accessor used = pool.acquireConnection();
        CompletableFuture<Accessor> waiting = CompletableFuture.supplyAsync(pool::acquireConnection);
        assertThrows(TimeoutException.class, () -> waiting.get(WAIT, TimeUnit.MILLISECONDS));
        pool.releaseConnection(used);
        assertSame(used, waiting.get(5, TimeUnit.SECONDS));
        pool.releaseConnection(used);
    }

    @Test(timeout = 20000)
    public void zeroWaitsUntilConnectionIsReleased() throws Exception {
        ConnectionPool pool = defaultPool(0);
        Accessor used = pool.acquireConnection();
        CompletableFuture<Accessor> waiting = CompletableFuture.supplyAsync(pool::acquireConnection);
        assertThrows(TimeoutException.class, () -> waiting.get(1, TimeUnit.SECONDS));
        pool.releaseConnection(used);
        assertSame(used, waiting.get(5, TimeUnit.SECONDS));
        pool.releaseConnection(used);
    }

    /** A thread that is woken up, but finds the connection taken by another one, must not start to wait from the beginning. */
    @Test(timeout = 20000)
    public void wakeUpDoesNotRestartTimeout() {
        ConnectionPool pool = defaultPool(WAIT);
        Accessor used = pool.acquireConnection();
        CompletableFuture<Accessor> waiting = CompletableFuture.supplyAsync(pool::acquireConnection);
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (!waiting.isDone() && System.nanoTime() < end) {
            synchronized (pool) {
                pool.notifyAll();
            }
            Thread.yield();
        }
        assertTrue("still waiting", waiting.isCompletedExceptionally());
        pool.releaseConnection(used);
    }

    @Test
    public void negativeWaitTimeout() {
        ConnectionPool pool = defaultPool(WAIT);
        assertThrows(IllegalArgumentException.class, () -> pool.setWaitTimeout(-1));
        assertEquals(WAIT, pool.getWaitTimeout());
    }

    /** A shared read pool hands out connections that are in use, so it never waits. */
    @Test(timeout = 20000)
    public void sharedReadPoolDoesNotWait() {
        ServerSession session = getEmulatedSession();
        ConnectionPool pool = new ReadConnectionPool("shared", session.getDatasourceLogin(), 1, 1, session);
        pool.setWaitTimeout(WAIT);
        pool.startUp();
        try {
            assertSame(pool.acquireConnection(), pool.acquireConnection());
        } finally {
            pool.shutDown();
        }
    }

    @Test(timeout = 20000)
    public void unionReleasesConnectionsAfterTimeout() {
        UnionPartitioningPolicy policy = new UnionPartitioningPolicy();
        policy.setConnectionPools(List.of("default", "second"));
        assertConnectionsReleasedAfterTimeout(policy, new ReadObjectQuery(Address.class));
    }

    @Test(timeout = 20000)
    public void hashUnionReleasesConnectionsAfterTimeout() {
        HashPartitioningPolicy policy = new HashPartitioningPolicy("ID", true);
        policy.setConnectionPools(List.of("default", "second"));
        assertConnectionsReleasedAfterTimeout(policy, new ReadObjectQuery(Address.class));
    }

    @Test(timeout = 20000)
    public void rangeUnionReleasesConnectionsAfterTimeout() {
        RangePartitioningPolicy policy = new RangePartitioningPolicy("ID", true);
        policy.addPartition(new RangePartition("default", 0, 9));
        policy.addPartition(new RangePartition("second", 10, 19));
        assertConnectionsReleasedAfterTimeout(policy, new ReadObjectQuery(Address.class));
    }

    @Test(timeout = 20000)
    public void valueUnionReleasesConnectionsAfterTimeout() {
        ValuePartitioningPolicy policy = new ValuePartitioningPolicy("ID", true);
        policy.addPartition(1, "default");
        policy.addPartition(2, "second");
        assertConnectionsReleasedAfterTimeout(policy, new ReadObjectQuery(Address.class));
    }

    @Test(timeout = 20000)
    public void replicationReleasesConnectionsAfterTimeout() {
        ReplicationPartitioningPolicy policy = new ReplicationPartitioningPolicy();
        policy.setConnectionPools(List.of("default", "second"));
        assertConnectionsReleasedAfterTimeout(policy, new DataModifyQuery());
    }

    @Test(timeout = 20000)
    public void roundRobinReplicationReleasesConnectionsAfterTimeout() {
        RoundRobinPartitioningPolicy policy = new RoundRobinPartitioningPolicy();
        policy.setConnectionPools(List.of("default", "second"));
        policy.setReplicateWrites(true);
        assertConnectionsReleasedAfterTimeout(policy, new DataModifyQuery());
    }

    @Test(timeout = 20000)
    public void replicationSkipsDeadPool() {
        ConnectionPool second = addSecondPool();
        second.setIsDead(true);
        ReplicationPartitioningPolicy policy = new ReplicationPartitioningPolicy();
        policy.setConnectionPools(List.of("second", "default"));
        List<Accessor> accessors = policy.getConnectionsForQuery(getEmulatedSession(), new DataModifyQuery(), new DatabaseRecord());
        assertEquals(1, accessors.size());
        assertSame(getEmulatedSession().getDefaultConnectionPool(), accessors.get(0).getPool());
    }

    /** Connections that belong to the transaction stay with it until it ends. */
    @Test(timeout = 20000)
    public void unionKeepsConnectionsOfTransaction() {
        ServerSession session = getEmulatedSession();
        ConnectionPool second = addSecondPool();
        Accessor used = second.acquireConnection();
        UnionPartitioningPolicy policy = new UnionPartitioningPolicy();
        policy.setConnectionPools(List.of("default", "second"));
        ClientSession client = session.acquireClientSession();
        client.beginTransaction();
        assertThrows(ConcurrencyException.class,
                () -> policy.getConnectionsForQuery(client, new ReadObjectQuery(Address.class), new DatabaseRecord()));
        assertNotNull(client.getWriteConnections().get("default"));
        assertEquals(0, session.getDefaultConnectionPool().getConnectionsAvailable().size());
        client.rollbackTransaction();
        client.release();
        assertEquals(1, session.getDefaultConnectionPool().getConnectionsAvailable().size());
        second.releaseConnection(used);
    }

    /** Let a policy that uses all pools time out on the second one. */
    private void assertConnectionsReleasedAfterTimeout(PartitioningPolicy policy, DatabaseQuery query) {
        ServerSession session = getEmulatedSession();
        ConnectionPool second = addSecondPool();
        Accessor used = second.acquireConnection();
        assertThrows(ConcurrencyException.class,
                () -> policy.getConnectionsForQuery(session, query, new DatabaseRecord()));
        assertEquals("connection of the first pool", 1, session.getDefaultConnectionPool().getConnectionsAvailable().size());
        second.releaseConnection(used);
        assertEquals(2, policy.getConnectionsForQuery(session, query, new DatabaseRecord()).size());
    }

    private ConnectionPool addSecondPool() {
        ServerSession session = getEmulatedSession();
        ConnectionPool pool = new ConnectionPool("second", session.getDatasourceLogin(), 1, 1, session);
        pool.setWaitTimeout(WAIT);
        pool.startUp();
        session.getConnectionPools().put(pool.getName(), pool);
        return pool;
    }

    private ConnectionPool defaultPool(int waitTimeout) {
        ConnectionPool pool = getEmulatedSession().getDefaultConnectionPool();
        pool.setWaitTimeout(waitTimeout);
        return pool;
    }
}
