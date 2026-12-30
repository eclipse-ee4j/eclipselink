/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation. All rights reserved.
 * Copyright (c) 1998, 2024 Oracle and/or its affiliates. All rights reserved.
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
//     19/04/2014-2.6 Lukas Jungmann
//       - 429992: JavaSE 8/ASM 5.0.1 support (EclipseLink silently ignores Entity classes with lambda expressions)
package org.eclipse.persistence.internal.jpa.weaving;

// J2SE imports
import java.io.IOException;
import java.security.ProtectionDomain;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;

import jakarta.persistence.spi.ClassTransformer;
import jakarta.persistence.spi.TransformerException;

import org.eclipse.persistence.config.SystemProperties;
import org.eclipse.persistence.internal.helper.Helper;
import org.eclipse.persistence.asm.ASMFactory;
import org.eclipse.persistence.asm.ClassReader;
import org.eclipse.persistence.asm.ClassVisitor;
import org.eclipse.persistence.asm.ClassWriter;
import org.eclipse.persistence.asm.EclipseLinkClassReader;
import org.eclipse.persistence.internal.security.PrivilegedAccessHelper;
import org.eclipse.persistence.logging.AbstractSessionLog;
import org.eclipse.persistence.logging.SessionLog;

/**
 * INTERNAL:
 * This class performs dynamic byte code weaving: for each attribute
 * mapped with One To One mapping with Basic Indirection it substitutes the
 * original attribute's type for ValueHolderInterface.
 */
public class PersistenceWeaver implements ClassTransformer {

    /** Class name in JVM '/' format to {@link ClassDetails} map. */
    protected Map<String, ClassDetails> classDetailsMap;

    /** Managed classes with nested classes, created when the first class is transformed or when the map is released. */
    private volatile NestedClassAccess nestedClassAccess;

    /** Methods added to classes which access managed classes in the same nest, needed if such a class is redefined. */
    private final Map<ClassLoader, Map<String, Set<NestedClassWeaver.AccessMethod>>> accessMethods =
            Collections.synchronizedMap(new WeakHashMap<>());

    /**
     * INTERNAL:
     * Creates an instance of dynamic byte code weaver.
     * @param classDetailsMap Class name to {@link ClassDetails} map.
     * @since 2.7
     */
    public PersistenceWeaver(final Map<String, ClassDetails> classDetailsMap) {
        this.classDetailsMap = classDetailsMap;
    }

    /**
     * INTERNAL:
     * Allow the weaver to be clear to release its referenced memory.
     * This is required because the class loader reference to the transformer will never gc.
     * Classes nested in managed classes are often loaded later than this, so the names needed to weave them are kept.
     */
    public void clear() {
        getNestedClassAccess();
        this.classDetailsMap = null;
    }

    /**
     * INTERNAL:
     * Get Class name in JVM '/' format to {@link ClassDetails} map.
     * @return Class name in JVM '/' format to {@link ClassDetails} map.
     */
    public Map<String, ClassDetails> getClassDetailsMap() {
        return classDetailsMap;
    }

    private NestedClassAccess getNestedClassAccess() {
        NestedClassAccess result = this.nestedClassAccess;
        if (result == null) {
            synchronized (this) {
                result = this.nestedClassAccess;
                if (result == null) {
                    final Map<String, ClassDetails> classDetailsMap = this.classDetailsMap;
                    result = new NestedClassAccess(classDetailsMap == null ? List.of() : classDetailsMap.values());
                    this.nestedClassAccess = result;
                }
            }
        }
        return result;
    }

    /**
     * INTERNAL:
     * Perform dynamic byte code weaving of class.
     * @param loader              The defining loader of the class to be transformed, may be {@code null}
     *                            if the bootstrap loader.
     * @param className           The name of the class in the internal form of fully qualified class and interface
     *                            names.
     * @param classBeingRedefined If this is a redefine, the class being redefined, otherwise {@code null}.
     * @param protectionDomain    The protection domain of the class being defined or redefined.
     * @param classfileBuffer     The input byte buffer in class file format (must not be modified).
     * @return  A well-formed class file buffer (the result of the transform), or {@code null} if no transform
     *          is performed.
     */
    @Override
    public byte[] transform(final ClassLoader loader, final String className,
            final Class<?> classBeingRedefined, final ProtectionDomain protectionDomain,
            final byte[] classfileBuffer) throws TransformerException {
        byte[] wovenClass = null;
        try {
            wovenClass = weaveManagedClass(loader, className, classfileBuffer);
            final byte[] result = weaveNestedAccess(loader, className, classBeingRedefined != null,
                    wovenClass == null ? classfileBuffer : wovenClass);
            return result == null ? wovenClass : result;
        } catch (Throwable exception) {
            final SessionLog log = AbstractSessionLog.getLog();
            if (log.shouldLog(SessionLog.WARNING, SessionLog.WEAVER)) {
                log.log(SessionLog.WARNING, SessionLog.WEAVER,
                        "exception_while_weaving", new Object[] {className, exception.getLocalizedMessage()});
                if (log.shouldLog(SessionLog.FINEST, SessionLog.WEAVER)) {
                    log.logThrowable(SessionLog.FINEST, SessionLog.WEAVER, exception);
                    log.log(SessionLog.FINEST, SessionLog.WEAVER, "transform_existing_class_bytes", className);
                }
            }
        }
        // Returning null means 'use existing class bytes'.
        return wovenClass;
    }

