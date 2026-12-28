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

/**
 * Creates the bytecode visitors, readers and writers. They use the ASM library.
 */
public class ASMFactory {

    public final static String ASM_SERVICE_OW2 = "ow2";

    private final static ASMProvider PROVIDER;

    // Should be changed in case of ASM upgrade
    public final static int ASM_API_SELECTED = Opcodes.ASM_API_SELECTED;
    public final static int JAVA_CLASS_LATEST_VERSION;
    public final static String JAVA_LATEST_VERSION;

    static {
        ASMProvider provider = null;
        try {
            provider = createProvider();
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
        return provider().createClassWriter(flags);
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

    public static String getAsmService() {
        provider();
        return ASM_SERVICE_OW2;
    }

    /**
     * Class name of a type found as an annotation value, {@code null} if the value is not a type.
     */
    static String getTypeClassName(Object value) {
        return provider().getTypeClassName(value);
    }

    private static ASMProvider provider() {
        return PROVIDER != null ? PROVIDER : createProvider();
    }

    /**
     * @throws NoClassDefFoundError if there is no bytecode library. It is not an exception, because some callers
     * catch those and go on without the metadata or the class.
     */
    private static ASMProvider createProvider() {
        try {
            Module asm = Class.forName("org.objectweb.asm.ClassVisitor").getModule();
            if (!ASMFactory.class.getModule().canRead(asm)) {
                throw new ClassNotFoundException("org.objectweb.asm.ClassVisitor is in " + asm + ", which is not read by "
                        + ASMFactory.class.getModule());
            }
            return new OW2Provider();
        } catch (ClassNotFoundException | LinkageError e) {
            NoClassDefFoundError error = new NoClassDefFoundError("No bytecode library is available."
                    + " EclipseLink needs ASM on the class path or as a resolved module.");
            error.initCause(e);
            throw error;
        }
    }
}
