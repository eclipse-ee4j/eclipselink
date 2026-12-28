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

import example.remote.RemotePayload;
import example.remote.VendorSql;
import example.remote.FailureBox;
import example.remote.RegisteredFailure;
import org.eclipse.persistence.internal.sessions.remote.ObjectDescriptor;
import org.eclipse.persistence.internal.sessions.remote.RemoveServerSideRemoteValueHolderCommand;
import org.eclipse.persistence.internal.sessions.remote.Transporter;
import org.eclipse.persistence.sessions.serializers.JavaSerializer;
import org.eclipse.persistence.queries.DataReadQuery;
import org.eclipse.persistence.sessions.remote.corba.sun.TransporterHelper;
import org.eclipse.persistence.sessions.remote.rmi.iiop._RMIRemoteSessionControllerDispatcher_Tie;
import org.eclipse.persistence.sessions.remote.rmi.iiop._RMIRemoteSessionController_Stub;
import org.junit.Test;
import org.omg.CORBA.Context;
import org.omg.CORBA.ContextList;
import org.omg.CORBA.ExceptionList;
import org.omg.CORBA.MARSHAL;
import org.omg.CORBA.NVList;
import org.omg.CORBA.NamedValue;
import org.omg.CORBA.ORB;
import org.omg.CORBA.Request;
import org.omg.CORBA.portable.Delegate;
import org.omg.CORBA.portable.InputStream;
import org.omg.CORBA.portable.OutputStream;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InvalidClassException;
import java.io.ObjectOutputStream;
import java.rmi.server.ObjID;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Drives the length-prefixed readers on the stub, tie, and Sun helper.
 * Core tests cannot depend on this module.
 * processCommand writes a CORBA value. {@link #processCommandFraming()} checks that
 * the stub's first word matches ORB {@code write_value} of the same transporter.
 */
public class RemoteTransporterFilterTest {

    @Test
    public void sunAndIiopReadALoginWithoutTheCachedDriver() throws Exception {
        Transporter reply = RemoteLoginDriverCacheTest.exportedLogin();
        ByteCapture sunOut = new ByteCapture();
        TransporterHelper.write(sunOut, reply);
        assertLogin(TransporterHelper.read(sunOut.create_input_stream()).getObject());

        ByteCapture tieOut = new ByteCapture();
        _RMIRemoteSessionControllerDispatcher_Tie.writeTransporter(reply, tieOut);
        assertLogin(_RMIRemoteSessionControllerDispatcher_Tie.readTransporter(tieOut.create_input_stream()).getObject());

        ByteCapture stubOut = new ByteCapture();
        _RMIRemoteSessionController_Stub.writeTransporter(reply, stubOut);
        assertLogin(_RMIRemoteSessionController_Stub.readTransporter(stubOut.create_input_stream()).getObject());
    }

    @Test
    public void serverLoginWithCachedDriverIsRejected() throws Exception {
        Transporter live = new Transporter(RemoteLoginDriverCacheTest.serverLogin());
        ByteCapture sunOut = new ByteCapture();
        TransporterHelper.write(sunOut, live);
        assertRejected(() -> TransporterHelper.read(sunOut.create_input_stream()));
        ByteCapture iiopOut = new ByteCapture();
        _RMIRemoteSessionControllerDispatcher_Tie.writeTransporter(live, iiopOut);
        assertRejected(() -> _RMIRemoteSessionController_Stub.readTransporter(iiopOut.create_input_stream()));
    }

    private static void assertLogin(Object value) throws Exception {
        assertTrue(value instanceof org.eclipse.persistence.sessions.DatabaseLogin);
        org.eclipse.persistence.sessions.DatabaseLogin login = (org.eclipse.persistence.sessions.DatabaseLogin) value;
        assertEquals("org.h2.Driver", login.getDriverClassName());
        assertTrue(login.getDatasourcePlatform() instanceof org.eclipse.persistence.platform.database.H2Platform);
        java.lang.reflect.Field driverClass = org.eclipse.persistence.sessions.DefaultConnector.class.getDeclaredField("driverClass");
        driverClass.setAccessible(true);
        assertNull(driverClass.get(login.getConnector()));
        java.lang.reflect.Field driver = org.eclipse.persistence.sessions.DefaultConnector.class.getDeclaredField("driver");
        driver.setAccessible(true);
        assertNull(driver.get(login.getConnector()));
    }

    @Test
    public void stubRejectsUnregisteredClass() {
        assertRejected(() -> _RMIRemoteSessionController_Stub.readTransporter(stream(iiopBytes(new RemotePayload()), true)));
    }

    @Test
    public void tieRejectsUnregisteredClass() {
        assertRejected(() -> _RMIRemoteSessionControllerDispatcher_Tie.readTransporter(stream(iiopBytes(new RemotePayload()), true)));
    }

    @Test
    public void helperRejectsUnregisteredObjectDescriptorAndQuery() {
        assertRejected(() -> TransporterHelper.read(stream(sunBytes(new RemotePayload(), descriptors("row"), query(null)), true)));
        assertRejected(() -> TransporterHelper.read(stream(sunBytes("ok", descriptors(new RemotePayload()), query(null)), true)));
        assertRejected(() -> TransporterHelper.read(stream(sunBytes("ok", descriptors("row"), query(new RemotePayload())), true)));
    }

    @Test
    public void readersKeepPlatformPayload() {
        Transporter stub = _RMIRemoteSessionController_Stub.readTransporter(stream(iiopBytes("ok"), true));
        assertEquals("ok", stub.getObject());
        Transporter tie = _RMIRemoteSessionControllerDispatcher_Tie.readTransporter(stream(iiopBytes("ok"), true));
        assertEquals("ok", tie.getObject());

        Transporter helper = TransporterHelper.read(stream(sunBytes("ok", descriptors("row"), query(null)), false));
        assertEquals("ok", helper.getObject());
        assertEquals("row", helper.getObjectDescriptors().get("key").getObject());
        assertTrue(helper.getQuery() instanceof DataReadQuery);
        assertFalse(helper.wasOperationSuccessful);
    }

    @Test
    public void negativeLengthDoesNotReadOctets() {
        ByteLengthStream stubIn = stream(new byte[0], true);
        stubIn.length = -1;
        try {
            _RMIRemoteSessionController_Stub.readTransporter(stubIn);
            fail("expected MARSHAL");
        } catch (MARSHAL expected) {
            assertFalse(stubIn.octetsRead);
        }

        ByteLengthStream tieIn = stream(new byte[0], true);
        tieIn.length = -1;
        try {
            _RMIRemoteSessionControllerDispatcher_Tie.readTransporter(tieIn);
            fail("expected MARSHAL");
        } catch (MARSHAL expected) {
            assertFalse(tieIn.octetsRead);
        }

        ByteLengthStream helperIn = stream(new byte[0], true);
        helperIn.length = -1;
        try {
            TransporterHelper.read(helperIn);
            fail("expected MARSHAL");
        } catch (MARSHAL expected) {
            assertFalse(helperIn.octetsRead);
        }
    }

    @Test
    public void hostileValueTagDoesNotReadOctets() {
        // CORBA value tag 0x7fffff02 is a positive length near 2 GiB.
        ByteLengthStream stubIn = stream(new byte[0], true);
        stubIn.length = 0x7fffff02;
        try {
            _RMIRemoteSessionController_Stub.readTransporter(stubIn);
            fail("expected MARSHAL");
        } catch (MARSHAL expected) {
            assertFalse(stubIn.octetsRead);
        }

        ByteLengthStream tieIn = stream(new byte[0], true);
        tieIn.length = 0x7fffff02;
        try {
            _RMIRemoteSessionControllerDispatcher_Tie.readTransporter(tieIn);
            fail("expected MARSHAL");
        } catch (MARSHAL expected) {
            assertFalse(tieIn.octetsRead);
        }

        ByteLengthStream helperIn = stream(new byte[0], true);
        helperIn.length = 0x7fffff02;
        try {
            TransporterHelper.read(helperIn);
            fail("expected MARSHAL");
        } catch (MARSHAL expected) {
            assertFalse(helperIn.octetsRead);
        }
    }

    @Test
    public void registeredFailureKeepsItsType() {
        JavaSerializer.registerRemoteDataClass(RegisteredFailure.class);
        JavaSerializer.registerRemoteDataClass(FailureBox.class);

        Transporter failure = new Transporter();
        failure.setException(new RegisteredFailure("invoice already closed"));
        ByteCapture stubOut = new ByteCapture();
        _RMIRemoteSessionController_Stub.writeTransporter(failure, stubOut);
        assertSameFailure(_RMIRemoteSessionController_Stub.readTransporter(stubOut.create_input_stream()).getObject());

        ByteCapture tieOut = new ByteCapture();
        _RMIRemoteSessionControllerDispatcher_Tie.writeTransporter(failure, tieOut);
        assertSameFailure(_RMIRemoteSessionControllerDispatcher_Tie.readTransporter(tieOut.create_input_stream()).getObject());

        FailureBox box = new FailureBox();
        box.failure = new RegisteredFailure("invoice already closed");
        Transporter boxed = new Transporter(box);
        boxed.setObjectDescriptors(descriptors("row"));
        boxed.setQuery(query(null));
        boxed.wasOperationSuccessful = false;
        ByteCapture sunOut = new ByteCapture();
        TransporterHelper.write(sunOut, boxed);
        Transporter sunRead = TransporterHelper.read(sunOut.create_input_stream());
        FailureBox read = (FailureBox) sunRead.getObject();
        assertEquals(RegisteredFailure.class, read.failure.getClass());
        assertEquals("invoice already closed", read.failure.getMessage());
        assertEquals("row", sunRead.getObjectDescriptors().get("key").getObject());
        assertFalse(sunRead.wasOperationSuccessful);
    }

    @Test
    public void emptyBytesReturnNull() {
        assertNull(_RMIRemoteSessionController_Stub.readTransporter(stream(new byte[0], true)));
        assertNull(TransporterHelper.read(stream(new byte[0], true)));
    }

    @Test
    public void processCommandFraming() {
        RemoveServerSideRemoteValueHolderCommand command = new RemoveServerSideRemoteValueHolderCommand(new ObjID(123));
        Transporter request = new Transporter(command);
        // ORB.init() returns a singleton. Destroying it is denied and is not part of the frame check.
        ORB orb = ORB.init();
        org.omg.CORBA_2_3.portable.OutputStream old =
                (org.omg.CORBA_2_3.portable.OutputStream) orb.create_output_stream();
        old.write_value(request, Transporter.class);
        ValueHeader expected = new ValueHeader(old.create_input_stream());

        _RMIRemoteSessionController_Stub stub = new _RMIRemoteSessionController_Stub();
        Capture capture = new Capture();
        stub._set_delegate(capture);
        assertThrows(Sent.class, () -> stub.processCommand(request));
        assertEquals("The same operation changed its message format", expected.tag, capture.tag);
        assertEquals("The same operation changed its repository id", expected.repositoryId, capture.repositoryId);
        assertTrue(capture.repositoryId.contains("Transporter"));
    }

    @Test
    public void writersRewriteVendorSqlException() {
        Transporter iiop = new Transporter(new VendorSql());
        ByteCapture stubOut = new ByteCapture();
        _RMIRemoteSessionController_Stub.writeTransporter(iiop, stubOut);
        assertVendorRewritten(_RMIRemoteSessionController_Stub.readTransporter(stubOut.create_input_stream()).getObject());

        ByteCapture tieOut = new ByteCapture();
        _RMIRemoteSessionControllerDispatcher_Tie.writeTransporter(iiop, tieOut);
        assertVendorRewritten(_RMIRemoteSessionControllerDispatcher_Tie.readTransporter(tieOut.create_input_stream()).getObject());

        Transporter sun = new Transporter(new VendorSql());
        sun.setObjectDescriptors(descriptors("row"));
        sun.setQuery(query(null));
        sun.wasOperationSuccessful = false;
        ByteCapture sunOut = new ByteCapture();
        TransporterHelper.write(sunOut, sun);
        Transporter sunRead = TransporterHelper.read(sunOut.create_input_stream());
        assertVendorRewritten(sunRead.getObject());
        assertEquals("row", sunRead.getObjectDescriptors().get("key").getObject());
        assertFalse(sunRead.wasOperationSuccessful);
    }

    private static void assertSameFailure(Object value) {
        assertEquals(RegisteredFailure.class, value.getClass());
        assertEquals("invoice already closed", ((RegisteredFailure) value).getMessage());
    }

    private static void assertVendorRewritten(Object value) {
        assertTrue(value instanceof SQLException);
        assertEquals(SQLException.class, value.getClass());
        SQLException sql = (SQLException) value;
        assertEquals("vendor", sql.getMessage());
        assertEquals("42000", sql.getSQLState());
        assertEquals(9, sql.getErrorCode());
    }

    private static void assertRejected(Reader reader) {
        try {
            Object value = reader.read();
            fail("returned " + value);
        } catch (RuntimeException exception) {
            Throwable cause = exception;
            while (cause.getCause() != null && cause.getCause() != cause) {
                cause = cause.getCause();
            }
            assertTrue(cause instanceof InvalidClassException);
            assertTrue(String.valueOf(cause.getMessage()).contains("REJECTED"));
        }
    }

    private static Transporter transporter(Object payload) {
        Transporter transporter = new Transporter(payload);
        transporter.setObjectDescriptors(descriptors("row"));
        transporter.setQuery(query(null));
        return transporter;
    }

    private static byte[] iiopBytes(Object payload) {
        return write(transporter(payload));
    }

    private static byte[] sunBytes(Object payload, Map<Object, ObjectDescriptor> descriptors, DataReadQuery query) {
        return write(payload, descriptors, query);
    }

    private static Map<Object, ObjectDescriptor> descriptors(Object value) {
        ObjectDescriptor descriptor = new ObjectDescriptor();
        descriptor.setObject(value);
        Map<Object, ObjectDescriptor> descriptors = new HashMap<Object, ObjectDescriptor>();
        descriptors.put("key", descriptor);
        return descriptors;
    }

    private static DataReadQuery query(Object argument) {
        DataReadQuery query = new DataReadQuery();
        if (argument != null) {
            query.addArgumentValue(argument);
        }
        return query;
    }

    private static byte[] write(Object... values) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try {
            ObjectOutputStream out = new ObjectOutputStream(bytes);
            for (Object value : values) {
                out.writeObject(value);
            }
            out.flush();
        } catch (IOException exception) {
            throw new IllegalStateException(exception);
        }
        return bytes.toByteArray();
    }

    private static ByteLengthStream stream(byte[] payload, boolean success) {
        return new ByteLengthStream(payload, success);
    }

    private interface Reader {
        Object read();
    }

    /**
     * Only the length, octets, and trailing boolean are used by the readers.
     */
    private static final class ByteLengthStream extends InputStream {
        private final byte[] payload;
        private final boolean success;
        private int length;
        private boolean octetsRead;

        private ByteLengthStream(byte[] payload, boolean success) {
            this.payload = payload;
            this.success = success;
            this.length = payload.length;
        }

        @Override
        public int read_long() {
            return length;
        }

        @Override
        public int read_ulong() {
            return length;
        }

        @Override
        public void read_octet_array(byte[] value, int offset, int count) {
            octetsRead = true;
            System.arraycopy(payload, 0, value, offset, count);
        }

        @Override
        public boolean read_boolean() {
            return success;
        }

        @Override
        public char read_char() {
            throw unused();
        }

        @Override
        public char read_wchar() {
            throw unused();
        }

        @Override
        public byte read_octet() {
            throw unused();
        }

        @Override
        public short read_short() {
            throw unused();
        }

        @Override
        public short read_ushort() {
            throw unused();
        }

        @Override
        public long read_longlong() {
            throw unused();
        }

        @Override
        public long read_ulonglong() {
            throw unused();
        }

        @Override
        public float read_float() {
            throw unused();
        }

        @Override
        public double read_double() {
            throw unused();
        }

        @Override
        public String read_string() {
            throw unused();
        }

        @Override
        public String read_wstring() {
            throw unused();
        }

        @Override
        public void read_boolean_array(boolean[] value, int offset, int count) {
            throw unused();
        }

        @Override
        public void read_char_array(char[] value, int offset, int count) {
            throw unused();
        }

        @Override
        public void read_wchar_array(char[] value, int offset, int count) {
            throw unused();
        }

        @Override
        public void read_short_array(short[] value, int offset, int count) {
            throw unused();
        }

        @Override
        public void read_ushort_array(short[] value, int offset, int count) {
            throw unused();
        }

        @Override
        public void read_long_array(int[] value, int offset, int count) {
            throw unused();
        }

        @Override
        public void read_ulong_array(int[] value, int offset, int count) {
            throw unused();
        }

        @Override
        public void read_longlong_array(long[] value, int offset, int count) {
            throw unused();
        }

        @Override
        public void read_ulonglong_array(long[] value, int offset, int count) {
            throw unused();
        }

        @Override
        public void read_float_array(float[] value, int offset, int count) {
            throw unused();
        }

        @Override
        public void read_double_array(double[] value, int offset, int count) {
            throw unused();
        }

        @Override
        public org.omg.CORBA.Object read_Object() {
            throw unused();
        }

        @Override
        public org.omg.CORBA.TypeCode read_TypeCode() {
            throw unused();
        }

        @Override
        public org.omg.CORBA.Any read_any() {
            throw unused();
        }

        private static UnsupportedOperationException unused() {
            return new UnsupportedOperationException();
        }
    }

    /**
     * Records the length, octets, and boolean the writers emit.
     */
    private static final class ByteCapture extends OutputStream {
        private byte[] payload = new byte[0];
        private boolean success = true;

        @Override
        public InputStream create_input_stream() {
            return new ByteLengthStream(payload, success);
        }

        @Override
        public void write_long(int value) {
        }

        @Override
        public void write_ulong(int value) {
        }

        @Override
        public void write_octet_array(byte[] value, int offset, int count) {
            payload = new byte[count];
            System.arraycopy(value, offset, payload, 0, count);
        }

        @Override
        public void write_boolean(boolean value) {
            success = value;
        }

        @Override
        public void write_char(char value) {
            throw unused();
        }

        @Override
        public void write_wchar(char value) {
            throw unused();
        }

        @Override
        public void write_octet(byte value) {
            throw unused();
        }

        @Override
        public void write_short(short value) {
            throw unused();
        }

        @Override
        public void write_ushort(short value) {
            throw unused();
        }

        @Override
        public void write_longlong(long value) {
            throw unused();
        }

        @Override
        public void write_ulonglong(long value) {
            throw unused();
        }

        @Override
        public void write_float(float value) {
            throw unused();
        }

        @Override
        public void write_double(double value) {
            throw unused();
        }

        @Override
        public void write_string(String value) {
            throw unused();
        }

        @Override
        public void write_wstring(String value) {
            throw unused();
        }

        @Override
        public void write_boolean_array(boolean[] value, int offset, int count) {
            throw unused();
        }

        @Override
        public void write_char_array(char[] value, int offset, int count) {
            throw unused();
        }

        @Override
        public void write_wchar_array(char[] value, int offset, int count) {
            throw unused();
        }

        @Override
        public void write_short_array(short[] value, int offset, int count) {
            throw unused();
        }

        @Override
        public void write_ushort_array(short[] value, int offset, int count) {
            throw unused();
        }

        @Override
        public void write_long_array(int[] value, int offset, int count) {
            throw unused();
        }

        @Override
        public void write_ulong_array(int[] value, int offset, int count) {
            throw unused();
        }

        @Override
        public void write_longlong_array(long[] value, int offset, int count) {
            throw unused();
        }

        @Override
        public void write_ulonglong_array(long[] value, int offset, int count) {
            throw unused();
        }

        @Override
        public void write_float_array(float[] value, int offset, int count) {
            throw unused();
        }

        @Override
        public void write_double_array(double[] value, int offset, int count) {
            throw unused();
        }

        @Override
        public void write_Object(org.omg.CORBA.Object value) {
            throw unused();
        }

        @Override
        public void write_TypeCode(org.omg.CORBA.TypeCode value) {
            throw unused();
        }

        @Override
        public void write_any(org.omg.CORBA.Any value) {
            throw unused();
        }

        private static UnsupportedOperationException unused() {
            return new UnsupportedOperationException();
        }
    }

    /**
     * The valuetype tag and the repository id written immediately after it.
     */
    private static final class ValueHeader {
        private final int tag;
        private final String repositoryId;

        private ValueHeader(InputStream in) {
            tag = in.read_ulong();
            repositoryId = in.read_string();
        }
    }

    private static final class Sent extends RuntimeException {
        private static final long serialVersionUID = 1L;
    }

    /**
     * Implements just the remote request path, without connecting to a listener.
     * The tag and the repository id are read. Neither is used as an array length.
     */
    private static final class Capture extends Delegate {
        private int tag;
        private String repositoryId;

        @Override
        public boolean is_local(org.omg.CORBA.Object self) {
            return false;
        }

        @Override
        public OutputStream request(org.omg.CORBA.Object self, String operation, boolean reply) {
            assertEquals("processCommand", operation);
            return ORB.init().create_output_stream();
        }

        @Override
        public InputStream invoke(org.omg.CORBA.Object self, OutputStream out) {
            ValueHeader header = new ValueHeader(out.create_input_stream());
            tag = header.tag;
            repositoryId = header.repositoryId;
            throw new Sent();
        }

        @Override
        public void releaseReply(org.omg.CORBA.Object self, InputStream input) {
        }

        @Override
        public org.omg.CORBA.Object get_interface_def(org.omg.CORBA.Object object) {
            throw new UnsupportedOperationException();
        }

        @Override
        public org.omg.CORBA.Object duplicate(org.omg.CORBA.Object object) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void release(org.omg.CORBA.Object object) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean is_a(org.omg.CORBA.Object object, String id) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean non_existent(org.omg.CORBA.Object object) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean is_equivalent(org.omg.CORBA.Object left, org.omg.CORBA.Object right) {
            throw new UnsupportedOperationException();
        }

        @Override
        public int hash(org.omg.CORBA.Object object, int maximum) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Request request(org.omg.CORBA.Object object, String operation) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Request create_request(org.omg.CORBA.Object object, Context context, String operation,
                NVList arguments, NamedValue result) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Request create_request(org.omg.CORBA.Object object, Context context, String operation,
                NVList arguments, NamedValue result, ExceptionList exceptions, ContextList contexts) {
            throw new UnsupportedOperationException();
        }
    }
}
