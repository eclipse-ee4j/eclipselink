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

import java.lang.classfile.FieldElement;

/**
 * Receives the content of a field and forwards it to an optional next visitor.
 */
abstract class CFFieldVisitor {

    private final CFFieldVisitor next;

    protected CFFieldVisitor() {
        this(null);
    }

    protected CFFieldVisitor(CFFieldVisitor next) {
        this.next = next;
    }

    public CFAnnotationVisitor visitAnnotation(String descriptor, boolean visible) {
        return next != null ? next.visitAnnotation(descriptor, visible) : null;
    }

    void visitOther(FieldElement element) {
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
