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

/**
 * Receives the content of an annotation and forwards it to an optional next visitor.
 */
abstract class CFAnnotationVisitor {

    private final CFAnnotationVisitor next;

    protected CFAnnotationVisitor() {
        this(null);
    }

    protected CFAnnotationVisitor(CFAnnotationVisitor next) {
        this.next = next;
    }

    public void visit(String name, Object value) {
        if (next != null) {
            next.visit(name, value);
        }
    }

    public void visitEnum(String name, String descriptor, String value) {
        if (next != null) {
            next.visitEnum(name, descriptor, value);
        }
    }

    public CFAnnotationVisitor visitAnnotation(String name, String descriptor) {
        return next != null ? next.visitAnnotation(name, descriptor) : null;
    }

    public CFAnnotationVisitor visitArray(String name) {
        return next != null ? next.visitArray(name) : null;
    }

    public void visitEnd() {
        if (next != null) {
            next.visitEnd();
        }
    }
}
