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
//     12/13/2026-6.0 Doug Clarke
//       - initial API and implementation, developed with assistance from Claude Code (Anthropic), per the Eclipse
//         Foundation generative AI policy.
package org.eclipse.persistence.testing.tests.junit.identitymaps;

import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.internal.helper.DatabaseField;
import org.eclipse.persistence.internal.identitymaps.CacheKey;
import org.eclipse.persistence.internal.identitymaps.WeakCacheKey;
import org.eclipse.persistence.internal.identitymaps.WeakIdentityMap;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.internal.sessions.DatabaseSessionImpl;
import org.eclipse.persistence.internal.sessions.UnitOfWorkImpl;
import org.eclipse.persistence.queries.ReadObjectQuery;
import org.eclipse.persistence.sessions.DatabaseLogin;
import org.eclipse.persistence.sessions.DatabaseRecord;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * A unit of work reads an object into a weak cache. Only the cache key refers to the new shared object until it is
 * cloned, so a garbage collection at that point must not lose it. No database is needed.
 */
public class WeakCacheBuildTest {

    private static volatile boolean collect;

    public static class Item {
        public int id;
        public String name;
    }

    /** A weak identity map that runs the garbage collector whenever a cached object is requested. */
    public static class CollectingIdentityMap extends WeakIdentityMap {
        public CollectingIdentityMap(int size, ClassDescriptor descriptor, AbstractSession session, boolean isolated) {
            super(size, descriptor, session, isolated);
        }

        @Override
        public CacheKey createCacheKey(Object primaryKey, Object object, Object writeLockValue, long readTime) {
            return new WeakCacheKey(primaryKey, object, writeLockValue, readTime, isIsolated) {
                @Override
                public Object getObject() {
                    if (collect) {
                        System.gc();
                    }
                    return super.getObject();
                }
            };
        }
    }

    @AfterEach
    void stopCollecting() {
        collect = false;
    }

    @Test
    void objectIsNotCollectedBetweenBuildingAndCloningIt() {
        DatabaseSessionImpl session = new DatabaseSessionImpl(new DatabaseLogin());
        session.dontLogMessages();
        ClassDescriptor descriptor = new ClassDescriptor();
        descriptor.setJavaClass(Item.class);
        descriptor.setTableName("ITEM");
        descriptor.addPrimaryKeyFieldName("ITEM.ID");
        descriptor.addDirectMapping("id", "ID");
        descriptor.addDirectMapping("name", "NAME");
        descriptor.setIdentityMapClass(CollectingIdentityMap.class);
        session.addDescriptor(descriptor);
        session.initializeDescriptors();

        UnitOfWorkImpl unitOfWork = session.acquireUnitOfWork();
        ReadObjectQuery query = new ReadObjectQuery(Item.class);
        query.setDescriptor(descriptor);
        query.setSession(unitOfWork);
        DatabaseRecord row = new DatabaseRecord();
        row.put(new DatabaseField("ITEM.ID"), 1);
        row.put(new DatabaseField("ITEM.NAME"), "one");

        collect = true;
        Item clone = (Item) descriptor.getObjectBuilder().buildObject(query, row);

        assertNotNull(clone);
        assertEquals(1, clone.id);
        assertEquals("one", clone.name);
    }
}
