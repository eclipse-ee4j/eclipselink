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
//     12/20/2026-6.0 Doug Clarke
//       - initial API and implementation, developed with assistance from Claude Code (Anthropic), per the Eclipse
//         Foundation generative AI policy.
package org.eclipse.persistence.testing.tests.junit.identitymaps;

import org.eclipse.persistence.annotations.CacheIsolationType;
import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.descriptors.DescriptorEvent;
import org.eclipse.persistence.descriptors.DescriptorEventAdapter;
import org.eclipse.persistence.internal.helper.DatabaseField;
import org.eclipse.persistence.internal.identitymaps.FullIdentityMap;
import org.eclipse.persistence.internal.identitymaps.IdentityMap;
import org.eclipse.persistence.internal.identitymaps.WeakIdentityMap;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.internal.sessions.DatabaseSessionImpl;
import org.eclipse.persistence.internal.sessions.IsolatedClientSession;
import org.eclipse.persistence.internal.sessions.UnitOfWorkImpl;
import org.eclipse.persistence.queries.ReadObjectQuery;
import org.eclipse.persistence.sessions.DatabaseLogin;
import org.eclipse.persistence.sessions.DatabaseRecord;
import org.eclipse.persistence.sessions.server.ConnectionPolicy;
import org.eclipse.persistence.sessions.server.ServerSession;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * A postBuild listener replaces the new object in the identity map. The unit of work must clone the replacement, which
 * is what the identity map holds, and not the object that was built first. No database is needed.
 */
public class CacheReplacementBuildTest {

    public static class Item {
        public int id;
        public String name;
    }

    /** Replaces the object built into the cache of the given session, and keeps the replacement reachable. */
    private static class ReplacingListener extends DescriptorEventAdapter {
        private final AbstractSession target;
        private Item replacement;

        ReplacingListener(AbstractSession target) {
            this.target = target;
        }

        @Override
        public void postBuild(DescriptorEvent event) {
            if (replacement == null
                    && target.getIdentityMapAccessor().getFromIdentityMap(1, Item.class) == event.getSource()) {
                replacement = new Item();
                replacement.id = ((Item) event.getSource()).id;
                replacement.name = "replacement";
                target.getIdentityMapAccessor().putInIdentityMap(replacement);
            }
        }
    }

    @ParameterizedTest
    @CsvSource({"WEAK,false", "WEAK,true", "FULL,false", "FULL,true"})
    void replacementIsCloned(String cache, boolean refresh) {
        DatabaseSessionImpl session = new DatabaseSessionImpl(new DatabaseLogin());
        ClassDescriptor descriptor = initialize(session, cache, CacheIsolationType.SHARED);

        assertReplacementIsCloned(descriptor, session, session.acquireUnitOfWork(), refresh);
    }

    /** The client session builds its protected object from the shared object that the server session caches. */
    @ParameterizedTest
    @CsvSource({"WEAK,false", "WEAK,true", "FULL,false", "FULL,true"})
    void replacementOfSharedObjectIsUsedForProtectedObject(String cache, boolean refresh) {
        ServerSession server = new ServerSession(new DatabaseLogin());
        ClassDescriptor descriptor = initialize(server, cache, CacheIsolationType.PROTECTED);
        IsolatedClientSession client = new IsolatedClientSession(server, new ConnectionPolicy("default"));

        assertReplacementIsCloned(descriptor, server, client.acquireUnitOfWork(), refresh);
    }

    private static ReadObjectQuery query(ClassDescriptor descriptor, AbstractSession session) {
        ReadObjectQuery query = new ReadObjectQuery(Item.class);
        query.setDescriptor(descriptor);
        query.setSession(session);
        return query;
    }

    private static DatabaseRecord row() {
        DatabaseRecord row = new DatabaseRecord();
        row.put(new DatabaseField("ITEM.ID"), 1);
        row.put(new DatabaseField("ITEM.NAME"), "built");
        return row;
    }

    private static ClassDescriptor initialize(DatabaseSessionImpl session, String cache, CacheIsolationType isolation) {
        session.dontLogMessages();
        Class<? extends IdentityMap> identityMap = "WEAK".equals(cache) ? WeakIdentityMap.class : FullIdentityMap.class;
        ClassDescriptor descriptor = new ClassDescriptor();
        descriptor.setJavaClass(Item.class);
        descriptor.setTableName("ITEM");
        descriptor.addPrimaryKeyFieldName("ITEM.ID");
        descriptor.addDirectMapping("id", "ID");
        descriptor.addDirectMapping("name", "NAME");
        descriptor.setIdentityMapClass(identityMap);
        descriptor.setRemoteIdentityMapClass(identityMap);
        descriptor.setCacheIsolation(isolation);
        // Read protected objects through the cache of the client session too, and not directly into the unit of work.
        descriptor.getCachePolicy().setUnitOfWorkCacheIsolationLevel(ClassDescriptor.USE_SESSION_CACHE_AFTER_TRANSACTION);
        session.addDescriptor(descriptor);
        session.initializeDescriptors();
        return descriptor;
    }

    private static void assertReplacementIsCloned(ClassDescriptor descriptor, AbstractSession cachingSession,
            UnitOfWorkImpl unitOfWork, boolean refresh) {
        ReplacingListener listener = new ReplacingListener(cachingSession);
        descriptor.getEventManager().addListener(listener);

        ReadObjectQuery query = query(descriptor, unitOfWork);
        if (refresh) {
            query.refreshIdentityMapResult();
        }

        Item clone = (Item) descriptor.getObjectBuilder().buildObject(query, row());

        assertNotNull(listener.replacement, "the listener did not see the object in the cache");
        assertSame(listener.replacement, cachingSession.getIdentityMapAccessor().getFromIdentityMap(1, Item.class));
        assertEquals("replacement", clone.name);
    }
}
