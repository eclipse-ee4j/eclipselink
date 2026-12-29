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

package org.eclipse.persistence.classfile;

import org.eclipse.persistence.asm.ASMProvider;
import org.eclipse.persistence.asm.AnnotationVisitor;
import org.eclipse.persistence.asm.ClassReader;
import org.eclipse.persistence.asm.ClassVisitor;
import org.eclipse.persistence.asm.ClassWriter;
import org.eclipse.persistence.asm.FieldVisitor;
import org.eclipse.persistence.asm.Label;
import org.eclipse.persistence.asm.MethodVisitor;
import org.eclipse.persistence.asm.SerialVersionUIDAdder;
import org.eclipse.persistence.asm.Type;

import java.io.IOException;
import java.io.InputStream;

/**
 * Lets EclipseLink use the {@code java.lang.classfile} API of the running JVM instead of ASM.
 * {@link org.eclipse.persistence.asm.ASMFactory} finds this class by its name.
 */
public final class ClassFileProvider implements ASMProvider {

    public ClassFileProvider() {
    }

    @Override
    public int getApiVersion() {
        return API_VERSION;
    }

    @Override
    public int getLatestClassVersion() {
        return Runtime.version().feature() + 44;
    }

    @Override
    public String getLatestJavaVersion() {
        return String.valueOf(Runtime.version().feature());
    }

    @Override
    public String getTypeClassName(Object value) {
        return TypeImpl.toClassName(value);
    }

    @Override
    public AnnotationVisitor createAnnotationVisitor(int api) {
        return new AnnotationVisitorImpl(api);
    }

    @Override
    public AnnotationVisitor createAnnotationVisitor(int api, AnnotationVisitor annotationVisitor) {
        return new AnnotationVisitorImpl(api, annotationVisitor);
    }

    @Override
    public FieldVisitor createFieldVisitor(int api) {
        return new FieldVisitorImpl(api);
    }

    @Override
    public FieldVisitor createFieldVisitor(int api, FieldVisitor fieldVisitor) {
        return new FieldVisitorImpl(api, fieldVisitor);
    }

    @Override
    public MethodVisitor createMethodVisitor(int api) {
        return new MethodVisitorImpl(api);
    }

    @Override
    public MethodVisitor createMethodVisitor(int api, MethodVisitor methodVisitor) {
        return new MethodVisitorImpl(api, methodVisitor);
    }

    @Override
    public ClassVisitor createClassVisitor(int api) {
        return new ClassVisitorImpl(api);
    }

    @Override
    public ClassVisitor createClassVisitor(int api, ClassVisitor classVisitor) {
        return new ClassVisitorImpl(api, classVisitor);
    }

    @Override
    public ClassReader createClassReader(InputStream inputStream) throws IOException {
        return new ClassReaderImpl(inputStream);
    }

    @Override
    public ClassReader createClassReader(byte[] classFileBuffer, int classFileOffset, int classFileLength) throws IOException {
        return new ClassReaderImpl(classFileBuffer, classFileOffset, classFileLength);
    }

    // frames and sizes are always computed, so there is no use for the flags

    @Override
    public ClassWriter createClassWriter(int flags, ClassLoader loader) {
        return new ClassWriterImpl(loader);
    }

    @Override
    public ClassWriter createClassWriter(ClassReader classReader, int flags) {
        return new ClassWriterImpl(null);
    }

    @Override
    public Type createType(Class<?> clazz) {
        return new TypeImpl(clazz);
    }

    @Override
    public Type createType(String typeDescriptor) {
        return new TypeImpl(typeDescriptor);
    }

    @Override
    public Type createVoidType() {
        return new TypeImpl((Class<?>) null);
    }

    @Override
    public Label createLabel() {
        return new LabelImpl();
    }

    @Override
    public SerialVersionUIDAdder createSerialVersionUIDAdder(ClassVisitor classVisitor) {
        return new SerialVersionUIDAdderImpl(classVisitor);
    }
}
