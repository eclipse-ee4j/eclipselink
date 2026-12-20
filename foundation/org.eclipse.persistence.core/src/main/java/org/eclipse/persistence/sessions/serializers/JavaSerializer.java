/*
 * Copyright (c) 1998, 2023 Oracle and/or its affiliates. All rights reserved.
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
//      Oracle - initial impl
package org.eclipse.persistence.sessions.serializers;

import org.eclipse.persistence.internal.helper.CustomObjectInputStream;
import org.eclipse.persistence.internal.security.EclipseLinkSerialFilter;
import org.eclipse.persistence.sessions.Session;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.ObjectInputFilter;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.OutputStream;
import java.sql.SQLException;
import java.util.IdentityHashMap;
import java.util.Map;

/**
 * Plain old Java serialization.
 * @author James Sutherland
 */
public class JavaSerializer extends AbstractSerializer {

    /**
     * UID from before {@link #deserialize(Object, Session, ObjectInputFilter)} existed.
     * SerializedObjectConverter persists this serializer, so a computed UID would
     * reject converters written by EclipseLink 5.0.
     */
    private static final long serialVersionUID = -8692275974328669779L;

    public static final JavaSerializer instance = new JavaSerializer();

    /**
     * Set only for a remote read. A subclass can still override
     * {@link #deserialize(Object, Session)}; {@code super.deserialize} keeps the filter.
     * Column converters never set it, so they stay unfiltered.
     */
    private static final ThreadLocal<ObjectInputFilter> remoteFilter = new ThreadLocal<>();

    /**
     * Set only while writing bytes that {@link #deserializeRemote} will read.
     * Column converters never set it.
     */
    private static final ThreadLocal<Boolean> remoteWrite = new ThreadLocal<>();

    /**
     * Trust an application {@code Command} subclass for remote reads on this JVM.
     * EclipseLink commands need no registration. An unregistered subclass is rejected.
     */
    public static void registerRemoteCommandClass(Class<?> commandClass) {
        EclipseLinkSerialFilter.registerCommandClass(commandClass);
    }

    @Override
    public Object serialize(Object object, Session session) {
        ByteArrayOutputStream byteOut = new ByteArrayOutputStream();
        try {
            boolean remote = Boolean.TRUE.equals(remoteWrite.get());
            ObjectOutputStream objectOut = remote
                    ? new RemoteExceptionOutputStream(byteOut)
                    : new ObjectOutputStream(byteOut);
            objectOut.writeObject(object);
            objectOut.flush();
        } catch (IOException exception) {
            throw new RuntimeException(exception);
        }
        return byteOut.toByteArray();
    }

    /**
     * Serialize for a later {@link #deserializeRemote} read.
     * Java serialization replaces a driver SQLException subclass with
     * {@code java.sql.SQLException}. The surrounding exception object is not replaced,
     * so its message and stack stay. Other serializers are unchanged.
     * An override of {@link #serialize(Object, Session)} still runs.
     */
    public static Object serializeRemote(Serializer serializer, Object object, Session session) {
        if (serializer instanceof JavaSerializer) {
            Boolean previous = remoteWrite.get();
            remoteWrite.set(Boolean.TRUE);
            try {
                return serializer.serialize(object, session);
            } finally {
                if (previous == null) {
                    remoteWrite.remove();
                } else {
                    remoteWrite.set(previous);
                }
            }
        }
        return serializer.serialize(object, session);
    }

    @Override
    public Class<?> getType() {
        return byte[].class;
    }

    @Override
    public Object deserialize(Object bytes, Session session) {
        return deserialize(bytes, session, remoteFilter.get());
    }

    /**
     * Deserialize bytes from a remote command or remote session.
     * Java serialization is filtered. Other serializers are unchanged.
     * The call goes through {@link Serializer#deserialize(Object, Session)} so an
     * existing override is not skipped.
     */
    public static Object deserializeRemote(Serializer serializer, Object bytes, Session session) {
        return deserializeFiltered(serializer, bytes, session, false);
    }

