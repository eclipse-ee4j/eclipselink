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

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.lang.classfile.Attributes;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeModel;
import java.lang.classfile.Opcode;
import java.lang.classfile.attribute.CodeAttribute;
import java.lang.classfile.attribute.StackMapFrameInfo.ObjectVerificationTypeInfo;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Classes which are only written correctly if the writer knows more than the visited class.
 */
class WriteClassTest {

    private static final int PUBLIC_STATIC = ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC;

    /** The classes are only known to the loader of the writer. Loading one while another is woven would leave it unwoven. */
    @Test
    void findsTheCommonSuperclassWithoutLoadingClasses() {
        Map<String, byte[]> files = Map.of(
                "only/Base.class", type("only/Base", "java/lang/Object"),
                "only/First.class", type("only/First", "only/Base"),
                "only/Second.class", type("only/Second", "only/Base"));
        ClassLoader loader = new ClassLoader(null) {
            @Override
            public InputStream getResourceAsStream(String name) {
                return files.containsKey(name) ? new ByteArrayInputStream(files.get(name)) : null;
            }

            @Override
            protected Class<?> findClass(String name) {
                throw new AssertionError(name + " is loaded");
            }
        };
        CFClassWriter writer = new CFClassWriter(loader);
        writer.visit(ClassFile.JAVA_21_VERSION, ClassFile.ACC_PUBLIC, "only/User", null, "java/lang/Object", null);
        CFMethodVisitor method = writer.visitMethod(PUBLIC_STATIC, "choose", "(ZLonly/First;Lonly/Second;)Lonly/Base;", null, null);
        CFLabel second = new CFLabel();
        CFLabel end = new CFLabel();
        method.visitCode();
        method.visitVarInsn(Opcode.ILOAD.bytecode(), 0);
        method.visitJumpInsn(Opcode.IFEQ.bytecode(), second);
        method.visitVarInsn(Opcode.ALOAD.bytecode(), 1);
        method.visitJumpInsn(Opcode.GOTO.bytecode(), end);
        method.visitLabel(second);
        method.visitVarInsn(Opcode.ALOAD.bytecode(), 2);
        method.visitLabel(end);
        method.visitInsn(Opcode.ARETURN.bytecode());
        method.visitMaxs(0, 0);
        method.visitEnd();
        writer.visitEnd();

        List<String> stack = code(writer.toByteArray(), "choose").findAttribute(Attributes.stackMapTable()).orElseThrow()
                .entries().getLast().stack().stream()
                .map(type -> ((ObjectVerificationTypeInfo) type).className().asInternalName()).toList();
        assertEquals(List.of("only/Base"), stack);
    }

    /** The API runs the code a second time then. */
    @Test
    void writesJumpsOverMoreThan32Kilobytes() throws Exception {
        CFClassWriter writer = new CFClassWriter(null);
        writer.visit(ClassFile.JAVA_21_VERSION, ClassFile.ACC_PUBLIC, "Far", null, "java/lang/Object", null);
        CFMethodVisitor method = writer.visitMethod(PUBLIC_STATIC, "far", "(I)I", null, null);
        CFLabel target = new CFLabel();
        method.visitCode();
        method.visitVarInsn(Opcode.ILOAD.bytecode(), 0);
        method.visitJumpInsn(Opcode.IFEQ.bytecode(), target);
        for (int i = 0; i < 40000; i++) {
            method.visitInsn(Opcode.NOP.bytecode());
        }
        method.visitLabel(target);
        method.visitVarInsn(Opcode.ILOAD.bytecode(), 0);
        method.visitInsn(Opcode.IRETURN.bytecode());
        method.visitMaxs(0, 0);
        method.visitEnd();
        writer.visitEnd();
        byte[] bytes = writer.toByteArray();

        Class<?> far = new ClassLoader() {
            Class<?> define() {
                return defineClass("Far", bytes, 0, bytes.length);
            }
        }.define();
        assertEquals(0, far.getMethod("far", int.class).invoke(null, 0));
        assertEquals(1, far.getMethod("far", int.class).invoke(null, 1));
    }

    /** Preview features set the minor version. */
    @Test
    void keepsTheMinorVersion() {
        CFClassWriter writer = new CFClassWriter(null);
        writer.visit(ClassFile.PREVIEW_MINOR_VERSION << 16 | ClassFile.latestMajorVersion(), ClassFile.ACC_PUBLIC, "Preview", null,
                "java/lang/Object", null);
        writer.visitEnd();

        assertEquals(ClassFile.PREVIEW_MINOR_VERSION, ClassFile.of().parse(writer.toByteArray()).minorVersion());
    }

    @Test
    void keepsTypeAnnotationsOfLocalVariables() throws Exception {
        CFClassWriter writer = new CFClassWriter(WriteClassTest.class.getClassLoader());
        try (InputStream stream = WriteClassTest.class.getResourceAsStream("WriteClassTest$Annotated.class")) {
            new CFClassReader(stream).accept(writer, 0);
        }

        assertEquals(1, code(writer.toByteArray(), "text").findAttribute(Attributes.runtimeVisibleTypeAnnotations())
                .orElseThrow().annotations().size());
    }

    private static byte[] type(String name, String superName) {
        CFClassWriter writer = new CFClassWriter(null);
        writer.visit(ClassFile.JAVA_21_VERSION, ClassFile.ACC_PUBLIC, name, null, superName, null);
        writer.visitEnd();
        return writer.toByteArray();
    }

    private static CodeAttribute code(byte[] bytes, String method) {
        ClassModel model = ClassFile.of().parse(bytes);
        CodeModel code = model.methods().stream().filter(m -> m.methodName().equalsString(method)).findFirst().orElseThrow()
                .code().orElseThrow();
        return (CodeAttribute) code;
    }

    @Retention(RetentionPolicy.RUNTIME)
    @Target(ElementType.TYPE_USE)
    @interface Marked {
    }

    static class Annotated {

        String text() {
            @Marked String text = String.valueOf(hashCode());
            return text;
        }
    }
}
