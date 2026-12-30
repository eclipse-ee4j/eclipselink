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
package org.eclipse.persistence.jpa.test.query;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Table;

import org.eclipse.persistence.descriptors.partitioning.PinnedPartitioningPolicy;
import org.eclipse.persistence.descriptors.partitioning.RoundRobinPartitioningPolicy;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.queries.DataReadQuery;
import org.eclipse.persistence.queries.DeleteAllQuery;
import org.eclipse.persistence.sessions.DatabaseLogin;
import org.eclipse.persistence.sessions.SessionEvent;
import org.eclipse.persistence.sessions.SessionEventAdapter;
import org.eclipse.persistence.sessions.server.ConnectionPool;
import org.eclipse.persistence.sessions.server.ServerSession;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/** The entire delete must use the same fallback connection. */
@RunWith(EmfRunner.class)
public class TestDeletePoolFailover {

    @Entity(name = "FailoverItem")
    @Table(name = "FAILOVER_ITEM")
    public static class Item {
        @Id
        int id;

        @ElementCollection
        @CollectionTable(name = "FAILOVER_TAG", joinColumns = @JoinColumn(name = "ITEM_ID"))
        Set<String> tags = new HashSet<>();
    }

    @Emf(name = "deletePoolFailover", createTables = DDLGen.DROP_CREATE, classes = Item.class)
    private EntityManagerFactory emf;

    @Test
    public void withoutListener() {
        checkDelete(1, false);
    }

    @Test
    public void listenerAlreadyHoldsFallback() {
        checkDelete(2, true);
    }

    private void checkDelete(int id, boolean withListener) {
        emf.runInTransaction(em -> {
            Item item = new Item();
            item.id = id;
            em.persist(item);
        });
        ServerSession server = emf.unwrap(ServerSession.class);
        ConnectionPool fallback = server.getConnectionPool("default");
        int inUse = checkedOut(fallback);
        // No JDBC driver handles this URL. Use the normal pool failover path without a network outage.
        DatabaseLogin login = (DatabaseLogin) server.getLogin().clone();
        login.setConnectionString("jdbc:unavailable:primary");
        ConnectionPool primary = new ConnectionPool("unavailable", login, 0, 0, 5, server);
        primary.addFailoverConnectionPool("default");
        server.addConnectionPool(primary);
        SessionEventAdapter listener = new SessionEventAdapter() {
            @Override
            public void postBeginTransaction(SessionEvent event) {
                if (event.getSession().isClientSession()) {
                    DataReadQuery read = new DataReadQuery("SELECT ID FROM FAILOVER_ITEM");
                    read.setPartitioningPolicy(new PinnedPartitioningPolicy("default"));
                    event.getSession().executeQuery(read);
                }
            }
        };
        if (withListener) {
            server.getEventManager().addListener(listener);
        }
        try {
            DeleteAllQuery query = new DeleteAllQuery(Item.class);
            query.setPartitioningPolicy(new RoundRobinPartitioningPolicy(List.of("unavailable")));
            var builder = query.getExpressionBuilder();
            query.setSelectionCriteria(builder.isEmpty("tags").and(builder.get("id").equal(id)));
            assertEquals(1, server.executeQuery(query));
            assertTrue("The primary pool must have failed over", primary.isDead());
            assertEquals("The delete left a connection checked out of the fallback pool", inUse, checkedOut(fallback));
        } finally {
            if (withListener) {
                server.getEventManager().removeListener(listener);
            }
            server.getConnectionPools().remove("unavailable");
        }
        emf.runInTransaction(em -> assertTrue(em.createQuery("SELECT i.id FROM FailoverItem i WHERE i.id = :id", Integer.class)
                .setParameter("id", id).getResultList().isEmpty()));
    }

    private int checkedOut(ConnectionPool pool) {
        return pool.getTotalNumberOfConnections() - pool.getConnectionsAvailable().size();
    }

    private static ConnectionPool offline(ServerSession server, String name, String backup) {
        DatabaseLogin login = (DatabaseLogin) server.getLogin().clone();
        login.setConnectionString("jdbc:unavailable:" + name);
        ConnectionPool primary = new ConnectionPool(name, login, 0, 0, 5, server);
        primary.addFailoverConnectionPool(backup);
        server.addConnectionPool(primary);
        return primary;
    }

    @Test
    public void readWithOnlySecondBackupAvailable() {
        ServerSession server = emf.unwrap(ServerSession.class);
        ConnectionPool first = offline(server, "first", "second");
        ConnectionPool second = offline(server, "second", "default");
        ConnectionPool fallback = server.getConnectionPool("default");
        int inUse = checkedOut(fallback);
        try {
            // Let first fail over to second. Second fails over to the default pool.
            var connection = first.acquireConnection();
            connection.getPool().releaseConnection(connection);
            assertTrue(first.isDead());
            assertTrue(second.isDead());
            DataReadQuery read = new DataReadQuery("SELECT ID FROM FAILOVER_ITEM");
            read.setPartitioningPolicy(new RoundRobinPartitioningPolicy(List.of("first", "second")));
            // A fresh policy starts with second, whose backup is still available.
            server.executeQuery(read);
            assertEquals(inUse, checkedOut(fallback));
        } finally {
            server.getConnectionPools().remove("first");
            server.getConnectionPools().remove("second");
        }
    }

    @Test
    public void twoHealthyBackups() {
        ServerSession server = emf.unwrap(ServerSession.class);
        var other = new ConnectionPool("other", (DatabaseLogin) server.getLogin().clone(), 0, 0, 5, server);
        server.addConnectionPool(other);
        ConnectionPool first = offline(server, "first", "default");
        ConnectionPool second = offline(server, "second", "other");
        try {
            for (var pool : List.of(first, second)) {
                var connection = pool.acquireConnection();
                connection.getPool().releaseConnection(connection);
                assertTrue(pool.isDead());
            }
            RoundRobinPartitioningPolicy policy = new RoundRobinPartitioningPolicy(List.of("first", "second"));
            Set<String> used = new HashSet<>();
            for (int i = 0; i < 4; i++) {
                var connection = policy.nextAccessor(server, new DataReadQuery("SELECT ID FROM FAILOVER_ITEM"));
                used.add(connection.getPool().getName());
                connection.getPool().releaseConnection(connection);
            }
            assertEquals(Set.of("default", "other"), used);
        } finally {
            server.getConnectionPools().remove("first");
            server.getConnectionPools().remove("second");
            server.getConnectionPools().remove("other");
            other.shutDown();
        }
    }
}
