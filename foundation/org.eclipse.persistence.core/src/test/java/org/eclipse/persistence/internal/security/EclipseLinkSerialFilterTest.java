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
//     EclipseLink contributors - initial API and implementation
package org.eclipse.persistence.internal.security;

import example.model.FilterTypes;
import example.outside.Outside;
import org.eclipse.persistence.descriptors.RelationalDescriptor;
import org.eclipse.persistence.exceptions.DatabaseException;
import org.eclipse.persistence.internal.sessions.DatabaseSessionImpl;
import org.eclipse.persistence.internal.sessions.coordination.MetadataRefreshCommand;
import org.eclipse.persistence.internal.sessions.remote.Transporter;
import org.eclipse.persistence.mappings.DirectToFieldMapping;
import org.eclipse.persistence.sessions.DatabaseLogin;
import org.eclipse.persistence.sessions.Session;
import org.eclipse.persistence.sessions.coordination.CommandProcessor;
import org.eclipse.persistence.sessions.coordination.RemoteCommandManager;
import org.eclipse.persistence.sessions.serializers.JavaSerializer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

import java.io.InvalidClassException;
import java.io.ObjectStreamClass;
import java.net.URL;
import java.net.URLClassLoader;
import java.sql.BatchUpdateException;
import java.sql.SQLException;
import java.util.Calendar;
import java.util.GregorianCalendar;
import java.util.HashMap;
import java.util.TimeZone;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EclipseLinkSerialFilterTest {

    @Test
    void remoteDeserializeAllowsEclipseLinkCommand() {
        MetadataRefreshCommand command = new MetadataRefreshCommand(new HashMap<>());
        byte[] bytes = (byte[]) JavaSerializer.instance.serialize(command, null);
        Object read = JavaSerializer.deserializeRemote(JavaSerializer.instance, bytes, null);
        assertInstanceOf(MetadataRefreshCommand.class, read);
    }

    @Test
    void remoteDeserializeRejectsApplicationClass() {
        byte[] bytes = (byte[]) JavaSerializer.instance.serialize(new Outside(), null);
        assertThrows(RuntimeException.class,
                () -> JavaSerializer.deserializeRemote(JavaSerializer.instance, bytes, null));
    }

    @Test
    void columnDeserializeStaysUnfiltered() {
        byte[] bytes = (byte[]) JavaSerializer.instance.serialize(new Outside(), null);
        Object read = JavaSerializer.instance.deserialize(bytes, null);
        assertInstanceOf(Outside.class, read);
    }

    @Test
    void serializerKeepsHistoricalUid() {
        assertEquals(-8692275974328669779L, ObjectStreamClass.lookup(JavaSerializer.class).getSerialVersionUID());
    }

    @Test
    void unregisteredApplicationCommandIsRejected() {
        DatabaseSessionImpl session = newSession();
        byte[] bytes = (byte[]) JavaSerializer.instance.serialize(new FilterTypes.UnregisteredCommand(), session);
        rejected(() -> new RemoteCommandManager(session).processCommandFromRemoteConnection(bytes));
    }

    @Test
    void registeredApplicationCommandIsExecuted() {
        JavaSerializer.registerRemoteCommandClass(FilterTypes.ApplicationCommand.class);
        DatabaseSessionImpl session = newSession();
        FilterTypes.ApplicationCommand.called = false;
        byte[] bytes = (byte[]) JavaSerializer.instance.serialize(new FilterTypes.ApplicationCommand(), session);
        new RemoteCommandManager(session).processCommandFromRemoteConnection(bytes);
        assertTrue(FilterTypes.ApplicationCommand.called);
    }

    @Test
    void serializerOverrideStillRunsAndFilters() {
        DatabaseSessionImpl session = newSession();
        CountingSerializer serializer = new CountingSerializer();
        session.setSerializer(serializer);

        Transporter allowed = new Transporter("hello");
        allowed.prepare(session);
        allowed.expand(session);
        assertEquals("hello", allowed.getObject());
        assertTrue(serializer.used);

        serializer.used = false;
        Transporter rejected = new Transporter(new Outside());
        rejected.prepare(session);
        rejected(() -> rejected.expand(session));
        assertTrue(serializer.used);
    }

    @Test
    void mappedArrayAndSuperclassAreTrusted() {
        DatabaseSessionImpl arrays = newSession();
        arrays.setSerializer(JavaSerializer.instance);
        addDescriptor(arrays, FilterTypes.Owner.class, FilterTypes.Value[].class);
        assertInstanceOf(FilterTypes.Value[].class, roundTrip(arrays, new FilterTypes.Value[0]));

        DatabaseSessionImpl inherited = newSession();
        inherited.setSerializer(JavaSerializer.instance);
        addDescriptor(inherited, FilterTypes.Child.class, null);
        assertInstanceOf(FilterTypes.Child.class, roundTrip(inherited, new FilterTypes.Child()));

        DatabaseSessionImpl plain = newSession();
        plain.setSerializer(JavaSerializer.instance);
        rejected(() -> roundTrip(plain, new FilterTypes.Value()));
    }

    @Test
    void remoteDatabaseErrorKeepsEclipseLinkExceptionAndRejectsApplicationSubclass() {
        DatabaseException original = DatabaseException.sqlException(new FilterTypes.VendorSqlException());
        original.setHasBeenLogged(true);
        original.setIndentationString("..");
        StackTraceElement[] stack = original.getStackTrace();

        DatabaseSessionImpl session = newSession();
        session.setSerializer(JavaSerializer.instance);
        Transporter transporter = new Transporter();
        transporter.setException(original);
        transporter.prepare(session);
        transporter.expand(session);

        DatabaseException error = assertInstanceOf(DatabaseException.class, transporter.getException());
        assertEquals(DatabaseException.class, error.getClass());
        assertEquals(111, error.getDatabaseErrorCode());
        SQLException sql = assertInstanceOf(SQLException.class, error.getInternalException());
        assertEquals(SQLException.class, sql.getClass());
        assertEquals("test", sql.getMessage());
        assertArrayEquals(stack, error.getStackTrace());
        assertEquals("..", error.getIndentationString());
        assertTrue(error.hasBeenLogged());

        Transporter applicationSubclass = new Transporter();
        applicationSubclass.setException(new FilterTypes.VendorDatabaseException(new FilterTypes.VendorSqlException()));
        applicationSubclass.prepare(session);
        rejected(() -> applicationSubclass.expand(session));
    }

    @Test
    void sqlExceptionChainKeepsEveryLink() {
        SQLException first = new SQLException("one", "1", 1);
        SQLException second = new SQLException("two", "2", 2);
        SQLException third = new SQLException("three", "3", 3);
        first.setNextException(second);
        second.setNextException(third);

        SQLException read = roundTripSql(first);
        assertEquals("one", read.getMessage());
        assertEquals("two", read.getNextException().getMessage());
        assertEquals("three", read.getNextException().getNextException().getMessage());
        assertNull(read.getNextException().getNextException().getNextException());
    }

    @Test
    void batchUpdateKeepsCountsAndDriverCause() {
        BatchUpdateException original = new BatchUpdateException(
                "batch", "42000", 7, new int[] {1, 2}, new FilterTypes.VendorSqlException());
        BatchUpdateException read = assertInstanceOf(BatchUpdateException.class, roundTripSql(original));
        assertArrayEquals(new int[] {1, 2}, read.getUpdateCounts());
        SQLException cause = assertInstanceOf(SQLException.class, read.getCause());
        assertEquals(SQLException.class, cause.getClass());
        assertEquals("test", cause.getMessage());
        assertEquals(111, cause.getErrorCode());
    }

    @Test
    void mappedCalendarKeepsNamedZone() {
        DatabaseSessionImpl session = newSession();
        session.setSerializer(JavaSerializer.instance);
        addDescriptor(session, FilterTypes.CalendarHolder.class, GregorianCalendar.class);
        FilterTypes.CalendarHolder holder = new FilterTypes.CalendarHolder();
        holder.when = new GregorianCalendar(TimeZone.getTimeZone("America/New_York"));
        holder.when.set(2026, Calendar.DECEMBER, 20, 8, 30, 0);
        holder.when.set(Calendar.MILLISECOND, 0);

        FilterTypes.CalendarHolder read = assertInstanceOf(FilterTypes.CalendarHolder.class, roundTrip(session, holder));
        assertEquals("America/New_York", read.when.getTimeZone().getID());
        assertEquals(holder.when.getTimeInMillis(), read.when.getTimeInMillis());
    }

    @Test
    void mappedCommandIsNotExecutableUntilRegistered() {
        FilterTypes.GraphCommand.called = false;
        DatabaseSessionImpl session = newSession();
        addDescriptor(session, FilterTypes.GraphCommand.class, null);
        byte[] asRoot = (byte[]) JavaSerializer.instance.serialize(new FilterTypes.GraphCommand(), session);
        rejected(() -> new RemoteCommandManager(session).processCommandFromRemoteConnection(asRoot));
        assertFalse(FilterTypes.GraphCommand.called);

        JavaSerializer.registerRemoteCommandClass(FilterTypes.ApplicationCommand.class);
        FilterTypes.ApplicationCommand command = new FilterTypes.ApplicationCommand();
        command.nested = new FilterTypes.GraphCommand();
        byte[] nested = (byte[]) JavaSerializer.instance.serialize(command, session);
        FilterTypes.ApplicationCommand.called = false;
        new RemoteCommandManager(session).processCommandFromRemoteConnection(nested);
        assertTrue(FilterTypes.ApplicationCommand.called);
        assertFalse(FilterTypes.GraphCommand.called);
    }

    @Test
    void applicationProcessorAcceptsCommandBytes() {
        RecordingProcessor processor = new RecordingProcessor();
        RemoteCommandManager manager = new RemoteCommandManager(processor);
        manager.setShouldPropagateAsynchronously(false);
        MetadataRefreshCommand command = new MetadataRefreshCommand(new HashMap<>());
        manager.propagateCommand(command);

        manager.setSerializer(null);
        byte[] bytes = (byte[]) JavaSerializer.instance.serialize(command, null);
        manager.processCommandFromRemoteConnection(bytes);
        assertInstanceOf(MetadataRefreshCommand.class, processor.received);
    }

    @Test
    void columnSerializeKeepsDriverException() {
        DatabaseException original = DatabaseException.sqlException(new FilterTypes.VendorSqlException());
        byte[] bytes = (byte[]) JavaSerializer.instance.serialize(original, null);
        DatabaseException read = assertInstanceOf(DatabaseException.class, JavaSerializer.instance.deserialize(bytes, null));
        assertInstanceOf(FilterTypes.VendorSqlException.class, read.getInternalException());
    }

    @Test
    void rejectedClassIsNotInitialized() throws Exception {
        // Do not reference SerialFilterMarker here. That would initialize the receiver's copy.
        String className = "example.model.SerialFilterMarker";
        String key = "eclipselink.serial.filter.marker";
        URL source = EclipseLinkSerialFilterTest.class.getProtectionDomain().getCodeSource().getLocation();
        byte[] bytes;
        try (URLClassLoader sender = new URLClassLoader(new URL[] {source}, ClassLoader.getPlatformClassLoader())) {
            Object value = sender.loadClass(className).getConstructor().newInstance();
            bytes = (byte[]) JavaSerializer.instance.serialize(value, null);
        }
        assertEquals("yes", System.clearProperty(key));
        DatabaseSessionImpl session = newSession();
        session.setSerializer(JavaSerializer.instance);
        Transporter transporter = new Transporter(bytes);
        try {
            rejected(() -> transporter.expand(session));
            assertNull(System.getProperty(key));
        } finally {
            System.clearProperty(key);
        }
    }

    private static DatabaseSessionImpl newSession() {
        return new DatabaseSessionImpl(new DatabaseLogin());
    }

    private static SQLException roundTripSql(SQLException value) {
        byte[] bytes = (byte[]) JavaSerializer.serializeRemote(JavaSerializer.instance, value, null);
        return assertInstanceOf(SQLException.class,
                JavaSerializer.deserializeRemote(JavaSerializer.instance, bytes, null));
    }

    private static Object roundTrip(DatabaseSessionImpl session, Object value) {
        Transporter transporter = new Transporter(value);
        transporter.prepare(session);
        transporter.expand(session);
        return transporter.getObject();
    }

    private static void addDescriptor(DatabaseSessionImpl session, Class<?> entity, Class<?> attribute) {
        RelationalDescriptor descriptor = new RelationalDescriptor();
        descriptor.setJavaClass(entity);
        if (attribute != null) {
            DirectToFieldMapping mapping = new DirectToFieldMapping();
            mapping.setAttributeName("data");
            mapping.setAttributeClassification(attribute);
            descriptor.addMapping(mapping);
        }
        session.getProject().addDescriptor(descriptor);
    }

    private static void rejected(Executable action) {
        RuntimeException ex = assertThrows(RuntimeException.class, action);
        Throwable cause = ex;
        while (cause.getCause() != null && cause.getCause() != cause) {
            cause = cause.getCause();
        }
        assertInstanceOf(InvalidClassException.class, cause);
    }

    private static final class RecordingProcessor implements CommandProcessor {
        Object received;

        @Override
        public void processCommand(Object command) {
            received = command;
        }

        @Override
        public org.eclipse.persistence.sessions.coordination.CommandManager getCommandManager() {
            return null;
        }

        @Override
        public void setCommandManager(org.eclipse.persistence.sessions.coordination.CommandManager commandManager) {
        }

        @Override
        public boolean shouldLogMessages(int logLevel) {
            return false;
        }

        @Override
        public void logMessage(int logLevel, String message) {
        }

        @Override
        public void incrementProfile(String counter) {
        }

        @Override
        public void updateProfile(String info, Object value) {
        }

        @Override
        public void startOperationProfile(String operationName) {
        }

        @Override
        public void endOperationProfile(String operationName) {
        }

        @Override
        public Object handleException(RuntimeException exception) {
            throw exception;
        }
    }

    public static final class CountingSerializer extends JavaSerializer {
        boolean used;

        @Override
        public Object deserialize(Object bytes, Session session) {
            used = true;
            return super.deserialize(bytes, session);
        }
    }

}
