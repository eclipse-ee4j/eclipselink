/*
 * Copyright (c) 1998, 2026 Oracle and/or its affiliates. All rights reserved.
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

import org.eclipse.persistence.exceptions.DatabaseException;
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
import java.sql.BatchUpdateException;
import java.sql.SQLException;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.function.BinaryOperator;
import java.util.function.Supplier;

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
     * Serializer currently inside {@link #serializeRemote} or a remote read.
     * Another {@code JavaSerializer} on this thread does not see that state.
     * {@code super.deserialize} on this instance still does.
     */
    private static final ThreadLocal<JavaSerializer> remoteOwner = new ThreadLocal<>();

    /**
     * Set only for a remote read. A subclass can still override
     * {@link #deserialize(Object, Session)}; {@code super.deserialize} keeps the filter.
     * Also merged into every {@link ObjectInputStream} while set, so CORBA
     * {@code read_value} rejects before {@code readObject} runs.
     */
    private static final ThreadLocal<ObjectInputFilter> remoteFilter = new ThreadLocal<>();

    /**
     * Set only while writing bytes that {@link #deserializeRemote} will read.
     */
    private static final ThreadLocal<Boolean> remoteWrite = new ThreadLocal<>();

    private static final String COLUMN_CONVERTER =
            "org.eclipse.persistence.mappings.converters.SerializedObjectConverter";

    private static final java.util.concurrent.atomic.AtomicBoolean remoteFilterFactoryInstalled =
            new java.util.concurrent.atomic.AtomicBoolean();

    static {
        installRemoteFilterFactory();
    }

    /**
     * Merge {@link #remoteFilter} into streams created while a remote read is active.
     * CORBA ValueHandler builds an {@link ObjectInputStream} for {@code read_value};
     * the factory must be in place before that stream is constructed.
     */
    private static void installRemoteFilterFactory() {
        if (!remoteFilterFactoryInstalled.compareAndSet(false, true)) {
            return;
        }
        try {
            BinaryOperator<ObjectInputFilter> current = ObjectInputFilter.Config.getSerialFilterFactory();
            ObjectInputFilter.Config.setSerialFilterFactory((curr, next) -> {
                ObjectInputFilter base = current != null ? current.apply(curr, next) : (next != null ? next : curr);
                ObjectInputFilter remote = remoteFilter.get();
                if (remote == null) {
                    return base;
                }
                if (base == null) {
                    return remote;
                }
                return ObjectInputFilter.merge(remote, base);
            });
        } catch (IllegalStateException alreadySet) {
            // The JVM or the container already locked the factory.
        }
    }

    /**
     * Run {@code action} with the remote data filter installed on this thread.
     * Object streams created inside the action, including CORBA {@code read_value},
     * see that filter before any {@code readObject} callback.
     */
    public static <T> T withRemoteFilter(Supplier<T> action) {
        return withRemoteFilter(null, action);
    }

    /**
     * Like {@link #withRemoteFilter(Supplier)} with a session for mapped classes.
     */
    public static <T> T withRemoteFilter(Session session, Supplier<T> action) {
        installRemoteFilterFactory();
        JavaSerializer previousOwner = remoteOwner.get();
        ObjectInputFilter previous = remoteFilter.get();
        remoteOwner.set(instance);
        remoteFilter.set(EclipseLinkSerialFilter.create(session));
        try {
            return action.get();
        } finally {
            restoreOwner(previousOwner);
            if (previous == null) {
                remoteFilter.remove();
            } else {
                remoteFilter.set(previous);
            }
        }
    }

    /**
     * Trust an application {@code Command} subclass for remote reads on this JVM.
     * EclipseLink commands need no registration. An unregistered subclass is rejected.
     */
    public static void registerRemoteCommandClass(Class<?> commandClass) {
        EclipseLinkSerialFilter.registerCommandClass(commandClass);
    }

    /**
     * Trust an application value for remote reads on this JVM.
     * The class and the values it serializes may appear inside a command.
     * This does not make the class an executable command.
     */
    public static void registerRemoteDataClass(Class<?> dataClass) {
        EclipseLinkSerialFilter.registerDataClass(dataClass);
    }

    @Override
    public Object serialize(Object object, Session session) {
        ByteArrayOutputStream byteOut = new ByteArrayOutputStream();
        try {
            boolean remote = useRemoteState() && Boolean.TRUE.equals(remoteWrite.get());
            ObjectOutputStream objectOut = remote
                    ? new RemoteExceptionOutputStream(byteOut, session)
                    : new ObjectOutputStream(byteOut);
            objectOut.writeObject(object);
            objectOut.flush();
        } catch (IOException exception) {
            throw new RuntimeException(exception);
        }
        return byteOut.toByteArray();
    }

    /**
     * Column conversion stays on the historical unfiltered path, including when
     * the converter uses this same serializer. The remote owner is cleared for
     * that call and restored after, so a new remote read or write started inside
     * the callback still installs its own filter. The caller check keeps a
     * deserialized object's {@code readObject} from clearing the filter for the
     * rest of the stream.
     */
    public static <T> T callIgnoringRemoteState(Supplier<T> action) {
        Class<?> caller = StackWalker.getInstance(StackWalker.Option.RETAIN_CLASS_REFERENCE).getCallerClass();
        if (!COLUMN_CONVERTER.equals(caller.getName())) {
            return action.get();
        }
        JavaSerializer owner = remoteOwner.get();
        ObjectInputFilter filter = remoteFilter.get();
        Boolean write = remoteWrite.get();
        remoteOwner.remove();
        remoteFilter.remove();
        remoteWrite.remove();
        try {
            return action.get();
        } finally {
            restoreOwner(owner);
            if (filter != null) {
                remoteFilter.set(filter);
            }
            if (write == null) {
                remoteWrite.remove();
            } else {
                remoteWrite.set(write);
            }
        }
    }

    private boolean useRemoteState() {
        return this == remoteOwner.get();
    }

    /**
     * Serialize for a later {@link #deserializeRemote} read.
     * Java serialization replaces a driver SQLException subclass with
     * {@code java.sql.SQLException}. The surrounding exception object is not replaced,
     * so its message and stack stay. Other serializers are unchanged.
     * An override of {@link #serialize(Object, Session)} still runs.
     */
    public static Object serializeRemote(Serializer serializer, Object object, Session session) {
        if (serializer instanceof JavaSerializer javaSerializer) {
            JavaSerializer previousOwner = remoteOwner.get();
            Boolean previous = remoteWrite.get();
            remoteOwner.set(javaSerializer);
            remoteWrite.set(Boolean.TRUE);
            try {
                return serializer.serialize(object, session);
            } finally {
                restoreOwner(previousOwner);
                if (previous == null) {
                    remoteWrite.remove();
                } else {
                    remoteWrite.set(previous);
                }
            }
        }
        return serializer.serialize(object, session);
    }

    /**
     * Payload, descriptor map, and query in one remote stream.
     * Sun CORBA writes those three together so handles are shared.
     * A separate call per object would not, and a raw stream would keep a driver SQLException.
     */
    public static byte[] serializeRemote(Serializer serializer, Session session, Object payload, Object descriptors, Object query) {
        if (!(serializer instanceof JavaSerializer javaSerializer)) {
            throw new IllegalArgumentException("Expected JavaSerializer");
        }
        JavaSerializer previousOwner = remoteOwner.get();
        Boolean previous = remoteWrite.get();
        remoteOwner.set(javaSerializer);
        remoteWrite.set(Boolean.TRUE);
        try {
            return javaSerializer.serializeObjects(session, payload, descriptors, query);
        } finally {
            restoreOwner(previousOwner);
            if (previous == null) {
                remoteWrite.remove();
            } else {
                remoteWrite.set(previous);
            }
        }
    }

    private byte[] serializeObjects(Session session, Object payload, Object descriptors, Object query) {
        ByteArrayOutputStream byteOut = new ByteArrayOutputStream();
        try {
            ObjectOutputStream objectOut = new RemoteExceptionOutputStream(byteOut, session);
            objectOut.writeObject(payload);
            objectOut.writeObject(descriptors);
            objectOut.writeObject(query);
            objectOut.flush();
        } catch (IOException exception) {
            throw new RuntimeException(exception);
        }
        return byteOut.toByteArray();
    }

    @Override
    public Class<?> getType() {
        return byte[].class;
    }

    @Override
    public Object deserialize(Object bytes, Session session) {
        if (!useRemoteState()) {
            return readUnfiltered(bytes, session);
        }
        return readWithFilter(bytes, session, remoteFilterOrDataFilter(session), 1)[0];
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
     * Objects written in order to one remote stream.
     * Sun CORBA writes the payload, the descriptor map, and the query
     * with one ObjectOutputStream, so one filtered read has to take all three.
     * The data filter and remote owner stay installed for a nested deserialize.
     * This is not the command filter.
     */
    public static Object[] deserializeRemote(Serializer serializer, Object bytes, Session session, int count) {
        if (count < 1) {
            throw new IllegalArgumentException("count");
        }
        if (count == 1) {
            return new Object[] { deserializeRemote(serializer, bytes, session) };
        }
        if (!(serializer instanceof JavaSerializer javaSerializer)) {
            throw new IllegalArgumentException("Expected JavaSerializer");
        }
        JavaSerializer previousOwner = remoteOwner.get();
        ObjectInputFilter previous = remoteFilter.get();
        ObjectInputFilter filter = EclipseLinkSerialFilter.create(session);
        remoteOwner.set(javaSerializer);
        remoteFilter.set(filter);
        try {
            return javaSerializer.readWithFilter(bytes, session, filter, count);
        } finally {
            restoreOwner(previousOwner);
            if (previous == null) {
                remoteFilter.remove();
            } else {
                remoteFilter.set(previous);
            }
        }
    }

    /**
     * Command bytes. The root class must be an EclipseLink command or a class
     * passed to {@link #registerRemoteCommandClass}. Nested mapped classes stay allowed.
     */
    public static Object deserializeRemoteCommand(Serializer serializer, Object bytes, Session session) {
        return deserializeFiltered(serializer, bytes, session, true);
    }

    private static Object deserializeFiltered(Serializer serializer, Object bytes, Session session, boolean commandRoot) {
        if (serializer instanceof JavaSerializer javaSerializer) {
            JavaSerializer previousOwner = remoteOwner.get();
            ObjectInputFilter previous = remoteFilter.get();
            remoteOwner.set(javaSerializer);
            remoteFilter.set(commandRoot
                    ? EclipseLinkSerialFilter.createForCommand(session)
                    : EclipseLinkSerialFilter.create(session));
            try {
                return serializer.deserialize(bytes, session);
            } finally {
                restoreOwner(previousOwner);
                if (previous == null) {
                    remoteFilter.remove();
                } else {
                    remoteFilter.set(previous);
                }
            }
        }
        return serializer.deserialize(bytes, session);
    }

    private static void restoreOwner(JavaSerializer previousOwner) {
        if (previousOwner == null) {
            remoteOwner.remove();
        } else {
            remoteOwner.set(previousOwner);
        }
    }

    /**
     * @param filter {@code null} keeps the historical unfiltered read used by column converters
     */
    public Object deserialize(Object bytes, Session session, ObjectInputFilter filter) {
        if (filter == null) {
            return readUnfiltered(bytes, session);
        }
        return readWithFilter(bytes, session, filter, 1)[0];
    }

    private Object readUnfiltered(Object bytes, Session session) {
        ByteArrayInputStream byteIn = new ByteArrayInputStream((byte[]) bytes);
        try (ObjectInputStream objectIn = session == null
                ? new ObjectInputStream(byteIn)
                : new CustomObjectInputStream(byteIn, session)) {
            return objectIn.readObject();
        } catch (IOException | ClassNotFoundException exception) {
            throw new RuntimeException(exception);
        }
    }

    private Object[] readWithFilter(Object bytes, Session session, ObjectInputFilter filter, int count) {
        ObjectInputFilter required = filter == null ? remoteFilterOrDataFilter(session) : filter;
        byte[] data = (byte[]) bytes;
        long previousCap = -1L;
        if (required instanceof EclipseLinkSerialFilter eclipseFilter) {
            previousCap = eclipseFilter.useBufferedBytes(data.length);
        }
        ByteArrayInputStream byteIn = new ByteArrayInputStream(data);
        try (ObjectInputStream objectIn = session == null
                ? new ObjectInputStream(byteIn)
                : new CustomObjectInputStream(byteIn, session)) {
            // The JDK factory replaces the stream filter and drops jdk.serialFilter.
            // merge rejects when either filter rejects.
            objectIn.setObjectInputFilter(ObjectInputFilter.merge(required, objectIn.getObjectInputFilter()));
            Object[] values = new Object[count];
            for (int i = 0; i < count; i++) {
                // codeql[java/unsafe-deserialization]
                values[i] = objectIn.readObject();
            }
            return values;
        } catch (IOException | ClassNotFoundException exception) {
            throw new RuntimeException(exception);
        } finally {
            if (required instanceof EclipseLinkSerialFilter eclipseFilter) {
                eclipseFilter.restoreBufferedBytes(previousCap);
            }
        }
    }

    private static ObjectInputFilter remoteFilterOrDataFilter(Session session) {
        ObjectInputFilter installed = remoteFilter.get();
        if (installed != null) {
            return installed;
        }
        return EclipseLinkSerialFilter.create(session);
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
        private final Session session;
        private final Map<SQLException, SQLException> replaced = new IdentityHashMap<>();
        private final Map<Throwable, Throwable> replacedCauses = new IdentityHashMap<>();
        private EclipseLinkSerialFilter trust;

        private RemoteExceptionOutputStream(OutputStream out, Session session) throws IOException {
            super(out);
            this.session = session;
            enableReplaceObject(true);
        }

        @Override
        protected Object replaceObject(Object object) {
            if (object instanceof SQLException sql) {
                if (isPlatformType(sql.getClass()) || isTrusted(sql.getClass())) {
                    return object;
                }
                return plainSql(sql);
            }
            if (object instanceof Throwable throwable
                    && !isPlatformType(throwable.getClass())
                    && !(throwable instanceof DatabaseException)
                    && !isTrusted(throwable.getClass())) {
                return plainForeign(throwable);
            }
            return object;
        }

        private Throwable plainForeign(Throwable throwable) {
            Throwable already = replacedCauses.get(throwable);
            if (already != null) {
                return already;
            }
            String message = throwable.getMessage() != null ? throwable.getMessage() : throwable.toString();
            // Transporter.getException casts to RuntimeException.
            // UncheckedIOException requires an IOException cause.
            Exception plain;
            if (throwable instanceof RuntimeException) {
                plain = new RuntimeException(message);
            } else if (throwable instanceof IOException) {
                plain = new IOException(message);
            } else {
                plain = new Exception(message);
            }
            plain.setStackTrace(throwable.getStackTrace());
            replacedCauses.put(throwable, plain);
            return plain;
        }

        private boolean isTrusted(Class<?> type) {
            if (type == null) {
                return false;
            }
            // A null session still honors registerRemoteDataClass.
            if (trust == null) {
                trust = (EclipseLinkSerialFilter) EclipseLinkSerialFilter.create(session);
            }
            return trust.trusts(type);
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
            SQLException plain = sql instanceof BatchUpdateException batch
                    ? new BatchUpdateException(sql.getMessage(), sql.getSQLState(), sql.getErrorCode(),
                            batch.getLargeUpdateCounts(), batch.getCause())
                    : new SQLException(sql.getMessage(), sql.getSQLState(), sql.getErrorCode());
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
