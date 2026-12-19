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
import org.eclipse.persistence.sessions.coordination.RemoteCommandManager;
import org.eclipse.persistence.sessions.serializers.JavaSerializer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

import java.io.InvalidClassException;
import java.io.ObjectStreamClass;
import java.net.URL;
import java.net.URLClassLoader;
import java.sql.SQLException;
import java.util.HashMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
    void applicationCommandIsExecuted() {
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
    void remoteDatabaseErrorKeepsVendorCode() {
        DatabaseSessionImpl session = newSession();
        session.setSerializer(JavaSerializer.instance);
        Transporter transporter = new Transporter();
        transporter.setException(DatabaseException.sqlException(new FilterTypes.VendorSqlException()));
        transporter.prepare(session);
        transporter.expand(session);
        DatabaseException error = assertInstanceOf(DatabaseException.class, transporter.getException());
        assertEquals(111, error.getDatabaseErrorCode());
        assertInstanceOf(SQLException.class, error.getInternalException());
        assertEquals(SQLException.class, error.getInternalException().getClass());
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

    public static final class CountingSerializer extends JavaSerializer {
        boolean used;

        @Override
        public Object deserialize(Object bytes, Session session) {
            used = true;
            return super.deserialize(bytes, session);
        }
    }

}
