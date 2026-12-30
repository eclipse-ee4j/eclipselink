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
package org.eclipse.persistence.internal.weaving;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * INTERNAL:
 * Used by code which the EclipseLink weaver adds to classes nested in managed classes.
 */
public final class WovenClasses {

    /** Prefixes of the accessors added by the weaver, both have the same length. */
    private static final String GETTER_PREFIX = "_persistence_get_";
    private static final String SETTER_PREFIX = "_persistence_set_";

    /**
     * For each class of the accessed objects, the class whose field an accessor reads or writes, or {@code void.class}
     * if the accessor can not be used. PERF: reflection is only used for the first call.
     */
    private static final ClassValue<Map<String, Class<?>>> TARGETS = new ClassValue<>() {
        @Override
        protected Map<String, Class<?>> computeValue(Class<?> type) {
            return new ConcurrentHashMap<>();
        }
    };

    private WovenClasses() {
        // no instance please
    }

    /**
     * Return if the accessor can be called instead of accessing the field of the declaring class directly. It is not
     * enough to know how the persistence unit weaves the declaring class: the class can be woven by another persistence
     * unit with other settings, its parent may be not woven, or a child can have a field with the same name, so that the
     * accessor of the child is called, which uses the other field.
     *
     * @param object         the object whose field is accessed, may be {@code null}
     * @param declaringClass the class which declares the field
     * @param accessor       name of the {@code _persistence_get_} or {@code _persistence_set_} method
     */
    public static boolean canCall(Object object, Class<?> declaringClass, String accessor) {
        if (object == null) {
            // The direct access throws the exception.
            return false;
        }
        Class<?> type = object.getClass();
        Map<String, Class<?>> targets = TARGETS.get(type);
        Class<?> target = targets.get(accessor);
        if (target == null) {
            target = findTarget(type, accessor);
            targets.put(accessor, target);
        }
        return target == declaringClass;
    }

    private static Class<?> findTarget(Class<?> type, String accessor) {
        boolean isSetter = accessor.startsWith(SETTER_PREFIX);
        String field = accessor.substring(GETTER_PREFIX.length());
        try {
            // Find the method which the JVM selects. The name is not enough: the accessor of the value holder of an
            // attribute "owner" has the same name as the accessor of a field "owner_vh".
            for (Class<?> implementation = type; implementation != null; implementation = implementation.getSuperclass()) {
                // the field which an accessor in this class uses
                Class<?> target = implementation;
                while (target != null && !declaresField(target, field)) {
                    target = target.getSuperclass();
                }
                if (target == null) {
                    break;
                }
                Class<?> fieldType = target.getDeclaredField(field).getType();
                if (declaresAccessor(implementation, accessor, isSetter, fieldType)) {
                    // The call is only linked if the class with the field has the method, too.
                    return hasSupportMethods(implementation, isSetter)
                            && declaresAccessor(target, accessor, isSetter, fieldType) ? target : void.class;
                }
            }
        } catch (NoSuchFieldException | LinkageError e) {
            // a type used by the class is missing
        }
        return void.class;
    }

    /**
     * Return if the class has the methods which its accessor calls. They are added to the topmost woven class only, so
     * they are missing if the parent was woven without fetch groups or change tracking, or not at all.
     */
    private static boolean hasSupportMethods(Class<?> type, boolean isSetter) {
        for (Class<?> declared : type.getInterfaces()) {
            if (declared == PersistenceWeavedFetchGroups.class
                    && !hasMethod(type, isSetter ? "_persistence_checkFetchedForSet" : "_persistence_checkFetched", String.class)) {
                return false;
            }
            if (isSetter && declared == PersistenceWeavedChangeTracking.class
                    && !hasMethod(type, "_persistence_propertyChange", String.class, Object.class, Object.class)) {
                return false;
            }
        }
        return true;
    }

    private static boolean hasMethod(Class<?> type, String name, Class<?>... parameterTypes) {
        try {
            type.getMethod(name, parameterTypes);
            return true;
        } catch (NoSuchMethodException e) {
            return false;
        }
    }

    private static boolean declaresAccessor(Class<?> type, String name, boolean isSetter, Class<?> fieldType) {
        for (Method method : type.getDeclaredMethods()) {
            if (method.getName().equals(name)
                    && method.getReturnType() == (isSetter ? void.class : fieldType)
                    && Arrays.equals(method.getParameterTypes(), isSetter ? new Class<?>[] {fieldType} : new Class<?>[0])) {
                return true;
            }
        }
        return false;
    }

    private static boolean declaresField(Class<?> type, String name) {
        try {
            type.getDeclaredField(name);
            return true;
        } catch (NoSuchFieldException e) {
            return false;
        }
    }
}
