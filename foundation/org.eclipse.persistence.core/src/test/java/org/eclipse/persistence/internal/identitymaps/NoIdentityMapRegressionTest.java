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

import java.io.ObjectStreamClass;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.eclipse.persistence.annotations.CacheIsolationType;
import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.descriptors.RelationalDescriptor;
import org.eclipse.persistence.descriptors.invalidation.NoExpiryCacheInvalidationPolicy;
import org.eclipse.persistence.exceptions.QueryException;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.internal.sessions.UnitOfWorkImpl;
import org.eclipse.persistence.mappings.AggregateObjectMapping;
import org.eclipse.persistence.mappings.DirectCollectionMapping;
import org.eclipse.persistence.platform.database.H2Platform;
import org.eclipse.persistence.queries.FetchGroup;
import org.eclipse.persistence.queries.FetchGroupTracker;
import org.eclipse.persistence.queries.QueryResultsCachePolicy;
import org.eclipse.persistence.queries.ReadAllQuery;
import org.eclipse.persistence.sessions.DatabaseLogin;
import org.eclipse.persistence.sessions.Session;
import org.eclipse.persistence.sessions.interceptors.CacheInterceptor;
import org.eclipse.persistence.sessions.interceptors.CacheKeyInterceptor;
import org.eclipse.persistence.sessions.server.ServerSession;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The six checks from the #3622 review, plus the stored-key and wrapped-hit neighbors.
 */
class NoIdentityMapRegressionTest {
    static class Item {
        public int id;
        public String label;
    }

    static class Owner {
        public int id;
        public List<String> tags;
    }

    @Test
    void refreshThenUpdateCommitsVersionEight() throws Exception {
        RelationalDescriptor descriptor = descriptor(Item.class);
        descriptor.addDirectMapping("label", "ITEM.LABEL");
        descriptor.useVersionLocking("ITEM.VER", true);
        withServer(server -> {
            UnitOfWorkImpl uow = (UnitOfWorkImpl) server.acquireUnitOfWork();
            Item item = (Item) uow.readObject(Item.class);
            uow.refreshObject(item);
            item.label = "edited";
            uow.commit();
            try (Connection connection = DriverManager.getConnection(server.getLogin().getConnectionString());
                    Statement statement = connection.createStatement();
                    java.sql.ResultSet rows = statement.executeQuery("SELECT LABEL, VER FROM ITEM")) {
                assertTrue(rows.next());
                assertEquals("edited", rows.getString(1));
                assertEquals(8, rows.getInt(2));
            }
        }, "refresh", descriptor);
    }

    @Test
    void protectedIsolationReadsTheStoredCollection() throws Exception {
        RelationalDescriptor descriptor = descriptor(Owner.class);
        descriptor.getCachePolicy().setCacheIsolation(CacheIsolationType.PROTECTED);
        DirectCollectionMapping tags = new DirectCollectionMapping();
        tags.setAttributeName("tags");
        tags.setReferenceTableName("TAGS");
        tags.setDirectFieldName("TAGS.LABEL");
        tags.addReferenceKeyFieldName("TAGS.OWNER_ID", "ITEM.ID");
        tags.useCollectionClass(ArrayList.class);
        tags.dontUseIndirection();
        descriptor.addMapping(tags);
        withServer(server -> {
            UnitOfWorkImpl first = (UnitOfWorkImpl) server.acquireUnitOfWork();
            first.readObject(Owner.class);
            first.release();
            UnitOfWorkImpl second = (UnitOfWorkImpl) server.acquireUnitOfWork();
            try {
                ReadAllQuery query = new ReadAllQuery(Owner.class);
                query.setShouldStoreBypassCache(true);
                query.setShouldRetrieveBypassCache(false);
                Owner owner = (Owner) ((List<?>) second.executeQuery(query)).getFirst();
                assertEquals(List.of("blue"), owner.tags);
            } finally {
                second.release();
            }
        }, "collection", descriptor);
    }

