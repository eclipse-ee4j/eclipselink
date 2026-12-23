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
package org.eclipse.persistence.sessions.serializers.kryo;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.Serial;
import java.lang.ref.WeakReference;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.eclipse.persistence.exceptions.ValidationException;
import org.eclipse.persistence.internal.sessions.UnitOfWorkChangeSet;
import org.eclipse.persistence.internal.sessions.coordination.ConnectToHostCommand;
import org.eclipse.persistence.sessions.Session;
import org.eclipse.persistence.sessions.coordination.MergeChangeSetCommand;
import org.eclipse.persistence.sessions.coordination.ServiceId;
import org.eclipse.persistence.sessions.serializers.AbstractSerializer;

/**
 * Uses Kryo to serialize the object.
 * <p>
 * Registration is required. An unregistered class is rejected while writing
 * and while reading, including a class name stored by a permissive Kryo.
 * Trusted classes are kept on one list and copied onto every thread-local
 * Kryo with the same id. There is not a separate command list: a class on
 * the list can be written as a value. {@link #initialize(Class, String, Session)}
 * registers a mapped class. Cache coordination passes {@link UnitOfWorkChangeSet},
 * which registers the command types that a remote command manager writes.
 * A non-null change set still contains nested classes; register those explicitly.
 *
 * @author James Sutherland
 */
public class KryoSerializer extends AbstractSerializer {

    @Serial
    private static final long serialVersionUID = 6538902324232789378L;

    /**
     * Kryo 4 assigns 0 through 9 to primitives, their wrappers, String, and void.
     * Ids chosen here start above that range and stay fixed for a class.
     * Do not insert into {@link #CACHE_COORDINATION_TYPES}: stored bytes use these ids.
     */
    public static final int FIRST_REGISTRATION_ID = 10;

    /**
     * {@code RemoteCommandManager} initializes this serializer with
     * {@link UnitOfWorkChangeSet}, then writes a command. Append a new command
     * type at the end so ids already written stay the same.
     */
    private static final Class<?>[] CACHE_COORDINATION_TYPES = {
        ServiceId.class,
        MergeChangeSetCommand.class,
        ConnectToHostCommand.class
    };

    /** Kryo is not thread safe, so need thread local. */
    transient ThreadLocal<Object> kryo;
    transient Constructor<?> kryoConstructor;
    transient Constructor<?> outputConstructor;
    transient Constructor<?> inputConstructor;
    transient Method writeMethod;
    transient Method readMethod;
    transient Method setRegistrationRequiredMethod;
    transient Method registerMethod;
    transient Method registrationIdMethod;
    transient Method registrationTypeMethod;
    transient Method getRegistrationByIdMethod;
    transient Method inputCloseMethod;
    transient Method outputCloseMethod;

    /** One registration list. The id does not come from a single Kryo instance. */
    private final Map<Class<?>, Integer> registrations = new LinkedHashMap<>();
    private final Object registrationLock = new Object();
    private int nextRegistrationId = FIRST_REGISTRATION_ID;
    private transient List<WeakReference<Object>> kryoInstances;

    /**
     * Default constructor.
     */
    public KryoSerializer() {
        try {
            Class<?> kryoClass = Class.forName("com.esotericsoftware.kryo.Kryo");
            this.kryoConstructor = kryoClass.getConstructor();
            Class<?> inputClass = Class.forName("com.esotericsoftware.kryo.io.Input");
            this.inputConstructor = inputClass.getConstructor(InputStream.class);
            Class<?> outputClass = Class.forName("com.esotericsoftware.kryo.io.Output");
            this.outputConstructor = outputClass.getConstructor(OutputStream.class);
            this.writeMethod = kryoClass.getMethod("writeClassAndObject", outputClass, Object.class);
            this.readMethod = kryoClass.getMethod("readClassAndObject", inputClass);
            this.setRegistrationRequiredMethod = kryoClass.getMethod("setRegistrationRequired", boolean.class);
            this.registerMethod = kryoClass.getMethod("register", Class.class, int.class);
            this.getRegistrationByIdMethod = kryoClass.getMethod("getRegistration", int.class);
            Class<?> registrationClass = Class.forName("com.esotericsoftware.kryo.Registration");
            this.registrationIdMethod = registrationClass.getMethod("getId");
            this.registrationTypeMethod = registrationClass.getMethod("getType");
            this.inputCloseMethod = inputClass.getMethod("close");
            this.outputCloseMethod = outputClass.getMethod("close");
            this.kryo = new ThreadLocal<>();
        } catch (Exception exception) {
            throw ValidationException.reflectiveExceptionWhileCreatingClassInstance("com.esotericsoftware.kryo.Kryo", exception);
        }
    }

