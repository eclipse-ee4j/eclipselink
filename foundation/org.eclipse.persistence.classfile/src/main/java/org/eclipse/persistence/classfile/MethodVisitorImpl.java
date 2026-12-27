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
import org.eclipse.persistence.asm.Attribute;
import org.eclipse.persistence.asm.Label;

import java.util.Arrays;

final class MethodVisitorImpl extends org.eclipse.persistence.asm.MethodVisitor {

    private final class DelegatingMethodVisitor extends CFMethodVisitor {

        public DelegatingMethodVisitor() {
            super();
        }

        public DelegatingMethodVisitor(final CFMethodVisitor methodVisitor) {
            super(methodVisitor);
        }

        @Override
        public CFAnnotationVisitor visitAnnotation(final String descriptor, final boolean visible) {
            if (customMethodVisitor == null) {
                return super.visitAnnotation(descriptor, visible);
            } else {
                AnnotationVisitor annotationVisitor = customMethodVisitor.visitAnnotation(descriptor, visible);
                //In case of lazy like org.eclipse.persistence.internal.jpa.metadata.accessors.objects.MetadataClass.m_isLazy == true annotationVisitor is null
                return (annotationVisitor != null) ? annotationVisitor.unwrap() : null;
            }
        }

        @Override
        public void visitInsn(final int opcode) {
            if (customMethodVisitor == null) {
                super.visitInsn(opcode);
            } else {
                customMethodVisitor.visitInsn(opcode);
            }
        }

        public void visitInsnSuper(final int opcode) {
            super.visitInsn(opcode);
        }

        @Override
        public void visitIntInsn(final int opcode, final int operand) {
            if (customMethodVisitor == null) {
                super.visitIntInsn(opcode, operand);
            } else {
                customMethodVisitor.visitIntInsn(opcode, operand);
            }
        }

        public void visitIntInsnSuper(final int opcode, final int operand) {
            super.visitIntInsn(opcode, operand);
        }

        @Override
        public void visitVarInsn(final int opcode, final int var) {
            if (customMethodVisitor == null) {
                super.visitVarInsn(opcode, var);
            } else {
                customMethodVisitor.visitVarInsn(opcode, var);
            }
        }

        public void visitVarInsnSuper(final int opcode, final int var) {
            super.visitVarInsn(opcode, var);
        }

        @Override
        public void visitTypeInsn(final int opcode, final String desc) {
            if (customMethodVisitor == null) {
                super.visitTypeInsn(opcode, desc);
            } else {
                customMethodVisitor.visitTypeInsn(opcode, desc);
            }
        }

        public void visitTypeInsnSuper(final int opcode, final String desc) {
            super.visitTypeInsn(opcode, desc);
        }

        @Override
        public void visitFieldInsn(final int opcode, final String owner, final String name, final String descriptor) {
            if (customMethodVisitor == null) {
                super.visitFieldInsn(opcode, owner, name, descriptor);
            } else {
                customMethodVisitor.visitFieldInsn(opcode, owner, name, descriptor);
            }
        }

        public void visitFieldInsnSuper(final int opcode, final String owner, final String name, final String descriptor) {
            super.visitFieldInsn(opcode, owner, name, descriptor);
        }

        @Override
        public void visitMethodInsn(final int opcode, final String owner, final String name, final String desc, boolean intf) {
            if (customMethodVisitor == null) {
                super.visitMethodInsn(opcode, owner, name, desc, intf);
            } else {
                customMethodVisitor.visitMethodInsn(opcode, owner, name, desc, intf);
            }
        }

        public void visitMethodInsnSuper(final int opcode, final String owner, final String name, final String desc, boolean intf) {
            super.visitMethodInsn(opcode, owner, name, desc, intf);
        }

        @Override
        public void visitJumpInsn(final int opcode, final CFLabel label) {
            if (customMethodVisitor == null) {
                super.visitJumpInsn(opcode, label);
            } else {
                customMethodVisitor.visitJumpInsn(opcode, new LabelImpl(label));
            }
        }

        public void visitJumpInsnSuper(final int opcode, final CFLabel label) {
            super.visitJumpInsn(opcode, label);
        }

        @Override
        public void visitLabel(final CFLabel label) {
            if (customMethodVisitor == null) {
                super.visitLabel(label);
            } else {
                customMethodVisitor.visitLabel(new LabelImpl(label));
            }
        }

        public void visitLabelSuper(final CFLabel label) {
            super.visitLabel(label);
        }

        @Override
        public void visitLdcInsn(final Object cst) {
            if (customMethodVisitor == null) {
                super.visitLdcInsn(cst);
            } else {
                customMethodVisitor.visitLdcInsn(cst);
            }
        }

        public void visitLdcInsnSuper(final Object cst) {
            super.visitLdcInsn(cst);
        }

