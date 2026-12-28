/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation. All rights reserved.
 * Copyright (c) 2024 Oracle and/or its affiliates. All rights reserved.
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
package org.eclipse.persistence.internal.descriptors;

import org.eclipse.persistence.exceptions.DescriptorException;

import java.lang.reflect.Constructor;
import java.lang.reflect.RecordComponent;
import java.util.Arrays;
import java.util.List;

/**
 * <b>Purpose</b>: Allows customization of how an {@code java.lang.Record} is created/instantiated.<p>
 */
public class RecordInstantiationPolicy<T extends Record> extends InstantiationPolicy {

    // The value computed for the class before the caches were added, which didn't change the serialized form.
    private static final long serialVersionUID = 9176727941921036769L;

    // Reflection returns new copies on every call, and records are created and cloned often.
    // The values must be JDK types only: they are reachable from the record class, so an EclipseLink
    // type would keep the class loader of EclipseLink alive when the record outlives it.
    private static final ClassValue<RecordComponent[]> COMPONENTS = new ClassValue<>() {
        @Override
        protected RecordComponent[] computeValue(Class<?> recordClass) {
            return recordClass.getRecordComponents();
        }
    };

    private static final ClassValue<Constructor<?>> CONSTRUCTORS = new ClassValue<>() {
        @Override
        protected Constructor<?> computeValue(Class<?> recordClass) {
            Class<?>[] types = Arrays.stream(getRecordComponents(recordClass)).map(RecordComponent::getType).toArray(Class<?>[]::new);
            try {
                Constructor<?> canonical = recordClass.getDeclaredConstructor(types);
                // The constructor of a record that isn't public can't be called otherwise.
                canonical.trySetAccessible();
                return canonical;
            } catch (NoSuchMethodException e) {
                throw new IllegalStateException("Record without a canonical constructor: " + recordClass.getName(), e);
            }
        }
    };

    /**
     * Record class
     */
    private Class<T> clazz;

    /**
     * Values passed to the record constructor
     */
    private List<?> values;

    /**
     * Default constructor
     */
    public RecordInstantiationPolicy() {
        super();
    }

    /**
     * Constructor
     *
     * @param clazz Record class
     */
    public RecordInstantiationPolicy(Class<T> clazz) {
        this();
        this.clazz = clazz;
    }

    /**
     * Build and return a new instance, using the appropriate mechanism.
     */
    @Override
    public Object buildNewInstance() throws DescriptorException {
        try {
            //Handle ClassDecriptor validation/postInitialization
            if (values == null) {
                return null;
            } else {
                return newRecord(values);
            }
        } finally {
            values = null;
        }
    }

    @Override
    public void useFactoryInstantiationPolicy(String factoryClassName, String methodName) {
        throw new UnsupportedOperationException();
    }

    /**
     * INTERNAL:
     * Return the components of the record class in declaration order.
     * The array is cached and shared, callers must not change it.
     */
    public static RecordComponent[] getRecordComponents(Class<?> recordClass) {
        return COMPONENTS.get(recordClass);
    }

    /**
     * INTERNAL:
     * Return the canonical constructor of the record class. It is cached and shared, callers must not change it.
     */
    @SuppressWarnings("unchecked")
    public static <R extends Record> Constructor<R> getCanonicalConstructor(Class<R> recordClass) {
        return (Constructor<R>) CONSTRUCTORS.get(recordClass);
    }

    /**
     * INTERNAL:
     * Return a new record with the given component values, in declaration order.
     * Unlike {@link #setValues(List)} with {@link #buildNewInstance()}, this keeps no state in the policy,
     * so threads can share the policy without a lock.
     */
    public T newRecord(List<?> values) {
        try {
            return getCanonicalConstructor(clazz).newInstance(values.toArray());
        } catch (ReflectiveOperationException e) {
            throw new RuntimeException("New Record creation failed: " + e, e);
        }
    }

    /**
     * Values passed to the record constructor
     *
     * @param values values which are passed to the new record
     */
    public void setValues(List<?> values) {
        this.values = values;
    }

    /**
     * INTERNAL:
     * Clones the InstantiationPolicy
     */
    @Override
    public Object clone() {
        try {
            // clones itself
            return super.clone();
        } catch (Exception exception) {
            throw new AssertionError(exception);
        }
    }

    @Override
    public String toString() {
        return getClass().getSimpleName() + "()";
    }
}
