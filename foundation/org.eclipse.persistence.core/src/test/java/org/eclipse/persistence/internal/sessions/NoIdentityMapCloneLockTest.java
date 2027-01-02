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
package org.eclipse.persistence.internal.sessions;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.eclipse.persistence.config.ReferenceMode;
import org.eclipse.persistence.descriptors.CacheIndex;
import org.eclipse.persistence.descriptors.RelationalDescriptor;
import org.eclipse.persistence.exceptions.QueryException;
import org.eclipse.persistence.internal.descriptors.PersistenceEntity;
import org.eclipse.persistence.internal.identitymaps.CacheId;
import org.eclipse.persistence.internal.identitymaps.CacheKey;
import org.eclipse.persistence.internal.identitymaps.NoIdentityMap;
import org.eclipse.persistence.logging.AbstractSessionLog;
import org.eclipse.persistence.logging.SessionLog;
import org.eclipse.persistence.logging.SessionLogEntry;
import org.eclipse.persistence.platform.database.DerbyPlatform;
import org.eclipse.persistence.queries.DoesExistQuery;
import org.eclipse.persistence.sessions.DatabaseLogin;
import org.eclipse.persistence.sessions.server.ConnectionPolicy;
import org.eclipse.persistence.sessions.server.ServerSession;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Cache type NONE must keep the old miss behavior once lookup returns a key. */
public class NoIdentityMapCloneLockTest {

    @Test
    public void isValidThrowsWhenTheIdIsNotCached() {
        ServerSession session = session();
        Row row = new Row();
        row.id = 4;

        assertThrows(QueryException.class, () -> session.getIdentityMapAccessor().isValid(row.id, Row.class));
        assertThrows(QueryException.class, () -> session.getIdentityMapAccessor().getRemainingValidTime(row));
    }

    @Test
    public void doesExistDoesNotTreatAMissAsPresent() {
        ServerSession session = session();
        Row row = new Row();
        row.id = 4;
        DoesExistQuery query = new DoesExistQuery();
        query.checkCacheForDoesExist();

        Object found = query.checkEarlyReturn(row, row.id, session, null);

        assertEquals(Boolean.FALSE, found);
    }