    @Test
    void partialFetchGroupReadsOmittedHeight() throws Exception {
        RelationalDescriptor descriptor = descriptor(Box.class);
        RelationalDescriptor size = new RelationalDescriptor();
        size.setJavaClass(Size.class);
        size.descriptorIsAggregate();
        size.addDirectMapping("width", "WIDTH");
        size.addDirectMapping("height", "HEIGHT");
        AggregateObjectMapping embedded = new AggregateObjectMapping();
        embedded.setAttributeName("size");
        embedded.setReferenceClass(Size.class);
        descriptor.addMapping(embedded);
        withServer(server -> {
            UnitOfWorkImpl first = (UnitOfWorkImpl) server.acquireUnitOfWork();
            first.readObject(Box.class);
            first.release();
            UnitOfWorkImpl second = (UnitOfWorkImpl) server.acquireUnitOfWork();
            try {
                second.beginEarlyTransaction();
                ReadAllQuery query = new ReadAllQuery(Box.class);
                FetchGroup group = new FetchGroup();
                group.addAttribute("size.width");
                query.setFetchGroup(group);
                Box box = (Box) ((List<?>) second.executeQuery(query)).getFirst();
                if (!box.size._persistence_isAttributeFetched("height")) {
                    box.size._persistence_getFetchGroup().onUnfetchedAttribute(box.size, "height");
                }
                assertEquals(6, box.size.height);
            } finally {
                second.release();
            }
        }, "aggregate", size, descriptor);
    }

    @Test
    void absentKeySkipsTheExpiryCallback() throws Exception {
        RelationalDescriptor descriptor = descriptor(Item.class);
        CountingPolicy policy = new CountingPolicy();
        descriptor.setCacheInvalidationPolicy(policy);
        withServer(server -> {
            var access = server.getIdentityMapAccessorInstance();
            IdentityMapManager manager = access.getIdentityMapManager();
            manager.getIdentityMap(descriptor);
            access.getFromIdentityMap(1, Item.class, false);
            access.getFromIdentityMapWithDeferredLock(1, Item.class, false, descriptor);
            ReadAllQuery query = new ReadAllQuery(Item.class);
            QueryResultsCachePolicy results = new QueryResultsCachePolicy(policy);
            results.setCacheType(NoIdentityMap.class);
            query.setQueryResultsCachePolicy(results);
            access.putQueryResult(query, List.of(), List.of());
            manager.getQueryResult(query, List.of(), true);
            assertEquals(0, policy.calls);
            assertEquals(0, policy.misses);
        }, "expiry", descriptor);
    }

    @Test
    void storedKeyStillAsksTheExpiryPolicy() throws Exception {
        RelationalDescriptor descriptor = storingDescriptor(Item.class);
        CountingPolicy policy = new CountingPolicy();
        descriptor.setCacheInvalidationPolicy(policy);
        withServer(server -> {
            Item item = new Item();
            item.id = 1;
            item.label = "original";
            server.getIdentityMapAccessor().putInIdentityMap(item);
            server.getIdentityMapAccessorInstance().getFromIdentityMap(1, Item.class, false);
            assertEquals(1, policy.calls);
            assertEquals(0, policy.misses);
        }, "stored", descriptor);
    }

    @Test
    void wrappedMissRaises6106() throws Exception {
        RelationalDescriptor descriptor = descriptor(Item.class);
        descriptor.getCachePolicy().setCacheInterceptorClass(WrappingCache.class);
        withServer(server -> {
            var access = server.getIdentityMapAccessorInstance();
            access.getIdentityMapManager().getIdentityMap(descriptor);
            QueryException expected = assertThrows(QueryException.class, () -> access.isValid(1, Item.class));
            assertEquals(QueryException.CLASS_PK_DOES_NOT_EXIST_IN_CACHE, expected.getErrorCode());
        }, "wrap", descriptor);
    }

    @Test
    void wrappedHitStaysValid() throws Exception {
        RelationalDescriptor descriptor = storingDescriptor(Item.class);
        descriptor.getCachePolicy().setCacheInterceptorClass(WrappingCache.class);
        withServer(server -> {
            Item item = new Item();
            item.id = 1;
            item.label = "original";
            server.getIdentityMapAccessor().putInIdentityMap(item);
            assertTrue(server.getIdentityMapAccessorInstance().isValid(1, Item.class));
        }, "hit", descriptor);
    }

    @Test
    void noIdentityMapKeepsTheMasterSerialVersionUID() {
        long uid = ObjectStreamClass.lookup(NoIdentityMap.class).getSerialVersionUID();
        assertEquals(-1550600483608407316L, uid);
    }

