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

import example.endpoint.EndpointTypes;
import example.model.FilterTypes;
import example.outside.Outside;
import jakarta.example.ProjectCommand;
import jakarta.example.ProjectDataCommand;
import jakarta.example.ProjectOnlyCommand;
import jakarta.example.ProjectValue;
import org.eclipse.persistence.descriptors.RelationalDescriptor;
import org.eclipse.persistence.exceptions.DatabaseException;
import org.eclipse.persistence.internal.queries.MappedKeyMapContainerPolicy;
import org.eclipse.persistence.internal.sessions.DatabaseSessionImpl;
import org.eclipse.persistence.internal.sessions.DirectMapChangeRecord;
import org.eclipse.persistence.internal.sessions.ObjectChangeSet;
import org.eclipse.persistence.internal.sessions.UnitOfWorkChangeSet;
import org.eclipse.persistence.internal.sessions.coordination.MetadataRefreshCommand;
import org.eclipse.persistence.internal.sessions.remote.ObjectDescriptor;
import org.eclipse.persistence.internal.sessions.remote.RemoteSessionController;
import org.eclipse.persistence.internal.sessions.remote.Transporter;
import org.eclipse.persistence.mappings.AggregateObjectMapping;
import org.eclipse.persistence.mappings.DirectCollectionMapping;
import org.eclipse.persistence.mappings.DirectMapMapping;
import org.eclipse.persistence.mappings.DirectToFieldMapping;
import org.eclipse.persistence.mappings.foundation.AbstractDirectMapping;
import org.eclipse.persistence.mappings.converters.EnumTypeConverter;
import org.eclipse.persistence.mappings.converters.SerializedObjectConverter;
import org.eclipse.persistence.queries.DataReadQuery;
import org.eclipse.persistence.queries.DatabaseQuery;
import org.eclipse.persistence.sessions.DatabaseLogin;
import org.eclipse.persistence.sessions.Session;
import org.eclipse.persistence.sessions.coordination.Command;
import org.eclipse.persistence.sessions.coordination.CommandProcessor;
import org.eclipse.persistence.sessions.coordination.RemoteCommandManager;
import org.eclipse.persistence.sessions.serializers.JavaSerializer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InvalidClassException;
import java.io.ObjectInputFilter;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.ObjectStreamClass;
import java.io.Serializable;
import java.io.UncheckedIOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.sql.BatchUpdateException;
import java.sql.SQLException;
import java.sql.SQLSyntaxErrorException;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.GregorianCalendar;
import java.util.HashMap;
import java.util.Map;
import java.util.TimeZone;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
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
    void transporterKeepsHistoricalUid() {
        assertEquals(4566077026610656584L, ObjectStreamClass.lookup(Transporter.class).getSerialVersionUID());
    }

    @Test
    void directCollectionMappingKeepsHistoricalUid() {
        assertEquals(-3852975357158899073L, ObjectStreamClass.lookup(DirectCollectionMapping.class).getSerialVersionUID());
    }

    @Test
    void abstractDirectMappingKeepsHistoricalUid() {
        assertEquals(4300882826080152421L, ObjectStreamClass.lookup(AbstractDirectMapping.class).getSerialVersionUID());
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
    void registeringChildDoesNotAuthorizeParentExecution() {
        FilterTypes.ParentCommand.ran = false;
        FilterTypes.ChildCommand.ran = false;
        DatabaseSessionImpl session = newSession();
        rejectedCommand(session, new FilterTypes.ParentCommand());
        rejectedCommand(session, new FilterTypes.ChildCommand());
        assertFalse(FilterTypes.ParentCommand.ran);
        assertFalse(FilterTypes.ChildCommand.ran);

        JavaSerializer.registerRemoteCommandClass(FilterTypes.ChildCommand.class);
        FilterTypes.ChildCommand.ran = false;
        sendCommand(session, new FilterTypes.ChildCommand());
        assertTrue(FilterTypes.ChildCommand.ran);

        FilterTypes.ParentCommand.ran = false;
        rejectedCommand(session, new FilterTypes.ParentCommand());
        assertFalse(FilterTypes.ParentCommand.ran);
    }

    @Test
    void registeredChildDoesNotAuthorizeSubclassOrSibling() {
        FilterTypes.SideCommand.ran = false;
        FilterTypes.SproutCommand.ran = false;
        FilterTypes.LeafCommand.ran = false;
        DatabaseSessionImpl session = newSession();
        JavaSerializer.registerRemoteCommandClass(FilterTypes.LeafCommand.class);
        rejectedCommand(session, new FilterTypes.SideCommand());
        rejectedCommand(session, new FilterTypes.SproutCommand());
        assertFalse(FilterTypes.SideCommand.ran);
        assertFalse(FilterTypes.SproutCommand.ran);
        sendCommand(session, new FilterTypes.LeafCommand());
        assertTrue(FilterTypes.LeafCommand.ran);
    }

    @Test
    void packageNameDoesNotAuthorizeApplicationCommand() {
        ProjectCommand.ran = false;
        DatabaseSessionImpl session = newSession();
        rejectedCommand(session, new ProjectCommand());
        assertFalse(ProjectCommand.ran);
    }

    @Test
    void standardSqlExceptionWithVendorCause() {
        DatabaseSessionImpl session = newSession();
        session.setSerializer(JavaSerializer.instance);
        SQLSyntaxErrorException sql = new SQLSyntaxErrorException(
                "Invalid identifier", "42000", 904, new FilterTypes.VendorCause());
        Transporter transporter = new Transporter();
        transporter.setException(DatabaseException.sqlException(sql));
        transporter.prepare(session);
        transporter.expand(session);

        SQLSyntaxErrorException read = assertInstanceOf(SQLSyntaxErrorException.class,
                ((DatabaseException) transporter.getException()).getInternalException());
        assertEquals(904, read.getErrorCode());
        assertEquals("42000", read.getSQLState());
        assertEquals("Invalid identifier", read.getMessage());
        assertFalse(read.getCause() instanceof FilterTypes.VendorCause);
    }

    @Test
    void batchUpdateKeepsCountsWhenCauseIsNotSqlException() {
        BatchUpdateException original = new BatchUpdateException(
                "batch", "42000", 7, new int[] {1, 2}, new FilterTypes.VendorCause());
        BatchUpdateException read = assertInstanceOf(BatchUpdateException.class, roundTripSql(original));
        assertArrayEquals(new int[] {1, 2}, read.getUpdateCounts());
        assertEquals(7, read.getErrorCode());
        assertEquals("42000", read.getSQLState());
        assertFalse(read.getCause() instanceof FilterTypes.VendorCause);
    }

    @Test
    void mappedExceptionFieldIsNotRewritten() {
        DatabaseSessionImpl session = newSession();
        session.setSerializer(JavaSerializer.instance);
        addDescriptor(session, FilterTypes.FailureHolder.class, FilterTypes.MappedFailure.class);
        FilterTypes.FailureHolder holder = new FilterTypes.FailureHolder();
        holder.failure = new FilterTypes.MappedFailure("kept");

        FilterTypes.FailureHolder read = assertInstanceOf(FilterTypes.FailureHolder.class, roundTrip(session, holder));
        assertInstanceOf(FilterTypes.MappedFailure.class, read.failure);
        assertEquals("kept", read.failure.getMessage());
    }

    @Test
    void directMapKeySurvivesChangeRecord() {
        DatabaseSessionImpl session = newSession();
        session.setSerializer(JavaSerializer.instance);
        DirectMapMapping mapping = mapWithKey(session, FilterTypes.MapKey.class, String.class);
        ObjectChangeSet changes = new ObjectChangeSet(1, mapping.getDescriptor(), new FilterTypes.MapOwner(),
                new UnitOfWorkChangeSet(session), false);
        mapping.simpleAddToCollectionChangeRecord(FilterTypes.MapKey.FIRST, "one", changes, session);
        DirectMapChangeRecord record = (DirectMapChangeRecord) changes.getChangesForAttributeNamed("values");

        Transporter transporter = new Transporter(record);
        transporter.prepare(session);
        transporter.expand(session);
        DirectMapChangeRecord received = (DirectMapChangeRecord) transporter.getObject();
        assertEquals("one", received.getAddObjects().get(FilterTypes.MapKey.FIRST));
    }

    @Test
    void directMapValueClassIsTrustedWithoutAttributeClassification() {
        DatabaseSessionImpl session = newSession();
        session.setSerializer(JavaSerializer.instance);
        DirectMapMapping mapping = mapWithKey(session, String.class, FilterTypes.Amount.class);
        assertNull(mapping.getAttributeClassification());
        ObjectChangeSet changes = new ObjectChangeSet(1, mapping.getDescriptor(), new FilterTypes.MapOwner(),
                new UnitOfWorkChangeSet(session), false);
        mapping.simpleAddToCollectionChangeRecord("k", new FilterTypes.Amount("n"), changes, session);
        DirectMapChangeRecord record = (DirectMapChangeRecord) changes.getChangesForAttributeNamed("values");

        Transporter transporter = new Transporter(record);
        transporter.prepare(session);
        transporter.expand(session);
        DirectMapChangeRecord received = (DirectMapChangeRecord) transporter.getObject();
        FilterTypes.Amount amount = assertInstanceOf(FilterTypes.Amount.class, received.getAddObjects().get("k"));
        assertEquals("n", amount.text);
    }

    @Test
    void columnReadInsideRemoteRead() {
        SerializedObjectConverter column = new SerializedObjectConverter();
        DatabaseSessionImpl session = newSession();
        trustColumnClasses(session, FilterTypes.ColumnValue.class);
        Object bytes = column.convertObjectValueToDataValue(new FilterTypes.ColumnValue(), session);
        assertInstanceOf(FilterTypes.ColumnValue.class, column.convertDataValueToObjectValue(bytes, session));
        session.setSerializer(new JavaSerializer() {
            @Override
            public Object deserialize(Object input, Session active) {
                assertInstanceOf(FilterTypes.ColumnValue.class, column.convertDataValueToObjectValue(bytes, active));
                return super.deserialize(input, active);
            }
        });
        Transporter transporter = new Transporter("message");
        transporter.prepare(session);
        transporter.expand(session);
        assertEquals("message", transporter.getObject());
    }

    @Test
    void columnWriteInsideRemoteWrite() {
        SerializedObjectConverter column = new SerializedObjectConverter();
        DatabaseSessionImpl session = newSession();
        trustColumnClasses(session, FilterTypes.VendorError.class);
        Object[] stored = new Object[1];
        session.setSerializer(new JavaSerializer() {
            @Override
            public Object serialize(Object input, Session active) {
                stored[0] = column.convertObjectValueToDataValue(new FilterTypes.VendorError(), active);
                return super.serialize(input, active);
            }
        });
        Transporter transporter = new Transporter("message");
        transporter.prepare(session);
        assertEquals(FilterTypes.VendorError.class, column.convertDataValueToObjectValue(stored[0], session).getClass());
    }

    @Test
    void columnConversionOnSameSerializerStaysUnfiltered() {
        SerializedObjectConverter column = new SerializedObjectConverter();
        DatabaseSessionImpl session = newSession();
        trustColumnClasses(session, FilterTypes.ColumnValue.class, FilterTypes.VendorError.class);
        Object columnBytes = new SerializedObjectConverter().convertObjectValueToDataValue(new FilterTypes.ColumnValue(), session);
        Object[] stored = new Object[1];
        JavaSerializer serializer = new JavaSerializer() {
            private int reads;
            private int writes;

            @Override
            public Object deserialize(Object input, Session active) {
                if (reads++ == 0) {
                    assertInstanceOf(FilterTypes.ColumnValue.class, column.convertDataValueToObjectValue(columnBytes, active));
                }
                return super.deserialize(input, active);
            }

            @Override
            public Object serialize(Object input, Session active) {
                if (writes++ == 0) {
                    stored[0] = column.convertObjectValueToDataValue(new FilterTypes.VendorError(), active);
                }
                return super.serialize(input, active);
            }
        };
        column.setSerializer(serializer);
        session.setSerializer(serializer);

        Transporter write = new Transporter("message");
        write.prepare(session);
        Object written = new SerializedObjectConverter().convertDataValueToObjectValue(stored[0], session);
        assertEquals(FilterTypes.VendorError.class, written.getClass());

        Transporter read = new Transporter("message");
        read.prepare(session);
        read.expand(session);
        assertEquals("message", read.getObject());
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

    @Test
    void columnCallbackDoesNotDisableAnIndependentCommandRead() {
        DatabaseSessionImpl session = newSession();
        Command command = new FilterTypes.UnregisteredCommand();
        rejectedCommand(session, command);
        trustColumnClasses(session, FilterTypes.ColumnValue.class);
        SerializedObjectConverter converter = new SerializedObjectConverter(null, new JavaSerializer() {
            @Override
            public Object deserialize(Object data, Session context) {
                rejectedCommand(session, command);
                return super.deserialize(data, context);
            }
        });
        Object column = converter.convertObjectValueToDataValue(new FilterTypes.ColumnValue(), session);
        assertInstanceOf(FilterTypes.ColumnValue.class, converter.convertDataValueToObjectValue(column, session));
        rejectedCommand(session, command);
    }

    @Test
    void columnCallbackDoesNotSkipANestedCommandWrite() {
        DatabaseSessionImpl session = newSession();
        session.setSerializer(JavaSerializer.instance);
        trustColumnClasses(session, FilterTypes.ColumnValue.class);
        Command command = new FilterTypes.UnregisteredCommand();
        SerializedObjectConverter converter = new SerializedObjectConverter(null, new JavaSerializer() {
            @Override
            public Object serialize(Object data, Session context) {
                rejectedCommand(session, command);
                Transporter nested = new Transporter();
                nested.setException(new FilterTypes.ApplicationFailure("nested write"));
                nested.prepare(session);
                nested.expand(session);
                RuntimeException failure = nested.getException();
                assertEquals(RuntimeException.class, failure.getClass());
                assertEquals("nested write", failure.getMessage());
                return super.serialize(data, context);
            }
        });
        Object column = converter.convertObjectValueToDataValue(new FilterTypes.ColumnValue(), session);
        assertInstanceOf(FilterTypes.ColumnValue.class, converter.convertDataValueToObjectValue(column, session));
    }

    @Test
    void applicationFailureRemainsARuntimeException() {
        DatabaseSessionImpl session = newSession();
        session.setSerializer(JavaSerializer.instance);
        Transporter transporter = new Transporter();
        transporter.setException(new FilterTypes.ApplicationFailure("query failed"));
        transporter.prepare(session);
        transporter.expand(session);
        assertFalse(transporter.wasOperationSuccessful());
        RuntimeException failure = transporter.getException();
        assertEquals(RuntimeException.class, failure.getClass());
        assertEquals("query failed", failure.getMessage());
    }

    @Test
    void uncheckedIOExceptionRetainsACompatibleCause() {
        DatabaseSessionImpl session = newSession();
        session.setSerializer(JavaSerializer.instance);
        UncheckedIOException failure = new UncheckedIOException(new FilterTypes.ApplicationIOException());
        UncheckedIOException read = assertInstanceOf(UncheckedIOException.class, roundTrip(session, failure));
        assertEquals(IOException.class, read.getCause().getClass());
    }

    @Test
    void vendorBatchExceptionKeepsLargeCounts() {
        long[] counts = {1, Integer.MAX_VALUE + 1L};
        BatchUpdateException read = assertInstanceOf(BatchUpdateException.class,
                roundTripSql(new FilterTypes.VendorBatchException(counts)));
        assertArrayEquals(counts, read.getLargeUpdateCounts());
        assertEquals(7, read.getErrorCode());
        assertEquals("42000", read.getSQLState());
        assertEquals(Exception.class, read.getCause().getClass());
    }

    @Test
    void enumKeyUsesTheKeyConverter() {
        DatabaseSessionImpl session = newSession();
        session.setSerializer(JavaSerializer.instance);
        DirectMapMapping mapping = mapWithKey(session, String.class, String.class);
        mapping.setKeyConverter(new EnumTypeConverter(mapping, FilterTypes.MapKey.class, false));
        assertNull(mapping.getKeyClass());
        assertEquals(FilterTypes.MapKey.FIRST, roundTrip(session, FilterTypes.MapKey.FIRST));
    }

    @Test
    void mapKeyUsesTheNestedAttributeClassification() {
        DatabaseSessionImpl session = newSession();
        session.setSerializer(JavaSerializer.instance);
        DirectMapMapping mapping = mapWithKey(session, String.class, String.class);
        DirectToFieldMapping key = new DirectToFieldMapping();
        key.setAttributeClassification(FilterTypes.Amount.class);
        ((MappedKeyMapContainerPolicy) mapping.getContainerPolicy()).setKeyMapping(key);
        FilterTypes.Amount read = assertInstanceOf(FilterTypes.Amount.class,
                roundTrip(session, new FilterTypes.Amount("five")));
        assertEquals("five", read.text);
        rejected(() -> roundTrip(session, new FilterTypes.Value()));
    }

    @Test
    void embeddedValueUsesTheInitializedDescriptor() {
        DatabaseSessionImpl session = newSession();
        session.setSerializer(JavaSerializer.instance);
        RelationalDescriptor owner = new RelationalDescriptor();
        owner.setJavaClass(FilterTypes.Owner.class);
        RelationalDescriptor embedded = new RelationalDescriptor();
        embedded.setJavaClass(FilterTypes.Value.class);
        DirectToFieldMapping field = new DirectToFieldMapping();
        field.setAttributeName("kind");
        field.setAttributeClassification(FilterTypes.MapKey.class);
        embedded.addMapping(field);
        AggregateObjectMapping mapping = new AggregateObjectMapping() {
            @Override
            public RelationalDescriptor getReferenceDescriptor() {
                return embedded;
            }
        };
        mapping.setAttributeName("data");
        mapping.setReferenceClass(FilterTypes.Value.class);
        owner.addMapping(mapping);
        session.getProject().addDescriptor(owner);
        assertEquals(FilterTypes.MapKey.FIRST, roundTrip(session, FilterTypes.MapKey.FIRST));
        rejected(() -> roundTrip(session, new FilterTypes.ColumnValue()));
    }

    @Test
    void remoteTransporterGraphRejectsUnregisteredClass() {
        rejected(() -> Transporter.readRemote(iiopBytes(transporter(new Outside(), platformDescriptors(), platformQuery()))));
        rejected(() -> Transporter.readRemote(iiopBytes(transporter("ok", descriptorsHolding(new Outside()), platformQuery()))));
        rejected(() -> Transporter.readRemote(iiopBytes(transporter("ok", platformDescriptors(), queryHolding(new Outside())))));

        rejected(() -> Transporter.readRemoteValues(sunBytes(new Outside(), platformDescriptors(), platformQuery())));
        rejected(() -> Transporter.readRemoteValues(sunBytes("ok", descriptorsHolding(new Outside()), platformQuery())));
        rejected(() -> Transporter.readRemoteValues(sunBytes("ok", platformDescriptors(), queryHolding(new Outside()))));
    }

    @Test
    void remoteTransporterGraphReadsPlatformTypes() {
        assertPlatform(Transporter.readRemote(iiopBytes(transporter("ok", platformDescriptors(), platformQuery()))));
        assertPlatform(Transporter.readRemoteValues(sunBytes("ok", platformDescriptors(), platformQuery())));
    }

    @Test
    void sunTransporterReadKeepsSharedHandle() {
        ArrayList<String> shared = new ArrayList<>();
        shared.add("one");
        byte[] bytes = JavaSerializer.serializeRemote(
                JavaSerializer.instance, null, shared, platformDescriptors(), queryHolding(shared));
        Transporter read = Transporter.readRemoteValues(bytes);
        assertSame(read.getObject(), read.getQuery().getArgumentValues().get(0));
    }

    @Test
    void sunTransporterReadFiltersNestedDeserialize() {
        NestedRemoteDeserialize.entered = false;
        RuntimeException ex = assertThrows(RuntimeException.class,
                () -> Transporter.readRemoteValues(sunBytes(new NestedRemoteDeserialize(), platformDescriptors(), platformQuery())));
        assertTrue(NestedRemoteDeserialize.entered);
        Throwable cause = ex;
        while (cause.getCause() != null && cause.getCause() != cause) {
            cause = cause.getCause();
        }
        assertInstanceOf(InvalidClassException.class, cause);
    }

    @Test
    void registeredExceptionRoundTripsWhenSessionIsNull() {
        JavaSerializer.registerRemoteDataClass(EndpointTypes.RegisteredHolder.class);
        JavaSerializer.registerRemoteDataClass(EndpointTypes.RegisteredFailure.class);
        EndpointTypes.RegisteredHolder holder = new EndpointTypes.RegisteredHolder();
        holder.failure = new EndpointTypes.RegisteredFailure("kept");
        byte[] bytes = (byte[]) JavaSerializer.serializeRemote(JavaSerializer.instance, holder, null);
        EndpointTypes.RegisteredHolder read = assertInstanceOf(EndpointTypes.RegisteredHolder.class,
                JavaSerializer.deserializeRemote(JavaSerializer.instance, bytes, null));
        assertInstanceOf(EndpointTypes.RegisteredFailure.class, read.failure);
        assertEquals("kept", read.failure.getMessage());
    }

    @Test
    void registeredNestedExceptionSurvivesVendorSqlRewrite() {
        JavaSerializer.registerRemoteDataClass(EndpointTypes.RegisteredDetail.class);
        JavaSerializer.registerRemoteDataClass(EndpointTypes.RegisteredReason.class);
        EndpointTypes.VendorSql head = new EndpointTypes.VendorSql();
        EndpointTypes.RegisteredDetail detail = new EndpointTypes.RegisteredDetail();
        detail.product = 17;
        head.setNextException(detail);
        head.initCause(new EndpointTypes.RegisteredReason());
        SQLException read = roundTripSql(head);
        assertEquals(SQLException.class, read.getClass());
        assertInstanceOf(EndpointTypes.RegisteredDetail.class, read.getNextException());
        assertEquals(17, ((EndpointTypes.RegisteredDetail) read.getNextException()).product);
        assertInstanceOf(EndpointTypes.RegisteredReason.class, read.getCause());
    }

    @Test
    void unregisteredNestedCauseIsStillRewritten() {
        EndpointTypes.VendorSql head = new EndpointTypes.VendorSql();
        head.initCause(new EndpointTypes.PlainReason());
        SQLException read = roundTripSql(head);
        assertInstanceOf(SQLException.class, read.getCause());
        assertEquals(SQLException.class, read.getCause().getClass());
    }

    @Test
    void boundClientSessionReadsItsMappedClass() {
        DatabaseSessionImpl session = newSession();
        addEntity(session, EndpointTypes.FirstEntity.class);
        EndpointTypes.FirstEntity entity = new EndpointTypes.FirstEntity();
        entity.id = 10;
        byte[] bytes = (byte[]) JavaSerializer.serializeRemote(JavaSerializer.instance, entity, null);
        rejected(() -> JavaSerializer.deserializeRemote(JavaSerializer.instance, bytes, null));
        RemoteEndpointTrust.Binding binding = RemoteEndpointTrust.enter(session);
        try {
            EndpointTypes.FirstEntity read = assertInstanceOf(EndpointTypes.FirstEntity.class,
                    JavaSerializer.deserializeRemote(JavaSerializer.instance, bytes, null));
            assertEquals(10, read.id);
        } finally {
            RemoteEndpointTrust.exit(binding);
        }
        rejected(() -> JavaSerializer.deserializeRemote(JavaSerializer.instance, bytes, null));
    }

    @Test
    void mappedClassWithoutRemoteEndpointIsRejected() {
        DatabaseSessionImpl session = newSession();
        addEntity(session, EndpointTypes.FirstEntity.class);
        byte[] bytes = (byte[]) JavaSerializer.serializeRemote(JavaSerializer.instance, new EndpointTypes.FirstEntity(), null);
        rejected(() -> JavaSerializer.deserializeRemote(JavaSerializer.instance, bytes, null));
    }

    @Test
    void twoRemoteEndpointsDoNotShareMappedClasses() {
        DatabaseSessionImpl first = newSession();
        DatabaseSessionImpl second = newSession();
        addEntity(first, EndpointTypes.FirstEntity.class);
        addEntity(second, EndpointTypes.SecondEntity.class);
        RemoteSessionController firstController = new RemoteSessionController(first);
        RemoteSessionController secondController = new RemoteSessionController(second);
        byte[] firstBytes = (byte[]) JavaSerializer.serializeRemote(
                JavaSerializer.instance, new EndpointTypes.FirstEntity(), null);
        rejected(() -> JavaSerializer.deserializeRemote(JavaSerializer.instance, firstBytes, null));
        RemoteEndpointTrust.Binding binding = RemoteEndpointTrust.enter(first);
        try {
            assertInstanceOf(EndpointTypes.FirstEntity.class,
                    JavaSerializer.deserializeRemote(JavaSerializer.instance, firstBytes, null));
            byte[] secondBytes = (byte[]) JavaSerializer.serializeRemote(
                    JavaSerializer.instance, new EndpointTypes.SecondEntity(), null);
            rejected(() -> JavaSerializer.deserializeRemote(JavaSerializer.instance, secondBytes, null));
            assertTrue(firstController.getSession() == first);
            assertTrue(secondController.getSession() == second);
        } finally {
            RemoteEndpointTrust.exit(binding);
        }
        rejected(() -> JavaSerializer.deserializeRemote(JavaSerializer.instance, firstBytes, null));
    }

    @Test
    void commandWithoutSessionIgnoresTheBoundClient() {
        DatabaseSessionImpl session = newSession();
        addDescriptor(session, FilterTypes.Value.class, null);
        FilterTypes.Value value = new FilterTypes.Value();
        byte[] bytes = (byte[]) JavaSerializer.serializeRemote(JavaSerializer.instance, value, null);
        RemoteEndpointTrust.Binding binding = RemoteEndpointTrust.enter(session);
        try {
            assertInstanceOf(FilterTypes.Value.class,
                    JavaSerializer.deserializeRemote(JavaSerializer.instance, bytes, null));
            rejected(() -> JavaSerializer.deserializeRemoteCommand(JavaSerializer.instance, bytes, null));
        } finally {
            RemoteEndpointTrust.exit(binding);
        }
        assertNull(RemoteEndpointTrust.resolve());
    }

    @Test
    void unregisteredExceptionIsRewrittenWhenSessionIsNull() {
        byte[] bytes = (byte[]) JavaSerializer.serializeRemote(
                JavaSerializer.instance, new FilterTypes.ApplicationFailure("query failed"), null);
        RuntimeException read = assertInstanceOf(RuntimeException.class,
                JavaSerializer.deserializeRemote(JavaSerializer.instance, bytes, null));
        assertEquals(RuntimeException.class, read.getClass());
        assertEquals("query failed", read.getMessage());
    }

    @Test
    void sessionlessReadDoesNotInheritUnrelatedProjectMappings() {
        FilterTypes.Value value = new FilterTypes.Value();
        byte[] payload = (byte[]) JavaSerializer.serializeRemote(JavaSerializer.instance, value, null);

        rejected(() -> JavaSerializer.deserializeRemote(JavaSerializer.instance, payload, null));

        DatabaseSessionImpl unrelated = newSession();
        addDescriptor(unrelated, FilterTypes.Value.class, null);
        rejected(() -> JavaSerializer.deserializeRemote(JavaSerializer.instance, payload, null));

        DatabaseSessionImpl other = newSession();
        rejected(() -> JavaSerializer.deserializeRemote(JavaSerializer.instance, payload, other));

        FilterTypes.Value read = assertInstanceOf(FilterTypes.Value.class,
                JavaSerializer.deserializeRemote(JavaSerializer.instance, payload, unrelated));
        assertEquals(FilterTypes.Value.class, read.getClass());

        ObjectDescriptor row = new ObjectDescriptor();
        row.setObject(value);
        Transporter transporter = new Transporter(value);
        transporter.setObjectDescriptors(Map.of(value, row));
        byte[] iiop = (byte[]) JavaSerializer.serializeRemote(JavaSerializer.instance, transporter, null);
        rejected(() -> Transporter.readRemote(iiop));
        rejected(() -> Transporter.readRemoteValues(
                JavaSerializer.serializeRemote(JavaSerializer.instance, null, value, Map.of(value, row), null)));
    }

    @Test
    void preparedPayloadMayExceedTheCommandArrayLimit() {
        DatabaseSessionImpl session = newSession();
        session.setSerializer(JavaSerializer.instance);
        assertPreparedRoundTrip(session, 900_000);
        assertPreparedRoundTrip(session, 1_050_000);
    }

    @Test
    void commandStreamKeepsTheArrayLimit() {
        JavaSerializer.registerRemoteCommandClass(FilterTypes.ApplicationCommand.class);
        FilterTypes.ApplicationCommand command = new FilterTypes.ApplicationCommand();
        command.nested = new byte[1_000_001];
        byte[] bytes = (byte[]) JavaSerializer.serializeRemote(JavaSerializer.instance, command, null);
        rejected(() -> JavaSerializer.deserializeRemoteCommand(JavaSerializer.instance, bytes, null));
        rejected(() -> JavaSerializer.deserializeRemote(JavaSerializer.instance, bytes, null));
    }

    @Test
    void commandRegistrationDoesNotAuthorizeADataRead() {
        FilterTypes.CallbackCommand.reads = 0;
        FilterTypes.CallbackCommandParent.reads = 0;
        JavaSerializer.registerRemoteCommandClass(FilterTypes.CallbackCommand.class);
        byte[] child = (byte[]) JavaSerializer.serializeRemote(
                JavaSerializer.instance, new FilterTypes.CallbackCommand(), null);
        byte[] parent = (byte[]) JavaSerializer.serializeRemote(
                JavaSerializer.instance, new FilterTypes.CallbackCommandParent(), null);
        byte[] frame = (byte[]) JavaSerializer.serializeRemote(
                JavaSerializer.instance, new Transporter(new FilterTypes.CallbackCommand()), null);

        rejected(() -> JavaSerializer.deserializeRemote(JavaSerializer.instance, child, null));
        rejected(() -> JavaSerializer.deserializeRemote(JavaSerializer.instance, parent, null));
        rejected(() -> Transporter.readRemote(frame));
        assertEquals(0, FilterTypes.CallbackCommand.reads);
        assertEquals(0, FilterTypes.CallbackCommandParent.reads);

        assertInstanceOf(FilterTypes.CallbackCommand.class,
                JavaSerializer.deserializeRemoteCommand(JavaSerializer.instance, child, null));
        assertEquals(1, FilterTypes.CallbackCommand.reads);
        assertEquals(1, FilterTypes.CallbackCommandParent.reads);

        FilterTypes.CallbackCommand.reads = 0;
        FilterTypes.CallbackCommandParent.reads = 0;
        rejected(() -> JavaSerializer.deserializeRemoteCommand(JavaSerializer.instance, parent, null));
        assertEquals(0, FilterTypes.CallbackCommand.reads);
        assertEquals(0, FilterTypes.CallbackCommandParent.reads);
    }

    @Test
    void bufferedBytesDoNotRaiseTheObjectArrayLimit() {
        EclipseLinkSerialFilter data = (EclipseLinkSerialFilter) EclipseLinkSerialFilter.create(null);
        long previous = data.useBufferedBytes(2_000_000);
        try {
            assertEquals(ObjectInputFilter.Status.REJECTED, data.checkInput(filterInfo(Object[].class, 1_000_001)));
            assertEquals(ObjectInputFilter.Status.ALLOWED, data.checkInput(filterInfo(byte[].class, 1_000_001)));
            assertEquals(ObjectInputFilter.Status.REJECTED, data.checkInput(filterInfo(byte[].class, 2_000_001)));
        } finally {
            data.restoreBufferedBytes(previous);
        }

        EclipseLinkSerialFilter command = (EclipseLinkSerialFilter) EclipseLinkSerialFilter.createForCommand(null);
        assertEquals(-1L, command.useBufferedBytes(2_000_000));
        assertEquals(ObjectInputFilter.Status.REJECTED, command.checkInput(filterInfo(byte[].class, 1_000_001)));
    }

    @Test
    void bufferedBytesDoNotRaiseOtherPrimitiveArrayLimits() {
        // 2_000_000 buffered bytes must not permit 1_500_000 long or double elements
        // (12_000_000 bytes of storage). Only byte[] uses the buffered-byte cap.
        EclipseLinkSerialFilter data = (EclipseLinkSerialFilter) EclipseLinkSerialFilter.create(null);
        long previous = data.useBufferedBytes(2_000_000);
        try {
            assertEquals(ObjectInputFilter.Status.REJECTED, data.checkInput(filterInfo(long[].class, 1_500_000)));
            assertEquals(ObjectInputFilter.Status.REJECTED, data.checkInput(filterInfo(double[].class, 1_500_000)));
            assertEquals(ObjectInputFilter.Status.REJECTED, data.checkInput(filterInfo(int[].class, 1_000_001)));
            assertEquals(ObjectInputFilter.Status.ALLOWED, data.checkInput(filterInfo(long[].class, 1_000_000)));
            assertEquals(ObjectInputFilter.Status.ALLOWED, data.checkInput(filterInfo(byte[].class, 1_500_000)));
            assertEquals(ObjectInputFilter.Status.REJECTED, data.checkInput(filterInfo(byte[].class, 2_000_001)));
        } finally {
            data.restoreBufferedBytes(previous);
        }
    }

    private static void assertPreparedRoundTrip(DatabaseSessionImpl session, int size) {
        Transporter transporter = new Transporter("a".repeat(size));
        transporter.prepare(session);
        byte[] prepared = (byte[]) transporter.getObject();
        if (size > 1_000_000) {
            assertTrue(prepared.length > 1_000_000);
        }
        byte[] wrapped = (byte[]) JavaSerializer.serializeRemote(JavaSerializer.instance, transporter, null);
        Transporter read = (Transporter) JavaSerializer.deserializeRemote(JavaSerializer.instance, wrapped, null);
        read.expand(session);
        assertEquals(size, ((String) read.getObject()).length());
    }

    private static ObjectInputFilter.FilterInfo filterInfo(Class<?> type, long arrayLength) {
        return new ObjectInputFilter.FilterInfo() {
            @Override
            public Class<?> serialClass() {
                return type;
            }

            @Override
            public long arrayLength() {
                return arrayLength;
            }

            @Override
            public long depth() {
                return 2;
            }

            @Override
            public long references() {
                return 1;
            }

            @Override
            public long streamBytes() {
                return arrayLength;
            }
        };
    }

    private static void assertPlatform(Transporter transporter) {
        assertEquals("ok", transporter.getObject());
        assertEquals("row", transporter.getObjectDescriptors().get("key").getObject());
        DataReadQuery query = assertInstanceOf(DataReadQuery.class, transporter.getQuery());
        assertTrue(query.getArgumentValues().isEmpty());
    }

    private static Transporter transporter(Object object, Map<Object, ObjectDescriptor> descriptors, DatabaseQuery query) {
        Transporter transporter = new Transporter(object);
        transporter.setObjectDescriptors(descriptors);
        transporter.setQuery(query);
        return transporter;
    }

    private static Map<Object, ObjectDescriptor> platformDescriptors() {
        return descriptorsHolding("row");
    }

    private static Map<Object, ObjectDescriptor> descriptorsHolding(Object value) {
        ObjectDescriptor descriptor = new ObjectDescriptor();
        descriptor.setObject(value);
        Map<Object, ObjectDescriptor> descriptors = new HashMap<>();
        descriptors.put("key", descriptor);
        return descriptors;
    }

    private static DataReadQuery platformQuery() {
        return new DataReadQuery();
    }

    private static DataReadQuery queryHolding(Object value) {
        DataReadQuery query = new DataReadQuery();
        query.addArgumentValue(value);
        return query;
    }

    private static byte[] iiopBytes(Transporter transporter) {
        return writeObjects(transporter);
    }

    private static byte[] sunBytes(Object object, Map<Object, ObjectDescriptor> descriptors, DatabaseQuery query) {
        return writeObjects(object, descriptors, query);
    }

    private static byte[] writeObjects(Object... values) {
        ByteArrayOutputStream byteOut = new ByteArrayOutputStream();
        try {
            ObjectOutputStream objectOut = new ObjectOutputStream(byteOut);
            for (Object value : values) {
                objectOut.writeObject(value);
            }
            objectOut.flush();
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
        return byteOut.toByteArray();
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

    @Test
    void unregisteredSerializableValueIsRejected() {
        JavaSerializer.registerRemoteCommandClass(FilterTypes.ApplicationCommand.class);
        DatabaseSessionImpl session = newSession();
        FilterTypes.ApplicationCommand command = new FilterTypes.ApplicationCommand();
        command.nested = new FilterTypes.UnregisteredPayload();
        rejected(() -> commandRoundTrip(session, command));
    }

    @Test
    void registeredDataClassIsReadInsideACommand() {
        JavaSerializer.registerRemoteCommandClass(FilterTypes.ApplicationCommand.class);
        JavaSerializer.registerRemoteDataClass(FilterTypes.Money.class);
        DatabaseSessionImpl session = newSession();
        FilterTypes.ApplicationCommand command = new FilterTypes.ApplicationCommand();
        command.nested = new FilterTypes.Money(200);
        FilterTypes.ApplicationCommand read = assertInstanceOf(FilterTypes.ApplicationCommand.class,
                commandRoundTrip(session, command));
        assertEquals(200, ((FilterTypes.Money) read.nested).cents);
    }

    @Test
    void registeredDataClassTrustsItsEnumFieldAndArray() {
        JavaSerializer.registerRemoteCommandClass(FilterTypes.ApplicationCommand.class);
        JavaSerializer.registerRemoteDataClass(FilterTypes.Price.class);
        DatabaseSessionImpl session = newSession();
        FilterTypes.ApplicationCommand command = new FilterTypes.ApplicationCommand();
        command.nested = new FilterTypes.Price[] {new FilterTypes.Price(200, FilterTypes.Currency.EUR)};
        FilterTypes.ApplicationCommand read = assertInstanceOf(FilterTypes.ApplicationCommand.class,
                commandRoundTrip(session, command));
        FilterTypes.Price price = ((FilterTypes.Price[]) read.nested)[0];
        assertEquals(200, price.cents);
        assertEquals(FilterTypes.Currency.EUR, price.currency);
    }

    @Test
    void registeredDataClassDoesNotTrustASubclass() {
        JavaSerializer.registerRemoteCommandClass(FilterTypes.ApplicationCommand.class);
        JavaSerializer.registerRemoteDataClass(FilterTypes.Money.class);
        DatabaseSessionImpl session = newSession();
        FilterTypes.ApplicationCommand command = new FilterTypes.ApplicationCommand();
        command.nested = new FilterTypes.Coin(200);
        rejected(() -> commandRoundTrip(session, command));
    }

    @Test
    void registeredDataClassIsNotExecutable() {
        FilterTypes.DataCommand.ran = false;
        JavaSerializer.registerRemoteDataClass(FilterTypes.DataCommand.class);
        DatabaseSessionImpl session = newSession();
        rejectedCommand(session, new FilterTypes.DataCommand());
        assertFalse(FilterTypes.DataCommand.ran);

        JavaSerializer.registerRemoteCommandClass(FilterTypes.ApplicationCommand.class);
        FilterTypes.ApplicationCommand command = new FilterTypes.ApplicationCommand();
        command.nested = new FilterTypes.DataCommand();
        FilterTypes.ApplicationCommand read = assertInstanceOf(FilterTypes.ApplicationCommand.class,
                commandRoundTrip(session, command));
        assertInstanceOf(FilterTypes.DataCommand.class, read.nested);
        assertFalse(FilterTypes.DataCommand.ran);
    }

    @Test
    void jvmFilterStillRejectsARegisteredDataClass() {
        JavaSerializer.registerRemoteCommandClass(FilterTypes.ApplicationCommand.class);
        JavaSerializer.registerRemoteDataClass(FilterTypes.MarkedValue.class);
        DatabaseSessionImpl session = newSession();
        FilterTypes.ApplicationCommand command = new FilterTypes.ApplicationCommand();
        command.nested = new FilterTypes.MarkedValue();
        byte[] bytes = (byte[]) JavaSerializer.instance.serialize(command, session);
        installMarkedFilter();
        rejected(() -> JavaSerializer.deserializeRemoteCommand(JavaSerializer.instance, bytes, session));
    }

    @Test
    void columnWriteRejectsUnregisteredApplicationClass() {
        DatabaseSessionImpl session = newSession();
        trustColumnClasses(session, FilterTypes.ColumnValue.class);
        SerializedObjectConverter column = new SerializedObjectConverter();
        rejected(() -> column.convertObjectValueToDataValue(new Outside(), session));
        Object bytes = JavaSerializer.instance.serialize(new Outside(), session);
        rejected(() -> column.convertDataValueToObjectValue(bytes, session));
    }

    @Test
    void columnWriteRejectsApplicationClassOnAnEmptySession() {
        DatabaseSessionImpl session = newSession();
        SerializedObjectConverter column = new SerializedObjectConverter();
        rejected(() -> column.convertObjectValueToDataValue(new FilterTypes.ColumnValue(), session));
        Object bytes = JavaSerializer.instance.serialize(new FilterTypes.ColumnValue(), session);
        rejected(() -> column.convertDataValueToObjectValue(bytes, session));
    }

    @Test
    void columnWriteRejectsApplicationSqlExceptionSubclass() {
        DatabaseSessionImpl session = newSession();
        SerializedObjectConverter column = new SerializedObjectConverter();
        rejected(() -> column.convertObjectValueToDataValue(new FilterTypes.VendorError(), session));
        Object bytes = JavaSerializer.instance.serialize(new FilterTypes.VendorError(), session);
        rejected(() -> column.convertDataValueToObjectValue(bytes, session));
    }

    @Test
    void unregisterRemoteDataClassRejectsTheColumnAndKeepsTheCommand() {
        JavaSerializer.registerRemoteCommandClass(FilterTypes.ApplicationCommand.class);
        JavaSerializer.registerRemoteDataClass(FilterTypes.ColumnValue.class);
        try {
            DatabaseSessionImpl session = newSession();
            SerializedObjectConverter column = new SerializedObjectConverter();
            Object bytes = JavaSerializer.instance.serialize(new FilterTypes.ColumnValue(), session);
            assertInstanceOf(FilterTypes.ColumnValue.class, column.convertDataValueToObjectValue(bytes, session));
            JavaSerializer.unregisterRemoteDataClass(FilterTypes.ColumnValue.class);
            rejected(() -> column.convertDataValueToObjectValue(bytes, session));

            FilterTypes.ApplicationCommand.called = false;
            byte[] commandBytes = (byte[]) JavaSerializer.instance.serialize(new FilterTypes.ApplicationCommand(), session);
            new RemoteCommandManager(session).processCommandFromRemoteConnection(commandBytes);
            assertTrue(FilterTypes.ApplicationCommand.called);
        } finally {
            JavaSerializer.unregisterRemoteDataClass(FilterTypes.ColumnValue.class);
        }
    }

    @Test
    void columnWriteRejectsSubclassOfRegisteredDataClass() {
        JavaSerializer.registerRemoteDataClass(FilterTypes.Money.class);
        DatabaseSessionImpl session = newSession();
        SerializedObjectConverter column = new SerializedObjectConverter();
        rejected(() -> column.convertObjectValueToDataValue(new FilterTypes.Coin(5), session));
        Object bytes = JavaSerializer.instance.serialize(new FilterTypes.Coin(5), session);
        rejected(() -> column.convertDataValueToObjectValue(bytes, session));
    }

    @Test
    void columnReadInsideCommandReadRejectsUnregisteredClass() {
        JavaSerializer.registerRemoteCommandClass(FilterTypes.ApplicationCommand.class);
        DatabaseSessionImpl session = newSession();
        SerializedObjectConverter column = new SerializedObjectConverter();
        Object columnBytes = JavaSerializer.instance.serialize(new Outside(), session);
        byte[] commandBytes = (byte[]) JavaSerializer.instance.serialize(new FilterTypes.ApplicationCommand(), session);
        JavaSerializer serializer = new JavaSerializer() {
            @Override
            public Object deserialize(Object input, Session active) {
                rejected(() -> column.convertDataValueToObjectValue(columnBytes, active));
                return super.deserialize(input, active);
            }
        };
        assertInstanceOf(FilterTypes.ApplicationCommand.class,
                JavaSerializer.deserializeRemoteCommand(serializer, commandBytes, session));
    }

    @Test
    void columnReadAllowsMappedAttributeClass() {
        DatabaseSessionImpl session = newSession();
        trustColumnClasses(session, FilterTypes.ColumnValue.class);
        SerializedObjectConverter column = new SerializedObjectConverter();
        Object bytes = column.convertObjectValueToDataValue(new FilterTypes.ColumnValue(), session);
        assertInstanceOf(FilterTypes.ColumnValue.class, column.convertDataValueToObjectValue(bytes, session));
        rejected(() -> column.convertObjectValueToDataValue(new Outside(), session));
        rejected(() -> column.convertDataValueToObjectValue(
                JavaSerializer.instance.serialize(new Outside(), session), session));
    }

    @Test
    void columnReadAllowsJdkTypes() {
        DatabaseSessionImpl session = newSession();
        SerializedObjectConverter column = new SerializedObjectConverter();
        Object textBytes = column.convertObjectValueToDataValue("kept", session);
        assertEquals("kept", column.convertDataValueToObjectValue(textBytes, session));

        GregorianCalendar when = new GregorianCalendar(TimeZone.getTimeZone("America/New_York"));
        when.set(2026, Calendar.DECEMBER, 20, 8, 30, 0);
        when.set(Calendar.MILLISECOND, 0);
        Object whenBytes = column.convertObjectValueToDataValue(when, session);
        GregorianCalendar read = assertInstanceOf(GregorianCalendar.class,
                column.convertDataValueToObjectValue(whenBytes, session));
        assertEquals("America/New_York", read.getTimeZone().getID());
        assertEquals(when.getTimeInMillis(), read.getTimeInMillis());
    }

    @Test
    void columnReadAllowsRegisteredDataClass() {
        JavaSerializer.registerRemoteDataClass(FilterTypes.Price.class);
        DatabaseSessionImpl session = newSession();
        SerializedObjectConverter column = new SerializedObjectConverter();
        FilterTypes.Price price = new FilterTypes.Price(200, FilterTypes.Currency.EUR);
        Object bytes = column.convertObjectValueToDataValue(price, session);
        FilterTypes.Price read = assertInstanceOf(FilterTypes.Price.class,
                column.convertDataValueToObjectValue(bytes, session));
        assertEquals(200, read.cents);
        assertEquals(FilterTypes.Currency.EUR, read.currency);
    }

    @Test
    void columnReadDoesNotUseTheCommandRootFilter() {
        FilterTypes.DataCommand.ran = false;
        DatabaseSessionImpl session = newSession();
        trustColumnClasses(session, FilterTypes.DataCommand.class);
        SerializedObjectConverter column = new SerializedObjectConverter();
        Object bytes = column.convertObjectValueToDataValue(new FilterTypes.DataCommand(), session);
        assertInstanceOf(FilterTypes.DataCommand.class, column.convertDataValueToObjectValue(bytes, session));
        assertFalse(FilterTypes.DataCommand.ran);
        rejectedCommand(session, new FilterTypes.DataCommand());
        assertFalse(FilterTypes.DataCommand.ran);
    }

    @Test
    void columnReadInsideCommandReadDoesNotInheritCommandFilter() {
        JavaSerializer.registerRemoteCommandClass(FilterTypes.ApplicationCommand.class);
        DatabaseSessionImpl session = newSession();
        trustColumnClasses(session, FilterTypes.ColumnValue.class);
        SerializedObjectConverter column = new SerializedObjectConverter();
        Object columnBytes = column.convertObjectValueToDataValue(new FilterTypes.ColumnValue(), session);
        byte[] commandBytes = (byte[]) JavaSerializer.instance.serialize(new FilterTypes.ApplicationCommand(), session);
        JavaSerializer serializer = new JavaSerializer() {
            @Override
            public Object deserialize(Object input, Session active) {
                assertInstanceOf(FilterTypes.ColumnValue.class,
                        column.convertDataValueToObjectValue(columnBytes, active));
                return super.deserialize(input, active);
            }
        };
        assertInstanceOf(FilterTypes.ApplicationCommand.class,
                JavaSerializer.deserializeRemoteCommand(serializer, commandBytes, session));
    }

    @Test
    void columnWriteRejectsClassRegisteredOnlyAsCommand() {
        FilterTypes.ApplicationCommand.called = false;
        JavaSerializer.registerRemoteCommandClass(FilterTypes.ApplicationCommand.class);
        DatabaseSessionImpl session = newSession();
        SerializedObjectConverter column = new SerializedObjectConverter();
        rejected(() -> column.convertObjectValueToDataValue(new FilterTypes.ApplicationCommand(), session));
        Object bytes = JavaSerializer.instance.serialize(new FilterTypes.ApplicationCommand(), session);
        rejected(() -> column.convertDataValueToObjectValue(bytes, session));
        assertFalse(FilterTypes.ApplicationCommand.called);
    }

    @Test
    void columnCallbackOnSameSerializerRestoresCommandFilter() {
        JavaSerializer.registerRemoteCommandClass(FilterTypes.ApplicationCommand.class);
        DatabaseSessionImpl session = newSession();
        trustColumnClasses(session, FilterTypes.ColumnValue.class);
        SerializedObjectConverter[] column = new SerializedObjectConverter[1];
        Object[] mappedBytes = new Object[1];
        Object[] rejectedBytes = new Object[1];
        Object[] commandBytes = new Object[1];
        boolean[] sawColumn = new boolean[1];
        JavaSerializer serializer = new JavaSerializer() {
            @Override
            public Object deserialize(Object input, Session active) {
                if (input == commandBytes[0]) {
                    assertInstanceOf(FilterTypes.ColumnValue.class,
                            column[0].convertDataValueToObjectValue(mappedBytes[0], active));
                    rejected(() -> column[0].convertDataValueToObjectValue(rejectedBytes[0], active));
                    sawColumn[0] = true;
                }
                return super.deserialize(input, active);
            }
        };
        column[0] = new SerializedObjectConverter(null, serializer);
        mappedBytes[0] = column[0].convertObjectValueToDataValue(new FilterTypes.ColumnValue(), session);
        rejectedBytes[0] = serializer.serialize(new Outside(), session);

        FilterTypes.ApplicationCommand command = new FilterTypes.ApplicationCommand();
        command.nested = new Outside();
        commandBytes[0] = serializer.serialize(command, session);
        rejected(() -> JavaSerializer.deserializeRemoteCommand(serializer, commandBytes[0], session));
        assertTrue(sawColumn[0]);
    }

    @Test
    void columnWriteRejectsUnregisteredFieldOfMappedClass() {
        DatabaseSessionImpl session = newSession();
        trustColumnClasses(session, FilterTypes.FailureHolder.class);
        SerializedObjectConverter column = new SerializedObjectConverter();
        Object emptyBytes = column.convertObjectValueToDataValue(new FilterTypes.FailureHolder(), session);
        assertInstanceOf(FilterTypes.FailureHolder.class, column.convertDataValueToObjectValue(emptyBytes, session));

        FilterTypes.FailureHolder held = new FilterTypes.FailureHolder();
        held.failure = new FilterTypes.MappedFailure("hidden");
        rejected(() -> column.convertObjectValueToDataValue(held, session));
        Object heldBytes = JavaSerializer.instance.serialize(held, session);
        rejected(() -> column.convertDataValueToObjectValue(heldBytes, session));
    }

    @Test
    void columnReadAllowsArrayPastTheRemoteLimit() {
        JavaSerializer.registerRemoteDataClass(FilterTypes.WideValue.class);
        DatabaseSessionImpl session = newSession();
        SerializedObjectConverter column = new SerializedObjectConverter();
        FilterTypes.WideValue value = new FilterTypes.WideValue(1_000_001);
        Object bytes = column.convertObjectValueToDataValue(value, session);
        FilterTypes.WideValue read = assertInstanceOf(FilterTypes.WideValue.class,
                column.convertDataValueToObjectValue(bytes, session));
        assertEquals(1_000_001, read.bytes.length);
        assertEquals(7, read.bytes[0]);

        byte[] remote = (byte[]) JavaSerializer.serializeRemote(JavaSerializer.instance, value, session);
        FilterTypes.WideValue remoteRead = assertInstanceOf(FilterTypes.WideValue.class,
                JavaSerializer.deserializeRemote(JavaSerializer.instance, remote, session));
        assertEquals(1_000_001, remoteRead.bytes.length);
    }

    @Test
    void columnFilterDoesNotUseTheRemoteArrayCap() {
        ObjectInputFilter.FilterInfo over = arrayOfLength(1_000_001L);
        ObjectInputFilter.FilterInfo atCap = arrayOfLength(1_000_000L);
        assertEquals(ObjectInputFilter.Status.UNDECIDED,
                EclipseLinkSerialFilter.createForColumn(null).checkInput(over));
        assertEquals(ObjectInputFilter.Status.REJECTED,
                EclipseLinkSerialFilter.create(null).checkInput(over));
        assertEquals(ObjectInputFilter.Status.UNDECIDED,
                EclipseLinkSerialFilter.create(null).checkInput(atCap));
    }

    @Test
    void columnWriteRejectsJakartaCommandRegisteredOnlyAsCommand() {
        ProjectOnlyCommand.ran = false;
        JavaSerializer.registerRemoteCommandClass(ProjectOnlyCommand.class);
        DatabaseSessionImpl session = newSession();
        SerializedObjectConverter column = new SerializedObjectConverter();
        rejected(() -> column.convertObjectValueToDataValue(new ProjectOnlyCommand(), session));
        Object bytes = JavaSerializer.instance.serialize(new ProjectOnlyCommand(), session);
        rejected(() -> column.convertDataValueToObjectValue(bytes, session));
        assertFalse(ProjectOnlyCommand.ran);
    }

    @Test
    void columnReadAllowsJakartaCommandRegisteredAsData() {
        ProjectDataCommand.ran = false;
        JavaSerializer.registerRemoteDataClass(ProjectDataCommand.class);
        DatabaseSessionImpl session = newSession();
        SerializedObjectConverter column = new SerializedObjectConverter();
        ProjectDataCommand value = new ProjectDataCommand();
        value.label = "kept";
        Object bytes = column.convertObjectValueToDataValue(value, session);
        ProjectDataCommand read = assertInstanceOf(ProjectDataCommand.class,
                column.convertDataValueToObjectValue(bytes, session));
        assertEquals("kept", read.label);
        assertFalse(ProjectDataCommand.ran);
        rejectedCommand(session, new ProjectDataCommand());
        assertFalse(ProjectDataCommand.ran);
    }

    @Test
    void columnReadAllowsUnregisteredJakartaValue() {
        DatabaseSessionImpl session = newSession();
        SerializedObjectConverter column = new SerializedObjectConverter();
        ProjectValue value = new ProjectValue();
        value.label = "plain";
        Object bytes = column.convertObjectValueToDataValue(value, session);
        ProjectValue read = assertInstanceOf(ProjectValue.class,
                column.convertDataValueToObjectValue(bytes, session));
        assertEquals("plain", read.label);
    }

    @Test
    void columnReadAllowsNestedJakartaPlatformType() {
        DatabaseSessionImpl session = newSession();
        trustColumnClasses(session, FilterTypes.ModeHolder.class);
        SerializedObjectConverter column = new SerializedObjectConverter();
        FilterTypes.ModeHolder holder = new FilterTypes.ModeHolder();
        holder.mode = jakarta.persistence.LockModeType.READ;
        Object bytes = column.convertObjectValueToDataValue(holder, session);
        FilterTypes.ModeHolder read = assertInstanceOf(FilterTypes.ModeHolder.class,
                column.convertDataValueToObjectValue(bytes, session));
        assertEquals(jakarta.persistence.LockModeType.READ, read.mode);
    }

    @Test
    void columnWriteHonorsJvmSerialFilter() {
        installMarkedFilter();
        JavaSerializer.registerRemoteDataClass(FilterTypes.MarkedValue.class);
        DatabaseSessionImpl session = newSession();
        SerializedObjectConverter column = new SerializedObjectConverter();
        rejected(() -> column.convertObjectValueToDataValue(new FilterTypes.MarkedValue(), session));
        Object bytes = JavaSerializer.instance.serialize(new FilterTypes.MarkedValue(), session);
        rejected(() -> column.convertDataValueToObjectValue(bytes, session));
    }

    private static Object commandRoundTrip(Session session, Object value) {
        byte[] bytes = (byte[]) JavaSerializer.instance.serialize(value, session);
        return JavaSerializer.deserializeRemoteCommand(JavaSerializer.instance, bytes, session);
    }

    private static void trustColumnClasses(DatabaseSessionImpl session, Class<?>... types) {
        RelationalDescriptor descriptor = new RelationalDescriptor();
        descriptor.setJavaClass(FilterTypes.Owner.class);
        int index = 0;
        for (Class<?> type : types) {
            DirectToFieldMapping mapping = new DirectToFieldMapping();
            mapping.setAttributeName("col" + index++);
            mapping.setAttributeClassification(type);
            descriptor.addMapping(mapping);
        }
        session.getProject().addDescriptor(descriptor);
    }

    private static ObjectInputFilter.FilterInfo arrayOfLength(long length) {
        return new ObjectInputFilter.FilterInfo() {
            @Override
            public Class<?> serialClass() {
                return null;
            }

            @Override
            public long arrayLength() {
                return length;
            }

            @Override
            public long depth() {
                return 1;
            }

            @Override
            public long references() {
                return 1;
            }

            @Override
            public long streamBytes() {
                return length;
            }
        };
    }

    private static void installMarkedFilter() {
        if (ObjectInputFilter.Config.getSerialFilter() != null) {
            return;
        }
        ObjectInputFilter denyMarked = info -> FilterTypes.MarkedValue.class.equals(info.serialClass())
                ? ObjectInputFilter.Status.REJECTED
                : ObjectInputFilter.Status.UNDECIDED;
        ObjectInputFilter.Config.setSerialFilter(denyMarked);
    }

    private static void addEntity(DatabaseSessionImpl session, Class<?> type) {
        RelationalDescriptor descriptor = new RelationalDescriptor();
        descriptor.setJavaClass(type);
        session.getProject().addDescriptor(descriptor);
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

    private static void sendCommand(DatabaseSessionImpl session, Command command) {
        byte[] bytes = (byte[]) JavaSerializer.instance.serialize(command, session);
        new RemoteCommandManager(session).processCommandFromRemoteConnection(bytes);
    }

    private static void rejectedCommand(DatabaseSessionImpl session, Command command) {
        rejected(() -> sendCommand(session, command));
    }

    private static DirectMapMapping mapWithKey(DatabaseSessionImpl session, Class<?> keyClass, Class<?> valueClass) {
        RelationalDescriptor descriptor = new RelationalDescriptor();
        descriptor.setJavaClass(FilterTypes.MapOwner.class);
        DirectMapMapping mapping = new DirectMapMapping();
        mapping.setAttributeName("values");
        mapping.setDescriptor(descriptor);
        mapping.setReferenceTableName("OWNER_VALUES");
        mapping.setDirectFieldName("OWNER_VALUES.VAL");
        mapping.setDirectKeyFieldName("OWNER_VALUES.KEY_FIELD");
        mapping.addReferenceKeyFieldName("OWNER_VALUES.ID", "OWNER.ID");
        mapping.setReferenceClass(HashMap.class);
        mapping.setUsesIndirection(false);
        mapping.useMapClass(HashMap.class);
        mapping.setKeyClass(keyClass);
        mapping.setValueClass(valueClass);
        descriptor.addMapping(mapping);
        session.getProject().addDescriptor(descriptor);
        return mapping;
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

    /**
     * Allowed by the EclipseLink package prefix so its readObject runs.
     * The nested value is not, and must still be rejected.
     */
    private static final class NestedRemoteDeserialize implements Serializable {
        private static final long serialVersionUID = 1L;
        private static boolean entered;

        private void readObject(ObjectInputStream in) throws IOException, ClassNotFoundException {
            entered = true;
            in.defaultReadObject();
            byte[] nested = (byte[]) JavaSerializer.instance.serialize(new Outside(), null);
            JavaSerializer.instance.deserialize(nested, null);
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
