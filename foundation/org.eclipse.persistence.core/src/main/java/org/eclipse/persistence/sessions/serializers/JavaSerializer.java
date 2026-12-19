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

    @Override
    public Object serialize(Object object, Session session) {
        ByteArrayOutputStream byteOut = new ByteArrayOutputStream();
        try {
            ObjectOutputStream objectOut = new ObjectOutputStream(byteOut);
            objectOut.writeObject(object);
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
        return deserialize(bytes, session, remoteFilter.get());
    }

    /**
     * Deserialize bytes from a remote command or remote session.
     * Java serialization is filtered. Other serializers are unchanged.
     * The call goes through {@link Serializer#deserialize(Object, Session)} so an
     * existing override is not skipped.
     */
    public static Object deserializeRemote(Serializer serializer, Object bytes, Session session) {
        if (serializer instanceof JavaSerializer) {
            ObjectInputFilter previous = remoteFilter.get();
            remoteFilter.set(EclipseLinkSerialFilter.create(session));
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
}
