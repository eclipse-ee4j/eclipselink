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
package org.eclipse.persistence.internal.jpa;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Map;

import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.descriptors.partitioning.PartitioningPolicy;
import org.eclipse.persistence.descriptors.partitioning.RoundRobinPartitioningPolicy;
import org.eclipse.persistence.exceptions.DatabaseException;
import org.eclipse.persistence.internal.databaseaccess.Accessor;
import org.eclipse.persistence.internal.databaseaccess.DatabaseCall;
import org.eclipse.persistence.internal.helper.EntityAgentProperties;
import org.eclipse.persistence.internal.sessions.AbstractRecord;
import org.eclipse.persistence.internal.sessions.IsolatedClientSession;
import org.eclipse.persistence.queries.Call;
import org.eclipse.persistence.queries.DatabaseQuery;
import org.eclipse.persistence.sessions.server.ClientSession;
import org.eclipse.persistence.sessions.server.ConnectionPolicy;
import org.eclipse.persistence.sessions.server.ConnectionPool;

/**
 * Refreshes the shared cache for an entity agent that keeps connections. Each read selects its connection pool as a read
 * of the persistence unit does. If the agent keeps a connection of that pool, the read uses it, because it can be the
 * last one. The session of the agent cannot do this, because the lazy relations of the cached objects would refer to it.
 */
final class CacheRefreshSession extends IsolatedClientSession {

    CacheRefreshSession(ClientSession agent) {
        super(agent.getParent(), policy(agent), properties(agent));
    }

    private static ConnectionPolicy policy(ClientSession agent) {
        ConnectionPolicy policy = (ConnectionPolicy) agent.getParent().getDefaultConnectionPolicy().clone();
        policy.setIsLazy(true);
        return policy;
    }

    /** The reads can need the properties, for example a tenant id. */
    private static Map<String, Object> properties(ClientSession agent) {
        Map<String, Object> properties = EntityAgentImpl.copyProperties(agent.getProperties());
        properties.remove(EntityAgentProperties.ENTITY_AGENT);
        return properties;
    }

    @Override
    protected boolean shouldExecuteLocally(DatabaseQuery query) {
        return true;
    }

    @Override
    public Object executeCall(Call call, AbstractRecord translationRow, DatabaseQuery query) throws DatabaseException {
        if (query.getAccessors() != null) {
            return basicExecuteCall(call, translationRow, query);
        }
        Collection<Accessor> accessors = getAccessors(call, translationRow, query);
        query.setAccessors(accessors);
        boolean finished = true;
        Throwable failure = null;
        try {
            // The same events as for a read of the persistence unit. The agent has already prepared its own connections.
            if (getParent().hasEventManager()) {
                for (Accessor accessor : accessors) {
                    if (!isKept(accessor) && !accessor.usesExternalConnectionPooling()) {
                        getParent().getEventManager().postAcquireConnection(accessor);
                    }
                }
            }
            Object result = basicExecuteCall(call, translationRow, query);
            finished = call.isFinished();
            if (!finished && query.isObjectLevelReadQuery()) {
                ((DatabaseCall) call).setHasAllocatedConnection(true);
            }
            return result;
        } catch (RuntimeException | Error original) {
            failure = original;
            throw original;
        } finally {
            if (finished) {
                try {
                    releaseConnectionAfterCall(query);
                } catch (RuntimeException | Error cleanup) {
                    if (failure == null) {
                        throw cleanup;
                    }
                    if (cleanup != failure) {
                        failure.addSuppressed(cleanup);
                    }
                }
            }
        }
    }

    @Override
    public void releaseConnectionAfterCall(DatabaseQuery query) {
        List<Accessor> acquired = new ArrayList<>(query.getAccessors());
        acquired.removeIf(this::isKept);
        query.setAccessors(acquired);
        getParent().releaseConnectionAfterCall(query);
    }

    private boolean isKept(Accessor accessor) {
        return getWriteConnections().containsValue(accessor);
    }

    @Override
    public Collection<Accessor> getAccessors(Call call, AbstractRecord translationRow, DatabaseQuery query) {
        ClassDescriptor descriptor = query.getDescriptor();
        for (PartitioningPolicy policy : Arrays.asList(query.getPartitioningPolicy(),
                descriptor == null ? null : descriptor.getPartitioningPolicy(), getPartitioningPolicy())) {
            if (policy != null) {
                Collection<Accessor> accessors = getAccessors(policy, translationRow, query);
                if (accessors != null) {
                    return accessors;
                }
            }
        }
        ConnectionPool pool = getParent().getReadConnectionPool();
        Accessor kept = getWriteConnections().get(pool.getName());
        return List.of(kept == null ? pool.acquireConnection() : kept);
    }

    private Collection<Accessor> getAccessors(PartitioningPolicy policy, AbstractRecord translationRow, DatabaseQuery query) {
        if (policy instanceof RoundRobinPartitioningPolicy roundRobin) {
            // Each of its pools is as good as the others, but it would wait for a connection of the next one.
            for (String pool : roundRobin.getConnectionPools()) {
                Accessor kept = getWriteConnections().get(pool);
                if (kept != null) {
                    return List.of(kept);
                }
            }
        }
        // The policies use the write connection of a client session if it has one of the selected pool.
        return policy.getConnectionsForQuery(this, query, translationRow);
    }
}
