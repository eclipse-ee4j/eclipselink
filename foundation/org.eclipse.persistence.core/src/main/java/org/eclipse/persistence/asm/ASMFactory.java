/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation. All rights reserved.
 * Copyright (c) 2023, 2024 Oracle and/or its affiliates. All rights reserved.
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
//     Oracle - initial API and implementation
package org.eclipse.persistence.asm;

import org.eclipse.persistence.asm.internal.platform.ow2.OW2Provider;

import java.io.IOException;
import java.io.InputStream;
import java.lang.System.Logger.Level;
import java.security.AccessController;
import java.security.PrivilegedAction;
import java.util.ArrayList;
import java.util.List;

/**
 * Creates the bytecode visitors, readers and writers. They use the ASM library or, on Java SE 24 and newer, the
 * ClassFile API of the JVM, which needs the library {@code org.eclipse.persistence.classfile}.
 * <p>
 * The library which is available is used. If both are, it is ASM, unless the system property {@value #ASM_SERVICE}
 * selects the other one. The choice is made once and is valid for the whole JVM.
 */
public class ASMFactory {

    /** Name of the system property which selects the library if both are available, see the constants below. */
    public final static String ASM_SERVICE = "eclipselink.asm.service";

    /** The ASM library from OW2, used by default. */
    public final static String ASM_SERVICE_OW2 = "ow2";
    /** The {@code java.lang.classfile} API, which needs Java SE 24 or newer and the library {@code org.eclipse.persistence.classfile}. */
    public final static String ASM_SERVICE_CLASSFILE = "classfile";

    private final static ASMProvider PROVIDER;

    // Should be changed in case of ASM upgrade
    public final static int ASM_API_SELECTED = Opcodes.ASM_API_SELECTED;
    public final static int JAVA_CLASS_LATEST_VERSION;
    public final static String JAVA_LATEST_VERSION;

    static {
        ASMProvider provider = null;
        try {
            provider = findProvider(getRequestedService());
        } catch (NoClassDefFoundError e) {
            // thrown again when the provider is used, because an error in a static initializer hides the reason
        }
        PROVIDER = provider;
        if (provider != null) {
            JAVA_CLASS_LATEST_VERSION = provider.getLatestClassVersion();
            JAVA_LATEST_VERSION = provider.getLatestJavaVersion();
        } else {
            JAVA_CLASS_LATEST_VERSION = Runtime.version().feature() + 44;
            JAVA_LATEST_VERSION = String.valueOf(Runtime.version().feature());
        }
    }

    public static AnnotationVisitor createAnnotationVisitor(final int api) {
        return provider().createAnnotationVisitor(api);
    }

    public static AnnotationVisitor createAnnotationVisitor(final int api, final AnnotationVisitor annotationVisitor) {
        return provider().createAnnotationVisitor(api, annotationVisitor);
    }

    public static FieldVisitor createFieldVisitor(final int api) {
        return provider().createFieldVisitor(api);
    }

    public static FieldVisitor createFieldVisitor(final int api, final FieldVisitor fieldVisitor) {
        return provider().createFieldVisitor(api, fieldVisitor);
    }

    public static MethodVisitor createMethodVisitor(final int api) {
        return provider().createMethodVisitor(api);
    }

    public static MethodVisitor createMethodVisitor(final int api, final MethodVisitor methodVisitor) {
        return provider().createMethodVisitor(api, methodVisitor);
    }

    public static ClassReader createClassReader(final InputStream inputStream) throws IOException {
        return provider().createClassReader(inputStream);
    }

    public static ClassReader createClassReader(final byte[] classFileBuffer) throws IOException {
        return provider().createClassReader(classFileBuffer, 0, classFileBuffer.length);
    }

    public static ClassReader createClassReader(final byte[] classFileBuffer, final int classFileOffset, final int classFileLength) throws IOException {
        return provider().createClassReader(classFileBuffer, classFileOffset, classFileLength);
    }

    public static ClassReader createClassReader(final InputStream inputStream, final boolean checkClassVersion) throws IOException {
        return provider().createClassReader(inputStream);
    }

    public static ClassWriter createClassWriter() {
        return createClassWriter(ClassWriter.COMPUTE_FRAMES);
    }

