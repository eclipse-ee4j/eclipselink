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

import java.io.IOException;
import java.io.InputStream;
import java.io.ObjectStreamClass;
import java.io.Serializable;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.classfile.ClassFile;
import java.lang.classfile.Opcode;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;

/**
 * Sends classes from the reader through visitors to the writer. EclipseLink itself has more tests with this module.
 */
class CopyClassTest {

    @Test
    void copiedClassStillWorks() throws Exception {
        @SuppressWarnings("unchecked")
        Supplier<List<Object>> copy = (Supplier<List<Object>>) load(Sample.class, copy(Sample.class, 0, false))
                .getDeclaredConstructor().newInstance();

        assertNotSame(Sample.class, copy.getClass());
        assertEquals(new Sample().get(), copy.get());
        assertEquals(Arrays.toString(Sample.class.getAnnotations()), Arrays.toString(copy.getClass().getAnnotations()));
    }

    /** Classes with a complete set of attributes and instructions, for example records, enums, switches and lambdas. */
    @ParameterizedTest
    @ValueSource(classes = {Sample.class, CFClassReader.class, CFClassWriter.class, CFType.class, Thread.State.class,
            ArrayList.class, String.class, java.util.concurrent.ConcurrentHashMap.class, java.time.LocalDate.class})
    void copiedClassIsValidAndComplete(Class<?> type) throws IOException {
        byte[] copy = copy(type, 0, false);

        assertEquals(List.of(), ClassFile.of().verify(copy));
        assertEquals(events(read(type), 0), events(copy, 0));
    }

    @Test
    void codeIsSkippedOnRequest() throws IOException {
        List<String> events = events(read(Sample.class), CFClassReader.SKIP_CODE);

        assertEquals(List.of(), events.stream().filter(event -> event.startsWith("  insn")).toList());
    }

    @Test
    void addsDefaultSerialVersionUID() throws Exception {
        Field field = load(Sample.class, copy(Sample.class, 0, true)).getDeclaredField("serialVersionUID");

        field.setAccessible(true);
        assertEquals(ObjectStreamClass.lookupAny(Sample.class).getSerialVersionUID(), field.getLong(null));
    }

    @Test
    void describesTypes() {
        for (Class<?> type : new Class<?>[] {void.class, boolean.class, char.class, long.class, String.class, String[][].class}) {
            assertEquals(type.descriptorString(), CFType.getType(type).getDescriptor());
            assertEquals(type.getTypeName(), CFType.getType(type.descriptorString()).getClassName());
        }
        assertEquals(Opcode.LRETURN.bytecode(), CFType.getType(long.class).getOpcode(Opcode.IRETURN.bytecode()));
        assertEquals(Opcode.RETURN.bytecode(), CFType.VOID_TYPE.getOpcode(Opcode.IRETURN.bytecode()));
    }

    private static byte[] read(Class<?> type) throws IOException {
        try (InputStream stream = type.getResourceAsStream(type.getName().substring(type.getPackageName().length() + 1) + ".class")) {
            return stream.readAllBytes();
        }
    }

    private static byte[] copy(Class<?> type, int parsingOptions, boolean addSerialVersionUID) throws IOException {
        CFClassWriter writer = new CFClassWriter(CopyClassTest.class.getClassLoader());
        new CFClassReader(read(type)).accept(addSerialVersionUID ? new CFSerialVersionUIDAdder(writer) : writer, parsingOptions);
        return writer.toByteArray();
    }

    private static Class<?> load(Class<?> type, byte[] bytes) throws ClassNotFoundException {
        return new ClassLoader(type.getClassLoader()) {
            @Override
            protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
                return name.equals(type.getName()) ? findClass(name) : super.loadClass(name, resolve);
            }

            @Override
            protected Class<?> findClass(String name) {
                Class<?> loaded = findLoadedClass(name);
                return loaded != null ? loaded : defineClass(name, bytes, 0, bytes.length);
            }
        }.loadClass(type.getName());
    }

    /** Everything a visitor is told about the class. */
    private static List<String> events(byte[] classFile, int parsingOptions) {
        List<String> events = new ArrayList<>();
        new CFClassReader(classFile).accept(new CFClassVisitor() {
            @Override
            public void visit(int version, int access, String name, String signature, String superName, String[] interfaces) {
                events.add(version + " " + access + " " + name + " " + signature + " " + superName + " " + Arrays.toString(interfaces));
            }

            @Override
            public CFFieldVisitor visitField(int access, String name, String descriptor, String signature, Object value) {
                events.add("field " + access + " " + name + " " + descriptor + " " + signature + " " + value);
                return null;
            }

            @Override
            public CFMethodVisitor visitMethod(int access, String name, String descriptor, String signature, String[] exceptions) {
                events.add("method " + access + " " + name + " " + descriptor + " " + signature + " " + Arrays.toString(exceptions));
                return new CFMethodVisitor() {
                    @Override
                    public void visitInsn(int opcode) {
                        events.add("  insn " + opcode);
                    }

                    @Override
                    public void visitVarInsn(int opcode, int slot) {
                        events.add("  insn " + opcode + " " + slot);
                    }

                    @Override
                    public void visitMethodInsn(int opcode, String owner, String name, String descriptor, boolean isInterface) {
                        events.add("  insn " + opcode + " " + owner + "." + name + descriptor + " " + isInterface);
                    }

                    @Override
                    public void visitLdcInsn(Object value) {
                        events.add("  insn ldc " + (value instanceof CFType type ? type.getDescriptor() : value));
                    }

                    @Override
                    public void visitLineNumber(int line, CFLabel start) {
                        events.add("  line " + line);
                    }
                };
            }
        }, parsingOptions);
        return events;
    }

    public record Point(int x, String name) {
    }

    @Retention(RetentionPolicy.RUNTIME)
    public @interface Marker {
        String text();
        int[] numbers();
        Class<?> type();
    }

    @SuppressWarnings("serial")
    @Marker(text = "class", numbers = {1, 2}, type = String.class)
    public static class Sample implements Supplier<List<Object>>, Serializable {

        private static final long NUMBER = 42L;
        private double field = 0.5;

        @Override
        public List<Object> get() {
            List<Object> result = new ArrayList<>();
            for (int i = 0; i < 4; i++) {
                result.add(switch (i) {
                    case 0 -> "zero";
                    case 1 -> NUMBER;
                    default -> i * field;
                });
            }
            try {
                result.add(Integer.parseInt("x"));
            } catch (NumberFormatException e) {
                result.add(int[].class.getName());
            }
            String suffix = "!";
            result.replaceAll(value -> value + suffix);
            result.add(pattern(new Point(1, "one")));
            result.add(pattern(Thread.State.NEW));
            return result;
        }

        private static String pattern(Object value) {
            return switch (value) {
                case Point(int x, String name) when x > 0 -> name + x;
                case Thread.State state -> "state " + state.ordinal();
                default -> "none";
            };
        }
    }
}