    /**
     * INTERNAL:
     * Weave the class like {@link #transform}, but let the caller handle errors.
     * @param loader          The loader which finds the classes the class refers to.
     * @param className       The name of the class in the internal form of fully qualified class and interface names.
     * @param classfileBuffer The input byte buffer in class file format (must not be modified).
     * @return A well-formed class file buffer (the result of the weaving), or {@code null} if there is nothing to weave
     *         in the class.
     */
    public byte[] weave(final ClassLoader loader, final String className, final byte[] classfileBuffer) throws IOException {
        final byte[] wovenClass = weaveManagedClass(loader, className, classfileBuffer);
        final byte[] result = weaveNestedAccess(loader, className, false, wovenClass == null ? classfileBuffer : wovenClass);
        return result == null ? wovenClass : result;
    }

    /**
     * Weave a managed class.
     * @return the woven class, or {@code null} if the class is not managed.
     */
    private byte[] weaveManagedClass(final ClassLoader loader, final String className, final byte[] classfileBuffer) throws IOException {
        final SessionLog log = AbstractSessionLog.getLog();
        // PERF: Is finest logging on weaving turned on?
        final boolean shouldLogFinest = log.shouldLog(SessionLog.FINEST, SessionLog.WEAVER);
        final Map<String, ClassDetails> classDetailsMap = this.classDetailsMap;
        // Check if cleared already.
        if (classDetailsMap == null) {
            return null;
        }
        /*
         * The ClassFileTransformer callback - when called by the JVM's
         * Instrumentation implementation - is invoked for every class loaded.
         * Thus, we must check the classDetailsMap to see if we are 'interested'
         * in the class.
         */
        final ClassDetails classDetails = classDetailsMap.get(Helper.toSlashedClassName(className));

        if (classDetails != null) {
            if (shouldLogFinest) {
                log.log(SessionLog.FINEST, SessionLog.WEAVER, "begin_weaving_class", className);
            }
            ClassReader classReader = null;
            try {
                classReader = ASMFactory.createClassReader(classfileBuffer);

            } catch (IllegalArgumentException iae) {
                // class was probably compiled with some newer than officially supported and tested JDK
                // try to re-read the class without class version check (already logged by MetadataAsmFactory)
                classReader = new EclipseLinkClassReader(classfileBuffer);
            }
            final String reflectiveIntrospectionProperty =
                    PrivilegedAccessHelper.getSystemProperty(SystemProperties.WEAVING_REFLECTIVE_INTROSPECTION);
            ClassWriter classWriter = null;
            if (reflectiveIntrospectionProperty != null) {
                classWriter = ASMFactory.createClassWriter(ClassWriter.COMPUTE_FRAMES, loader);
            } else {
                classWriter = new ComputeClassWriter(loader,ClassWriter.COMPUTE_FRAMES);
                classWriter.setCustomClassWriterInImpl(classWriter);
            }
            final ClassWeaver classWeaver = new ClassWeaver(classWriter, classDetails);
            final ClassVisitor sv = ASMFactory.createSerialVersionUIDAdder(classWeaver);
            classReader.accept(sv, 0);
            if (classWeaver.alreadyWeaved) {
                if (shouldLogFinest) {
                    log.log(SessionLog.FINEST, SessionLog.WEAVER, "end_weaving_class", className);
                }
                return null;
            }
            if (classWeaver.weaved) {
                final byte[] bytes = classWriter.toByteArray();
                final String outputPath =
                        PrivilegedAccessHelper.getSystemProperty(SystemProperties.WEAVING_OUTPUT_PATH, "");

                if (!outputPath.isEmpty()) {
                    Helper.outputClassFile(className, bytes, outputPath);
                }
                // PERF: Don't execute this set of if statements with logging turned off.
                if (shouldLogFinest) {
                    if (classWeaver.weavedPersistenceEntity) {
                        log.log(SessionLog.FINEST, SessionLog.WEAVER, "weaved_persistenceentity", className);
                    }
                    if (classWeaver.weavedChangeTracker) {
                        log.log(SessionLog.FINEST, SessionLog.WEAVER, "weaved_changetracker", className);
                    }
                    if (classWeaver.weavedLazy) {
                        log.log(SessionLog.FINEST, SessionLog.WEAVER, "weaved_lazy", className);
                    }
                    if (classWeaver.weavedFetchGroups) {
                        log.log(SessionLog.FINEST, SessionLog.WEAVER, "weaved_fetchgroups", className);
                    }
                    if (classWeaver.weavedRest) {
                        log.log(SessionLog.FINEST, SessionLog.WEAVER, "weaved_rest", className);
                    }
                    log.log(SessionLog.FINEST, SessionLog.WEAVER, "end_weaving_class", className);
                }
                return bytes;
            }
            if (shouldLogFinest) {
                log.log(SessionLog.FINEST, SessionLog.WEAVER, "end_weaving_class", className);
            }
        } else {
            if (shouldLogFinest) {
                log.log(SessionLog.FINEST, SessionLog.WEAVER, "transform_missing_class_details", className);
            }
        }
        if (shouldLogFinest) {
            log.log(SessionLog.FINEST, SessionLog.WEAVER, "transform_existing_class_bytes", className);
        }
        // Returning null means 'use existing class bytes'.
        return null;
    }

