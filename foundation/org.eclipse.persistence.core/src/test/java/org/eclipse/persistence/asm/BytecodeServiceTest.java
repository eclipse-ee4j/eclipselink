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
import java.io.ObjectStreamClass;
import java.io.Serializable;
import java.io.UncheckedIOException;
import java.lang.annotation.Annotation;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.RecordComponent;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.function.Supplier;

import org.eclipse.persistence.config.SystemProperties;
import org.eclipse.persistence.dynamic.DynamicClassLoader;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;

/**
 * Reads and generates classes. This runs here with ASM, and in the build of the library
 * {@code org.eclipse.persistence.classfile} with the ClassFile API, without ASM and next to it, and with ASM selected.
 */
public class BytecodeServiceTest {

    @Test
    void usesTheAvailableService() {
        String expected = System.getProperty(SystemProperties.ASM_SERVICE,
                isAvailable("org/eclipse/persistence/classfile/ClassFileProvider")
                        ? ASMFactory.ASM_SERVICE_CLASSFILE : ASMFactory.ASM_SERVICE_OW2);
        assertEquals(expected, ASMFactory.getAsmService());
    }

    /** The other library is used if the requested one is missing. */
    @ParameterizedTest
    @ValueSource(strings = {ASMFactory.ASM_SERVICE_OW2, ASMFactory.ASM_SERVICE_CLASSFILE})
    void findsTheRequestedServiceOrTheOtherOne(String requested) {
        boolean asm = isAvailable("org/objectweb/asm/ClassVisitor");
        boolean both = asm && isAvailable("org/eclipse/persistence/classfile/ClassFileProvider");
        String expected = both ? requested : asm ? ASMFactory.ASM_SERVICE_OW2 : ASMFactory.ASM_SERVICE_CLASSFILE;
        assertEquals(expected, ASMFactory.getName(ASMFactory.findProvider(requested)));
    }

    private static boolean isAvailable(String className) {
        return BytecodeServiceTest.class.getClassLoader().getResource(className + ".class") != null;
    }

    @Test
    void copiedClassStillWorks() throws Exception {
        Class<?> copy = copy(Code.class, false);
        @SuppressWarnings("unchecked")
        Supplier<List<Object>> instance = (Supplier<List<Object>>) copy.getDeclaredConstructor().newInstance();

        assertEquals(new Code().get(), instance.get());
    }

    @ParameterizedTest
    @ValueSource(classes = {Code.class, Described.class, Point.class, Color.class, Marker.class})
    void copiedClassKeepsItsDeclaration(Class<?> type) throws Exception {
        assertEquals(describe(type), describe(copy(type, false)));
    }

    @ParameterizedTest
    @ValueSource(classes = {Code.class, Described.class})
    void addsDefaultSerialVersionUID(Class<?> type) throws Exception {
        long expected = ObjectStreamClass.lookupAny(type).getSerialVersionUID();

        Field field = copy(type, true).getDeclaredField("serialVersionUID");

        field.setAccessible(true);
        assertEquals(expected, field.getLong(null));
    }

    @Test
    void createsDynamicClasses() throws Exception {
        DynamicClassLoader loader = new DynamicClassLoader(getClass().getClassLoader());
        Class<?> entity = loader.createDynamicClass("sample.Employee");
        assertEquals("sample.Employee", entity.getDeclaredConstructor().newInstance().getClass().getName());

        loader.addEnum("sample.Color", "RED", "GREEN");
        Object[] constants = loader.loadClass("sample.Color").getEnumConstants();
        assertArrayEquals(new String[] {"RED", "GREEN"}, Arrays.stream(constants).map(Object::toString).toArray());
    }

    @Test
    void describesTypes() throws Exception {
        for (Class<?> type : new Class<?>[] {boolean.class, char.class, byte.class, short.class, int.class, float.class,
                long.class, double.class, String.class, int[].class, String[][].class}) {
            assertEquals(type.descriptorString(), Type.getType(type).getDescriptor());
            assertEquals(type.getTypeName(), Type.getType(type.descriptorString()).getClassName());
        }
        assertEquals("java/lang/String", Type.getInternalName(String.class));
        assertEquals("(Ljava/lang/String;I)I", Type.getMethodDescriptor(String.class.getMethod("indexOf", String.class, int.class)));
        assertEquals("(I[J)V", Type.getMethodDescriptor(Type.VOID_TYPE, Type.getType(int.class), Type.getType(long[].class)));
        assertEquals(Opcodes.LLOAD, Type.getType(long.class).getOpcode(Opcodes.ILOAD));
        assertEquals(Opcodes.ARETURN, Type.getType(String.class).getOpcode(Opcodes.IRETURN));
        assertEquals(Type.DOUBLE, Type.getType(double.class).getSort());
    }

