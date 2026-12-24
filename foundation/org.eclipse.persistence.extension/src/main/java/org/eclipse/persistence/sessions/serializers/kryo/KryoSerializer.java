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
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Vector;
import java.util.concurrent.TimeUnit;

import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.exceptions.ValidationException;
import org.eclipse.persistence.expressions.ExpressionBuilder;
import org.eclipse.persistence.expressions.ExpressionOperator;
import org.eclipse.persistence.internal.expressions.ConstantExpression;
import org.eclipse.persistence.internal.expressions.ForUpdateClause;
import org.eclipse.persistence.internal.expressions.FunctionExpression;
import org.eclipse.persistence.internal.expressions.LogicalExpression;
import org.eclipse.persistence.internal.expressions.ParameterExpression;
import org.eclipse.persistence.internal.expressions.QueryKeyExpression;
import org.eclipse.persistence.internal.expressions.RelationExpression;
import org.eclipse.persistence.internal.helper.DatabaseField;
import org.eclipse.persistence.internal.helper.DatabaseTable;
import org.eclipse.persistence.internal.identitymaps.CacheId;
import org.eclipse.persistence.internal.queries.ExpressionQueryMechanism;
import org.eclipse.persistence.internal.queries.ReportItem;
import org.eclipse.persistence.internal.queries.VectorContainerPolicy;
import org.eclipse.persistence.internal.sessions.AggregateChangeRecord;
import org.eclipse.persistence.internal.sessions.CollectionChangeRecord;
import org.eclipse.persistence.internal.sessions.DirectToFieldChangeRecord;
import org.eclipse.persistence.internal.sessions.ObjectChangeSet;
import org.eclipse.persistence.internal.sessions.ObjectReferenceChangeRecord;
import org.eclipse.persistence.internal.sessions.TransformationMappingChangeRecord;
import org.eclipse.persistence.internal.sessions.UnitOfWorkChangeSet;
import org.eclipse.persistence.internal.sessions.coordination.ConnectToHostCommand;
import org.eclipse.persistence.queries.ReadAllQuery;
import org.eclipse.persistence.queries.ReadObjectQuery;
import org.eclipse.persistence.queries.ReportQuery;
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
 * which registers the command and change-set types that a remote command manager
 * writes, including change records and the numbers and dates those records
 * carry. When {@code serializeClass} is null and a session is provided (remote
 * session setup), descriptor Java classes are registered in {@link Class#getName()}
 * order, after the query and expression types a remote session writes.
 * Classes are not taken from the input stream.
 * <p>
 * EclipseLink types use ids at and above {@link #FRAMEWORK_REGISTRATION_ID}.
 * {@link #register(Class)} and {@link #register(Class, int)} keep Kryo's first
 * application id, {@link #FIRST_REGISTRATION_ID}. Primitive arrays are registered
 * automatically on that framework range. Other nested application types inside a
 * mapped value are not. Register those with {@link #register(Class)} or
 * {@link #register(Class, int)} on the same serializer instance used by the
 * mapping or session. {@code @Convert(Convert.KRYO)} only registers the mapped
 * attribute type.
 * <p>
 * Each deserialize uses a fresh Kryo with the same registrations so class-name
 * resolution state cannot leak between independent inputs when registration is
 * required (Kryo {@code reset()} skips that state in that mode).
 *
 * @author James Sutherland
 */
public class KryoSerializer extends AbstractSerializer {

    /**
     * UID from master before trusted registration fields existed.
     * SerializedObjectConverter may persist this serializer.
     */
    @Serial
    private static final long serialVersionUID = 6538902324232789378L;

    /**
     * Kryo 4 assigns 0 through 9 to primitives, their wrappers, String, and void.
     * The next {@code register(Class)} on a raw Kryo returns this id.
     * Application {@link #register(Class)} and {@link #register(Class, int)} keep it.
     * Do not give it to an EclipseLink type.
     */
    public static final int FIRST_REGISTRATION_ID = 10;

    /**
     * First id used for EclipseLink types. Application registrations below this
     * value stay available, including an existing assignment of
     * {@link #FIRST_REGISTRATION_ID}. Append to the framework lists. Do not
     * insert, because stored bytes use these ids.
     */
    public static final int FRAMEWORK_REGISTRATION_ID = 1024;

    /**
     * Common nested types for mapped values. Registered on every serializer
     * before application or cache-coordination types so ids stay stable.
     */
    private static final Class<?>[] AUTO_REGISTERED_TYPES = {
        boolean[].class,
        byte[].class,
        char[].class,
        short[].class,
        int[].class,
        long[].class,
        float[].class,
        double[].class,
        ArrayList.class,
        HashMap.class,
        IdentityHashMap.class
    };

    /**
     * {@code RemoteCommandManager} initializes this serializer with
     * {@link UnitOfWorkChangeSet}, then writes a command. Append a new type
     * at the end so ids already written stay the same.
     */
    private static final Class<?>[] CACHE_COORDINATION_TYPES = {
        ServiceId.class,
        MergeChangeSetCommand.class,
        ConnectToHostCommand.class,
        UnitOfWorkChangeSet.class,
        ObjectChangeSet.class,
        DirectToFieldChangeRecord.class,
        CacheId.class,
        Object[].class,
        ObjectReferenceChangeRecord.class,
        CollectionChangeRecord.class,
        AggregateChangeRecord.class,
        TransformationMappingChangeRecord.class,
        BigDecimal.class,
        Timestamp.class,
        Date.class
    };

    /**
     * Types a remote session writes for a query and its result container.
     * These are not application classes. Append a new type at the end so ids
     * already written stay the same. Descriptor classes are registered after
     * this list, sorted by {@link Class#getName()}.
     */
    private static final Class<?>[] REMOTE_SESSION_TYPES = {
        ReadAllQuery.class,
        Vector.class,
        VectorContainerPolicy.class,
        Class.class,
        ReadAllQuery.Direction.class,
        TimeUnit.class,
        ReadObjectQuery.class,
        ReportQuery.class,
        ExpressionBuilder.class,
        ExpressionOperator.class,
        ConstantExpression.class,
        ForUpdateClause.class,
        FunctionExpression.class,
        QueryKeyExpression.class,
        RelationExpression.class,
        ExpressionQueryMechanism.class,
        ReportItem.class,
        String[].class,
        Object[].class,
        LogicalExpression.class,
        ParameterExpression.class,
        DatabaseField.class,
        DatabaseTable.class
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
    transient Method getRegistrationByClassMethod;
    transient Method inputCloseMethod;
    transient Method outputCloseMethod;

    /** One registration list. The id does not come from a single Kryo instance. */
    private Map<Class<?>, Integer> registrations;
    private transient Object registrationLock;
    private int nextRegistrationId = FIRST_REGISTRATION_ID;
    private int nextFrameworkRegistrationId = FRAMEWORK_REGISTRATION_ID;
    private transient List<WeakReference<Object>> kryoInstances;
    private transient boolean reflectiveInitialized;

    /**
     * Default constructor.
     */
    public KryoSerializer() {
        initReflectiveAccess();
        this.registrationLock = new Object();
        this.registrations = new LinkedHashMap<>();
        registerAutoTypes();
    }

    private void initReflectiveAccess() {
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
            this.getRegistrationByClassMethod = kryoClass.getMethod("getRegistration", Class.class);
            Class<?> registrationClass = Class.forName("com.esotericsoftware.kryo.Registration");
            this.registrationIdMethod = registrationClass.getMethod("getId");
            this.registrationTypeMethod = registrationClass.getMethod("getType");
            this.inputCloseMethod = inputClass.getMethod("close");
            this.outputCloseMethod = outputClass.getMethod("close");
            this.kryo = new ThreadLocal<>();
            this.reflectiveInitialized = true;
        } catch (Exception exception) {
            throw ValidationException.reflectiveExceptionWhileCreatingClassInstance("com.esotericsoftware.kryo.Kryo", exception);
        }
    }

    /** Ensure reflective Kryo access exists after Java deserialization. */
    private void ensureReflectiveAccess() {
        if (!this.reflectiveInitialized || this.kryoConstructor == null) {
            initReflectiveAccess();
        }
        if (this.registrationLock == null) {
            this.registrationLock = new Object();
        }
        if (this.registrations == null) {
            this.registrations = new LinkedHashMap<>();
            this.nextRegistrationId = FIRST_REGISTRATION_ID;
            this.nextFrameworkRegistrationId = FRAMEWORK_REGISTRATION_ID;
            registerAutoTypes();
        }
    }

    private Object registrationLock() {
        Object lock = this.registrationLock;
        if (lock == null) {
            ensureReflectiveAccess();
            lock = this.registrationLock;
        }
        return lock;
    }

    private void registerAutoTypes() {
        for (Class<?> type : AUTO_REGISTERED_TYPES) {
            registerFramework(type);
        }
    }

    /**
     * Register an EclipseLink type without consuming an application id.
     * Do not look the class up on Kryo first. Kryo 4 returns a placeholder
     * id of -1 for arrays and several JDK types, and a later
     * {@code register(Class, int)} then keeps that placeholder instead of
     * the requested id. Caller may already hold {@link #registrationLock}.
     * The lock is reentrant.
     */
    private void registerFramework(Class<?> type) {
        if (type == null) {
            return;
        }
        ensureReflectiveAccess();
        synchronized (registrationLock()) {
            if (this.registrations.containsKey(type)) {
                return;
            }
            Object kryoInstance = ensureKryo();
            int savedApplicationId = this.nextRegistrationId;
            int id = nextFreeFrameworkId(kryoInstance);
            remember(type, id);
            this.nextFrameworkRegistrationId = id + 1;
            if (savedApplicationId < FRAMEWORK_REGISTRATION_ID) {
                this.nextRegistrationId = savedApplicationId;
            }
        }
    }

    /** Caller holds {@link #registrationLock}. */
    private int nextFreeFrameworkId(Object kryoInstance) {
        if (this.nextFrameworkRegistrationId < FRAMEWORK_REGISTRATION_ID) {
            this.nextFrameworkRegistrationId = FRAMEWORK_REGISTRATION_ID;
        }
        int id = this.nextFrameworkRegistrationId;
        while (frameworkIdTaken(kryoInstance, id)) {
            id++;
        }
        return id;
    }

    /** Caller holds {@link #registrationLock}. */
    private boolean frameworkIdTaken(Object kryoInstance, int id) {
        for (Integer used : this.registrations.values()) {
            if (used.intValue() == id) {
                return true;
            }
        }
        try {
            Object existing = this.getRegistrationByIdMethod.invoke(kryoInstance, id);
            return existing != null;
        } catch (InvocationTargetException exception) {
            Throwable cause = exception.getCause();
            if (cause instanceof RuntimeException runtime) {
                throw runtime;
            }
            throw new RuntimeException(exception);
        } catch (RuntimeException exception) {
            throw exception;
        } catch (Exception exception) {
            throw new RuntimeException(exception);
        }
    }

    @Override
    public Class<?> getType() {
        return byte[].class;
    }

    /**
     * Register {@code type} with the next stable id on every thread-local Kryo.
     * Registering a class that is already on the list does not change its id.
     * A class Kryo already registered as a built-in (for example {@link String})
     * is left on that built-in id and is not given a new id.
     * <p>
     * Call this method or {@link #register(Class, int)}. Do not call
     * {@code register} on the Kryo from {@link #getKryo()}. That Kryo does not
     * update the shared id list, so another thread would not see the class.
     *
     * @param type trusted application or cache-coordination class
     */
    public void register(Class<?> type) {
        if (type == null) {
            throw new IllegalArgumentException("type cannot be null.");
        }
        ensureReflectiveAccess();
        synchronized (registrationLock()) {
            if (this.registrations.containsKey(type)) {
                return;
            }
            if (kryoHasRegistration(ensureKryo(), type) != null) {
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
     * Do not call {@code register} on {@link #getKryo()} instead of this
     * method. That does not update the shared id list.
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
        ensureReflectiveAccess();
        synchronized (registrationLock()) {
            Integer existing = this.registrations.get(type);
            if (existing != null) {
                if (existing.intValue() == id) {
                    return;
                }
                throw new IllegalArgumentException("Class is already registered with id " + existing + ": " + type.getName());
            }
            Integer kryoId = kryoHasRegistration(ensureKryo(), type);
            if (kryoId != null) {
                if (kryoId.intValue() == id) {
                    return;
                }
                throw new IllegalArgumentException("Class is already registered with id " + kryoId + ": " + type.getName());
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
     * Register the mapped class, the cache-coordination types when
     * {@code serializeClass} is {@link UnitOfWorkChangeSet}, or, when
     * {@code serializeClass} is null and {@code session} is set, the fixed
     * remote query types plus each descriptor Java class sorted by
     * {@link Class#getName()}.
     */
    @Override
    public void initialize(Class<?> serializeClass, String serializePackage, Session session) {
        super.initialize(serializeClass, serializePackage, session);
        ensureReflectiveAccess();
        if (serializeClass == null) {
            if (session != null) {
                registerSessionTypes(session);
            }
            return;
        }
        if (serializeClass == UnitOfWorkChangeSet.class) {
            for (Class<?> type : CACHE_COORDINATION_TYPES) {
                registerFramework(type);
            }
            return;
        }
        register(serializeClass);
    }

    /**
     * Trust each mapped Java class on the session for remote-session values.
     * Ids follow {@link Class#getName()} so two sessions with the same classes
     * agree even when the descriptor map iterates in different orders.
     * Also registers {@link #REMOTE_SESSION_TYPES}. Does not scan the
     * classpath, register classes found in an input stream, or register
     * nested application types beyond the descriptor Java class and the
     * automatic primitive-array set.
     */
    private void registerSessionTypes(Session session) {
        for (Class<?> type : REMOTE_SESSION_TYPES) {
            registerFramework(type);
        }
        Map<Class<?>, ClassDescriptor> descriptors = session.getDescriptors();
        if (descriptors == null || descriptors.isEmpty()) {
            return;
        }
        List<Class<?>> javaClasses = new ArrayList<>();
        for (ClassDescriptor descriptor : descriptors.values()) {
            if (descriptor == null) {
                continue;
            }
            Class<?> javaClass = descriptor.getJavaClass();
            if (javaClass != null) {
                javaClasses.add(javaClass);
            }
        }
        javaClasses.sort(Comparator.comparing(Class::getName));
        for (Class<?> javaClass : javaClasses) {
            registerFramework(javaClass);
        }
    }

    /**
     * Return an instance of {@code com.esotericsoftware.kryo.Kryo}.
     * Registration is required, and every class on this serializer's list is
     * registered with the same id used on the other threads.
     * <p>
     * Do not register classes on the returned Kryo. {@code getKryo()} does not
     * update the shared id list. Use {@link #register(Class)} or
     * {@link #register(Class, int)} so every thread keeps the same id.
     *
     * @return the instance of {@code com.esotericsoftware.kryo.Kryo}
     */
    public Object getKryo() {
        ensureReflectiveAccess();
        Object value = this.kryo.get();
        if (value != null) {
            return value;
        }
        synchronized (registrationLock()) {
            return ensureKryo();
        }
    }

    @Override
    public Object serialize(Object object, Session session) {
        ensureReflectiveAccess();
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

    /**
     * Read one independent value. Uses a fresh Kryo so DefaultClassResolver
     * name-id state from a prior input (or a failed read) cannot affect this one.
     */
    @Override
    public Object deserialize(Object bytes, Session session) {
        ensureReflectiveAccess();
        try {
            ByteArrayInputStream stream = new ByteArrayInputStream((byte[]) bytes);
            Object input = this.inputConstructor.newInstance(stream);
            Object reader;
            synchronized (registrationLock()) {
                reader = newKryo();
            }
            Object result = this.readMethod.invoke(reader, input);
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
            Object kryoInstance = instances.next().get();
            if (kryoInstance == null) {
                instances.remove();
                continue;
            }
            assertIdAvailable(kryoInstance, type, id);
            live.add(kryoInstance);
        }
        this.registrations.put(type, id);
        if (this.nextRegistrationId <= id) {
            this.nextRegistrationId = id + 1;
        }
        for (Object kryoInstance : live) {
            registerOn(kryoInstance, type, id);
        }
    }

    private void registerOn(Object kryoInstance, Class<?> type, int id) {
        try {
            assertIdAvailable(kryoInstance, type, id);
            Object registration = this.registerMethod.invoke(kryoInstance, type, id);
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

    private void assertIdAvailable(Object kryoInstance, Class<?> type, int id) {
        try {
            Object existing = this.getRegistrationByIdMethod.invoke(kryoInstance, id);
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

    /**
     * @return existing Kryo registration id, or null when the class is not registered
     */
    private Integer kryoHasRegistration(Object kryoInstance, Class<?> type) {
        try {
            Object existing = this.getRegistrationByClassMethod.invoke(kryoInstance, type);
            if (existing == null) {
                return null;
            }
            return (Integer) this.registrationIdMethod.invoke(existing);
        } catch (InvocationTargetException exception) {
            Throwable cause = exception.getCause();
            if (cause instanceof IllegalArgumentException) {
                return null;
            }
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
