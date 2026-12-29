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


final class AnnotationVisitorImpl extends org.eclipse.persistence.asm.AnnotationVisitor {

    private final class DelegatingAnnotationVisitor extends CFAnnotationVisitor {

        public DelegatingAnnotationVisitor() {
            super();
        }

        public DelegatingAnnotationVisitor(final CFAnnotationVisitor annotationVisitor) {
            super(annotationVisitor);
        }

        @Override
        public void visit(String name, Object value) {
            if (customAnnotationVisitor == null) {
                super.visit(name, value);
            } else {
                customAnnotationVisitor.visit(name, value);
            }
        }

        @Override
        public void visitEnum(String name, String desc, String value) {
            if (customAnnotationVisitor == null) {
                super.visitEnum(name, desc, value);
            } else {
                customAnnotationVisitor.visitEnum(name, desc, value);
            }
        }

        @Override
        public CFAnnotationVisitor visitAnnotation(final String name, final String descriptor) {
            if (customAnnotationVisitor == null) {
                return super.visitAnnotation(name, descriptor);
            } else {
                org.eclipse.persistence.asm.AnnotationVisitor annotationVisitor = customAnnotationVisitor.visitAnnotation(name, descriptor);
                //In case of lazy like org.eclipse.persistence.internal.jpa.metadata.accessors.objects.MetadataClass.m_isLazy == true annotationVisitor is null
                return (annotationVisitor != null) ? annotationVisitor.unwrap() : null;
            }
        }

        @Override
        public CFAnnotationVisitor visitArray(String name) {
            if (customAnnotationVisitor == null) {
                return super.visitArray(name);
            } else {
                org.eclipse.persistence.asm.AnnotationVisitor annotationVisitor = customAnnotationVisitor.visitArray(name);
                //In case of lazy like org.eclipse.persistence.internal.jpa.metadata.accessors.objects.MetadataClass.m_isLazy == true annotationVisitor is null
                return (annotationVisitor != null) ? annotationVisitor.unwrap() : null;
            }
        }

        @Override
        public void visitEnd() {
            if (customAnnotationVisitor == null) {
                super.visitEnd();
            } else {
                //should lead into infinite loop if visitEnd() is not implemented in customClassVisitor
                customAnnotationVisitor.visitEnd();
            }
        }
    }

    CFAnnotationVisitor cfAnnotationVisitor;

    public AnnotationVisitorImpl(final int api) {
        this.cfAnnotationVisitor = new DelegatingAnnotationVisitor();
    }

    public AnnotationVisitorImpl(final int api, final org.eclipse.persistence.asm.AnnotationVisitor annotationVisitor) {
        this.cfAnnotationVisitor = new DelegatingAnnotationVisitor(annotationVisitor.unwrap());
    }

    public AnnotationVisitorImpl(CFAnnotationVisitor annotationVisitor) {
        this.cfAnnotationVisitor = annotationVisitor;
    }

    @Override
    public void visit(String name, Object value) {
        this.cfAnnotationVisitor.visit(name, value);
    }

    @Override
    public void visitEnum(String name, String desc, String value) {
        this.cfAnnotationVisitor.visitEnum(name, desc, value);
    }

    @Override
    public org.eclipse.persistence.asm.AnnotationVisitor visitAnnotation(String name, String desc) {
        return new AnnotationVisitorImpl(this.cfAnnotationVisitor.visitAnnotation(name, desc));
    }

    @Override
    public org.eclipse.persistence.asm.AnnotationVisitor visitArray(String name) {
        return new AnnotationVisitorImpl(this.cfAnnotationVisitor.visitArray(name));
    }

    @Override
    public void visitEnd() {
        this.cfAnnotationVisitor.visitEnd();
    }

    @Override
    @SuppressWarnings({"unchecked"})
    public <T> T unwrap() {
        return (T) this.cfAnnotationVisitor;
    }
}