        @Override
        public void visitIincInsn(final int var, final int increment) {
            if (customMethodVisitor == null) {
                super.visitIincInsn(var, increment);
            } else {
                customMethodVisitor.visitIincInsn(var, increment);
            }
        }

        public void visitIincInsnSuper(final int var, final int increment) {
            super.visitIincInsn(var, increment);
        }

        @Override
        public void visitTableSwitchInsn(final int min, final int max, final CFLabel dflt, final CFLabel... labels) {
            if (customMethodVisitor == null) {
                super.visitTableSwitchInsn(min, max, dflt, labels);
            } else {
                LabelImpl[] labelsImpl = Arrays.stream(labels).map(value -> new LabelImpl(value)).toArray(size -> new LabelImpl[size]);
                customMethodVisitor.visitTableSwitchInsn(min, max, new LabelImpl(dflt), labelsImpl);
            }
        }

        public void visitTableSwitchInsnSuper(final int min, final int max, final CFLabel dflt, final CFLabel... labels) {
            super.visitTableSwitchInsn(min, max, dflt, labels);
        }

        @Override
        public void visitLookupSwitchInsn(final CFLabel dflt, final int[] keys, final CFLabel[] labels) {
            if (customMethodVisitor == null) {
                super.visitLookupSwitchInsn(dflt, keys, labels);
            } else {
                LabelImpl[] labelsImpl = Arrays.stream(labels).map(value -> new LabelImpl(value)).toArray(size -> new LabelImpl[size]);
                customMethodVisitor.visitLookupSwitchInsn (new LabelImpl(dflt), keys, labelsImpl);
            }
        }

        public void visitLookupSwitchInsnSuper(final CFLabel dflt, final int[] keys, final CFLabel[] labels) {
            super.visitLookupSwitchInsn(dflt, keys, labels);
        }

        @Override
        public void visitMultiANewArrayInsn(final String desc, final int dims) {
            if (customMethodVisitor == null) {
                super.visitMultiANewArrayInsn(desc, dims);
            } else {
                customMethodVisitor.visitMultiANewArrayInsn (desc, dims);
            }
        }

        public void visitMultiANewArrayInsnSuper(final String desc, final int dims) {
            super.visitMultiANewArrayInsn(desc, dims);
        }

        @Override
        public void visitTryCatchBlock(final CFLabel start, final CFLabel end,final CFLabel handler, final String type) {
            if (customMethodVisitor == null) {
                super.visitTryCatchBlock(start, end, handler, type);
            } else {
                customMethodVisitor.visitTryCatchBlock(new LabelImpl(start), new LabelImpl(end), new LabelImpl(handler), type);
            }
        }

        public void visitTryCatchBlockSuper(final CFLabel start, final CFLabel end,final CFLabel handler, final String type) {
                super.visitTryCatchBlock(start, end, handler, type);
        }

        @Override
        public void visitMaxs(final int maxStack, final int maxLocals) {
            if (customMethodVisitor == null) {
                super.visitMaxs(maxStack, maxLocals);
            } else {
                customMethodVisitor.visitMaxs(maxStack, maxLocals);
            }
        }

        public void visitMaxsSuper(final int maxStack, final int maxLocals) {
            super.visitMaxs(maxStack, maxLocals);
        }

        @Override
        public void visitLocalVariable(final String name, final String desc, String signature, final CFLabel start, final CFLabel end, final int index) {
            if (customMethodVisitor == null) {
                super.visitLocalVariable(name, desc, signature, start, end, index);
            } else {
                customMethodVisitor.visitLocalVariable(name, desc, signature, new LabelImpl(start), new LabelImpl(end), index);
            }
        }

        public void visitLocalVariableSuper(final String name, final String desc, String signature, final CFLabel start, final CFLabel end, final int index) {
            super.visitLocalVariable(name, desc, signature, start, end, index);
        }

        @Override
        public void visitLineNumber(final int line, final CFLabel start) {
            if (customMethodVisitor == null) {
                super.visitLineNumber(line, start);
            } else {
                customMethodVisitor.visitLineNumber(line, new LabelImpl(start));
            }
        }

        public void visitLineNumberSuper(final int line, final CFLabel start) {
            super.visitLineNumber(line, start);
        }

        @Override
        public void visitAttribute(final CFAttribute attr) {
            if (customMethodVisitor == null) {
                super.visitAttribute(attr);
            } else {
                customMethodVisitor.visitAttribute(new AttributeImpl(attr));
            }
        }

        public void visitAttributeSuper(final CFAttribute attr) {
            super.visitAttribute(attr);
        }

        public CFAnnotationVisitor visitAnnotationSuper(final String descriptor, final boolean visible) {
            return super.visitAnnotation(descriptor, visible);
        }

