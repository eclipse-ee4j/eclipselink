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
//     Oracle - initial API and implementation from Oracle TopLink
package org.eclipse.persistence.internal.sessions.remote;

import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.queries.DatabaseQuery;
import org.eclipse.persistence.sessions.Session;
import org.eclipse.persistence.sessions.serializers.JavaSerializer;

import java.io.Serializable;
import java.util.Map;
import java.util.function.Supplier;

/**
 * As the name signifies the object is responsible for carrying read objects from the server to the client.
 * RMI/IIOP {@code processCommand} stays on the CORBA value encoding and installs the remote
 * filter before {@code read_value} so rejection happens during the initial graph read.
 * The other remote methods use a length-prefixed Java serialization frame.
 * A frame longer than {@link #MAX_REMOTE_FRAME_BYTES} is rejected before the buffer is allocated.
 * A class mapped by the read's session does not need
 * {@link org.eclipse.persistence.sessions.serializers.JavaSerializer#registerRemoteDataClass}
 * to appear in that frame. A sessionless read does not inherit every live project's classes.
 * The one million element limit on remote commands does not apply to a {@code byte[]} in this frame.
 */
public class Transporter implements Serializable {

    /**
     * Largest length prefix accepted before the byte array is allocated.
     * A CORBA value tag is a positive int near 2 GiB and must not be used as a length.
     */
    public static final int MAX_REMOTE_FRAME_BYTES = 64 * 1024 * 1024;

    /**
     * Default UID of this class before {@link #readRemote} and {@link #readRemoteValues}.
     * Those methods must not stop an older transporter from being read.
     */
    private static final long serialVersionUID = 4566077026610656584L;

    /** Object(s) read from the server */
    public Object object;

    // Changed to public to allow access to TransporterHolder and TransporterHepler in org.eclipse.persistence.sessions.remote.corba.orbix.
    public boolean wasOperationSuccessful;

    // Changed to public to allow access to TransporterHolder and TransporterHepler in org.eclipse.persistence.sessions.remote.corba.orbix.
    protected Map<Object, ObjectDescriptor> objectDescriptors;
    protected DatabaseQuery query;

    public Transporter() {
        this.wasOperationSuccessful = true;
    }

    public Transporter(Object object) {
        this();
        this.object = object;
    }

    /**
     *  Return the exception which this Transporter is holding.  An exception will only be returned when the
     *  operation that returned this transporter was not successful.
     *  @return java.lang.RuntimeException
     */
    public RuntimeException getException() {
        if (wasOperationSuccessful()) {
            return null;
        }
        return (RuntimeException)getObject();
    }

    /**
     * Serialize the object.
     */
    public void prepare(AbstractSession session) {
        if (session.getSerializer() != null) {
            this.object = org.eclipse.persistence.sessions.serializers.JavaSerializer.serializeRemote(
                    session.getSerializer(), this.object, session);
        }
    }

    /**
     * Deserialize the object.
     */
    public void expand(AbstractSession session) {
        if (session.getSerializer() != null) {
            this.object = org.eclipse.persistence.sessions.serializers.JavaSerializer.deserializeRemote(
                    session.getSerializer(), this.object, session);
        }
    }

    /**
     * Copy a transporter through the remote serializer.
     * Driver exceptions are rewritten. An unregistered class is rejected.
     * A null argument returns null.
     * Used on the write path before CORBA {@code write_value}.
     */
    public static Transporter filterRemote(Transporter value) {
        if (value == null) {
            return null;
        }
        byte[] bytes = (byte[]) JavaSerializer.serializeRemote(JavaSerializer.instance, value, null);
        return (Transporter) JavaSerializer.deserializeRemote(JavaSerializer.instance, bytes, null);
    }

    /**
     * Read a transporter from CORBA {@code read_value}.
     * The remote filter is installed before {@code read} runs so rejection
     * happens during the initial graph construction, not after {@code readObject}.
     */
    public static Transporter readValueRemote(Supplier<Transporter> read) {
        return JavaSerializer.withRemoteFilter(read);
    }

    /**
     * Read a transporter from CORBA {@code read_value} with a session for mapped classes.
     */
    public static Transporter readValueRemote(Session session, Supplier<Transporter> read) {
        return JavaSerializer.withRemoteFilter(session, read);
    }

    /**
     * Read an RMI/IIOP transporter graph.
     * Filtering does not wait for a session serializer.
     */
    public static Transporter readRemote(byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            return null;
        }
        return (Transporter) JavaSerializer.deserializeRemote(JavaSerializer.instance, bytes, null);
    }

    /**
     * Read Sun CORBA values written as three objects: payload, descriptors, query.
     */
    @SuppressWarnings("unchecked")
    public static Transporter readRemoteValues(byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            return null;
        }
        Object[] parts = JavaSerializer.deserializeRemote(JavaSerializer.instance, bytes, null, 3);
        Transporter value = new Transporter();
        value.object = parts[0];
        value.setObjectDescriptors((Map<Object, ObjectDescriptor>) parts[1]);
        value.setQuery((DatabaseQuery) parts[2]);
        return value;
    }

    /**
     * Returns the read object(s) from the server side.
     */
    public Object getObject() {
        return object;
    }

    /**
     * Returns a hashtable of object descriptors.
     */
    public Map<Object, ObjectDescriptor> getObjectDescriptors() {
        return objectDescriptors;
    }

    /**
     *  Return the query associated with this transporter.
     *  @return org.eclipse.persistence.queries.DatabaseQuery
     */
    public DatabaseQuery getQuery() {
        return query;
    }

    /**
     *  Set the exception associated with this Transporter
     */
    public void setException(RuntimeException exception) {
        setObject(exception);
        setWasOperationSuccessful(false);
    }

    /**
     * Set the read object(s) from the server side.
     */
    public void setObject(Object object) {
        this.object = object;
    }

    /**
     * Get object to object descriptor
     */
    public void setObjectDescriptors(Map<Object, ObjectDescriptor> objectDescriptors) {
        this.objectDescriptors = objectDescriptors;
    }

    /**
     *  Set the query associated with this transporter
     */
    public void setQuery(DatabaseQuery query) {
        this.query = query;
    }

    /**
     *  Set whether the operation which caused this transporter to be returned was successful.
     */
    public void setWasOperationSuccessful(boolean wasOperationSuccessful) {
        this.wasOperationSuccessful = wasOperationSuccessful;
    }

    @Override
    public String toString() {
        return getClass().getSimpleName() + "(" + getObject() + ")";
    }

    /**
     *  Return whether the operation which caused this transporter to be returned was successful.
     *  @return boolean
     */
    public boolean wasOperationSuccessful() {
        return wasOperationSuccessful;
    }
}
