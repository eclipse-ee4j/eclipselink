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
package org.eclipse.persistence.internal.indirection;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.ObjectStreamClass;
import java.io.ObjectStreamField;
import java.rmi.server.ObjID;
import java.util.Arrays;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.eclipse.persistence.indirection.ValueHolder;
import org.eclipse.persistence.indirection.ValueHolderInterface;
import org.eclipse.persistence.internal.sessions.UnitOfWorkImpl;
import org.eclipse.persistence.internal.sessions.remote.RemoteUnitOfWork;
import org.eclipse.persistence.internal.sessions.remote.RemoteValueHolder;
import org.eclipse.persistence.mappings.OneToManyMapping;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/** Serializes value holders of a unit of work, with and without the values that only a remote unit of work needs. */
public class UnitOfWorkValueHolderSerializationTest {

    /** The names and types are the serialized form, so other builds with the same serialVersionUID can read it. */
    @Test
    public void serializedFormIsStable() {
        Map<String, Class<?>> fields = Arrays.stream(ObjectStreamClass.lookup(UnitOfWorkValueHolder.class).getFields())
                .collect(Collectors.toMap(ObjectStreamField::getName, (Function<ObjectStreamField, Class<?>>) ObjectStreamField::getType));

        assertEquals(Map.of("backupValueHolder", ValueHolderInterface.class, "remoteUnitOfWork", UnitOfWorkImpl.class,
                "sourceObject", Object.class, "sourceAttributeName", String.class, "wrappedValueHolderRemoteID", ObjID.class), fields);
    }

    @Test
    public void holderOfALocalUnitOfWorkKeepsItsBackup() throws Exception {
        UnitOfWorkValueHolder<Object> holder = holder();
        holder.setBackupValueHolder(new ValueHolder<>("backup"));
        assertEquals("children", holder.getSourceAttributeName());

        UnitOfWorkValueHolder<Object> copy = copy(holder);

        assertEquals("backup", copy.getBackupValueHolder().getValue());
        assertEquals("children", copy.getSourceAttributeName());
        assertEquals("children", copy(copy).getSourceAttributeName());
        assertNull(copy.getRemoteUnitOfWork());
        assertNull(copy.getSourceObject());
        assertNull(copy.getWrappedValueHolderRemoteID());
    }

    @Test
    public void holderOfARemoteUnitOfWorkKeepsItsSource() throws Exception {
        ObjID id = new ObjID();
        UnitOfWorkValueHolder<Object> holder = new UnitOfWorkQueryValueHolder<>(new RemoteValueHolder<>(id), "source", mapping(), new RemoteUnitOfWork());

        UnitOfWorkValueHolder<Object> copy = copy(holder);

        assertNotNull(copy.getRemoteUnitOfWork());
        assertEquals("source", copy.getSourceObject());
        assertEquals("children", copy.getSourceAttributeName());
        assertEquals(id, copy.getWrappedValueHolderRemoteID());
    }

    private static UnitOfWorkValueHolder<Object> holder() {
        return new UnitOfWorkQueryValueHolder<>(new ValueHolder<>(), "source", mapping(), new UnitOfWorkImpl());
    }

    private static OneToManyMapping mapping() {
        OneToManyMapping mapping = new OneToManyMapping();
        mapping.setAttributeName("children");
        return mapping;
    }

    @SuppressWarnings("unchecked")
    private static UnitOfWorkValueHolder<Object> copy(UnitOfWorkValueHolder<Object> holder) throws IOException, ClassNotFoundException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ObjectOutputStream out = new ObjectOutputStream(bytes)) {
            out.writeObject(holder);
        }
        try (ObjectInputStream in = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
            return (UnitOfWorkValueHolder<Object>) in.readObject();
        }
    }
}