    @Override
    public Class<?> getType() {
        return byte[].class;
    }

    /**
     * Register {@code type} with the next stable id on every thread-local Kryo.
     * Registering a class that is already on the list does not change its id.
     *
     * @param type trusted application or cache-coordination class
     */
    public void register(Class<?> type) {
        if (type == null) {
            throw new IllegalArgumentException("type cannot be null.");
        }
        synchronized (this.registrationLock) {
            if (this.registrations.containsKey(type)) {
                return;
            }
            remember(type, this.nextRegistrationId);
        }
    }

    /**
     * Register {@code type} with {@code id} on every thread-local Kryo.
     * The same class and id can be registered again. A different id for that
     * class, or the same id for another class, is rejected. Kryo keeps the
     * first id when {@code register(Class, int)} is called again, so this
     * method rejects the conflict instead of leaving threads on different ids.
     *
     * @param type trusted application or cache-coordination class
     * @param id stable registration id, {@code >= 0}
     */
    public void register(Class<?> type, int id) {
        if (type == null) {
            throw new IllegalArgumentException("type cannot be null.");
        }
        if (id < 0) {
            throw new IllegalArgumentException("id must be >= 0: " + id);
        }
        synchronized (this.registrationLock) {
            Integer existing = this.registrations.get(type);
            if (existing != null) {
                if (existing.intValue() == id) {
                    return;
                }
                throw new IllegalArgumentException("Class is already registered with id " + existing + ": " + type.getName());
            }
            for (Map.Entry<Class<?>, Integer> entry : this.registrations.entrySet()) {
                if (entry.getValue().intValue() == id) {
                    throw new IllegalArgumentException("Registration id " + id + " is already used by " + entry.getKey().getName());
                }
            }
            ensureKryo();
            remember(type, id);
        }
    }

    /**
     * Register the mapped class, or the cache-coordination commands when
     * {@code serializeClass} is {@link UnitOfWorkChangeSet}.
     */
    @Override
    public void initialize(Class<?> serializeClass, String serializePackage, Session session) {
        super.initialize(serializeClass, serializePackage, session);
        if (serializeClass == null) {
            return;
        }
        if (serializeClass == UnitOfWorkChangeSet.class) {
            for (Class<?> type : CACHE_COORDINATION_TYPES) {
                register(type);
            }
            return;
        }
        register(serializeClass);
    }

    /**
     * Return an instance of {@code com.esotericsoftware.kryo.Kryo}.
     * Registration is required, and every class on this serializer's list is
     * registered with the same id used on the other threads.
     *
     * @return the instance of {@code com.esotericsoftware.kryo.Kryo}
     */
    public Object getKryo() {
        Object value = this.kryo.get();
        if (value != null) {
            return value;
        }
        synchronized (this.registrationLock) {
            return ensureKryo();
        }
    }

    @Override
    public Object serialize(Object object, Session session) {
        try {
            ByteArrayOutputStream stream = new ByteArrayOutputStream();
            Object output = this.outputConstructor.newInstance(stream);
            this.writeMethod.invoke(getKryo(), output, object);
            this.outputCloseMethod.invoke(output);
            return stream.toByteArray();
        } catch (Exception exception) {
            throw new RuntimeException(exception);
        }
    }

