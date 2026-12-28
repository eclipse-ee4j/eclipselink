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
import org.eclipse.persistence.internal.queries.MappedKeyMapContainerPolicy;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.mappings.CollectionMapping;
import org.eclipse.persistence.mappings.DatabaseMapping;
import org.eclipse.persistence.mappings.DirectCollectionMapping;
import org.eclipse.persistence.mappings.converters.Converter;
import org.eclipse.persistence.mappings.converters.EnumTypeConverter;
import org.eclipse.persistence.mappings.converters.TypeConversionConverter;
import org.eclipse.persistence.mappings.foundation.AbstractDirectMapping;
import org.eclipse.persistence.sessions.Project;
import org.eclipse.persistence.sessions.Session;
import org.eclipse.persistence.sessions.coordination.Command;

import java.io.ObjectInputFilter;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Limits classes read from a remote command, a remote session, or a serialized column.
 * A column uses {@link #createForColumn}. That read keeps the class rules and
 * {@code jdk.serialFilter}, and does not apply the remote array-length cap.
 * The command-root filter is {@link #createForCommand}.
 * A remote-session read may accept a {@code byte[]} up to the number of bytes
 * already buffered for that read. Other arrays keep the one million element limit.
 * A sessionless remote read trusts registered data classes, platform types, and the
 * mapped classes of one remote endpoint. Two live endpoints do not combine.
 * Mapping a class in one project does not authorize an unrelated remote read.
 */
public final class EclipseLinkSerialFilter implements ObjectInputFilter {

    private static final int MAX_DEPTH = 128;
    /** Remote communication only. A serialized column does not use this cap. */
    private static final long MAX_ARRAY_LENGTH = 1_000_000L;

    /**
     * Application command classes this JVM has agreed to execute as the root.
     * A class that is only present on a session descriptor is not in this set.
     * EclipseLink command classes are allowed by their package name.
     */
    private static final Set<Class<?>> executableCommands = ConcurrentHashMap.newKeySet();

    /**
     * Classes named while reading a registered command, including its application
     * superclasses. Membership here does not authorize that class as the root,
     * and it does not authorize a column or other data stream.
     */
    private static final Set<Class<?>> streamCommandClasses = ConcurrentHashMap.newKeySet();

    /**
     * Application values an operator has agreed to read inside a command.
     * Membership here does not authorize that class as the root command.
     */
    private static final Set<Class<?>> dataClasses = ConcurrentHashMap.newKeySet();

    private final Session session;
    private final boolean commandRoot;
    /**
     * A mapped column. Package prefixes still allow nested platform classes.
     * An application {@link Command} in one of those packages is not column data
     * unless it was mapped or registered with {@link #registerDataClass}.
     */
    private final boolean columnRead;
    private volatile Set<Class<?>> sessionClasses;
    private long byteArrayCap = MAX_ARRAY_LENGTH;

    private EclipseLinkSerialFilter(Session session, boolean commandRoot, boolean columnRead) {
        this.session = session;
        this.commandRoot = commandRoot;
        this.columnRead = columnRead;
    }

    /**
     * Let a {@code byte[]} be as long as the bytes already buffered for this read.
     * Other primitive arrays and command streams keep the one million element limit.
     *
     * @return the previous cap, or {@code -1} when this filter does not raise it
     */
    public long useBufferedBytes(int bufferedBytes) {
        if (commandRoot || bufferedBytes < 0) {
            return -1L;
        }
        long previous = byteArrayCap;
        byteArrayCap = Math.max(MAX_ARRAY_LENGTH, bufferedBytes);
        return previous;
    }

    /**
     * Restore the cap from {@link #useBufferedBytes(int)}. A negative value is a no-op.
     */
    public void restoreBufferedBytes(long previous) {
        if (previous >= 0) {
            byteArrayCap = previous;
        }
    }

    /**
     * Remote session bytes. Applies the remote array-length cap.
     */
    public static ObjectInputFilter create(Session session) {
        return new EclipseLinkSerialFilter(session == null ? RemoteEndpointTrust.resolve() : session, false, false);
    }

    /**
     * Command bytes. The root object must be an EclipseLink command or a class
     * registered with {@link #registerCommandClass}. A mapped class may still
     * appear inside that command.
     */
    public static ObjectInputFilter createForCommand(Session session) {
        // A command with no session does not inherit a remote client's mappings.
        return new EclipseLinkSerialFilter(session, true, false);
    }

    /**
     * Bytes stored in a column. No remote array-length cap. Class filtering and
     * {@code jdk.serialFilter} still apply.
     */
    public static ObjectInputFilter createForColumn(Session session) {
        return new EclipseLinkSerialFilter(session, false, true);
    }

    /**
     * Trust one application command class on this JVM.
     * The stream also names application superclasses, so those names stay readable
     * on a command stream. Only {@code type} itself may arrive as the root command.
     * A column still needs a mapping or {@link #registerDataClass}.
     * An unregistered subclass is not trusted.
     */
    public static void registerCommandClass(Class<?> type) {
        if (type == null || !Command.class.isAssignableFrom(type)) {
            throw new IllegalArgumentException("Expected a Command subclass: " + type);
        }
        executableCommands.add(type);
        Class<?> current = type;
        while (current != null && current != Object.class) {
            if (current.isPrimitive() || isPlatformType(current)) {
                break;
            }
            streamCommandClasses.add(current);
            if (current.isArray()) {
                current = current.getComponentType();
            } else {
                current = current.getSuperclass();
            }
        }
    }

    /**
     * Trust one application value class, the classes it serializes, and its
     * superclasses. A subclass is not trusted. The class is not executable.
     */
    public static void registerDataClass(Class<?> type) {
        if (type == null) {
            throw new IllegalArgumentException("Expected a class");
        }
        addDataType(type, new HashSet<>());
    }

    /**
     * Drop one class from {@link #registerDataClass}. The registration is JVM-wide,
     * so a test that opted a class in has to opt it back out.
     */
    public static void unregisterDataClass(Class<?> type) {
        if (type != null) {
            dataClasses.remove(type);
        }
    }

    /**
     * A mapped class the remote read may name. Used when a remote write decides
     * whether an application exception must stay itself.
     */
    public boolean trusts(Class<?> type) {
        return type != null && isTrusted(type);
    }

    @Override
    public Status checkInput(FilterInfo info) {
        if (info.depth() > MAX_DEPTH) {
            return Status.REJECTED;
        }
        // The cap is for remote communication. A column keeps whatever limit
        // jdk.serialFilter already configured, including no limit.
        // A remote byte[] may use the buffered size. Other arrays stay at one million.
        if (!columnRead && info.arrayLength() >= 0 && info.arrayLength() > arrayLimit(info)) {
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
            // Command registration is not trust for a column or other data stream.
            if (type.isPrimitive() || allowsByPackage(type) || isCalendarSupport(type)
                    || isTrusted(type) || (commandRoot && isRegisteredCommand(type))) {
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
     * they extend {@link Command}. A package prefix that lets nested JDK classes
     * through does not authorize an application command.
     */
    private static boolean isExecutableCommand(Class<?> type) {
        if (type.isInterface() || type.isArray() || !Command.class.isAssignableFrom(type)) {
            return false;
        }
        if (executableCommands.contains(type)) {
            return true;
        }
        return type.getName().startsWith("org.eclipse.persistence.");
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

    /**
     * Nested platform classes stay allowed. An application command whose package
     * starts with {@code jakarta.} is not platform data on a column read.
     */
    private boolean allowsByPackage(Class<?> type) {
        if (!isPlatformType(type)) {
            return false;
        }
        return !(columnRead && isApplicationCommand(type));
    }

    /**
     * A {@link Command} that is not shipped by EclipseLink. Registration or a
     * mapping can still name it as column data. The package prefix must not.
     */
    private static boolean isApplicationCommand(Class<?> type) {
        if (type.isInterface() || type.isArray() || type.isPrimitive()
                || !Command.class.isAssignableFrom(type)) {
            return false;
        }
        return !type.getName().startsWith("org.eclipse.persistence.");
    }

    /**
     * Stop walking at a real platform type. An application command in a platform
     * package is still a class the caller asked to trust.
     */
    private static boolean stopsAtPlatform(Class<?> type) {
        return type.isPrimitive() || (isPlatformType(type) && !isApplicationCommand(type));
    }

    private static boolean isRegisteredCommand(Class<?> type) {
        return streamCommandClasses.contains(type);
    }

    private boolean isTrusted(Class<?> type) {
        if (dataClasses.contains(type)) {
            return true;
        }
        if (session != null) {
            return sessionClasses().contains(type);
        }
        return false;
    }

    /**
     * A {@code byte[]} in a remote-session payload may use the buffered-byte cap.
     * Every other array, and every command stream, keeps the one million element limit.
     */
    private long arrayLimit(FilterInfo info) {
        if (commandRoot) {
            return MAX_ARRAY_LENGTH;
        }
        if (info.serialClass() == byte[].class) {
            return byteArrayCap;
        }
        return MAX_ARRAY_LENGTH;
    }

    private static void addDataType(Class<?> type, Set<Class<?>> visiting) {
        Class<?> current = type;
        while (current != null && current != Object.class) {
            if (stopsAtPlatform(current)) {
                return;
            }
            if (!visiting.add(current)) {
                return;
            }
            dataClasses.add(current);
            if (current.isArray()) {
                addDataType(current.getComponentType(), visiting);
                return;
            }
            for (Field field : current.getDeclaredFields()) {
                int modifiers = field.getModifiers();
                if (Modifier.isStatic(modifiers) || Modifier.isTransient(modifiers)) {
                    continue;
                }
                addDataType(field.getType(), visiting);
            }
            current = current.getSuperclass();
        }
    }

    private Set<Class<?>> sessionClasses() {
        Set<Class<?>> cached = sessionClasses;
        if (cached != null) {
            return cached;
        }
        Set<Class<?>> found = new HashSet<>();
        if (session instanceof AbstractSession abstractSession) {
            addProjectClasses(found, abstractSession.getProject());
        }
        sessionClasses = found;
        return found;
    }

    private static void addProjectClasses(Set<Class<?>> found, Project project) {
        if (project == null) {
            return;
        }
        Map<Class<?>, ClassDescriptor> descriptors = project.getDescriptors();
        if (descriptors == null) {
            return;
        }
        Set<ClassDescriptor> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        for (ClassDescriptor descriptor : descriptors.values()) {
            addDescriptorTypes(found, descriptor, visited);
        }
    }

    private static void addDescriptorTypes(Set<Class<?>> trusted, ClassDescriptor descriptor, Set<ClassDescriptor> visited) {
        if (descriptor == null || !visited.add(descriptor)) {
            return;
        }
        addTrustedType(trusted, descriptor.getJavaClass());
        if (descriptor.getMappings() == null) {
            return;
        }
        for (DatabaseMapping mapping : descriptor.getMappings()) {
            addMappingTypes(trusted, mapping, visited);
        }
    }

    /**
     * Attribute classification is the value. A converter, a map-key mapping,
     * and an embeddable descriptor each store their own class.
     */
    private static void addMappingTypes(Set<Class<?>> trusted, DatabaseMapping mapping, Set<ClassDescriptor> visited) {
        addTrustedType(trusted, mapping.getAttributeClassification());
        if (mapping instanceof AbstractDirectMapping direct) {
            addConverterObjectClass(trusted, direct.getConverter());
        }
        if (mapping instanceof DirectCollectionMapping collection) {
            addConverterObjectClass(trusted, collection.getValueConverter());
        }
        if (mapping instanceof CollectionMapping map
                && map.getContainerPolicy() instanceof MappedKeyMapContainerPolicy policy
                && policy.getKeyMapping() instanceof DatabaseMapping key) {
            addMappingTypes(trusted, key, visited);
        }
        if (mapping.isAggregateMapping() || mapping.isAggregateCollectionMapping()) {
            addDescriptorTypes(trusted, mapping.getReferenceDescriptor(), visited);
        }
    }

    private static void addConverterObjectClass(Set<Class<?>> trusted, Converter converter) {
        if (converter instanceof TypeConversionConverter conversion) {
            addTrustedType(trusted, conversion.getObjectClass());
        } else if (converter instanceof EnumTypeConverter enumeration) {
            addTrustedType(trusted, enumeration.getEnumClass());
        }
    }

    /**
     * Deserialization names the array component and every serializable superclass,
     * not only the class stored on the descriptor.
     */
    private static void addTrustedType(Set<Class<?>> trusted, Class<?> type) {
        Class<?> current = type;
        while (current != null && current != Object.class) {
            if (stopsAtPlatform(current)) {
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