    @Test
    public void cloneLookupDoesNotWaitOnTheMissKey() throws Exception {
        ServerSession session = session();
        RelationalDescriptor descriptor = (RelationalDescriptor) session.getDescriptor(Row.class);
        CacheKey miss = session.getIdentityMapAccessorInstance().getCacheKeyForObject(4, Row.class, descriptor, false);
        assertFalse(CacheKey.caches(miss));
        UnitOfWorkImpl unitOfWork = new UnitOfWorkImpl(session, ReferenceMode.HARD);
        UnitOfWorkIdentityMapAccessor unitAccessor = (UnitOfWorkIdentityMapAccessor) unitOfWork.getIdentityMapAccessorInstance();
        ConnectionPolicy policy = new ConnectionPolicy();
        policy.setLogin(session.getDatasourceLogin());
        IsolatedClientSession isolated = new IsolatedClientSession(session, policy);
        IsolatedClientSessionIdentityMapAccessor isolatedAccessor =
                (IsolatedClientSessionIdentityMapAccessor) isolated.getIdentityMapAccessorInstance();

        miss.getInstanceLock().lock();
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<Object> fromUnitOfWork = executor.submit(() ->
                    unitAccessor.getAndCloneCacheKeyFromParent(4, null, Row.class, false, descriptor));
            Future<Object> fromIsolated = executor.submit(() ->
                    isolatedAccessor.getAndCloneCacheKeyFromParent(4, null, Row.class, false, descriptor));
            assertNull(fromUnitOfWork.get(2, TimeUnit.SECONDS));
            assertNull(fromIsolated.get(2, TimeUnit.SECONDS));
        } catch (TimeoutException timedOut) {
            throw new AssertionError("clone lookup waited on the shared miss key", timedOut);
        } finally {
            miss.getInstanceLock().unlock();
            executor.shutdownNow();
        }
    }

    @Test
    public void indexRefusesTheMissKey() {
        ServerSession session = session();
        RelationalDescriptor descriptor = (RelationalDescriptor) session.getDescriptor(Row.class);
        CacheIndex index = new CacheIndex("HOLDER.ID");
        descriptor.getCachePolicy().addCacheIndex(index);
        Row row = new Row();
        row.id = 4;
        CacheKey miss = session.getIdentityMapAccessorInstance().getCacheKeyForObject(row.id, Row.class, descriptor, false);
        ObjectChangeSet activeMiss = new ObjectChangeSet(row.id, descriptor, row, null, true);
        activeMiss.setActiveCacheKey(miss);
        ObjectChangeSet lookupMiss = new ObjectChangeSet(row.id, descriptor, row, null, true);

        CacheId indexValue = new CacheId(new Object[] {row.id});
        assertNull(session.getIdentityMapAccessorInstance().getCacheKeyByIndex(index, indexValue, false, descriptor));

        descriptor.getCachePolicy().indexObjectInCache(activeMiss, row, descriptor, session);
        descriptor.getCachePolicy().indexObjectInCache(lookupMiss, row, descriptor, session);

        CacheKey indexed = session.getIdentityMapAccessorInstance().getCacheKeyByIndex(index, indexValue, false, descriptor);
        assertNull(indexed, indexed == null ? "" : indexed.getClass().getName() + " " + indexed);
    }

    @Test
    public void registerExistingDoesNotLockOrLogTheMissKey() {
        ServerSession session = session();
        RelationalDescriptor descriptor = (RelationalDescriptor) session.getDescriptor(Row.class);
        session.getProject().setAllowExtendedCacheLogging(true);
        RecordingLog log = new RecordingLog();
        session.setSessionLog(log);
        UnitOfWorkImpl unitOfWork = new UnitOfWorkImpl(session, ReferenceMode.HARD);
        unitOfWork.setSessionLog(log);
        unitOfWork.getProject().setAllowExtendedCacheLogging(true);
        Row row = new Row();
        row.id = 4;
        CacheKey miss = session.getIdentityMapAccessorInstance().getCacheKeyForObject(row.id, Row.class, descriptor, false);
        row.cacheKey = miss;

        Object registered = unitOfWork.registerExistingObject(row, descriptor, row.id, false);

        assertTrue(registered instanceof PersistenceEntity);
        CacheKey cloneKey = ((PersistenceEntity) registered)._persistence_getCacheKey();
        assertNotSame(miss, cloneKey);
        assertNull(miss.getObject());
        assertTrue(log.messages.contains("cache_miss"), log.messages.toString());
        assertFalse(log.messages.contains("cache_hit"));
        assertFalse(log.messages.contains("cache_thread_info"));
    }

    @Test
    public void unlockedMergeStoresATemporaryKey() {
        ServerSession session = session();
        RelationalDescriptor descriptor = (RelationalDescriptor) session.getDescriptor(Row.class);
        UnitOfWorkImpl unitOfWork = new UnitOfWorkImpl(session, ReferenceMode.HARD);
        Row clone = new Row();
        clone.id = 4;
        CacheKey miss = session.getIdentityMapAccessorInstance().getCacheKeyForObject(clone.id, Row.class, descriptor, false);
        ObjectChangeSet changeSet = new ObjectChangeSet(clone.id, descriptor, clone, null, true);
        changeSet.setActiveCacheKey(miss);
        MergeManager manager = new MergeManager(unitOfWork);

        CacheKey stored = manager.mergeChangesOfWorkingCopyIntoOriginal(clone, changeSet, descriptor, session, unitOfWork);

        assertNotSame(miss, stored);
        assertTrue(CacheKey.caches(stored));
        assertEquals(clone.id, ((Number) stored.getKey()).intValue());
        assertNull(session.getIdentityMapAccessorInstance().getIdentityMapManager().getIdentityMap(descriptor).get(clone.id));
        assertEquals(0, session.getIdentityMapAccessorInstance().getIdentityMapManager().getIdentityMap(descriptor).getSize());
    }

    @Test
    public void protectedCloneDoesNotLockTheMissKey() {
        ServerSession session = session();
        RelationalDescriptor descriptor = (RelationalDescriptor) session.getDescriptor(Row.class);
        descriptor.setShouldAcquireCascadedLocks(true);
        UnitOfWorkImpl unitOfWork = new UnitOfWorkImpl(session, ReferenceMode.HARD);
        Row cached = new Row();
        cached.id = 4;
        CacheKey miss = session.getIdentityMapAccessorInstance().getCacheKeyForObject(cached.id, Row.class, descriptor, false);

        Object clone = unitOfWork.createProtectedInstanceFromCachedData(cached, null, descriptor);

        assertNotSame(cached, clone);
        assertNull(unitOfWork.objectsLockedForClone);
        assertNull(miss.getObject());
        assertFalse(miss.isAcquired());
    }

    private static ServerSession session() {
        RelationalDescriptor descriptor = new RelationalDescriptor();
        descriptor.setJavaClass(Row.class);
        descriptor.setTableName("HOLDER");
        descriptor.addPrimaryKeyFieldName("HOLDER.ID");
        descriptor.addDirectMapping("id", "HOLDER.ID");
        descriptor.useNoIdentityMap();
        descriptor.getQueryManager().checkDatabaseForDoesExist();
        ServerSession session = new ServerSession(new DatabaseLogin(new DerbyPlatform()));
        session.dontLogMessages();
        session.addDescriptor(descriptor);
        session.initializeDescriptors();
        assertTrue(session.getIdentityMapAccessorInstance().getIdentityMapManager().getIdentityMap(descriptor) instanceof NoIdentityMap);
        return session;
    }

    public static class Row implements PersistenceEntity {
        public int id;
        private CacheKey cacheKey;

        @Override
        public Object _persistence_getId() {
            return id;
        }

        @Override
        public void _persistence_setId(Object primaryKey) {
            if (primaryKey instanceof Number value) {
                id = value.intValue();
            }
        }

        @Override
        public CacheKey _persistence_getCacheKey() {
            return cacheKey;
        }

        @Override
        public void _persistence_setCacheKey(CacheKey cacheKey) {
            this.cacheKey = cacheKey;
        }
    }

    private static final class RecordingLog extends AbstractSessionLog {
        private final List<String> messages = new ArrayList<>();

        private RecordingLog() {
            setLevel(SessionLog.ALL);
        }

        @Override
        public void log(SessionLogEntry entry) {
            messages.add(entry.getMessage());
        }
    }
}
