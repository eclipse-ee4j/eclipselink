/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation. All rights reserved.
 * Copyright (c) 2026 Oracle and/or its affiliates. All rights reserved.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License v. 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0,
 * or the Eclipse Distribution License v. 1.0 which is available at
 * http://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: EPL-2.0 OR BSD-3-Clause
 */
package org.eclipse.persistence.internal.jpa.metadata.listeners;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import jakarta.persistence.EntityAgent;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.PostCreate;
import jakarta.persistence.PreClose;

import org.eclipse.persistence.exceptions.ValidationException;
import org.eclipse.persistence.internal.jpa.metadata.MetadataLogger;
import org.eclipse.persistence.internal.jpa.metadata.accessors.objects.MetadataClass;
import org.eclipse.persistence.internal.jpa.metadata.accessors.objects.MetadataMethod;
import org.eclipse.persistence.internal.security.PrivilegedAccessHelper;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.logging.SessionLog;

/**
 * INTERNAL:
 * Immutable persistence-unit listener metadata. Class names are retained during
 * predeployment so callback classes are not loaded before transformers are ready.
 */
public final class PersistenceUnitListener {
    public static final String DEFINITIONS_PROPERTY = PersistenceUnitListener.class.getName();
    public static final String NAME_PROPERTY = DEFINITIONS_PROPERTY + ".name";

    private final String className;
    private final boolean annotations;
    private final List<String> postCreate;
    private final List<String> preClose;

    public PersistenceUnitListener(String className, boolean annotations, List<String> postCreate, List<String> preClose) {
        this.className = className;
        this.annotations = annotations;
        this.postCreate = List.copyOf(postCreate);
        this.preClose = List.copyOf(preClose);
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof PersistenceUnitListener listener
                && className.equals(listener.className) && annotations == listener.annotations
                && postCreate.equals(listener.postCreate) && preClose.equals(listener.preClose);
    }

    public String getClassName() {
        return className;
    }

    /** Detect callbacks using bytecode metadata only, including overloaded methods. */
    public static boolean hasCallbackAnnotations(MetadataClass listenerClass) {
        for (MetadataClass type = listenerClass; type != null && !type.isClass(Object.class);
                type = type.getSuperclass()) {
            for (MetadataMethod first : type.getMethods().values()) {
                for (MetadataMethod method = first; method != null; method = method.getNext()) {
                    if (method.isAnnotationPresent(PostCreate.class.getName())
                            || method.isAnnotationPresent(PreClose.class.getName())) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    @Override
    public int hashCode() {
        return Objects.hash(className, annotations, postCreate, preClose);
    }

    /** Resolve and validate only after the public factory's deployment is ready. */
    public Resolved resolve(AbstractSession session) {
        ClassLoader loader = session.getLoader();
        Class<?> listenerClass = PrivilegedAccessHelper.callDoPrivilegedWithException(
                () -> PrivilegedAccessHelper.getClassForName(className, true, loader),
                exception -> ValidationException.unableToLoadClass(className, exception));
        List<Class<?>> hierarchy = new ArrayList<>();
        for (Class<?> type = listenerClass; type != null && type != Object.class; type = type.getSuperclass()) {
            hierarchy.add(type);
        }
        Collections.reverse(hierarchy);
        List<Method> methods = new ArrayList<>();
        for (Class<?> type : hierarchy) {
            for (Method method : PrivilegedAccessHelper.callDoPrivileged(
                    () -> PrivilegedAccessHelper.getDeclaredMethods(type))) {
                if (!method.isBridge() && !method.isSynthetic()
                        && !EntityListener.isMethodOverridden(method, listenerClass)) {
                    methods.add(method);
                }
            }
        }
        Map<Class<?>, Method> createMethods = new LinkedHashMap<>();
        Map<Class<?>, Method> closeMethods = new LinkedHashMap<>();
        resolveXML(listenerClass, methods, postCreate, createMethods);
        resolveXML(listenerClass, methods, preClose, closeMethods);
        if (annotations) {
            // XML overrides the annotated method with the same parameter type.
            Map<Class<?>, Method> xmlCreateMethods = Map.copyOf(createMethods);
            Map<Class<?>, Method> xmlCloseMethods = Map.copyOf(closeMethods);
            for (Method method : methods) {
                if (method.isAnnotationPresent(PostCreate.class)
                        && !isOverriddenInXML(PostCreate.class, method, xmlCreateMethods, session)) {
                    addMethod(listenerClass, method, createMethods);
                }
                if (method.isAnnotationPresent(PreClose.class)
                        && !isOverriddenInXML(PreClose.class, method, xmlCloseMethods, session)) {
                    addMethod(listenerClass, method, closeMethods);
                }
            }
        }
        return new Resolved(listenerClass, createMethods, closeMethods);
    }

    private static void addMethod(Class<?> listenerClass, Method method, Map<Class<?>, Method> methods) {
        int modifiers = method.getModifiers();
        if (Modifier.isStatic(modifiers) || Modifier.isFinal(modifiers)
                || Modifier.isAbstract(modifiers) || method.getReturnType() != void.class) {
            throw ValidationException.invalidCallbackMethodModifier(listenerClass, method.getName());
        }
        if (!hasLifecycleParameter(method)) {
            throw ValidationException.invalidCallbackMethod(listenerClass, method.toString());
        }
        Method existing = methods.putIfAbsent(method.getParameterTypes()[0], method);
        if (existing != null && !existing.equals(method)) {
            throw ValidationException.multipleLifecycleCallbackMethodsForSameLifecycleEvent(
                    listenerClass, method, existing);
        }
    }

    private static boolean hasLifecycleParameter(Method method) {
        if (method.getParameterCount() != 1) {
            return false;
        }
        Class<?> parameter = method.getParameterTypes()[0];
        return parameter == EntityManagerFactory.class || parameter == EntityManager.class || parameter == EntityAgent.class;
    }

    private boolean isOverriddenInXML(Class<?> event, Method method, Map<Class<?>, Method> xmlMethods, AbstractSession session) {
        Method xmlMethod = method.getParameterCount() == 1 ? xmlMethods.get(method.getParameterTypes()[0]) : null;
        if (xmlMethod != null && !xmlMethod.equals(method)) {
            session.log(SessionLog.WARNING, SessionLog.METADATA, MetadataLogger.IGNORE_ANNOTATED_CALLBACK, new Object[] {
                    className, event.getName(), method.getName(), xmlMethod.getName(), method.getParameterTypes()[0].getName()});
        }
        return xmlMethod != null;
    }

    private static void resolveXML(Class<?> listenerClass, List<Method> candidates, List<String> names,
            Map<Class<?>, Method> methods) {
        for (String name : names) {
            // A name stands for all overloads with a legal lifecycle parameter type.
            boolean found = false;
            for (Method method : candidates) {
                if (method.getName().equals(name) && hasLifecycleParameter(method)) {
                    addMethod(listenerClass, method, methods);
                    found = true;
                }
            }
            if (!found) {
                throw ValidationException.invalidCallbackMethod(listenerClass, name);
            }
        }
    }

    public record Resolved(Class<?> listenerClass, Map<Class<?>, Method> postCreate, Map<Class<?>, Method> preClose) {
        public Resolved {
            postCreate = Map.copyOf(postCreate);
            preClose = Map.copyOf(preClose);
        }
    }
}
