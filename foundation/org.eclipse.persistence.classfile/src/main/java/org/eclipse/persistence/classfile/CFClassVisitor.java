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

import java.lang.classfile.ClassElement;

/**
 * Receives the content of a class and forwards it to an optional next visitor.
 */
abstract class CFClassVisitor {

    private final CFClassVisitor next;

    protected CFClassVisitor() {
        this(null);
    }

    protected CFClassVisitor(CFClassVisitor next) {
        this.next = next;
    }

    public void visit(int version, int access, String name, String signature, String superName, String[] interfaces) {
        if (next != null) {
            next.visit(version, access, name, signature, superName, interfaces);
        }
    }

    public void visitInnerClass(String name, String outerName, String innerName, int access) {
        if (next != null) {
            next.visitInnerClass(name, outerName, innerName, access);
        }
    }

    public CFAnnotationVisitor visitAnnotation(String descriptor, boolean visible) {
        return next != null ? next.visitAnnotation(descriptor, visible) : null;
    }

    public CFFieldVisitor visitField(int access, String name, String descriptor, String signature, Object value) {
        return next != null ? next.visitField(access, name, descriptor, signature, value) : null;
    }

    public CFMethodVisitor visitMethod(int access, String name, String descriptor, String signature, String[] exceptions) {
        return next != null ? next.visitMethod(access, name, descriptor, signature, exceptions) : null;
    }

    void visitOther(ClassElement element) {
        if (next != null) {
            next.visitOther(element);
        }
    }

    public void visitEnd() {
        if (next != null) {
            next.visitEnd();
        }
    }
}