    @Test
    void voidTypeIsTheOneOfTheLibrary() throws Exception {
        Type expected = ASMFactory.createVoidType();
        assertEquals("V", Type.VOID_TYPE.getDescriptor());
        assertEquals("void", Type.VOID_TYPE.getClassName());
        assertEquals(expected.getInternalName(), Type.VOID_TYPE.getInternalName());
        assertEquals(expected.getSort(), Type.VOID_TYPE.getSort());
        assertEquals(Opcodes.RETURN, Type.VOID_TYPE.getOpcode(Opcodes.IRETURN));
        Object type = Type.VOID_TYPE.unwrap();
        assertEquals(expected.<Object>unwrap(), type);
    }

    /** Two threads which use {@code Type} and {@code ASMFactory} first blocked each other while the classes were initialized. */
    @Test
    void initializesClassesInTwoThreads() throws Exception {
        for (int i = 0; i < 50; i++) {
            ClassLoader loader = new FreshClassLoader();
            CyclicBarrier start = new CyclicBarrier(2);
            List<FutureTask<Object>> tasks = List.of(
                    new FutureTask<>(() -> {
                        start.await();
                        return Class.forName("org.eclipse.persistence.asm.Type", true, loader);
                    }),
                    new FutureTask<>(() -> {
                        Method create = Class.forName("org.eclipse.persistence.asm.ASMFactory", true, loader)
                                .getMethod("createType", String.class);
                        start.await();
                        return create.invoke(null, "I");
                    }));
            for (FutureTask<Object> task : tasks) {
                Thread thread = new Thread(task);
                thread.setDaemon(true);
                thread.start();
            }
            for (FutureTask<Object> task : tasks) {
                assertNotNull(task.get(30, TimeUnit.SECONDS));
            }
        }
    }

    /** Loads its own copy of the classes of the bytecode layer. */
    private static final class FreshClassLoader extends ClassLoader {

        static {
            registerAsParallelCapable();
        }

        FreshClassLoader() {
            super(BytecodeServiceTest.class.getClassLoader());
        }