    public static ClassWriter createClassWriter(final int flags) {
        return createClassWriter(flags, null);
    }

    /**
     * Create a writer for a class which refers to classes of the given class loader.
     *
     * @param flags  only used by ASM, the ClassFile API always computes frames and sizes
     * @param loader loader which finds the class files of the referenced classes. It is only used by services which
     *               do not call {@link ClassWriter#getCommonSuperClass(String, String)}.
     */
    public static ClassWriter createClassWriter(final int flags, final ClassLoader loader) {
        return provider().createClassWriter(flags, loader);
    }

    public static ClassWriter createClassWriter(final ClassReader classReader, final int flags) {
        return provider().createClassWriter(classReader, flags);
    }

    public static ClassVisitor createClassVisitor(final int api) {
        return provider().createClassVisitor(api);
    }

    public static ClassVisitor createClassVisitor(final int api, final ClassVisitor classVisitor) {
        return provider().createClassVisitor(api, classVisitor);
    }

    public static Type createType(final Class<?> clazz) {
        return provider().createType(clazz);
    }

    public static Type createType(final String typeDescriptor) {
        return provider().createType(typeDescriptor);
    }

    public static Type createVoidType() {
        return provider().createVoidType();
    }

    public static Label createLabel() {
        return provider().createLabel();
    }

    public static SerialVersionUIDAdder createSerialVersionUIDAdder(final ClassVisitor classVisitor) {
        return provider().createSerialVersionUIDAdder(classVisitor);
    }

    /**
     * Name of the service in use, {@link #ASM_SERVICE_OW2} or {@link #ASM_SERVICE_CLASSFILE}.
     *
     * @throws NoClassDefFoundError if there is none
     */
    public static String getAsmService() {
        return getName(provider());
    }

    /**
     * Class name of a type found as an annotation value, {@code null} if the value is not a type.
     */
    static String getTypeClassName(Object value) {
        return provider().getTypeClassName(value);
    }

    private static ASMProvider provider() {
        return PROVIDER != null ? PROVIDER : findProvider(getRequestedService());
    }

    private static String getRequestedService() {
        if (System.getSecurityManager() == null) {
            return System.getProperty(ASM_SERVICE);
        }
        try {
            return AccessController.doPrivileged((PrivilegedAction<String>) () -> System.getProperty(ASM_SERVICE));
        } catch (SecurityException e) {
            // the property is optional, so is the permission to read it
            return null;
        }
    }

    /**
     * Find the provider for the requested library, or for the other one if only that is available.
     * <p>
     * Other libraries often bring just {@code asm} or an old version of it. Without a request, such an ASM is only used
     * if the other library is missing.
     *
     * @param requested name of the library, {@code null} for the default. An unknown name is ignored.
     * @throws NoClassDefFoundError if no library is available. It is not an exception, because some callers catch those
     * and go on without the metadata or the class.
     */
    static ASMProvider findProvider(String requested) {
        if (requested != null && !ASM_SERVICE_OW2.equals(requested) && !ASM_SERVICE_CLASSFILE.equals(requested)) {
            // EclipseLink 4 had the value [eclipselink], and did not need the property for the default either
            log().log(Level.WARNING, "Unknown bytecode library [" + requested + "] in the system property ["
                    + ASM_SERVICE + "] is ignored. Use [ow2] or [classfile].");
            requested = null;
        }
        boolean classFileFirst = ASM_SERVICE_CLASSFILE.equals(requested) || (requested == null && !isOW2Complete());
        List<Throwable> failures = new ArrayList<>();
        ASMProvider provider = classFileFirst ? createClassFileProvider(failures) : createOW2Provider(failures);
        if (provider != null) {
            return provider;
        }
        provider = classFileFirst ? createOW2Provider(failures) : createClassFileProvider(failures);
        if (provider == null) {
            StringBuilder message = new StringBuilder("No bytecode library is available. EclipseLink needs ASM,"
                    + " or the library org.eclipse.persistence.classfile on Java SE 24 or newer.");
            failures.stream().filter(IllegalStateException.class::isInstance)
                    .forEach(failure -> message.append(' ').append(failure.getMessage()));
            NoClassDefFoundError e = new NoClassDefFoundError(message.toString());
            // the missing ASM as before, the reason for the other library is suppressed
            e.initCause(failures.get(classFileFirst ? 1 : 0));
            e.addSuppressed(failures.get(classFileFirst ? 0 : 1));
            throw e;
        }
        if (requested == null && failures.get(0) instanceof IllegalStateException e) {
            log().log(Level.WARNING, e.getMessage() + " ASM is used, although it is not complete.");
        } else if (requested != null) {
            log().log(Level.WARNING, "The bytecode library [" + requested + "], selected by the system property ["
                    + ASM_SERVICE + "], is not available. [" + getName(provider) + "] is used instead.", failures.get(0));
        }
        return provider;
    }

