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

package org.eclipse.persistence.asm;

import java.io.IOException;
import java.io.InputStream;

/**
 * Implementation of the classes in {@link org.eclipse.persistence.asm} on top of one bytecode library.
 * <p>
 * <b>INTERNAL:</b> It is public because the provider which uses the ClassFile API is in a library of its own.
 */
public interface ASMProvider {

    /**
     * Version of this interface and of the classes in this package which a provider extends. It has to be increased with
     * every change of them, because the library with the ClassFile API is released separately.
     */
    int API_VERSION = 1;

    /**
     * The {@link #API_VERSION} the provider was compiled with. Implementations return the constant, which the compiler
     * copies into them.
     */
    int getApiVersion();

    /** Latest class file version which can be used on the running JVM. */
    int getLatestClassVersion();

    /** Latest Java SE version known to the bytecode library. */
    String getLatestJavaVersion();

    /**
     * Class name of a type found as an annotation value.
     *
     * @return the class name or {@code null} if {@code value} is not a type of this provider
     */
    String getTypeClassName(Object value);

    AnnotationVisitor createAnnotationVisitor(int api);

    AnnotationVisitor createAnnotationVisitor(int api, AnnotationVisitor annotationVisitor);

    FieldVisitor createFieldVisitor(int api);

    FieldVisitor createFieldVisitor(int api, FieldVisitor fieldVisitor);

    MethodVisitor createMethodVisitor(int api);

    MethodVisitor createMethodVisitor(int api, MethodVisitor methodVisitor);

    ClassVisitor createClassVisitor(int api);

    ClassVisitor createClassVisitor(int api, ClassVisitor classVisitor);

    ClassReader createClassReader(InputStream inputStream) throws IOException;

    ClassReader createClassReader(byte[] classFileBuffer, int classFileOffset, int classFileLength) throws IOException;

    /**
     * @param loader loader which finds the class files of the classes referenced by the written class,
     *               may be {@code null}. Providers leaving that to
     *               {@link ClassWriter#getCommonSuperClass(String, String)} do not use it.
     */
    ClassWriter createClassWriter(int flags, ClassLoader loader);

    ClassWriter createClassWriter(ClassReader classReader, int flags);

    Type createType(Class<?> clazz);

    Type createType(String typeDescriptor);

    Type createVoidType();

    Label createLabel();

    SerialVersionUIDAdder createSerialVersionUIDAdder(ClassVisitor classVisitor);
}