        @Override
        public void visitEnd() {
            if (customMethodVisitor == null) {
                super.visitEnd();
            } else {
                //should lead into infinite loop if visitEnd() is not implemented in customClassVisitor
                customMethodVisitor.visitEnd();
            }
        }
    }

    CFMethodVisitor cfMethodVisitor;

    public MethodVisitorImpl(CFMethodVisitor methodVisitor) {
        this.cfMethodVisitor = methodVisitor;
    }

    public MethodVisitorImpl(final int api) {
        this.cfMethodVisitor = new DelegatingMethodVisitor();
    }

    public MethodVisitorImpl(final int api, final org.eclipse.persistence.asm.MethodVisitor methodVisitor) {
        this.cfMethodVisitor = new DelegatingMethodVisitor(methodVisitor.unwrap());
    }

    @Override
    public void visitVarInsn(int opcode, int var) {
        this.cfMethodVisitor.visitVarInsn(opcode, var);
    }

    @Override
    public void visitVarInsnSuper(int opcode, int var) {
        ((DelegatingMethodVisitor)this.cfMethodVisitor).visitVarInsnSuper(opcode, var);
    }

    @Override
    public void visitMethodInsn(int opcode, String owner, String name, String descriptor, boolean isInterface) {
        this.cfMethodVisitor.visitMethodInsn(opcode, owner, name, descriptor, isInterface);
    }

    @Override
    public void visitMethodInsnSuper(int opcode, String owner, String name, String descriptor, boolean isInterface) {
        ((DelegatingMethodVisitor)this.cfMethodVisitor).visitMethodInsnSuper(opcode, owner, name, descriptor, isInterface);
    }

    @Override
    public void visitInsn(int opcode) {
        this.cfMethodVisitor.visitInsn(opcode);
    }

    @Override
    public void visitInsnSuper(int opcode) {
        ((DelegatingMethodVisitor)this.cfMethodVisitor).visitInsnSuper(opcode);
    }

    @Override
    public void visitMaxs(int maxStack, int maxLocals) {
        this.cfMethodVisitor.visitMaxs(maxStack, maxLocals);
    }

    @Override
    public void visitMaxsSuper(int maxStack, int maxLocals) {
        ((DelegatingMethodVisitor)this.cfMethodVisitor).visitMaxsSuper(maxStack, maxLocals);
    }

    @Override
    public void visitEnd() {
        this.cfMethodVisitor.visitEnd();
    }

    @Override
    public void visitCode() {
        this.cfMethodVisitor.visitCode();
    }

    @Override
    public void visitLdcInsn(final Object value) {
        this.cfMethodVisitor.visitLdcInsn(value);
    }

    @Override
    public void visitLdcInsnSuper(final Object value) {
        ((DelegatingMethodVisitor)this.cfMethodVisitor).visitLdcInsnSuper(value);
    }

    @Override
    public void visitTypeInsn(final int opcode, final String type) {
        this.cfMethodVisitor.visitTypeInsn(opcode, type);
    }

    @Override
    public void visitTypeInsnSuper(final int opcode, final String type) {
        ((DelegatingMethodVisitor)this.cfMethodVisitor).visitTypeInsnSuper(opcode, type);
    }

    @Override
    public void visitFieldInsn(final int opcode, final String owner, final String name, final String descriptor) {
        this.cfMethodVisitor.visitFieldInsn(opcode, owner, name, descriptor);
    }

    @Override
    public void visitFieldInsnSuper(final int opcode, final String owner, final String name, final String descriptor) {
        ((DelegatingMethodVisitor)this.cfMethodVisitor).visitFieldInsnSuper(opcode, owner, name, descriptor);
    }

    @Override
    public void visitIntInsn(final int opcode, final int operand) {
        this.cfMethodVisitor.visitIntInsn(opcode, operand);
    }

    @Override
    public void visitIntInsnSuper(final int opcode, final int operand) {
        ((DelegatingMethodVisitor)this.cfMethodVisitor).visitIntInsnSuper(opcode, operand);
    }

    @Override
    public void visitLabel(final Label label) {
        this.cfMethodVisitor.visitLabel(label.unwrap());
    }

    @Override
    public void visitLabelSuper(final Label label) {
        ((DelegatingMethodVisitor)this.cfMethodVisitor).visitLabelSuper(label.unwrap());
    }

    @Override
    public void visitJumpInsn(final int opcode, final Label label) {
        this.cfMethodVisitor.visitJumpInsn(opcode, label.unwrap());
    }

    @Override
    public void visitJumpInsnSuper(final int opcode, final Label label) {
        ((DelegatingMethodVisitor)this.cfMethodVisitor).visitJumpInsnSuper(opcode, label.unwrap());
    }

    @Override
    public void visitFrame(final int type, final int numLocal, final Object[] local, final int numStack, final Object[] stack){
        this.cfMethodVisitor.visitFrame(type,numLocal, local, numStack, stack);
    }

