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

import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.mappings.DatabaseMapping;
import org.eclipse.persistence.sessions.Session;
import org.eclipse.persistence.sessions.coordination.Command;

import java.io.ObjectInputFilter;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Limits classes read from a remote command or remote-session byte stream.
 * Column converters keep the unfiltered {@code JavaSerializer.deserialize}.
 */
public final class EclipseLinkSerialFilter implements ObjectInputFilter {

    private static final int MAX_DEPTH = 128;
    private static final long MAX_ARRAY_LENGTH = 1_000_000L;

    /**
     * Application command classes this JVM has agreed to execute.
     * A class that is only present on a session descriptor is not in this set.
     * EclipseLink command classes are already allowed by package name.
     */
    private static final Set<Class<?>> registeredCommands = ConcurrentHashMap.newKeySet();

    private final Session session;
    private final boolean commandRoot;
    private volatile Set<Class<?>> sessionClasses;

    private EclipseLinkSerialFilter(Session session, boolean commandRoot) {
        this.session = session;
        this.commandRoot = commandRoot;
    }

    public static ObjectInputFilter create(Session session) {
        return new EclipseLinkSerialFilter(session, false);
    }

    /**
     * Command bytes. The root object must be an EclipseLink command or a class
     * registered with {@link #registerCommandClass}. A mapped class may still
     * appear inside that command.
     */
    public static ObjectInputFilter createForCommand(Session session) {
        return new EclipseLinkSerialFilter(session, true);
    }

    /**
     * Trust one application command class on this JVM.
     * Superclasses are included because the stream names them too.
     * An unregistered subclass is not trusted.
     */
    public static void registerCommandClass(Class<?> type) {
        if (type == null || !Command.class.isAssignableFrom(type)) {
            throw new IllegalArgumentException("Expected a Command subclass: " + type);
        }
        Class<?> current = type;
        while (current != null && current != Object.class) {
            if (current.isPrimitive() || isPlatformType(current)) {
                break;
            }
            registeredCommands.add(current);
            if (current.isArray()) {
                current = current.getComponentType();
            } else {
                current = current.getSuperclass();
            }
        }
    }

    @Override
    public Status checkInput(FilterInfo info) {
        if (info.depth() > MAX_DEPTH) {
            return Status.REJECTED;
        }
        if (info.arrayLength() >= 0 && info.arrayLength() > MAX_ARRAY_LENGTH) {
            return Status.REJECTED;
        }
        Class<?> serialClass = info.serialClass();
        if (serialClass == null) {
            return Status.UNDECIDED;
        }
        // depth 1 is the object the caller will use. Nested values start at 2.
        if (commandRoot && info.depth() == 1) {
            if (isExecutableCommand(serialClass)) {
                return Status.ALLOWED;
            }
            return Status.REJECTED;
        }
        Class<?> type = serialClass;
        while (type != null) {
            if (type.isPrimitive() || isPlatformType(type) || isCalendarSupport(type)
                    || isTrusted(type) || isRegisteredCommand(type)) {
                return Status.ALLOWED;
            }
            if (!type.isArray()) {
                break;
            }
            // Attribute classifications keep the array type. The stream also names the component.
            type = type.getComponentType();
        }
        return Status.REJECTED;
    }

    /**
     * Root of a command stream. Descriptor classes are not commands, even when
     * they extend {@link Command}.
     */
    private static boolean isExecutableCommand(Class<?> type) {
        if (type.isInterface() || !Command.class.isAssignableFrom(type)) {
            return false;
        }
        return isRegisteredCommand(type) || isPlatformType(type);
    }

    /**
     * {@link java.util.GregorianCalendar} with a named zone writes this JDK class.
     * It is not covered by the {@code java.} prefix.
     */
    private static boolean isCalendarSupport(Class<?> type) {
        return "sun.util.calendar.ZoneInfo".equals(type.getName());
    }

    private static boolean isPlatformType(Class<?> type) {
        String name = type.getName();
        return name.startsWith("org.eclipse.persistence.")
                || name.startsWith("java.")
                || name.startsWith("javax.")
                || name.startsWith("jakarta.");
    }

    private static boolean isRegisteredCommand(Class<?> type) {
        return registeredCommands.contains(type);
    }

    private boolean isTrusted(Class<?> type) {
        return sessionClasses().contains(type);
    }

    private Set<Class<?>> sessionClasses() {
        Set<Class<?>> cached = sessionClasses;
        if (cached != null) {
            return cached;
        }
        Set<Class<?>> found = new HashSet<>();
        if (session instanceof AbstractSession abstractSession && abstractSession.getProject() != null) {
            Map<Class<?>, ClassDescriptor> descriptors = abstractSession.getProject().getDescriptors();
            if (descriptors != null) {
                for (ClassDescriptor descriptor : descriptors.values()) {
                    if (descriptor == null) {
                        continue;
                    }
                    addTrustedType(found, descriptor.getJavaClass());
                    List<DatabaseMapping> mappings = descriptor.getMappings();
                    if (mappings == null) {
                        continue;
                    }
                    for (DatabaseMapping mapping : mappings) {
                        addTrustedType(found, mapping.getAttributeClassification());
                    }
                }
            }
        }
        sessionClasses = found;
        return found;
    }

    /**
     * Deserialization names the array component and every serializable superclass,
     * not only the class stored on the descriptor.
     */
    private static void addTrustedType(Set<Class<?>> trusted, Class<?> type) {
        Class<?> current = type;
        while (current != null && current != Object.class) {
            if (current.isPrimitive() || isPlatformType(current)) {
                break;
            }
            if (!trusted.add(current)) {
                break;
            }
            if (current.isArray()) {
                current = current.getComponentType();
            } else {
                current = current.getSuperclass();
            }
        }
    }
}
