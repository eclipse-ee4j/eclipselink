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

import java.lang.classfile.CodeElement;
import java.lang.classfile.Label;
import java.lang.classfile.MethodElement;
import java.util.function.Function;

/**
 * Receives the content of a method and forwards it to an optional next visitor.
 */
abstract class CFMethodVisitor {

    private final CFMethodVisitor next;

    protected CFMethodVisitor() {
        this(null);
    }

    protected CFMethodVisitor(CFMethodVisitor next) {
        this.next = next;
    }

    public CFAnnotationVisitor visitAnnotation(String descriptor, boolean visible) {
        return next != null ? next.visitAnnotation(descriptor, visible) : null;
    }

    public void visitAttribute(CFAttribute attribute) {
        if (next != null) {
            next.visitAttribute(attribute);
        }
    }

    void visitOther(MethodElement element) {
        if (next != null) {
            next.visitOther(element);
        }
    }

    public void visitCode() {
        if (next != null) {
            next.visitCode();
        }
    }

    public void visitInsn(int opcode) {
        if (next != null) {
            next.visitInsn(opcode);
        }
    }

    public void visitIntInsn(int opcode, int operand) {
        if (next != null) {
            next.visitIntInsn(opcode, operand);
        }
    }

    public void visitVarInsn(int opcode, int slot) {
        if (next != null) {
            next.visitVarInsn(opcode, slot);
        }
    }

    public void visitTypeInsn(int opcode, String type) {
        if (next != null) {
            next.visitTypeInsn(opcode, type);
        }
    }

    public void visitFieldInsn(int opcode, String owner, String name, String descriptor) {
        if (next != null) {
            next.visitFieldInsn(opcode, owner, name, descriptor);
        }
    }

    public void visitMethodInsn(int opcode, String owner, String name, String descriptor, boolean isInterface) {
        if (next != null) {
            next.visitMethodInsn(opcode, owner, name, descriptor, isInterface);
        }
    }

    public void visitJumpInsn(int opcode, CFLabel label) {
        if (next != null) {
            next.visitJumpInsn(opcode, label);
        }
    }

    public void visitLabel(CFLabel label) {
        if (next != null) {
            next.visitLabel(label);
        }
    }

    public void visitLdcInsn(Object value) {
        if (next != null) {
            next.visitLdcInsn(value);
        }
    }

    public void visitIincInsn(int slot, int increment) {
        if (next != null) {
            next.visitIincInsn(slot, increment);
        }
    }

    public void visitTableSwitchInsn(int min, int max, CFLabel dflt, CFLabel... labels) {
        if (next != null) {
            next.visitTableSwitchInsn(min, max, dflt, labels);
        }
    }

    public void visitLookupSwitchInsn(CFLabel dflt, int[] keys, CFLabel[] labels) {
        if (next != null) {
            next.visitLookupSwitchInsn(dflt, keys, labels);
        }
    }

    public void visitMultiANewArrayInsn(String descriptor, int dimensions) {
        if (next != null) {
            next.visitMultiANewArrayInsn(descriptor, dimensions);
        }
    }

    public void visitTryCatchBlock(CFLabel start, CFLabel end, CFLabel handler, String type) {
        if (next != null) {
            next.visitTryCatchBlock(start, end, handler, type);
        }
    }

    public void visitLocalVariable(String name, String descriptor, String signature, CFLabel start, CFLabel end, int index) {
        if (next != null) {
            next.visitLocalVariable(name, descriptor, signature, start, end, index);
        }
    }

    public void visitLineNumber(int line, CFLabel start) {
        if (next != null) {
            next.visitLineNumber(line, start);
        }
    }

    public void visitMaxs(int maxStack, int maxLocals) {
        if (next != null) {
            next.visitMaxs(maxStack, maxLocals);
        }
    }

    void visitOtherCode(CodeSource source) {
        if (next != null) {
            next.visitOtherCode(source);
        }
    }

    public void visitEnd() {
        if (next != null) {
            next.visitEnd();
        }
    }

    /** Stack map frames are always computed by the ClassFile API. */
    public void visitFrame(int type, int numLocal, Object[] local, int numStack, Object[] stack) {
    }

    /**
     * Code element which has no visit method of its own, for example {@code invokedynamic}.
     */
    @FunctionalInterface
    interface CodeSource {

        /**
         * Create the element for the code which is being built.
         *
         * @param labels maps recorded labels to labels of the code which is being built
         */
        CodeElement create(Function<CFLabel, Label> labels);
    }
}