    @Override
    public void visitLineNumber(final int line, final Label start) {
        this.cfMethodVisitor.visitLineNumber(line, start.unwrap());
    }

    @Override
    public void visitLineNumberSuper(final int line, final Label start) {
        ((DelegatingMethodVisitor)this.cfMethodVisitor).visitLineNumberSuper(line, start.unwrap());
    }

    @Override
    public void visitLocalVariable(final String name, final String descriptor, final String signature, final Label start, final Label end, final int index) {
        this.cfMethodVisitor.visitLocalVariable(name, descriptor, signature, start.unwrap(), end.unwrap(), index);
    }

    @Override
    public void visitLocalVariableSuper(final String name, final String descriptor, final String signature, final Label start, final Label end, final int index) {
        ((DelegatingMethodVisitor)this.cfMethodVisitor).visitLocalVariableSuper(name, descriptor, signature, start.unwrap(), end.unwrap(), index);
    }

    @Override
    public void visitIincInsn(int var, int increment) {
        this.cfMethodVisitor.visitIincInsn(var, increment);
    }

    @Override
    public void visitIincInsnSuper(int var, int increment) {
        ((DelegatingMethodVisitor)this.cfMethodVisitor).visitIincInsnSuper(var, increment);
    }

    @Override
    public void visitTableSwitchInsn(int min, int max, Label dflt, Label... labels) {
        CFLabel[] labelsUnwrap = Arrays.stream(labels).map(value -> value.unwrap()).toArray(CFLabel[]::new);
        this.cfMethodVisitor.visitTableSwitchInsn(min, max, dflt.unwrap(), labelsUnwrap);
    }

    @Override
    public void visitTableSwitchInsnSuper(int min, int max, Label dflt, Label... labels) {
        CFLabel[] labelsUnwrap = Arrays.stream(labels).map(value -> value.unwrap()).toArray(CFLabel[]::new);
        ((DelegatingMethodVisitor)this.cfMethodVisitor).visitTableSwitchInsnSuper(min, max, dflt.unwrap(), labelsUnwrap);
    }

    @Override
    public void visitLookupSwitchInsn(Label dflt, int[] keys, Label[] labels) {
        CFLabel[] labelsUnwrap = Arrays.stream(labels).map(value -> value.unwrap()).toArray(CFLabel[]::new);
        this.cfMethodVisitor.visitLookupSwitchInsn(dflt.unwrap() , keys, labelsUnwrap);
    }

    @Override
    public void visitLookupSwitchInsnSuper(Label dflt, int[] keys, Label[] labels) {
        CFLabel[] labelsUnwrap = Arrays.stream(labels).map(value -> value.unwrap()).toArray(CFLabel[]::new);
        ((DelegatingMethodVisitor)this.cfMethodVisitor).visitLookupSwitchInsnSuper(dflt.unwrap() , keys, labelsUnwrap);
    }

    @Override
    public void visitMultiANewArrayInsn(String desc, int dims) {
        this.cfMethodVisitor.visitMultiANewArrayInsn(desc, dims);
    }

    @Override
    public void visitMultiANewArrayInsnSuper(String desc, int dims) {
        ((DelegatingMethodVisitor)this.cfMethodVisitor).visitMultiANewArrayInsnSuper(desc, dims);
    }

    @Override
    public void visitTryCatchBlock(Label start, Label end, Label handler, String type) {
        this.cfMethodVisitor.visitTryCatchBlock(start.unwrap(), end.unwrap(), handler.unwrap(), type);
    }

    @Override
    public void visitTryCatchBlockSuper(Label start, Label end, Label handler, String type) {
        ((DelegatingMethodVisitor)this.cfMethodVisitor).visitTryCatchBlockSuper(start.unwrap(), end.unwrap(), handler.unwrap(), type);
    }

    @Override
    public void visitAttribute(Attribute attr) {
        this.cfMethodVisitor.visitAttribute(attr.unwrap());
    }

    @Override
    public void visitAttributeSuper(Attribute attr) {
        ((DelegatingMethodVisitor)this.cfMethodVisitor).visitAttributeSuper(attr.unwrap());
    }

    @Override
    public AnnotationVisitor visitAnnotation(final String descriptor, final boolean visible) {
        return new AnnotationVisitorImpl(cfMethodVisitor.visitAnnotation(descriptor, visible));
    }

    @Override
    public AnnotationVisitor visitAnnotationSuper(final String descriptor, final boolean visible) {
        return new AnnotationVisitorImpl(((DelegatingMethodVisitor)this.cfMethodVisitor).visitAnnotationSuper(descriptor, visible));
    }

    @Override
    @SuppressWarnings({"unchecked"})
    public <T> T unwrap() {
        return (T)this.cfMethodVisitor;
    }
}
