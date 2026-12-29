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

import java.io.ObjectStreamClass;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Vector;

import org.eclipse.persistence.queries.DatabaseQuery;
import org.eclipse.persistence.queries.ReadAllQuery;
import org.eclipse.persistence.sessions.DatabaseLogin;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Tests that threads can use the named queries of a session while another thread adds, replaces or removes some. */
class SessionQueriesTest {

    private final AbstractSession session = new DatabaseSessionImpl(new DatabaseLogin());

    @Test
    void replacedQueryStaysVisible() {
        DatabaseQuery first = query();
        session.addQuery("name", first, true);
        // What a thread sees that looked for the query just before it is replaced.
        List<DatabaseQuery> seen = session.getQueries().get("name");
        DatabaseQuery second = query();
        session.addQuery("name", second, true);

        assertEquals(1, seen.size());
        assertSame(first, seen.get(0));
        assertSame(second, session.getQuery("name"));
    }

    @Test
    void lookupDoesNotCreateTheMap() {
        // It could take the place of the one in which another thread puts the first query.
        assertNull(session.getQuery("name"));
        assertFalse(session.containsQuery("name"));
        assertNull(session.queries);
    }

    @Test
    void queriesCanBeAddedDuringIteration() {
        for (int i = 0; i < 10; i++) {
            session.addQuery("name" + i, query());
        }
        Iterator<Map.Entry<String, List<DatabaseQuery>>> names = session.getQueries().entrySet().iterator();
        names.next();
        session.addQuery("other", query());
        while (names.hasNext()) {
            assertEquals(1, names.next().getValue().size());
        }

        session.addQuery("overloaded", query(String.class));
        Iterator<DatabaseQuery> overloaded = session.getQueries().get("overloaded").iterator();
        session.addQuery("overloaded", query(Integer.class));
        assertEquals(List.of(String.class), overloaded.next().getArgumentTypes());
        assertFalse(overloaded.hasNext());
    }

    @Test
    void removesTheQueryWithTheArguments() {
        DatabaseQuery string = query(String.class);
        DatabaseQuery integer = query(Integer.class);
        // Without a selection both are equal.
        assertEquals(string, integer);
        session.addQuery("name", string);
        session.addQuery("name", integer);
        List<DatabaseQuery> seen = session.getQueries().get("name");

        session.removeQuery("name", new Vector<>(List.of(Integer.class)));

        assertEquals(2, seen.size());
        assertEquals(1, session.getQueries().get("name").size());
        assertSame(string, session.getQueries().get("name").get(0));
    }

    @Test
    void queryAddedDuringRemovalIsKept() throws InterruptedException {
        session.addQuery("name", query(String.class));
        DatabaseQuery added = query(Integer.class);
        Thread other = new Thread(() -> session.addQuery("name", added));
        // Called while the query to remove is searched.
        Vector<Class<?>> types = new Vector<>(List.of(String.class)) {
            @Override
            public synchronized int size() {
                if (other.getState() == Thread.State.NEW) {
                    other.start();
                    try {
                        // Without a lock it is done by then, with one it waits for the end of the removal.
                        other.join(200);
                    } catch (InterruptedException e) {
                        throw new IllegalStateException(e);
                    }
                }
                return super.size();
            }
        };

        session.removeQuery("name", types);
        other.join();

        assertEquals(1, session.getQueries().get("name").size());
        assertSame(added, session.getQueries().get("name").get(0));
    }

    @Test
    void acceptsMissingNames() {
        session.addQuery(null, query());
        assertTrue(session.getQueries().isEmpty());
        assertNull(session.getQuery((String) null));
        assertFalse(session.containsQuery(null));
        session.removeQuery(null);
        session.removeQuery(null, new Vector<>());
    }

    @Test
    void sessionsOfEarlierBuildsCanBeRead() {
        // A remote unit of work is sent between client and server.
        assertEquals(8839566584597623605L, ObjectStreamClass.lookup(AbstractSession.class).getSerialVersionUID());
    }

    private static DatabaseQuery query(Class<?>... argumentTypes) {
        ReadAllQuery query = new ReadAllQuery(Object.class);
        for (Class<?> type : argumentTypes) {
            query.addArgument("argument", type);
        }
        return query;
    }
}
