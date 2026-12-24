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

package org.eclipse.persistence.testing.tests.junit.identitymaps;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.lang.management.ManagementFactory;
import java.lang.reflect.Method;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.expressions.ExpressionBuilder;
import org.eclipse.persistence.mappings.OneToManyMapping;
import org.eclipse.persistence.platform.database.H2Platform;
import org.eclipse.persistence.queries.ReadObjectQuery;
import org.eclipse.persistence.sessions.DatabaseLogin;
import org.eclipse.persistence.sessions.server.ServerSession;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/**
 * A successful deferred join-fetch must not copy the lock lists once per child.
 * The bound is the reviewer's: bytes at 8,000 children stay under eight times the bytes at 2,000.
 */
@Timeout(value = 120, unit = TimeUnit.SECONDS)
public class DeferredLockJoinFetchAllocationTest {
    @Test
    public void joinedChildrenStayLinear() throws Exception {
        Object threads = threadAllocation();
        String url = "jdbc:h2:mem:join-alloc-" + UUID.randomUUID();
        Class.forName("org.h2.Driver");
        ServerSession session = session(url);
        try (Connection connection = DriverManager.getConnection(url, "sa", "")) {
            try (Statement statement = connection.createStatement()) {
                statement.execute("CREATE TABLE PARENT (ID INT PRIMARY KEY)");
                statement.execute("CREATE TABLE CHILD (ID INT PRIMARY KEY, PARENT_ID INT)");
                statement.execute("INSERT INTO PARENT VALUES (1)");
            }
            long at2000 = 0;
            long at8000 = 0;
            int[] sizes = {100, 300, 500, 1000, 2000, 4000, 8000};
            for (int size : sizes) {
                try (Statement statement = connection.createStatement()) {
                    statement.execute("DELETE FROM CHILD");
                    statement.execute("INSERT INTO CHILD SELECT X, 1 FROM SYSTEM_RANGE(1, " + size + ")");
                }
                session.getIdentityMapAccessor().initializeAllIdentityMaps();
                long before = allocatedBytes(threads);
                ReadObjectQuery query = new ReadObjectQuery(Parent.class);
                ExpressionBuilder builder = new ExpressionBuilder();
                query.setSelectionCriteria(builder.get("id").equal(1));
                query.addJoinedAttribute(builder.anyOf("children"));
                Parent parent = (Parent) session.executeQuery(query);
                long allocated = allocatedBytes(threads) - before;
                assertTrue(parent.children.size() == size, "built " + parent.children.size() + " of " + size);
                if (size == 2000) {
                    at2000 = allocated;
                }
                if (size == 8000) {
                    at8000 = allocated;
                }
            }
            assertTrue(at2000 > 0, "thread allocation is off");
            assertTrue(at8000 < at2000 * 8, "allocated(8000)=" + at8000 + " allocated(2000)=" + at2000);
        } finally {
            session.logout();
        }
    }

    private static Object threadAllocation() throws Exception {
        Object threads = ManagementFactory.getThreadMXBean();
        Class<?> allocation = Class.forName("com.sun.management.ThreadMXBean");
        Method supported = allocation.getMethod("isThreadAllocatedMemorySupported");
        if (!Boolean.TRUE.equals(supported.invoke(threads))) {
            fail("thread allocation is not supported");
        }
        allocation.getMethod("setThreadAllocatedMemoryEnabled", boolean.class).invoke(threads, true);
        return threads;
    }

    private static long allocatedBytes(Object threads) throws Exception {
        Method allocated = Class.forName("com.sun.management.ThreadMXBean").getMethod("getThreadAllocatedBytes", long.class);
        return (Long) allocated.invoke(threads, Thread.currentThread().threadId());
    }

    private static ServerSession session(String url) {
        DatabaseLogin login = new DatabaseLogin();
        login.setPlatform(new H2Platform());
        login.setDriverClassName("org.h2.Driver");
        login.setConnectionString(url);
        login.setUserName("sa");
        login.setPassword("");
        ServerSession session = new ServerSession(login);
        session.addDescriptor(parentDescriptor());
        session.addDescriptor(childDescriptor());
        session.login();
        return session;
    }

    private static ClassDescriptor parentDescriptor() {
        ClassDescriptor descriptor = new ClassDescriptor();
        descriptor.setJavaClass(Parent.class);
        descriptor.setTableName("PARENT");
        descriptor.addPrimaryKeyFieldName("PARENT.ID");
        descriptor.addDirectMapping("id", "ID");
        OneToManyMapping children = new OneToManyMapping();
        children.setAttributeName("children");
        children.setReferenceClass(Child.class);
        children.dontUseIndirection();
        children.useCollectionClass(ArrayList.class);
        children.addTargetForeignKeyFieldName("CHILD.PARENT_ID", "PARENT.ID");
        descriptor.addMapping(children);
        return descriptor;
    }

    private static ClassDescriptor childDescriptor() {
        ClassDescriptor descriptor = new ClassDescriptor();
        descriptor.setJavaClass(Child.class);
        descriptor.setTableName("CHILD");
        descriptor.addPrimaryKeyFieldName("CHILD.ID");
        descriptor.addDirectMapping("id", "ID");
        return descriptor;
    }

    public static class Parent {
        public int id;
        public List<Child> children = new ArrayList<>();
    }

    public static class Child {
        public int id;
    }
}
