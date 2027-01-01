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

import java.lang.reflect.Method;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.HashMap;
import java.util.Map;

import org.eclipse.persistence.annotations.DatabaseChangeNotificationType;
import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.exceptions.DatabaseException;
import org.eclipse.persistence.internal.databaseaccess.Accessor;
import org.eclipse.persistence.internal.helper.DatabaseTable;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.logging.SessionLog;
import org.eclipse.persistence.sessions.Session;

/**
 * Invalidates the shared cache when PostgreSQL sends a NOTIFY on the configured channel.
 * The payload is the EclipseLink table name. Select this class with
 * {@code eclipselink.cache.database-event-listener}.
 * <p>
 * A PostgreSQL listener invalidates the cache from NOTIFY on the configured channel.
 * The channel property is {@code eclipselink.postgresql.notify.channel}. The default is
 * {@code eclipselink_cache}.
 */
public class PostgreSQLNotifyListener implements DatabaseEventListener {

    /** Persistence property for the NOTIFY channel. The value must be a PostgreSQL identifier. */
    public static final String CHANNEL_PROPERTY = "eclipselink.postgresql.notify.channel";

    /** Channel used when the property is absent. */
    public static final String DEFAULT_CHANNEL = "eclipselink_cache";

    private static final int POLL_MILLIS = 1000;

    private volatile Map<DatabaseTable, ClassDescriptor> descriptorsByTable = Map.of();
    private volatile boolean running;
    private Accessor heldAccessor;
    private AbstractSession heldSession;
    private Thread worker;

    /**
     * The channel for this session. A missing or blank property uses {@link #DEFAULT_CHANNEL}.
     */
    public static String channel(Session session) {
        Object value = session == null ? null : session.getProperty(CHANNEL_PROPERTY);
        if (value instanceof String text && !text.isBlank()) {
            return text;
        }
        return DEFAULT_CHANNEL;
    }

    @Override
    public void register(Session session) {
        if (!(session instanceof AbstractSession databaseSession)) {
            return;
        }
        this.descriptorsByTable = index(databaseSession);
        String channel = channel(databaseSession);
        if (!isIdentifier(channel)) {
            databaseSession.log(SessionLog.WARNING, SessionLog.CONNECTION,
                    "PostgreSQL NOTIFY channel must be an identifier: " + channel);
            return;
        }
        Accessor accessor = databaseSession.getAccessor();
        if (accessor == null) {
            return;
        }
        accessor.incrementCallCount(databaseSession);
        try {
            Connection connection = accessor.getConnection();
            try (Statement statement = connection.createStatement()) {
                statement.execute("LISTEN " + channel);
            }
            this.heldAccessor = accessor;
            this.heldSession = databaseSession;
            this.running = true;
            this.worker = new Thread(() -> poll(connection, databaseSession, channel), "eclipselink-pg-notify");
            this.worker.setDaemon(true);
            this.worker.start();
        } catch (SQLException exception) {
            accessor.decrementCallCount();
            throw DatabaseException.sqlException(exception, accessor, databaseSession, false);
        } catch (RuntimeException exception) {
            accessor.decrementCallCount();
            throw exception;
        }
    }

    @Override
    public void remove(Session session) {
        this.running = false;
        Thread current = this.worker;
        if (current != null) {
            current.interrupt();
        }
        Accessor accessor = this.heldAccessor;
        AbstractSession databaseSession = this.heldSession;
        this.worker = null;
        this.heldAccessor = null;
        this.heldSession = null;
        if (accessor == null || databaseSession == null) {
            return;
        }
        try {
            Connection connection = accessor.getConnection();
            String channel = channel(databaseSession);
            if (isIdentifier(channel)) {
                try (Statement statement = connection.createStatement()) {
                    statement.execute("UNLISTEN " + channel);
                }
            }
        } catch (SQLException exception) {
            databaseSession.logThrowable(SessionLog.WARNING, SessionLog.CONNECTION, exception);
        } finally {
            accessor.decrementCallCount();
        }
    }

    /**
     * Class invalidation does not need a per-descriptor index. The table map is built at register.
     */
    @Override
    public void initialize(ClassDescriptor descriptor, AbstractSession session) {
        // The table index is built from the session when register runs.
    }

    /**
     * Invalidate every cached instance of the table named by the NOTIFY payload.
     * A payload that does not name an indexed table leaves the cache unchanged.
     */
    public void onNotify(Session session, String payload) {
        if (session == null || payload == null || payload.isBlank()) {
            return;
        }
        ClassDescriptor descriptor = this.descriptorsByTable.get(new DatabaseTable(payload));
        if (descriptor != null) {
            session.getIdentityMapAccessor().invalidateClass(descriptor.getJavaClass());
        }
    }

    /**
     * Replace the table index. Tests call this instead of opening a connection.
     */
    public void indexDescriptors(Session session) {
        if (session instanceof AbstractSession databaseSession) {
            this.descriptorsByTable = index(databaseSession);
        }
    }

    private static Map<DatabaseTable, ClassDescriptor> index(AbstractSession session) {
        Map<DatabaseTable, ClassDescriptor> indexed = new HashMap<>();
        for (ClassDescriptor descriptor : session.getDescriptors().values()) {
            if (descriptor.getTables().isEmpty()) {
                continue;
            }
            DatabaseChangeNotificationType type = descriptor.getCachePolicy().getDatabaseChangeNotificationType();
            if (type != null && type != DatabaseChangeNotificationType.NONE) {
                indexed.put(descriptor.getTables().get(0), descriptor);
            }
        }
        return indexed;
    }

    private void poll(Connection connection, AbstractSession session, String channel) {
        try {
            Object pgConnection = postgresqlConnection(connection);
            Method getNotifications = pgConnection.getClass().getMethod("getNotifications", int.class);
            Method getName = null;
            Method getParameter = null;
            while (this.running && !Thread.currentThread().isInterrupted()) {
                Object notes = getNotifications.invoke(pgConnection, POLL_MILLIS);
                if (!(notes instanceof Object[] array)) {
                    continue;
                }
                for (Object note : array) {
                    if (getName == null) {
                        getName = note.getClass().getMethod("getName");
                        getParameter = note.getClass().getMethod("getParameter");
                    }
                    if (channel.equalsIgnoreCase((String) getName.invoke(note))) {
                        onNotify(session, (String) getParameter.invoke(note));
                    }
                }
            }
        } catch (ReflectiveOperationException exception) {
            session.log(SessionLog.WARNING, SessionLog.CONNECTION,
                    "PostgreSQL NOTIFY requires the PostgreSQL JDBC driver on the classpath.");
        } catch (Exception exception) {
            if (this.running) {
                session.logThrowable(SessionLog.WARNING, SessionLog.CONNECTION, exception);
            }
        }
    }

    private static Object postgresqlConnection(Connection connection) throws ReflectiveOperationException, SQLException {
        Class<?> type = Class.forName("org.postgresql.PGConnection");
        if (type.isInstance(connection)) {
            return connection;
        }
        return connection.unwrap(type);
    }

    private static boolean isIdentifier(String channel) {
        return channel.matches("[A-Za-z_][A-Za-z0-9_]*");
    }
}
