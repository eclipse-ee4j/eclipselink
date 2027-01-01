/*
 * Copyright (c) 2026, 2027 Contributors to the Eclipse Foundation. All rights reserved.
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
import java.lang.reflect.Field;
import java.lang.reflect.Member;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.zip.CRC32;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledForJreRange;
import org.junit.jupiter.api.condition.JRE;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Selection of the bytecode library, and constants which are copied from ASM. Needs ASM on the class path.
 */
class ASMFactoryTest {

    @ParameterizedTest
    @ValueSource(classes = {Opcodes.class, Type.class, ClassReader.class, ClassWriter.class})
    void constantsHaveTheValuesOfAsm(Class<?> type) throws ReflectiveOperationException {
        Class<?> expected = Class.forName("org.objectweb.asm." + type.getSimpleName());
        int checked = 0;
        for (Field field : type.getDeclaredFields()) {
            if (field.getType() == int.class && !field.getName().matches("ASM_API_SELECTED|JAVA_CLASS_VERSION")) {
                assertEquals(expected.getField(field.getName()).getInt(null), field.getInt(null), field.getName());
                checked++;
            }
        }
        assertTrue(checked > 0);
    }

    /** The other library is not on the class path here. */
    @Test
    void asmIsTheDefault() {
        assertEquals(ASMFactory.ASM_SERVICE_OW2, ASMFactory.getAsmService());
    }

    /** EclipseLink 4 had the value {@code eclipselink}. */
    @ParameterizedTest
    @ValueSource(strings = {"eclipselink", "other", ""})
    void unknownServiceIsIgnored(String service) {
        assertEquals(ASMFactory.ASM_SERVICE_OW2, ASMFactory.getName(ASMFactory.findProvider(service)));
    }

    /** The standard policy does not allow to read the system property. */
    @Test
    @EnabledForJreRange(max = JRE.JAVA_23, disabledReason = "There is no security manager since Java SE 24")
    void worksWithSecurityManager() throws Exception {
        Process process = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-Djava.security.manager", "-cp", System.getProperty("java.class.path"), PrintService.class.getName())
                .redirectErrorStream(true).start();
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);

        assertEquals(0, process.waitFor(), output);
        assertTrue(output.contains("[ow2] with " + SecurityManager.class.getName()), output);
    }

    public static final class PrintService {
        public static void main(String[] args) {
            System.out.println("[" + ASMFactory.getAsmService() + "] with " + System.getSecurityManager().getClass().getName());
        }
    }

    @Test
    void providerWithAnotherApiVersionIsRejected() {
        ASMFactory.checkApiVersion(provider(ASMProvider.API_VERSION));

        assertTrue(rejected(ASMProvider.API_VERSION - 1).contains("use a newer library"));
        assertTrue(rejected(ASMProvider.API_VERSION + 1).contains("use an older library"));
    }

    /** A library which is there but does not fit, in its own class loader. */
    @Test
    void warnsAndUsesAsmIfTheLibraryDoesNotFit() throws Exception {
        List<String> warnings = new CopyOnWriteArrayList<>();
        Handler handler = new Handler() {
            @Override
            public void publish(LogRecord record) {
                warnings.add(record.getLevel() + " " + record.getMessage());
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        };
        Logger logger = Logger.getLogger("org.eclipse.persistence.asm");
        logger.addHandler(handler);
        try {
            Class<?> factory = Class.forName(ASMFactory.class.getName(), true, new OldLibraryClassLoader());

            assertEquals(ASMFactory.ASM_SERVICE_OW2, factory.getMethod("getAsmService").invoke(null));
        } finally {
            logger.removeHandler(handler);
        }
        assertEquals(1, warnings.size(), warnings.toString());
        assertTrue(warnings.get(0).startsWith("WARNING The library org.eclipse.persistence.classfile does not fit"), warnings.get(0));
        assertTrue(warnings.get(0).endsWith(" ASM is used instead."), warnings.get(0));
    }

    /** Has its own copy of the ASM layer, and a provider which only knows its version. */
    private static final class OldLibraryClassLoader extends ClassLoader {

        private static final String PROVIDER = "org.eclipse.persistence.classfile.ClassFileProvider";

        OldLibraryClassLoader() {
            super(ASMFactoryTest.class.getClassLoader());
        }

        @Override
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            if (!name.equals(PROVIDER) && !name.startsWith("org.eclipse.persistence.asm.")) {
                return super.loadClass(name, resolve);
            }
            synchronized (getClassLoadingLock(name)) {
                Class<?> loaded = findLoadedClass(name);
                if (loaded == null) {
                    byte[] bytes = name.equals(PROVIDER) ? createProvider() : read(name);
                    loaded = defineClass(name, bytes, 0, bytes.length);
                }
                return loaded;
            }
        }

        private byte[] read(String name) throws ClassNotFoundException {
            try (InputStream stream = getResourceAsStream(name.replace('.', '/') + ".class")) {
                if (stream == null) {
                    throw new ClassNotFoundException(name);
                }
                return stream.readAllBytes();
            } catch (IOException e) {
                throw new ClassNotFoundException(name, e);
            }
        }

        private static byte[] createProvider() {
            ClassWriter writer = ASMFactory.createClassWriter();
            writer.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC, PROVIDER.replace('.', '/'), null, "java/lang/Object",
                    new String[] {Type.getInternalName(ASMProvider.class)});
            MethodVisitor constructor = writer.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
            constructor.visitCode();
            constructor.visitVarInsn(Opcodes.ALOAD, 0);
            constructor.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
            constructor.visitInsn(Opcodes.RETURN);
            constructor.visitMaxs(0, 0);
            constructor.visitEnd();
            MethodVisitor version = writer.visitMethod(Opcodes.ACC_PUBLIC, "getApiVersion", "()I", null, null);
            version.visitCode();
            version.visitInsn(Opcodes.ICONST_0);
            version.visitInsn(Opcodes.IRETURN);
            version.visitMaxs(0, 0);
            version.visitEnd();
            writer.visitEnd();
            return writer.toByteArray();
        }
    }

    private static String rejected(int version) {
        return assertThrows(IllegalStateException.class, () -> ASMFactory.checkApiVersion(provider(version))).getMessage();
    }

    private static ASMProvider provider(int version) {
        return (ASMProvider) Proxy.newProxyInstance(ASMProvider.class.getClassLoader(), new Class<?>[] {ASMProvider.class},
                (proxy, method, args) -> version);
    }

    /**
     * If this fails, increase {@link ASMProvider#API_VERSION} and enter the new values here.
     */
    @Test
    void changedApiHasANewVersion() {
        String members = Stream.of(ASMProvider.class, AnnotationVisitor.class, Attribute.class, ClassReader.class, ClassVisitor.class,
                        ClassWriter.class, FieldVisitor.class, Label.class, MethodVisitor.class, SerialVersionUIDAdder.class, Type.class)
                .flatMap(type -> Stream.of(type.getDeclaredFields(), type.getDeclaredConstructors(), type.getDeclaredMethods())
                        .flatMap(Stream::of))
                .map(Member.class::cast)
                .filter(member -> !member.isSynthetic() && !Modifier.isPrivate(member.getModifiers()))
                .map(Objects::toString).sorted().collect(Collectors.joining("\n"));
        CRC32 checksum = new CRC32();
        checksum.update(members.getBytes(StandardCharsets.UTF_8));

        assertEquals("version 1, checksum 273434522", "version " + ASMProvider.API_VERSION + ", checksum " + checksum.getValue(), members);
    }
}