    private static RelationalDescriptor descriptor(Class<?> type) {
        RelationalDescriptor descriptor = new RelationalDescriptor();
        descriptor.setJavaClass(type);
        descriptor.setTableName("ITEM");
        descriptor.addPrimaryKeyFieldName("ITEM.ID");
        descriptor.addDirectMapping("id", "ITEM.ID");
        descriptor.useNoIdentityMap();
        descriptor.getQueryManager().checkDatabaseForDoesExist();
        return descriptor;
    }

    private static RelationalDescriptor storingDescriptor(Class<?> type) {
        RelationalDescriptor descriptor = descriptor(type);
        descriptor.useFullIdentityMap();
        return descriptor;
    }

    private static void withServer(Check check, String name, ClassDescriptor... descriptors) throws Exception {
        String url = "jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=-1";
        DatabaseLogin login = new DatabaseLogin(new H2Platform());
        login.setDriverClassName("org.h2.Driver");
        login.setConnectionString(url);
        ServerSession server = new ServerSession(login);
        server.dontLogMessages();
        for (ClassDescriptor descriptor : descriptors) {
            server.addDescriptor(descriptor);
        }
        try (Connection connection = DriverManager.getConnection(url);
                Statement statement = connection.createStatement()) {
            statement.execute("CREATE TABLE ITEM (ID INT PRIMARY KEY, LABEL VARCHAR(100), VER BIGINT, WIDTH INT, HEIGHT INT)");
            statement.execute("INSERT INTO ITEM VALUES (1, 'original', 7, 4, 6)");
            statement.execute("CREATE TABLE TAGS (OWNER_ID INT, LABEL VARCHAR(80))");
            statement.execute("INSERT INTO TAGS VALUES (1, 'blue')");
            server.login();
            try {
                check.run(server);
            } finally {
                server.logout();
            }
        }
    }

    private interface Check {
        void run(ServerSession server) throws Exception;
    }

    static class CountingPolicy extends NoExpiryCacheInvalidationPolicy {
        int calls;
        int misses;

        @Override
        public boolean isInvalidated(CacheKey key) {
            calls++;
            if (key.getKey() == null) {
                misses++;
            }
            return super.isInvalidated(key);
        }
    }

    public static class Tracked implements FetchGroupTracker {
        private FetchGroup group;
        private boolean refresh;
        private Session session;

        @Override
        public FetchGroup _persistence_getFetchGroup() {
            return group;
        }

        @Override
        public void _persistence_setFetchGroup(FetchGroup value) {
            group = value;
        }

        @Override
        public boolean _persistence_isAttributeFetched(String name) {
            return group == null || group.containsAttribute(name);
        }

        @Override
        public void _persistence_resetFetchGroup() {
            group = null;
        }

        @Override
        public boolean _persistence_shouldRefreshFetchGroup() {
            return refresh;
        }

        @Override
        public void _persistence_setShouldRefreshFetchGroup(boolean value) {
            refresh = value;
        }

        @Override
        public Session _persistence_getSession() {
            return session;
        }

        @Override
        public void _persistence_setSession(Session value) {
            session = value;
        }
    }

    public static class Box extends Tracked {
        public int id;
        public Size size;
    }

    public static class Size extends Tracked {
        public int width;
        public int height;
    }

    public static class WrappingCache extends CacheInterceptor {
        public WrappingCache(IdentityMap delegate, AbstractSession session) {
            super(delegate, session);
        }

        @Override
        public void release() {
            getTargetIdenttyMap().release();
        }

        @Override
        public IdentityMap clone() {
            return new WrappingCache(getTargetIdenttyMap().clone(), interceptedSession);
        }

        @Override
        protected CacheKeyInterceptor createCacheKeyInterceptor(CacheKey key) {
            return key == null ? null : new CacheKeyInterceptor(key);
        }

        @Override
        public CacheKey getCacheKeyForLock(Object primaryKey) {
            return createCacheKeyInterceptor(super.getCacheKeyForLock(primaryKey));
        }

        @Override
        public Map<Object, Object> getAllFromIdentityMapWithEntityPK(Object[] keys, ClassDescriptor descriptor, AbstractSession session) {
            return getTargetIdenttyMap().getAllFromIdentityMapWithEntityPK(keys, descriptor, session);
        }

        @Override
        public Map<Object, CacheKey> getAllCacheKeysFromIdentityMapWithEntityPK(Object[] keys, ClassDescriptor descriptor, AbstractSession session) {
            return getTargetIdenttyMap().getAllCacheKeysFromIdentityMapWithEntityPK(keys, descriptor, session);
        }
    }
}
