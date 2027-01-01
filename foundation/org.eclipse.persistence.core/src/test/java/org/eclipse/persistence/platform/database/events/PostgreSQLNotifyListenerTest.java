/*
 * Copyright (c) 2027 Contributors to the Eclipse Foundation. All rights reserved.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License v. 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0,
 * or the Eclipse Distribution License v. 1.0 which is available at
 * http://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: EPL-2.0 OR BSD-3-Clause
 */

package org.eclipse.persistence.platform.database.events;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import java.util.Arrays;

import org.eclipse.persistence.annotations.DatabaseChangeNotificationType;
import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.internal.identitymaps.CacheKey;
import org.eclipse.persistence.internal.sessions.DatabaseSessionImpl;
import org.eclipse.persistence.sessions.DatabaseLogin;
import org.junit.jupiter.api.Test;

class PostgreSQLNotifyListenerTest {

    @Test
    void notifyInvalidatesOnlyTheNamedTable() {
        DatabaseSessionImpl session = new DatabaseSessionImpl(new DatabaseLogin());
        session.dontLogMessages();
        ClassDescriptor coffee = descriptor(Coffee.class, "COFFEE");
        ClassDescriptor tea = descriptor(Tea.class, "TEA");
        session.addDescriptors(Arrays.asList(coffee, tea));
        session.initializeDescriptors(Arrays.asList(coffee, tea), false);

        Coffee cachedCoffee = new Coffee();
        cachedCoffee.id = 1;
        Tea cachedTea = new Tea();
        cachedTea.id = 2;
        session.getIdentityMapAccessorInstance().putInIdentityMap(cachedCoffee, 1, null, 0, coffee);
        session.getIdentityMapAccessorInstance().putInIdentityMap(cachedTea, 2, null, 0, tea);

        PostgreSQLNotifyListener listener = new PostgreSQLNotifyListener();
        listener.indexDescriptors(session);
        listener.onNotify(session, "COFFEE");

        CacheKey coffeeKey = session.getIdentityMapAccessorInstance().getCacheKeyForObject(1, Coffee.class, coffee, true);
        CacheKey teaKey = session.getIdentityMapAccessorInstance().getCacheKeyForObject(2, Tea.class, tea, true);
        assertEquals(CacheKey.CACHE_KEY_INVALID, coffeeKey.getInvalidationState());
        assertNotEquals(CacheKey.CACHE_KEY_INVALID, teaKey.getInvalidationState());
    }

    @Test
    void unknownPayloadLeavesTheCache() {
        DatabaseSessionImpl session = new DatabaseSessionImpl(new DatabaseLogin());
        session.dontLogMessages();
        ClassDescriptor coffee = descriptor(Coffee.class, "COFFEE");
        session.addDescriptors(Arrays.asList(coffee));
        session.initializeDescriptors(Arrays.asList(coffee), false);
        Coffee cachedCoffee = new Coffee();
        cachedCoffee.id = 1;
        session.getIdentityMapAccessorInstance().putInIdentityMap(cachedCoffee, 1, null, 0, coffee);

        PostgreSQLNotifyListener listener = new PostgreSQLNotifyListener();
        listener.indexDescriptors(session);
        listener.onNotify(session, "MISSING");
        listener.onNotify(session, null);

        CacheKey coffeeKey = session.getIdentityMapAccessorInstance().getCacheKeyForObject(1, Coffee.class, coffee, true);
        assertNotEquals(CacheKey.CACHE_KEY_INVALID, coffeeKey.getInvalidationState());
    }

    @Test
    void noneIsNotIndexed() {
        DatabaseSessionImpl session = new DatabaseSessionImpl(new DatabaseLogin());
        session.dontLogMessages();
        ClassDescriptor coffee = descriptor(Coffee.class, "COFFEE");
        coffee.getCachePolicy().setDatabaseChangeNotificationType(DatabaseChangeNotificationType.NONE);
        session.addDescriptors(Arrays.asList(coffee));
        session.initializeDescriptors(Arrays.asList(coffee), false);
        Coffee cachedCoffee = new Coffee();
        cachedCoffee.id = 1;
        session.getIdentityMapAccessorInstance().putInIdentityMap(cachedCoffee, 1, null, 0, coffee);

        PostgreSQLNotifyListener listener = new PostgreSQLNotifyListener();
        listener.indexDescriptors(session);
        listener.onNotify(session, "COFFEE");

        CacheKey coffeeKey = session.getIdentityMapAccessorInstance().getCacheKeyForObject(1, Coffee.class, coffee, true);
        assertNotEquals(CacheKey.CACHE_KEY_INVALID, coffeeKey.getInvalidationState());
    }

    @Test
    void channelDefaultsAndOverrides() {
        assertEquals(PostgreSQLNotifyListener.DEFAULT_CHANNEL, PostgreSQLNotifyListener.channel(null));
        DatabaseSessionImpl session = new DatabaseSessionImpl(new DatabaseLogin());
        assertEquals("eclipselink_cache", PostgreSQLNotifyListener.channel(session));
        session.setProperty(PostgreSQLNotifyListener.CHANNEL_PROPERTY, "orders_channel");
        assertEquals("orders_channel", PostgreSQLNotifyListener.channel(session));
    }

    private static ClassDescriptor descriptor(Class<?> type, String table) {
        ClassDescriptor descriptor = new ClassDescriptor();
        descriptor.setJavaClass(type);
        descriptor.setTableName(table);
        descriptor.addPrimaryKeyFieldName(table + ".ID");
        descriptor.addDirectMapping("id", "ID");
        descriptor.useFullIdentityMap();
        descriptor.getCachePolicy().setDatabaseChangeNotificationType(DatabaseChangeNotificationType.INVALIDATE);
        return descriptor;
    }

    public static class Coffee {
        public int id;
    }

    public static class Tea {
        public int id;
    }
}