    /**
     * Command bytes. The root class must be an EclipseLink command or a class
     * passed to {@link #registerRemoteCommandClass}. Nested mapped classes stay allowed.
     */
    public static Object deserializeRemoteCommand(Serializer serializer, Object bytes, Session session) {
        return deserializeFiltered(serializer, bytes, session, true);
    }

    private static Object deserializeFiltered(Serializer serializer, Object bytes, Session session, boolean commandRoot) {
        if (serializer instanceof JavaSerializer) {
            ObjectInputFilter previous = remoteFilter.get();
            remoteFilter.set(commandRoot
                    ? EclipseLinkSerialFilter.createForCommand(session)
                    : EclipseLinkSerialFilter.create(session));
            try {
                return serializer.deserialize(bytes, session);
            } finally {
                if (previous == null) {
                    remoteFilter.remove();
                } else {
                    remoteFilter.set(previous);
                }
            }
        }
        return serializer.deserialize(bytes, session);
    }

    /**
     * @param filter {@code null} keeps the historical unfiltered read used by column converters
     */
    public Object deserialize(Object bytes, Session session, ObjectInputFilter filter) {
        ByteArrayInputStream byteIn = new ByteArrayInputStream((byte[])bytes);
        try (ObjectInputStream objectIn = session == null
                ? new ObjectInputStream(byteIn)
                : new CustomObjectInputStream(byteIn, session)) {
            if (filter != null) {
                // The JDK factory replaces the stream filter and drops jdk.serialFilter.
                // merge rejects when either filter rejects. merge is null-safe for the current filter.
                objectIn.setObjectInputFilter(ObjectInputFilter.merge(filter, objectIn.getObjectInputFilter()));
            }
            return objectIn.readObject();
        } catch (IOException | ClassNotFoundException exception) {
            throw new RuntimeException(exception);
        }
    }

    @Override
    public String toString() {
        return getClass().getSimpleName();
    }

    /**
     * Writes a driver SQLException as java.sql.SQLException so the remote filter
     * never has to allow that driver class. JDK exceptions, including
     * BatchUpdateException and a chain of SQLException, stay the instances
     * the caller built. Their driver cause is still replaced when it is written.
     */
    private static final class RemoteExceptionOutputStream extends ObjectOutputStream {
        private final Map<SQLException, SQLException> replaced = new IdentityHashMap<>();

        private RemoteExceptionOutputStream(OutputStream out) throws IOException {
            super(out);
            enableReplaceObject(true);
        }

        @Override
        protected Object replaceObject(Object object) {
            if (object instanceof SQLException sql && !isPlatformType(sql.getClass())) {
                return plainSql(sql);
            }
            return object;
        }

        private SQLException plainSql(SQLException sql) {
            if (sql == null) {
                return null;
            }
            SQLException already = replaced.get(sql);
            if (already != null) {
                return already;
            }
            if (isPlatformType(sql.getClass())) {
                replaced.put(sql, sql);
                return sql;
            }
            SQLException plain = new SQLException(sql.getMessage(), sql.getSQLState(), sql.getErrorCode());
            plain.setStackTrace(sql.getStackTrace());
            replaced.put(sql, plain);
            SQLException plainNext = plainSql(sql.getNextException());
            if (plainNext != null) {
                plain.setNextException(plainNext);
            }
            Throwable cause = sql.getCause();
            if (cause != null && cause != sql && cause != sql.getNextException()) {
                Throwable plainCause = cause instanceof SQLException nested
                        ? plainSql(nested)
                        : (isPlatformType(cause.getClass()) ? cause : new SQLException(cause.toString()));
                if (plainCause != null && plain.getCause() == null) {
                    plain.initCause(plainCause);
                }
            }
            return plain;
        }

        private static boolean isPlatformType(Class<?> type) {
            String name = type.getName();
            return name.startsWith("java.")
                    || name.startsWith("javax.")
                    || name.startsWith("jakarta.")
                    || name.startsWith("org.eclipse.persistence.");
        }
    }
}