        @Override
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            if (!name.startsWith("org.eclipse.persistence.asm.") && !name.startsWith("org.eclipse.persistence.classfile.")) {
                return super.loadClass(name, resolve);
            }
            synchronized (getClassLoadingLock(name)) {
                Class<?> loaded = findLoadedClass(name);
                if (loaded == null) {
                    try (InputStream stream = getResourceAsStream(name.replace('.', '/') + ".class")) {
                        if (stream == null) {
                            throw new ClassNotFoundException(name);
                        }
                        byte[] bytes = stream.readAllBytes();
                        loaded = defineClass(name, bytes, 0, bytes.length);
                    } catch (IOException e) {
                        throw new ClassNotFoundException(name, e);
                    }
                }
                return loaded;
            }
        }
    }

    /**
     * Loads a copy of the class, together with copies of the classes of this test it refers to.
     */
    private static Class<?> copy(Class<?> type, boolean addSerialVersionUID) throws ClassNotFoundException {
        Class<?> copy = new ClassLoader(type.getClassLoader()) {
            @Override
            protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
                synchronized (getClassLoadingLock(name)) {
                    Class<?> loaded = findLoadedClass(name);
                    if (loaded == null && name.startsWith(BytecodeServiceTest.class.getName())) {
                        byte[] bytes = rewrite(name, addSerialVersionUID && name.equals(type.getName()));
                        loaded = defineClass(name, bytes, 0, bytes.length);
                    }
                    return loaded != null ? loaded : super.loadClass(name, resolve);
                }
            }
        }.loadClass(type.getName());
        assertNotSame(type, copy);
        return copy;
    }

    private static byte[] rewrite(String className, boolean addSerialVersionUID) {
        ClassLoader loader = BytecodeServiceTest.class.getClassLoader();
        ClassWriter writer = ASMFactory.createClassWriter(ClassWriter.COMPUTE_FRAMES, loader);
        ClassVisitor visitor = new ForwardingVisitor(writer);
        ClassVisitor target = addSerialVersionUID ? ASMFactory.createSerialVersionUIDAdder(visitor) : visitor;
        try (InputStream stream = loader.getResourceAsStream(className.replace('.', '/') + ".class")) {
            ASMFactory.createClassReader(stream).accept(target, 0);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return writer.toByteArray();
    }

    /** Custom visitor like the one which weaves entities. */
    private static final class ForwardingVisitor extends EclipseLinkClassVisitor {

        ForwardingVisitor(ClassVisitor next) {
            super(next);
            setCustomClassVisitor(this);
        }

        @Override
        public void visit(int version, int access, String name, String signature, String superName, String[] interfaces) {
            visitSuper(version, access, name, signature, superName, interfaces);
        }

        @Override
        public AnnotationVisitor visitAnnotation(String descriptor, boolean visible) {
            return visitAnnotationSuper(descriptor, visible);
        }

        @Override
        public FieldVisitor visitField(int access, String name, String descriptor, String signature, Object value) {
            return visitFieldSuper(access, name, descriptor, signature, value);
        }

        @Override
        public MethodVisitor visitMethod(int access, String name, String descriptor, String signature, String[] exceptions) {
            return visitMethodSuper(access, name, descriptor, signature, exceptions);
        }

        @Override
        public void visitEnd() {
        }
    }

    private static List<String> describe(Class<?> type) {
        List<String> result = new ArrayList<>();
        result.add(type.toGenericString() + " " + type.getGenericSuperclass() + " " + Arrays.toString(type.getGenericInterfaces())
                + " " + type.getModifiers() + " " + annotations(type.getAnnotations()));
        for (Field field : type.getDeclaredFields()) {
            result.add(field.toGenericString() + " " + annotations(field.getAnnotations()));
        }
        for (Method method : type.getDeclaredMethods()) {
            result.add(method.toGenericString() + " " + annotations(method.getAnnotations()));
        }
        for (Constructor<?> constructor : type.getDeclaredConstructors()) {
            result.add(constructor.toGenericString() + " " + annotations(constructor.getAnnotations()));
        }
        if (type.isRecord()) {
            for (RecordComponent component : type.getRecordComponents()) {
                result.add(component.toString());
            }
        }
        result.sort(null);
        return result;
    }

    private static String annotations(Annotation[] annotations) {
        return Arrays.stream(annotations).map(Object::toString).sorted().toList().toString();
    }

    @Retention(RetentionPolicy.RUNTIME)
    public @interface Marker {
        String text() default "none";
        int[] numbers() default {};
        boolean[] flags() default {};
        Class<?>[] types() default {};
        ElementType kind() default ElementType.TYPE;
        Nested[] nested() default {};
    }

    @Retention(RetentionPolicy.RUNTIME)
    public @interface Nested {
        char value();
    }

    public enum Color { RED, GREEN }

    public record Point(int x, @Nested('p') String name) {
    }

    @Marker(text = "class", numbers = {1, 2}, flags = true, types = {String.class, int[].class}, kind = ElementType.FIELD,
            nested = {@Nested('a'), @Nested('b')})
    public abstract static class Described<T extends Comparable<T>> implements Serializable, Comparable<Described<T>> {
        static final String CONSTANT = "constant";
        static final long NUMBER = 42L;
        static final boolean FLAG = true;
        static final char LETTER = 'x';
        @Marker(numbers = {}) protected transient volatile Map<String, ? super T> values;
        private int hidden;

        @Marker(kind = ElementType.METHOD)
        abstract <E extends Exception> T convert(List<? extends T> list, long number) throws E, IOException;

        @Deprecated
        static synchronized strictfp void run() {
        }
    }

    /** Uses many kinds of instructions. */
    public static class Code implements Supplier<List<Object>>, Serializable {

        private static int counter;
        private long field = 3;

        @Override
        public List<Object> get() {
            List<Object> result = new ArrayList<>();
            for (int i = -1; i < 5; i++) {
                result.add(dense(i));
                result.add(sparse(i * 1000));
            }
            result.add(text("b"));
            result.add(merge(true).size());
            result.add(merge(false).size());
            result.add(fails(null));
            result.add(fails("text"));
            result.add(arithmetic(7, 3L, 1.5f, 2.5d));
            result.add(arrays());
            Function<Integer, Integer> lambda = value -> value + (int) field;
            result.add(lambda.andThen(String::valueOf).apply(4));
            synchronized (this) {
                counter++;
                field += counter > 0 ? 1 : 0;
            }
            result.add(field);
            result.add(int[][].class);
            result.add(manyLocals());
            return result;
        }

        private static String dense(int value) {
            return switch (value) {
                case 0 -> "zero";
                case 1 -> "one";
                case 3 -> "three";
                default -> "other";
            };
        }

        private static int sparse(int value) {
            switch (value) {
                case -1000: return Integer.MIN_VALUE;
                case 1000: return 40000;
                case 4000: return 200;
                default: return 5;
            }
        }

        private static int text(String value) {
            return switch (value) {
                case "a" -> 1;
                case "b" -> 2;
                default -> 3;
            };
        }

        /** The common super class of both branches is needed to compute the stack map frame. */
        private static Collection<Object> merge(boolean first) {
            Collection<Object> result = first ? new ArrayList<>(List.of(1)) : new java.util.LinkedList<>();
            return result;
        }

        private static String fails(Object value) {
            StringBuilder log = new StringBuilder();
            try {
                log.append(value.toString().charAt(10));
            } catch (NullPointerException | IndexOutOfBoundsException e) {
                log.append(e instanceof NullPointerException ? "null" : "index");
            } finally {
                log.append("!");
            }
            return log.toString();
        }

        private static List<Object> arithmetic(int i, long l, float f, double d) {
            i += 1000;
            return List.of(i % 3 << 2, ~i, -l, l >>> 1, i * f, d / f, (int) d, (char) (i & 0x7f), (byte) i, l > 2 && f < d, i ^ 5);
        }

        private static List<Object> arrays() {
            long[] longs = {1, 2};
            longs[1]++;
            String[][] names = new String[2][3];
            names[1][2] = "last";
            boolean[] flags = new boolean[2];
            flags[0] = !flags[1];
            return List.of(longs[0] + longs[1], names[1].length, names[1][2], flags[0], (short) names.length);
        }

        /** Local variables from slot 256 on need wide instructions. */
        private static double manyLocals() {
            double d0 = 0, d1 = 1, d2 = 2, d3 = 3, d4 = 4, d5 = 5, d6 = 6, d7 = 7, d8 = 8, d9 = 9;
            double d10 = 10, d11 = 11, d12 = 12, d13 = 13, d14 = 14, d15 = 15, d16 = 16, d17 = 17, d18 = 18, d19 = 19;
            double d20 = 20, d21 = 21, d22 = 22, d23 = 23, d24 = 24, d25 = 25, d26 = 26, d27 = 27, d28 = 28, d29 = 29;
            double d30 = 30, d31 = 31, d32 = 32, d33 = 33, d34 = 34, d35 = 35, d36 = 36, d37 = 37, d38 = 38, d39 = 39;
            double d40 = 40, d41 = 41, d42 = 42, d43 = 43, d44 = 44, d45 = 45, d46 = 46, d47 = 47, d48 = 48, d49 = 49;
            double d50 = 50, d51 = 51, d52 = 52, d53 = 53, d54 = 54, d55 = 55, d56 = 56, d57 = 57, d58 = 58, d59 = 59;
            double d60 = 60, d61 = 61, d62 = 62, d63 = 63, d64 = 64, d65 = 65, d66 = 66, d67 = 67, d68 = 68, d69 = 69;
            double d70 = 70, d71 = 71, d72 = 72, d73 = 73, d74 = 74, d75 = 75, d76 = 76, d77 = 77, d78 = 78, d79 = 79;
            double d80 = 80, d81 = 81, d82 = 82, d83 = 83, d84 = 84, d85 = 85, d86 = 86, d87 = 87, d88 = 88, d89 = 89;
            double d90 = 90, d91 = 91, d92 = 92, d93 = 93, d94 = 94, d95 = 95, d96 = 96, d97 = 97, d98 = 98, d99 = 99;
            double d100 = 100, d101 = 101, d102 = 102, d103 = 103, d104 = 104, d105 = 105, d106 = 106, d107 = 107, d108 = 108, d109 = 109;
            double d110 = 110, d111 = 111, d112 = 112, d113 = 113, d114 = 114, d115 = 115, d116 = 116, d117 = 117, d118 = 118, d119 = 119;
            double d120 = 120, d121 = 121, d122 = 122, d123 = 123, d124 = 124, d125 = 125, d126 = 126, d127 = 127, d128 = 128, d129 = 129;
            int last = 1;
            last += 2;
            return d0 + d64 + d129 + last;
        }
    }
}
