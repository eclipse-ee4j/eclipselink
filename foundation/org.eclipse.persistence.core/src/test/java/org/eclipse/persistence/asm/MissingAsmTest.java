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
package org.eclipse.persistence.asm;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The bytecode layer without a bytecode library.
 */
class MissingAsmTest {

    /** An error in a static initializer would only show the reason for the first use. */
    @Test
    void eachUseFailsWithTheReason() throws Exception {
        ClassLoader loader = new ClassLoaderWithoutAsm();
        Class<?> factory = loader.loadClass("org.eclipse.persistence.asm.ASMFactory");
        Method createLabel = factory.getMethod("createLabel");
        Method getAsmService = factory.getMethod("getAsmService");
        Method getType = loader.loadClass("org.eclipse.persistence.asm.Type").getMethod("getType", String.class);

        for (int i = 0; i < 2; i++) {
            assertFails(createLabel);
            assertFails(getAsmService);
            assertFails(getType, "I");
        }
    }

    /** A parent class loader can have the library with another copy of EclipseLink, whose interface it implements. */
    @Test
    void ignoresTheLibraryOfAnotherEclipseLink() throws Exception {
        String name = "org/eclipse/persistence/classfile/ClassFileProvider";
        ClassWriter writer = ASMFactory.createClassWriter();
        writer.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, name, null, "java/lang/Object", null);
        MethodVisitor constructor = writer.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        constructor.visitCode();
        constructor.visitVarInsn(Opcodes.ALOAD, 0);
        constructor.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        constructor.visitInsn(Opcodes.RETURN);
        constructor.visitMaxs(0, 0);
        constructor.visitEnd();
        writer.visitEnd();
        ClassLoader loader = new ClassLoaderWithoutAsm(writer.toByteArray());
        Method getAsmService = loader.loadClass("org.eclipse.persistence.asm.ASMFactory").getMethod("getAsmService");

        assertFails(getAsmService);
        assertFails(getAsmService);
    }

    private static void assertFails(Method method, Object... args) {
        Throwable cause = assertThrows(InvocationTargetException.class, () -> method.invoke(null, args)).getCause();
        assertInstanceOf(NoClassDefFoundError.class, cause);
        assertTrue(cause.getMessage().contains("No bytecode library is available"), cause.getMessage());
        assertInstanceOf(ClassNotFoundException.class, cause.getCause());
        assertTrue(cause.getCause().getMessage().startsWith("org.objectweb.asm."), cause.getCause().getMessage());
    }

    /** Loads its own copy of the classes of the bytecode layer, and hides the bytecode libraries from them. */
    private static final class ClassLoaderWithoutAsm extends ClassLoader {

        private final byte[] provider;

        ClassLoaderWithoutAsm() {
            this(null);
        }

        ClassLoaderWithoutAsm(byte[] provider) {
            super(MissingAsmTest.class.getClassLoader());
            this.provider = provider;
        }

        @Override
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            if (name.startsWith("org.objectweb.asm.") || name.startsWith("org.eclipse.persistence.classfile.")) {
                if (provider != null && name.endsWith(".ClassFileProvider")) {
                    return defineClass(name, provider, 0, provider.length);
                }
                throw new ClassNotFoundException(name);
            }
            if (!name.startsWith("org.eclipse.persistence.asm.")) {
                return super.loadClass(name, resolve);
            }
            synchronized (getClassLoadingLock(name)) {
                Class<?> loaded = findLoadedClass(name);
                return loaded != null ? loaded : define(name);
            }
        }

        private Class<?> define(String name) throws ClassNotFoundException {
            try (InputStream stream = getResourceAsStream(name.replace('.', '/') + ".class")) {
                if (stream == null) {
                    throw new ClassNotFoundException(name);
                }
                byte[] bytes = stream.readAllBytes();
                return defineClass(name, bytes, 0, bytes.length);
            } catch (IOException e) {
                throw new ClassNotFoundException(name, e);
            }
        }
    }
}