    /**
     * Weave the code of a class, managed or not, which accesses fields of managed classes in the same nest.
     * @return the woven class, or {@code null} if there is no such code.
     */
    private byte[] weaveNestedAccess(final ClassLoader loader, final String className, final boolean isRedefined, final byte[] classFile) throws IOException {
        if (className == null) {
            // The JVM does not know the name of each class.
            return null;
        }
        final NestedClassAccess access = getNestedClassAccess();
        final String internalName = Helper.toSlashedClassName(className);
        final Set<String> managedClasses = access.getManagedClassesOfNest(internalName);
        if (managedClasses.isEmpty()) {
            return null;
        }
        final Map<String, ClassDetails> classDetailsMap = this.classDetailsMap;
        final ClassDetails classDetails = classDetailsMap == null ? null : classDetailsMap.get(internalName);
        if (classDetails == null && access.isManagedClass(internalName)) {
            // The metadata was released, so the managed class was not woven.
            return null;
        }
        // PERF: Most managed classes are the only one in their nest.
        if (classDetails != null && managedClasses.stream().allMatch(classDetails::isInMetadataHierarchy)) {
            return null;
        }
        final Set<NestedClassWeaver.AccessMethod> loadedMethods = isRedefined
                ? accessMethods.getOrDefault(loader, Map.of()).getOrDefault(internalName, Set.of()) : null;
        if (loadedMethods != null && loadedMethods.isEmpty()) {
            return null;
        }
        // The existing stack map frames stay valid, so ASM does not read other classes to compute them.
        // The ClassFile API always computes them.
        final ClassWriter classWriter = ASMFactory.createClassWriter(0, loader);
        // ClassWeaver has already handled the fields of the class and of its parents.
        final NestedClassWeaver weaver = new NestedClassWeaver(classWriter, access,
                owner -> classDetails != null && classDetails.isInMetadataHierarchy(owner), loadedMethods);
        try {
            readClass(classFile).accept(weaver, 0);
        } catch (RuntimeException exception) {
            if (classDetails != null || !weaver.getAccessMethods().isEmpty()) {
                throw exception;
            }
            // No access to a managed class was found, so the class is treated like any other class which can not be read.
            AbstractSessionLog.getLog().log(SessionLog.WARNING, SessionLog.WEAVER,
                    "exception_while_weaving", new Object[] {className, exception.getLocalizedMessage()});
            return null;
        }
        if (weaver.getAccessMethods().isEmpty()) {
            return null;
        }
        final byte[] bytes = classWriter.toByteArray();
        accessMethods.computeIfAbsent(loader, key -> new ConcurrentHashMap<>()).put(internalName, weaver.getAccessMethods());
        final String outputPath = PrivilegedAccessHelper.getSystemProperty(SystemProperties.WEAVING_OUTPUT_PATH, "");
        if (!outputPath.isEmpty()) {
            Helper.outputClassFile(className, bytes, outputPath);
        }
        AbstractSessionLog.getLog().log(SessionLog.FINEST, SessionLog.WEAVER, "weaved_nested_access", className);
        return bytes;
    }

    private static ClassReader readClass(final byte[] classFile) throws IOException {
        try {
            return ASMFactory.createClassReader(classFile);
        } catch (IllegalArgumentException iae) {
            // The class was probably compiled for a newer Java version, read it without the version check.
            return new EclipseLinkClassReader(classFile);
        }
    }

    /**
     * INTERNAL:
     * Returns an unqualified class name from the specified class name.
     * @param name Class name with {@code '/'} as delimiter.
     * @return Unqualified class name.
     */
    protected static String getShortName(String name) {
        int pos  = name.lastIndexOf('/');
        if (pos >= 0) {
            name = name.substring(pos+1);
            if (name.endsWith(";")) {
                name = name.substring(0, name.length()-1);
            }
            return name;
        }
        return "";
    }

}