    @Override
    public Object deserialize(Object bytes, Session session) {
        try {
            ByteArrayInputStream stream = new ByteArrayInputStream((byte[])bytes);
            Object input = this.inputConstructor.newInstance(stream);
            Object result = this.readMethod.invoke(getKryo(), input);
            this.inputCloseMethod.invoke(input);
            return result;
        } catch (Exception exception) {
            throw new RuntimeException(exception);
        }
    }

    @Override
    public String toString() {
        return getClass().getSimpleName();
    }

    /** Caller holds {@link #registrationLock}. */
    private Object ensureKryo() {
        Object value = this.kryo.get();
        if (value != null) {
            return value;
        }
        value = newKryo();
        kryoInstances().add(new WeakReference<>(value));
        this.kryo.set(value);
        return value;
    }

    private Object newKryo() {
        Object value;
        try {
            value = this.kryoConstructor.newInstance();
            this.setRegistrationRequiredMethod.invoke(value, Boolean.TRUE);
        } catch (Exception exception) {
            throw ValidationException.reflectiveExceptionWhileCreatingClassInstance("com.esotericsoftware.kryo.Kryo", exception);
        }
        for (Map.Entry<Class<?>, Integer> entry : this.registrations.entrySet()) {
            registerOn(value, entry.getKey(), entry.getValue());
        }
        return value;
    }

    /** Caller holds {@link #registrationLock}. */
    private void remember(Class<?> type, int id) {
        List<Object> live = new ArrayList<>();
        Iterator<WeakReference<Object>> instances = kryoInstances().iterator();
        while (instances.hasNext()) {
            Object kryo = instances.next().get();
            if (kryo == null) {
                instances.remove();
                continue;
            }
            assertIdAvailable(kryo, type, id);
            live.add(kryo);
        }
        this.registrations.put(type, id);
        if (this.nextRegistrationId <= id) {
            this.nextRegistrationId = id + 1;
        }
        for (Object kryo : live) {
            registerOn(kryo, type, id);
        }
    }

    private void registerOn(Object kryo, Class<?> type, int id) {
        try {
            assertIdAvailable(kryo, type, id);
            Object registration = this.registerMethod.invoke(kryo, type, id);
            int actual = (Integer) this.registrationIdMethod.invoke(registration);
            if (actual != id) {
                throw new IllegalArgumentException("Class is already registered with id " + actual + ": " + type.getName());
            }
        } catch (IllegalArgumentException exception) {
            throw exception;
        } catch (InvocationTargetException exception) {
            Throwable cause = exception.getCause();
            if (cause instanceof RuntimeException runtime) {
                throw runtime;
            }
            throw new RuntimeException(exception);
        } catch (Exception exception) {
            throw new RuntimeException(exception);
        }
    }

    private void assertIdAvailable(Object kryo, Class<?> type, int id) {
        try {
            Object existing = this.getRegistrationByIdMethod.invoke(kryo, id);
            if (existing == null) {
                return;
            }
            Class<?> existingType = (Class<?>) this.registrationTypeMethod.invoke(existing);
            if (existingType != type) {
                throw new IllegalArgumentException("Registration id " + id + " is already used by " + existingType.getName());
            }
        } catch (IllegalArgumentException exception) {
            throw exception;
        } catch (InvocationTargetException exception) {
            Throwable cause = exception.getCause();
            if (cause instanceof RuntimeException runtime) {
                throw runtime;
            }
            throw new RuntimeException(exception);
        } catch (Exception exception) {
            throw new RuntimeException(exception);
        }
    }

    private List<WeakReference<Object>> kryoInstances() {
        if (this.kryoInstances == null) {
            this.kryoInstances = new ArrayList<>();
        }
        return this.kryoInstances;
    }
}