    /** Only created for a message, see {@code JavaVersions}. */
    private static System.Logger log() {
        return System.getLogger("org.eclipse.persistence.asm");
    }

    static void checkApiVersion(ASMProvider provider) {
        int version = provider.getApiVersion();
        if (version != ASMProvider.API_VERSION) {
            throw new IllegalStateException("The library org.eclipse.persistence.classfile does not fit this version of"
                    + " EclipseLink, use " + (version < ASMProvider.API_VERSION ? "a newer" : "an older")
                    + " library. It has version [" + version + "] of ASMProvider, EclipseLink has ["
                    + ASMProvider.API_VERSION + "].");
        }
    }

    static String getName(ASMProvider provider) {
        return provider instanceof OW2Provider ? ASM_SERVICE_OW2 : ASM_SERVICE_CLASSFILE;
    }

    /** Weaving needs {@code asm-commons} too, and a version of ASM which knows the API level in use. */
    private static boolean isOW2Complete() {
        ClassLoader loader = ASMFactory.class.getClassLoader();
        try {
            Class<?> adder = Class.forName("org.objectweb.asm.commons.SerialVersionUIDAdder", false, loader);
            Class.forName("org.objectweb.asm.Opcodes", false, loader).getField("ASM9");
            return isReadable(adder);
        } catch (ReflectiveOperationException | LinkageError | SecurityException e) {
            return false;
        }
    }

    /** A named module finds the classes on the class path, but must not use them. */
    private static boolean isReadable(Class<?> type) {
        return ASMFactory.class.getModule().canRead(type.getModule());
    }

    private static ASMProvider createOW2Provider(List<Throwable> failures) {
        try {
            if (!isReadable(Class.forName("org.objectweb.asm.ClassVisitor"))) {
                failures.add(new IllegalStateException("ASM is on the class path, but EclipseLink is a module and can"
                        + " only use it as a resolved module."));
                return null;
            }
            return new OW2Provider();
        } catch (ClassNotFoundException | LinkageError e) {
            failures.add(e);
            return null;
        }
    }

    /**
     * The library depends on EclipseLink and is not known when EclipseLink is compiled. It is found by its name and not
     * by a {@link java.util.ServiceLoader}, because that does not work between OSGi bundles.
     */
    private static ASMProvider createClassFileProvider(List<Throwable> failures) {
        try {
            ASMProvider provider = (ASMProvider) findClassFileProvider().getConstructor().newInstance();
            checkApiVersion(provider);
            return provider;
        } catch (IllegalStateException e) {
            failures.add(e);
            return null;
        } catch (ReflectiveOperationException | LinkageError | ClassCastException | SecurityException e) {
            // a LinkageError if the JVM is older than Java SE 24, a ClassCastException if a parent class loader has
            // the library together with another EclipseLink
            failures.add(e);
            return null;
        }
    }

    /**
     * EclipseLink does not read the module of the library. If each module has its own class loader, only the one of the
     * library finds the class.
     */
    private static Class<?> findClassFileProvider() throws ClassNotFoundException {
        ClassLoader own = ASMFactory.class.getClassLoader();
        ModuleLayer layer = ASMFactory.class.getModule().getLayer();
        ClassLoader loader = layer == null ? own : layer.findModule("org.eclipse.persistence.classfile")
                .map(Module::getClassLoader).orElse(own);
        return Class.forName("org.eclipse.persistence.classfile.ClassFileProvider", true, loader);
    }
}
