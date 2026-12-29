/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation. All rights reserved.
 * Copyright (c) 2023 Oracle and/or its affiliates. All rights reserved.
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

final class FieldVisitorImpl extends org.eclipse.persistence.asm.FieldVisitor {

    private final class DelegatingFieldVisitor extends CFFieldVisitor {

        public DelegatingFieldVisitor() {
            super();
        }

        public DelegatingFieldVisitor(final CFFieldVisitor fieldVisitor) {
            super(fieldVisitor);
        }

        @Override
        public CFAnnotationVisitor visitAnnotation(final String descriptor, final boolean visible) {
            if (customFieldVisitor == null) {
                return super.visitAnnotation(descriptor, visible);
            } else {
                AnnotationVisitor annotationVisitor = customFieldVisitor.visitAnnotation(descriptor, visible);
                //In case of lazy like org.eclipse.persistence.internal.jpa.metadata.accessors.objects.MetadataClass.m_isLazy == true annotationVisitor is null
                return (annotationVisitor != null) ? annotationVisitor.unwrap() : null;
            }
        }

        @Override
        public void visitEnd() {
            if (customFieldVisitor == null) {
                super.visitEnd();
            } else {
                //should lead into infinite loop if visitEnd() is not implemented in customClassVisitor
                customFieldVisitor.visitEnd();
            }
        }
    }

    CFFieldVisitor cfFieldVisitor;

    public FieldVisitorImpl(CFFieldVisitor fieldVisitor) {
        this.cfFieldVisitor = fieldVisitor;
    }

    public FieldVisitorImpl(final int api) {
        this.cfFieldVisitor = new DelegatingFieldVisitor();
    }

    public FieldVisitorImpl(final int api, final org.eclipse.persistence.asm.FieldVisitor fieldVisitor) {
        this.cfFieldVisitor = new DelegatingFieldVisitor((fieldVisitor != null) ? fieldVisitor.unwrap() : null);
    }

    @Override
    public void visitEnd() {
        this.cfFieldVisitor.visitEnd();
    }

    @Override
    public AnnotationVisitor visitAnnotation(final String descriptor, final boolean visible) {
        return new AnnotationVisitorImpl(this.cfFieldVisitor.visitAnnotation(descriptor, visible));
    }

    @Override
    @SuppressWarnings({"unchecked"})
    public <T> T unwrap() {
        return (T)this.cfFieldVisitor;
    }
}
