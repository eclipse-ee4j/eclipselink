/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation. All rights reserved.
 * Copyright (c) 2023, 2026 Oracle and/or its affiliates. All rights reserved.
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
package org.eclipse.persistence.classfile;

import org.eclipse.persistence.asm.AnnotationVisitor;
import org.eclipse.persistence.asm.FieldVisitor;
import org.eclipse.persistence.asm.MethodVisitor;
import org.eclipse.persistence.asm.Opcodes;

final class ClassWriterImpl extends org.eclipse.persistence.asm.ClassWriter {

    private final class DelegatingClassWriter extends CFClassWriter {

        public DelegatingClassWriter(final ClassLoader loader) {
            super(loader);
        }

        public CFAnnotationVisitor visitAnnotationSuper(final String descriptor, final boolean visible) {
            return super.visitAnnotation(descriptor, visible);
        }

        public CFFieldVisitor visitFieldSuper(int access, String name, String desc, String signature, Object value) {
            return super.visitField(access, name, desc, signature, value);
        }

        public CFMethodVisitor visitMethodSuper(int access, String name, String desc, String signature, String[] exceptions) {
            return super.visitMethod(access, name, desc, signature, exceptions);
        }

        @Override
        public byte[] toByteArray() {
            if (customClassWriter == null) {
                return super.toByteArray();
            } else {
                return customClassWriter.toByteArray();
            }
        }

        public byte[] toByteArraySuper() {
            return super.toByteArray();
        }
    }

    private final DelegatingClassWriter cfClassWriter;

    /**
     * @param loader loader used to find the class files of referenced classes, may be {@code null}
     */
    public ClassWriterImpl(final ClassLoader loader) {
        this.cfClassWriter = new DelegatingClassWriter(loader);
    }

    /**
     * Not used by this provider: the ClassFile API finds common super classes itself.
     */
    @Override
    public String getCommonSuperClass(final String type1, final String type2) {
        throw new UnsupportedOperationException();
    }

    @Override
    public void visit(final int access, final String name, final String signature, final String superName, final String[] interfaces) {
        this.visit(Opcodes.JAVA_CLASS_VERSION, access, name, signature, superName, interfaces);
    }

    @Override
    public void visit(final int version, final int access, final String name, final String signature, final String superName, final String[] interfaces) {
        this.cfClassWriter.visit(version, access, name, signature, superName, interfaces);
    }

    @Override
    public AnnotationVisitor visitAnnotation(String descriptor, boolean visible) {
        return new AnnotationVisitorImpl(cfClassWriter.visitAnnotation(descriptor, visible));
    }

    @Override
    public void visitInnerClass(String name, String outerName, String innerName, int access) {
        cfClassWriter.visitInnerClass(name, outerName, innerName, access);
    }

    @Override
    public void visitInnerClassSuper(String name, String outerName, String innerName, int access) {
        cfClassWriter.visitInnerClass(name, outerName, innerName, access);
    }

    @Override
    public AnnotationVisitor visitAnnotationSuper(String descriptor, boolean visible) {
        return new AnnotationVisitorImpl(cfClassWriter.visitAnnotationSuper(descriptor, visible));
    }

    @Override
    public FieldVisitor visitField(final int access, final String name, final String descriptor, final String signature, final Object value) {
        return new FieldVisitorImpl(cfClassWriter.visitField(access, name, descriptor, signature, value));
    }

    @Override
    public FieldVisitor visitFieldSuper(final int access, final String name, final String descriptor, final String signature, final Object value) {
        return new FieldVisitorImpl(cfClassWriter.visitFieldSuper(access, name, descriptor, signature, value));
    }

    @Override
    public MethodVisitor visitMethod(final int access, final String name, final String descriptor, final String signature, final String[] exceptions) {
        return new MethodVisitorImpl(cfClassWriter.visitMethod(access, name, descriptor, signature, exceptions));
    }

    @Override
    public MethodVisitor visitMethodSuper(final int access, final String name, final String descriptor, final String signature, final String[] exceptions) {
        return new MethodVisitorImpl(cfClassWriter.visitMethodSuper(access, name, descriptor, signature, exceptions));
    }

    @Override
    public void visitEnd() {
        cfClassWriter.visitEnd();
    }

    @Override
    public byte[] toByteArray() {
        return cfClassWriter.toByteArray();
    }

    @Override
    public byte[] toByteArraySuper() {
        return cfClassWriter.toByteArraySuper();
    }

    @Override
    @SuppressWarnings({"unchecked"})
    public <T> T unwrap() {
        return (T)this.cfClassWriter;
    }
}
