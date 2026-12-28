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
package org.eclipse.persistence.testing.tests.transporter;

import example.remote.CachedDriver;
import example.remote.RemotePayload;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.internal.sessions.remote.RemoteSessionController;
import org.eclipse.persistence.internal.sessions.remote.Transporter;
import org.eclipse.persistence.platform.database.H2Platform;
import org.eclipse.persistence.sessions.DatabaseLogin;
import org.eclipse.persistence.sessions.DatabaseSession;
import org.eclipse.persistence.sessions.DefaultConnector;
import org.eclipse.persistence.sessions.Project;
import org.junit.Test;

import java.lang.reflect.Field;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * The first remote login must not send the server's cached JDBC driver.
 */
public class RemoteLoginDriverCacheTest {

    @Test
    public void nullConnectorStillExports() {
        DatabaseLogin login = new DatabaseLogin(new H2Platform());
        login.setConnector(null);
        DatabaseSession db = new Project(login).createDatabaseSession();
        RemoteSessionController server = new RemoteSessionController((AbstractSession) db);
        Transporter reply = server.getLogin();
        assertTrue(reply.wasOperationSuccessful());
        assertNull(((DatabaseLogin) reply.getObject()).getConnector());
        assertNull(((DatabaseLogin) db.getDatasourceLogin()).getConnector());
    }

    /**
     * The exported login has no cached driver. The server connector still has both.
     */
    static Transporter exportedLogin() throws Exception {
        return prepared().reply;
    }

    /**
     * The server login, still holding the cached driver the filter must reject.
     */
    static DatabaseLogin serverLogin() throws Exception {
        return prepared().serverLogin;
    }

    private static Prepared prepared() throws Exception {
        DatabaseLogin login = new DatabaseLogin(new H2Platform());
        login.setDriverClassName("org.h2.Driver");
        DefaultConnector connector = (DefaultConnector) login.getConnector();
        setField(connector, "driverClass", RemotePayload.class);
        setField(connector, "driver", new CachedDriver());
        DatabaseSession db = new Project(login).createDatabaseSession();
        db.dontLogMessages();
        RemoteSessionController server = new RemoteSessionController((AbstractSession) db);
        Transporter reply = server.getLogin();
        assertTrue(reply.wasOperationSuccessful());
        DatabaseLogin exported = (DatabaseLogin) reply.getObject();
        assertTrue(exported.getConnector() != connector);
        assertSame(RemotePayload.class, field(connector, "driverClass"));
        assertTrue(field(connector, "driver") instanceof CachedDriver);
        assertNull(field(exported.getConnector(), "driverClass"));
        assertNull(field(exported.getConnector(), "driver"));
        Prepared prepared = new Prepared();
        prepared.reply = reply;
        prepared.serverLogin = (DatabaseLogin) db.getDatasourceLogin();
        return prepared;
    }

    private static final class Prepared {
        private Transporter reply;
        private DatabaseLogin serverLogin;
    }

    private static Object field(Object target, String name) throws Exception {
        Field found = DefaultConnector.class.getDeclaredField(name);
        found.setAccessible(true);
        return found.get(target);
    }

    private static void setField(Object target, String name, Object value) throws Exception {
        Field found = DefaultConnector.class.getDeclaredField(name);
        found.setAccessible(true);
        found.set(target, value);
    }
}
