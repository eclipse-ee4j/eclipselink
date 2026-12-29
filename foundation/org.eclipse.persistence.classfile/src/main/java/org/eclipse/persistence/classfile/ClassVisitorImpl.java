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

final class ClassVisitorImpl extends org.eclipse.persistence.asm.ClassVisitor {

    private final class DelegatingClassVisitor extends CFClassVisitor {

        public DelegatingClassVisitor() {
            super();
        }

        public DelegatingClassVisitor(final CFClassVisitor classVisitor) {
            super(classVisitor);
        }

        @Override
        public void visit(int version, int access, String name, String signature, String superName, String[] interfaces) {
            if (customClassVisitor == null) {
                super.visit(version, access, name, signature, superName, interfaces);
            } else {
                customClassVisitor.visit(version, access, name, signature, superName, interfaces);
            }
        }

        public void visitSuper(int version, int access, String name, String signature, String superName, String[] interfaces) {
            super.visit(version, access, name, signature, superName, interfaces);
        }

        @Override
        public void visitInnerClass(String name, String outerName, String innerName, int access) {
            if (customClassVisitor == null) {
                super.visitInnerClass(name, outerName, innerName, access);
            } else {
                customClassVisitor.visitInnerClass(name, outerName, innerName, access);
            }
        }

        public void visitInnerClassSuper(String name, String outerName, String innerName, int access) {
            super.visitInnerClass(name, outerName, innerName, access);
        }

        @Override
        public CFAnnotationVisitor visitAnnotation(final String descriptor, final boolean visible) {
            if (customClassVisitor == null) {
                return super.visitAnnotation(descriptor, visible);
            } else {
                AnnotationVisitor annotationVisitor = customClassVisitor.visitAnnotation(descriptor, visible);
                //In case of lazy like org.eclipse.persistence.internal.jpa.metadata.accessors.objects.MetadataClass.m_isLazy == true annotationVisitor is null
                return (annotationVisitor != null) ? annotationVisitor.unwrap() : null;
            }
        }

        public CFAnnotationVisitor visitAnnotationSuper(final String descriptor, final boolean visible) {
            return super.visitAnnotation(descriptor, visible);
        }

        @Override
        public CFFieldVisitor visitField(int access, String name, String desc, String signature, Object value) {
            if (customClassVisitor == null) {
                return super.visitField(access, name, desc, signature, value);
            } else {
                FieldVisitor fieldVisitor = customClassVisitor.visitField(access, name, desc, signature, value);
                //In case of lazy like org.eclipse.persistence.internal.jpa.metadata.accessors.objects.MetadataClass.m_isLazy == true fieldVisitor is null
                return (fieldVisitor != null) ? fieldVisitor.unwrap() : null;
            }
        }

        public CFFieldVisitor visitFieldSuper(int access, String name, String desc, String signature, Object value) {
            return super.visitField(access, name, desc, signature, value);
        }

        @Override
        public CFMethodVisitor visitMethod(int access, String name, String desc, String signature, String[] exceptions) {
            if (customClassVisitor == null) {
                return super.visitMethod(access, name, desc, signature, exceptions);
            } else {
                MethodVisitor methodVisitor = customClassVisitor.visitMethod(access, name, desc, signature, exceptions);
                //In case of lazy like org.eclipse.persistence.internal.jpa.metadata.accessors.objects.MetadataClass.m_isLazy == true methodVisitor is null
                return (methodVisitor != null) ? methodVisitor.unwrap() : null;
            }
        }

        public CFMethodVisitor visitMethodSuper(int access, String name, String desc, String signature, String[] exceptions) {
            return super.visitMethod(access, name, desc, signature, exceptions);
        }

        @Override
        public  void visitEnd() {
            super.visitEnd();
            if (customClassVisitor != null) {
                //should lead into infinite loop if visitEnd() is not implemented in customClassVisitor
                customClassVisitor.visitEnd();
            }
        }
    }

    private final DelegatingClassVisitor cfClassVisitor;

    public ClassVisitorImpl(final int api) {
        super.cv = this;
        this.cfClassVisitor = new DelegatingClassVisitor();
    }

    public ClassVisitorImpl(final int api, final org.eclipse.persistence.asm.ClassVisitor classVisitor) {
        super.cv = this;
        this.cfClassVisitor = new DelegatingClassVisitor(classVisitor.unwrap());
    }

    @Override
    public void visit(int version, int access, String name, String signature, String superName, String[] interfaces) {
        this.cfClassVisitor.visit(version, access, name, signature, superName, interfaces);
    }

    @Override
    public void visitSuper(int version, int access, String name, String signature, String superName, String[] interfaces) {
        this.cfClassVisitor.visitSuper(version, access, name, signature, superName, interfaces);
    }

    @Override
    public void visitInnerClass(String name, String outerName, String innerName, int access) {
        this.cfClassVisitor.visitInnerClass(name, outerName, innerName, access);
    }

    @Override
    public void visitInnerClassSuper(String name, String outerName, String innerName, int access) {
        this.cfClassVisitor.visitInnerClassSuper(name, outerName, innerName, access);
    }

    @Override
    public AnnotationVisitor visitAnnotation(final String descriptor, final boolean visible) {
        return new AnnotationVisitorImpl(this.cfClassVisitor.visitAnnotation(descriptor, visible));
    }

    @Override
    public AnnotationVisitor visitAnnotationSuper(final String descriptor, final boolean visible) {
        return new AnnotationVisitorImpl(this.cfClassVisitor.visitAnnotationSuper(descriptor, visible));
    }

    @Override
    public FieldVisitor visitField(int access, String name, String desc, String signature, Object value) {
        return new FieldVisitorImpl(this.cfClassVisitor.visitField(access, name, desc, signature, value));
    }

    @Override
    public FieldVisitor visitFieldSuper(int access, String name, String desc, String signature, Object value) {
        return new FieldVisitorImpl(this.cfClassVisitor.visitFieldSuper(access, name, desc, signature, value));
    }

    @Override
    public MethodVisitor visitMethod(int access, String name, String desc, String signature, String[] exceptions) {
        return new MethodVisitorImpl(this.cfClassVisitor.visitMethod(access, name, desc, signature, exceptions));
    }

    @Override
    public MethodVisitor visitMethodSuper(int access, String name, String desc, String signature, String[] exceptions) {
        return new MethodVisitorImpl(this.cfClassVisitor.visitMethodSuper(access, name, desc, signature, exceptions));
    }

    @Override
    public  void visitEnd() {
        this.cfClassVisitor.visitEnd();
    }

    @Override
    @SuppressWarnings({"unchecked"})
    public <T> T unwrap() {
        return (T)this.cfClassVisitor;
    }
}
